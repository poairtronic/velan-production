package com.velan.production.integration.api;

import com.velan.production.integration.api.domain.EcrConnectorMode;
import com.velan.production.integration.internal.application.EcrDispatchConfigPort;
import com.velan.production.integration.internal.application.EcrOutboxAdminService;
import com.velan.production.integration.internal.application.EcrOutboxQueryService;
import com.velan.production.integration.internal.application.OutboxService;
import com.velan.production.integration.internal.domain.EcrOutboxStore;
import com.velan.production.integration.internal.domain.OutboxEventStatus;
import com.velan.production.integration.internal.domain.OutboxEventType;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditProperties;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EcrOutboxAdminIntegrationTests {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void queryServiceFiltersQueryCountAndRetryResolveValidationsAndAudit() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withIsolatedSchema(cfg, "velan_ecr_admin_api", (conn, schema) -> {
            DatabaseTestSupport.migrateSchema(cfg, schema);

            HikariConfig hc = new HikariConfig();
            hc.setJdbcUrl(cfg.jdbcUrl());
            if (cfg.username() != null && !cfg.username().isBlank()) {
                hc.setUsername(cfg.username());
                hc.setPassword(cfg.password());
            }
            hc.setSchema(schema);
            hc.setConnectionInitSql("SET search_path TO " + schema);
            hc.setMaximumPoolSize(4);

            try (HikariDataSource rawDs = new HikariDataSource(hc)) {
                AtomicInteger queryCounter = new AtomicInteger();
                DataSource countingDs = countingDataSource(rawDs, queryCounter);
                JdbcTemplate jdbc = new JdbcTemplate(countingDs);

                EcrOutboxStore store = ecrOutboxStore(jdbc);
                Instant now = Instant.parse("2026-12-01T12:00:00Z");
                Clock fixedClock = Clock.fixed(now, ZoneOffset.UTC);

                UUID pendingId = UUID.randomUUID();
                UUID deadId = UUID.randomUUID();
                UUID ambigId = UUID.randomUUID();
                UUID pubId = UUID.randomUUID();
                UUID nonEcrId = UUID.randomUUID();

                insertRow(jdbc, pendingId, "exc-pending", OutboxEventType.ECR_EXCEPTION_RAISED, "PENDING", 0,
                        now.minusSeconds(120), null, null);
                insertRow(jdbc, deadId, "exc-dead", OutboxEventType.ECR_EXCEPTION_RAISED, "DEAD_LETTER", 5,
                        now.minusSeconds(90), null, null);
                insertRow(jdbc, ambigId, "exc-ambig", OutboxEventType.ECR_EXCEPTION_RAISED, "AMBIGUOUS_TIMEOUT", 1,
                        now.minusSeconds(60), null, null);
                insertRow(jdbc, pubId, "exc-pub", OutboxEventType.ECR_EXCEPTION_RAISED, "PUBLISHED", 1,
                        now.minusSeconds(30), now.minusSeconds(20), "AGIPL-2026-ERR-00100");
                insertRow(jdbc, nonEcrId, "file-1", OutboxEventType.STORAGE_DELETE, "PENDING", 0,
                        now.minusSeconds(10), null, null);

                List<EcrReportDelivered> delivered = new ArrayList<>();
                ApplicationEventPublisher publisher = evt -> {
                    if (evt instanceof EcrReportDelivered d) {
                        delivered.add(d);
                    }
                };

                AuditService auditService = new AuditService(
                        null, new AuditProperties(null), MAPPER, providerOf(fixedClock)) {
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
                                UUID.randomUUID(), event.scId(), "req-1", actorId, actorRole,
                                event.action().name(), event.entityType(), event.entityId(),
                                json, Timestamp.from(now));
                    }
                };

                EcrDispatchConfigPort configPort = new EcrDispatchConfigPort() {
                    @Override public EcrConnectorMode effectiveMode() { return EcrConnectorMode.LIVE; }
                    @Override public Duration pollInterval() { return Duration.ofSeconds(10); }
                    @Override public Duration staleInFlightAfter() { return Duration.ofMinutes(2); }
                    @Override public int batchSize() { return 20; }
                    @Override public List<Duration> retryDelays() {
                        return List.of(Duration.ofSeconds(10), Duration.ofSeconds(30));
                    }
                    @Override public void validatePayload(EcrExceptionPayload payload) {}
                };

                EcrOutboxAdminService adminService = new EcrOutboxAdminService(
                        store, auditService, publisher, providerOf(fixedClock));
                EcrOutboxQueryService queryService = new EcrOutboxQueryService(
                        store, configPort, adminService, providerOf(fixedClock));

                // 1. GET /status -> 1 SQL query, exact counts & attentionCount
                queryCounter.set(0);
                EcrStatusResponse status = queryService.getStatus();
                assertEquals(1, queryCounter.get(), "getStatus must execute 1 SQL query");
                assertEquals(2L, status.attentionCount());
                assertEquals(120L, status.oldestPendingOrRetryAgeSeconds());
                assertEquals(now.minusSeconds(20), status.lastPublishedAt());

                // 2. GET /outbox -> 2 SQL queries, excludes STORAGE_DELETE, filters work
                queryCounter.set(0);
                var allPage = queryService.listOutbox(0, 20, null, null, null, null, null);
                assertEquals(2, queryCounter.get(), "listOutbox must execute 2 SQL queries");
                assertEquals(4, allPage.totalElements());
                assertEquals("exc-pub", allPage.items().getFirst().aggregateId());

                var byReport = queryService.listOutbox(0, 20, null, null, null, null, "ERR-00100");
                assertEquals(1, byReport.totalElements());
                assertEquals(pubId, byReport.items().getFirst().id());

                // 3. GET /outbox/{id} -> 404 for non-ECR or missing
                assertThrows(NotFoundException.class, () -> queryService.getOutboxDetail(nonEcrId));
                assertThrows(NotFoundException.class, () -> queryService.getOutboxDetail(UUID.randomUUID()));
                assertEquals("{\"secretSafe\": true}", queryService.getOutboxDetail(deadId).payloadJson());

                // 4. Retry validations (409 invalid state, 422 missing confirmation or short reason)
                UUID adminId = UUID.randomUUID();
                assertThrows(ConflictException.class, () -> queryService.retryOutboxEvent(
                        pubId, adminId, "ADMIN", new EcrRetryRequest(true, "Valid long reason")));
                assertThrows(BusinessRuleException.class, () -> queryService.retryOutboxEvent(
                        ambigId, adminId, "ADMIN", new EcrRetryRequest(false, "Valid long reason")));
                assertThrows(BusinessRuleException.class, () -> queryService.retryOutboxEvent(
                        deadId, adminId, "ADMIN", new EcrRetryRequest(false, "short")));

                EcrOutboxDetailResponse retried = queryService.retryOutboxEvent(
                        deadId, adminId, "ADMIN", new EcrRetryRequest(false, "ECR fixed and ready"));
                assertEquals("PENDING", retried.status());
                assertEquals(0, retried.attempts());

                // 5. Resolve validations (422 bad format / short reason, 409 duplicate reportNumber / invalid state)
                assertThrows(BusinessRuleException.class, () -> queryService.resolveOutboxEvent(
                        ambigId, adminId, "ADMIN", new EcrResolveRequest("BAD-123", null, "Valid long reason")));
                assertThrows(ConflictException.class, () -> queryService.resolveOutboxEvent(
                        ambigId, adminId, "ADMIN", new EcrResolveRequest("AGIPL-2026-ERR-00100", null, "Duplicate report")));
                assertThrows(ConflictException.class, () -> queryService.resolveOutboxEvent(
                        pendingId, adminId, "ADMIN", new EcrResolveRequest("AGIPL-2026-ERR-00999", null, "Invalid state")));

                EcrOutboxDetailResponse resolved = queryService.resolveOutboxEvent(
                        ambigId, adminId, "ADMIN", new EcrResolveRequest("AGIPL-2026-ERR-00999", "ecr-999", "Verified in ECR UI"));
                assertEquals("PUBLISHED", resolved.status());
                assertEquals("AGIPL-2026-ERR-00999", resolved.ecrReportNumber());
                assertEquals(1, delivered.size());
                assertEquals("AGIPL-2026-ERR-00999", delivered.getFirst().reportNumber());

                Integer auditRows = jdbc.queryForObject(
                        "SELECT COUNT(*) FROM audit_logs WHERE entity_type = 'OUTBOX_EVENT'", Integer.class);
                assertEquals(2, auditRows);
            }
        });
    }

    private static void insertRow(
            JdbcTemplate jdbc,
            UUID id,
            String aggregateId,
            OutboxEventType eventType,
            String status,
            int attempts,
            Instant createdAt,
            Instant sentAt,
            String reportNumber) {
        jdbc.update("""
                INSERT INTO outbox_events
                    (id, aggregate_type, aggregate_id, event_type, payload, status, attempts, next_retry_at, created_at, sent_at, ecr_report_number)
                VALUES (?, 'QC_EXCEPTION', ?, ?, '{"secretSafe":true}'::jsonb, ?, ?, ?, ?, ?, ?)
                """,
                id, aggregateId, eventType.name(), status, attempts,
                Timestamp.from(createdAt), Timestamp.from(createdAt),
                sentAt == null ? null : Timestamp.from(sentAt), reportNumber);
    }

    private static EcrOutboxStore ecrOutboxStore(JdbcTemplate jdbc) throws Exception {
        Class<?> clazz = Class.forName("com.velan.production.integration.internal.infrastructure.JdbcOutboxEventStore");
        var ctor = clazz.getDeclaredConstructor(ObjectProvider.class);
        ctor.setAccessible(true);
        return (EcrOutboxStore) ctor.newInstance(providerOf(jdbc));
    }

    private static DataSource countingDataSource(DataSource delegate, AtomicInteger counter) {
        return (DataSource) Proxy.newProxyInstance(
                DataSource.class.getClassLoader(),
                new Class<?>[]{DataSource.class},
                (proxy, method, args) -> {
                    Object result = method.invoke(delegate, args);
                    if ("getConnection".equals(method.getName()) && result instanceof Connection conn) {
                        return Proxy.newProxyInstance(
                                Connection.class.getClassLoader(),
                                new Class<?>[]{Connection.class},
                                (cp, cm, ca) -> {
                                    if ("prepareStatement".equals(cm.getName()) || "createStatement".equals(cm.getName())) {
                                        counter.incrementAndGet();
                                    }
                                    return cm.invoke(conn, ca);
                                });
                    }
                    return result;
                });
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
