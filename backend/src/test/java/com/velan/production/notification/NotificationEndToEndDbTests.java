package com.velan.production.notification;

import com.velan.production.notification.api.EmailOutboxEnqueuePort;
import com.velan.production.notification.api.NotificationProducerPort;
import com.velan.production.notification.api.NotificationProperties;
import com.velan.production.notification.api.NotificationRecipientResolverPort;
import com.velan.production.notification.api.NotificationRepositoryPort;
import com.velan.production.notification.api.domain.NotificationEventType;
import com.velan.production.notification.api.domain.NotificationLinkType;
import com.velan.production.notification.api.domain.NotificationPriority;
import com.velan.production.notification.internal.api.NotificationSseService;
import com.velan.production.notification.internal.application.NotificationInboxService;
import com.velan.production.notification.internal.application.NotificationPolicyService;
import com.velan.production.notification.internal.application.RecipientResolver;
import com.velan.production.notification.internal.infrastructure.JdbcNotificationRepository;
import com.velan.production.notification.internal.infrastructure.PersistentNotificationProducerAdapter;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class NotificationEndToEndDbTests {

    private static final Instant NOW = Instant.parse("2026-12-30T09:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final UUID SYSTEM_USER_ID = UUID.fromString("00000000-0000-0000-0000-000000000000");
    private static final UUID SYSTEM_DEPT_ID = UUID.fromString("11111111-1111-4111-8111-111111111001");

    @Test
    void allTenEventTypesTargetExpectedRolesAndRespectOverridesAndSections() throws Exception {
        DatabaseTestSupport.DbConfig cfg = DatabaseTestSupport.requireDatabaseUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_notif_e2e_target", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            NamedParameterJdbcTemplate jdbc = new NamedParameterJdbcTemplate(ds);
            RecipientResolver resolver = new RecipientResolver(jdbc);

            UUID sectionA = insertSection(conn, "SEC-A");
            UUID sectionB = insertSection(conn, "SEC-B");

            UUID admin = insertUser(conn, "admin1", "ADMIN", true, sectionA);
            UUID pm = insertUser(conn, "pm1", "PM", true, sectionA);
            UUID pmInactive = insertUser(conn, "pm_inactive", "PM", false, sectionA);
            UUID qcA = insertUser(conn, "qc_a", "QC", true, sectionA);
            UUID qcB = insertUser(conn, "qc_b", "QC", true, sectionB);
            UUID mgmt = insertUser(conn, "mgmt1", "MANAGEMENT", true, sectionA);
            UUID op1 = insertUser(conn, "op1", "OPERATOR", true, sectionA);
            UUID op2 = insertUser(conn, "op2", "OPERATOR", true, sectionA);
            UUID designer = insertUser(conn, "des1", "DESIGNER", true, sectionA);

            var global = NotificationRecipientResolverPort.RecipientScope.global();

            // 1. Default seeded targeting for every event type
            assertThat(resolver.resolveRecipients(NotificationEventType.QC_PENDING_DISPOSITION, global))
                    .containsExactlyInAnyOrder(pm);
            assertThat(resolver.resolveRecipients(NotificationEventType.MATERIAL_READY, global))
                    .containsExactlyInAnyOrder(pm);
            assertThat(resolver.resolveRecipients(NotificationEventType.MATERIAL_REDUCED, global))
                    .containsExactlyInAnyOrder(pm);
            assertThat(resolver.resolveRecipients(NotificationEventType.VENDOR_DC_ATTENTION, global))
                    .containsExactlyInAnyOrder(pm, qcA, qcB);
            assertThat(resolver.resolveRecipients(NotificationEventType.VENDOR_DC_ATTENTION,
                    new NotificationRecipientResolverPort.RecipientScope(sectionA, null, null)))
                    .containsExactlyInAnyOrder(pm, qcA);
            assertThat(resolver.resolveRecipients(NotificationEventType.ECR_DELIVERY_FAILED, global))
                    .containsExactlyInAnyOrder(pm, admin);
            assertThat(resolver.resolveRecipients(NotificationEventType.REPLACEMENT_AWAITING_RELEASE, global))
                    .containsExactlyInAnyOrder(pm);
            assertThat(resolver.resolveRecipients(NotificationEventType.SC_DELIVERED, global))
                    .containsExactlyInAnyOrder(pm, mgmt);
            assertThat(resolver.resolveRecipients(NotificationEventType.DAILY_REPORT_READY, global))
                    .containsExactlyInAnyOrder(admin, mgmt);
            assertThat(resolver.resolveRecipients(NotificationEventType.QC_PASSED_OPERATOR_OOT, global))
                    .containsExactlyInAnyOrder(admin);
            assertThat(resolver.resolveRecipients(NotificationEventType.DAILY_PRIORITY_ASSIGNED,
                    new NotificationRecipientResolverPort.RecipientScope(sectionA, op1, null)))
                    .containsExactlyInAnyOrder(op1);

            // Inactive & system users never receive notifications
            assertThat(resolver.resolveRecipients(NotificationEventType.MATERIAL_READY, global))
                    .doesNotContain(pmInactive, SYSTEM_USER_ID);
            assertThat(resolver.resolveRecipients(NotificationEventType.DAILY_PRIORITY_ASSIGNED,
                    new NotificationRecipientResolverPort.RecipientScope(sectionA, op2, null)))
                    .doesNotContain(op1);

            // 2. Explicit mute override (enabled = FALSE) excludes user
            insertNotificationOverride(conn, qcA, NotificationEventType.VENDOR_DC_ATTENTION, false, admin);
            assertThat(resolver.resolveRecipients(NotificationEventType.VENDOR_DC_ATTENTION, global))
                    .containsExactlyInAnyOrder(pm, qcB);

            // 3. Explicit module DENY permission override excludes user
            insertPermissionOverride(conn, mgmt, "SC_STATUS_VIEW", "DENY", admin);
            assertThat(resolver.resolveRecipients(NotificationEventType.SC_DELIVERED, global))
                    .containsExactlyInAnyOrder(pm);

            // 4. Explicit ENABLE override (enabled = TRUE) for a user whose role isn't enabled
            insertNotificationOverride(conn, designer, NotificationEventType.SC_DELIVERED, true, admin);
            assertThat(resolver.resolveRecipients(NotificationEventType.SC_DELIVERED, global))
                    .containsExactlyInAnyOrder(pm, designer);
        });
    }

    @Test
    void publishCommitsSignalsAfterCommitAndDedupePreventsOrphansAndPhantomSignals() throws Exception {
        DatabaseTestSupport.DbConfig cfg = DatabaseTestSupport.requireDatabaseUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_notif_e2e_tx", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            NamedParameterJdbcTemplate jdbc = new NamedParameterJdbcTemplate(ds);
            DataSourceTransactionManager txManager = new DataSourceTransactionManager(ds);
            TransactionTemplate tx = new TransactionTemplate(txManager);

            UUID sectionA = insertSection(conn, "SEC-TX");
            UUID pm1 = insertUser(conn, "tx_pm1", "PM", true, sectionA);
            UUID mgmt1 = insertUser(conn, "tx_mgmt1", "MANAGEMENT", true, sectionA);

            RecipientResolver resolver = new RecipientResolver(jdbc);
            JdbcNotificationRepository repo = new JdbcNotificationRepository(jdbc);
            EmailOutboxEnqueuePort emailPort = mock(EmailOutboxEnqueuePort.class);

            List<String> events = new ArrayList<>();
            NotificationSseService sse = new NotificationSseService(FIXED_CLOCK) {
                @Override
                public void signalUnreadChanged(UUID userId) {
                    events.add("sse:" + userId);
                }
            };

            PersistentNotificationProducerAdapter adapter = new PersistentNotificationProducerAdapter(
                    resolver, repo, NotificationProperties.defaults(), JsonMapper.builder().build(),
                    FIXED_CLOCK, emailPort, sse);
            NotificationInboxService inbox = new NotificationInboxService(repo, FIXED_CLOCK, sse);
            NotificationPolicyService policy = new NotificationPolicyService(jdbc, mock(AuditService.class));

            UUID scId = UUID.randomUUID();
            var cmd = new NotificationProducerPort.NotificationCommand(
                    NotificationEventType.SC_DELIVERED,
                    NotificationPriority.NORMAL,
                    "Size Card Delivered",
                    "Size Card SC-100 delivered",
                    NotificationLinkType.SIZE_CARD,
                    scId,
                    "SC_DELIVERED:sc-100",
                    Map.of("scId", scId.toString()),
                    NotificationRecipientResolverPort.RecipientScope.global());

            // 1. Rollback writes zero rows and emits zero SSE signals
            tx.executeWithoutResult(status -> {
                adapter.publish(cmd);
                assertThat(events).isEmpty();
                status.setRollbackOnly();
            });
            assertThat(countRows(conn, "notifications")).isZero();
            assertThat(countRows(conn, "notification_recipients")).isZero();
            assertThat(events).isEmpty();
            // Reset mock after rolled-back tx (real email_outbox rows roll back with the tx).
            org.mockito.Mockito.clearInvocations(emailPort);

            // 2. Commit writes 1 notification + 2 recipients, fires SSE strictly AFTER commit
            tx.executeWithoutResult(status -> {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void beforeCommit(boolean readOnly) { events.add("beforeCommit"); }
                });
                adapter.publish(cmd);
                assertThat(events).isEmpty();
            });
            assertThat(countRows(conn, "notifications")).isEqualTo(1);
            assertThat(countRows(conn, "notification_recipients")).isEqualTo(2);
            assertThat(events.get(0)).isEqualTo("beforeCommit");
            assertThat(events).containsExactlyInAnyOrder("beforeCommit", "sse:" + pm1, "sse:" + mgmt1);
            verify(emailPort, times(1)).enqueueForNotification(any(), any());

            // 3. Full dedupe replay creates ZERO orphan notifications rows, ZERO emails, ZERO SSE
            events.clear();
            tx.executeWithoutResult(status -> adapter.publish(cmd));
            assertThat(countRows(conn, "notifications")).isEqualTo(1);
            assertThat(countRows(conn, "notification_recipients")).isEqualTo(2);
            assertThat(events).isEmpty();
            verify(emailPort, times(1)).enqueueForNotification(any(), any());

            // 4. Partial dedupe (add new PM user, replay same dedupeKey) inserts ONLY new PM and signals ONLY new PM
            UUID pm2 = insertUser(conn, "tx_pm2", "PM", true, sectionA);
            events.clear();
            tx.executeWithoutResult(status -> adapter.publish(cmd));
            assertThat(countRows(conn, "notifications")).isEqualTo(2);
            assertThat(countRows(conn, "notification_recipients")).isEqualTo(3);
            assertThat(events).containsExactly("sse:" + pm2);
            verify(emailPort, times(1)).enqueueForNotification(any(), eq(List.of(pm2)));

            // 5. Real nullable metadataJson = null works cleanly on PostgreSQL
            var nullMetaCmd = new NotificationProducerPort.NotificationCommand(
                    NotificationEventType.MATERIAL_READY,
                    NotificationPriority.NORMAL,
                    "Material Ready",
                    "Ready now",
                    NotificationLinkType.SIZE_CARD,
                    scId,
                    "MATERIAL_READY:nullmeta",
                    null,
                    NotificationRecipientResolverPort.RecipientScope.global());
            tx.executeWithoutResult(status -> adapter.publish(nullMetaCmd));
            assertThat(repo.countUnread(pm1)).isEqualTo(2L);

            // 6. Inbox list + filters + markRead + dismiss + SSE signaling only on state change
            var pm1Inbox = inbox.list(pm1, 0, 20, true, NotificationPriority.NORMAL, NotificationEventType.SC_DELIVERED);
            assertThat(pm1Inbox.totalElements()).isEqualTo(1L);
            UUID notifId = pm1Inbox.items().get(0).id();

            events.clear();
            Integer readUpdated = tx.execute(status -> inbox.markRead(pm1, notifId));
            Integer readReplay = tx.execute(status -> inbox.markRead(pm1, notifId));
            assertThat(readUpdated).isEqualTo(1);
            assertThat(readReplay).isZero(); // idempotent, no extra SSE
            assertThat(events).containsExactly("sse:" + pm1);

            events.clear();
            Integer dismissUpdated = tx.execute(status -> inbox.dismiss(pm1, notifId));
            assertThat(dismissUpdated).isEqualTo(1);
            assertThat(events).containsExactly("sse:" + pm1);
            assertThat(inbox.list(pm1, 0, 20, null, null, NotificationEventType.SC_DELIVERED).totalElements()).isZero();

            // 7. Read-only my-settings reflects roles & overrides
            insertNotificationOverride(conn, pm1, NotificationEventType.SC_DELIVERED, false, pm1);
            var mySettings = policy.listEffectiveSettingsForUser(pm1);
            var scSetting = mySettings.stream()
                    .filter(s -> s.eventType() == NotificationEventType.SC_DELIVERED)
                    .findFirst().orElseThrow();
            assertThat(scSetting.roleEnabled()).isTrue();
            assertThat(scSetting.overridden()).isTrue();
            assertThat(scSetting.effectiveEnabled()).isFalse();

            // 8. Non-zero email settings unused/never break query
            verify(emailPort, never()).enqueueForNotification(any(), eq(List.of()));
        });
    }

    private static UUID insertSection(Connection conn, String code) throws Exception {
        UUID id = UUID.randomUUID();
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO sections (id, code, name, active) VALUES (?, ?, ?, TRUE)")) {
            ps.setObject(1, id);
            ps.setString(2, code);
            ps.setString(3, code);
            ps.executeUpdate();
        }
        return id;
    }

    private static UUID insertUser(Connection conn, String login, String roleName, boolean active, UUID sectionId) throws Exception {
        UUID userId = UUID.randomUUID();
        try (PreparedStatement ps = conn.prepareStatement("""
                INSERT INTO users (id, employee_id, name, department_id, login, password_hash, active, must_change_password)
                VALUES (?, ?, ?, ?, ?, 'hash', ?, FALSE)
                """)) {
            ps.setObject(1, userId);
            ps.setString(2, "EMP-" + login);
            ps.setString(3, login);
            ps.setObject(4, SYSTEM_DEPT_ID);
            ps.setString(5, login);
            ps.setBoolean(6, active);
            ps.executeUpdate();
        }
        UUID roleId;
        try (PreparedStatement ps = conn.prepareStatement("SELECT id FROM roles WHERE name = ?")) {
            ps.setString(1, roleName);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throw new IllegalStateException("Role not found: " + roleName);
                }
                roleId = rs.getObject(1, UUID.class);
            }
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO user_roles (id, user_id, role_id) VALUES (?, ?, ?)")) {
            ps.setObject(1, UUID.randomUUID());
            ps.setObject(2, userId);
            ps.setObject(3, roleId);
            ps.executeUpdate();
        }
        if (sectionId != null) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO user_sections (id, user_id, section_id) VALUES (?, ?, ?)")) {
                ps.setObject(1, UUID.randomUUID());
                ps.setObject(2, userId);
                ps.setObject(3, sectionId);
                ps.executeUpdate();
            }
        }
        return userId;
    }

    private static void insertNotificationOverride(
            Connection conn, UUID userId, NotificationEventType eventType, boolean enabled, UUID actorId) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement("""
                INSERT INTO user_notification_overrides (id, user_id, event_type, enabled, updated_by)
                VALUES (?, ?, ?, ?, ?)
                """)) {
            ps.setObject(1, UUID.randomUUID());
            ps.setObject(2, userId);
            ps.setString(3, eventType.name());
            ps.setBoolean(4, enabled);
            ps.setObject(5, actorId);
            ps.executeUpdate();
        }
    }

    private static void insertPermissionOverride(
            Connection conn, UUID userId, String permission, String effect, UUID actorId) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement("""
                INSERT INTO user_permission_overrides (id, user_id, permission, effect, granted_by, granted_at)
                VALUES (?, ?, ?, ?, ?, NOW())
                """)) {
            ps.setObject(1, UUID.randomUUID());
            ps.setObject(2, userId);
            ps.setString(3, permission);
            ps.setString(4, effect);
            ps.setObject(5, actorId);
            ps.executeUpdate();
        }
    }

    private static long countRows(Connection conn, String table) throws Exception {
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM " + table)) {
            rs.next();
            return rs.getLong(1);
        }
    }
}
