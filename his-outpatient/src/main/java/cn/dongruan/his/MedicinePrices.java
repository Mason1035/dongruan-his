package cn.dongruan.his;

import cn.dongruan.his.common.*;
import cn.dongruan.his.drugstore.DrugMapper;
import static cn.dongruan.his.common.Domain.*;
import static cn.dongruan.his.common.Domain.Role.*;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.util.List;
import java.time.LocalDateTime;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** Prices are quoted in fen. Changes apply at issue time, never retrospectively. */
@RestController
@RequestMapping("/api/admin/medicine-prices")
public class MedicinePrices {
    private final JdbcTemplate db;
    private final Access access;
    private final ClinicPolicy policy;
    private final DrugMapper inventory;
    private final SubmissionMapper submissions;
    private final AuditMapper audit;
    public MedicinePrices(JdbcTemplate db, Access access, ClinicPolicy policy, DrugMapper inventory,
                          SubmissionMapper submissions, AuditMapper audit) {
        this.db=db;
        this.access=access;
        this.policy=policy;
        this.inventory=inventory;
        this.submissions=submissions;
        this.audit=audit;
    }
    record Row(int id, String code, String name, String spec, String unit, String manufacturer,
               String mnemonic, int priceFen, long revision, LocalDateTime lastChangedAt) {}
    record Intent(int oldFen, int newFen, long revision, String reason, String requestKey) {}
    record Record(long revision, int oldFen, int newFen, String reason, String actor, LocalDateTime at) {}

    @GetMapping
    public RestBean<List<Row>> list(HttpServletRequest request){
        access.current(request).require(MANAGER);
        return new RestBean<>(db.query("""
                SELECT d.id,d.drug_code,d.drug_name,d.drug_format,d.drug_unit,d.manufacturer,d.mnemonic_code,
                       d.drug_price,coalesce(c.latest,0),c.last_change
                FROM drug_info d LEFT JOIN (
                  SELECT drug_id, MAX(id) latest, MAX(created_at) last_change FROM drug_price_change GROUP BY drug_id
                ) c ON d.id=c.drug_id WHERE
                """+ DrugMapper.ACTIVE +" ORDER BY d.id",
                (r,i)->new Row(r.getInt(1),r.getString(2),r.getString(3),r.getString(4),r.getString(5),
                    r.getString(6),r.getString(7),r.getBigDecimal(8).movePointRight(2).intValueExact(),
                    r.getLong(9),r.getObject(10,LocalDateTime.class))));
    }

    @GetMapping("/{id}")
    public RestBean<List<Record>> history(HttpServletRequest request,@PathVariable int id){
        access.current(request).require(MANAGER);
        return new RestBean<>(db.query("""
              SELECT id,old_fen,new_fen,reason,actor,created_at FROM drug_price_change
              WHERE drug_id=? ORDER BY id DESC LIMIT 50
              """,(r,i)->new Record(r.getLong(1),r.getInt(2),r.getInt(3),r.getString(4),r.getString(5),
                   r.getObject(6,LocalDateTime.class)),id));
    }

    @PutMapping("/{id}")
    @Transactional(isolation=Isolation.READ_COMMITTED)
    public RestBean<Boolean> update(HttpServletRequest request,@PathVariable int id,@RequestBody Intent input) {
        Actor actor=access.current(request);
        actor.require(MANAGER);
        policy.guard(actor,"PRICE");
        String reason=required(input.reason(),80,"调价原因");
        if(input.newFen()<1 || input.newFen()>999999 || input.newFen()==input.oldFen())
            throw new Fault(400,"新单价须在 0.01 至 9999.99 元之间，且与原价不同");
        submissions.gate();
        submissions.claim(required(input.requestKey(),80,"请求编号"));
        var product=inventory.lockActive(id);
        long revision=db.queryForObject("SELECT COALESCE(MAX(id),0) FROM drug_price_change WHERE drug_id=?",Long.class,id);
        check(input.oldFen()==product.getPriceFen() && input.revision()==revision,"药品价格已变化，请刷新后重新核对");
        var before=BigDecimal.valueOf(input.oldFen(),2);
        var after=BigDecimal.valueOf(input.newFen(),2);
        check(db.update("UPDATE drug_info SET drug_price=? WHERE id=? AND drug_price=?",after,id,before)==1,
            "价格已变化，请刷新后重试");
        var now=LocalDateTime.now();
        db.update("""
            INSERT INTO drug_price_change(drug_id,old_fen,new_fen,reason,actor,created_at)
            VALUES(?,?,?,?,?,?)
            """,id,input.oldFen(),input.newFen(),reason,actor.signature(),now);
        audit.event(null,actor.signature(),"药品调价 · "+product.code()+" · "+before+" 元 → "+after+" 元",now);
        return new RestBean<>(true);
    }
}
