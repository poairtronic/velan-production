package com.velan.production.iam.internal.infrastructure;

import com.velan.production.iam.internal.domain.PermissionEffect;
import com.velan.production.iam.internal.domain.UserAccessRepository;
import com.velan.production.iam.internal.domain.UserOverrideRecord;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcUserAccessRepository implements UserAccessRepository {

    private final JdbcTemplate jdbcTemplate;

    public JdbcUserAccessRepository(ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        this.jdbcTemplate = jdbcTemplateProvider.getIfAvailable();
    }

    @Override
    public List<UserOverrideRecord> findOverridesByUserId(UUID userId) {
        if (jdbcTemplate == null || userId == null) {
            return List.of();
        }
        return jdbcTemplate.query("""
                SELECT id, user_id, permission, effect, reason, granted_by, granted_at
                FROM user_permission_overrides
                WHERE user_id = ?
                ORDER BY permission ASC
                """,
                (rs, rowNum) -> new UserOverrideRecord(
                        rs.getObject("id", UUID.class),
                        rs.getObject("user_id", UUID.class),
                        rs.getString("permission"),
                        PermissionEffect.valueOf(rs.getString("effect")),
                        rs.getString("reason"),
                        rs.getObject("granted_by", UUID.class),
                        rs.getTimestamp("granted_at").toInstant()),
                userId);
    }

    @Override
    public void upsertOverrides(
            UUID userId,
            List<String> permissions,
            PermissionEffect effect,
            String reason,
            UUID grantedBy,
            Instant now) {
        if (jdbcTemplate == null || permissions == null || permissions.isEmpty()) {
            return;
        }
        Timestamp ts = Timestamp.from(now);
        jdbcTemplate.batchUpdate("""
                INSERT INTO user_permission_overrides (id, user_id, permission, effect, reason, granted_by, granted_at)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (user_id, permission) DO UPDATE
                SET effect = EXCLUDED.effect,
                    reason = EXCLUDED.reason,
                    granted_by = EXCLUDED.granted_by,
                    granted_at = EXCLUDED.granted_at
                """,
                permissions,
                permissions.size(),
                (ps, perm) -> {
                    ps.setObject(1, UUID.randomUUID());
                    ps.setObject(2, userId);
                    ps.setString(3, perm);
                    ps.setString(4, effect.name());
                    ps.setString(5, reason);
                    ps.setObject(6, grantedBy);
                    ps.setTimestamp(7, ts);
                });
    }

    @Override
    public int deleteOverrides(UUID userId, List<String> permissions) {
        if (jdbcTemplate == null || permissions == null || permissions.isEmpty()) {
            return 0;
        }
        String placeholders = String.join(",", Collections.nCopies(permissions.size(), "?"));
        List<Object> params = new ArrayList<>();
        params.add(userId);
        params.addAll(permissions);
        return jdbcTemplate.update(
                "DELETE FROM user_permission_overrides WHERE user_id = ? AND permission IN (" + placeholders + ")",
                params.toArray());
    }

    @Override
    public int deleteAllOverrides(UUID userId) {
        if (jdbcTemplate == null || userId == null) {
            return 0;
        }
        return jdbcTemplate.update("DELETE FROM user_permission_overrides WHERE user_id = ?", userId);
    }
}
