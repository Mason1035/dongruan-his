package cn.dongruan.his.drugstore;

import java.time.*;
import java.util.List;
import org.apache.ibatis.annotations.*;

@Mapper
public interface StockMapper {
    record Movement(long id, int drugId, Long orderId, int delta, String reason, String actor,
            LocalDateTime createdAt) {}

    @Insert("""
        INSERT INTO drug_inventory(drug_id,quantity,threshold_qty,expiration_date)
        VALUES(#{id},0,#{threshold},#{expiry})
        """) void initialize(int id, int threshold, LocalDate expiry);

    @Update("UPDATE drug_inventory SET threshold_qty=#{threshold} WHERE drug_id=#{id}")
    void threshold(int id, int threshold);

    @Update("""
        UPDATE drug_inventory SET quantity=quantity+#{delta}
        WHERE drug_id=#{drugId} AND quantity+#{delta} BETWEEN 0 AND 1000000
        """) int adjust(int drugId, int delta);

    record Batch(long id, int drugId, String code, LocalDate expiresOn, int quantity, long lastMovementId) {}
    record Portion(long batchId, int quantity) {}
    record Breakdown(long movementId, String code, LocalDate expiry, int delta) {}
    // MyBatis fills the generated movement ID, separate from the immutable command.
    final class MovementKey {
        public long id;
        public final Movement movement;
        MovementKey(Movement movement) {
            this.movement = movement;
        }
    }

    @Insert("""
        INSERT INTO drug_transaction(drug_id,order_id,delta,reason,actor,created_at)
        VALUES(#{movement.drugId},#{movement.orderId},#{movement.delta},#{movement.reason},#{movement.actor},#{movement.createdAt})
        """) @Options(useGeneratedKeys = true, keyColumn = "id", keyProperty = "id") void log(MovementKey row);

    record History(long id, int drugId, Long orderId, int delta, String reason, String actor,
            LocalDateTime createdAt, Long purchaseId, String supplierName, String deliveryNo,
            Long countId, Integer bookQty, Integer countedQty, String drugCode, String drugName, String drugUnit) {}
    @Select("""
        SELECT t.id,t.drug_id,t.order_id,t.delta,t.reason,t.actor,t.created_at,p.id AS purchase_id,
          p.supplier_name,p.delivery_no,c.id AS count_id,c.book_qty,c.counted_qty,
          d.drug_code,d.drug_name,d.drug_unit
        FROM drug_transaction t LEFT JOIN drug_info d ON d.id=t.drug_id
        LEFT JOIN drug_purchase_line l ON l.movement_id=t.id
        LEFT JOIN drug_purchase p ON l.purchase_id=p.id LEFT JOIN drug_stocktake c ON c.movement_id=t.id
        ORDER BY t.id DESC LIMIT 500
        """)
    List<History> movements();

    String BATCHES = """
        SELECT b.id,b.drug_id,b.batch_code AS code,b.expires_on,b.quantity,
          COALESCE((SELECT MAX(e.movement_id) FROM drug_batch_entry e WHERE e.batch_id=b.id),0) AS last_movement_id
        FROM drug_batch b WHERE b.drug_id=#{id} ORDER BY b.expires_on,b.id
        """;
    @Select(BATCHES) List<Batch> batches(int id);
    @Select(BATCHES + " FOR UPDATE") List<Batch> lockBatches(int id);
    @Insert("INSERT INTO drug_batch(drug_id,batch_code,expires_on,quantity) "
            + "VALUES(#{drugId},#{code},#{expiry},0)")
    void
    open(int drugId, String code, LocalDate expiry);
    @Update("""
        UPDATE drug_batch SET quantity=quantity+#{delta} WHERE id=#{id} AND drug_id=#{drugId}
          AND quantity+#{delta} BETWEEN 0 AND 1000000
        """) int moveBatch(int drugId, long id, int delta);

    @Insert("INSERT INTO drug_batch_entry(movement_id,batch_id,delta) VALUES(#{movement},#{batch},#{delta})")
    void trace(long movement, long batch, int delta);
    @Select("""
        SELECT e.batch_id,-e.delta AS quantity FROM drug_batch_entry e
        JOIN drug_transaction t ON t.id=e.movement_id
        WHERE t.order_id=#{orderId} AND t.drug_id=#{drugId} AND t.delta<0 ORDER BY e.id
        """) List<Portion> dispensed(int drugId, long orderId);

    @Select("""
        <script>
          SELECT e.movement_id,b.batch_code AS code,b.expires_on AS expiry,e.delta
          FROM drug_batch_entry e JOIN drug_batch b ON e.batch_id=b.id
          WHERE e.movement_id IN
          <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
          ORDER BY e.movement_id,e.id
        </script>
        """) List<Breakdown> details(@Param("ids") List<Long> ids);
}
