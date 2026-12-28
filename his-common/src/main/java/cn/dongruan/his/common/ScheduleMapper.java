package cn.dongruan.his.common;

import static cn.dongruan.his.common.Domain.*;
import java.time.*;
import java.util.*;
import org.apache.ibatis.annotations.*;

// Adapted from ForestWords RegisterMapper: replace identity data, joins and visit lifecycle.

@Mapper
public interface ScheduleMapper {
    @Select("""
        SELECT d.id, d.realname AS name, d.title, p.dept_name AS department, d.room, d.fee,
        CASE WHEN EXISTS (SELECT 1 FROM staff_account a WHERE a.doctor_id=d.id AND a.enabled=1 AND a.role_code='DOCTOR')
            THEN COALESCE(s.quota,36) ELSE 0 END AS quota,
        (SELECT COUNT(*) FROM register r WHERE r.doctor_id=d.id AND r.visit_day=#{day} AND r.visit_state!='CANCELLED') AS booked
        ,sh.morning_quota,
        (SELECT COUNT(*) FROM register r
            LEFT JOIN visit_booking b ON b.register_id=r.id LEFT JOIN walk_in_shift w ON w.register_id=r.id
            WHERE r.doctor_id=d.id AND r.visit_day=#{day} AND r.visit_state!='CANCELLED'
              AND CASE WHEN b.slot_code IS NULL OR b.slot_code='WALK_IN'
                       THEN COALESCE(w.morning,CASE WHEN HOUR(r.arrived_at)<12 THEN 1 ELSE 0 END)
                       WHEN b.slot_code<'12:00' THEN 1 ELSE 0 END =1) AS morning_booked,
        COALESCE(sh.revision,0) AS schedule_revision
        FROM employee d JOIN department p ON d.department_id=p.id
        LEFT JOIN scheduling s ON d.id=s.doctor_id AND s.visit_day=#{day}
        LEFT JOIN schedule_shift sh ON d.id=sh.doctor_id AND sh.visit_day=#{day}
        WHERE NOT EXISTS (SELECT 1 FROM directory_state x WHERE x.item_type='doctor' AND x.item_id=d.id AND x.archived=1)
          AND NOT EXISTS (SELECT 1 FROM directory_state x WHERE x.item_type='department' AND x.item_id=p.id AND x.archived=1)
        ORDER BY d.id
        """) List<Doctor> doctors(LocalDate day);

    @Insert("""
        INSERT INTO schedule_shift(doctor_id,visit_day,morning_quota) VALUES(#{id},#{day},#{morningQuota})
        ON DUPLICATE KEY UPDATE morning_quota=#{morningQuota},revision=revision+1
        """) void shift(Schedule s);

    record UsedSlot(int doctorId, String slot, int used) {}

    @Select("""
        SELECT r.doctor_id,b.slot_code AS slot,COUNT(*) AS used
        FROM visit_booking b JOIN register r ON r.id=b.register_id
        WHERE r.visit_day=#{day} AND r.visit_state<>'CANCELLED'
        GROUP BY r.doctor_id,b.slot_code
        """) List<UsedSlot> used(LocalDate day);

    @Update("UPDATE scheduling SET quota=#{quota} WHERE doctor_id=#{id} AND visit_day=#{day}")
    int editSchedule(Schedule s);

    @Select("SELECT COUNT(*) FROM scheduling WHERE doctor_id=#{id} AND visit_day=#{day}")
    int scheduled(Schedule s);

    @Insert("INSERT INTO scheduling(doctor_id,visit_day,quota) VALUES(#{id},#{day},#{quota})")
    void schedule(Schedule s);
}
