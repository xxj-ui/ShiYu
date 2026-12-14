package com.shanyangcode.infintechatagent.persist.handler;

import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;
import org.apache.ibatis.type.MappedJdbcTypes;
import org.apache.ibatis.type.MappedTypes;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;

/**
 * {@code java.util.UUID} ↔ PostgreSQL {@code uuid} 的类型处理器。
 *
 * <p>为什么必须有这个类：MyBatis 3.5.x <b>没有</b>内置 UUIDTypeHandler
 * （确认方式：{@code unzip -l mybatis-3.5.19.jar | grep UUIDTypeHandler} 无结果）。
 * 不注册的话，Mapper 在启动阶段解析 {@code #{messageId}} 就会抛：
 * <pre>
 * Type handler was null on parameter mapping for property 'messageId'.
 * It was either not specified and/or could not be found for the javaType (java.util.UUID) : jdbcType (null)
 * </pre>
 *
 * <p>{@code includeNullJdbcType = true} 是关键：不写它时，SQL 里 {@code #{messageId}}
 * 没显式指定 jdbcType，注册表按 (javaType, jdbcType=null) 找不到任何 handler。
 */
@MappedTypes(UUID.class)
@MappedJdbcTypes(value = JdbcType.OTHER, includeNullJdbcType = true)
public class UuidTypeHandler extends BaseTypeHandler<UUID> {

    @Override
    public void setNonNullParameter(PreparedStatement ps, int i, UUID parameter, JdbcType jdbcType) throws SQLException {
        // PG JDBC 原生支持 setObject(UUID)，直接交给驱动映射到 uuid 列
        ps.setObject(i, parameter);
    }

    @Override
    public UUID getNullableResult(ResultSet rs, String columnName) throws SQLException {
        return toUuid(rs.getObject(columnName));
    }

    @Override
    public UUID getNullableResult(ResultSet rs, int columnIndex) throws SQLException {
        return toUuid(rs.getObject(columnIndex));
    }

    @Override
    public UUID getNullableResult(CallableStatement cs, int columnIndex) throws SQLException {
        return toUuid(cs.getObject(columnIndex));
    }

    private UUID toUuid(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof UUID uuid) {
            return uuid;
        }
        return UUID.fromString(value.toString());
    }
}
