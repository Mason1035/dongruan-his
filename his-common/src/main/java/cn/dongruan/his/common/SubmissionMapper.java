package cn.dongruan.his.common;

import static cn.dongruan.his.common.Domain.*;
import java.time.*;
import java.util.*;
import org.apache.ibatis.annotations.*;

@Mapper
public interface SubmissionMapper {
    // Serializes daily ticket allocation and quota changes. InnoDB releases at commit.
    @Select("SELECT initialized FROM work_lock WHERE id=1 FOR UPDATE") int gate();

    @Insert("INSERT INTO submission(request_key,created_at) VALUES(#{key},CURRENT_TIMESTAMP)")
    void claim(String key);
}
