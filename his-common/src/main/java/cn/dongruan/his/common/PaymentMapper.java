package cn.dongruan.his.common;

import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.*;

/** Pending attempts and completed receipts share the same immutable merchant number. */
@Mapper
public interface PaymentMapper {
    record Trade(String tradeNo, long registerId, long orderId, int amount, String method, String actor,
            String payChannel, String payState, String gatewayNo, String originalNo, String label, String reason,
            LocalDateTime issuedAt, LocalDateTime expiresAt, LocalDateTime createdAt, String bundleNo) {}

    String FIELDS = """
        SELECT trade_no,register_id,order_id,amount,method,actor,pay_channel,pay_state,
               gateway_no,COALESCE(original_no, (SELECT source_no FROM registration_credit c WHERE c.refund_no=expense_records.trade_no)) AS original_no,
               label,reason,issued_at,expires_at,created_at,
               (SELECT b.bundle_no FROM payment_bundle b
                  WHERE b.trade_no=COALESCE(expense_records.original_no, expense_records.trade_no)) AS bundle_no
        FROM expense_records
        """;

    @Select(FIELDS + " WHERE trade_no=#{no}") Trade get(String no);

    @Select(FIELDS + " WHERE trade_no=#{no} FOR UPDATE") Trade lock(String no);

    @Select(FIELDS + " WHERE request_key=#{key}") Trade byRequest(String key);

    @Insert("INSERT INTO registration_credit(refund_no,source_no) VALUES(#{refund},#{source})")
    void credit(String refund, String source);

    @Insert("INSERT INTO payment_bundle(trade_no,bundle_no,order_id) VALUES(#{line},#{bundle},#{orderId})")
    void group(String line, String bundle, long orderId);

    @Select("SELECT bundle_no FROM payment_bundle WHERE trade_no=#{line}") String parent(String line);

    String PARTS = FIELDS + """
        WHERE trade_no IN (SELECT trade_no FROM payment_bundle WHERE bundle_no=#{bundle})
        ORDER BY id
        """;
    @Select(PARTS) List<Trade> parts(String bundle);
    @Select(PARTS + " FOR UPDATE") List<Trade> lockParts(String bundle);

    @Select("SELECT count(*) FROM expense_records WHERE active_order=#{id}") int pending(long id);

    @Insert("""
        INSERT INTO expense_records(trade_no,register_id,order_id,amount,method,actor,pay_channel,pay_state,
            request_key,active_order,issued_at,expires_at,created_at,label)
        VALUES(#{t.tradeNo},#{t.registerId},#{t.orderId},#{t.amount},#{t.method},#{t.actor},#{t.payChannel},
            'PENDING',#{key},#{activeOrder},#{t.issuedAt},#{t.expiresAt},#{t.issuedAt},#{t.label})
        """) void start(@Param("t") Trade t, @Param("key") String key, @Param("activeOrder") Long activeOrder);

    @Update("""
        UPDATE expense_records SET pay_state=#{state},gateway_no=#{gatewayNo},register_id=#{registerId},
            active_order=NULL,reason=#{reason},created_at=#{now}
        WHERE trade_no=#{no} AND pay_state='PENDING'
        """)
    int resolve(String no, String state, String gatewayNo, long registerId, String reason, LocalDateTime now);

    @Update("""
        UPDATE expense_records SET pay_state='CANCELLED',active_order=NULL,reason='医嘱已作废',created_at=#{now}
        WHERE pay_state='PENDING' AND (active_order=#{orderId} OR trade_no IN (
            SELECT b.trade_no FROM payment_bundle b JOIN payment_bundle m ON b.bundle_no=m.bundle_no
            WHERE m.order_id=#{orderId}))
        """) int voidPayment(long orderId, LocalDateTime now);

    @Update("""
        UPDATE expense_records SET pay_state='CANCELLED',active_order=NULL,reason='登录结束，未收款',created_at=#{now}
        WHERE pay_state='PENDING' AND (trade_no=#{no} OR trade_no IN (
            SELECT trade_no FROM payment_bundle WHERE bundle_no=#{no}))
        """) int abandon(String no, LocalDateTime now);

    @Update("""
        UPDATE expense_records SET pay_state='EXPIRED',active_order=NULL,reason='支付单超时，未收款',created_at=#{now}
        WHERE pay_state='PENDING' AND expires_at<=#{now}
        """) int expire(LocalDateTime now);

    @Insert("""
        INSERT INTO expense_records(trade_no,register_id,order_id,amount,method,actor,pay_channel,pay_state,
            gateway_no,original_no,issued_at,created_at,label)
        VALUES(#{tradeNo},#{registerId},#{orderId},#{amount},#{method},#{actor},#{payChannel},'SUCCESS',
            #{gatewayNo},#{originalNo},#{issuedAt},#{createdAt},#{label})
        """) void refund(Trade credit);

    @Select("<script>" + FIELDS + """
         WHERE
         <choose>
           <when test="settled">pay_state='SUCCESS' AND created_at >= #{start} AND created_at &lt; #{end}</when>
           <otherwise>issued_at >= #{start} AND issued_at &lt; #{end}</otherwise>
         </choose>
         <if test="term != ''">
           AND (LOCATE(#{term}, UPPER(trade_no)) > 0 OR LOCATE(#{term}, UPPER(gateway_no)) > 0
                OR LOCATE(#{term}, UPPER(original_no)) > 0
                OR COALESCE(original_no,trade_no) IN (SELECT trade_no FROM payment_bundle WHERE LOCATE(#{term},UPPER(bundle_no)) > 0)
                OR trade_no IN (SELECT refund_no FROM registration_credit WHERE LOCATE(#{term},UPPER(source_no)) > 0) OR LOCATE(#{term}, UPPER(label)) > 0)
         </if>
         <if test="channel != ''">AND pay_channel=#{channel}</if>
         <choose>
           <when test="state == 'REFUND'">AND amount &lt; 0 AND pay_state='SUCCESS'</when>
           <when test="state != ''">AND pay_state=#{state} AND amount > 0</when>
         </choose>
         ORDER BY id DESC LIMIT #{size} OFFSET #{offset}
         </script>
        """)
    List<Trade> attempts(LocalDateTime start, LocalDateTime end, int offset, int size, String term, String channel,
            String state, boolean settled);
}
