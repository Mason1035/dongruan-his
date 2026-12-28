package cn.dongruan.his;

import static cn.dongruan.his.common.Domain.*;
import static cn.dongruan.his.common.Domain.Role.*;
import cn.dongruan.his.common.*;
import jakarta.servlet.http.HttpServletRequest;
import java.time.*;
import java.util.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;

@RestController
@RequestMapping("/api/admin")
public class ManagementController {
    private final Access access;
    private final HttpServletRequest request;
    private final JdbcTemplate db;
    private final IdentityDirectory directory;
    private final SubmissionMapper submissions;
    private final AppointmentService appointments;
    private final DirectoryLifecycle lifecycle;
    private final ServiceMapper catalog;

    ManagementController(Access access, HttpServletRequest request, JdbcTemplate db,
            IdentityDirectory directory, SubmissionMapper submissions, AppointmentService appointments,
            DirectoryLifecycle lifecycle, ServiceMapper catalog) {
        this.lifecycle = lifecycle;
        this.catalog = catalog;
        this.access = access;
        this.request = request;
        this.db = db;
        this.directory = directory;
        this.submissions = submissions;
        this.appointments = appointments;
    }

    private Actor manager() {
        Actor a = access.current(request);
        a.require(MANAGER);
        return a;
    }
    private RestBean<Object> ok(Object object) {
        return new RestBean<>(object);
    }
    private void changed(Actor a, String action) {
        directory.log(a.signature(), action);
    }

    public record Staff(String account, String name, Role role, String unit, Integer doctorId, int enabled,
            int revision) {}
    public record StaffForm(String account, String name, Role role, Integer doctorId, String password,
            boolean enabled, int revision) {}
    public record Department(int id, String name) {}
    public record Clinician(int id, String name, int department, String title, String room, int fee) {}
    public record Charge(int id, String name, String kind, int price, String destination) {}
    public record Article(int id, String title, String keywords, String body, boolean enabled) {}
    public record Setting(String notice, String hotline) {}
    public record Count(String name, long total, long done, long waiting) {}
    public record Event(long id, String actor, String action, LocalDateTime time) {}
    public record Channel(String name, long amount, long total) {}

    @GetMapping("/directory")
    @Transactional(readOnly = true)
    public RestBean<Object> list(@RequestParam(required = false) LocalDate day) {
        Actor a = manager();
        LocalDate date = day == null ? LocalDate.now() : day;
        var data = new HashMap<String, Object>();
        if (a.role() == ADMIN) {
            data.put("staff",
                    db.query("SELECT * FROM staff_account ORDER BY staff_no",
                            (s, n)
                                    -> new Staff(s.getString("staff_no"), s.getString("display_name"),
                                            Role.valueOf(s.getString("role_code")), s.getString("unit_name"),
                                            s.getObject("doctor_id", Integer.class), s.getInt("enabled"),
                                            s.getInt("revision"))));
            data.put("audit",
                    db.query("SELECT * FROM identity_event ORDER BY id DESC LIMIT 200",
                            (s, n)
                                    -> new Event(s.getLong(1), s.getString(2), s.getString(3),
                                            s.getTimestamp(4).toLocalDateTime())));
        }
        data.put("states", lifecycle.states());
        data.put("services", catalog.allServices());
        data.put("departments",
                db.query("SELECT id,dept_name FROM department ORDER BY id",
                        (s, n) -> new Department(s.getInt(1), s.getString(2))));
        data.put("doctors",
                db.query("SELECT id,realname,department_id,title,room,fee FROM employee ORDER BY id",
                        (s, n)
                                -> new Clinician(s.getInt(1), s.getString(2), s.getInt(3), s.getString(4),
                                        s.getString(5), s.getInt(6))));
        data.put("articles",
                db.query("SELECT * FROM service_guide ORDER BY id DESC",
                        (s, n)
                                -> new Article(s.getInt(1), s.getString(2), s.getString(3), s.getString(4),
                                        s.getBoolean(5))));
        data.put("units", IdentityDirectory.UNITS);
        data.put("load",
                db.query("""
                SELECT p.dept_name,COUNT(r.id),SUM(CASE WHEN r.visit_state='FINISHED' THEN 1 ELSE 0 END),
                  SUM(CASE WHEN r.visit_state IN ('WAITING','CALLED') THEN 1 ELSE 0 END)
                FROM department p LEFT JOIN employee d ON d.department_id=p.id
                LEFT JOIN register r ON r.doctor_id=d.id AND r.visit_day=? AND r.visit_state!='CANCELLED'
                GROUP BY p.id,p.dept_name ORDER BY COUNT(r.id) DESC,p.id
                """,
                        (s, n) -> new Count(s.getString(1), s.getLong(2), s.getLong(3), s.getLong(4)), date));
        data.put("channels",
                db.query("""
                SELECT pay_channel,SUM(amount),COUNT(*) FROM expense_records
                WHERE created_at>=? AND created_at<? AND pay_state='SUCCESS'
                GROUP BY pay_channel ORDER BY SUM(amount) DESC
                """,
                        (s, n)
                                -> new Channel(s.getString(1), s.getLong(2), s.getLong(3)),
                        date.atStartOfDay(), date.plusDays(1).atStartOfDay()));
        return ok(data);
    }

    @PutMapping("/staff")
    @Transactional
    public RestBean<Object> save(@RequestBody StaffForm form) {
        Actor a = manager();
        a.require(ADMIN);
        String no = required(form.account(), 24, "工号").toUpperCase(Locale.ROOT);
        check(no.matches("[A-Z][A-Z0-9_-]{2,23}") && !Set.of("ROOT", "ADMIN").contains(no),
                "工号需以字母开头，不能修改超级管理员");
        Role role = form.role();
        check(role != null && role != PATIENT && role != ADMIN, "请选择可分配的岗位");
        submissions.gate();
        String name = required(form.name(), 20, "姓名");
        String unit = IdentityDirectory.UNITS.get(role);
        Integer doctor = null;
        if (role == DOCTOR) {
            doctor = form.doctorId();
            var rows = db.queryForList("""
                SELECT d.dept_name FROM employee e JOIN department d ON e.department_id=d.id
                WHERE e.id=? AND e.realname=?
                """, String.class, doctor, name);
            check(rows.size() == 1, "请绑定同名出诊医生");
            unit = rows.get(0);
            check(db.queryForObject("SELECT COUNT(*) FROM staff_account WHERE doctor_id=? AND staff_no<>?",
                          Integer.class, doctor, no)
                            == 0,
                    "该医生已有独立工号");
        }
        String digest = clean(form.password(), 72, "密码").isEmpty()
                ? null
                : IdentityDirectory.password(form.password());
        var old=db.query("""
            SELECT staff_no,display_name,role_code,unit_name,doctor_id,enabled,revision
            FROM staff_account WHERE staff_no=? FOR UPDATE
            """,(r,i)->new Staff(r.getString(1),r.getString(2),Role.valueOf(r.getString(3)),r.getString(4),
                    r.getObject(5,Integer.class),r.getInt(6),r.getInt(7)),no).stream().findFirst().orElse(null);
        if (form.revision() == 0) {
            check(digest != null, "新工号需要密码");
            db.update("INSERT INTO staff_account VALUES(?,?,?,?,?,?,?,1)", no, name, role.name(), unit, doctor,
                    digest, form.enabled() ? 1 : 0);
        } else {
            check(db.update("""
                UPDATE staff_account SET display_name=?,role_code=?,unit_name=?,doctor_id=?,enabled=?,
                  secret_hash=COALESCE(?,secret_hash),revision=revision+1 WHERE staff_no=? AND revision=? AND role_code<>'ADMIN'
                """, name, role.name(), unit, doctor, form.enabled() ? 1 : 0, digest, no,
                          form.revision())
                            == 1,
                    "账号已更新，请刷新");
        }
        db.update("""
            INSERT INTO staff_change(staff_no,previous_role,new_role_code,previous_doctor,current_doctor,
                previous_enabled,current_enabled,previous_unit,current_unit,changed_by,changed_at,version_no,reset_flag)
            VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)
            """,no,old==null?null:old.role().name(),role.name(),old==null?null:old.doctorId(),doctor,
            old==null?null:old.enabled(),form.enabled()?1:0,old==null?null:old.unit(),unit,a.account(),
            LocalDateTime.now(),form.revision()+1,digest==null?0:1);
        changed(a,
                (form.revision() == 0 ? "开通工号 " : "修改工号 ") + no + " · " + role
                        + (form.enabled() ? " · 正常" : " · 停用") + (digest != null ? " · 设置密码" : ""));
        return ok(no);
    }

    @PutMapping("/archive")
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public RestBean<Object> archive(@RequestBody DirectoryLifecycle.Change change) {
        Actor a = manager();
        submissions.gate();
        String action = lifecycle.change(change);
        changed(a, action);
        return ok(true);
    }

    @PutMapping("/department")
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public RestBean<Object> department(@RequestBody Department f) {
        Actor a = manager();
        submissions.gate();
        lifecycle.requireActive("department", f.id());
        String name = required(f.name(), 32, "科室");
        check(db.queryForObject("SELECT COUNT(*) FROM department WHERE dept_name=? AND id<>?", Integer.class,
                      name, f.id())
                        == 0,
                "已有相同科室");
        if (f.id() == 0)
            db.update("INSERT INTO department(dept_code,dept_name,dept_type) VALUES(?,?,'门诊')",
                    "D" + access.nonce(6), name);
        else {
            check(db.update("UPDATE department SET dept_name=? WHERE id=?", name, f.id()) == 1, "未找到科室");
            db.update("UPDATE staff_account SET unit_name=?,revision=revision+1 WHERE doctor_id IN (SELECT id "
                            + "FROM employee WHERE department_id=?)",
                    name, f.id());
        }
        changed(a, "维护科室 · " + name);
        return ok(true);
    }

    @PutMapping("/doctor")
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public RestBean<Object> doctor(@RequestBody Clinician f) {
        Actor a = manager();
        submissions.gate();
        lifecycle.requireActive("doctor", f.id());
        lifecycle.requireActive("department", f.department());
        String name = required(f.name(), 20, "医生姓名"), title = required(f.title(), 30, "职称"),
               room = required(f.room(), 50, "诊室");
        check(room.matches("[1-9]F · .{1,36}"), "请按 3F · 301 的格式填写诊室");
        check(f.fee() > 0 && f.fee() <= 1000000, "挂号费应大于 0 且不超过 1 万元");
        String unit = found(
                db.queryForList("SELECT dept_name FROM department WHERE id=?", String.class, f.department())
                        .stream()
                        .findFirst()
                        .orElse(null));
        int id = f.id();
        if (id == 0) {
            id = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM employee", Integer.class);
            db.update("INSERT INTO employee VALUES(?,?,?,?,?,?)", id, name, f.department(), title, room,
                    f.fee());
        } else {
            String oldRoom = db.queryForList("SELECT room FROM employee WHERE id=?", String.class, id)
                                     .stream()
                                     .findFirst()
                                     .orElse(null);
            check(db.update(
                          "UPDATE employee SET title=?,room=?,fee=?,department_id=? WHERE id=? AND realname=?",
                          title, room, f.fee(), f.department(), id, name)
                            == 1,
                    "医生身份不可替换，请新增医生");
            db.update("UPDATE staff_account SET unit_name=?,revision=revision+1 WHERE doctor_id=? AND "
                      + "unit_name<>?",
                    unit, id, unit);
            if (!room.equals(oldRoom)) {
                db.update("""
                    INSERT INTO audit_event(register_id,actor,activity,created_at)
                    SELECT id,?,?,? FROM register WHERE doctor_id=? AND (visit_state='IN_VISIT' OR
                       (visit_state IN ('BOOKED','WAITING','CALLED') AND visit_day>=?))
                    """, a.signature(), "诊室变更 · " + name + " 调至 " + room, LocalDateTime.now(), id,
                        LocalDate.now());
                appointments.queueChanged();
            }
        }
        changed(a, "维护出诊医生 · " + name);
        return ok(id);
    }

    @PutMapping("/service")
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public RestBean<Object> service(@RequestBody Charge f) {
        Actor a = manager();
        submissions.gate();
        lifecycle.requireActive("service", f.id());
        String name = required(f.name(), 64, "项目"), destination = required(f.destination(), 50, "执行位置");
        check(Set.of("CHECK", "LAB", "TREAT").contains(required(f.kind(), 10, "类型")), "请选择医技类型");
        check(f.price() > 0 && f.price() <= 1000000, "项目价格应大于 0 且不超过 1 万元");
        if (f.id() == 0) {
            int id = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM medical_technology", Integer.class);
            db.update("INSERT INTO medical_technology VALUES(?,?,?,?,?)", id, name, f.kind(), f.price(),
                    destination);
        } else {
            String oldDestination = db.queryForList("SELECT destination FROM medical_technology WHERE id=?",
                                              String.class, f.id())
                                            .stream()
                                            .findFirst()
                                            .orElse(null);
            check(db.update("UPDATE medical_technology SET tech_name=?,tech_price=?,destination=? WHERE id=? "
                            + "AND "
                                  + "tech_type=?",
                          name, f.price(), destination, f.id(), f.kind())
                            == 1,
                    "项目类型不可替换");
            if (!destination.equals(oldDestination)) {
                db.update("""
                    INSERT INTO audit_event(register_id,actor,activity,created_at)
                    SELECT r.id,?,?,? FROM register r WHERE r.visit_state='IN_VISIT' AND EXISTS
                    (SELECT 1 FROM care_order o WHERE o.register_id=r.id AND o.kind=? AND o.item_id=?
                      AND o.order_state IN ('UNPAID','PAID'))
                    """, a.signature(), "执行地点变更 · " + name + " 请前往 " + destination,
                        LocalDateTime.now(), f.kind(), f.id());
            }
        }
        changed(a, "维护收费项目 · " + name);
        return ok(true);
    }

    @PutMapping("/article")
    @Transactional
    public RestBean<Object> article(@RequestBody Article f) {
        Actor a = manager();
        String title = required(f.title(), 50, "标题"), words = required(f.keywords(), 120, "关键词"),
               body = required(f.body(), 500, "正文");
        if (f.id() == 0)
            db.update("INSERT INTO service_guide(title,keywords,body,enabled) VALUES(?,?,?,?)", title, words,
                    body, f.enabled() ? 1 : 0);
        else
            check(db.update("UPDATE service_guide SET title=?,keywords=?,body=?,enabled=? WHERE id=?", title,
                          words, body, f.enabled() ? 1 : 0, f.id())
                            == 1,
                    "知识条目已变更");
        changed(a, (f.enabled() ? "发布" : "停用") + "导诊条目 · " + title);
        return ok(true);
    }

    @PutMapping("/settings")
    @Transactional
    public RestBean<Object> settings(@RequestBody Setting f) {
        Actor a = manager();
        submissions.gate();
        db.update("DELETE FROM hospital_setting WHERE setting_key IN ('notice','hotline')");
        db.update("INSERT INTO hospital_setting VALUES('notice',?),('hotline',?)",
                clean(f.notice(), 220, "公告"), clean(f.hotline(), 40, "服务电话"));
        changed(a, "更新就诊公告和服务电话");
        return ok(true);
    }
}
