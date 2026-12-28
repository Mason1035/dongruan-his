package cn.dongruan.his.common;

import static cn.dongruan.his.common.Domain.*;
import java.time.*;
import java.util.*;
import org.apache.ibatis.annotations.*;

// Adapted from ForestWords RegisterMapper: replace identity data, joins and visit lifecycle.

@Mapper
public interface PatientMapper {
    @Select(RegisterMapper.CORE + " WHERE r.patient_id=#{id} ORDER BY r.visit_day DESC,r.id DESC")
    List<Visit> patientVisits(long id);

    @Select("""
        SELECT r.id,r.visit_day,p.dept_name AS department,e.realname AS doctor,
               n.complaint,n.diagnosis,n.advice,n.history,n.allergy,
               i.complaint AS reported_complaint,i.source AS intake_source
        FROM register r
        JOIN medical_record n ON n.register_id=r.id
        LEFT JOIN visit_booking b ON b.register_id=r.id
        LEFT JOIN visit_intake i ON i.register_id=r.id AND i.doctor_id=#{doctorId}
              AND i.booking_revision=COALESCE(b.booking_revision,0)
        JOIN employee e ON e.id=r.doctor_id
        JOIN department p ON p.id=e.department_id
        WHERE r.patient_id=#{patientId} AND r.visit_state='FINISHED' AND (#{doctorId} IS NULL OR r.doctor_id=#{doctorId})
          AND (r.visit_day<#{day} OR (r.visit_day=#{day} AND r.id<#{visitId}))
        ORDER BY r.visit_day DESC,r.id DESC LIMIT 12
        """)
    List<PreviousVisit> previous(long patientId, long visitId, LocalDate day, Integer doctorId);

    @Select("SELECT * FROM patient WHERE id=#{id}") Patient patient(long id);

    @Insert("INSERT INTO patient(real_name,gender,age,pin_digest,created_at) VALUES(#{realName},#{gender},#{age},#{pinDigest},#{createdAt})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    void addPatient(Patient p);
}
