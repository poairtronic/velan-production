package com.velan.production.shared.scheduling;

import com.velan.production.iam.internal.domain.AuthRepository;
import com.velan.production.iam.internal.infrastructure.RefreshTokenCleanupJob;
import com.velan.production.integration.api.StorageDeleteOutboxPort;
import com.velan.production.integration.internal.application.RmInboxService;
import com.velan.production.integration.internal.infrastructure.IntegrationProperties;
import com.velan.production.integration.internal.infrastructure.RmRawPayloadRetentionJob;
import com.velan.production.notification.api.NotificationProperties;
import com.velan.production.notification.api.NotificationRepositoryPort;
import com.velan.production.notification.internal.application.NotificationRetentionJob;
import com.velan.production.order.internal.application.ImportBatchRepository;
import com.velan.production.order.internal.infrastructure.ExcelImportPreviewCleanupJob;
import com.velan.production.report.DailyReportRetentionJob;
import com.velan.production.report.DailyReportRunRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.security.SecurityProperties;
import java.lang.reflect.Method;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;
import net.javacrumbs.shedlock.spring.annotation.EnableSchedulerLock;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.stereotype.Component;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SchedulerLockReturnTypeTests {

    @Test
    void everySchedulerLockMethodReturnsVoid() throws Exception {
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter((metadataReader, metadataReaderFactory) -> true);
        List<String> nonVoid = new ArrayList<>();
        for (var bd : scanner.findCandidateComponents("com.velan.production")) {
            Class<?> clazz = Class.forName(bd.getBeanClassName());
            for (Method method : clazz.getDeclaredMethods()) {
                if (method.isAnnotationPresent(SchedulerLock.class) && method.getReturnType() != void.class) {
                    nonVoid.add(clazz.getName() + "#" + method.getName() + " returns " + method.getReturnType().getName());
                }
            }
        }
        assertTrue(nonVoid.isEmpty(), "@SchedulerLock methods must return void: " + nonVoid);
    }

    @Test
    void cleanupJobsExecuteThroughShedLockProxyWithoutLockingNotSupportedException() {
        Clock clock = Clock.fixed(Instant.parse("2026-12-15T10:00:00Z"), ZoneOffset.UTC);
        ImportBatchRepository importRepo = mock(ImportBatchRepository.class);
        when(importRepo.deleteExpiredPreviewBatches(any())).thenReturn(3);
        AuthRepository authRepo = mock(AuthRepository.class);
        when(authRepo.deleteExpiredRefreshTokens(any())).thenReturn(2);
        RmInboxService inboxService = mock(RmInboxService.class);
        when(inboxService.purgeExpiredRawPayloads(any())).thenReturn(1);
        NotificationRepositoryPort notifRepo = mock(NotificationRepositoryPort.class);
        when(notifRepo.deleteExpired(any())).thenReturn(4);
        DailyReportRunRepository reportRepo = mock(DailyReportRunRepository.class);
        when(reportRepo.findExpiredFiles(any())).thenReturn(List.of());

        try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext()) {
            ctx.setEnvironment(new MockEnvironment()
                    .withProperty("app.scheduling.enabled", "true")
                    .withProperty("app.notifications.enabled", "true"));
            ctx.registerBean(LockProvider.class, () -> cfg -> Optional.of((SimpleLock) () -> {}));
            ctx.registerBean(Clock.class, () -> clock);
            ctx.registerBean(AuditService.class, () -> mock(AuditService.class));
            ctx.registerBean(ImportBatchRepository.class, () -> importRepo);
            ctx.registerBean(AuthRepository.class, () -> authRepo);
            ctx.registerBean(SecurityProperties.class, () -> new SecurityProperties(
                    new SecurityProperties.JwtConfig("01234567890123456789012345678901", Duration.ofHours(1), Duration.ofHours(12)),
                    new SecurityProperties.PasswordConfig(4),
                    new SecurityProperties.LockoutConfig(5, Duration.ofMinutes(15)),
                    new SecurityProperties.LoginRateLimitConfig(30),
                    new SecurityProperties.RefreshCleanupConfig("0 0 3 * * *", Duration.ofDays(7))));
            ctx.registerBean(RmInboxService.class, () -> inboxService);
            ctx.registerBean(IntegrationProperties.class, () -> new IntegrationProperties(
                    (IntegrationProperties.RmProperties) null,
                    (IntegrationProperties.EcrProperties) null));
            ctx.registerBean(NotificationRepositoryPort.class, () -> notifRepo);
            ctx.registerBean(NotificationProperties.class, NotificationProperties::defaults);
            ctx.registerBean(DailyReportRunRepository.class, () -> reportRepo);
            ctx.registerBean(StorageDeleteOutboxPort.class, () -> mock(StorageDeleteOutboxPort.class));
            ctx.register(
                    LockConfig.class,
                    ExcelImportPreviewCleanupJob.class,
                    RefreshTokenCleanupJob.class,
                    RmRawPayloadRetentionJob.class,
                    NotificationRetentionJob.class,
                    DailyReportRetentionJob.class);
            ctx.refresh();

            ctx.getBean(ExcelImportPreviewCleanupJob.class).cleanExpiredPreviews();
            ctx.getBean(RefreshTokenCleanupJob.class).cleanExpiredRefreshTokens();
            ctx.getBean(RmRawPayloadRetentionJob.class).purgeExpiredRawPayloads();
            ctx.getBean(NotificationRetentionJob.class).cleanupExpired();
            ctx.getBean(DailyReportRetentionJob.class).cleanupExpiredReports();

            verify(importRepo).deleteExpiredPreviewBatches(clock.instant());
            verify(authRepo).deleteExpiredRefreshTokens(any());
            verify(inboxService).purgeExpiredRawPayloads(any());
            verify(notifRepo).deleteExpired(clock.instant());
            verify(reportRepo).findExpiredFiles(any());
        }
    }

    @Configuration
    @EnableSchedulerLock(defaultLockAtMostFor = "PT10M")
    static class LockConfig {
    }
}
