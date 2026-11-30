package com.velan.production.shared.security;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * JDBC implementation of PermissionRepository reading users, role_permissions,
 * user_roles, user_permission_overrides, and user_sections.
 * User-level rows (user_roles, overrides, active, user_sections) are never cached.
 */
@Repository
public class JdbcPermissionRepository implements PermissionRepository {

    private final JdbcTemplate jdbcTemplate;
    private final RolePermissionGrantCache rolePermissionGrantCache;

    public JdbcPermissionRepository(
            ObjectProvider<JdbcTemplate> jdbcTemplateProvider,
            RolePermissionGrantCache rolePermissionGrantCache) {
        this.jdbcTemplate = jdbcTemplateProvider.getIfAvailable();
        this.rolePermissionGrantCache = rolePermissionGrantCache;
    }

    @Override
    public boolean isUserActive(UUID userId) {
        if (jdbcTemplate == null) {
            return false;
        }
        Boolean active = jdbcTemplate.query(
                "SELECT active FROM users WHERE id = ?",
                rs -> rs.next() ? rs.getBoolean(1) : Boolean.FALSE,
                userId);
        return Boolean.TRUE.equals(active);
    }

    @Override
    public boolean mustChangePassword(UUID userId) {
        if (jdbcTemplate == null || userId == null) {
            return false;
        }
        Boolean flag = jdbcTemplate.query(
                "SELECT must_change_password FROM users WHERE id = ?",
                rs -> rs.next() ? rs.getBoolean(1) : Boolean.FALSE,
                userId);
        return Boolean.TRUE.equals(flag);
    }

    @Override
    public Optional<Instant> passwordChangedAt(UUID userId) {
        if (jdbcTemplate == null || userId == null) {
            return Optional.empty();
        }
        Timestamp ts = jdbcTemplate.query(
                "SELECT password_changed_at FROM users WHERE id = ?",
                rs -> rs.next() ? rs.getTimestamp(1) : null,
                userId);
        return ts == null ? Optional.empty() : Optional.of(ts.toInstant());
    }

    @Override
    public Set<String> findRolePermissions(UUID userId) {
        if (jdbcTemplate == null || userId == null) {
            return Set.of();
        }
        List<UUID> roleIds = jdbcTemplate.queryForList(
                "SELECT role_id FROM user_roles WHERE user_id = ?",
                UUID.class,
                userId);
        Set<String> permissions = new HashSet<>();
        for (UUID roleId : roleIds) {
            permissions.addAll(rolePermissionGrantCache.findPermissionsByRoleId(roleId));
        }
        return permissions;
    }

    @Override
    public Map<String, String> findUserOverrides(UUID userId) {
        if (jdbcTemplate == null) {
            return Map.of();
        }
        Map<String, String> result = new HashMap<>();
        jdbcTemplate.query(
                "SELECT permission, effect FROM user_permission_overrides WHERE user_id = ?",
                rs -> {
                    result.put(rs.getString("permission"), rs.getString("effect"));
                },
                userId);
        return result;
    }

    @Override
    public Set<String> findAllCandidatePermissionCodes() {
        if (jdbcTemplate == null) {
            return Set.of();
        }
        List<String> codes = jdbcTemplate.queryForList("""
                SELECT DISTINCT permission FROM role_permissions
                UNION
                SELECT DISTINCT permission FROM user_permission_overrides
                """,
                String.class);
        return Set.copyOf(codes);
    }

    @Override
    public Set<UUID> findUserSections(UUID userId) {
        if (jdbcTemplate == null) {
            return Set.of();
        }
        return new HashSet<>(jdbcTemplate.queryForList(
                "SELECT section_id FROM user_sections WHERE user_id = ?",
                UUID.class,
                userId));
    }
}
