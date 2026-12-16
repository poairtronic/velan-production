package com.velan.production.engineering.internal.application;

import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ValidationException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class ArchivePurgeService {

    private final NamedParameterJdbcTemplate jdbc;
    private final AuditService auditService;

    public ArchivePurgeService(NamedParameterJdbcTemplate jdbc, AuditService auditService) {
        this.jdbc = jdbc;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public DryRunPreview preview(int archiveOlderThanDays, int purgeOlderThanDays) {
        Instant archiveCutoff = cutoffInstant(archiveOlderThanDays);
        Instant purgeCutoff = cutoffInstant(purgeOlderThanDays);
        Integer archivable = jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM sc_headers sh
                LEFT JOIN sc_completion_summaries scs ON scs.sc_id = sh.id
                WHERE sh.archived_at IS NULL
                  AND (sh.status = 'CANCELLED' OR scs.lifecycle_stage = 'DELIVERED')
                  AND sh.updated_at < :cutoff
                """, new MapSqlParameterSource("cutoff", Timestamp.from(archiveCutoff)), Integer.class);
        Integer purgeable = jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM sc_headers sh
                WHERE sh.archived_at IS NOT NULL
                  AND sh.archived_at < :cutoff
                """, new MapSqlParameterSource("cutoff", Timestamp.from(purgeCutoff)), Integer.class);
        return new DryRunPreview(archivable != null ? archivable : 0, purgeable != null ? purgeable : 0);
    }

    @Transactional(readOnly = true)
    public List<ArchivedScItem> listArchived() {
        return jdbc.query("""
                SELECT id, sc_number, status, archived_at, archived_by, archive_reason
                FROM sc_headers
                WHERE archived_at IS NOT NULL
                ORDER BY archived_at DESC
                LIMIT 100
                """, new MapSqlParameterSource(),
                (rs, i) -> new ArchivedScItem(
                        rs.getObject("id", UUID.class),
                        rs.getString("sc_number"),
                        rs.getString("status"),
                        rs.getTimestamp("archived_at").toInstant(),
                        rs.getObject("archived_by", UUID.class),
                        rs.getString("archive_reason")
                ));
    }

    @Transactional
    public int archive(int olderThanDays, String reason, UUID actorId) {
        validateReason(reason);
        Instant cutoff = cutoffInstant(olderThanDays);
        Instant now = Instant.now();
        int updated = jdbc.update("""
                UPDATE sc_headers sh
                SET archived_at = :now,
                    archived_by = :actorId,
                    archive_reason = :reason
                WHERE sh.archived_at IS NULL
                  AND sh.updated_at < :cutoff
                  AND (
                      sh.status = 'CANCELLED'
                      OR EXISTS (
                          SELECT 1 FROM sc_completion_summaries scs
                          WHERE scs.sc_id = sh.id AND scs.lifecycle_stage = 'DELIVERED'
                      )
                  )
                """, new MapSqlParameterSource()
                .addValue("now", Timestamp.from(now))
                .addValue("actorId", actorId)
                .addValue("reason", reason.trim())
                .addValue("cutoff", Timestamp.from(cutoff)));

        auditService.record(AuditEvent.of(
                AuditAction.UPDATE,
                "sc_headers",
                "archive_batch",
                null,
                null,
                Map.of("archivedCount", updated, "olderThanDays", olderThanDays, "reason", reason.trim()),
                "Archived eligible Delivered/Cancelled Size Cards"));
        return updated;
    }

    @Transactional
    public int restore(UUID scId, String reason, UUID actorId) {
        if (scId == null) {
            throw new ValidationException("scId is required");
        }
        validateReason(reason);
        int updated = jdbc.update("""
                UPDATE sc_headers
                SET archived_at = NULL,
                    archived_by = NULL,
                    archive_reason = NULL
                WHERE id = :scId
                  AND archived_at IS NOT NULL
                """, new MapSqlParameterSource("scId", scId));

        auditService.record(AuditEvent.of(
                AuditAction.UPDATE,
                "sc_headers",
                scId.toString(),
                null,
                null,
                Map.of("restoredCount", updated, "reason", reason.trim()),
                "Restored archived Size Card"));
        return updated;
    }

    @Transactional
    public int purge(int olderThanDays, String reason, UUID actorId) {
        validateReason(reason);
        Instant cutoff = cutoffInstant(olderThanDays);
        int deleted = jdbc.update("""
                DELETE FROM sc_headers
                WHERE archived_at IS NOT NULL
                  AND archived_at < :cutoff
                """, new MapSqlParameterSource("cutoff", Timestamp.from(cutoff)));

        auditService.record(AuditEvent.of(
                AuditAction.DELETE,
                "sc_headers",
                "purge_batch",
                null,
                null,
                Map.of("purgedCount", deleted, "olderThanDays", olderThanDays, "reason", reason.trim()),
                "Purged archived Size Cards"));
        return deleted;
    }

    public static void validateReason(String reason) {
        if (reason == null || reason.trim().length() < 10) {
            throw new ValidationException("reason must be at least 10 characters");
        }
    }

    public static Instant cutoffInstant(int olderThanDays) {
        return Instant.now().minus(Math.max(1, olderThanDays), ChronoUnit.DAYS);
    }

    public record DryRunPreview(int archivableScCount, int purgeableScCount) {}
    public record ArchivedScItem(UUID scId, String scNumber, String status, Instant archivedAt, UUID archivedBy, String archiveReason) {}
}
