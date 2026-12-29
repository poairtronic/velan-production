package com.velan.production.iam.internal.infrastructure;

import com.velan.production.iam.internal.domain.UserPageAccessRecord;
import com.velan.production.iam.internal.domain.UserPageAccessRepository;
import com.velan.production.shared.security.domain.PageAccessLevel;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcUserPageAccessRepository implements UserPageAccessRepository {

    private final JdbcTemplate jdbcTemplate;

    public JdbcUserPageAccessRepository(ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        this.jdbcTemplate = jdbcTemplateProvider.getIfAvailable();
    }

    @Override
    public List<UserPageAccessRecord> findByUserId(UUID userId) {
        if (jdbcTemplate == null || userId == null) {
            return List.of();
        }
        return jdbcTemplate.query("""
                SELECT user_id, page_key, access_level, reason, updated_by, updated_at
                FROM user_page_access
                WHERE user_id = ?
                ORDER BY page_key ASC
                """,
                (rs, rowNum) -> new UserPageAccessRecord(
                        rs.getObject("user_id", UUID.class),
                        rs.getString("page_key"),
                        PageAccessLevel.valueOf(rs.getString("access_level")),
                        rs.getString("reason"),
                        rs.getObject("updated_by", UUID.class),
                        rs.getTimestamp("updated_at").toInstant()),
                userId);
    }

    @Override
    public void upsertAll(UUID userId, List<PageAccessUpdate> updates, String reason, UUID updatedBy, Instant now) {
        if (jdbcTemplate == null || updates == null || updates.isEmpty()) {
            return;
        }
        Timestamp ts = Timestamp.from(now);
        List<Object[]> batchArgs = updates.stream()
                .map(u -> new Object[]{
                        UUID.randomUUID(),
                        userId,
                        u.pageKey(),
                        u.accessLevel().name(),
                        reason,
                        updatedBy,
                        ts
                })
                .toList();
        jdbcTemplate.batchUpdate("""
                INSERT INTO user_page_access (id, user_id, page_key, access_level, reason, updated_by, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (user_id, page_key) DO UPDATE SET
                    access_level = EXCLUDED.access_level,
                    reason = EXCLUDED.reason,
                    updated_by = EXCLUDED.updated_by,
                    updated_at = EXCLUDED.updated_at
                """, batchArgs);
    }

    @Override
    public void deleteByKeys(UUID userId, Collection<String> pageKeys) {
        if (jdbcTemplate == null || pageKeys == null || pageKeys.isEmpty()) {
            return;
        }
        String placeholders = String.join(",", Collections.nCopies(pageKeys.size(), "?"));
        Object[] params = new Object[pageKeys.size() + 1];
        params[0] = userId;
        int i = 1;
        for (String key : pageKeys) {
            params[i++] = key;
        }
        jdbcTemplate.update(
                "DELETE FROM user_page_access WHERE user_id = ? AND page_key IN (" + placeholders + ")",
                params);
    }

    @Override
    public void deleteAllByUserId(UUID userId) {
        if (jdbcTemplate == null || userId == null) {
            return;
        }
        jdbcTemplate.update("DELETE FROM user_page_access WHERE user_id = ?", userId);
    }
}
