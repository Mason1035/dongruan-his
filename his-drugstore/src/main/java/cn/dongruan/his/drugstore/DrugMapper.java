package cn.dongruan.his.drugstore;

import static cn.dongruan.his.common.Domain.*;
import java.time.*;
import java.math.BigDecimal;
import java.util.List;
import org.apache.ibatis.annotations.*;

@Mapper
public interface DrugMapper {
    record Drug(int id, String code, String name, String spec, String unit, BigDecimal price, int quantity,
            int thresholdQty, LocalDate expirationDate, int reservedQty, int expiredQty, int batchCount,
            String manufacturer, String mnemonicCode, String drugType, String drugDosage) {
        public boolean archived() {
            return ARCHIVE_TYPE.equals(drugType);
        }
        // price remains in yuan for older clients. Billing and the new UI use integer fen.
        public int getPriceFen() {
            return price.movePointRight(2).intValueExact();
        }
        public int available() {
            return Math.max(0, quantity - expiredQty - reservedQty);
        }
    }
    record DrugDraft(String code, String name, String spec, String unit, Integer priceFen, Integer quantity,
            Integer thresholdQty, LocalDate expirationDate, String requestKey, String batchCode, String manufacturer) {}
    record Threshold(Integer thresholdQty, Integer previousQty) {}

    // Retain training records for history, returns and reconciliation. NULL is a live legacy product.
    String ARCHIVE_TYPE = "历史样例";
    String ACTIVE = "(d.drug_type IS NULL OR d.drug_type <> '" + ARCHIVE_TYPE + "')";
    String SQL = """
        SELECT d.id,d.drug_code AS code,d.drug_name AS name,d.drug_format AS spec,
        d.drug_unit AS unit,d.drug_price AS price,s.quantity,s.threshold_qty,
        COALESCE((SELECT MIN(b.expires_on) FROM drug_batch b WHERE b.drug_id=d.id
            AND b.quantity>0 AND b.expires_on>=CURRENT_DATE),
          (SELECT MAX(b.expires_on) FROM drug_batch b WHERE b.drug_id=d.id),
          s.expiration_date) AS expiration_date,
        (SELECT COALESCE(SUM(o.quantity),0) FROM care_order o
          WHERE o.kind='RX' AND o.order_state='PAID' AND o.item_id=d.id) AS reserved_qty,
        (SELECT COALESCE(SUM(b.quantity),0) FROM drug_batch b
          WHERE b.drug_id=d.id AND b.expires_on<CURRENT_DATE) AS expired_qty,
        (SELECT COUNT(*) FROM drug_batch b WHERE b.drug_id=d.id) AS batch_count,
        d.manufacturer,d.mnemonic_code,d.drug_type,d.drug_dosage
        FROM drug_info d JOIN drug_inventory s ON s.drug_id=d.id
        """;

    @Select(SQL + " WHERE " + ACTIVE + " ORDER BY d.id") List<Drug> list();

    @Select(SQL + " ORDER BY d.id") List<Drug> includingArchived();

    @Select("SELECT COUNT(*) FROM drug_info d WHERE d.id=#{id} AND " + ACTIVE) int active(int id);

    @Select("SELECT quantity FROM drug_inventory WHERE drug_id=#{id}") Integer quantity(int id);

    @Select(SQL + " WHERE d.id=#{id} FOR UPDATE") Drug lock(int id);

    default Drug lockActive(int id) {
        Drug drug = found(lock(id));
        check(!drug.archived(), "该药品已停用，请联系医生核对并重新开方。");
        return drug;
    }

    @Select("SELECT id FROM drug_info WHERE drug_code=#{code}") Integer byCode(String code);

    @Insert("""
        INSERT INTO drug_info(drug_code,drug_name,drug_format,drug_unit,drug_price,manufacturer,creation_date)
        VALUES(#{code},#{name},#{spec},#{unit},#{price},#{manufacturer},CURRENT_DATE)
        """) void create(String code, String name, String spec, String unit, BigDecimal price, String manufacturer);
}
