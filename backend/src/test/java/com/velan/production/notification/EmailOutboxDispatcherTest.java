package com.velan.production.notification;

import com.velan.production.notification.api.domain.EmailMode;
import com.velan.production.notification.api.EmailOutboxStorePort;
import com.velan.production.notification.api.EmailProperties;
import com.velan.production.notification.api.MailGatewayPort;
import com.velan.production.notification.internal.application.EmailOutboxDispatcher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EmailOutboxDispatcherTest {

    private static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");

    private EmailOutboxStorePort store;
    private MailGatewayPort gateway;
    private PlatformTransactionManager txManager;

    @BeforeEach
    void setUp() {
        store = mock(EmailOutboxStorePort.class);
        gateway = mock(MailGatewayPort.class);
        txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
    }

    @SuppressWarnings("unchecked")
    private EmailOutboxDispatcher dispatcher(EmailMode mode) {
        ObjectProvider<PlatformTransactionManager> txProvider = mock(ObjectProvider.class);
        when(txProvider.getIfAvailable()).thenReturn(txManager);
        ObjectProvider<Clock> clockProvider = mock(ObjectProvider.class);
        when(clockProvider.getIfAvailable(any())).thenReturn(Clock.fixed(NOW, ZoneOffset.UTC));
        EmailProperties props = new EmailProperties(mode, "noreply@velan.test", 10, Duration.ofSeconds(10), Duration.ofMinutes(2), 30);
        return new EmailOutboxDispatcher(store, gateway, props, txProvider, clockProvider);
    }

    private EmailOutboxStorePort.EmailOutboxRow row(int attempts) {
        return new EmailOutboxStorePort.EmailOutboxRow(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                "user@velan.test", "Subject", "Body",
                com.velan.production.notification.api.domain.EmailOutboxStatus.IN_FLIGHT, attempts, NOW, null, null, NOW, NOW);
    }

    @Test
    void disabledModeIsNoOp() {
        int count = dispatcher(EmailMode.DISABLED).runOnce();
        assertThat(count).isZero();
        verify(store, never()).claimBatch(anyInt(), any());
    }

    @Test
    void sentOutcomeMarksSent() {
        EmailOutboxStorePort.EmailOutboxRow r = row(1);
        when(store.claimBatch(10, NOW)).thenReturn(List.of(r));
        when(gateway.send(r.toEmail(), r.subject(), r.body())).thenReturn(MailGatewayPort.MailSendResult.sent());

        int count = dispatcher(EmailMode.LIVE).runOnce();
        assertThat(count).isEqualTo(1);
        verify(store).markSent(r.id(), NOW);
    }

    @Test
    void retryableFailureSchedulesBackoffAndDeadLettersOnFifthAttempt() {
        EmailOutboxStorePort.EmailOutboxRow r1 = row(1);
        when(store.claimBatch(10, NOW)).thenReturn(List.of(r1));
        when(gateway.send(any(), any(), any())).thenReturn(MailGatewayPort.MailSendResult.retryable("temp"));
        dispatcher(EmailMode.LIVE).runOnce();
        verify(store).scheduleRetry(r1.id(), 1, NOW.plus(Duration.ofMinutes(1)), "temp", NOW);

        EmailOutboxStorePort.EmailOutboxRow r5 = row(5);
        when(store.claimBatch(10, NOW)).thenReturn(List.of(r5));
        dispatcher(EmailMode.LIVE).runOnce();
        verify(store).markDeadLetter(r5.id(), 5, "temp", NOW);
    }

    @Test
    void permanentFailureMarksDeadLetter() {
        EmailOutboxStorePort.EmailOutboxRow r = row(1);
        when(store.claimBatch(10, NOW)).thenReturn(List.of(r));
        when(gateway.send(any(), any(), any())).thenReturn(MailGatewayPort.MailSendResult.permanent("550"));
        dispatcher(EmailMode.LIVE).runOnce();
        verify(store).markDeadLetter(r.id(), 1, "550", NOW);
    }

    @Test
    void ambiguousOutcomeMarksAmbiguous() {
        EmailOutboxStorePort.EmailOutboxRow r = row(1);
        when(store.claimBatch(10, NOW)).thenReturn(List.of(r));
        when(gateway.send(any(), any(), any())).thenReturn(MailGatewayPort.MailSendResult.ambiguous("timeout"));
        dispatcher(EmailMode.LIVE).runOnce();
        verify(store).markAmbiguous(r.id(), 1, "timeout", NOW);
    }

    @Test
    void staleInFlightIsRecoveredToAmbiguous() {
        when(store.claimBatch(10, NOW)).thenReturn(List.of());
        dispatcher(EmailMode.LIVE).runOnce();
        verify(store).recoverStaleInFlight(eq(NOW.minus(Duration.ofMinutes(2))), any(), eq(NOW));
    }

    @Test
    void cleanupExpiredDeletesOlderThanRetentionDays() {
        when(store.deleteOlderThan(NOW.minus(Duration.ofDays(30)))).thenReturn(3);
        int deleted = dispatcher(EmailMode.LIVE).cleanupExpired();
        assertThat(deleted).isEqualTo(3);
    }
}
