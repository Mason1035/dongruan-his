package cn.dongruan.his;

import static cn.dongruan.his.common.Domain.*;
import static cn.dongruan.his.common.Domain.Role.*;
import cn.dongruan.his.common.*;
import jakarta.servlet.http.HttpServletRequest;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** Visit-bound charts, signed addenda and asynchronous follow-up. All mutations lock register first. */
@RestController
@RequestMapping("/api/clinical")
public class ClinicalRecords {
    private final JdbcTemplate db;
    private final MedicalRecordMapper charts;
    private final RegisterMapper visits;
    private final CareMapper care;
    private final PatientMapper patients;
    private final AuditMapper audit;
    private final Access access;
    private final HttpServletRequest request;

    ClinicalRecords(JdbcTemplate db, MedicalRecordMapper charts, RegisterMapper visits, CareMapper care,
            PatientMapper patients, AuditMapper audit, Access access, HttpServletRequest request) {
        this.db = db;
        this.charts = charts;
        this.visits = visits;
        this.care = care;
        this.patients = patients;
        this.audit = audit;
        this.access = access;
        this.request = request;
    }

    private Actor actor() { return access.current(request); }
    private Visit bound(Actor a, long id, boolean lock) {
        Visit v = found(lock ? visits.lock(id) : visits.get(id));
        a.checkVisit(v);
        check(Set.of("IN_VISIT", "FINISHED").contains(v.visitState), "本次就诊尚未接诊或已退号");
        return v;
    }
    private void changed(Actor a, long id, String label) {
        LocalDateTime now = LocalDateTime.now();
        db.update("UPDATE register SET updated_at=? WHERE id=?", now, id);
        audit.event(id, a.signature(), label, now);
    }

    public record History(List<MedicalRecordMapper.Edition> editions, List<PreviousVisit> previous,
                          List<LabSeries> tests) {}
    public record LabSeries(long visitId, LocalDate day, int itemId, String item, long orderId,
                            List<Reading> readings) {}

    @GetMapping("/visits/{id}/versions")
    @Transactional(readOnly = true)
    public RestBean<Object> versions(@PathVariable long id) {
        Actor a = actor();
        a.require(DOCTOR);
        Visit v = bound(a, id, false);
        // An intake authorization grants a summary, never unrestricted lab history.
        var previous = patients.previous(v.patientId, id, v.visitDay, v.doctorId);
        Map<Long, LocalDate> days = new LinkedHashMap<>();
        days.put(id, v.visitDay);
        for (PreviousVisit old : previous) days.put(old.id(), old.visitDay());
        List<LabSeries> labs = care.labHistory(new ArrayList<>(days.keySet())).stream()
                .filter(o -> o.document != null && o.document.readings() != null && !o.document.readings().isEmpty())
                .map(o -> new LabSeries(o.registerId, days.get(o.registerId), o.itemId, o.itemName,
                        o.id, o.document.readings())).toList();
        return new RestBean<>(new History(charts.editions(id), previous, labs));
    }

    public record Plan(long visitId, long patientId, int doctorId, LocalDate visitDay, String doctor,
        String department, LocalDate dueDate, String plan, int revision, String reply, LocalDateTime replyAt,
        String replyFrom, String response, LocalDateTime responseAt) {}
    public record Update(int revision, long patientId, LocalDate dueDate, String text) {}
    @GetMapping("/plans")
    public RestBean<Object> plans() {
        Actor a = actor();
        a.require(PATIENT, DOCTOR);
        if (a.role() == ADMIN) throw new Fault(403, "请使用专属接诊工号或当前就诊卡");
        boolean patient = a.role() == PATIENT;
        return new RestBean<>(db.query("""
            SELECT r.id,r.patient_id,r.doctor_id,r.visit_day,e.realname,d.dept_name,f.due_date,f.plan_text,
              f.revision,f.reply_text,f.reply_at,f.reply_from,f.response_text,f.response_at
            FROM clinical_followup f JOIN register r ON r.id=f.register_id
            JOIN employee e ON e.id=r.doctor_id JOIN department d ON d.id=e.department_id
            WHERE r.visit_state IN ('IN_VISIT','FINISHED') AND
            """ + (patient ? " r.patient_id=?" : " r.doctor_id=?") +
            " ORDER BY CASE WHEN f.response_at IS NULL THEN 0 ELSE 1 END, f.due_date,r.id DESC",
            (rs,n) -> new Plan(rs.getLong(1),rs.getLong(2),rs.getInt(3),rs.getDate(4).toLocalDate(),
              rs.getString(5),rs.getString(6),rs.getDate(7).toLocalDate(),rs.getString(8),rs.getInt(9),
              rs.getString(10),rs.getObject(11, LocalDateTime.class),rs.getString(12),rs.getString(13),
              rs.getObject(14, LocalDateTime.class)), patient ? a.patientId() : a.doctorId()));
    }

    @PostMapping("/visits/{id}/plans/{action}")
    @Transactional
    public RestBean<Object> plan(@PathVariable long id, @PathVariable String action, @RequestBody Update u) {
        Actor a = actor();
        if (a.role() != ("reply".equals(action) ? PATIENT : DOCTOR))
            throw new Fault(403, "请使用对应工号或就诊卡办理随访");
        Visit v = bound(a, id, true);
        check(v.patientId == u.patientId(), "就诊卡已变化，请重新载入");
        Note note = charts.note(id);
        check(note != null && note.confirmedAt() != null, "请先确认诊断");
        check(u.revision() >= 0 && u.revision() < Integer.MAX_VALUE, "请核对版本");
        String text = required(u.text(), 500, "随访内容");
        LocalDateTime now = LocalDateTime.now();
        String label;
        int affected;
        switch (action) {
            case "set" -> {
                check(u.dueDate()!=null && !u.dueDate().isBefore(now.toLocalDate())
                        && !u.dueDate().isAfter(now.toLocalDate().plusDays(365)), "请选择今日至未来 365 天内的复诊日期");
                if (u.revision() == 0)
                    affected = db.update("""
                        INSERT INTO clinical_followup(register_id,due_date,plan_text,planned_at,planned_by,revision)
                        VALUES(?,?,?,?,?,1)
                        """,id,u.dueDate(),text,now,a.account());
                else
                    affected = db.update("""
                        UPDATE clinical_followup SET due_date=?,plan_text=?,planned_at=?,planned_by=?,revision=revision+1
                        WHERE register_id=? AND revision=? AND reply_at IS NULL
                        """,u.dueDate(),text,now,a.account(),id,u.revision());
                label = "医生制定复诊随访计划";
            }
            case "reply" -> {
                affected = db.update("""
                    UPDATE clinical_followup SET reply_text=?,reply_at=?,reply_from=?,revision=revision+1
                    WHERE register_id=? AND revision=? AND reply_at IS NULL
                    """,text,now,Objects.equals(a.patientId(),a.ownerId())?"SELF":"FAMILY",id,u.revision());
                label = "提交随访反馈";
            }
            case "respond" -> {
                affected = db.update("""
                    UPDATE clinical_followup SET response_text=?,response_at=?,response_by=?,revision=revision+1
                    WHERE register_id=? AND revision=? AND reply_at IS NOT NULL AND response_at IS NULL
                    """,text,now,a.account(),id,u.revision());
                label = "接诊医生已回复随访";
            }
            default -> throw new Fault(400, "未知随访操作");
        }
        check(affected == 1, "随访已更新或已回复，请刷新后核对");
        changed(a,id,label);
        return new RestBean<>(true);
    }

    public record Apply(long orderId, int sourceRevision, int version, String reason, String addition) {}
    public record Decision(Boolean approve, String response) {}
    public record Amendment(long id, long visitId, long orderId, String kind, int sourceRevision, int version,
        String original, String reason, String addition, String submitter, LocalDateTime submittedAt,
        String state, String reviewer, LocalDateTime reviewedAt, String response) {}

    // Operational roles get only their own department's reports. No pending amendment reaches a patient.
    private static final RowMapper<Amendment> AMENDMENT = (r,i) -> new Amendment(
            r.getLong("id"),r.getLong("register_id"),r.getLong("order_id"),r.getString("kind"),
            r.getInt("source_revision"),r.getInt("version_no"),r.getString("original_excerpt"),
            r.getString("reason"),r.getString("addition"),r.getString("submitted_by"),
            r.getObject("submitted_at",LocalDateTime.class),r.getString("state"),r.getString("reviewed_by"),
            r.getObject("reviewed_at",LocalDateTime.class),r.getString("response"));
    public record Published(long orderId, int version, String text, LocalDateTime publishedAt) {}

    static List<Published> published(JdbcTemplate db, long id) {
        return db.query("""
            SELECT order_id,version_no,addition,reviewed_at FROM clinical_amendment
            WHERE register_id=? AND state='APPROVED' ORDER BY id DESC
            """, (rs,n)->new Published(rs.getLong(1),rs.getInt(2),rs.getString(3),
                rs.getObject(4,LocalDateTime.class)), id);
    }

    @GetMapping("/visits/{id}/amendments")
    public RestBean<Object> changes(@PathVariable long id) {
        Actor a = actor();
        a.require(DOCTOR,PATIENT,CHECK,LAB,TREAT);
        Visit v = bound(a,id,false);
        if (a.role()==PATIENT) return new RestBean<>(published(db,v.id));
        if (a.may(DOCTOR))
            return new RestBean<>(db.query("SELECT * FROM clinical_amendment WHERE register_id=? ORDER BY id DESC",
                    AMENDMENT, v.id));
        return new RestBean<>(db.query("SELECT * FROM clinical_amendment WHERE register_id=? AND kind=? ORDER BY id DESC",
                AMENDMENT, v.id, a.role().name()));
    }

    @GetMapping("/amendments")
    public RestBean<Object> queue() {
        actor().require(ADMIN);
        return new RestBean<>(db.query("""
            SELECT * FROM clinical_amendment
            ORDER BY CASE WHEN state='PENDING' THEN 0 ELSE 1 END, id DESC LIMIT 100
            """, AMENDMENT));
    }

    @PostMapping("/visits/{id}/amendments")
    @Transactional
    public RestBean<Object> propose(@PathVariable long id, @RequestBody Apply u) {
        Actor a = actor();
        a.require(DOCTOR,CHECK,LAB,TREAT);
        Visit v = bound(a,id,true);
        int source;
        String kind, original;
        if (u.orderId()==0) {
            a.require(DOCTOR);
            check("FINISHED".equals(v.visitState), "接诊中的病历请在原病历中修改");
            Note note = found(charts.note(id));
            source = note.revision();
            original = note.diagnosis();
            kind = "NOTE";
        } else {
            Item o = found(care.lock(u.orderId()));
            ClinicalWorkflow.authorize(a,o);
            check(o.registerId==id && "DONE".equals(o.orderState) && o.report!=null, "未找到本次已发布报告");
            source = 1;
            original = o.report;
            kind = o.kind;
        }
        List<Amendment> versions = db.query("""
            SELECT * FROM clinical_amendment WHERE register_id=? AND order_id=? AND state<>'REJECTED'
            ORDER BY id DESC LIMIT 1 FOR UPDATE
            """, AMENDMENT, id, u.orderId());
        Amendment latest = versions.isEmpty() ? null : versions.get(0);
        int current = latest==null ? 0 : latest.version();
        check(latest==null || !"PENDING".equals(latest.state()), "已有更正等待审核");
        check(u.sourceRevision()==source && u.version()==current, "原文或补记版本已变化，请刷新");
        db.update("""
            INSERT INTO clinical_amendment (register_id,order_id,kind,source_revision,version_no,
              original_excerpt,reason,addition,submitted_by,submitted_at,state)
            VALUES (?,?,?,?,?,?,?,?,?,?,'PENDING')
            """, id,u.orderId(),kind,source,current+1,original,required(u.reason(),300,"更正原因"),
            required(u.addition(),1000,"补记内容"),a.account(),LocalDateTime.now());
        changed(a,id,kind.equals("NOTE") ? "提交病历更正申请":"提交报告更正申请");
        return new RestBean<>(true);
    }

    @PostMapping("/amendments/{application}/review")
    @Transactional
    public RestBean<Object> review(@PathVariable long application, @RequestBody Decision u) {
        Actor a = actor();
        a.require(ADMIN);
        Long visit = found(db.query("SELECT register_id FROM clinical_amendment WHERE id=?",
                (rs,n)->rs.getLong(1),application).stream().findFirst().orElse(null));
        bound(a,visit,true);
        Amendment entry = found(db.query("SELECT * FROM clinical_amendment WHERE id=? FOR UPDATE",
                AMENDMENT,application).stream().findFirst().orElse(null));
        if (entry.submitter().equals(a.account())) throw new Fault(403,"不得审核本人提交的更正");
        check(u.approve()!=null && "PENDING".equals(entry.state()), "请选择处理意见或刷新待审核列表");
        check(db.update("""
            UPDATE clinical_amendment SET state=?,reviewed_by=?,reviewed_at=?,response=?
            WHERE id=? AND state='PENDING'
            """,u.approve()?"APPROVED":"REJECTED",a.account(),LocalDateTime.now(),
            required(u.response(),300,"审核说明"),application)==1, "该申请已处理");
        changed(a,visit, u.approve() ? "更正补记已审核发布" : "更正申请已退回");
        return new RestBean<>(true);
    }
}
