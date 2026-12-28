package cn.dongruan.his.common;

import static cn.dongruan.his.common.Domain.*;
import java.time.*;
import java.util.*;
import org.apache.ibatis.annotations.*;

@Mapper
public interface ServiceMapper {
    String CATALOG = """
        SELECT id, tech_name AS name, tech_type AS kind, tech_price AS price, destination
        FROM medical_technology
        """;

    String ACTIVE = CATALOG + """
        WHERE NOT EXISTS (SELECT 1 FROM directory_state x
            WHERE x.item_type='service' AND x.item_id=medical_technology.id AND x.archived=1)
        """;
    @Select(CATALOG + " ORDER BY id") List<ServiceItem> allServices();
    @Select(ACTIVE + " ORDER BY id") List<ServiceItem> services();

    @Select(ACTIVE + " AND id=#{id} AND tech_type=#{kind}") ServiceItem service(int id, String kind);
}
