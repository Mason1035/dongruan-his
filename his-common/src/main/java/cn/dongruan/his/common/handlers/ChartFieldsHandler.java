package cn.dongruan.his.common.handlers;

import cn.dongruan.his.common.Domain.ChartFields;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.*;
import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;
import org.apache.ibatis.type.MappedTypes;

@MappedTypes(ChartFields.class)
public final class ChartFieldsHandler extends BaseTypeHandler<ChartFields> {
    private static final ObjectMapper JSON = new ObjectMapper();
    @Override
    public void setNonNullParameter(PreparedStatement ps, int i, ChartFields value, JdbcType type)
            throws SQLException {
        try {
            ps.setString(i, JSON.writeValueAsString(value));
        } catch (JsonProcessingException ex) {
            throw new SQLException("无法保存门诊病历附页", ex);
        }
    }
    private ChartFields parse(String text) throws SQLException {
        if (text == null)
            return null;
        try {
            return JSON.readValue(text, ChartFields.class);
        } catch (JsonProcessingException ex) {
            throw new SQLException("无法读取门诊病历附页", ex);
        }
    }
    @Override
    public ChartFields getNullableResult(ResultSet r, String column) throws SQLException {
        return parse(r.getString(column));
    }
    @Override
    public ChartFields getNullableResult(ResultSet r, int column) throws SQLException {
        return parse(r.getString(column));
    }
    @Override
    public ChartFields getNullableResult(CallableStatement r, int column) throws SQLException {
        return parse(r.getString(column));
    }
}
