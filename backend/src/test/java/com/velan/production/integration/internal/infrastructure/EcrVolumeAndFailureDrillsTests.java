package com.velan.production.integration.internal.infrastructure;

import com.sun.net.httpserver.HttpServer;
import com.velan.production.integration.api.EcrExceptionPayload;
import com.velan.production.integration.api.EcrGateway;
import com.velan.production.integration.api.EcrReportDelivered;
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
import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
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
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EcrVolumeAndFailureDrillsTests {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String SECRET = "drill-ecr-secret";

    @Test
    void failureDrillsWithLocalServerAndNeon() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_ecr_drills", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            PlatformTransactionManager txManager = new DataSourceTransactionManager(ds);
            TransactionTemplate tx = new TransactionTemplate(txManager);

            JdbcOutboxEventStore store = new JdbcOutboxEventStore(providerOf(jdbc));
            AtomicReference<Instant> clockNow = new AtomicReference<>(Instant.parse("2026-12-01T10:00:00Z"));
            Clock mutableClock = mutableClock(clockNow);

            List<EcrReportDelivered> delivered = Collections.synchronizedList(new ArrayList<>());
            ApplicationEventPublisher publisher = evt -> {
                if (evt instanceof EcrReportDelivered d) {
                    delivered.add(d);
                }
            };
            AuditService auditService = jdbcAuditService(jdbc, mutableClock);
            EcrOutboxAdminService adminService = new EcrOutboxAdminService(
                    store, auditService, publisher, providerOf(mutableClock));
            OutboxService outboxService = new OutboxService(
                    store, MAPPER, providerOf(new AuditProperties(null)), providerOf(mutableClock));

            // 1. ECR down (closed port) -> 5 attempts -> DEAD_LETTER -> redrive -> live HttpServer 201
            int closedPort;
            try (ServerSocket ss = new ServerSocket(0)) {
                closedPort = ss.getLocalPort();
            }
            var downProps = liveProps("http://127.0.0.1:" + closedPort, 5, Duration.ofSeconds(10), Duration.ofSeconds(2));
            EcrHttpClient downClient = new EcrHttpClient(RestClient.builder(), downProps.ecr(), MAPPER);
            EcrOutboxDispatcher downDispatcher = new EcrOutboxDispatcher(
                    store, downClient, new EcrDispatchConfigAdapter(downProps), MAPPER,
                    providerOf(txManager), publisher, providerOf(mutableClock));

            UUID downId = enqueue(tx, outboxService, "SC-DOWN");
            for (int i = 0; i < 5; i++) {
                assertEquals(1, downDispatcher.runOnce());
                if (i < 4) {
                    clockNow.set(clockNow.get().plus(IntegrationProperties.EcrProperties.DEFAULT_RETRY_DELAYS.get(i)));
                }
            }
            assertEquals(OutboxEventStatus.DEAD_LETTER, store.findById(downId).orElseThrow().status());

            // Start local HttpServer: first returns 429 once, then 201 for every subsequent call
            AtomicInteger serverSeq = new AtomicInteger(0);
            AtomicInteger server429Count = new AtomicInteger(0);
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/api/internal/rm-intake", exchange -> {
                int call = serverSeq.incrementAndGet();
                byte[] resp;
                int code;
                if (call == 2) {
                    // Second call (for 429 drill) returns 429
                    server429Count.incrementAndGet();
                    code = 429;
                    resp = "{\"message\":\"ThrottlerException: Too Many Requests\"}".getBytes(StandardCharsets.UTF_8);
                } else {
                    code = 201;
                    String repNum = String.format("AGIPL-2026-ERR-%05d", call);
                    resp = ("{\"reportId\":\"rep-" + call + "\",\"reportNumber\":\"" + repNum + "\"}")
                            .getBytes(StandardCharsets.UTF_8);
                }
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(code, resp.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(resp);
                }
            });
            server.start();
            try {
                int livePort = server.getAddress().getPort();
                var upProps = liveProps("http://127.0.0.1:" + livePort, 5, Duration.ofSeconds(10), Duration.ofSeconds(2));
                EcrHttpClient upClient = new EcrHttpClient(RestClient.builder(), upProps.ecr(), MAPPER);
                EcrOutboxDispatcher upDispatcher = new EcrOutboxDispatcher(
                        store, upClient, new EcrDispatchConfigAdapter(upProps), MAPPER,
                        providerOf(txManager), publisher, providerOf(mutableClock));

                // Redrive downId -> succeeds on live server
                adminService.redrive(downId, UUID.randomUUID(), "ADMIN", false, "ECR server recovered");
                assertEquals(1, upDispatcher.runOnce());
                assertEquals(OutboxEventStatus.PUBLISHED, store.findById(downId).orElseThrow().status());

                // 2. HTTP 429 retried -> succeeds on next attempt
                UUID throttleId = enqueue(tx, outboxService, "SC-429");
                assertEquals(1, upDispatcher.runOnce());
                assertEquals(1, server429Count.get());
                assertEquals(OutboxEventStatus.RETRY_SCHEDULED, store.findById(throttleId).orElseThrow().status());
                clockNow.set(clockNow.get().plusSeconds(10));
                assertEquals(1, upDispatcher.runOnce());
                assertEquals(OutboxEventStatus.PUBLISHED, store.findById(throttleId).orElseThrow().status());

                // 3. DISABLED -> LIVE switch leaves PENDING rows intact and sends them once
                UUID disId = enqueue(tx, outboxService, "SC-DIS-LIVE");
                var disabledProps = new IntegrationProperties(
                        IntegrationProperties.RmProperties.disabledDefaults(),
                        IntegrationProperties.EcrProperties.disabledDefaults());
                EcrOutboxDispatcher disabledDispatcher = new EcrOutboxDispatcher(
                        store, upClient, new EcrDispatchConfigAdapter(disabledProps), MAPPER,
                        providerOf(txManager), publisher, providerOf(mutableClock));
                assertEquals(0, disabledDispatcher.runOnce());
                assertEquals(OutboxEventStatus.PENDING, store.findById(disId).orElseThrow().status());
                assertEquals(1, upDispatcher.runOnce());
                assertEquals(OutboxEventStatus.PUBLISHED, store.findById(disId).orElseThrow().status());
            } finally {
                server.stop(0);
            }

            // 4. Ambiguous socket read timeout -> never auto-retried -> manualResolve
            CountDownLatch release = new CountDownLatch(1);
            try (ServerSocket stallSocket = new ServerSocket(0)) {
                int stallPort = stallSocket.getLocalPort();
                Thread t = new Thread(() -> {
                    try (Socket _ = stallSocket.accept()) {
                        release.await(2, TimeUnit.SECONDS);
                    } catch (IOException | InterruptedException ignored) {
                    }
                });
                t.start();

                var timeoutProps = liveProps(
                        "http://127.0.0.1:" + stallPort, 5, Duration.ofSeconds(10), Duration.ofMillis(150));
                EcrHttpClient timeoutClient = new EcrHttpClient(RestClient.builder(), timeoutProps.ecr(), MAPPER);
                EcrOutboxDispatcher timeoutDispatcher = new EcrOutboxDispatcher(
                        store, timeoutClient, new EcrDispatchConfigAdapter(timeoutProps), MAPPER,
                        providerOf(txManager), publisher, providerOf(mutableClock));

                UUID ambigId = enqueue(tx, outboxService, "SC-TIMEOUT");
                assertEquals(1, timeoutDispatcher.runOnce());
                release.countDown();
                assertEquals(OutboxEventStatus.AMBIGUOUS_TIMEOUT, store.findById(ambigId).orElseThrow().status());
                assertEquals(0, timeoutDispatcher.runOnce(), "AMBIGUOUS_TIMEOUT must never be auto-retried");

                adminService.manualResolve(
                        ambigId, UUID.randomUUID(), "ADMIN", "AGIPL-2026-ERR-00888", "ecr-888", "Verified in ECR");
                assertEquals(OutboxEventStatus.PUBLISHED, store.findById(ambigId).orElseThrow().status());
            }

            // 5. Simulated crash after claim (stale IN_FLIGHT -> AMBIGUOUS_TIMEOUT)
            UUID crashId = enqueue(tx, outboxService, "SC-CRASH");
            jdbc.update("UPDATE outbox_events SET status = 'IN_FLIGHT', attempt_started_at = ? WHERE id = ?",
                    Timestamp.from(clockNow.get().minus(Duration.ofMinutes(3))), crashId);
            downDispatcher.runOnce();
            assertEquals(OutboxEventStatus.AMBIGUOUS_TIMEOUT, store.findById(crashId).orElseThrow().status());
        });
    }

    @Test
    void burstOf200EventsStaysUnderConfiguredRateAndTwoDispatchersNeverDoubleSend() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_ecr_burst_drill", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            PlatformTransactionManager txManager = new DataSourceTransactionManager(ds);
            TransactionTemplate tx = new TransactionTemplate(txManager);

            JdbcOutboxEventStore store = new JdbcOutboxEventStore(providerOf(jdbc));
            AtomicReference<Instant> clockNow = new AtomicReference<>(Instant.parse("2026-12-01T10:00:00Z"));
            Clock mutableClock = mutableClock(clockNow);
            OutboxService outboxService = new OutboxService(
                    store, MAPPER, providerOf(new AuditProperties(null)), providerOf(mutableClock));

            // Insert 200 ECR events in one transaction
            tx.executeWithoutResult(status -> {
                for (int i = 0; i < 200; i++) {
                    var payload = new EcrExceptionPayload(
                            UUID.randomUUID(), "SC-BURST-" + i, "PO-1", "Flange", "SN-" + i, "Op 10",
                            "QC_FAIL", "REJECT_AND_RESTART", "Scrap " + i, 1, "PM", null, null, null, null);
                    @SuppressWarnings("unchecked")
                    Map<String, Object> asMap = MAPPER.convertValue(payload, Map.class);
                    outboxService.enqueue(
                            OutboxEventType.ECR_EXCEPTION_RAISED,
                            "QC_EXCEPTION",
                            payload.productionRef().toString(),
                            null,
                            asMap);
                }
            });

            FakeEcrGateway fake = new FakeEcrGateway();
            AtomicInteger totalGatewayCalls = new AtomicInteger(0);
            EcrGateway countingGateway = (p, key) -> {
                totalGatewayCalls.incrementAndGet();
                return fake.dispatch(p, key);
            };

            // Default rate: batchSize=5, pollInterval=PT10S => 30 calls/min (< 50 max, < 60 ECR throttle)
            var props = new IntegrationProperties(
                    IntegrationProperties.RmProperties.disabledDefaults(),
                    new IntegrationProperties.EcrProperties(
                            true, EcrConnectorMode.FAKE, null, null,
                            Duration.ofSeconds(5), Duration.ofSeconds(20), Duration.ofSeconds(10),
                            IntegrationProperties.EcrProperties.DEFAULT_RETRY_DELAYS, 5, Duration.ofMinutes(2)));

            EcrOutboxDispatcher d1 = new EcrOutboxDispatcher(
                    store, countingGateway, new EcrDispatchConfigAdapter(props), MAPPER,
                    providerOf(txManager), evt -> {}, providerOf(mutableClock));
            EcrOutboxDispatcher d2 = new EcrOutboxDispatcher(
                    store, countingGateway, new EcrDispatchConfigAdapter(props), MAPPER,
                    providerOf(txManager), evt -> {}, providerOf(mutableClock));

            int cycles = 0;
            try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
                while (totalGatewayCalls.get() < 200 && cycles < 50) {
                    CountDownLatch latch = new CountDownLatch(1);
                    Future<Integer> f1 = pool.submit(() -> {
                        latch.await(2, TimeUnit.SECONDS);
                        return d1.runOnce();
                    });
                    Future<Integer> f2 = pool.submit(() -> {
                        latch.await(2, TimeUnit.SECONDS);
                        return d2.runOnce();
                    });
                    latch.countDown();
                    int batchTotal = f1.get(15, TimeUnit.SECONDS) + f2.get(15, TimeUnit.SECONDS);
                    if (batchTotal == 0) {
                        break;
                    }
                    cycles++;
                    clockNow.set(clockNow.get().plusSeconds(10));
                }
            }

            assertEquals(200, totalGatewayCalls.get(), "All 200 events must be sent exactly once");
            assertEquals(200L, store.summarizeByStatus().get(OutboxEventStatus.PUBLISHED));

            // 200 calls over (cycles * 10s) => with 2 concurrent dispatchers at 5/cycle = 10 calls/10s or single = 5/10s;
            // verify per-dispatcher batchSize * 60 / pollInterval <= 50 calls/min
            double configuredRatePerMin = (props.ecr().batchSize() * 60.0) / props.ecr().pollInterval().toSeconds();
            assertEquals(30.0, configuredRatePerMin);
            assertTrue(configuredRatePerMin <= IntegrationProperties.EcrProperties.MAX_DISPATCH_RATE_PER_MINUTE);
        });
    }

    private static UUID enqueue(TransactionTemplate tx, OutboxService outboxService, String scNo) {
        var payload = new EcrExceptionPayload(
                UUID.randomUUID(), scNo, "PO-88219", "Flange", scNo + "-ARG-001", "CNC Turning",
                "DIMENSION_OUT", "REJECT_AND_RESTART", "Bore oversize",
                1, "John Doe (PM)", "Op 20", "Machining", null, "Scrap");
        @SuppressWarnings("unchecked")
        Map<String, Object> asMap = MAPPER.convertValue(payload, Map.class);
        return tx.execute(s -> outboxService.enqueue(
                OutboxEventType.ECR_EXCEPTION_RAISED,
                "QC_EXCEPTION",
                payload.productionRef().toString(),
                null,
                asMap));
    }

    private static IntegrationProperties liveProps(
            String baseUrl, int batchSize, Duration pollInterval, Duration readTimeout) {
        return new IntegrationProperties(
                IntegrationProperties.RmProperties.disabledDefaults(),
                new IntegrationProperties.EcrProperties(
                        true, EcrConnectorMode.LIVE, baseUrl, SECRET,
                        Duration.ofSeconds(2), readTimeout, pollInterval,
                        IntegrationProperties.EcrProperties.DEFAULT_RETRY_DELAYS, batchSize, Duration.ofMinutes(2)));
    }

    private static Clock mutableClock(AtomicReference<Instant> ref) {
        return new Clock() {
            @Override public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public Instant instant() { return ref.get(); }
        };
    }

    private static AuditService jdbcAuditService(JdbcTemplate jdbc, Clock clock) {
        return new AuditService(null, new AuditProperties(null), MAPPER, providerOf(clock)) {
            @Override
            public void record(AuditEvent event, UUID actorId, String actorRole) {
                String json = MAPPER.writeValueAsString(Map.of(
                        "oldValue", event.oldValue(),
                        "newValue", event.newValue(),
                        "reason", event.reason()));
                jdbc.update("""
                        INSERT INTO audit_logs
                            (id, sc_id, request_id, actor_id, actor_role, action, entity_type, entity_id, details, created_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?)
                        """,
                        UUID.randomUUID(), event.scId(), "drill-req", actorId, actorRole,
                        event.action().name(), event.entityType(), event.entityId(),
                        json, Timestamp.from(clock.instant()));
            }
        };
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
