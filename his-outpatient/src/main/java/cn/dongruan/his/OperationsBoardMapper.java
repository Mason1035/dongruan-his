package cn.dongruan.his;

import static cn.dongruan.his.OperationsMapper.*;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface OperationsBoardMapper {
    record Visits(LocalDate day, long total, long arrived, long noShows, long seconds, long samples) {}
    record Settlement(LocalDate day, long gross, long refunded, long transactions, long refunds) {}
    record Revenue(int doctorId, String doctor, String title, int departmentId, String department, long net,
            long refunded) {}
    record Drug(int id, long dispensed, long returned, long amountFen) {}
    record Refund(LocalDateTime occurredAt, String department, long amount, String mismatch) {}

    @Select("""
        SELECT v.visit_day,COUNT(*),COUNT(v.reported_at),
          COUNT(CASE WHEN v.visit_state='NO_SHOW' THEN 1 END),
          SUM(CASE WHEN v.started_at>=v.reported_at
              THEN TIMESTAMPDIFF(SECOND,v.reported_at,v.started_at) ELSE 0 END),
          COUNT(CASE WHEN v.started_at>=v.reported_at THEN 1 END)
        FROM (
        """ + VISITS + """
        ) v WHERE v.visit_state!='CANCELLED' GROUP BY v.visit_day
        """)
    List<Visits> visits(LocalDate first, LocalDate last);

    @Select("""
        SELECT TIMESTAMPDIFF(SECOND,v.reported_at,v.started_at) AS seconds_waited
        FROM (
        """ + VISITS + """
        ) v WHERE v.visit_state!='CANCELLED' AND v.started_at>=v.reported_at ORDER BY seconds_waited
        """)
    List<Long> waits(LocalDate first, LocalDate last);

    @Select("""
        SELECT CAST(created_at AS DATE),
          SUM(CASE WHEN amount>0 THEN amount ELSE 0 END),SUM(CASE WHEN amount<0 THEN -amount ELSE 0 END),
          COUNT(*),COUNT(CASE WHEN amount<0 THEN 1 END)
        FROM expense_records WHERE pay_state='SUCCESS' AND created_at>=#{start} AND created_at<#{end}
        GROUP BY CAST(created_at AS DATE)
        """)
    List<Settlement> settlements(LocalDateTime start, LocalDateTime end);

    // A refund can fall in a later period than the original visit, even when this doctor now has no visits.
    @Select("""
        SELECT r.doctor_id,e.realname,e.title,d.id,d.dept_name,SUM(x.amount),
          SUM(CASE WHEN x.amount<0 THEN -x.amount ELSE 0 END)
        FROM expense_records x JOIN register r ON r.id=x.register_id
        JOIN employee e ON e.id=r.doctor_id JOIN department d ON d.id=e.department_id
        WHERE x.pay_state='SUCCESS' AND x.created_at>=#{start} AND x.created_at<#{end}
        GROUP BY r.doctor_id,e.realname,e.title,d.id,d.dept_name
        """)
    List<Revenue> revenues(LocalDateTime start, LocalDateTime end);

    // The original prescription unit price (already in fen) values each movement, including later returns.
    @Select("""
        SELECT t.drug_id,SUM(CASE WHEN t.delta<0 THEN -t.delta ELSE 0 END),
          SUM(CASE WHEN t.delta>0 THEN t.delta ELSE 0 END),-SUM(CAST(t.delta AS DECIMAL(20,0))*o.unit_price)
        FROM drug_transaction t JOIN care_order o ON o.id=t.order_id AND o.item_id=t.drug_id AND o.kind='RX'
        WHERE t.created_at>=#{start} AND t.created_at<#{end} GROUP BY t.drug_id
        """)
    List<Drug> drugs(LocalDateTime start, LocalDateTime end);

    // Only discrepancies backed by posted receipts or a missing stock reversal are flagged.
    // Count earlier registration credits as well, even when they predate the report interval.
    @Select("""
        SELECT e.created_at,COALESCE(d.dept_name,'未关联科室'),-e.amount,
          CASE WHEN
        """ + INVALID_SOURCE + """
            THEN 'SOURCE'
            WHEN c.refund_no IS NOT NULL AND (
              SELECT SUM(-x.amount) FROM registration_credit l JOIN expense_records x ON x.trade_no=l.refund_no
              WHERE l.source_no=c.source_no AND x.pay_state='SUCCESS' AND x.id<=e.id
            )>p.amount THEN 'OVER'
            WHEN o.kind='RX' AND o.order_state='RETURNED' AND (
              SELECT COALESCE(SUM(t.delta),0) FROM drug_transaction t
              WHERE t.order_id=e.order_id AND t.drug_id=o.item_id AND t.delta>0
            )!=o.quantity THEN 'RETURN'
            ELSE NULL END AS mismatch
        """ + REFUND_JOINS + """
        LEFT JOIN register r ON r.id=e.register_id LEFT JOIN employee m ON m.id=r.doctor_id
        LEFT JOIN department d ON d.id=m.department_id
        LEFT JOIN care_order o ON o.id=e.order_id AND o.register_id=e.register_id
        WHERE e.created_at>=#{start} AND e.created_at<#{end} AND e.pay_state='SUCCESS'
          AND e.amount<0 AND e.pay_channel!='LEGACY' ORDER BY e.created_at DESC,e.id DESC
        """)
    List<Refund> refunds(LocalDateTime start, LocalDateTime end);
}
