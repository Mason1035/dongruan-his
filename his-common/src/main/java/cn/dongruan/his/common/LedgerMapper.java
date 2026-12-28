package cn.dongruan.his.common;

import static cn.dongruan.his.common.Domain.*;
import java.time.*;
import java.util.*;
import org.apache.ibatis.annotations.*;

@Mapper
public interface LedgerMapper {
    // Only settled charges and compensating refunds are receipts.
    String LEDGER = """
        SELECT e.id,e.register_id,e.order_id,e.amount,e.method,e.actor,e.created_at,
               e.trade_no,e.pay_channel,e.gateway_no,COALESCE(e.original_no,credit.source_no) AS original_no,p.real_name,
               CASE WHEN e.order_id=0 THEN '挂号费' ELSE COALESCE(o.item_name,'历史项目') END AS item_name,bundle.bundle_no,paid.actor AS source_actor
        FROM expense_records e
        JOIN register r ON r.id=e.register_id
        LEFT JOIN payment_bundle bundle ON bundle.trade_no=COALESCE(e.original_no,e.trade_no)
        LEFT JOIN registration_credit credit ON credit.refund_no=e.trade_no
        LEFT JOIN expense_records paid ON e.amount < 0 AND paid.amount > 0
             AND paid.register_id=e.register_id AND paid.order_id=e.order_id AND paid.pay_state='SUCCESS'
             AND COALESCE(paid.trade_no, CONCAT('LEGACY-',paid.id))=COALESCE(e.original_no,credit.source_no)
        JOIN patient p ON p.id=r.patient_id
        LEFT JOIN care_order o ON o.id=e.order_id AND o.register_id=e.register_id
        WHERE e.pay_state='SUCCESS'
        """;

    @Select(LEDGER + " AND e.register_id=#{id} ORDER BY e.created_at DESC,e.id DESC")
    List<Receipt> receipts(long id);

    @Select(LEDGER + " AND e.created_at>=#{start} AND e.created_at<#{end} ORDER BY e.created_at DESC,e.id DESC")
    List<Receipt> ledger(LocalDateTime start, LocalDateTime end);

    @Select("""
        SELECT CAST(created_at AS DATE) AS pay_day, SUM(amount) AS total
        FROM expense_records WHERE pay_state='SUCCESS' AND created_at>=#{start} AND created_at<#{end}
        GROUP BY CAST(created_at AS DATE)
        """)
    List<Tally> revenue(LocalDateTime start, LocalDateTime end);
}
