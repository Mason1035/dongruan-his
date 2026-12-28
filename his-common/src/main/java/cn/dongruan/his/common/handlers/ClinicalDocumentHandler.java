package cn.dongruan.his.common.handlers;

import cn.dongruan.his.common.Domain.ClinicalDocument;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.*;
import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;
import org.apache.ibatis.type.MappedTypes;

@MappedTypes(ClinicalDocument.class)
public final class ClinicalDocumentHandler extends BaseTypeHandler<ClinicalDocument> {
    private static final ObjectMapper JSON = new ObjectMapper();
    @Override
    public void setNonNullParameter(PreparedStatement ps, int i, ClinicalDocument value, JdbcType type)
            throws SQLException {
        try {
            ps.setString(i, JSON.writeValueAsString(value));
        } catch (JsonProcessingException ex) {
            throw new SQLException("无法保存医嘱附页", ex);
        }
    }
    private ClinicalDocument parse(String text) throws SQLException {
        if (text == null)
            return null;
        try {
            return JSON.readValue(text, ClinicalDocument.class);
        } catch (JsonProcessingException ex) {
            throw new SQLException("无法读取医嘱附页", ex);
        }
    }
    @Override
    public ClinicalDocument getNullableResult(ResultSet r, String column) throws SQLException {
        return parse(r.getString(column));
    }
    @Override
    public ClinicalDocument getNullableResult(ResultSet r, int column) throws SQLException {
        return parse(r.getString(column));
    }
    @Override
    public ClinicalDocument getNullableResult(CallableStatement r, int column) throws SQLException {
        return parse(r.getString(column));
    }
}
