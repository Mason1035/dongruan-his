package cn.dongruan.his;

import cn.dongruan.his.common.Domain.Visit;
import cn.dongruan.his.common.RegisterMapper;
import java.time.LocalDate;
import java.util.List;
import org.apache.ibatis.annotations.*;

@Mapper
public interface VisitCardMapper {
    record Pass(String codeKey, long cardId, String issuerKey, String issuerPortal, String readerKey,
            long expiresSecond, int completed) {}

    String FIELDS = """
            SELECT code_key,card_id,issuer_key,issuer_portal,reader_key,expires_second,completed
            FROM visit_card_pass
            """;

    @Delete("DELETE FROM visit_card_pass WHERE issuer_key=#{issuer}")
    void replace(String issuer);

    @Insert("""
            INSERT INTO visit_card_pass(code_key,card_id,issuer_key,issuer_portal,expires_second)
            VALUES(#{codeKey},#{cardId},#{issuerKey},#{issuerPortal},#{expiresSecond})
            """)
    void issue(Pass pass);

    @Select(FIELDS + "WHERE issuer_key=#{issuer} AND code_key=#{key}")
    Pass status(String issuer, String key);

    @Delete("DELETE FROM visit_card_pass WHERE issuer_key=#{issuer} AND code_key=#{key}")
    void revoke(String issuer, String key);

    @Select(FIELDS + "WHERE code_key=#{key} AND reader_key IS NULL FOR UPDATE")
    Pass lockUnused(String key);

    @Update("""
            UPDATE visit_card_pass SET reader_key=#{reader},proof_key=#{proof}
            WHERE code_key=#{key} AND reader_key IS NULL AND expires_second>#{now}
            """)
    int read(String key, String reader, String proof, long now);

    @Select(FIELDS + "WHERE reader_key=#{reader} AND proof_key=#{proof} AND completed=0 FOR UPDATE")
    Pass lockProof(String reader, String proof);

    @Update("""
            UPDATE visit_card_pass SET completed=1
            WHERE reader_key=#{reader} AND proof_key=#{proof} AND completed=0 AND expires_second>#{now}
            """)
    int complete(String reader, String proof, long now);

    @Delete("DELETE FROM visit_card_pass WHERE reader_key=#{reader} AND proof_key=#{proof} AND completed=0")
    void cancel(String reader, String proof);

    @Delete("DELETE FROM visit_card_pass WHERE expires_second<=#{now}")
    void expire(long now);

    @Select(RegisterMapper.CORE + """
            WHERE r.patient_id=#{card} AND r.visit_day=#{day}
            AND r.visit_state='BOOKED' AND b.slot_code IS NOT NULL ORDER BY r.queue_no
            """)
    List<Visit> booked(long card, LocalDate day);
}
