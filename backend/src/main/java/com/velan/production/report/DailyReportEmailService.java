package com.velan.production.report;

import com.velan.production.report.domain.DailyReportRunStatus;

import com.velan.production.notification.api.EmailOutboxStorePort;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Resolves configured ADMIN/MANAGEMENT recipients and enqueues the daily 9 AM IST report email.
 */
@Service
public class DailyReportEmailService {

    private static final Logger log = LoggerFactory.getLogger(DailyReportEmailService.class);
    private static final List<String> ALLOWED_ROLES = List.of("ADMIN", "MANAGEMENT");

    private final NamedParameterJdbcTemplate jdbc;
    private final EmailOutboxStorePort emailOutboxStore;

    public DailyReportEmailService(NamedParameterJdbcTemplate jdbc, EmailOutboxStorePort emailOutboxStore) {
        this.jdbc = jdbc;
        this.emailOutboxStore = emailOutboxStore;
    }

    @Autowired
    public DailyReportEmailService(
            ObjectProvider<NamedParameterJdbcTemplate> jdbcProvider,
            EmailOutboxStorePort emailOutboxStore) {
        this(jdbcProvider != null ? jdbcProvider.getIfAvailable() : null, emailOutboxStore);
    }

    public int enqueueDailyReportEmails(DailyReportRun run, boolean forceResend, Instant now) {
        if (run == null || run.status() != DailyReportRunStatus.GENERATED || run.storageKey() == null) {
            return 0;
        }
        List<String> enabledRoles = resolveEnabledRoles();
        if (enabledRoles.isEmpty()) {
            log.info("No enabled roles for DAILY_REPORT_READY; skipping email enqueue for {}", run.reportDate());
            return 0;
        }

        List<RecipientUser> recipients = findActiveRecipients(enabledRoles);
        String filename = "velan-daily-report-" + run.reportDate() + ".xlsx";
        String subject = "Velan Daily Production Report - " + run.reportDate() + " (9 AM IST)";
        String body = "Please find attached the daily 9 AM IST consolidated production report for "
                + run.reportDate() + ".";

        int enqueued = 0;
        for (RecipientUser user : recipients) {
            if (user.email() == null || user.email().isBlank()) {
                log.warn("Skipping daily report email for user {} ({}): no email configured",
                        user.id(), user.username());
                continue;
            }
            if (emailOutboxStore.enqueueReportEmail(
                    user.id(),
                    user.email().trim(),
                    subject,
                    body,
                    run.storageKey(),
                    filename,
                    run.reportDate(),
                    forceResend,
                    now)) {
                enqueued++;
            }
        }
        return enqueued;
    }

    List<String> resolveEnabledRoles() {
        if (jdbc == null) {
            return ALLOWED_ROLES;
        }
        List<String> roles = jdbc.queryForList("""
                SELECT role_code
                FROM notification_policy_rules
                WHERE event_type = 'DAILY_REPORT_READY'
                  AND enabled = TRUE
                  AND role_code IN ('ADMIN', 'MANAGEMENT')
                """, new MapSqlParameterSource(), String.class);
        return roles;
    }

    List<RecipientUser> findActiveRecipients(List<String> roles) {
        if (jdbc == null || roles.isEmpty()) {
            return List.of();
        }
        return jdbc.query("""
                SELECT DISTINCT u.id, u.email
                FROM users u
                JOIN user_roles ur ON ur.user_id = u.id
                JOIN roles r ON r.id = ur.role_id
                WHERE u.active = TRUE
                  AND r.name IN (:roles)
                ORDER BY u.email
                """, new MapSqlParameterSource("roles", roles),
                (rs, i) -> new RecipientUser(
                        rs.getObject("id", UUID.class),
                        rs.getObject("id", UUID.class).toString(),
                        rs.getString("email")));
    }

    public record RecipientUser(UUID id, String username, String email) {
    }
}
