package com.velan.production.order.internal.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velan.production.integration.api.RmScInboxPort;
import com.velan.production.integration.api.domain.RmContractVersion;
import com.velan.production.integration.internal.domain.RmEntityType;
import com.velan.production.integration.internal.domain.RmInboxEvent;
import com.velan.production.integration.internal.domain.RmInboxRepository;
import com.velan.production.integration.internal.domain.RmSyncCursorRepository;
import com.velan.production.integration.internal.infrastructure.RmIntegrationTestSupport;
import com.velan.production.order.internal.application.OrderRepository;
import com.velan.production.order.internal.application.RmIntakeRepository;
import com.velan.production.order.internal.application.RmIntakeValidator;
import com.velan.production.order.internal.application.RmProductResolver;
import com.velan.production.order.internal.application.RmScIntakePlanner.CycleMode;
import com.velan.production.order.internal.application.RmScIntakeService;
import com.velan.production.order.internal.application.RmScIntakeService.IntakeBatchReport;
import com.velan.production.order.internal.application.SetProductSplitter;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditProperties;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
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
 * DB-backed integration tests for Phase 18.3 RM SC intake worker.
 * Written for the Phase 18 gate; NOT executed during Phase 18.3 per testing rule.
 */
class RmScIntakeIntegrationTests {

    private static final ObjectMapper MAPPER = JsonMapper.builder().build();

    @Test
    void baselineRegistersAllAndCreatesNothingAndStampsBaselineCompletedAt() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_rm_18_3_baseline", (conn, schema) -> {
            Harness h = Harness.create(DatabaseTestSupport.getSharedDataSource(cfg, schema));

            h.cursorRepo.upsertSuccess(RmEntityType.SC, h.now.get(), h.now.get(), true);
            insertScV1Event(h.inboxRepo, "rm-sc-base-1", "SC-BASE-1", "PO-BASE-1", "SUBMITTED",
                    "APG", "10.000", false, false, h.now.get());
            insertScV1Event(h.inboxRepo, "rm-sc-base-2", "SC-BASE-2", "PO-BASE-1", "DRAFT",
                    "BPG", "5.000", false, false, h.now.get().plusSeconds(1));

            IntakeBatchReport report = h.service.processOneBatch();
            assertEquals(CycleMode.BASELINE, report.cycleMode());
            assertEquals(2, report.baselineRegistered());
            assertEquals(0, report.createdSizeCards());

            assertEquals(0L, h.jdbc.queryForObject("SELECT COUNT(*) FROM sc_headers", Long.class));
            assertEquals(0L, h.jdbc.queryForObject("SELECT COUNT(*) FROM purchase_orders", Long.class));
            assertEquals(Boolean.TRUE, h.jdbc.queryForObject(
                    "SELECT is_baseline FROM rm_sc_registry WHERE rm_sc_id = 'rm-sc-base-1'", Boolean.class));
            assertEquals(Boolean.FALSE, h.jdbc.queryForObject(
                    "SELECT is_baseline FROM rm_sc_registry WHERE rm_sc_id = 'rm-sc-base-2'", Boolean.class));
            assertNotNull(h.cursorRepo.findByEntityType(RmEntityType.SC).orElseThrow().baselineCompletedAt());
            assertEquals(0L, h.jdbc.queryForObject(
                    "SELECT COUNT(*) FROM rm_inbox_events WHERE status = 'PENDING'", Long.class));
        });
    }

    @Test
    void postBaselineSubmittedCreatesPoScProductsAuditsAndAutoResolvesOpenAttention() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_rm_18_3_create", (conn, schema) -> {
            Harness h = Harness.create(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            completeBaseline(h);

            // Seed pre-existing OPEN and DISMISSED attention items for this rm_sc_id
            h.jdbc.update("""
                    INSERT INTO rm_intake_attention
                        (id, reason_code, severity, rm_sc_id, sc_number, detail_json, fingerprint, status, created_at)
                    VALUES (?, 'BLANK_PART_NAME', 'ERROR', 'rm-sc-new-1', 'SC-2579', '{}'::jsonb, ?, 'OPEN', ?)
                    """, UUID.randomUUID(), sha256("open-fp"), Timestamp.from(h.now.get()));
            UUID dismissedId = UUID.randomUUID();
            h.jdbc.update("""
                    INSERT INTO rm_intake_attention
                        (id, reason_code, severity, rm_sc_id, sc_number, detail_json, fingerprint, status,
                         created_at, resolved_by, resolved_at, resolution_note)
                    VALUES (?, 'EMPTY_ITEMS', 'WARN', 'rm-sc-new-1', 'SC-2579', '{}'::jsonb, ?, 'DISMISSED',
                            ?, ?, ?, 'ignored earlier')
                    """, dismissedId, sha256("dismissed-fp"), Timestamp.from(h.now.get()),
                    AuditService.SYSTEM_ACTOR_ID, Timestamp.from(h.now.get()));

            insertScV1Event(h.inboxRepo, "rm-sc-new-1", "SC-2579", "PO-2026-0730", "SUBMITTED",
                    "Pup Piece Extension", "20.000", false, true, h.now.get().plusSeconds(5));

            IntakeBatchReport report = h.service.processOneBatch();
            assertEquals(CycleMode.POST_BASELINE, report.cycleMode());
            assertEquals(1, report.createdSizeCards());

            UUID poId = h.jdbc.queryForObject(
                    "SELECT id FROM purchase_orders WHERE po_number = 'PO-2026-0730'", UUID.class);
            assertEquals("RM", h.jdbc.queryForObject(
                    "SELECT source FROM purchase_orders WHERE id = ?", String.class, poId));
            assertEquals(AuditService.SYSTEM_ACTOR_ID, h.jdbc.queryForObject(
                    "SELECT created_by FROM purchase_orders WHERE id = ?", UUID.class, poId));

            UUID scId = h.jdbc.queryForObject(
                    "SELECT id FROM sc_headers WHERE rm_sc_ref = 'rm-sc-new-1'", UUID.class);
            assertEquals("DRAFT_INTAKE", h.jdbc.queryForObject(
                    "SELECT status FROM sc_headers WHERE id = ?", String.class, scId));
            assertEquals("SUBMITTED", h.jdbc.queryForObject(
                    "SELECT rm_status FROM sc_headers WHERE id = ?", String.class, scId));
            assertEquals(Boolean.TRUE, h.jdbc.queryForObject(
                    "SELECT is_extension FROM products WHERE name = 'Pup Piece Extension'", Boolean.class));
            assertEquals(scId, h.jdbc.queryForObject(
                    "SELECT imported_sc_id FROM rm_sc_registry WHERE rm_sc_id = 'rm-sc-new-1'", UUID.class));
            assertEquals("RESOLVED", h.jdbc.queryForObject(
                    "SELECT status FROM rm_intake_attention WHERE rm_sc_id = 'rm-sc-new-1' AND reason_code = 'BLANK_PART_NAME'",
                    String.class));
            assertEquals("auto-resolved: Size Card imported", h.jdbc.queryForObject(
                    "SELECT resolution_note FROM rm_intake_attention WHERE rm_sc_id = 'rm-sc-new-1' AND reason_code = 'BLANK_PART_NAME'",
                    String.class));
            assertEquals("DISMISSED", h.jdbc.queryForObject(
                    "SELECT status FROM rm_intake_attention WHERE id = ?", String.class, dismissedId));
        });
    }

    @Test
    void setSplitCreatesHmAndLmWithSetHalfAndRmItemId() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_rm_18_3_set", (conn, schema) -> {
            Harness h = Harness.create(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            completeBaseline(h);

            insertScV1Event(h.inboxRepo, "rm-sc-set-1", "SC-2580", "PO-SET-1", "STORES_PENDING",
                    "SRG", "100.000", true, false, h.now.get());

            IntakeBatchReport report = h.service.processOneBatch();
            assertEquals(1, report.createdSizeCards());

            assertEquals(2L, h.jdbc.queryForObject("SELECT COUNT(*) FROM sc_products", Long.class));
            assertEquals(50, h.jdbc.queryForObject(
                    "SELECT quantity FROM sc_products WHERE set_half = 'HM'", Integer.class));
            assertEquals(50, h.jdbc.queryForObject(
                    "SELECT quantity FROM sc_products WHERE set_half = 'LM'", Integer.class));
            assertEquals(2L, h.jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sc_products WHERE rm_item_id = 'item-rm-sc-set-1'", Long.class));
        });
    }

    @Test
    void flaggedScCreatesNothingWritesAttentionAndMarksEventConsumed() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_rm_18_3_flagged", (conn, schema) -> {
            Harness h = Harness.create(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            completeBaseline(h);

            insertScV1Event(h.inboxRepo, "rm-sc-bad-1", "SC-BAD-1", "PO-BAD-1", "SUBMITTED",
                    "SRG", "15.000", true, false, h.now.get());

            IntakeBatchReport report = h.service.processOneBatch();
            assertEquals(0, report.createdSizeCards());
            assertEquals(1, report.flaggedEvents());

            assertEquals(0L, h.jdbc.queryForObject("SELECT COUNT(*) FROM sc_headers", Long.class));
            assertEquals(0L, h.jdbc.queryForObject("SELECT COUNT(*) FROM purchase_orders", Long.class));
            assertEquals("SET_QUANTITY_INVALID", h.jdbc.queryForObject(
                    "SELECT reason_code FROM rm_intake_attention WHERE rm_sc_id = 'rm-sc-bad-1'", String.class));
            assertEquals("CONSUMED", h.jdbc.queryForObject(
                    "SELECT status FROM rm_inbox_events WHERE external_id = 'rm-sc-bad-1'", String.class));
        });
    }

    @Test
    void unexpectedFailureRollsBackRetriesThreeTimesThenMarksFailed() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_rm_18_3_retry", (conn, schema) -> {
            AtomicBoolean failProductInsert = new AtomicBoolean(true);
            Harness h = Harness.createWithFailingProductInsert(
                    DatabaseTestSupport.getSharedDataSource(cfg, schema), failProductInsert);
            completeBaseline(h);

            insertScV1Event(h.inboxRepo, "rm-sc-fail-1", "SC-FAIL-1", "PO-FAIL-1", "SUBMITTED",
                    "APG", "10.000", false, false, h.now.get());

            for (int cycle = 1; cycle <= 3; cycle++) {
                IntakeBatchReport r = h.service.processOneBatch();
                assertEquals(1, r.failedRetriesScheduled());
                assertEquals(0, r.failedTerminally());
                assertEquals(0L, h.jdbc.queryForObject("SELECT COUNT(*) FROM sc_headers", Long.class));
                assertEquals(0L, h.jdbc.queryForObject("SELECT COUNT(*) FROM purchase_orders", Long.class));
                assertEquals("PENDING", h.jdbc.queryForObject(
                        "SELECT status FROM rm_inbox_events WHERE external_id = 'rm-sc-fail-1'", String.class));
                assertEquals(cycle, h.jdbc.queryForObject(
                        "SELECT retry_count FROM rm_inbox_events WHERE external_id = 'rm-sc-fail-1'", Integer.class));
            }

            IntakeBatchReport fourth = h.service.processOneBatch();
            assertEquals(0, fourth.failedRetriesScheduled());
            assertEquals(1, fourth.failedTerminally());
            assertEquals("FAILED", h.jdbc.queryForObject(
                    "SELECT status FROM rm_inbox_events WHERE external_id = 'rm-sc-fail-1'", String.class));
            assertEquals(4, h.jdbc.queryForObject(
                    "SELECT retry_count FROM rm_inbox_events WHERE external_id = 'rm-sc-fail-1'", Integer.class));
            assertTrue(h.jdbc.queryForObject(
                    "SELECT COUNT(*) FROM rm_intake_attention WHERE rm_sc_id = 'rm-sc-fail-1' AND reason_code = 'INTAKE_FAILED'",
                    Long.class) >= 1L);
        });
    }

    @Test
    void sameRmScArrivingTwiceCreatesOnlyOnceAndUpdatesRegistry() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_rm_18_3_dedupe", (conn, schema) -> {
            Harness h = Harness.create(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            completeBaseline(h);

            insertScV1Event(h.inboxRepo, "rm-sc-dup-1", "SC-DUP-1", "PO-DUP-1", "SUBMITTED",
                    "APG", "10.000", false, false, h.now.get());
            IntakeBatchReport first = h.service.processOneBatch();
            assertEquals(1, first.createdSizeCards());

            // Second event for same rm_sc_id with changed qty (revision) -> Q7 registry update only
            insertScV1Event(h.inboxRepo, "rm-sc-dup-1", "SC-DUP-1", "PO-DUP-1", "STORES_PENDING",
                    "APG", "20.000", false, false, h.now.get().plusSeconds(10));
            IntakeBatchReport second = h.service.processOneBatch();
            assertEquals(0, second.createdSizeCards());
            assertEquals(1, second.registryOnlyUpdated());

            assertEquals(1L, h.jdbc.queryForObject("SELECT COUNT(*) FROM sc_headers", Long.class));
            assertEquals("STORES_PENDING", h.jdbc.queryForObject(
                    "SELECT rm_status FROM rm_sc_registry WHERE rm_sc_id = 'rm-sc-dup-1'", String.class));
            assertEquals(10, h.jdbc.queryForObject(
                    "SELECT quantity FROM sc_products", Integer.class));
        });
    }

    private static void completeBaseline(Harness h) {
        h.cursorRepo.upsertSuccess(RmEntityType.SC, h.now.get(), h.now.get(), true);
        h.cursorRepo.markBaselineCompletedIfPending(RmEntityType.SC, h.now.get());
    }

    private static void insertScV1Event(
            RmInboxRepository inboxRepo,
            String rmScId,
            String scNumber,
            String poNumber,
            String status,
            String partName,
            String quantity,
            boolean isSet,
            boolean isExtension,
            Instant seenAt) {
        String rawJson = """
                {
                  "rmScId": "%s",
                  "scNumber": "%s",
                  "poNumber": "%s",
                  "rmPoId": "po-uuid-%s",
                  "status": "%s",
                  "version": 1,
                  "createdAt": "2026-12-02T09:00:00Z",
                  "updatedAt": "2026-12-02T09:05:00Z",
                  "revisionNumber": 1,
                  "rmItems": [
                    {
                      "rmItemId": "item-%s",
                      "partNumber": "PRD-1",
                      "partName": "%s",
                      "quantity": "%s",
                      "isSet": %s,
                      "isExtension": %s
                    }
                  ]
                }
                """.formatted(rmScId, scNumber, poNumber, poNumber, status, rmScId, partName, quantity, isSet, isExtension);
        inboxRepo.insert(RmInboxEvent.createPending(
                UUID.randomUUID(),
                RmEntityType.SC,
                rmScId,
                scNumber,
                sha256(rawJson),
                rawJson,
                rawJson,
                seenAt));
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
        final RmScIntakeService service;
        final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-02T10:00:00Z"));

        private Harness(
                JdbcTemplate jdbc,
                RmInboxRepository inboxRepo,
                RmSyncCursorRepository cursorRepo,
                RmScIntakeService service) {
            this.jdbc = jdbc;
            this.inboxRepo = inboxRepo;
            this.cursorRepo = cursorRepo;
            this.service = service;
        }

        static Harness create(DataSource ds) {
            return createWithFailingProductInsert(ds, new AtomicBoolean(false));
        }

        static Harness createWithFailingProductInsert(DataSource ds, AtomicBoolean failProductInsert) {
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate txTemplate = new TransactionTemplate(new DataSourceTransactionManager(ds));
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
            OrderRepository orderRepo = new JdbcOrderRepository(providerOf(jdbc)) {
                @Override
                public void insertProductWithExtension(UUID id, String name, boolean isExtension, Instant now) {
                    if (failProductInsert.get()) {
                        throw new RuntimeException("Simulated DB failure on product insert");
                    }
                    super.insertProductWithExtension(id, name, isExtension, now);
                }
            };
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
                            UUID.randomUUID(), event.scId(), "test-req", actorId, actorRole,
                            event.action().name(), event.entityType(), event.entityId(),
                            json, Timestamp.from(clock.instant()));
                }
            };
            RmIntakeValidator validator = new RmIntakeValidator(new SetProductSplitter());
            RmProductResolver productResolver = new RmProductResolver(orderRepo, auditService);
            RmScIntakeService service = new RmScIntakeService(
                    inboxPort, intakeRepo, orderRepo, validator, productResolver, auditService,
                    providerOf(txTemplate), providerOf(MAPPER), providerOf(clock));
            return new Harness(jdbc, inboxRepo, cursorRepo, service);
        }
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
