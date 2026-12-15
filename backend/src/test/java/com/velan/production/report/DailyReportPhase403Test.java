package com.velan.production.report;

import com.velan.production.report.api.ReportExportController;
import com.velan.production.report.domain.DailyReportRunStatus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.velan.production.engineering.internal.application.StorageCleanupProperties;
import com.velan.production.engineering.internal.application.StorageDeleteDispatcher;
import com.velan.production.integration.api.StorageDeleteOutboxPort;
import com.velan.production.notification.api.EmailOutboxStorePort;
import com.velan.production.notification.api.EmailProperties;
import com.velan.production.notification.api.MailGatewayPort;
import com.velan.production.notification.api.domain.EmailMode;
import com.velan.production.notification.api.domain.NotificationEventType;
import com.velan.production.notification.api.domain.NotificationPriority;
import com.velan.production.notification.internal.application.NotificationPolicyService;
import com.velan.production.notification.internal.infrastructure.SmtpMailGateway;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.storage.StorageProperties;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import tools.jackson.databind.ObjectMapper;

class DailyReportPhase403Test {

    @Test
    void catchUpRetriesMissingFailedAndStalePendingAndStopsAfter12Ist() {
        DailyReportRunRepository repo = mock(DailyReportRunRepository.class);
        DailyReportGenerationService gen = mock(DailyReportGenerationService.class);
        DailyReportEmailService email = mock(DailyReportEmailService.class);
        DailyReportScheduler scheduler = new DailyReportScheduler(repo, gen, email, Clock.systemUTC());

        LocalDate today = LocalDate.of(2026, 12, 14);
        Instant at1000Ist = ZonedDateTime.of(2026, 12, 14, 10, 0, 0, 0, DailyReportScheduler.IST).toInstant();
        Instant at1200Ist = ZonedDateTime.of(2026, 12, 14, 12, 0, 0, 0, DailyReportScheduler.IST).toInstant();

        // 1. Missing row -> retries
        when(repo.findByReportDate(today)).thenReturn(Optional.empty());
        when(gen.generateForScheduledRun(today, at1000Ist)).thenReturn(generatedRun(today));
        assertTrue(scheduler.runCatchUpIfInsideWindow(at1000Ist));
        verify(gen).generateForScheduledRun(today, at1000Ist);

        // 2. FAILED row -> retries
        when(repo.findByReportDate(today)).thenReturn(Optional.of(failedRun(today, at1000Ist)));
        assertTrue(scheduler.runCatchUpIfInsideWindow(at1000Ist));

        // 3. Stale PENDING (> 10 min) -> retries
        when(repo.findByReportDate(today)).thenReturn(Optional.of(pendingRun(today, at1000Ist.minusSeconds(601))));
        assertTrue(scheduler.runCatchUpIfInsideWindow(at1000Ist));

        // 4. Fresh PENDING (< 10 min) -> skips
        when(repo.findByReportDate(today)).thenReturn(Optional.of(pendingRun(today, at1000Ist.minusSeconds(120))));
        assertFalse(scheduler.runCatchUpIfInsideWindow(at1000Ist));

        // 5. After 12:00 IST -> stops
        when(repo.findByReportDate(today)).thenReturn(Optional.empty());
        assertFalse(scheduler.runCatchUpIfInsideWindow(at1200Ist));
    }

    @Test
    void emailServiceSkipsNoEmailUsersAndPreventsDoubleSend() {
        EmailOutboxStorePort store = mock(EmailOutboxStorePort.class);
        DailyReportEmailService service = new DailyReportEmailService((org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate) null, store) {
            @Override
            List<String> resolveEnabledRoles() {
                return List.of("ADMIN", "MANAGEMENT");
            }

            @Override
            List<RecipientUser> findActiveRecipients(List<String> roles) {
                return List.of(
                        new RecipientUser(UUID.randomUUID(), "admin1", "admin@velan.test"),
                        new RecipientUser(UUID.randomUUID(), "noemail", "  "));
            }
        };

        when(store.enqueueReportEmail(any(), eq("admin@velan.test"), anyString(), anyString(),
                anyString(), anyString(), any(), eq(false), any()))
                .thenReturn(true)
                .thenReturn(false);

        DailyReportRun run = generatedRun(LocalDate.of(2026, 12, 14));
        Instant now = Instant.now();
        assertEquals(1, service.enqueueDailyReportEmails(run, false, now));
        assertEquals(0, service.enqueueDailyReportEmails(run, false, now));
        verify(store, never()).enqueueReportEmail(any(), eq("  "), anyString(), anyString(),
                anyString(), anyString(), any(), anyBoolean(), any());
    }

    @Test
    void smtpGatewaySendsAttachmentAndPreservesPlainTextSend() throws Exception {
        JavaMailSender mailSender = mock(JavaMailSender.class);
        MimeMessage mimeMessage = new MimeMessage(Session.getInstance(new Properties()));
        when(mailSender.createMimeMessage()).thenReturn(mimeMessage);

        EmailProperties props = new EmailProperties(EmailMode.LIVE, "noreply@velan.test", 10, java.time.Duration.ofSeconds(10), java.time.Duration.ofMinutes(5), 30);
        SmtpMailGateway gateway = new SmtpMailGateway(new SimpleObjectProvider<>(mailSender), props);

        MailGatewayPort.MailSendResult plainResult = gateway.send("a@velan.test", "Subj", "Body");
        assertEquals(com.velan.production.notification.api.domain.MailOutcome.SENT, plainResult.outcome());
        verify(mailSender).send(any(SimpleMailMessage.class));

        MailGatewayPort.MailSendResult attachResult = gateway.sendWithAttachment(
                "a@velan.test", "Daily", "Attached", "report.xlsx", new byte[]{1, 2, 3},
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        assertEquals(com.velan.production.notification.api.domain.MailOutcome.SENT, attachResult.outcome());
        verify(mailSender).send(mimeMessage);
        assertNotNull(mimeMessage.getContent());
    }

    @Test
    void retentionKeepsMetadataAndCleanupAllowsDailyReportPrefixOnly() {
        DailyReportRunRepository repo = mock(DailyReportRunRepository.class);
        StorageDeleteOutboxPort outbox = mock(StorageDeleteOutboxPort.class);
        DailyReportRetentionJob job = new DailyReportRetentionJob(repo, outbox, Clock.fixed(Instant.parse("2026-12-14T00:00:00Z"), ZoneOffset.UTC));

        LocalDate oldDate = LocalDate.of(2026, 9, 1);
        DailyReportRun oldRun = generatedRun(oldDate);
        when(repo.findExpiredFiles(any())).thenReturn(List.of(oldRun));

        int cleaned = job.cleanupExpiredReports(Instant.parse("2026-12-14T00:00:00Z"));
        assertEquals(1, cleaned);
        verify(outbox).enqueueStorageDeletes(
                eq(oldRun.id()),
                eq(List.of(new StorageDeleteOutboxPort.StorageDeleteItem(oldRun.id(), oldRun.storageKey()))));
        verify(repo).markFileDeleted(oldDate, Instant.parse("2026-12-14T00:00:00Z"));

        StorageDeleteOutboxPort store = mock(StorageDeleteOutboxPort.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        StorageDeleteDispatcher dispatcher = new StorageDeleteDispatcher(
                store,
                mock(com.velan.production.shared.storage.FileStoragePort.class),
                new StorageProperties("local", new StorageProperties.LocalConfig("./tmp")),
                new StorageCleanupProperties(true, 10, java.time.Duration.ofMinutes(5), java.time.Duration.ofSeconds(30), java.time.Duration.ofMinutes(1), java.time.Duration.ofDays(30), List.of(java.time.Duration.ofMinutes(1))),
                new ObjectMapper(),
                new SimpleObjectProvider<>(txManager),
                new SimpleObjectProvider<>(Clock.systemUTC()));

        when(store.recoverStaleInFlight(any(), any(), any())).thenReturn(0);
        when(store.claimBatch(10, Instant.now())).thenReturn(List.of());
        // Verify allowed & disallowed prefixes via claimBatch
        UUID allowedId = UUID.randomUUID();
        UUID blockedId = UUID.randomUUID();
        when(store.claimBatch(eq(10), any())).thenReturn(List.of(
                new StorageDeleteOutboxPort.StorageDeleteOutboxEvent(allowedId, allowedId.toString(), "{\"storage_key\":\"reports/daily/2026/09/01/report.xlsx\"}", "IN_FLIGHT", 0, Instant.now(), Instant.now(), Instant.now(), null, null, null),
                new StorageDeleteOutboxPort.StorageDeleteOutboxEvent(blockedId, blockedId.toString(), "{\"storage_key\":\"other/secret.xlsx\"}", "IN_FLIGHT", 0, Instant.now(), Instant.now(), Instant.now(), null, null, null)));
        dispatcher.runOnce();
        verify(store).markPublished(eq(allowedId), any());
        verify(store).markDeadLetter(eq(blockedId), eq(1), anyString());
    }

    @Test
    void policyRejectsNonAdminManagementAndManualTriggerRequiresAdmin() {
        NotificationPolicyService policyService = new NotificationPolicyService(
                (org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate) null,
                mock(AuditService.class));
        assertThrows(ValidationException.class, () -> policyService.updateRule(
                NotificationEventType.DAILY_REPORT_READY, "PM", true, NotificationPriority.NORMAL, UUID.randomUUID()));

        ReportExportController controller = new ReportExportController(null, null, null, null);
        AuthenticatedUser mgmt = new AuthenticatedUser(UUID.randomUUID(), "mgmt", List.of("MANAGEMENT"), false);
        assertThrows(AccessDeniedException.class, () -> controller.triggerDailyReport(mgmt, LocalDate.of(2026, 12, 14), false));
    }

    private static DailyReportRun generatedRun(LocalDate date) {
        Instant now = Instant.now();
        return new DailyReportRun(UUID.randomUUID(), date, DailyReportRunStatus.GENERATED, 1, null,
                "reports/daily/" + date + "/report.xlsx", now, null, now, now);
    }

    private static DailyReportRun failedRun(LocalDate date, Instant updatedAt) {
        return new DailyReportRun(UUID.randomUUID(), date, DailyReportRunStatus.FAILED, 1, "boom",
                null, null, null, updatedAt, updatedAt);
    }

    private static DailyReportRun pendingRun(LocalDate date, Instant updatedAt) {
        return new DailyReportRun(UUID.randomUUID(), date, DailyReportRunStatus.PENDING, 1, null,
                null, null, null, updatedAt, updatedAt);
    }

    private static final class SimpleObjectProvider<T> implements org.springframework.beans.factory.ObjectProvider<T> {
        private final T instance;
        SimpleObjectProvider(T instance) { this.instance = instance; }
        @Override public T getObject(Object... args) { return instance; }
        @Override public T getIfAvailable() { return instance; }
        @Override public T getIfUnique() { return instance; }
        @Override public T getObject() { return instance; }
    }
}
