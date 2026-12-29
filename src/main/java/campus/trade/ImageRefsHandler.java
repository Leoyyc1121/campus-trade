package campus.trade;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;

import java.io.IOException;
import java.sql.*;
import java.util.List;

public final class ImageRefsHandler extends BaseTypeHandler<List<String>> {
    private static final ObjectMapper JSON = new ObjectMapper();

    @Override
    public void setNonNullParameter(PreparedStatement ps, int i, List<String> refs,
                                    JdbcType jdbcType) throws SQLException {
        try {
            ps.setString(i, JSON.writeValueAsString(refs));
        } catch (IOException e) {
            throw new SQLException("无法保存图片引用", e);
        }
    }

    static List<String> parse(String value) {
        try {
            return JSON.readValue(value, new TypeReference<>() {});
        } catch (IOException e) {
            throw new IllegalStateException("快照图片数据损坏", e);
        }
    }

    @Override public List<String> getNullableResult(ResultSet rs, String col) throws SQLException {
        return parse(rs.getString(col));
    }

    @Override public List<String> getNullableResult(ResultSet rs, int col) throws SQLException {
        return parse(rs.getString(col));
    }

    @Override public List<String> getNullableResult(CallableStatement cs, int col) throws SQLException {
        return parse(cs.getString(col));
    }
}
