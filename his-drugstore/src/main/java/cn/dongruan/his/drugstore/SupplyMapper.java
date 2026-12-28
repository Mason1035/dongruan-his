package cn.dongruan.his.drugstore;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.*;

@Mapper
public interface SupplyMapper {
    record Supplier(long id, String code, String name, String contact, String phone, boolean enabled,
            int revision, String updatedBy, LocalDateTime updatedAt) {}
    record Purchase(long id, long supplierId, String supplierCode, String supplierName, String deliveryNo,
            String state, String remark, String createdBy, LocalDateTime createdAt, String finishedBy,
            LocalDateTime finishedAt, String cancelReason, String approvalDecision, String approvalReason,
            String approvedBy, LocalDateTime approvedAt) {}
    record Line(long purchaseId, int lineNo, int drugId, String code, String name, String spec, String unit,
            String batchCode, LocalDate expiresOn, int quantity, int unitCostFen, Long movementId) {}
    record Count(long id, int drugId, String code, String name, String spec, String unit, long batchId,
            String batchCode, LocalDate expiresOn, int bookQty, int countedQty, int delta, String reason,
            String actor, LocalDateTime createdAt, Long movementId) {}
    record Alert(long batchId, int drugId, String code, String name, String spec, String unit,
            String batchCode, LocalDate expiresOn, int quantity, int daysLeft) {}

    String SUPPLIERS = """
        SELECT id,supplier_code,supplier_name,contact_name,phone,enabled,revision,updated_by,updated_at
        FROM drug_supplier
        """;
    @Select(SUPPLIERS + " ORDER BY enabled DESC,id DESC") List<Supplier> suppliers();
    @Select(SUPPLIERS + " WHERE id=#{id} FOR UPDATE") Supplier lockSupplier(long id);
    @Select("SELECT id FROM drug_supplier WHERE supplier_code=#{code}") Long supplierId(String code);

    @Insert("""
        INSERT INTO drug_supplier(supplier_code,supplier_name,contact_name,phone,enabled,revision,updated_by,updated_at)
        VALUES(#{code},#{name},#{contact},#{phone},#{enabled},1,#{updatedBy},#{updatedAt})
        """)
    void insertSupplier(Supplier supplier);

    @Update("""
        UPDATE drug_supplier SET supplier_name=#{name},contact_name=#{contact},phone=#{phone},enabled=#{enabled},
          revision=revision+1,updated_by=#{updatedBy},updated_at=#{updatedAt}
        WHERE id=#{id} AND revision=#{revision}
        """)
    int editSupplier(Supplier supplier);

    @Insert("""
        INSERT INTO drug_purchase(supplier_id,supplier_code,supplier_name,delivery_no,purchase_state,remark,created_by,created_at)
        VALUES(#{supplier.id},#{supplier.code},#{supplier.name},#{deliveryNo},'PENDING',#{remark},#{actor},#{now})
        """)
    void insertPurchase(Supplier supplier, String deliveryNo, String remark, String actor, LocalDateTime now);

    @Select("SELECT id FROM drug_purchase WHERE supplier_id=#{supplierId} AND delivery_no=#{deliveryNo}")
    Long purchaseId(long supplierId, String deliveryNo);

    @Insert("""
        INSERT INTO drug_purchase_line(purchase_id,line_no,drug_id,batch_code,expires_on,quantity,unit_cost_fen)
        VALUES(#{purchaseId},#{lineNo},#{drugId},#{batchCode},#{expiresOn},#{quantity},#{unitCostFen})
        """)
    void insertLine(long purchaseId, int lineNo, int drugId, String batchCode, LocalDate expiresOn,
            int quantity, int unitCostFen);

    @Update("""
        UPDATE drug_purchase_line SET movement_id=#{movementId}
        WHERE purchase_id=#{id} AND line_no=#{lineNo} AND movement_id IS NULL
        """)
    int linkMovement(long id, int lineNo, long movementId);

    @Update("""
        UPDATE drug_purchase SET purchase_state=#{state},finished_by=#{actor},finished_at=#{now},cancel_reason=#{reason}
        WHERE id=#{id} AND purchase_state='PENDING'
        """)
    int finish(long id, String state, String actor, LocalDateTime now, String reason);

    String PURCHASES = """
        SELECT p.id,p.supplier_id,p.supplier_code,p.supplier_name,p.delivery_no,p.purchase_state,p.remark,
          p.created_by,p.created_at,p.finished_by,p.finished_at,p.cancel_reason,
          a.decision,a.reason,a.actor,a.reviewed_at
        """;
    String PURCHASE_FROM = " FROM drug_purchase p LEFT JOIN drug_purchase_review a ON a.purchase_id=p.id ";
    String FILTER = PURCHASE_FROM + """
        WHERE (#{state}='' OR p.purchase_state=#{state} OR a.decision=#{state}
               OR (#{state}='AWAITING' AND p.purchase_state='PENDING' AND a.purchase_id IS NULL))
          AND (#{term}='' 
          OR LOCATE(#{term},UPPER(p.supplier_code))>0 OR LOCATE(#{term},UPPER(p.supplier_name))>0
          OR LOCATE(#{term},p.delivery_no)>0 OR EXISTS (
            SELECT 1 FROM drug_purchase_line l JOIN drug_info d ON d.id=l.drug_id
            WHERE l.purchase_id=p.id AND (LOCATE(#{term},l.batch_code)>0
              OR LOCATE(#{term},UPPER(d.drug_code))>0 OR LOCATE(#{term},UPPER(d.drug_name))>0)))
        """;
    @Insert("""
        INSERT INTO drug_purchase_review(purchase_id,decision,reason,actor,reviewed_at)
        VALUES(#{id},#{decision},#{reason},#{actor},#{now})
        """)
    void decide(long id, String decision, String reason, String actor, LocalDateTime now);

    @Select(PURCHASES + PURCHASE_FROM + " WHERE p.id=#{id} FOR UPDATE")
    Purchase lockPurchase(long id);
    @Select(PURCHASES + FILTER + " ORDER BY p.id DESC LIMIT #{size} OFFSET #{offset}")
    List<Purchase> purchases(String state, String term, int size, long offset);
    @Select("SELECT COUNT(*) " + FILTER)
    long purchaseTotal(String state, String term);

    @Select("""
        <script>
        SELECT l.purchase_id,l.line_no,l.drug_id,d.drug_code,d.drug_name,d.drug_format,d.drug_unit,
          l.batch_code,l.expires_on,l.quantity,l.unit_cost_fen,l.movement_id
        FROM drug_purchase_line l JOIN drug_info d ON d.id=l.drug_id
        WHERE l.purchase_id IN
        <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
        ORDER BY l.purchase_id,l.line_no
        </script>
        """)
    List<Line> lines(@Param("ids") List<Long> ids);

    @Insert("""
        INSERT INTO drug_stocktake(drug_id,batch_id,book_qty,counted_qty,reason,actor,created_at,movement_id)
        VALUES(#{lot.drugId},#{lot.id},#{lot.quantity},#{countedQty},#{reason},#{actor},#{now},#{movementId})
        """)
    void insertCount(StockMapper.Batch lot, int countedQty, String reason, String actor, LocalDateTime now,
            Long movementId);

    String COUNTS = """
        FROM drug_stocktake t JOIN drug_batch b ON b.id=t.batch_id JOIN drug_info d ON d.id=t.drug_id
        WHERE (#{changed}=0 OR t.book_qty!=t.counted_qty) AND (#{term}=''
          OR LOCATE(#{term},UPPER(d.drug_code))>0 OR LOCATE(#{term},UPPER(d.drug_name))>0
          OR LOCATE(#{term},b.batch_code)>0 OR LOCATE(#{term},UPPER(t.actor))>0)
        """;
    @Select("""
        SELECT t.id,t.drug_id,d.drug_code,d.drug_name,d.drug_format,d.drug_unit,t.batch_id,b.batch_code,b.expires_on,
          t.book_qty,t.counted_qty,t.counted_qty-t.book_qty AS delta,t.reason,t.actor,t.created_at,t.movement_id
        """ + COUNTS + " ORDER BY t.id DESC LIMIT #{size} OFFSET #{offset}")
    List<Count> counts(int changed, String term, int size, long offset);
    @Select("SELECT COUNT(*) " + COUNTS)
    long countTotal(int changed, String term);

    @Select("""
        SELECT b.id,b.drug_id,d.drug_code,d.drug_name,d.drug_format,d.drug_unit,b.batch_code,
          b.expires_on,b.quantity,TIMESTAMPDIFF(DAY,#{today},b.expires_on) AS days_left
        FROM drug_batch b JOIN drug_info d ON d.id=b.drug_id
        WHERE b.quantity>0 AND b.expires_on<=#{through} AND
        """ + DrugMapper.ACTIVE + " ORDER BY b.expires_on,b.id")
    List<Alert> alerts(LocalDate today, LocalDate through);
}
