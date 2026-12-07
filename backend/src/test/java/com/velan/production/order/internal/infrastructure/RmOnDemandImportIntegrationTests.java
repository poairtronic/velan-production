package com.velan.production.order.internal.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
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
import com.velan.production.order.api.RmAvailableScSummaryResponse;
import com.velan.production.order.api.RmIntakeStatusResponse;
import com.velan.production.order.api.SizeCardDetailResponse;
import com.velan.production.order.internal.application.OrderRepository;
import com.velan.production.order.internal.application.RmIntakeRepository;
import com.velan.production.order.internal.application.RmIntakeValidator;
import com.velan.production.order.internal.application.RmOnDemandImportService;
import com.velan.production.order.internal.application.RmProductResolver;
import com.velan.production.order.internal.application.RmScDiff;
import com.velan.production.order.internal.application.RmScIntakeService;
import com.velan.production.order.internal.application.RmScRevisionService;
import com.velan.production.order.internal.application.SetProductSplitter;
import com.velan.production.order.internal.domain.IntakeSource;
import com.velan.production.order.internal.domain.ScStatus;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditProperties;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.persistence.PageQuery;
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
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * DB-backed integration tests for Phase 18.6 (available-for-import catalog, intake status,
 * PM on-demand import into DRAFT_INTAKE, concurrency race, flag handling, and post-import revision).
 * Written for Neon DB verification; not executed in no-DB build checks.
 */
class RmOnDemandImportIntegrationTests {

    private static final ObjectMapper MAPPER = JsonMapper.builder().build();

    @Test
    void listsAvailableBaselineAndInProgressScsWithFixedSqlCountsAndImportsOneOnDemand() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_rm_18_6_ondemand", (conn, schema) -> {
            Harness h = Harness.create(DatabaseTestSupport.getSharedDataSource(cfg, schema));

            // 1. Baseline poll with 1 IN_PRODUCTION + 1 DRAFT (DRAFT excluded from /available)
            Instant t0 = Instant.parse("2026-12-01T08:00:00Z");
            enqueueSc(h, payload("rm-base-1", "SC-BASE-1", "PO-BASE-1", "IN_PRODUCTION", 1L, List.of(
                    item("item-b1", "Coupler", "10", true, false))), t0);
            enqueueSc(h, payload("rm-base-draft", "SC-BASE-DRAFT", "PO-BASE-1", "DRAFT", 1L, List.of(
                    item("item-bd", "Bolt", "5", false, false))), t0.plusSeconds(1));
            h.cursorRepo.upsertSuccess(RmEntityType.SC, t0, t0, true);
            h.intakeService.processOneBatch();

            // 2. Post-baseline poll brings an IN_PRODUCTION SC (registered AVAILABLE_FOR_IMPORT, not auto-created)
            Instant t1 = Instant.parse("2026-12-02T09:00:00Z");
            enqueueSc(h, payload("rm-prog-1", "SC-PROG-1", "PO-PROG-1", "PARTIALLY_ISSUED", 2L, List.of(
                    item("item-p1", "Spindle", "12", false, false))), t1);
            h.intakeService.processOneBatch();

            h.queryCount.set(0);
            RmIntakeStatusResponse status = h.onDemandService.getIntakeStatus();
            assertEquals(2, h.queryCount.get(), "getIntakeStatus must execute 2 SQL statements");
            assertNotNull(status.baselineCompletedAt());
            assertEquals(2L, status.availableForImportCount());
            assertEquals(1L, status.baselineAvailableCount());
            assertEquals(0L, status.importedCount());

            h.queryCount.set(0);
            PageQuery.PageResult<RmAvailableScSummaryResponse> available =
                    h.onDemandService.listAvailable(0, 20, null, null, null, null);
            assertEquals(2, h.queryCount.get(), "listAvailable must execute 2 SQL statements");
            assertEquals(2L, available.totalElements());
            assertFalse(available.items().stream().anyMatch(i -> "SC-BASE-DRAFT".equals(i.scNumber())));

            UUID pmId = ensurePmUser(h.jdbc);
            AuthenticatedUser pmActor = new AuthenticatedUser(pmId, "PM-1", List.of("PM"), false);

            // Seed an open attention item on rm-prog-1 to verify auto-resolve upon import
            h.jdbc.update("""
                    INSERT INTO rm_intake_attention
                        (id, reason_code, severity, rm_sc_id, sc_number, detail_json, fingerprint, status, created_at)
                    VALUES (?, 'SC_NUMBER_CLASH', 'ERROR', 'rm-prog-1', 'SC-PROG-1', '{"message":"old"}'::jsonb, ?, 'OPEN', NOW())
                    """, UUID.randomUUID(), sha256("fp-prog-1"));

            // Import rm-prog-1 on-demand as PM
            SizeCardDetailResponse imported = h.onDemandService.importByRmScId("rm-prog-1", pmActor);
            assertEquals("SC-PROG-1", imported.scNumber());
            assertEquals(IntakeSource.RM, imported.source());
            assertEquals(ScStatus.DRAFT_INTAKE, imported.status());
            assertEquals(pmId, imported.createdBy());
            assertEquals(1, imported.products().size());
            assertEquals("Spindle", imported.products().getFirst().productName());
            assertEquals(12, imported.products().getFirst().quantity());

            // Registry linked & open attention auto-resolved
            assertEquals(imported.id(), h.jdbc.queryForObject(
                    "SELECT imported_sc_id FROM rm_sc_registry WHERE rm_sc_id = 'rm-prog-1'", UUID.class));
            assertEquals("RESOLVED", h.jdbc.queryForObject(
                    "SELECT status FROM rm_intake_attention WHERE rm_sc_id = 'rm-prog-1'", String.class));

            // Removed from available catalog & second import rejected with 409
            PageQuery.PageResult<RmAvailableScSummaryResponse> afterImport =
                    h.onDemandService.listAvailable(0, 20, null, null, null, null);
            assertEquals(1L, afterImport.totalElements());
            assertEquals("rm-base-1", afterImport.items().getFirst().rmScId());
            assertThrows(ConflictException.class, () -> h.onDemandService.importByRmScId("rm-prog-1", pmActor));
            assertThrows(BusinessRuleException.class, () -> h.onDemandService.importByRmScId("rm-base-draft", pmActor));

            // Subsequent RM revision applies cleanly to the on-demand imported SC
            enqueueSc(h, payload("rm-prog-1", "SC-PROG-1", "PO-PROG-1", "IN_PRODUCTION", 3L, List.of(
                    item("item-p1", "Spindle", "18", false, false))), t1.plusSeconds(60));
            h.intakeService.processOneBatch();
            assertEquals(18, h.jdbc.queryForObject(
                    "SELECT quantity FROM sc_products WHERE sc_id = ? AND rm_item_id = 'item-p1'",
                    Integer.class, imported.id()));
        });
    }

    @Test
    void concurrentOnDemandImportSerializesCleanlyAndFlaggedImportPersistsAttentionBefore422() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_rm_18_6_conc", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            Harness h = Harness.create(ds);

            Instant t0 = Instant.parse("2026-12-01T08:00:00Z");
            enqueueSc(h, payload("rm-conc-1", "SC-CONC-1", "PO-CONC-1", "ISSUED", 1L, List.of(
                    item("item-c1", "Flange", "10", false, false))), t0);
            h.cursorRepo.upsertSuccess(RmEntityType.SC, t0, t0, true);
            h.intakeService.processOneBatch();

            // Create a manual clashing SC to test flagged abort + attention persistence
            UUID pmId = ensurePmUser(h.jdbc);
            AuthenticatedUser pmActor = new AuthenticatedUser(pmId, "PM-1", List.of("PM"), false);

            UUID clashPo = UUID.randomUUID();
            h.jdbc.update("INSERT INTO purchase_orders (id, po_number, source, status, created_by) VALUES (?, 'PO-CLASH', 'MANUAL', 'ACTIVE', ?)",
                    clashPo, pmId);
            h.jdbc.update("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) VALUES (?, 'SC-CONC-FLAG', ?, 'MANUAL', 'DRAFT_INTAKE', ?)",
                    UUID.randomUUID(), clashPo, pmId);
            enqueueSc(h, payload("rm-conc-flag", "SC-CONC-FLAG", "PO-CONC-2", "ISSUED", 1L, List.of(
                    item("item-f1", "Washer", "10", false, false))), t0.plusSeconds(5));
            h.intakeService.processOneBatch();

            assertThrows(BusinessRuleException.class,
                    () -> h.onDemandService.importByRmScId("rm-conc-flag", pmActor));
            assertEquals(1L, h.jdbc.queryForObject(
                    "SELECT COUNT(*) FROM rm_intake_attention WHERE rm_sc_id = 'rm-conc-flag' AND reason_code = 'SC_NUMBER_CLASH' AND status = 'OPEN'",
                    Long.class));
            assertEquals(0L, h.jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sc_headers WHERE rm_sc_ref = 'rm-conc-flag'", Long.class));

            // Concurrent import on rm-conc-1: 1 succeeds, 1 throws ConflictException
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch start = new CountDownLatch(1);
            try (var pool = Executors.newFixedThreadPool(2)) {
                Future<Boolean> f1 = pool.submit(() -> runConcurrentImport(ds, "rm-conc-1", pmActor, ready, start));
                Future<Boolean> f2 = pool.submit(() -> runConcurrentImport(ds, "rm-conc-1", pmActor, ready, start));
                ready.await();
                start.countDown();
                boolean r1 = f1.get();
                boolean r2 = f2.get();
                assertTrue(r1 ^ r2, "Exactly one concurrent import must succeed and one must get 409");
            }
            assertEquals(1L, h.jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sc_headers WHERE rm_sc_ref = 'rm-conc-1'", Long.class));
        });
    }

    private static boolean runConcurrentImport(
            DataSource ds, String rmScId, AuthenticatedUser actor, CountDownLatch ready, CountDownLatch start)
            throws Exception {
        Harness h = Harness.create(ds);
        ready.countDown();
        start.await();
        try {
            h.onDemandService.importByRmScId(rmScId, actor);
            return true;
        } catch (ConflictException ex) {
            return false;
        }
    }

    private static void enqueueSc(Harness h, RmScContractPayload payload, Instant receivedAt) {
        String json = MAPPER.writeValueAsString(payload);
        String hash = sha256(json);
        h.inboxRepo.insert(RmInboxEvent.createPending(
                UUID.randomUUID(),
                RmEntityType.SC,
                payload.rmScId(),
                payload.scNumber(),
                hash,
                json,
                json,
                receivedAt));
    }

    private static RmScContractItem item(String id, String name, String qty, Boolean isSet, boolean isExt) {
        return new RmScContractItem(
                id, null, name, null, null, null, null, new BigDecimal(qty), null, isSet, isExt, null);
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

    private static final class Harness {
        final JdbcTemplate jdbc;
        final RmInboxRepository inboxRepo;
        final RmSyncCursorRepository cursorRepo;
        final RmScIntakeService intakeService;
        final RmOnDemandImportService onDemandService;
        final AtomicInteger queryCount;

        private Harness(
                JdbcTemplate jdbc,
                RmInboxRepository inboxRepo,
                RmSyncCursorRepository cursorRepo,
                RmScIntakeService intakeService,
                RmOnDemandImportService onDemandService,
                AtomicInteger queryCount) {
            this.jdbc = jdbc;
            this.inboxRepo = inboxRepo;
            this.cursorRepo = cursorRepo;
            this.intakeService = intakeService;
            this.onDemandService = onDemandService;
            this.queryCount = queryCount;
        }

        static Harness create(DataSource rawDs) {
            AtomicInteger queryCounter = new AtomicInteger();
            DataSource countingDs = wrapCountingDataSource(rawDs, queryCounter);
            JdbcTemplate jdbc = new JdbcTemplate(countingDs);
            TransactionTemplate txTemplate = new TransactionTemplate(new DataSourceTransactionManager(countingDs));
            AtomicReference<Instant> nowRef = new AtomicReference<>(Instant.parse("2026-12-02T10:00:00Z"));
            Clock clock = new Clock() {
                @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
                @Override public Clock withZone(ZoneId z) { return this; }
                @Override public Instant instant() { return nowRef.get(); }
            };

            RmInboxRepository inboxRepo = RmIntegrationTestSupport.inboxRepository(jdbc);
            RmSyncCursorRepository cursorRepo = RmIntegrationTestSupport.cursorRepository(jdbc);
            RmScInboxPort inboxPort = RmIntegrationTestSupport.scInboxPort(
                    jdbc, RmContractVersion.V1, 20, Duration.ofSeconds(20), 3);
            RmIntakeRepository intakeRepo = new JdbcRmIntakeRepository(providerOf(jdbc));
            OrderRepository orderRepo = new JdbcOrderRepository(providerOf(jdbc));
            AuditService auditService = new AuditService(
                    null, new AuditProperties(null), MAPPER, providerOf(clock)) {
                @Override
                public void record(AuditEvent event, UUID actorId, String actorRole) {
                    String json = MAPPER.writeValueAsString(Map.of(
                            "oldValue", event.oldValue() != null ? event.oldValue() : Map.of(),
                            "newValue", event.newValue() != null ? event.newValue() : Map.of()));
                    jdbc.update("""
                            INSERT INTO audit_logs
                                (id, sc_id, request_id, actor_id, actor_role, action, entity_type, entity_id, details, created_at)
                            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?)
                            """,
                            UUID.randomUUID(), event.scId(), "test-req-186", actorId, actorRole,
                            event.action().name(), event.entityType(), event.entityId(),
                            json, Timestamp.from(clock.instant()));
                }
            };

            SetProductSplitter splitter = new SetProductSplitter();
            RmIntakeValidator validator = new RmIntakeValidator(splitter);
            RmProductResolver productResolver = new RmProductResolver(orderRepo, auditService);
            RmScDiff rmScDiff = new RmScDiff();
            RmScRevisionService revisionService = new RmScRevisionService(
                    inboxPort, intakeRepo, orderRepo, productResolver, rmScDiff, splitter,
                    auditService, providerOf(txTemplate), providerOf(MAPPER), providerOf(clock));
            RmScIntakeService intakeService = new RmScIntakeService(
                    inboxPort, intakeRepo, orderRepo, validator, productResolver,
                    providerOf(revisionService), auditService,
                    providerOf(txTemplate), providerOf(MAPPER), providerOf(clock));
            RmOnDemandImportService onDemandService = new RmOnDemandImportService(
                    inboxPort, intakeRepo, orderRepo, intakeService, providerOf(txTemplate));

            return new Harness(jdbc, inboxRepo, cursorRepo, intakeService, onDemandService, queryCounter);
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
                        + "VALUES (?, 'PM Test', ?, 'hash', ?, ?)",
                pmId, "pm_test_" + pmId.toString().substring(0, 6), "EMP-PM-" + pmId.toString().substring(0, 6),
                UUID.fromString("11111111-1111-4111-8111-111111111001"));
        return pmId;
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
