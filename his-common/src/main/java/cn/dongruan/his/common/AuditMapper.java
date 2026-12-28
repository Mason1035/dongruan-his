package cn.dongruan.his.common;

import static cn.dongruan.his.common.Domain.*;
import java.time.*;
import java.util.*;
import org.apache.ibatis.annotations.*;

@Mapper
public interface AuditMapper {
    @Insert("INSERT INTO audit_event(register_id,actor,activity,created_at) VALUES(#{id},#{actor},#{activity},#{time})")
    void event(Long id, String actor, String activity, LocalDateTime time);

    @Select("SELECT * FROM audit_event WHERE register_id=#{id} ORDER BY id DESC") List<Entry> events(long id);

    @Select("SELECT * FROM audit_event WHERE created_at>=#{start} AND created_at<#{end} ORDER BY id DESC LIMIT 300")
    List<Entry> activity(LocalDateTime start, LocalDateTime end);
}
