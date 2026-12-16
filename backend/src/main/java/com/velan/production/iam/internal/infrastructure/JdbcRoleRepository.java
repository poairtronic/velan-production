package com.velan.production.iam.internal.infrastructure;

import com.velan.production.iam.internal.domain.RoleRecord;
import com.velan.production.iam.internal.domain.RoleRepository;
import com.velan.production.shared.cache.CacheNames;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcRoleRepository implements RoleRepository {

    private static final RowMapper<RoleRecord> ROW_MAPPER = (rs, rowNum) -> new RoleRecord(
            rs.getObject("id", UUID.class),
            rs.getString("name"),
            rs.getString("description"),
            rs.getTimestamp("created_at").toInstant(),
            rs.getInt("perm_count"));

    private final JdbcTemplate jdbcTemplate;

    public JdbcRoleRepository(ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        this.jdbcTemplate = jdbcTemplateProvider.getIfAvailable();
    }

    @Override
    @Cacheable(cacheNames = CacheNames.ROLES, key = "'ALL'")
    public List<RoleRecord> findAllRoles() {
        if (jdbcTemplate == null) {
            return List.of();
        }
        return jdbcTemplate.query("""
                SELECT r.id, r.name, r.description, r.created_at, COUNT(rp.id) AS perm_count
                FROM roles r
                LEFT JOIN role_permissions rp ON rp.role_id = r.id
                GROUP BY r.id, r.name, r.description, r.created_at
                ORDER BY r.name ASC
                """, ROW_MAPPER);
    }

    @Override
    public Optional<RoleRecord> findRoleByName(String name) {
        if (jdbcTemplate == null || name == null) {
            return Optional.empty();
        }
        List<RoleRecord> rows = jdbcTemplate.query("""
                SELECT r.id, r.name, r.description, r.created_at, COUNT(rp.id) AS perm_count
                FROM roles r
                LEFT JOIN role_permissions rp ON rp.role_id = r.id
                WHERE r.name = ?
                GROUP BY r.id, r.name, r.description, r.created_at
                """, ROW_MAPPER, name);
        return rows.stream().findFirst();
    }

    @Override
    @Cacheable(cacheNames = CacheNames.ROLES, key = "'perms:' + #roleId")
    public List<String> findPermissionsByRoleId(UUID roleId) {
        if (jdbcTemplate == null || roleId == null) {
            return List.of();
        }
        return jdbcTemplate.queryForList(
                "SELECT permission FROM role_permissions WHERE role_id = ? ORDER BY permission ASC",
                String.class,
                roleId);
    }

    @Override
    @CacheEvict(cacheNames = CacheNames.ROLES, allEntries = true)
    public void grantPermission(UUID roleId, String permission) {
        if (jdbcTemplate == null) {
            return;
        }
        jdbcTemplate.update("""
                INSERT INTO role_permissions (id, role_id, permission)
                VALUES (gen_random_uuid(), ?, ?)
                ON CONFLICT (role_id, permission) DO NOTHING
                """, roleId, permission);
    }

    @Override
    @CacheEvict(cacheNames = CacheNames.ROLES, allEntries = true)
    public void revokePermission(UUID roleId, String permission) {
        if (jdbcTemplate == null) {
            return;
        }
        jdbcTemplate.update(
                "DELETE FROM role_permissions WHERE role_id = ? AND permission = ?",
                roleId,
                permission);
    }
}
