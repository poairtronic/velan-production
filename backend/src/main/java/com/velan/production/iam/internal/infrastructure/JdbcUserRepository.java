package com.velan.production.iam.internal.infrastructure;

import com.velan.production.iam.internal.domain.DepartmentRecord;
import com.velan.production.iam.internal.domain.SectionRecord;
import com.velan.production.iam.internal.domain.UserDetailRecord;
import com.velan.production.iam.internal.domain.UserRepository;
import com.velan.production.iam.internal.domain.UserSummaryRecord;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.persistence.PageQuery;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcUserRepository implements UserRepository {

    private static final Map<String, String> SORT_COLUMNS = Map.of(
            "name", "u.name",
            "login", "LOWER(u.login)",
            "employeeId", "u.employee_id",
            "createdAt", "u.created_at",
            "lastLoginAt", "u.last_login_at");

    private final JdbcTemplate jdbcTemplate;

    public JdbcUserRepository(ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        this.jdbcTemplate = jdbcTemplateProvider.getIfAvailable();
    }

    @Override
    public PageQuery.PageResult<UserSummaryRecord> findPage(
            PageQuery pageQuery,
            String q,
            UUID departmentId,
            UUID sectionId,
            String role,
            Boolean active) {
        if (jdbcTemplate == null) {
            return new PageQuery.PageResult<>(List.of(), pageQuery.page(), pageQuery.size(), 0L, 0);
        }

        StringBuilder where = new StringBuilder(" WHERE u.id <> ? AND u.deleted_at IS NULL");
        List<Object> params = new ArrayList<>();
        params.add(AuditService.SYSTEM_ACTOR_ID);
        if (active != null) {
            where.append(" AND u.active = ?");
            params.add(active);
        }
        if (departmentId != null) {
            where.append(" AND u.department_id = ?");
            params.add(departmentId);
        }
        if (sectionId != null) {
            where.append(" AND EXISTS (SELECT 1 FROM user_sections us WHERE us.user_id = u.id AND us.section_id = ?)");
            params.add(sectionId);
        }
        if (role != null && !role.isBlank()) {
            where.append(" AND r.name = ?");
            params.add(role.trim().toUpperCase());
        }
        if (q != null && !q.isBlank()) {
            String pattern = "%" + escapeLike(q.trim().toLowerCase()) + "%";
            where.append(" AND (LOWER(u.name) LIKE ? ESCAPE '\\'"
                    + " OR LOWER(u.login) LIKE ? ESCAPE '\\'"
                    + " OR LOWER(u.employee_id) LIKE ? ESCAPE '\\'"
                    + " OR LOWER(COALESCE(u.email, '')) LIKE ? ESCAPE '\\')");
            params.add(pattern);
            params.add(pattern);
            params.add(pattern);
            params.add(pattern);
        }

        String fromClause = """
                FROM users u
                JOIN departments d ON d.id = u.department_id
                LEFT JOIN user_roles ur ON ur.user_id = u.id
                LEFT JOIN roles r ON r.id = ur.role_id
                """;

        Long totalObj = jdbcTemplate.queryForObject(
                "SELECT COUNT(DISTINCT u.id) " + fromClause + where,
                Long.class,
                params.toArray());
        long total = totalObj == null ? 0L : totalObj;

        String orderBy = resolveOrderBy(pageQuery.sort());
        List<Object> pageParams = new ArrayList<>(params);
        pageParams.add(pageQuery.size());
        pageParams.add((long) pageQuery.page() * pageQuery.size());

        List<UserSummaryRow> rows = jdbcTemplate.query(
                "SELECT u.id, u.name, u.employee_id, u.login, u.email, u.phone, u.active, "
                        + "u.must_change_password, u.failed_login_count, u.locked_until, u.last_login_at, "
                        + "d.id AS dept_id, d.code AS dept_code, d.name AS dept_name, "
                        + "r.name AS role_name, u.created_at, u.updated_at "
                        + fromClause + where + " ORDER BY " + orderBy + " LIMIT ? OFFSET ?",
                (rs, rowNum) -> {
                    Timestamp lockedUntil = rs.getTimestamp("locked_until");
                    Timestamp lastLoginAt = rs.getTimestamp("last_login_at");
                    return new UserSummaryRow(
                            rs.getObject("id", UUID.class),
                            rs.getString("name"),
                            rs.getString("employee_id"),
                            rs.getString("login"),
                            rs.getString("email"),
                            rs.getString("phone"),
                            rs.getBoolean("active"),
                            rs.getBoolean("must_change_password"),
                            rs.getInt("failed_login_count"),
                            lockedUntil == null ? null : lockedUntil.toInstant(),
                            lastLoginAt == null ? null : lastLoginAt.toInstant(),
                            rs.getObject("dept_id", UUID.class),
                            rs.getString("dept_code"),
                            rs.getString("dept_name"),
                            rs.getString("role_name"),
                            rs.getTimestamp("created_at").toInstant(),
                            rs.getTimestamp("updated_at").toInstant());
                },
                pageParams.toArray());

        Map<UUID, List<UUID>> sectionsByUser = loadSectionIdsByUser(rows.stream().map(r -> r.id()).toList());
        List<UserSummaryRecord> items = rows.stream()
                .map(row -> new UserSummaryRecord(
                        row.id(),
                        row.name(),
                        row.employeeId(),
                        row.login(),
                        row.email(),
                        row.phone(),
                        row.active(),
                        row.mustChangePassword(),
                        row.failedLoginCount(),
                        row.lockedUntil(),
                        row.lastLoginAt(),
                        row.departmentId(),
                        row.departmentCode(),
                        row.departmentName(),
                        row.role(),
                        sectionsByUser.getOrDefault(row.id(), List.of()),
                        row.createdAt(),
                        row.updatedAt()))
                .toList();

        int totalPages = total == 0 ? 0 : (int) Math.ceil((double) total / pageQuery.size());
        return new PageQuery.PageResult<>(items, pageQuery.page(), pageQuery.size(), total, totalPages);
    }

    @Override
    public DirectoryStats countDirectoryStats(Instant now) {
        if (jdbcTemplate == null) {
            return new DirectoryStats(0L, 0L, 0L, 0L);
        }
        Timestamp ts = Timestamp.from(now);
        return jdbcTemplate.queryForObject("""
                SELECT COUNT(*) AS total,
                       COUNT(*) FILTER (WHERE active = TRUE) AS active_count,
                       COUNT(*) FILTER (WHERE active = FALSE) AS inactive_count,
                       COUNT(*) FILTER (WHERE locked_until IS NOT NULL AND locked_until > ?) AS locked_count
                FROM users
                WHERE id <> ? AND deleted_at IS NULL
                """,
                (rs, rowNum) -> new DirectoryStats(
                        rs.getLong("total"),
                        rs.getLong("active_count"),
                        rs.getLong("inactive_count"),
                        rs.getLong("locked_count")),
                ts,
                AuditService.SYSTEM_ACTOR_ID);
    }

    @Override
    public Optional<UserDetailRecord> findDetailById(UUID id) {
        if (jdbcTemplate == null || id == null) {
            return Optional.empty();
        }
        List<UserDetailRow> rows = jdbcTemplate.query("""
                SELECT u.id, u.name, u.employee_id, u.login, u.phone, u.email, u.active,
                       u.must_change_password, u.failed_login_count, u.locked_until, u.last_login_at,
                       u.password_changed_at, u.created_at, u.updated_at,
                       d.id AS dept_id, d.code AS dept_code, d.name AS dept_name,
                       d.active AS dept_active, d.created_at AS dept_created_at, d.updated_at AS dept_updated_at,
                       r.name AS role_name
                FROM users u
                JOIN departments d ON d.id = u.department_id
                LEFT JOIN user_roles ur ON ur.user_id = u.id
                LEFT JOIN roles r ON r.id = ur.role_id
                WHERE u.id = ? AND u.id <> ? AND u.deleted_at IS NULL
                """,
                (rs, rowNum) -> {
                    Timestamp lockedUntil = rs.getTimestamp("locked_until");
                    Timestamp lastLoginAt = rs.getTimestamp("last_login_at");
                    Timestamp pwdChangedAt = rs.getTimestamp("password_changed_at");
                    return new UserDetailRow(
                            rs.getObject("id", UUID.class),
                            rs.getString("name"),
                            rs.getString("employee_id"),
                            rs.getString("login"),
                            rs.getString("phone"),
                            rs.getString("email"),
                            rs.getBoolean("active"),
                            new DepartmentRecord(
                                    rs.getObject("dept_id", UUID.class),
                                    rs.getString("dept_code"),
                                    rs.getString("dept_name"),
                                    rs.getBoolean("dept_active"),
                                    rs.getTimestamp("dept_created_at").toInstant(),
                                    rs.getTimestamp("dept_updated_at").toInstant()),
                            rs.getString("role_name"),
                            rs.getBoolean("must_change_password"),
                            rs.getInt("failed_login_count"),
                            lockedUntil == null ? null : lockedUntil.toInstant(),
                            lastLoginAt == null ? null : lastLoginAt.toInstant(),
                            pwdChangedAt == null ? null : pwdChangedAt.toInstant(),
                            rs.getTimestamp("created_at").toInstant(),
                            rs.getTimestamp("updated_at").toInstant());
                },
                id,
                AuditService.SYSTEM_ACTOR_ID);
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        UserDetailRow row = rows.getFirst();
        List<SectionRecord> sections = jdbcTemplate.query("""
                SELECT s.id, s.code, s.name, s.active, s.created_at, s.updated_at
                FROM user_sections us
                JOIN sections s ON s.id = us.section_id
                WHERE us.user_id = ?
                ORDER BY s.name ASC, s.id ASC
                """,
                (rs, rowNum) -> new SectionRecord(
                        rs.getObject("id", UUID.class),
                        rs.getString("code"),
                        rs.getString("name"),
                        rs.getBoolean("active"),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("updated_at").toInstant()),
                id);
        return Optional.of(new UserDetailRecord(
                row.id(),
                row.name(),
                row.employeeId(),
                row.login(),
                row.phone(),
                row.email(),
                row.active(),
                row.department(),
                row.role(),
                sections,
                row.mustChangePassword(),
                row.failedLoginCount(),
                row.lockedUntil(),
                row.lastLoginAt(),
                row.passwordChangedAt(),
                row.createdAt(),
                row.updatedAt()));
    }

    @Override
    public boolean existsByNormalizedLogin(String normalizedLogin) {
        if (jdbcTemplate == null || normalizedLogin == null) {
            return false;
        }
        Boolean exists = jdbcTemplate.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM users WHERE LOWER(login) = ?)",
                Boolean.class,
                normalizedLogin);
        return Boolean.TRUE.equals(exists);
    }

    @Override
    public boolean existsByEmployeeId(String employeeId, UUID excludeId) {
        if (jdbcTemplate == null || employeeId == null) {
            return false;
        }
        if (excludeId == null) {
            Boolean exists = jdbcTemplate.queryForObject(
                    "SELECT EXISTS (SELECT 1 FROM users WHERE employee_id = ?)",
                    Boolean.class,
                    employeeId);
            return Boolean.TRUE.equals(exists);
        }
        Boolean exists = jdbcTemplate.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM users WHERE employee_id = ? AND id <> ?)",
                Boolean.class,
                employeeId,
                excludeId);
        return Boolean.TRUE.equals(exists);
    }

    @Override
    public Optional<UUID> findRoleIdByName(String roleName) {
        if (jdbcTemplate == null || roleName == null) {
            return Optional.empty();
        }
        List<UUID> ids = jdbcTemplate.queryForList(
                "SELECT id FROM roles WHERE name = ?",
                UUID.class,
                roleName);
        return ids.stream().findFirst();
    }

    @Override
    public long countActiveAdmins() {
        if (jdbcTemplate == null) {
            return 0L;
        }
        Long count = jdbcTemplate.queryForObject("""
                SELECT COUNT(DISTINCT u.id)
                FROM users u
                JOIN user_roles ur ON ur.user_id = u.id
                JOIN roles r ON r.id = ur.role_id
                WHERE r.name = 'ADMIN' AND u.active = TRUE AND u.deleted_at IS NULL AND u.id <> ?
                """, Long.class, AuditService.SYSTEM_ACTOR_ID);
        return count == null ? 0L : count;
    }

    @Override
    public void insertUser(
            UUID id,
            String name,
            String login,
            String passwordHash,
            String employeeId,
            UUID departmentId,
            String phone,
            String email,
            Instant now) {
        Timestamp ts = Timestamp.from(now);
        jdbcTemplate.update("""
                INSERT INTO users (
                    id, name, login, password_hash, employee_id, department_id,
                    phone, email, active, created_at, updated_at,
                    failed_login_count, locked_until, must_change_password, password_changed_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, TRUE, ?, ?, 0, NULL, TRUE, NULL)
                """,
                id, name, login, passwordHash, employeeId, departmentId, phone, email, ts, ts);
    }

    @Override
    public void updateUserProfile(
            UUID id,
            String name,
            String employeeId,
            UUID departmentId,
            String phone,
            String email,
            Instant now) {
        jdbcTemplate.update("""
                UPDATE users
                SET name = ?, employee_id = ?, department_id = ?, phone = ?, email = ?, updated_at = ?
                WHERE id = ?
                """,
                name, employeeId, departmentId, phone, email, Timestamp.from(now), id);
    }

    @Override
    public void updateActive(UUID id, boolean active, Instant now) {
        jdbcTemplate.update(
                "UPDATE users SET active = ?, updated_at = ? WHERE id = ?",
                active, Timestamp.from(now), id);
    }

    @Override
    public void softDelete(UUID id, UUID deletedBy, Instant now) {
        Timestamp ts = Timestamp.from(now);
        jdbcTemplate.update("""
                UPDATE users
                SET active = FALSE,
                    deleted_at = ?,
                    deleted_by = ?,
                    updated_at = ?
                WHERE id = ? AND deleted_at IS NULL
                """,
                ts, deletedBy, ts, id);
    }

    @Override
    public void resetPassword(UUID id, String passwordHash, Instant now) {
        Timestamp ts = Timestamp.from(now);
        jdbcTemplate.update("""
                UPDATE users
                SET password_hash = ?,
                    must_change_password = TRUE,
                    password_changed_at = ?,
                    failed_login_count = 0,
                    locked_until = NULL,
                    updated_at = ?
                WHERE id = ?
                """,
                passwordHash, ts, ts, id);
    }

    @Override
    public void clearLockout(UUID id, Instant now) {
        jdbcTemplate.update(
                "UPDATE users SET failed_login_count = 0, locked_until = NULL, updated_at = ? WHERE id = ?",
                Timestamp.from(now), id);
    }

    @Override
    public void replaceUserRole(UUID userId, UUID roleId, UUID assignedBy, Instant now) {
        jdbcTemplate.update("DELETE FROM user_roles WHERE user_id = ?", userId);
        jdbcTemplate.update(
                "INSERT INTO user_roles (id, user_id, role_id, assigned_by, assigned_at) VALUES (?, ?, ?, ?, ?)",
                UUID.randomUUID(), userId, roleId, assignedBy, Timestamp.from(now));
    }

    @Override
    public void replaceUserSections(UUID userId, List<UUID> sectionIds, Instant now) {
        jdbcTemplate.update("DELETE FROM user_sections WHERE user_id = ?", userId);
        if (sectionIds == null || sectionIds.isEmpty()) {
            return;
        }
        Timestamp ts = Timestamp.from(now);
        List<Object[]> batchArgs = sectionIds.stream()
                .map(sectionId -> new Object[]{UUID.randomUUID(), userId, sectionId, ts})
                .toList();
        jdbcTemplate.batchUpdate(
                "INSERT INTO user_sections (id, user_id, section_id, assigned_at) VALUES (?, ?, ?, ?)",
                batchArgs);
    }

    private Map<UUID, List<UUID>> loadSectionIdsByUser(List<UUID> userIds) {
        if (userIds.isEmpty()) {
            return Map.of();
        }
        String placeholders = String.join(",", Collections.nCopies(userIds.size(), "?"));
        Map<UUID, List<UUID>> result = new LinkedHashMap<>();
        jdbcTemplate.query(
                "SELECT user_id, section_id FROM user_sections WHERE user_id IN (" + placeholders + ") ORDER BY assigned_at ASC",
                rs -> {
                    UUID userId = rs.getObject("user_id", UUID.class);
                    UUID sectionId = rs.getObject("section_id", UUID.class);
                    result.computeIfAbsent(userId, k -> new ArrayList<>()).add(sectionId);
                },
                userIds.toArray());
        return result;
    }

    private static String resolveOrderBy(String sort) {
        if (sort == null || sort.isBlank()) {
            return "u.name ASC, u.id ASC";
        }
        String[] parts = sort.split(",");
        String field = parts[0].trim();
        String column = SORT_COLUMNS.getOrDefault(field, "u.name");
        String direction = parts.length > 1 && "desc".equalsIgnoreCase(parts[1].trim()) ? "DESC" : "ASC";
        return column + " " + direction + ", u.id ASC";
    }

    private static String escapeLike(String value) {
        return value
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }

    private record UserSummaryRow(
            UUID id,
            String name,
            String employeeId,
            String login,
            String email,
            String phone,
            boolean active,
            boolean mustChangePassword,
            int failedLoginCount,
            Instant lockedUntil,
            Instant lastLoginAt,
            UUID departmentId,
            String departmentCode,
            String departmentName,
            String role,
            Instant createdAt,
            Instant updatedAt) {
    }

    private record UserDetailRow(
            UUID id,
            String name,
            String employeeId,
            String login,
            String phone,
            String email,
            boolean active,
            DepartmentRecord department,
            String role,
            boolean mustChangePassword,
            int failedLoginCount,
            Instant lockedUntil,
            Instant lastLoginAt,
            Instant passwordChangedAt,
            Instant createdAt,
            Instant updatedAt) {
    }
}
