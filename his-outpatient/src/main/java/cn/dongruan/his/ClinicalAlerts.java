package cn.dongruan.his;

import static cn.dongruan.his.common.Domain.*;
import static cn.dongruan.his.common.Domain.Role.*;
import cn.dongruan.his.common.*;
import jakarta.servlet.http.HttpServletRequest;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** A clinician's explicit handoff, not a threshold inferred from simulated reference ranges. */
@RestController
@RequestMapping("/api/clinical")
public class ClinicalAlerts {
    private final JdbcTemplate db;
    private final RegisterMapper visits;
    private final CareMapper care;
    private final AuditMapper audit;
    private final Access access;
    private final HttpServletRequest request;

    ClinicalAlerts(JdbcTemplate db, RegisterMapper visits, CareMapper care,
            AuditMapper audit, Access access, HttpServletRequest request) {
        this.db = db;
        this.visits = visits;
        this.care = care;
        this.audit = audit;
        this.access = access;
        this.request = request;
    }

    public record Alert(long orderId, long visitId, long patientId, String patient, int doctorId, String item,
        String message, String issuedBy, LocalDateTime issuedAt, String receivedBy, LocalDateTime receivedAt,
        String handling, LocalDateTime closedAt) {}
    public record Notice(String text) {}

    @GetMapping("/alerts")
    public RestBean<Object> list() {
        Actor a = access.current(request);
        if (!Set.of(DOCTOR,CHECK,LAB).contains(a.role()))
            throw new Fault(403,"请使用具体岗位工号");
        boolean doctor = a.role()==DOCTOR;
        return new RestBean<>(db.query("""
            SELECT o.id,r.id,r.patient_id,p.real_name,r.doctor_id,o.item_name,c.message,c.issued_by,c.issued_at,
                c.received_by,c.received_at,c.handling,c.closed_at
            FROM clinical_alert c JOIN care_order o ON o.id=c.order_id
            JOIN register r ON r.id=c.register_id JOIN patient p ON p.id=r.patient_id WHERE
            """ + (doctor ? " r.doctor_id=?" : " o.kind=?") +
            " AND (c.closed_at IS NULL OR c.closed_at>=?) ORDER BY CASE WHEN c.closed_at IS NULL THEN 0 ELSE 1 END,c.issued_at DESC",
            (rs,n)->new Alert(rs.getLong(1),rs.getLong(2),rs.getLong(3),rs.getString(4),rs.getInt(5),rs.getString(6),
                rs.getString(7),rs.getString(8),rs.getObject(9,LocalDateTime.class),rs.getString(10),
                rs.getObject(11,LocalDateTime.class),rs.getString(12),rs.getObject(13,LocalDateTime.class)),
            doctor ? a.doctorId() : a.role().name(), LocalDateTime.now().minusDays(7)));
    }

    @PostMapping("/visits/{id}/orders/{line}/alerts/{action}")
    @Transactional
    public RestBean<Object> transfer(@PathVariable long id, @PathVariable long line,
            @PathVariable String action, @RequestBody Notice input) {
        Actor a = access.current(request);
        boolean issue = "issue".equals(action);
        if (issue ? !Set.of(CHECK,LAB).contains(a.role()) : a.role()!=DOCTOR)
            throw new Fault(403,"请使用对应医技科室或接诊医生的工号");
        var visit = found(visits.lock(id));
        a.checkVisit(visit);
        var o = found(care.lock(line));
        if (issue) ClinicalWorkflow.authorize(a,o);
        check(o.registerId==id && Set.of("CHECK","LAB").contains(o.kind) && "DONE".equals(o.orderState)
                && o.report!=null,"只能处理本次就诊已发布的检查或检验报告");
        LocalDateTime now = LocalDateTime.now();
        String label;
        switch (action) {
            case "issue" -> {
                db.update("""
                    INSERT INTO clinical_alert(order_id,register_id,kind,message,issued_by,issued_at)
                    VALUES(?,?,?,?,?,?)
                    """,line,id,o.kind,required(input.text(),500,"通知内容"),a.account(),now);
                label = "医技科室已通知接诊医生";
            }
            case "receive" -> {
                check(db.update("""
                    UPDATE clinical_alert SET received_at=?,received_by=?
                    WHERE order_id=? AND register_id=? AND received_at IS NULL
                    """,now,a.account(),line,id)==1,"通知已签收或不存在");
                label = "接诊医生已签收医技提醒";
            }
            case "close" -> {
                check(db.update("""
                    UPDATE clinical_alert SET closed_at=?,handling=?
                    WHERE order_id=? AND register_id=? AND received_by=? AND closed_at IS NULL
                    """,now,required(input.text(),500,"处理记录"),line,id,a.account())==1,
                    "请由签收工号记录处理情况，不可重复提交");
                label = "接诊医生已记录处理情况";
            }
            default -> throw new Fault(400,"未知医技交接步骤");
        }
        db.update("UPDATE register SET updated_at=? WHERE id=?",now,id);
        audit.event(id,a.signature(),label+" · "+o.itemName,now);
        return new RestBean<>(true);
    }
}
