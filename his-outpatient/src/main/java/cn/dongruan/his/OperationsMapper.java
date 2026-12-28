package cn.dongruan.his;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

/** Aggregate within the database. No cards, notes, trade references or audit text leave these queries. */
@Mapper
public interface OperationsMapper {
    record Workload(int doctorId, String doctor, String title, int departmentId, String department, long visits,
            long arrived, long noShows, long booked, long waiting, long inVisit, long started,
            long completed, long cancelled, long waitSamples, long waitSeconds) {}
    record VisitHour(Integer arrivalHour, Integer startHour, long visits) {}
    record CashHour(int hour, long grossFen, long refundFen, long failed, long expired,
            long cancelled, long pending, long refunds, long unmatchedRefunds) {}
    record DrugUsage(int id, String name, String spec, String unit, long dispensed, long returned,
            long consumed) {}
    record Audit(long business, long identity, long failedLogins) {}

    // A new appointment's arrived_at is the booking timestamp. Only legacy walk-ins used it for check-in.
    String VISITS = """
        SELECT r.visit_day,r.doctor_id,r.visit_state,r.started_at,
          CASE WHEN b.register_id IS NULL AND r.visit_state IN ('WAITING','CALLED','IN_VISIT','FINISHED','EXPIRED')
               THEN r.arrived_at ELSE b.checked_in_at END AS reported_at
        FROM register r LEFT JOIN visit_booking b ON b.register_id=r.id WHERE r.visit_day BETWEEN #{first} AND #{last}
        """;

    @Select("""
        SELECT v.doctor_id,e.realname,e.title,d.id,d.dept_name,
          COUNT(CASE WHEN v.visit_state!='CANCELLED' THEN 1 END),
          COUNT(CASE WHEN v.visit_state!='CANCELLED' THEN v.reported_at END),
          COUNT(CASE WHEN v.visit_state='NO_SHOW' THEN 1 END),
          COUNT(CASE WHEN v.visit_state='BOOKED' THEN 1 END),
          COUNT(CASE WHEN v.visit_state IN ('CALLED','WAITING') THEN 1 END),
          COUNT(CASE WHEN v.visit_state='IN_VISIT' THEN 1 END),
          COUNT(CASE WHEN v.visit_state!='CANCELLED' THEN v.started_at END),
          COUNT(CASE WHEN v.visit_state='FINISHED' THEN 1 END),
          COUNT(CASE WHEN v.visit_state='CANCELLED' THEN 1 END),
          COUNT(CASE WHEN v.visit_state!='CANCELLED' AND v.started_at>=v.reported_at THEN 1 END),
          SUM(CASE WHEN v.visit_state!='CANCELLED' AND v.started_at>=v.reported_at
              THEN TIMESTAMPDIFF(SECOND,v.reported_at,v.started_at) ELSE 0 END)
        FROM (
        """ + VISITS + """
        ) v JOIN employee e ON e.id=v.doctor_id JOIN department d ON d.id=e.department_id
        GROUP BY v.doctor_id,e.realname,e.title,d.id,d.dept_name
        """)
    List<Workload> workloads(LocalDate first, LocalDate last);

    @Select("""
        SELECT HOUR(v.reported_at),HOUR(v.started_at),COUNT(*) FROM (
        """ + VISITS + """
        ) v WHERE v.visit_state!='CANCELLED'
        GROUP BY HOUR(v.reported_at),HOUR(v.started_at)
        """)
    List<VisitHour> visitHours(LocalDate first, LocalDate last);

    String REFUND_JOINS = """
        FROM expense_records e LEFT JOIN registration_credit c ON c.refund_no=e.trade_no
        LEFT JOIN expense_records p ON p.trade_no=COALESCE(c.source_no,e.original_no)
        """;
    String INVALID_SOURCE = """
        (p.id IS NULL OR p.pay_state!='SUCCESS' OR p.amount<=0 OR p.order_id!=e.order_id
          OR p.register_id!=e.register_id OR p.pay_channel!=e.pay_channel
          OR (c.refund_no IS NULL AND p.amount!=-e.amount))
        """;

    // created_at is updated at settlement. A bundle has one row per item and no additional parent receipt.
    // Partial registration credits can have more than one reversal per charge, without original_no.
    @Select("""
        SELECT HOUR(e.created_at),
          SUM(CASE WHEN e.pay_state='SUCCESS' AND e.amount>0 THEN e.amount ELSE 0 END),
          SUM(CASE WHEN e.pay_state='SUCCESS' AND e.amount<0 THEN -e.amount ELSE 0 END),
          COUNT(CASE WHEN e.pay_state='FAILED' THEN 1 END),
          COUNT(CASE WHEN e.pay_state='EXPIRED' THEN 1 END),
          COUNT(CASE WHEN e.pay_state='CANCELLED' THEN 1 END),
          COUNT(CASE WHEN e.pay_state='PENDING' THEN 1 END),
          COUNT(CASE WHEN e.pay_state='SUCCESS' AND e.amount<0 THEN 1 END),
          COUNT(CASE WHEN e.pay_state='SUCCESS' AND e.amount<0 AND e.pay_channel!='LEGACY'
            AND c.refund_no IS NULL AND
        """ + INVALID_SOURCE + " THEN 1 END) " + REFUND_JOINS + """
        WHERE e.created_at>=#{start} AND e.created_at<#{end} GROUP BY HOUR(e.created_at)
        """)
    List<CashHour> cashHours(LocalDateTime start, LocalDateTime end);

    // A physical prescription movement has an order_id. Receipts, losses and counts have none.
    @Select("""
        SELECT d.id,d.drug_name,d.drug_format,d.drug_unit,
          SUM(CASE WHEN t.delta<0 THEN -t.delta ELSE 0 END),
          SUM(CASE WHEN t.delta>0 THEN t.delta ELSE 0 END),-SUM(t.delta) AS consumed
        FROM drug_transaction t JOIN drug_info d ON d.id=t.drug_id
        WHERE t.created_at>=#{start} AND t.created_at<#{end} AND t.order_id IS NOT NULL
        GROUP BY d.id,d.drug_name,d.drug_format,d.drug_unit ORDER BY consumed DESC,d.id
        """)
    List<DrugUsage> drugUsage(LocalDateTime start, LocalDateTime end);

    @Select("""
        SELECT (SELECT COUNT(*) FROM audit_event WHERE created_at>=#{start} AND created_at<#{end}),
          COUNT(*),COUNT(CASE WHEN action_name='登录失败' THEN 1 END)
        FROM identity_event WHERE happened_at>=#{start} AND happened_at<#{end}
        """)
    Audit audit(LocalDateTime start, LocalDateTime end);
}
