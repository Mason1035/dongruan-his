package cn.dongruan.his.common;

import static cn.dongruan.his.common.Domain.*;
import java.time.*;
import java.util.*;
import org.apache.ibatis.annotations.*;

// Adapted from ForestWords RegisterMapper: replace identity data, joins and visit lifecycle.

@Mapper
public interface RegisterMapper {
    String CORE = """
        SELECT r.*,p.real_name,p.gender,p.age,b.slot_code,b.channel_name,b.checked_in_at,w.morning AS walk_in_morning,
            COALESCE(b.queue_rank,r.queue_no) AS queue_rank,b.skipped_count,b.registration_fee,b.booking_revision
        FROM register r JOIN patient p ON p.id=r.patient_id
        LEFT JOIN visit_booking b ON b.register_id=r.id
        LEFT JOIN walk_in_shift w ON w.register_id=r.id
        """;

    @Insert("INSERT INTO walk_in_shift(register_id,morning) VALUES(#{id},#{morning}) ON DUPLICATE KEY UPDATE morning=#{morning}")
    void rememberShift(long id, int morning);

    @Select(CORE + " WHERE r.id=#{id}") Visit get(long id);

    @Select(CORE + " WHERE r.id=#{id} FOR UPDATE") Visit lock(long id);

    @Insert("""
        INSERT INTO register(patient_id,doctor_id,visit_day,queue_no,visit_state,arrived_at,called_at,started_at,ended_at,updated_at)
        VALUES(#{patientId},#{doctorId},#{visitDay},#{queueNo},#{visitState},#{arrivedAt},#{calledAt},#{startedAt},#{endedAt},#{updatedAt})
        """) @Options(useGeneratedKeys = true, keyProperty = "id") void add(Visit v);

    @Insert("""
        INSERT INTO visit_booking(register_id,slot_code,channel_name,checked_in_at,queue_rank,registration_fee)
        VALUES(#{id},#{slotCode},#{channelName},#{checkedInAt},#{queueRank},#{registrationFee})
        """) void booking(Visit visit);

    @Select("""
        SELECT COALESCE(MAX(COALESCE(b.queue_rank,r.queue_no)),0)+1 FROM register r
        LEFT JOIN visit_booking b ON b.register_id=r.id WHERE r.visit_day=#{day}
        """) int nextRank(LocalDate day);

    @Update("""
        UPDATE visit_booking SET checked_in_at=#{checkedInAt},queue_rank=#{queueRank},
            skipped_count=#{skippedCount} WHERE register_id=#{id}
        """) int recordArrival(Visit v);

    @Update("""
        UPDATE register SET doctor_id=#{doctorId},visit_day=#{visitDay},queue_no=#{queueNo},updated_at=#{updatedAt}
        WHERE id=#{id} AND visit_state='BOOKED'
        """) int move(Visit v);

    @Update("""
        UPDATE visit_booking SET slot_code=#{slotCode},registration_fee=#{registrationFee},booking_revision=booking_revision+1
        WHERE register_id=#{id} AND booking_revision=#{bookingRevision}
        """) int moveSlot(Visit v);

    @Select("""
        SELECT COUNT(*) FROM register r LEFT JOIN visit_booking b ON b.register_id=r.id
        WHERE r.visit_day=#{visitDay} AND r.doctor_id=#{doctorId} AND r.id!=#{id}
          AND (r.visit_state='CALLED' OR (r.visit_state='WAITING' AND COALESCE(b.queue_rank,r.queue_no)<#{queueRank}))
        """) int ahead(Visit v);

    @Select("SELECT id FROM register WHERE visit_state IN ('BOOKED','WAITING','CALLED') AND visit_day<#{day} ORDER BY id LIMIT 200")
    List<Long> unreported(LocalDate day);

    @Update("""
        UPDATE register SET visit_state=#{visitState},called_at=#{calledAt},started_at=#{startedAt},
        ended_at=#{endedAt},updated_at=#{updatedAt} WHERE id=#{id}
        """) void save(Visit v);

    @Select("SELECT COALESCE(MAX(queue_no),0)+1 FROM register WHERE visit_day=#{day}")
    int nextTicket(LocalDate day);

    @Select("SELECT COUNT(*) FROM register WHERE patient_id=#{patientId} AND doctor_id=#{doctorId} AND "
            + "visit_day=#{day} AND visit_state NOT IN ('CANCELLED','FINISHED')")
    int
    duplicate(long patientId, int doctorId, LocalDate day);

    @Select("SELECT COUNT(*) FROM register WHERE doctor_id=#{doctorId} AND visit_day=#{day} AND "
            + "visit_state='CALLED' AND id!=#{id}")
    int
    calling(int doctorId, LocalDate day, long id);
}
