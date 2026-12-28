package cn.dongruan.his;
import static cn.dongruan.his.common.Domain.*;
import static cn.dongruan.his.common.Domain.Role.*;
import cn.dongruan.his.common.RestBean;
import jakarta.servlet.http.HttpServletRequest;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/bulletins")
public class Bulletins {
    public record Post(String heading,String body,String audience,LocalDate lastDay) {}
    public record Read(Long patientId) {}
    public record Notice(long id,String heading,String body,String audience,LocalDateTime publishedAt,
            LocalDateTime endAt,LocalDateTime withdrawnAt,boolean read,int receipts) {}
    private final JdbcTemplate db;
    private final Access access;
    private final HttpServletRequest request;
    private final IdentityDirectory log;
    Bulletins(JdbcTemplate db,Access access,HttpServletRequest request,IdentityDirectory log) {
        this.db=db;this.access=access;this.request=request;this.log=log;
    }
    private String who(Actor a){
        return a.role()==PATIENT?"P/"+a.ownerId()+"/"+a.patientId():"S/"+a.account();
    }
    List<Notice> current(Actor a){
        return db.query("""
            SELECT b.id,b.heading,b.body,b.audience,b.published_at,b.end_at,r.read_at
            FROM clinic_bulletin b LEFT JOIN bulletin_read r ON r.bulletin_id=b.id AND r.recipient=?
            WHERE b.withdrawn_at IS NULL AND b.end_at>? AND b.audience IN ('ALL',?)
            ORDER BY b.id DESC
            """,(r,n)->new Notice(r.getLong(1),r.getString(2),r.getString(3),r.getString(4),
                    r.getObject(5,LocalDateTime.class),r.getObject(6,LocalDateTime.class),null,r.getObject(7)!=null,0),
                who(a),LocalDateTime.now(),a.role().name());
    }
    @GetMapping("/sent") public RestBean<Object> sent(){
        ClinicPolicy.root(access.current(request));
        return new RestBean<>(db.query("""
            SELECT b.*,(SELECT COUNT(*) FROM bulletin_read x WHERE x.bulletin_id=b.id) AS receipts
            FROM clinic_bulletin b ORDER BY b.id DESC LIMIT 100
            """,(r,n)->new Notice(r.getLong("id"),r.getString("heading"),r.getString("body"),r.getString("audience"),
               r.getObject("published_at",LocalDateTime.class),r.getObject("end_at",LocalDateTime.class),
               r.getObject("withdrawn_at",LocalDateTime.class),false,r.getInt("receipts"))));
    }
    @PostMapping @Transactional public RestBean<Object> send(@RequestBody Post p){
        Actor a=access.current(request);ClinicPolicy.root(a);
        LocalDate today=LocalDate.now();
        check(p.lastDay()!=null&&!p.lastDay().isBefore(today)&&!p.lastDay().isAfter(today.plusDays(90)),"公告有效期为今天起 90 天内");
        check("ALL".equals(p.audience())||Arrays.stream(Role.values()).anyMatch(r->r.name().equals(p.audience())),"未知接收范围");
        String heading=required(p.heading(),70,"标题");
        db.update("INSERT INTO clinic_bulletin(heading,body,audience,author,published_at,end_at) VALUES(?,?,?,?,?,?)",
                heading,required(p.body(),500,"公告内容"),p.audience(),a.account(),LocalDateTime.now(),p.lastDay().plusDays(1).atStartOfDay());
        log.log(a.signature(),"发布公告 · "+p.audience()+" · "+heading);
        return new RestBean<>(true);
    }
    @PostMapping("/{id}/read") @Transactional public RestBean<Object> read(@PathVariable long id,@RequestBody Read req){
        Actor a=access.current(request);
        check(Objects.equals(req.patientId(),a.patientId()),"就诊人已切换，请刷新");
        check(!db.query("""
            SELECT id FROM clinic_bulletin WHERE id=? AND withdrawn_at IS NULL AND end_at>? AND audience IN ('ALL',?) FOR UPDATE
            """,(r,i)->r.getLong(1),id,LocalDateTime.now(),a.role().name()).isEmpty(),"公告已撤回、过期或不在接收范围");
        db.update("""
            INSERT INTO bulletin_read(bulletin_id,recipient,read_at) VALUES(?,?,?)
            ON DUPLICATE KEY UPDATE read_at=read_at
            """,id,who(a),LocalDateTime.now());
        return new RestBean<>(true);
    }
    @PostMapping("/{id}/withdraw") @Transactional public RestBean<Object> withdraw(@PathVariable long id){
        Actor a=access.current(request);ClinicPolicy.root(a);
        check(db.update("UPDATE clinic_bulletin SET withdrawn_at=? WHERE id=? AND end_at>? AND withdrawn_at IS NULL",
                LocalDateTime.now(),id,LocalDateTime.now())==1,"公告已下线");
        log.log(a.signature(),"撤回公告 #"+id);
        return new RestBean<>(true);
    }
}
