package cn.dongruan.his.common;

import static cn.dongruan.his.common.Domain.*;
import java.time.*;
import java.util.*;
import org.apache.ibatis.annotations.*;

// Adapted from ForestWords RegisterMapper: replace identity data, joins and visit lifecycle.

@Mapper
public interface QueueMapper {
    @Select(RegisterMapper.CORE + " WHERE r.visit_day=#{day} ORDER BY r.queue_no DESC") List<Visit> day(LocalDate day);

    @Select(RegisterMapper.CORE + """
        WHERE r.visit_day<#{today} AND r.visit_state='IN_VISIT'
          AND (#{doctorId} IS NULL OR r.doctor_id=#{doctorId})
          AND (#{allOpen} OR EXISTS (
              SELECT 1 FROM care_order o WHERE o.register_id=r.id
                AND o.order_state IN ('UNPAID','PAID') AND (#{kind} IS NULL OR o.kind=#{kind})))
        ORDER BY r.visit_day, r.id
        """)
    List<Visit> carried(LocalDate today, Integer doctorId, String kind, boolean allOpen);

    @Select("""
        SELECT COALESCE(q.display_no,r.queue_no) AS queue_no,COALESCE(q.queue_state,r.visit_state) AS visit_state,
               p.dept_name AS department,d.room,CASE WHEN q.register_id IS NULL THEN r.called_at ELSE q.called_at END AS called_at
        FROM register r JOIN employee d ON r.doctor_id=d.id JOIN department p ON d.department_id=p.id
        LEFT JOIN visit_booking b ON b.register_id=r.id
        LEFT JOIN return_queue q ON q.register_id=r.id AND q.service_day=#{day}
             AND q.queue_state IN ('WAITING','CALLED') AND r.visit_state='IN_VISIT'
        WHERE (r.visit_day=#{day} AND r.visit_state IN ('CALLED','WAITING')) OR q.register_id IS NOT NULL
        ORDER BY called_at DESC,COALESCE(q.rank_no,b.queue_rank,r.queue_no),r.queue_no
        """)
    List<Call> calls(LocalDate day);

    @Select("""
        SELECT visit_day,COUNT(*) AS visits,
        SUM(CASE WHEN visit_state='FINISHED' THEN 1 ELSE 0 END) AS completed,
        SUM(CASE WHEN visit_state IN ('WAITING','CALLED') THEN 1 ELSE 0 END) AS waiting
        FROM register WHERE visit_day BETWEEN #{since} AND #{until} AND visit_state!='CANCELLED' AND (#{doctorId} IS NULL OR doctor_id=#{doctorId})
        GROUP BY visit_day ORDER BY visit_day
        """)
    List<Day> trend(LocalDate since, LocalDate until, Integer doctorId);
}
