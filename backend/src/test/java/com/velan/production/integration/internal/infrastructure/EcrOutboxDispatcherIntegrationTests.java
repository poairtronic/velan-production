package com.velan.production.integration.internal.infrastructure;

import com.velan.production.integration.api.EcrExceptionPayload;
import com.velan.production.integration.api.EcrGateway;
import com.velan.production.integration.api.EcrReportDelivered;
import com.velan.production.integration.api.EcrSendResult;
import com.velan.production.integration.api.domain.EcrConnectorMode;
import com.velan.production.integration.internal.application.EcrOutboxAdminService;
import com.velan.production.integration.internal.application.EcrOutboxDispatcher;
import com.velan.production.integration.internal.application.OutboxService;
import com.velan.production.integration.internal.domain.OutboxEvent;
import com.velan.production.integration.internal.domain.OutboxEventStatus;
import com.velan.production.integration.internal.domain.OutboxEventType;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditProperties;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EcrOutboxDispatcherIntegrationTests {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void fullDispatchRetryDeadLetterAmbiguousStaleRecoveryAndRedriveLifecycle() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_ecr_outbox_test", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            PlatformTransactionManager txManager = new DataSourceTransactionManager(ds);
            TransactionTemplate tx = new TransactionTemplate(txManager);

            JdbcOutboxEventStore store = new JdbcOutboxEventStore(providerOf(jdbc));
            FakeEcrGateway fake = new FakeEcrGateway();
            AtomicBoolean txWasActiveDuringGateway = new AtomicBoolean(false);
            List<UUID> callOrder = Collections.synchronizedList(new ArrayList<>());

            EcrGateway spyGateway = (payload, key) -> {
                if (TransactionSynchronizationManager.isActualTransactionActive()) {
                    txWasActiveDuringGateway.set(true);
                }
                callOrder.add(key);
                return fake.dispatch(payload, key);
            };

            AtomicReference<Instant> clockNow = new AtomicReference<>(Instant.parse("2026-12-01T10:00:00Z"));
            Clock mutableClock = new Clock() {
                @Override
                public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
                @Override
                public Clock withZone(java.time.ZoneId zone) { return this; }
                @Override
                public Instant instant() { return clockNow.get(); }
            };

            List<EcrReportDelivered> deliveredEvents = Collections.synchronizedList(new ArrayList<>());
            ApplicationEventPublisher publisher = evt -> {
                if (evt instanceof EcrReportDelivered d) {
                    deliveredEvents.add(d);
                }
            };

            IntegrationProperties fakeModeProps = props(EcrConnectorMode.FAKE, 20);
            EcrOutboxDispatcher dispatcher = new EcrOutboxDispatcher(
                    store, spyGateway, new EcrDispatchConfigAdapter(fakeModeProps), MAPPER, providerOf(txManager), publisher, providerOf(mutableClock));

            AuditService auditService = new AuditService(
                    null, new AuditProperties(null), MAPPER, providerOf(mutableClock)) {
                @Override
                public void record(AuditEvent event, UUID actorId, String actorRole) {
                    String detailsJson = MAPPER.writeValueAsString(Map.of(
                            "oldValue", event.oldValue(),
                            "newValue", event.newValue(),
                            "reason", event.reason()));
                    jdbc.update("""
                            INSERT INTO audit_logs
                                (id, sc_id, request_id, actor_id, actor_role, action, entity_type, entity_id, details, created_at)
                            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?)
                            """,
                            UUID.randomUUID(), event.scId(), "test-req", actorId, actorRole,
                            event.action().name(), event.entityType(), event.entityId(),
                            detailsJson, Timestamp.from(mutableClock.instant()));
                }
            };
            EcrOutboxAdminService adminService = new EcrOutboxAdminService(
                    store, auditService, publisher, providerOf(mutableClock));

            OutboxService outboxService = new OutboxService(
                    store, MAPPER, providerOf(new AuditProperties(null)), providerOf(mutableClock));

            // 1. Success + oldest-first ordering + non-ECR untouched + unreadable/CONTINUE dead-lettered
            UUID scId = UUID.randomUUID();
            UUID firstId = enqueuePayload(tx, outboxService, samplePayload(UUID.randomUUID(), "SC-OLDEST"));
            clockNow.set(clockNow.get().plusSeconds(1));
            UUID secondId = enqueuePayload(tx, outboxService, samplePayload(UUID.randomUUID(), "SC-SECOND"));
            UUID continueId = enqueuePayload(tx, outboxService, new EcrExceptionPayload(
                    UUID.randomUUID(), "SC-CONT", "PO-1", "Flange", "SN-1", "Op 10",
                    "QC_FAIL", "CONTINUE", "Ok", 1, "PM", null, null, null, null));
            UUID nonEcrId = tx.execute(s -> outboxService.enqueue(
                    OutboxEventType.STORAGE_DELETE, "FILE", "file-1", null, Map.of("key", "k1")));

            int processed = dispatcher.runOnce();
            assertEquals(3, processed);
            assertFalse(txWasActiveDuringGateway.get(), "Gateway must never be called inside a DB transaction");

            // Oldest first order
            assertEquals(List.of(firstId, secondId), callOrder);
            // Non-ECR row untouched
            String nonEcrStatus = jdbc.queryForObject(
                    "SELECT status FROM outbox_events WHERE id = ?", String.class, nonEcrId);
            assertEquals("PENDING", nonEcrStatus);
            // CONTINUE dead-lettered without calling ECR
            OutboxEvent contFound = store.findById(continueId).orElseThrow();
            assertEquals(OutboxEventStatus.DEAD_LETTER, contFound.status());
            assertTrue(contFound.lastError().contains("CONTINUE"));

            // Success stored reportNumber & published EcrReportDelivered once
            OutboxEvent firstDone = store.findById(firstId).orElseThrow();
            assertEquals(OutboxEventStatus.PUBLISHED, firstDone.status());
            assertTrue(firstDone.ecrReportNumber().startsWith("AGIPL-2026-ERR-9"));
            assertEquals(2, deliveredEvents.size());
            assertEquals(firstDone.ecrReportNumber(), deliveredEvents.getFirst().reportNumber());

            // 2. Retryable failure -> 4 delays (10s, 30s, 2m, 5m) -> DEAD_LETTER on 5th failure
            UUID retryId = enqueuePayload(tx, outboxService, samplePayload(UUID.randomUUID(), "SC-RETRY"));
            for (int attempt = 0; attempt < 5; attempt++) {
                fake.enqueueSimulatedResult(EcrSendResult.retryableFailure(503, "503 fail #" + (attempt + 1)));
                assertEquals(1, dispatcher.runOnce());
                OutboxEvent state = store.findById(retryId).orElseThrow();
                if (attempt < 4) {
                    assertEquals(OutboxEventStatus.RETRY_SCHEDULED, state.status());
                    assertEquals(attempt + 1, state.attempts());
                    Duration expectedDelay = IntegrationProperties.EcrProperties.DEFAULT_RETRY_DELAYS.get(attempt);
                    assertEquals(clockNow.get().plus(expectedDelay), state.nextRetryAt());
                    clockNow.set(state.nextRetryAt());
                } else {
                    assertEquals(OutboxEventStatus.DEAD_LETTER, state.status());
                    assertEquals(5, state.attempts());
                    assertEquals(503, state.lastHttpStatus());
                }
            }

            // 3. FATAL -> immediate DEAD_LETTER; AMBIGUOUS_TIMEOUT -> never retried
            UUID fatalId = enqueuePayload(tx, outboxService, samplePayload(UUID.randomUUID(), "SC-FATAL"));
            UUID ambigId = enqueuePayload(tx, outboxService, samplePayload(UUID.randomUUID(), "SC-AMBIG"));
            fake.simulateForKey(fatalId, EcrSendResult.fatal(400, "Bad payload"));
            fake.simulateForKey(ambigId, EcrSendResult.ambiguousTimeout(504, "Gateway timeout"));
            assertEquals(2, dispatcher.runOnce());

            assertEquals(OutboxEventStatus.DEAD_LETTER, store.findById(fatalId).orElseThrow().status());
            assertEquals(OutboxEventStatus.AMBIGUOUS_TIMEOUT, store.findById(ambigId).orElseThrow().status());
            assertEquals(0, dispatcher.runOnce(), "AMBIGUOUS_TIMEOUT must never be auto-retried");

            // 4. Stale IN_FLIGHT -> recovered to AMBIGUOUS_TIMEOUT
            UUID staleId = enqueuePayload(tx, outboxService, samplePayload(UUID.randomUUID(), "SC-STALE"));
            jdbc.update("UPDATE outbox_events SET status = 'IN_FLIGHT', attempt_started_at = ? WHERE id = ?",
                    Timestamp.from(clockNow.get().minus(Duration.ofMinutes(3))), staleId);
            dispatcher.runOnce();
            assertEquals(OutboxEventStatus.AMBIGUOUS_TIMEOUT, store.findById(staleId).orElseThrow().status());

            // 5. DISABLED mode leaves rows PENDING and makes no call
            UUID disabledId = enqueuePayload(tx, outboxService, samplePayload(UUID.randomUUID(), "SC-DIS"));
            EcrOutboxDispatcher disabledDispatcher = new EcrOutboxDispatcher(
                    store, spyGateway, new EcrDispatchConfigAdapter(props(EcrConnectorMode.DISABLED, 20)), MAPPER, providerOf(txManager), publisher, providerOf(mutableClock));
            int callsBefore = callOrder.size();
            assertEquals(0, disabledDispatcher.runOnce());
            assertEquals(callsBefore, callOrder.size());
            assertEquals(OutboxEventStatus.PENDING, store.findById(disabledId).orElseThrow().status());

            // 6. Redrive resets attempts to 0 and writes audit row; AMBIGUOUS_TIMEOUT requires confirmation
            UUID adminId = UUID.randomUUID();
            assertThrows(BusinessRuleException.class,
                    () -> adminService.redrive(ambigId, adminId, "ADMIN", false));
            OutboxEvent redriven = adminService.redrive(ambigId, adminId, "ADMIN", true);
            assertEquals(OutboxEventStatus.PENDING, redriven.status());
            assertEquals(0, redriven.attempts());
            Integer auditCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM audit_logs WHERE entity_type = 'OUTBOX_EVENT' AND entity_id = ?",
                    Integer.class, ambigId.toString());
            assertEquals(1, auditCount);

            // 7. Manual resolve requires reportNumber, publishes EcrReportDelivered
            assertThrows(BusinessRuleException.class,
                    () -> adminService.manualResolve(fatalId, adminId, "ADMIN", " ", null));
            int deliveredBefore = deliveredEvents.size();
            OutboxEvent resolved = adminService.manualResolve(
                    fatalId, adminId, "ADMIN", "AGIPL-2026-ERR-00777", "ecr-777");
            assertEquals(OutboxEventStatus.PUBLISHED, resolved.status());
            assertEquals("AGIPL-2026-ERR-00777", resolved.ecrReportNumber());
            assertEquals(deliveredBefore + 1, deliveredEvents.size());
            assertEquals("AGIPL-2026-ERR-00777", deliveredEvents.getLast().reportNumber());

            // 8. Summary & page queries
            Map<OutboxEventStatus, Long> summary = store.summarizeByStatus();
            assertTrue(summary.get(OutboxEventStatus.PUBLISHED) >= 3);
            assertFalse(store.findPage(OutboxEventStatus.PUBLISHED, null, 0, 10).items().isEmpty());
        });
    }

    @Test
    void twoConcurrentDispatchersNeverSendSameEventTwiceAndOneFailureDoesNotBlockBatch() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_ecr_skip_locked_test", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            PlatformTransactionManager txManager = new DataSourceTransactionManager(ds);
            TransactionTemplate tx = new TransactionTemplate(txManager);

            JdbcOutboxEventStore store = new JdbcOutboxEventStore(providerOf(jdbc));
            OutboxService outboxService = new OutboxService(
                    store, MAPPER, providerOf(new AuditProperties(null)), providerOf(Clock.systemUTC()));

            List<UUID> eventIds = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                eventIds.add(enqueuePayload(tx, outboxService, samplePayload(UUID.randomUUID(), "SC-" + i)));
            }

            List<UUID> sentKeys = Collections.synchronizedList(new ArrayList<>());
            AtomicInteger unexpectedErrorCount = new AtomicInteger(0);
            EcrGateway slowGateway = (payload, key) -> {
                if (key.equals(eventIds.getFirst())) {
                    unexpectedErrorCount.incrementAndGet();
                    throw new IllegalStateException("Boom on first event");
                }
                sentKeys.add(key);
                return EcrSendResult.sent(new com.velan.production.integration.api.EcrAck(
                        "AGIPL-2026-ERR-" + key.toString().substring(0, 5), "id-" + key));
            };

            IntegrationProperties fakeProps = props(EcrConnectorMode.FAKE, 3);
            EcrOutboxDispatcher d1 = new EcrOutboxDispatcher(
                    store, slowGateway, new EcrDispatchConfigAdapter(fakeProps), MAPPER, providerOf(txManager), evt -> {}, providerOf(Clock.systemUTC()));
            EcrOutboxDispatcher d2 = new EcrOutboxDispatcher(
                    store, slowGateway, new EcrDispatchConfigAdapter(fakeProps), MAPPER, providerOf(txManager), evt -> {}, providerOf(Clock.systemUTC()));

            CountDownLatch startLatch = new CountDownLatch(1);
            try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
                Future<Integer> f1 = pool.submit(() -> {
                    startLatch.await(2, TimeUnit.SECONDS);
                    return d1.runOnce();
                });
                Future<Integer> f2 = pool.submit(() -> {
                    startLatch.await(2, TimeUnit.SECONDS);
                    return d2.runOnce();
                });
                startLatch.countDown();
                assertEquals(6, f1.get(15, TimeUnit.SECONDS) + f2.get(15, TimeUnit.SECONDS));
            }

            assertEquals(1, unexpectedErrorCount.get());
            assertEquals(5, sentKeys.size(), "Each of the other 5 events must be sent exactly once");
            assertEquals(OutboxEventStatus.AMBIGUOUS_TIMEOUT, store.findById(eventIds.getFirst()).orElseThrow().status());
        });
    }

    private static UUID enqueuePayload(TransactionTemplate tx, OutboxService outboxService, EcrExceptionPayload payload) {
        @SuppressWarnings("unchecked")
        Map<String, Object> asMap = MAPPER.convertValue(payload, Map.class);
        return tx.execute(s -> outboxService.enqueue(
                OutboxEventType.ECR_EXCEPTION_RAISED,
                "QC_EXCEPTION",
                payload.productionRef().toString(),
                null,
                asMap));
    }

    private static EcrExceptionPayload samplePayload(UUID excId, String scNo) {
        return new EcrExceptionPayload(
                excId, scNo, "PO-88219", "Flange", scNo + "-ARG-001", "CNC Turning",
                "DIMENSION_OUT", "REJECT_AND_RESTART", "Bore oversize",
                1, "John Doe (PM)", "Op 20", "Machining", null, "Scrap");
    }

    private static IntegrationProperties props(EcrConnectorMode mode, int batchSize) {
        return new IntegrationProperties(
                IntegrationProperties.RmProperties.disabledDefaults(),
                new IntegrationProperties.EcrProperties(
                        mode != EcrConnectorMode.DISABLED, mode, null, null,
                        Duration.ofSeconds(5), Duration.ofSeconds(20), Duration.ofSeconds(10),
                        IntegrationProperties.EcrProperties.DEFAULT_RETRY_DELAYS, batchSize, Duration.ofMinutes(2)));
    }

    private static <T> ObjectProvider<T> providerOf(T instance) {
        return new ObjectProvider<>() {
            @Override public T getObject(Object... args) { return instance; }
            @Override public T getIfAvailable() { return instance; }
            @Override public T getIfUnique() { return instance; }
            @Override public T getObject() { return instance; }
        };
    }
}
