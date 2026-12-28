package cn.dongruan.his;

import static cn.dongruan.his.common.Domain.*;

import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** The original rows stay available to the visit, receipt and order history joins. */
@Component
public class DirectoryLifecycle {
    private final JdbcTemplate db;

    public DirectoryLifecycle(JdbcTemplate db) {
        this.db = db;
    }

    public record Change(String kind, int id, Boolean archived, Integer revision) {}

    List<Change> states() {
        return db.query("SELECT item_type,item_id,archived,revision FROM directory_state",
                (row, n) -> new Change(row.getString(1), row.getInt(2), row.getBoolean(3), row.getInt(4)));
    }

    void requireActive(String kind, int id) {
        if (id > 0)
            check(db.queryForObject("""
            SELECT COUNT(*) FROM directory_state WHERE item_type=? AND item_id=? AND archived=1
            """, Integer.class, kind, id) == 0, "目录已停用，请刷新后核对或先恢复");
    }

    private void departmentClear(int id) {
        check(db.queryForObject("""
            SELECT COUNT(*) FROM employee e WHERE e.department_id=? AND NOT EXISTS (
                SELECT 1 FROM directory_state x WHERE x.item_type='doctor' AND x.item_id=e.id AND x.archived=1)
            """, Integer.class, id) == 0, "本科室还有出诊医生，请先调整所属科室或停用医生");
    }

    private void doctorClear(int id) {
        check(db.queryForObject("""
            SELECT COUNT(*) FROM register WHERE doctor_id=? AND visit_state IN ('BOOKED','WAITING','CALLED','IN_VISIT')
            """, Integer.class, id) == 0, "该医生还有预约或未结束的就诊，请先处理后再停用");
    }

    private void serviceClear(int id) {
        check(db.queryForObject("""
            SELECT COUNT(*) FROM care_order WHERE item_id=? AND kind IN ('CHECK','LAB','TREAT')
              AND order_state IN ('UNPAID','PAID')
            """, Integer.class, id) == 0,
                "该项目还有待缴费或待执行的医嘱，请先处理后再停用");
    }

    // The caller holds work_lock, shared with new visits and medical orders.
    String change(Change f) {
        int id = f.id();
        check(f.kind() != null && id > 0 && f.archived() != null && f.revision() != null && f.revision() >= 0,
                "请刷新目录后选择有效的操作");
        String query = switch (f.kind()) {
            case "department" -> "SELECT dept_name FROM department WHERE id=?";
            case "doctor" -> "SELECT realname FROM employee WHERE id=?";
            case "service" -> "SELECT tech_name FROM medical_technology WHERE id=?";
            default -> throw new Fault(400, "目录类型不正确");
        };
        String name = found(db.queryForList(query, String.class, id).stream().findFirst().orElse(null));
        var current =
                db.query("""
            SELECT archived,revision FROM directory_state WHERE item_type=? AND item_id=?
            """,
                          (row, n) -> new Change(f.kind(), id, row.getBoolean(1), row.getInt(2)), f.kind(), id)
                        .stream()
                        .findFirst()
                        .orElse(new Change(f.kind(), id, false, 0));
        check(f.revision().equals(current.revision()) && !current.archived().equals(f.archived()),
                "目录状态已改变，请刷新后核对");

        String label = switch (f.kind()) {
            case "department" -> {
                if (f.archived())
                    departmentClear(id);
                yield "科室";
            }
            case "doctor" -> {
                if (f.archived())
                    doctorClear(id);
                else
                    requireActive("department",
                            db.queryForObject(
                                    "SELECT department_id FROM employee WHERE id=?", Integer.class, id));
                yield "出诊医生";
            }
            default -> {
                if (f.archived())
                    serviceClear(id);
                yield "收费项目";
            }
        };
        if (current.revision() == 0)
            db.update("INSERT INTO directory_state(item_type,item_id,archived,revision) VALUES(?,?,1,1)",
                    f.kind(), id);
        else
            check(db.update("""
                UPDATE directory_state SET archived=?,revision=revision+1 WHERE item_type=? AND item_id=? AND revision=?
                """, f.archived() ? 1 : 0, f.kind(), id, f.revision()) == 1,
                    "目录状态已改变，请刷新后核对");
        return (f.archived() ? "停用" : "恢复") + label + " · " + name + " #" + id;
    }
}
