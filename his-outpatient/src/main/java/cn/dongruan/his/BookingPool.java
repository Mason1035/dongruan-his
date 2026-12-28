package cn.dongruan.his;

import static cn.dongruan.his.common.Domain.*;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** All writes are made inside the appointment transaction with the admission gate held. */
@Repository
class BookingPool {
    record Closure(boolean suspended, Integer substituteId, int revision) {}
    record Hold(long id, long patient, int doctor, LocalDate day, String slot, String state,
                LocalDateTime expires, LocalDateTime created) {}
    record Snapshot(Map<Integer, Closure> byDoctor, List<Hold> holds) {
        Closure closure(int doctorId) {
            return byDoctor.getOrDefault(doctorId, new Closure(false, null, 0));
        }
    }
    record Ticket(long id, int doctorId, LocalDate day, String slot, String state, int ahead,
                  LocalDateTime expiresAt, long remainingSeconds) {}
    record Roster(int doctorId, LocalDate day) {}

    private static final RowMapper<Hold> MAP = (r,n) -> new Hold(r.getLong("id"), r.getLong("patient_id"),
            r.getInt("doctor_id"), r.getObject("visit_day", LocalDate.class), r.getString("slot_code"),
            r.getString("wait_state"), r.getObject("expires_at", LocalDateTime.class),
            r.getObject("created_at", LocalDateTime.class));
    private final JdbcTemplate db;
    BookingPool(JdbcTemplate db) { this.db = db; }

    Snapshot snapshot(LocalDate day, LocalDateTime now) {
        Map<Integer, Closure> closures = new HashMap<>();
        db.query("SELECT * FROM clinic_closure WHERE visit_day=?", (org.springframework.jdbc.core.RowCallbackHandler)
                r -> closures.put(r.getInt("doctor_id"), new Closure(r.getInt("suspended")==1,
                        r.getObject("substitute_id", Integer.class), r.getInt("revision"))), day);
        List<Hold> holds = db.query("""
                SELECT * FROM booking_wait WHERE visit_day=? AND wait_state='OFFERED' AND expires_at>?
                ORDER BY id
                """, MAP, day, now);
        return new Snapshot(closures, holds);
    }

    Closure closure(int doctor, LocalDate day) {
        return db.query("SELECT suspended,substitute_id,revision FROM clinic_closure WHERE doctor_id=? AND visit_day=?",
                (r,n) -> new Closure(r.getInt(1)==1,r.getObject(2,Integer.class),r.getInt(3)), doctor, day)
                .stream().findFirst().orElse(new Closure(false,null,0));
    }

    List<Long> affected(int doctor, LocalDate day) {
        return db.queryForList("""
                SELECT id FROM register WHERE doctor_id=? AND visit_day=?
                  AND visit_state IN ('BOOKED','WAITING','CALLED') ORDER BY id
                """, Long.class, doctor, day);
    }

    void restoreBooking(Visit v, LocalDateTime now) {
        db.update("""
                UPDATE register SET visit_state='BOOKED',called_at=NULL,updated_at=?
                WHERE id=? AND visit_state IN ('WAITING','CALLED')
                """, now, v.id);
        int updated = db.update("""
                UPDATE visit_booking SET checked_in_at=NULL,queue_rank=NULL,booking_revision=booking_revision+1
                WHERE register_id=?
                """, v.id);
        if (updated == 0) {
            Integer fee = db.queryForObject("""
                    SELECT SUM(amount) FROM expense_records WHERE register_id=? AND order_id=0 AND pay_state='SUCCESS'
                    """, Integer.class, v.id);
            check(fee != null && fee>0, "请先核对历史挂号流水");
            db.update("""
                    INSERT INTO visit_booking(register_id,slot_code,channel_name,registration_fee)
                    VALUES (?,'WALK_IN','LEGACY',?)
                    """, v.id, fee);
        }
    }

    void setClosure(int doctor, LocalDate day, boolean suspended, Integer peer, String reason,
            LocalDateTime now) {
        db.update("""
                INSERT INTO clinic_closure(doctor_id,visit_day,suspended,substitute_id,reason,revision,updated_at)
                VALUES(?,?,?,?,?,1,?) ON DUPLICATE KEY UPDATE suspended=?,substitute_id=?,reason=?,
                    revision=revision+1,updated_at=?
                """,doctor,day,suspended?1:0,peer,reason,now,suspended?1:0,peer,reason,now);
        if (suspended) {
            db.update("""
                    UPDATE booking_wait SET wait_state='STOPPED',updated_at=?,expires_at=NULL
                    WHERE doctor_id=? AND visit_day=? AND wait_state IN ('WAITING','OFFERED')
                    """,now,doctor,day);
        }
    }

    List<Roster> pending() {
        return db.query("""
                SELECT DISTINCT doctor_id,visit_day FROM booking_wait WHERE wait_state IN ('WAITING','OFFERED')
                ORDER BY visit_day,doctor_id
                """, (r,n) -> new Roster(r.getInt(1),r.getObject(2, LocalDate.class)));
    }

    List<Hold> waiting(int doctor, LocalDate day, LocalDateTime now) {
        db.update("""
                UPDATE booking_wait SET wait_state='EXPIRED',updated_at=?
                WHERE doctor_id=? AND visit_day=? AND wait_state='OFFERED' AND expires_at<=?
                """,now,doctor,day,now);
        return db.query("""
                SELECT * FROM booking_wait WHERE doctor_id=? AND visit_day=? AND wait_state='WAITING' ORDER BY id
                """, MAP, doctor, day);
    }

    void state(long id, String state, LocalDateTime deadline, LocalDateTime now) {
        check(db.update("""
                UPDATE booking_wait SET wait_state=?,updated_at=?,expires_at=?
                WHERE id=? AND wait_state IN ('WAITING','OFFERED')
                """,state,now,deadline,id)==1,"候补已更新，请刷新后重试");
    }

    Hold owned(long id, long patient) {
        var h = db.query("SELECT * FROM booking_wait WHERE id=?",MAP,id)
                .stream().findFirst().orElseThrow(() -> new Fault(404,"找不到这条候补"));
        if (h.patient()!=patient) throw new Fault(403,"请选择对应的就诊人");
        return h;
    }

    void complete(long patient, int doctor, LocalDate day, Long waitId, LocalDateTime now) {
        if (waitId != null)
            state(waitId,"BOOKED",null,now);
        db.update("""
                UPDATE booking_wait SET wait_state='CANCELLED',updated_at=?,expires_at=NULL
                WHERE patient_id=? AND doctor_id=? AND visit_day=? AND wait_state IN ('WAITING','OFFERED')
                """,now,patient,doctor,day);
    }

    Ticket join(long patient, int doctor, LocalDate day, String slot, LocalDateTime now) {
        var existing = db.query("""
                SELECT * FROM booking_wait WHERE patient_id=? AND wait_state IN ('WAITING','OFFERED')
                """, MAP, patient);
        check(existing.size() < 3, "最多同时候补 3 个号源，请先取消不需要的候补");
        check(existing.stream().noneMatch(h -> h.day().equals(day) && h.doctor()==doctor),
                "已候补这位医生当天的号源，可在首页查看");
        db.update("""
                INSERT INTO booking_wait(patient_id,doctor_id,visit_day,slot_code,wait_state,created_at,updated_at)
                VALUES(?,?,?,?,'WAITING',?,?)
                """,patient,doctor,day,slot,now,now);
        return list(patient,now).get(0);
    }

    List<Ticket> list(long patient, LocalDateTime now) {
        return db.query("""
                SELECT * FROM booking_wait WHERE patient_id=? AND (wait_state IN ('WAITING','OFFERED')
                   OR (wait_state IN ('STOPPED','EXPIRED') AND updated_at>=?))
                ORDER BY id DESC LIMIT 20
                """, MAP,patient,now.minusDays(1)).stream().map(h -> {
            int ahead = !"WAITING".equals(h.state()) ? 0 : db.queryForObject("""
                    SELECT COUNT(*) FROM booking_wait WHERE doctor_id=? AND visit_day=? AND slot_code=?
                     AND wait_state='WAITING' AND id<?
                    """,Integer.class,h.doctor(),h.day(),h.slot(),h.id());
            return new Ticket(h.id(),h.doctor(),h.day(),h.slot(),h.state(),ahead,h.expires(),
                    h.expires()==null?0:Math.max(0,Duration.between(now,h.expires()).getSeconds()));
        }).toList();
    }
}
