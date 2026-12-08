package com.ragsystem12.common;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Small SQL gateway shared by the business modules. Parameters are always bound. */
@Repository
public class Db {
    private final JdbcTemplate jdbc;

    public Db(JdbcTemplate jdbc) { this.jdbc = jdbc; }
    public JdbcTemplate jdbc() { return jdbc; }

    public List<Map<String, Object>> list(String sql, Object... args) {
        return jdbc.query(sql, (rs, row) -> {
            Map<String, Object> result = new LinkedHashMap<>();
            var metadata = rs.getMetaData();
            for (int i = 1; i <= metadata.getColumnCount(); i++) {
                String column = metadata.getColumnLabel(i);
                String[] parts = column.split("_");
                StringBuilder key = new StringBuilder(parts[0]);
                for (int j = 1; j < parts.length; j++) {
                    key.append(Character.toUpperCase(parts[j].charAt(0))).append(parts[j].substring(1));
                }
                Object value = rs.getObject(i);
                if (value instanceof java.sql.Clob clob) value = clob.getSubString(1, Math.toIntExact(clob.length()));
                if (value instanceof Timestamp timestamp) value = timestamp.toLocalDateTime().toString();
                result.put(key.toString(), value);
            }
            return result;
        }, args);
    }

    public Map<String, Object> one(String sql, Object... args) {
        return optional(sql, args).orElseThrow(() -> ApiException.notFound("记录不存在"));
    }

    public Optional<Map<String, Object>> optional(String sql, Object... args) {
        return list(sql, args).stream().findFirst();
    }

    public long insert(String sql, Object... args) {
        var keys = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            var statement = connection.prepareStatement(sql, new String[]{"id"});
            for (int i = 0; i < args.length; i++) statement.setObject(i + 1, args[i]);
            return statement;
        }, keys);
        Number id = keys.getKey();
        if (id == null) throw new IllegalStateException("Insert did not return an identifier");
        return id.longValue();
    }

    public int update(String sql, Object... args) { return jdbc.update(sql, args); }
    public long count(String sql, Object... args) {
        Long value = jdbc.queryForObject(sql, Long.class, args);
        return value == null ? 0 : value;
    }
}
