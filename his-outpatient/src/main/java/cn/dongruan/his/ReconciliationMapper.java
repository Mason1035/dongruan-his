package cn.dongruan.his;

import java.time.*;
import java.util.List;
import org.apache.ibatis.annotations.*;

@Mapper
public interface ReconciliationMapper {
    record Entry(long id, LocalDate day, String scopeKey, String staffNo, String actor, long previousId,
            String ledgerIds, int lines, int paymentCount, int refundCount, long paidFen, long refundedFen,
            long cashFen, long countedFen, String note, LocalDateTime savedAt) {}

    String QUERY = """
        SELECT id,cash_day AS day_of_cash,scope_key,staff_no,actor,previous_id,ledger_ids,
            line_count,payment_count,refund_count,paid_fen,refunded_fen,cash_fen,counted_fen,note,saved_at
        FROM cash_reconciliation
        """;

    @Select(QUERY + " WHERE staff_no=#{staffNo} AND request_key=#{key}")
    Entry byRequest(String staffNo, String key);

    @Select(QUERY + " WHERE cash_day=#{day} AND scope_key=#{scope} ORDER BY id DESC LIMIT 20")
    List<Entry> latest(LocalDate day, String scope);

    @Insert("""
        INSERT INTO cash_reconciliation(cash_day,scope_key,staff_no,actor,request_key,previous_id,ledger_ids,
          line_count,payment_count,refund_count,paid_fen,refunded_fen,cash_fen,counted_fen,note,saved_at)
        VALUES(#{e.day},#{e.scopeKey},#{e.staffNo},#{e.actor},#{key},#{e.previousId},#{e.ledgerIds},
          #{e.lines},#{e.paymentCount},#{e.refundCount},#{e.paidFen},#{e.refundedFen},#{e.cashFen},
          #{e.countedFen},#{e.note},#{e.savedAt})
        """)
    void insert(Entry e, String key);
}
