package cn.dongruan.his;

import static cn.dongruan.his.common.Domain.Role.MANAGER;
import static cn.dongruan.his.OperationsController.ratio;
import cn.dongruan.his.common.Domain.Fault;
import cn.dongruan.his.common.RestBean;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** Aggregates only. Cash follows the settlement date. Clinical events follow their visit date. */
@RestController
@RequestMapping("/api/admin/operations")
public class OperationsBoardTrajectory {
    private final JdbcTemplate db;
    private final Access access;

    public OperationsBoardTrajectory(JdbcTemplate db, Access access) {
        this.db = db;
        this.access = access;
    }

    public record Department(int id, String name) {}
    public record Duration(long samples, BigDecimal minutes) {}
    public record Point(long visits, long arrived, long noShows, long cancelled, long waiting, long finished,
            long slotsUsed, long capacity, long requests, long converted, long offers, long expired,
            long grossFen, long refundFen, long netFen, long refundCount, Duration journey, Duration waitTime,
            Duration encounter, Duration imaging, Duration lab, Duration pharmacy) {}
    public record Day(LocalDate day, Point data) {}
    public record Workload(int doctorId, String name, int departmentId, String department, Point data) {}
    public record Channel(String name, long grossFen, long refundFen, long refundCount) {}
    public record Reference(LocalDate first, LocalDate last, long visits, long netFen, long settlements) {}
    public record Report(LocalDate first, LocalDate last, int departmentId, LocalDateTime generatedAt,
            List<Department> departments, Point summary, List<Day> daily, List<Workload> doctors,
            List<Channel> channels, Reference previous, Reference lastYear) {}

    private record Staff(int id, String name, int departmentId, String department, boolean active) {}
    private record Key(LocalDate day, int doctor) {}
    private static class Segment {
        long samples, seconds;
        void add(long n, long duration) { samples += n; seconds += duration; }
        void add(Segment other) { add(other.samples, other.seconds); }
        Duration average() { return new Duration(samples, ratio(seconds, samples * 60)); }
    }

    private static class Totals {
        long visits, arrived, noShows, cancelled, waiting, finished, slotsUsed, capacity;
        long requests, converted, offers, expired, gross, refunds, refundCount;
        final Segment journey = new Segment(), waitTime = new Segment(), encounter = new Segment(),
                imaging = new Segment(), lab = new Segment(), pharmacy = new Segment();

        void ledger(long positive, long negative, long count) {
            gross += positive;
            refunds += negative;
            refundCount += count;
        }
        void add(Totals t) {
            visits += t.visits;
            arrived += t.arrived;
            noShows += t.noShows;
            cancelled += t.cancelled;
            waiting += t.waiting;
            finished += t.finished;
            slotsUsed += t.slotsUsed;
            capacity += t.capacity;
            requests += t.requests;
            converted += t.converted;
            offers += t.offers;
            expired += t.expired;
            ledger(t.gross, t.refunds, t.refundCount);
            journey.add(t.journey);
            waitTime.add(t.waitTime);
            encounter.add(t.encounter);
            imaging.add(t.imaging);
            lab.add(t.lab);
            pharmacy.add(t.pharmacy);
        }
        Point point() {
            return new Point(visits, arrived, noShows, cancelled, waiting, finished, slotsUsed, capacity,
                    requests, converted, offers, expired, gross, refunds, gross - refunds, refundCount,
                    journey.average(), waitTime.average(), encounter.average(), imaging.average(), lab.average(),
                    pharmacy.average());
        }
    }

    private static Totals row(Map<Key, Totals> rows, ResultSet rs) throws SQLException {
        return rows.computeIfAbsent(new Key(rs.getDate(1).toLocalDate(), rs.getInt(2)), ignored -> new Totals());
    }

    private static final String VISITS = """
            SELECT v.visit_day,v.doctor_id,
                COUNT(CASE WHEN v.visit_state<>'CANCELLED' THEN 1 END),
                COUNT(CASE WHEN v.visit_state<>'CANCELLED' THEN v.reported_at END),
                COUNT(CASE WHEN v.visit_state='NO_SHOW' THEN 1 END),
                COUNT(CASE WHEN v.visit_state='CANCELLED' THEN 1 END),
                COUNT(CASE WHEN v.visit_state IN ('WAITING','CALLED') THEN 1 END),
                COUNT(CASE WHEN v.visit_state='FINISHED' THEN 1 END),
                COUNT(CASE WHEN v.visit_state='FINISHED' AND v.ended_at>=v.reported_at THEN 1 END),
                SUM(CASE WHEN v.visit_state='FINISHED' AND v.ended_at>=v.reported_at THEN
                    TIMESTAMPDIFF(SECOND,v.reported_at,v.ended_at) ELSE 0 END),
                COUNT(CASE WHEN v.visit_state<>'CANCELLED' AND v.started_at>=v.reported_at THEN 1 END),
                SUM(CASE WHEN v.visit_state<>'CANCELLED' AND v.started_at>=v.reported_at THEN
                    TIMESTAMPDIFF(SECOND,v.reported_at,v.started_at) ELSE 0 END),
                COUNT(CASE WHEN v.visit_state='FINISHED' AND v.ended_at>=v.started_at THEN 1 END),
                SUM(CASE WHEN v.visit_state='FINISHED' AND v.ended_at>=v.started_at THEN
                    TIMESTAMPDIFF(SECOND,v.started_at,v.ended_at) ELSE 0 END)
            FROM (
                SELECT r.visit_day,r.doctor_id,r.visit_state,r.started_at,r.ended_at,
                    CASE WHEN b.register_id IS NULL
                        AND r.visit_state IN ('WAITING','CALLED','IN_VISIT','FINISHED','EXPIRED')
                        THEN r.arrived_at ELSE b.checked_in_at END AS reported_at
                FROM register r JOIN employee e ON e.id=r.doctor_id
                LEFT JOIN visit_booking b ON b.register_id=r.id
                WHERE r.visit_day BETWEEN ? AND ? AND (?=0 OR e.department_id=?)
            ) v GROUP BY v.visit_day,v.doctor_id
            """;

    // One sample per paid item. Split drug lots must never duplicate an item or count returns as dispensing.
    private static final String SERVICES = """
            SELECT x.visit_day,x.doctor_id,x.kind,COUNT(*),SUM(TIMESTAMPDIFF(SECOND,x.paid,x.completed))
            FROM (
                SELECT r.visit_day,r.doctor_id,o.kind,o.id,MIN(p.created_at) AS paid,
                    CASE WHEN o.kind='RX' THEN MIN(t.created_at) ELSE o.updated_at END AS completed
                FROM register r JOIN employee e ON e.id=r.doctor_id JOIN care_order o ON o.register_id=r.id
                JOIN expense_records p ON p.register_id=r.id AND p.order_id=o.id AND p.amount>0 AND p.pay_state='SUCCESS'
                LEFT JOIN drug_transaction t ON o.kind='RX' AND t.order_id=o.id AND t.drug_id=o.item_id AND t.delta<0
                WHERE r.visit_day BETWEEN ? AND ? AND (?=0 OR e.department_id=?) AND r.visit_state<>'CANCELLED'
                  AND ((o.kind IN ('CHECK','LAB') AND o.order_state='DONE')
                    OR (o.kind='RX' AND o.order_state IN ('DONE','RETURNED')))
                GROUP BY r.visit_day,r.doctor_id,o.kind,o.id,o.updated_at
            ) x WHERE x.completed>=x.paid GROUP BY x.visit_day,x.doctor_id,x.kind
            """;

    private static final String WAITLIST = """
            SELECT w.visit_day,w.doctor_id,COUNT(*),
                COUNT(CASE WHEN w.wait_state='BOOKED' THEN 1 END),
                COUNT(CASE WHEN w.wait_state='OFFERED' THEN 1 END),
                COUNT(CASE WHEN w.wait_state='EXPIRED' THEN 1 END)
            FROM booking_wait w JOIN employee e ON e.id=w.doctor_id
            WHERE w.visit_day BETWEEN ? AND ? AND (?=0 OR e.department_id=?)
            GROUP BY w.visit_day,w.doctor_id
            """;
    private static final String SETTLEMENT = """
            FROM expense_records x JOIN register r ON r.id=x.register_id JOIN employee e ON e.id=r.doctor_id
            WHERE x.created_at>=? AND x.created_at<? AND (?=0 OR e.department_id=?) AND x.pay_state='SUCCESS'
            """;
    private static final String CHANNELS = """
            SELECT CAST(x.created_at AS DATE),r.doctor_id,x.pay_channel,
                SUM(CASE WHEN x.amount>0 THEN x.amount ELSE 0 END),
                SUM(CASE WHEN x.amount<0 THEN -x.amount ELSE 0 END),
                COUNT(CASE WHEN x.amount<0 THEN 1 END)
            """ + SETTLEMENT + """
            GROUP BY CAST(x.created_at AS DATE),r.doctor_id,x.pay_channel
            """;

    private Reference reference(LocalDate first, LocalDate last, int dept) {
        Long visits = db.queryForObject("""
            SELECT COUNT(*) FROM register r JOIN employee e ON e.id=r.doctor_id
            WHERE r.visit_day BETWEEN ? AND ? AND (?=0 OR e.department_id=?) AND r.visit_state<>'CANCELLED'
            """, Long.class, first, last, dept, dept);
        return db.queryForObject("SELECT COALESCE(SUM(x.amount),0),COUNT(*) " + SETTLEMENT,
                (rs,i) -> new Reference(first,last,visits,rs.getLong(1),rs.getLong(2)),
                first.atStartOfDay(),last.plusDays(1).atStartOfDay(),dept,dept);
    }

    private void capacity(Map<Key, Totals> rows, Map<Integer, Staff> staff, LocalDate first, LocalDate last,
            LocalDate today, int departmentId) {
        // Mirror ScheduleMapper's 36-place fallback only for an active current or upcoming session.
        // Past defaults cannot be reconstructed from today's roster. Missing historical quotas stay unknown.
        Map<Key,Integer> quota = new HashMap<>();
        db.query("""
            SELECT s.visit_day,s.doctor_id,s.quota FROM scheduling s JOIN employee e ON e.id=s.doctor_id
            WHERE s.visit_day BETWEEN ? AND ? AND (?=0 OR e.department_id=?)
            """, (RowCallbackHandler) rs -> {
                quota.put(new Key(rs.getDate(1).toLocalDate(),rs.getInt(2)),rs.getInt(3));
            }, first,last,departmentId,departmentId);
        db.query("""
            SELECT c.visit_day,c.doctor_id FROM clinic_closure c JOIN employee e ON e.id=c.doctor_id
            WHERE c.visit_day BETWEEN ? AND ? AND (?=0 OR e.department_id=?) AND c.suspended=1
            """, (RowCallbackHandler) rs -> {
                quota.put(new Key(rs.getDate(1).toLocalDate(),rs.getInt(2)),0);
            }, first,last,departmentId,departmentId);
        for (LocalDate day=first; !day.isAfter(last); day=day.plusDays(1)) {
            for (var employee : staff.values()) {
                if (!day.isBefore(today) && !employee.active()) continue;
                Key key = new Key(day,employee.id());
                int open = quota.getOrDefault(key, day.isBefore(today) ? 0 : 36);
                if (open<=0) continue;
                var t = rows.computeIfAbsent(key, ignored -> new Totals());
                t.capacity = open;
                t.slotsUsed = t.visits;
            }
        }
    }

    @GetMapping("/trajectory")
    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public RestBean<Report> trajectory(HttpServletRequest request, @RequestParam LocalDate first,
            @RequestParam LocalDate last, @RequestParam(defaultValue="0") int departmentId) {
        access.current(request).require(MANAGER);
        long days = ChronoUnit.DAYS.between(first,last) + 1;
        if (first.isBefore(LocalDate.of(1001,1,1)) || last.isAfter(LocalDate.of(9999,12,30))
                || days < 1 || days > 31)
            throw new Fault(400,"请选择连续 1 至 31 天的统计区间");
        var now = LocalDateTime.now();
        var departments = db.query("""
            SELECT DISTINCT d.id,d.dept_name FROM department d JOIN employee e ON e.department_id=d.id ORDER BY d.id
            """, (rs,i) -> new Department(rs.getInt(1),rs.getString(2)));
        if (departmentId!=0 && departments.stream().noneMatch(d -> d.id()==departmentId))
            throw new Fault(400,"请选择已有的门诊科室");
        Map<Integer, Staff> staff = new LinkedHashMap<>();
        db.query("""
            SELECT e.id,e.realname,d.id,d.dept_name,
              CASE WHEN EXISTS (SELECT 1 FROM staff_account s WHERE s.doctor_id=e.id AND s.enabled=1 AND s.role_code='DOCTOR')
              AND NOT EXISTS (SELECT 1 FROM directory_state x WHERE x.item_type='doctor' AND x.item_id=e.id AND x.archived=1)
              AND NOT EXISTS (SELECT 1 FROM directory_state x WHERE x.item_type='department' AND x.item_id=d.id AND x.archived=1)
              THEN 1 ELSE 0 END
            FROM employee e JOIN department d ON d.id=e.department_id
            WHERE (?=0 OR d.id=?) ORDER BY e.id
            """, (RowCallbackHandler) rs -> {
                var row = new Staff(rs.getInt(1),rs.getString(2),rs.getInt(3),rs.getString(4),rs.getBoolean(5));
                staff.put(row.id(),row);
            }, departmentId,departmentId);

        Map<Key, Totals> rows = new HashMap<>();
        Object[] args = {first,last,departmentId,departmentId};
        db.query(VISITS, (RowCallbackHandler) rs -> {
            var t = row(rows,rs);
            t.visits = rs.getLong(3);
            t.arrived = rs.getLong(4);
            t.noShows = rs.getLong(5);
            t.cancelled = rs.getLong(6);
            t.waiting = rs.getLong(7);
            t.finished = rs.getLong(8);
            t.journey.add(rs.getLong(9),rs.getLong(10));
            t.waitTime.add(rs.getLong(11),rs.getLong(12));
            t.encounter.add(rs.getLong(13),rs.getLong(14));
        }, args);
        db.query(SERVICES, (RowCallbackHandler) rs -> {
            var t = row(rows,rs);
            Segment segment = switch(rs.getString(3)) {
                case "CHECK" -> t.imaging;
                case "LAB" -> t.lab;
                case "RX" -> t.pharmacy;
                default -> throw new SQLException("医嘱类型无效");
            };
            segment.add(rs.getLong(4),rs.getLong(5));
        }, args);
        db.query(WAITLIST, (RowCallbackHandler) rs -> {
            var t = row(rows,rs);
            t.requests = rs.getLong(3);
            t.converted = rs.getLong(4);
            t.offers = rs.getLong(5);
            t.expired = rs.getLong(6);
        }, args);
        Map<String,Totals> channels = new TreeMap<>();
        db.query(CHANNELS, (RowCallbackHandler) rs -> {
            long received=rs.getLong(4), returned=rs.getLong(5), count=rs.getLong(6);
            row(rows,rs).ledger(received,returned,count);
            channels.computeIfAbsent(rs.getString(3), ignored -> new Totals()).ledger(received,returned,count);
        }, first.atStartOfDay(),last.plusDays(1).atStartOfDay(),departmentId,departmentId);
        capacity(rows,staff,first,last,now.toLocalDate(),departmentId);

        Totals sum = new Totals();
        Map<LocalDate,Totals> dates = new TreeMap<>();
        first.datesUntil(last.plusDays(1)).forEach(day -> dates.put(day,new Totals()));
        Map<Integer,Totals> doctors = new TreeMap<>();
        rows.forEach((key,t) -> {
            sum.add(t);
            dates.get(key.day()).add(t);
            doctors.computeIfAbsent(key.doctor(), ignored -> new Totals()).add(t);
        });
        List<Workload> workloads = new ArrayList<>();
        doctors.forEach((id,t) -> {
            var s = staff.get(id);
            if (s!=null) workloads.add(new Workload(id,s.name(),s.departmentId(),s.department(),t.point()));
        });
        workloads.sort(Comparator.comparingLong((Workload d) -> d.data().visits()).reversed());
        return new RestBean<>(new Report(first,last,departmentId,now,departments,sum.point(),
                dates.entrySet().stream().map(e -> new Day(e.getKey(),e.getValue().point())).toList(),
                workloads,channels.entrySet().stream().map(e -> new Channel(e.getKey(),e.getValue().gross,
                        e.getValue().refunds,e.getValue().refundCount)).toList(),
                reference(first.minusDays(days),first.minusDays(1),departmentId),
                reference(first.minusYears(1),last.minusYears(1),departmentId)));
    }
}
