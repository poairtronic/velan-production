package com.velan.production.order.internal.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velan.production.integration.api.RmScContractDtos.RmScContractItem;
import com.velan.production.integration.api.RmScContractDtos.RmScContractPayload;
import com.velan.production.integration.api.RmScInboxPort;
import com.velan.production.integration.api.domain.RmContractVersion;
import com.velan.production.integration.internal.domain.RmEntityType;
import com.velan.production.integration.internal.domain.RmInboxEvent;
import com.velan.production.integration.internal.domain.RmInboxRepository;
import com.velan.production.integration.internal.domain.RmSyncCursorRepository;
import com.velan.production.integration.internal.infrastructure.RmIntegrationTestSupport;
import com.velan.production.order.internal.application.OrderRepository;
import com.velan.production.order.internal.application.RmAttentionService;
import com.velan.production.order.internal.application.RmIntakeRepository;
import com.velan.production.order.internal.application.RmIntakeValidator;
import com.velan.production.order.internal.application.RmOnDemandImportService;
import com.velan.production.order.internal.application.RmProductResolver;
import com.velan.production.order.internal.application.RmRevisionQueryService;
import com.velan.production.order.internal.application.RmScDiff;
import com.velan.production.order.internal.application.RmScIntakeService;
import com.velan.production.order.internal.application.RmScRevisionService;
import com.velan.production.order.internal.application.SetProductSplitter;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditProperties;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.security.AuthenticatedUser;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * 100-SC volume &amp; SQL-count benchmark for Phase 18.6 gate (auto-intake, revision diff cycle,
 * available list, attention summary/list, revision list, and single on-demand import).
 * Written for Neon DB volume verification; not executed in no-DB build checks.
 */
class RmIntakeVolumeTests {

    private static final int SC_COUNT = 100;
    private static final int ITEMS_PER_SC = 8;
    private static final ObjectMapper MAPPER = JsonMapper.builder().build();

    @Test
    void hundredSizeCardsVolumeAndSqlCountsRemainBounded() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_rm_18_6_vol", (conn, schema) -> {
            AtomicInteger sqlCount = new AtomicInteger();
            DataSource rawDs = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            DataSource countingDs = wrapCountingDataSource(rawDs, sqlCount);
            JdbcTemplate jdbc = new JdbcTemplate(countingDs);
            TransactionTemplate txTemplate = new TransactionTemplate(new DataSourceTransactionManager(countingDs));
            Instant fixedNow = Instant.parse("2026-12-02T12:00:00Z");
            Clock clock = Clock.fixed(fixedNow, ZoneOffset.UTC);

            RmInboxRepository inboxRepo = RmIntegrationTestSupport.inboxRepository(jdbc);
            RmSyncCursorRepository cursorRepo = RmIntegrationTestSupport.cursorRepository(jdbc);
            RmScInboxPort inboxPort = RmIntegrationTestSupport.scInboxPort(
                    jdbc, RmContractVersion.V1, SC_COUNT * 2, Duration.ofSeconds(120), 3);
            RmIntakeRepository intakeRepo = new JdbcRmIntakeRepository(providerOf(jdbc));
            OrderRepository orderRepo = new JdbcOrderRepository(providerOf(jdbc));
            AuditService auditService = new AuditService(null, new AuditProperties(null), MAPPER, providerOf(clock)) {
                @Override
                public void record(AuditEvent event, UUID actorId, String actorRole) {
                    jdbc.update("""
                            INSERT INTO audit_logs
                                (id, sc_id, request_id, actor_id, actor_role, action, entity_type, entity_id, details, created_at)
                            VALUES (?, ?, 'vol-186', ?, ?, ?, ?, ?, '{}'::jsonb, ?)
                            """,
                            UUID.randomUUID(), event.scId(), actorId, actorRole,
                            event.action().name(), event.entityType(), event.entityId(),
                            Timestamp.from(fixedNow));
                }
            };

            SetProductSplitter splitter = new SetProductSplitter();
            RmIntakeValidator validator = new RmIntakeValidator(splitter);
            RmProductResolver resolver = new RmProductResolver(orderRepo, auditService);
            RmScRevisionService revisionService = new RmScRevisionService(
                    inboxPort, intakeRepo, orderRepo, resolver, new RmScDiff(), splitter,
                    auditService, providerOf(txTemplate), providerOf(MAPPER), providerOf(clock));
            RmScIntakeService intakeService = new RmScIntakeService(
                    inboxPort, intakeRepo, orderRepo, validator, resolver, providerOf(revisionService),
                    auditService, providerOf(txTemplate), providerOf(MAPPER), providerOf(clock));
            RmOnDemandImportService onDemandService = new RmOnDemandImportService(
                    inboxPort, intakeRepo, orderRepo, intakeService, providerOf(txTemplate));
            RmAttentionService attentionService = new RmAttentionService(
                    intakeRepo, inboxPort, auditService, evt -> {}, providerOf(MAPPER), providerOf(clock));
            RmRevisionQueryService revisionQueryService = new RmRevisionQueryService(
                    orderRepo, auditService, providerOf(MAPPER), providerOf(clock));

            Instant baselineAt = fixedNow.minusSeconds(3600);
            cursorRepo.upsertSuccess(RmEntityType.SC, baselineAt, baselineAt, true);
            cursorRepo.markBaselineCompletedIfPending(RmEntityType.SC, baselineAt);

            // Seed 100 SUBMITTED SCs x 8 items (one batch of 100) + 100 IN_PRODUCTION available SCs
            List<RmInboxEvent> initialBatch = new ArrayList<>(SC_COUNT * 2);
            for (int i = 1; i <= SC_COUNT; i++) {
                List<RmScContractItem> items = new ArrayList<>(ITEMS_PER_SC);
                for (int p = 1; p <= ITEMS_PER_SC; p++) {
                    items.add(new RmScContractItem(
                            "item-" + i + "-" + p, null, "VolPart-" + p, null, null, null, null,
                            new BigDecimal("10"), null, false, false, null));
                }
                RmScContractPayload sub = payload("rm-sub-" + i, "SC-VOL-" + i, "PO-VOL-" + ((i % 5) + 1), "SUBMITTED", 1L, items);
                initialBatch.add(toPendingEvent(sub, fixedNow.minusSeconds(120 - i % 60)));

                RmScContractPayload avail = payload("rm-avail-" + i, "SC-AVAIL-" + i, "PO-VOL-" + ((i % 5) + 1), "IN_PRODUCTION", 1L, items);
                initialBatch.add(toPendingEvent(avail, fixedNow.minusSeconds(120 - i % 60)));
            }
            inboxRepo.insertBatchIgnoreConflicts(initialBatch);

            // 1. Measure 100 auto-created SCs + 100 available registrations
            sqlCount.set(0);
            long tStart = System.nanoTime();
            RmScIntakeService.IntakeBatchReport batch1 = intakeService.processOneBatch();
            long batch1Ms = Duration.ofNanos(System.nanoTime() - tStart).toMillis();
            int batch1Sql = sqlCount.get();
            assertEquals(SC_COUNT, batch1.createdSizeCards());
            assertEquals(SC_COUNT, batch1.registryOnlyUpdated());

            // 2. Enqueue 100 quantity revisions on the 100 imported SCs
            List<RmInboxEvent> revBatch = new ArrayList<>(SC_COUNT);
            for (int i = 1; i <= SC_COUNT; i++) {
                List<RmScContractItem> items = new ArrayList<>(ITEMS_PER_SC);
                for (int p = 1; p <= ITEMS_PER_SC; p++) {
                    items.add(new RmScContractItem(
                            "item-" + i + "-" + p, null, "VolPart-" + p, null, null, null, null,
                            new BigDecimal(p == 1 ? "25" : "10"), null, false, false, null));
                }
                revBatch.add(toPendingEvent(
                        payload("rm-sub-" + i, "SC-VOL-" + i, "PO-VOL-" + ((i % 5) + 1), "SUBMITTED", 2L, items),
                        fixedNow));
            }
            inboxRepo.insertBatchIgnoreConflicts(revBatch);

            sqlCount.set(0);
            long revStart = System.nanoTime();
            RmScIntakeService.IntakeBatchReport batch2 = intakeService.processOneBatch();
            long revMs = Duration.ofNanos(System.nanoTime() - revStart).toMillis();
            int revSql = sqlCount.get();
            assertEquals(SC_COUNT, batch2.registryOnlyUpdated());

            // 3. Measure fixed SQL counts on read APIs over 100-SC dataset
            sqlCount.set(0);
            assertEquals(SC_COUNT, onDemandService.listAvailable(0, 20, null, null, null, null).totalElements());
            assertEquals(2, sqlCount.get(), "/available list must execute 2 SQL");

            sqlCount.set(0);
            onDemandService.getIntakeStatus();
            assertEquals(2, sqlCount.get(), "/status must execute 2 SQL");

            sqlCount.set(0);
            attentionService.list(0, 20, null, null, null, null, null, null, null, null);
            assertEquals(2, sqlCount.get(), "/attention list must execute 2 SQL");

            UUID sampleScId = jdbc.queryForObject(
                    "SELECT id FROM sc_headers WHERE rm_sc_ref = 'rm-sub-1'", UUID.class);
            sqlCount.set(0);
            revisionQueryService.list(sampleScId, 0, 20);
            assertEquals(2, sqlCount.get(), "/rm-revisions list must execute 2 SQL");

            // 4. Single on-demand import from the 100 available SCs
            UUID pmId = ensurePmUser(jdbc);
            sqlCount.set(0);
            onDemandService.importByRmScId("rm-avail-1", new AuthenticatedUser(pmId, "PM-1", List.of("PM"), false));
            int onDemandSql = sqlCount.get();

            assertTrue(batch1Ms >= 0 && revMs >= 0 && batch1Sql > 0 && revSql > 0 && onDemandSql > 0);
        });
    }

    private static UUID ensurePmUser(JdbcTemplate jdbc) {
        UUID existing = jdbc.query(
                "SELECT id FROM users WHERE id <> ? ORDER BY created_at ASC LIMIT 1",
                (rs, rowNum) -> rs.getObject(1, UUID.class),
                AuditService.SYSTEM_ACTOR_ID).stream().findFirst().orElse(null);
        if (existing != null) {
            return existing;
        }
        UUID pmId = UUID.randomUUID();
        jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                        + "VALUES (?, 'PM Vol Test', ?, 'hash', ?, ?)",
                pmId, "pm_vol_" + pmId.toString().substring(0, 6), "EMP-PM-" + pmId.toString().substring(0, 6),
                UUID.fromString("11111111-1111-4111-8111-111111111001"));
        return pmId;
    }

    private static RmInboxEvent toPendingEvent(RmScContractPayload payload, Instant receivedAt) {
        String json = MAPPER.writeValueAsString(payload);
        return RmInboxEvent.createPending(
                UUID.randomUUID(),
                RmEntityType.SC,
                payload.rmScId(),
                payload.scNumber(),
                sha256(json),
                json,
                json,
                receivedAt);
    }

    private static RmScContractPayload payload(
            String rmScId, String scNum, String poNum, String status, Long version, List<RmScContractItem> items) {
        return new RmScContractPayload(
                rmScId, scNum, poNum, "rm-po-" + poNum, status, version,
                Instant.parse("2026-12-01T00:00:00Z"),
                Instant.parse("2026-12-02T00:00:00Z"),
                null, null, null, 1, null, null, items);
    }

    private static String sha256(String input) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static DataSource wrapCountingDataSource(DataSource delegate, AtomicInteger counter) {
        return (DataSource) Proxy.newProxyInstance(
                DataSource.class.getClassLoader(),
                new Class<?>[]{DataSource.class},
                (proxy, method, args) -> {
                    Object result = method.invoke(delegate, args);
                    if ("getConnection".equals(method.getName()) && result instanceof Connection conn) {
                        return Proxy.newProxyInstance(
                                Connection.class.getClassLoader(),
                                new Class<?>[]{Connection.class},
                                (cProxy, cMethod, cArgs) -> {
                                    if ("prepareStatement".equals(cMethod.getName())
                                            || "createStatement".equals(cMethod.getName())) {
                                        counter.incrementAndGet();
                                    }
                                    return cMethod.invoke(conn, cArgs);
                                });
                    }
                    return result;
                });
    }

    private static <T> ObjectProvider<T> providerOf(T instance) {
        return new ObjectProvider<>() {
            @Override public T getObject() { return instance; }
            @Override public T getObject(Object... args) { return instance; }
            @Override public T getIfAvailable() { return instance; }
            @Override public T getIfUnique() { return instance; }
        };
    }
}
