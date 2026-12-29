package com.velan.production.shared.audit;

import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.persistence.PageQuery;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Query, facets, stats, export, and 30-day retention purge service for audit_logs.
 */
@Service
public class AuditQueryService {

    public static final int MIN_RETENTION_DAYS = 30;
    private static final Set<String> ALLOWED_SORT_FIELDS = Set.of("created_at", "action", "entity_type");
    private static final int EXPORT_MAX_ROWS = 10_000;

    private final AuditLogRepository repository;
    private final AuditService auditService;
    private final Clock utcClock;

    public AuditQueryService(AuditLogRepository repository) {
        this(repository, null, Clock.systemUTC());
    }

    @Autowired
    public AuditQueryService(
            AuditLogRepository repository,
            ObjectProvider<AuditService> auditServiceProvider,
            ObjectProvider<Clock> utcClockProvider) {
        this(
                repository,
                auditServiceProvider == null ? null : auditServiceProvider.getIfAvailable(),
                utcClockProvider == null ? Clock.systemUTC() : utcClockProvider.getIfAvailable(Clock::systemUTC));
    }

    public AuditQueryService(
            AuditLogRepository repository,
            AuditService auditService,
            Clock utcClock) {
        this.repository = repository;
        this.auditService = auditService;
        this.utcClock = utcClock == null ? Clock.systemUTC() : utcClock;
    }

    @Transactional(readOnly = true)
    public PageQuery.PageResult<AuditRecord> search(
            String entityType,
            String entityId,
            UUID scId,
            UUID actorId,
            AuditAction action,
            Instant from,
            Instant to,
            PageQuery pageQuery) {
        return search(entityType, entityId, scId, actorId, null, action, null, from, to, pageQuery);
    }

    @Transactional(readOnly = true)
    public PageQuery.PageResult<AuditRecord> search(
            String entityType,
            String entityId,
            UUID scId,
            UUID actorId,
            UUID departmentId,
            AuditAction action,
            String q,
            Instant from,
            Instant to,
            PageQuery pageQuery) {

        pageQuery.validateSort(ALLOWED_SORT_FIELDS);

        WhereClause where = buildWhereClause(entityType, entityId, scId, actorId, departmentId, action, q, from, to);

        String joinClause = """
                FROM audit_logs a
                LEFT JOIN users u ON u.id = a.actor_id
                LEFT JOIN departments d ON d.id = u.department_id
                """;

        long total = repository.count("SELECT COUNT(*) " + joinClause + where.sql(), where.params().toArray());

        String orderBy = resolveOrderBy(pageQuery.sort());
        List<Object> queryParams = new ArrayList<>(where.params());
        queryParams.add(pageQuery.size());
        queryParams.add((long) pageQuery.page() * pageQuery.size());

        String sql = "SELECT a.id, a.sc_id, a.request_id, a.actor_id, a.actor_role, "
                + "u.name AS actor_name, u.login AS actor_login, "
                + "d.id AS department_id, d.code AS department_code, d.name AS department_name, "
                + "a.action, a.entity_type, a.entity_id, a.details::text AS details, a.created_at "
                + joinClause + where.sql() + " ORDER BY " + orderBy + " LIMIT ? OFFSET ?";
        List<AuditRecord> items = repository.queryEnriched(sql, queryParams.toArray());
        int totalPages = total == 0 ? 0 : (int) Math.ceil((double) total / pageQuery.size());
        return new PageQuery.PageResult<>(items, pageQuery.page(), pageQuery.size(), total, totalPages);
    }

    @Transactional(readOnly = true)
    public AuditStats getStats() {
        Instant now = Instant.now(utcClock);
        Timestamp dayAgo = Timestamp.from(now.minus(Duration.ofHours(24)));
        Timestamp retentionCutoff = Timestamp.from(now.minus(Duration.ofDays(MIN_RETENTION_DAYS)));

        long total = repository.count("SELECT COUNT(*) FROM audit_logs", new Object[]{});
        long last24h = repository.count(
                "SELECT COUNT(*) FROM audit_logs WHERE created_at >= ?",
                new Object[]{dayAgo});
        long activeActors24h = repository.count(
                "SELECT COUNT(DISTINCT actor_id) FROM audit_logs WHERE created_at >= ? AND actor_id IS NOT NULL AND actor_id <> ?",
                new Object[]{dayAgo, AuditService.SYSTEM_ACTOR_ID});
        long olderThan30Days = repository.count(
                "SELECT COUNT(*) FROM audit_logs WHERE created_at < ?",
                new Object[]{retentionCutoff});

        return new AuditStats(total, last24h, activeActors24h, olderThan30Days, MIN_RETENTION_DAYS);
    }

    @Transactional(readOnly = true)
    public AuditFacets getFacets() {
        List<String> entityTypes = repository.queryStrings(
                "SELECT DISTINCT entity_type FROM audit_logs WHERE entity_type IS NOT NULL ORDER BY entity_type ASC");
        List<String> actions = repository.queryStrings(
                "SELECT DISTINCT action FROM audit_logs WHERE action IS NOT NULL ORDER BY action ASC");
        List<DepartmentFacet> departments = repository.queryDepartments();
        return new AuditFacets(entityTypes, actions, departments);
    }

    @Transactional(readOnly = true)
    public String exportCsv(
            String entityType,
            String entityId,
            UUID scId,
            UUID actorId,
            UUID departmentId,
            AuditAction action,
            String q,
            Instant from,
            Instant to) {
        WhereClause where = buildWhereClause(entityType, entityId, scId, actorId, departmentId, action, q, from, to);
        String joinClause = """
                FROM audit_logs a
                LEFT JOIN users u ON u.id = a.actor_id
                LEFT JOIN departments d ON d.id = u.department_id
                """;
        List<Object> queryParams = new ArrayList<>(where.params());
        queryParams.add(EXPORT_MAX_ROWS);
        String sql = "SELECT a.id, a.sc_id, a.request_id, a.actor_id, a.actor_role, "
                + "u.name AS actor_name, u.login AS actor_login, "
                + "d.id AS department_id, d.code AS department_code, d.name AS department_name, "
                + "a.action, a.entity_type, a.entity_id, a.details::text AS details, a.created_at "
                + joinClause + where.sql() + " ORDER BY a.created_at DESC LIMIT ?";
        List<AuditRecord> items = repository.queryEnriched(sql, queryParams.toArray());
        StringBuilder sb = new StringBuilder();
        sb.append("Timestamp,Actor Name,Actor Login,Role,Department,Action,Entity Type,Entity ID,Request ID,Details\n");
        for (AuditRecord r : items) {
            sb.append(csv(r.createdAt() == null ? "" : r.createdAt().toString())).append(',')
                    .append(csv(r.actorName())).append(',')
                    .append(csv(r.actorLogin())).append(',')
                    .append(csv(r.actorRole())).append(',')
                    .append(csv(r.departmentName())).append(',')
                    .append(csv(r.action())).append(',')
                    .append(csv(r.entityType())).append(',')
                    .append(csv(r.entityId())).append(',')
                    .append(csv(r.requestId())).append(',')
                    .append(csv(r.detailsJson()))
                    .append('\n');
        }
        return sb.toString();
    }

    @Transactional
    public PurgeResult purgeOlderThan(int olderThanDays, UUID actorId, String actorRole, String reason) {
        if (olderThanDays < MIN_RETENTION_DAYS) {
            throw new ValidationException(
                    "Audit logs must be retained for at least " + MIN_RETENTION_DAYS + " days");
        }
        Instant now = Instant.now(utcClock);
        Instant cutoff = now.minus(Duration.ofDays(olderThanDays));
        int deleted = repository.deleteBefore(cutoff);

        if (auditService != null) {
            auditService.record(
                    AuditEvent.of(
                            AuditAction.DELETE,
                            "AUDIT_LOG_RETENTION",
                            cutoff.toString(),
                            null,
                            Map.of("retentionDays", olderThanDays, "cutoff", cutoff.toString()),
                            Map.of("deletedCount", deleted, "cutoff", cutoff.toString()),
                            reason != null && !reason.isBlank()
                                    ? reason.trim()
                                    : "Purged audit logs older than " + olderThanDays + " days"),
                    actorId,
                    actorRole);
        }
        return new PurgeResult(deleted, cutoff, olderThanDays);
    }

    private static WhereClause buildWhereClause(
            String entityType,
            String entityId,
            UUID scId,
            UUID actorId,
            UUID departmentId,
            AuditAction action,
            String q,
            Instant from,
            Instant to) {
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> params = new ArrayList<>();

        if (entityType != null && !entityType.isBlank()) {
            where.append(" AND a.entity_type = ?");
            params.add(entityType.trim());
        }
        if (entityId != null && !entityId.isBlank()) {
            where.append(" AND a.entity_id = ?");
            params.add(entityId.trim());
        }
        if (scId != null) {
            where.append(" AND a.sc_id = ?");
            params.add(scId);
        }
        if (actorId != null) {
            where.append(" AND a.actor_id = ?");
            params.add(actorId);
        }
        if (departmentId != null) {
            where.append(" AND u.department_id = ?");
            params.add(departmentId);
        }
        if (action != null) {
            where.append(" AND a.action = ?");
            params.add(action.name());
        }
        if (q != null && !q.isBlank()) {
            String pattern = "%" + escapeLike(q.trim().toLowerCase()) + "%";
            where.append(" AND ("
                    + "LOWER(COALESCE(u.name, '')) LIKE ? ESCAPE '\\'"
                    + " OR LOWER(COALESCE(u.login, '')) LIKE ? ESCAPE '\\'"
                    + " OR LOWER(COALESCE(u.employee_id, '')) LIKE ? ESCAPE '\\'"
                    + " OR LOWER(COALESCE(d.name, '')) LIKE ? ESCAPE '\\'"
                    + " OR LOWER(COALESCE(a.actor_role, '')) LIKE ? ESCAPE '\\'"
                    + " OR LOWER(COALESCE(a.action, '')) LIKE ? ESCAPE '\\'"
                    + " OR LOWER(COALESCE(a.entity_type, '')) LIKE ? ESCAPE '\\'"
                    + " OR LOWER(COALESCE(a.entity_id, '')) LIKE ? ESCAPE '\\'"
                    + " OR LOWER(COALESCE(a.details::text, '')) LIKE ? ESCAPE '\\'"
                    + ")");
            for (int i = 0; i < 9; i++) {
                params.add(pattern);
            }
        }
        if (from != null) {
            where.append(" AND a.created_at >= ?");
            params.add(Timestamp.from(from));
        }
        if (to != null) {
            where.append(" AND a.created_at <= ?");
            params.add(Timestamp.from(to));
        }
        return new WhereClause(where.toString(), params);
    }

    private static String resolveOrderBy(String sort) {
        if (sort == null || sort.isBlank()) {
            return "a.created_at DESC";
        }
        String[] parts = sort.split(",");
        String field = parts[0].trim();
        String dir = parts.length > 1 && "asc".equalsIgnoreCase(parts[1].trim()) ? "ASC" : "DESC";
        return "a." + field + " " + dir;
    }

    private static String escapeLike(String value) {
        return value
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }

    private static String csv(String value) {
        if (value == null) return "";
        String escaped = value.replace("\"", "\"\"");
        if (escaped.contains(",") || escaped.contains("\"") || escaped.contains("\n") || escaped.contains("\r")) {
            return "\"" + escaped + "\"";
        }
        return escaped;
    }

    private record WhereClause(String sql, List<Object> params) {
    }

    public record DepartmentFacet(UUID id, String code, String name) {
    }

    public record AuditFacets(
            List<String> entityTypes,
            List<String> actions,
            List<DepartmentFacet> departments) {
    }

    public record AuditStats(
            long total,
            long last24Hours,
            long activeActors24h,
            long olderThan30Days,
            int retentionDays) {
    }

    public record PurgeResult(int deletedCount, Instant cutoff, int retentionDays) {
    }

    public record AuditRecord(
            UUID id,
            UUID scId,
            String requestId,
            UUID actorId,
            String actorRole,
            String actorName,
            String actorLogin,
            UUID departmentId,
            String departmentCode,
            String departmentName,
            String action,
            String entityType,
            String entityId,
            String detailsJson,
            Instant createdAt) {

        public AuditRecord(
                UUID id,
                UUID scId,
                String requestId,
                UUID actorId,
                String actorRole,
                String action,
                String entityType,
                String entityId,
                String detailsJson,
                Instant createdAt) {
            this(id, scId, requestId, actorId, actorRole, null, null, null, null, null,
                    action, entityType, entityId, detailsJson, createdAt);
        }
    }
}
