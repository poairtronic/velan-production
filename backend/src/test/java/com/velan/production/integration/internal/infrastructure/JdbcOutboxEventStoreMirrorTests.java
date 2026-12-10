package com.velan.production.integration.internal.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.velan.production.integration.api.EcrAck;
import com.velan.production.integration.api.EcrGateway;
import com.velan.production.integration.api.EcrReportDelivered;
import com.velan.production.integration.api.EcrSendResult;
import com.velan.production.integration.api.domain.EcrConnectorMode;
import com.velan.production.integration.internal.application.EcrDispatchConfigPort;
import com.velan.production.integration.internal.application.EcrOutboxAdminService;
import com.velan.production.integration.internal.application.EcrOutboxDispatcher;
import com.velan.production.integration.internal.domain.EcrOutboxStore;
import com.velan.production.integration.internal.domain.OutboxEvent;
import com.velan.production.integration.internal.domain.OutboxEventStatus;
import com.velan.production.shared.audit.AuditService;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import tools.jackson.databind.json.JsonMapper;

class JdbcOutboxEventStoreMirrorTests {

    private static final Instant NOW = Instant.parse("2026-12-10T10:30:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private static OutboxEvent event(String eventType, OutboxEventStatus status) {
        return new OutboxEvent(
                UUID.randomUUID(),
                "QC_EXCEPTION",
                UUID.randomUUID().toString(),
                eventType,
                "{\"productionRef\":\"" + UUID.randomUUID() + "\"}",
                status,
                0,
                NOW,
                NOW,
                status == OutboxEventStatus.PUBLISHED ? NOW : null,
                UUID.randomUUID(),
                status == OutboxEventStatus.DEAD_LETTER || status == OutboxEventStatus.AMBIGUOUS_TIMEOUT || status == OutboxEventStatus.RETRY_SCHEDULED ? "err" : null,
                null,
                NOW,
                status == OutboxEventStatus.PUBLISHED ? "AGIPL-2026-ERR-00001" : null,
                status == OutboxEventStatus.PUBLISHED ? "rep-1" : null);
    }

    @SuppressWarnings("unchecked")
    private static JdbcOutboxEventStore storeWithJdbc(JdbcTemplate jdbc) {
        ObjectProvider<JdbcTemplate> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(jdbc);
        return new JdbcOutboxEventStore(provider);
    }

    @Test
    void pendingTransitionMirrorsPendingToQcExceptions() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        OutboxEvent pending = event("ECR_EXCEPTION_RAISED", OutboxEventStatus.PENDING);
        storeWithJdbc(jdbc).update(pending);

        verify(jdbc).update(contains("SET ecr_status = 'PENDING'"), eq(pending.id()));
    }

    @Test
    void retryScheduledTransitionMirrorsPendingToQcExceptions() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        OutboxEvent retry = event("ECR_EXCEPTION_RAISED", OutboxEventStatus.RETRY_SCHEDULED);
        storeWithJdbc(jdbc).update(retry);

        verify(jdbc).update(contains("SET ecr_status = 'PENDING'"), eq(retry.id()));
    }

    @Test
    void publishedTransitionMirrorsSentWithReportFieldsToQcExceptions() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        OutboxEvent published = event("ECR_EXCEPTION_RAISED", OutboxEventStatus.PUBLISHED);
        storeWithJdbc(jdbc).update(published);

        verify(jdbc).update(
                contains("SET ecr_status = ?"),
                eq("SENT"),
                eq("AGIPL-2026-ERR-00001"),
                eq("rep-1"),
                eq(Timestamp.from(NOW)),
                eq(published.id()));
    }

    @Test
    void deadLetterTransitionMirrorsDeadLetterToQcExceptions() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        OutboxEvent dlq = event("ECR_EXCEPTION_RAISED", OutboxEventStatus.DEAD_LETTER);
        storeWithJdbc(jdbc).update(dlq);

        verify(jdbc).update(contains("SET ecr_status = ?"), eq("DEAD_LETTER"), eq(dlq.id()));
    }

    @Test
    void ambiguousTimeoutTransitionMirrorsAmbiguousTimeoutToQcExceptions() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        OutboxEvent ambig = event("ECR_EXCEPTION_RAISED", OutboxEventStatus.AMBIGUOUS_TIMEOUT);
        storeWithJdbc(jdbc).update(ambig);

        verify(jdbc).update(contains("SET ecr_status = ?"), eq("AMBIGUOUS_TIMEOUT"), eq(ambig.id()));
    }

    @Test
    void staleInFlightRecoveryMirrorsAmbiguousTimeoutToQcExceptions() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        UUID staleId = UUID.randomUUID();
        when(jdbc.queryForList(anyString(), eq(UUID.class), any(), any(), any())).thenReturn(List.of(staleId));

        int recovered = storeWithJdbc(jdbc).recoverStaleInFlight(NOW.minusSeconds(120), "Stale");
        assertEquals(1, recovered);
        verify(jdbc, times(1)).update(any(PreparedStatementCreator.class));
    }

    @Test
    void adminRedriveMirrorsPendingWithoutClearingReportFields() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        OutboxEvent redriven = event("ECR_EXCEPTION_RAISED", OutboxEventStatus.DEAD_LETTER).redrive(NOW);
        storeWithJdbc(jdbc).update(redriven);

        verify(jdbc).update(contains("SET ecr_status = 'PENDING'"), eq(redriven.id()));
    }

    @Test
    void adminManualResolveMirrorsResolvedManuallyWithReportFields() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        OutboxEvent resolved = event("ECR_EXCEPTION_RAISED", OutboxEventStatus.DEAD_LETTER)
                .manualResolve(NOW, "AGIPL-2026-ERR-00777", "rep-777");
        storeWithJdbc(jdbc).updateManualResolve(resolved);

        verify(jdbc).update(
                contains("SET ecr_status = ?"),
                eq("RESOLVED_MANUALLY"),
                eq("AGIPL-2026-ERR-00777"),
                eq("rep-777"),
                eq(Timestamp.from(NOW)),
                eq(resolved.id()));
    }

    @Test
    void nonEcrOutboxEventDoesNotTouchQcExceptions() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        OutboxEvent storageDelete = event("STORAGE_DELETE", OutboxEventStatus.PUBLISHED);
        storeWithJdbc(jdbc).update(storageDelete);

        verify(jdbc, times(1)).update(anyString(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
        verify(jdbc, never()).update(contains("qc_exceptions"), any(Object[].class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void rollbackOfDispatcherTransactionLeavesEcrStatusUnchangedAndPublishesNothing() {
        EcrOutboxStore store = mock(EcrOutboxStore.class);
        EcrGateway gateway = mock(EcrGateway.class);
        EcrDispatchConfigPort cfg = mock(EcrDispatchConfigPort.class);
        ApplicationEventPublisher pub = mock(ApplicationEventPublisher.class);
        PlatformTransactionManager txMgr = mock(PlatformTransactionManager.class);
        TransactionStatus txStatus = new SimpleTransactionStatus();
        when(txMgr.getTransaction(any())).thenReturn(txStatus);

        ObjectProvider<PlatformTransactionManager> txProvider = mock(ObjectProvider.class);
        when(txProvider.getIfAvailable()).thenReturn(txMgr);
        ObjectProvider<Clock> clockProvider = mock(ObjectProvider.class);
        when(clockProvider.getIfAvailable(any())).thenReturn(FIXED_CLOCK);

        OutboxEvent claimed = new OutboxEvent(
                UUID.randomUUID(), "QC_EXCEPTION", UUID.randomUUID().toString(),
                "ECR_EXCEPTION_RAISED",
                "{\"productionRef\":\"" + UUID.randomUUID() + "\",\"sizeCardNo\":\"SC-1\",\"poNumber\":\"PO-1\",\"productName\":\"Body\",\"pieceSerial\":\"P1\",\"operation\":\"Op1\",\"exceptionType\":\"QC_FAIL\",\"dispositionType\":\"REJECT_AND_RESTART\",\"reason\":\"r\",\"quantityAffected\":1,\"raisedByName\":\"QC1\"}",
                OutboxEventStatus.IN_FLIGHT, 0, NOW, NOW, null, UUID.randomUUID(),
                null, null, NOW, null, null);

        when(cfg.effectiveMode()).thenReturn(EcrConnectorMode.FAKE);
        when(cfg.staleInFlightAfter()).thenReturn(Duration.ofMinutes(2));
        when(cfg.batchSize()).thenReturn(5);
        when(store.recoverStaleInFlight(any(), any())).thenReturn(0);
        when(store.claimBatch(anyInt(), any())).thenReturn(List.of(claimed));
        when(gateway.dispatch(any(), any())).thenReturn(EcrSendResult.sent(new EcrAck("AGIPL-2026-ERR-90001", "r1")));
        org.mockito.Mockito.doThrow(new RuntimeException("Simulated DB failure")).when(store).update(any());

        EcrOutboxDispatcher dispatcher = new EcrOutboxDispatcher(
                store, gateway, cfg, JsonMapper.builder().build(), txProvider, pub, clockProvider);

        assertThrows(RuntimeException.class, dispatcher::runOnce);
        verify(txMgr).rollback(txStatus);
        verify(pub, never()).publishEvent(any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void dispatcherPublishesEcrReportDeliveredWithManualResolveFalse() {
        EcrOutboxStore store = mock(EcrOutboxStore.class);
        EcrGateway gateway = mock(EcrGateway.class);
        EcrDispatchConfigPort cfg = mock(EcrDispatchConfigPort.class);
        ApplicationEventPublisher pub = mock(ApplicationEventPublisher.class);
        PlatformTransactionManager txMgr = mock(PlatformTransactionManager.class);
        when(txMgr.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        ObjectProvider<PlatformTransactionManager> txProvider = mock(ObjectProvider.class);
        when(txProvider.getIfAvailable()).thenReturn(txMgr);
        ObjectProvider<Clock> clockProvider = mock(ObjectProvider.class);
        when(clockProvider.getIfAvailable(any())).thenReturn(FIXED_CLOCK);

        OutboxEvent claimed = new OutboxEvent(
                UUID.randomUUID(), "QC_EXCEPTION", UUID.randomUUID().toString(),
                "ECR_EXCEPTION_RAISED",
                "{\"productionRef\":\"" + UUID.randomUUID() + "\",\"sizeCardNo\":\"SC-1\",\"poNumber\":\"PO-1\",\"productName\":\"Body\",\"pieceSerial\":\"P1\",\"operation\":\"Op1\",\"exceptionType\":\"QC_FAIL\",\"dispositionType\":\"REJECT_AND_RESTART\",\"reason\":\"r\",\"quantityAffected\":1,\"raisedByName\":\"QC1\"}",
                OutboxEventStatus.IN_FLIGHT, 0, NOW, NOW, null, UUID.randomUUID(),
                null, null, NOW, null, null);

        when(cfg.effectiveMode()).thenReturn(EcrConnectorMode.FAKE);
        when(cfg.staleInFlightAfter()).thenReturn(Duration.ofMinutes(2));
        when(cfg.batchSize()).thenReturn(5);
        when(store.recoverStaleInFlight(any(), any())).thenReturn(0);
        when(store.claimBatch(anyInt(), any())).thenReturn(List.of(claimed));
        when(gateway.dispatch(any(), any())).thenReturn(EcrSendResult.sent(new EcrAck("AGIPL-2026-ERR-90001", "r1")));

        EcrOutboxDispatcher dispatcher = new EcrOutboxDispatcher(
                store, gateway, cfg, JsonMapper.builder().build(), txProvider, pub, clockProvider);
        dispatcher.runOnce();

        ArgumentCaptor<EcrReportDelivered> captor = ArgumentCaptor.forClass(EcrReportDelivered.class);
        verify(pub).publishEvent(captor.capture());
        assertFalse(captor.getValue().manualResolve());
    }

    @Test
    @SuppressWarnings("unchecked")
    void adminManualResolvePublishesEcrReportDeliveredWithManualResolveTrue() {
        EcrOutboxStore store = mock(EcrOutboxStore.class);
        AuditService audit = mock(AuditService.class);
        ApplicationEventPublisher pub = mock(ApplicationEventPublisher.class);
        ObjectProvider<Clock> clockProvider = mock(ObjectProvider.class);
        when(clockProvider.getIfAvailable(any())).thenReturn(FIXED_CLOCK);

        OutboxEvent dlq = event("ECR_EXCEPTION_RAISED", OutboxEventStatus.DEAD_LETTER);
        when(store.findById(dlq.id())).thenReturn(Optional.of(dlq));
        when(store.existsByEcrReportNumberAndIdNot("AGIPL-2026-ERR-00777", dlq.id())).thenReturn(false);

        EcrOutboxAdminService adminService = new EcrOutboxAdminService(store, audit, pub, clockProvider);
        adminService.manualResolve(dlq.id(), UUID.randomUUID(), "ADMIN", "AGIPL-2026-ERR-00777", "rep-777", "Verified in ECR UI");

        verify(store).updateManualResolve(any());
        ArgumentCaptor<EcrReportDelivered> captor = ArgumentCaptor.forClass(EcrReportDelivered.class);
        verify(pub).publishEvent(captor.capture());
        assertTrue(captor.getValue().manualResolve());
    }
}
