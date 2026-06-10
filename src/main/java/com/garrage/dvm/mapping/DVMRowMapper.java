package com.garrage.dvm.mapping;

import org.springframework.jdbc.core.RowMapper;

import java.lang.reflect.Field;
import java.sql.*;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

/**
 * Reflection-based {@link RowMapper} for a domain class.
 *
 * <p>Matching strategy (in order):
 * <ol>
 *   <li>Exact field name (case-insensitive) against column label.</li>
 *   <li>UPPER_SNAKE_CASE of field name against column label (e.g. {@code orderDate} → {@code ORDER_DATE}).</li>
 *   <li>Normalised (strip underscores, uppercase) comparison as last resort.</li>
 * </ol>
 *
 * <p>Type coercions supported: {@link Timestamp} → {@link LocalDateTime},
 * {@link Date} / {@link Timestamp} → {@link LocalDate}, {@link Integer} ↔ {@link Long},
 * and any value for which the JDBC type already matches the field type.
 */
public class DVMRowMapper<T> implements RowMapper<T> {

    private final Class<T> type;
    /** normalised-column-name → field (built once, reused per row) */
    private Map<String, Field> columnFieldMap;

    public DVMRowMapper(Class<T> type) {
        this.type = type;
    }

    @Override
    public T mapRow(ResultSet rs, int rowNum) throws SQLException {
        if (columnFieldMap == null) {
            columnFieldMap = buildColumnFieldMap(rs.getMetaData());
        }
        try {
            T instance = type.getDeclaredConstructor().newInstance();
            ResultSetMetaData meta = rs.getMetaData();
            int colCount = meta.getColumnCount();
            for (int i = 1; i <= colCount; i++) {
                String colLabel = meta.getColumnLabel(i);
                Field field = columnFieldMap.get(ColumnNameUtils.normalise(colLabel));
                if (field == null) continue;
                Object value = rs.getObject(i);
                if (value != null) {
                    value = coerce(value, field.getType());
                }
                field.set(instance, value);
            }
            return instance;
        } catch (ReflectiveOperationException e) {
            throw new SQLException("Failed to map row to " + type.getSimpleName(), e);
        }
    }

    private Map<String, Field> buildColumnFieldMap(ResultSetMetaData meta) throws SQLException {
        Field[] fields = type.getDeclaredFields();
        for (Field f : fields) f.setAccessible(true);

        // Build a lookup: normalised-name → field
        Map<String, Field> byNormalised = new HashMap<>();
        for (Field f : fields) {
            // exact field name (normalised)
            byNormalised.put(ColumnNameUtils.normalise(f.getName()), f);
            // snake_case version
            byNormalised.put(ColumnNameUtils.normalise(ColumnNameUtils.toUpperSnakeCase(f.getName())), f);
        }

        Map<String, Field> result = new HashMap<>();
        int colCount = meta.getColumnCount();
        for (int i = 1; i <= colCount; i++) {
            String colLabel = meta.getColumnLabel(i);
            Field matched = byNormalised.get(ColumnNameUtils.normalise(colLabel));
            if (matched != null) {
                result.put(ColumnNameUtils.normalise(colLabel), matched);
            }
        }
        return result;
    }

    private Object coerce(Object value, Class<?> targetType) {
        if (targetType.isInstance(value)) return value;

        if (targetType == LocalDate.class) {
            if (value instanceof Timestamp ts) return ts.toLocalDateTime().toLocalDate();
            if (value instanceof Date d)     return d.toLocalDate();
        }
        if (targetType == LocalDateTime.class) {
            if (value instanceof Timestamp ts) return ts.toLocalDateTime();
        }
        if (targetType == Integer.class || targetType == int.class) {
            if (value instanceof Number n) return n.intValue();
        }
        if (targetType == Long.class || targetType == long.class) {
            if (value instanceof Number n) return n.longValue();
        }
        if (targetType == Double.class || targetType == double.class) {
            if (value instanceof Number n) return n.doubleValue();
        }
        if (targetType == String.class) {
            return value.toString();
        }
        return value;
    }
}
