package cn.dongruan.his;

import static cn.dongruan.his.common.Domain.*;
import static cn.dongruan.his.common.Domain.Role.*;

import cn.dongruan.his.common.AuditMapper;
import cn.dongruan.his.common.RegisterMapper;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Patient-reported information, deliberately separate from medical_record and staff drafts. */
@Service
public class VisitIntake {
    public record Input(long patientId, int doctorId, int bookingRevision, int revision,
            String complaint, String history, String allergy, Boolean shareHistory) {}
    public record Statement(String complaint, String history, String allergy, boolean shareHistory,
            String source, int revision, LocalDateTime updatedAt) {}
    public record Summary(LocalDate visitDay, String department, String doctor, String complaint,
            String diagnosis) {}
    private static final Set<String> EDITABLE = Set.of("BOOKED", "WAITING", "CALLED", "IN_VISIT");
    private static final Set<String> VISIBLE = Set.of("WAITING", "CALLED", "IN_VISIT", "FINISHED");
    private final RegisterMapper visits;
    private final JdbcTemplate db;
    private final AuditMapper audit;

    VisitIntake(RegisterMapper visits, JdbcTemplate db, AuditMapper audit) {
        this.visits = visits;
        this.db = db;
        this.audit = audit;
    }

    // Rebooking, including a change back to the original doctor, requires a fresh submission.
    private Statement read(Visit v) {
        return db.query("""
            SELECT complaint,history,allergy,share_history,source,revision,updated_at
              FROM visit_intake WHERE register_id=? AND doctor_id=? AND booking_revision=?
            """, (rs, i) -> new Statement(rs.getString(1),rs.getString(2),rs.getString(3),
                rs.getBoolean(4) && EDITABLE.contains(v.visitState),rs.getString(5),
                rs.getInt(6),rs.getTimestamp(7).toLocalDateTime()),v.id,v.doctorId,v.bookingRevision)
                .stream().findFirst().orElse(null);
    }

    void attach(Actor a, Visit v, Map<String, Object> detail) {
        if (a.role() != PATIENT && a.role() != DOCTOR) return;
        a.checkVisit(v);
        if (!VISIBLE.contains(v.visitState) && !(a.role() == PATIENT && "BOOKED".equals(v.visitState))) return;
        Statement s = read(v);
        detail.put("intake", s);
        if (a.role() != DOCTOR || s == null || !s.shareHistory() || !"IN_VISIT".equals(v.visitState)) return;
        // Consent covers only read-only summaries. Never return other visit IDs, drafts, orders,
        // reports, payment information, contact details, or permission to open another doctor's chart.
        detail.put("sharedHistory",db.query("""
            SELECT r.visit_day,d.dept_name,e.realname,n.complaint,n.diagnosis
            FROM register r JOIN medical_record n ON n.register_id=r.id
              JOIN employee e ON e.id=r.doctor_id JOIN department d ON d.id=e.department_id
            WHERE r.patient_id=? AND r.doctor_id<>? AND r.visit_state='FINISHED'
              AND (r.visit_day<? OR (r.visit_day=? AND r.id<?))
            ORDER BY r.visit_day DESC,r.id DESC LIMIT 12
            """,(rs,i)->new Summary(rs.getDate(1).toLocalDate(),rs.getString(2),rs.getString(3),
                        rs.getString(4),rs.getString(5)),v.patientId,v.doctorId,v.visitDay,v.visitDay,v.id));
    }

    @Transactional
    public Statement submit(Actor a, long id, Input input) {
        if (a.role()!=PATIENT) throw new Fault(403,"只有当前就诊人或获授权的家人可以填写");
        Visit v = found(visits.lock(id));
        a.checkVisit(v);
        check(v.patientId==input.patientId() && v.doctorId==input.doctorId()
                && v.bookingRevision==input.bookingRevision(),"预约或就诊人已变更，请重新核对");
        check(EDITABLE.contains(v.visitState) &&
                ("IN_VISIT".equals(v.visitState) || !v.visitDay.isBefore(LocalDate.now())),
                "本次就诊已结束或失效，不能修改病情");
        Statement old=read(v);
        check(input.revision()==(old==null?0:old.revision()),"病情已更新，请重新打开核对后再保存");
        boolean self=Objects.equals(a.ownerId(),a.patientId());
        if (!self && input.shareHistory()!=null)
            throw new Fault(403,"既往病历摘要只能由就诊人本人授权或撤回");
        boolean prior=old!=null && old.shareHistory();
        boolean share=input.shareHistory()==null ? prior : input.shareHistory();
        String complaint=clean(input.complaint(),500,"本次不适");
        String history=clean(input.history(),1000,"病程与既往情况");
        String allergy=clean(input.allergy(),300,"过敏情况");
        check(!(complaint.isEmpty() && history.isEmpty() && allergy.isEmpty() && !share && old==null),
                "请填写本次不适或选择授权");
        boolean same=old!=null && old.complaint().equals(complaint) && old.history().equals(history)
                && old.allergy().equals(allergy);
        if (same && prior==share) return old;
        String source=same ? old.source() : self ? "PATIENT" : "FAMILY";
        LocalDateTime now=LocalDateTime.now();
        int next=input.revision()+1;
        if (db.update("""
            UPDATE visit_intake SET doctor_id=?,booking_revision=?,complaint=?,history=?,allergy=?,
              share_history=?,source=?,revision=?,updated_at=? WHERE register_id=?
            """,v.doctorId,v.bookingRevision,complaint,history,allergy,share?1:0,source,next,now,id)==0) {
            db.update("""
                INSERT INTO visit_intake(register_id,doctor_id,booking_revision,complaint,history,allergy,
                  share_history,source,revision,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?)
                """,id,v.doctorId,v.bookingRevision,complaint,history,allergy,share?1:0,source,next,now);
        }
        db.update("UPDATE register SET updated_at=? WHERE id=?",now,id);
        if (!same) audit.event(id,a.signature(),self?"更新就诊自述":"家人代填就诊自述",now);
        if (share!=prior) audit.event(id,a.signature(),share?"授权本次接诊查看既往摘要":"撤回本次既往摘要授权",now);
        return read(v);
    }
}
