package com.meterflow.identity.internal;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class UserStore {

    record Account(String username, String passwordHash, Role role, String customerId, String displayName,
                   boolean enabled, Instant createdAt, Instant lastLoginAt) {
    }

    private final JdbcTemplate jdbc;

    UserStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    Optional<Account> find(String username) {
        return jdbc.query("select * from app_user where username = ?", UserStore::map, username).stream().findFirst();
    }

    List<Account> all() {
        return jdbc.query("select * from app_user order by role, username", UserStore::map);
    }

    boolean anyAdmin() {
        Long n = jdbc.queryForObject("select count(*) from app_user where role = 'ADMIN'", Long.class);
        return n != null && n > 0;
    }

    boolean customerExists(String customerId) {
        Long n = jdbc.queryForObject("select count(*) from customer where id = ?", Long.class, customerId);
        return n != null && n > 0;
    }

    void insert(String username, String hash, Role role, String customerId, String displayName) {
        jdbc.update("insert into app_user (username, password_hash, role, customer_id, display_name) values (?, ?, ?, ?, ?)",
                username, hash, role.name(), customerId, displayName);
    }

    void setEnabled(String username, boolean enabled) {
        jdbc.update("update app_user set enabled = ? where username = ?", enabled, username);
    }

    void setPassword(String username, String hash) {
        jdbc.update("update app_user set password_hash = ? where username = ?", hash, username);
    }

    void touchLogin(String username, Instant at) {
        jdbc.update("update app_user set last_login_at = ? where username = ?", Timestamp.from(at), username);
    }

    private static Account map(ResultSet rs, int i) throws SQLException {
        Timestamp last = rs.getTimestamp("last_login_at");
        return new Account(rs.getString("username"), rs.getString("password_hash"), Role.valueOf(rs.getString("role")),
                rs.getString("customer_id"), rs.getString("display_name"), rs.getBoolean("enabled"),
                rs.getTimestamp("created_at").toInstant(), last == null ? null : last.toInstant());
    }
}
