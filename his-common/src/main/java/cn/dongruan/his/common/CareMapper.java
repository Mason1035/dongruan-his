package cn.dongruan.his.common;

import static cn.dongruan.his.common.Domain.*;
import java.time.*;
import java.util.*;
import org.apache.ibatis.annotations.*;

@Mapper
public interface CareMapper {
    String CORE = """
        SELECT o.*, x.payload AS document, rx.rx_stage, rx.replaces_id, rx.replaced_by_id, rx.resolution
        FROM care_order o LEFT JOIN order_document x ON x.order_id=o.id
        LEFT JOIN rx_step rx ON rx.order_id=o.id
        """;
    @Insert("INSERT INTO order_document (order_id,payload) VALUES (#{id},#{doc}) ON DUPLICATE KEY UPDATE payload=#{doc}")
    void storeDocument(long id, ClinicalDocument doc);

    @Select(CORE + " WHERE o.id=#{id}") Item get(long id);

    @Select({"<script>", CORE, """
        WHERE o.kind='LAB' AND o.order_state='DONE' AND o.report IS NOT NULL AND o.register_id IN
        <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
        ORDER BY o.created_at DESC,o.id DESC
        """, "</script>"})
    List<Item> labHistory(@Param("ids") List<Long> ids);

    @Select(CORE + " WHERE o.id=#{id} FOR UPDATE") Item lock(long id);

    @Select(CORE + "WHERE o.register_id=#{id} ORDER BY o.id DESC") List<Item> items(long id);

    @Select(CORE + "JOIN register r ON r.id=o.register_id WHERE r.visit_day=#{day} ORDER BY o.id DESC")
    List<Item> byDay(LocalDate day);

    @Select(CORE + "JOIN register r ON r.id=o.register_id WHERE r.patient_id=#{patientId} ORDER BY o.id DESC")
    List<Item> byPatient(long patientId);

    // The clinical day stays attached to the visit. Never mix money posted today
    // with a backlog selected by visit day.
    @Select(CORE + """
        JOIN register r ON r.id=o.register_id
        WHERE r.visit_day<#{today} AND r.visit_state='IN_VISIT'
          AND (#{doctorId} IS NULL OR r.doctor_id=#{doctorId})
          AND (#{doctorId} IS NOT NULL OR o.order_state IN ('UNPAID','PAID'))
          AND (#{kind} IS NULL OR o.kind=#{kind})
        ORDER BY r.visit_day, r.id, o.id DESC
        """)
    List<Item> carried(LocalDate today, Integer doctorId, String kind);

    @Insert("""
        INSERT INTO care_order(register_id,kind,item_id,item_name,quantity,unit_price,instruction,order_state,report,created_at,updated_at)
        VALUES(#{registerId},#{kind},#{itemId},#{itemName},#{quantity},#{unitPrice},#{instruction},#{orderState},#{report},#{createdAt},#{updatedAt})
        """) @Options(useGeneratedKeys = true, keyProperty = "id") void add(Item item);

    @Update("UPDATE care_order SET order_state=#{orderState},report=#{report},updated_at=#{updatedAt} WHERE id=#{id}")
    void save(Item item);
}
