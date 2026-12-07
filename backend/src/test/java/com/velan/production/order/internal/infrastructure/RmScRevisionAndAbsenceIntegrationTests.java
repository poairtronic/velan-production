package com.velan.production.order.internal.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velan.production.integration.api.RmScContractDtos.RmScContractItem;
import com.velan.production.integration.api.RmScContractDtos.RmScContractPayload;
import com.velan.production.integration.api.RmScContractDtos.RmScContractTombstone;
import com.velan.production.integration.api.RmScInboxPort;
import com.velan.production.integration.api.RmScPollCompletedEvent;
import com.velan.production.integration.api.domain.RmContractVersion;
import com.velan.production.integration.api.domain.RmTombstoneType;
import com.velan.production.integration.internal.domain.RmEntityType;
import com.velan.production.integration.internal.domain.RmInboxEvent;
import com.velan.production.integration.internal.domain.RmInboxRepository;
import com.velan.production.integration.internal.domain.RmSyncCursorRepository;
import com.velan.production.integration.internal.infrastructure.RmIntegrationTestSupport;
import com.velan.production.order.api.RmRevisionDetailResponse;
import com.velan.production.order.api.RmRevisionSummaryResponse;
import com.velan.production.order.internal.application.OrderRepository;
import com.velan.production.order.internal.application.RmIntakeRepository;
import com.velan.production.order.internal.application.RmIntakeValidator;
import com.velan.production.order.internal.application.RmProductResolver;
import com.velan.production.order.internal.application.RmRevisionQueryService;
import com.velan.production.order.internal.application.RmScDiff;
import com.velan.production.order.internal.application.RmScIntakeService;
import com.velan.production.order.internal.application.RmScRevisionService;
import com.velan.production.order.internal.application.SetProductSplitter;
import com.velan.production.order.internal.domain.RmRevisionSource;
import com.velan.production.order.internal.domain.RmRevisionStatus;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditProperties;
import com.velan.production.shared.audit.AuditService;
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
 * DB-backed integration tests for Phase 18.5 (diff-based revision application, template &amp; dynamic
 * value preservation on qty update, pre-start relink, flagged removal &amp; swap, post-start proposals
 * with superseding, header-only metadata updates, LEGACY absence flagging &amp; V1 tombstones, and
 * revision history list/detail/acknowledge/dismiss + 409 concurrency race).
 * Written for the Phase 18.6 gate; NOT executed in Phase 18.5.
 */
class RmScRevisionAndAbsenceIntegrationTests {

    private static final ObjectMapper MAPPER = JsonMapper.builder().build();

    @Test
    void preStartRevisionAppliesNewItemQtyUpdatePreservingTemplatesRelinkAndFlagsRemovedAndSwap() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_rm_18_5_prestart", (conn, schema) -> {
            Harness h = Harness.create(DatabaseTestSupport.getSharedDataSource(cfg, schema));

            // Baseline cursor completed earlier so subsequent events process immediately
            Instant baselineTime = Instant.parse("2026-12-01T10:00:00Z");
            h.cursorRepo.upsertSuccess(RmEntityType.SC, baselineTime, baselineTime, true);
            h.cursorRepo.markBaselineCompletedIfPending(RmEntityType.SC, baselineTime);

            // Seed template + dynamic param to verify quantity update preserves them
            UUID secId = UUID.randomUUID();
            h.jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, 'SEC-185', 'Milling')", secId);
            UUID opId = UUID.randomUUID();
            h.jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, 'OP-185', 'Mill', ?, 'IN_HOUSE')",
                    opId, secId);
            UUID tplId = UUID.randomUUID();
            h.jdbc.update("INSERT INTO process_templates (id, code, name, active, version) VALUES (?, 'TPL-185', 'Tpl 185', TRUE, 0)",
                    tplId);
            UUID paramId = UUID.randomUUID();
            h.jdbc.update("INSERT INTO parameters (id, code, name, kind, data_type) VALUES (?, 'P-185', 'Width', 'DYNAMIC', 'NUMERIC')",
                    paramId);

            // Initial import of SC-185 via intake
            RmScContractPayload v1 = payload("rm-sc-185", "SC-185", "PO-185", "SUBMITTED", 1L, List.of(
                    item("item-1", "Bracket", "10", false, false),
                    item("item-2", "RelinkBolt", "6", false, false),
                    item("item-3", "SwapOld", "5", false, false),
                    item("item-4", "ToRemove", "4", false, false)));
            enqueueScEvent(h, v1, baselineTime.plusSeconds(10));
            h.intakeService.processOneBatch();

            UUID scId = h.jdbc.queryForObject(
                    "SELECT id FROM sc_headers WHERE rm_sc_ref = 'rm-sc-185'", UUID.class);
            UUID bracketLineId = h.jdbc.queryForObject(
                    "SELECT id FROM sc_products WHERE sc_id = ? AND rm_item_id = 'item-1'",
                    UUID.class, scId);

            // Attach frozen template step & dynamic value to item-1
            UUID snapStepId = UUID.randomUUID();
            UUID stepParamId = UUID.randomUUID();
            h.jdbc.update("""
                    INSERT INTO sc_product_template_steps
                        (id, sc_id, sc_product_id, step_order, node_type, operation_id, source_template_id, is_extra_process)
                    VALUES (?, ?, ?, 1, 'OPERATION', ?, ?, FALSE)
                    """, snapStepId, scId, bracketLineId, opId, tplId);
            h.jdbc.update("""
                    INSERT INTO sc_product_step_parameters
                        (id, sc_id, sc_product_id, snapshot_step_id, source_parameter_id, code, name, kind, data_type, param_order)
                    VALUES (?, ?, ?, ?, ?, 'P-185', 'Width', 'DYNAMIC', 'NUMERIC', 1)
                    """, stepParamId, scId, bracketLineId, snapStepId, paramId);
            h.jdbc.update("""
                    INSERT INTO sc_product_dynamic_values
                        (id, sc_id, sc_product_id, snapshot_step_id, step_parameter_id, target_value, updated_by)
                    VALUES (?, ?, ?, ?, ?, 24.500, ?)
                    """, UUID.randomUUID(), scId, bracketLineId, snapStepId, stepParamId, AuditService.SYSTEM_ACTOR_ID);

            // Revision v2:
            // - item-1 qty 10 -> 20 (template & dynamic value must remain untouched)
            // - item-2 re-linked to item-2b (same normalized name) qty 6 -> 8
            // - item-3 swapped to SwapNew (must NOT apply, must create attention + PROPOSED sc_revisions)
            // - item-4 removed (must NOT delete, must flag RM_ITEM_DELETED)
            // - item-5 added as Set "Coupler" qty 12 (splits into Coupler hm 6 + Coupler lm 6)
            RmScContractPayload v2 = payload("rm-sc-185", "SC-185", "PO-185", "SUBMITTED", 2L, List.of(
                    item("item-1", "Bracket", "20", false, false),
                    item("item-2b", "RelinkBolt", "8", false, false),
                    item("item-3", "SwapNew", "5", false, false),
                    item("item-5", "Coupler", "12", true, false),
                    item("item-6", "Washer", "4", false, false)));
            String hashV2 = enqueueScEvent(h, v2, Instant.parse("2026-12-02T10:05:00Z"));
            h.intakeService.processOneBatch();

            // Quantity updated & template/dynamic values preserved
            assertEquals(20, h.jdbc.queryForObject(
                    "SELECT quantity FROM sc_products WHERE id = ?", Integer.class, bracketLineId));
            assertEquals(1L, h.jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sc_product_template_steps WHERE sc_product_id = ?",
                    Long.class, bracketLineId));
            assertEquals(1L, h.jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sc_product_dynamic_values WHERE sc_product_id = ?",
                    Long.class, bracketLineId));

            // Relink applied
            assertEquals(1L, h.jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sc_products WHERE sc_id = ? AND rm_item_id = 'item-2b' AND quantity = 8",
                    Long.class, scId));

            // Set split added
            assertEquals(2L, h.jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sc_products WHERE sc_id = ? AND rm_item_id = 'item-5' AND quantity = 6",
                    Long.class, scId));

            // Removed item still exists (never auto-deleted) & swap item unchanged
            assertEquals(1L, h.jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sc_products WHERE sc_id = ? AND rm_item_id = 'item-4'",
                    Long.class, scId));
            assertEquals("SwapOld", h.jdbc.queryForObject(
                    "SELECT p.name FROM sc_products sp JOIN products p ON p.id = sp.product_id "
                            + "WHERE sp.sc_id = ? AND sp.rm_item_id = 'item-3'",
                    String.class, scId));

            // Attention items created for swap & removal
            assertEquals(1L, h.jdbc.queryForObject(
                    "SELECT COUNT(*) FROM rm_intake_attention WHERE sc_id = ? AND reason_code = 'PRODUCT_SWAP_REQUIRES_CONFIRMATION' AND status = 'OPEN'",
                    Long.class, scId));
            assertEquals(1L, h.jdbc.queryForObject(
                    "SELECT COUNT(*) FROM rm_intake_attention WHERE sc_id = ? AND reason_code = 'RM_ITEM_DELETED' AND status = 'OPEN'",
                    Long.class, scId));

            // Partial apply creates both an APPLIED sc_revisions row and a PROPOSED row for flagged items
            assertEquals(1L, h.jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sc_revisions WHERE sc_id = ? AND status = 'APPLIED'",
                    Long.class, scId));
            assertEquals(1L, h.jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sc_revisions WHERE sc_id = ? AND status = 'PROPOSED'",
                    Long.class, scId));

            // Header content hash advanced
            assertEquals(hashV2, h.jdbc.queryForObject(
                    "SELECT rm_content_hash FROM sc_headers WHERE id = ?", String.class, scId));
        });
    }

    @Test
    void postStartProposalsNeverMutateProductsSupersedeAndSupportAcknowledgeDismissWithRaceGuard() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_rm_18_5_poststart", (conn, schema) -> {
            Harness h = Harness.create(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            Instant baseline = Instant.parse("2026-12-01T10:00:00Z");
            h.cursorRepo.upsertSuccess(RmEntityType.SC, baseline, baseline, true);
            h.cursorRepo.markBaselineCompletedIfPending(RmEntityType.SC, baseline);

            // Seed initial SC and advance to ACTIVE with 1 piece (triggers post-start)
            RmScContractPayload v1 = payload("rm-sc-post", "SC-POST", "PO-POST", "SUBMITTED", 1L, List.of(
                    item("item-1", "Shaft", "10", false, false)));
            enqueueScEvent(h, v1, baseline.plusSeconds(10));
            h.intakeService.processOneBatch();

            UUID scId = h.jdbc.queryForObject(
                    "SELECT id FROM sc_headers WHERE rm_sc_ref = 'rm-sc-post'", UUID.class);
            UUID scProductId = h.jdbc.queryForObject(
                    "SELECT id FROM sc_products WHERE sc_id = ? AND rm_item_id = 'item-1'",
                    UUID.class, scId);
            h.jdbc.update("UPDATE sc_headers SET status = 'ACTIVE' WHERE id = ?", scId);
            h.jdbc.update("""
                    INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status)
                    VALUES (?, ?, ?, 1, 'SN-POST-1', 'IN_PRODUCTION')
                    """, UUID.randomUUID(), scId, scProductId);

            // Header-only v2: updates rm_status & rm_content_hash without inserting sc_revisions
            RmScContractPayload v2HeaderOnly = payload("rm-sc-post", "SC-POST", "PO-POST", "IN_PRODUCTION", 2L, List.of(
                    item("item-1", "Shaft", "10", false, false)));
            enqueueScEvent(h, v2HeaderOnly, Instant.parse("2026-12-02T10:01:00Z"));
            h.intakeService.processOneBatch();
            assertEquals(0L, h.jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sc_revisions WHERE sc_id = ?", Long.class, scId));
            assertEquals("IN_PRODUCTION", h.jdbc.queryForObject(
                    "SELECT rm_status FROM sc_headers WHERE id = ?", String.class, scId));

            // Post-start v3: qty change + new item -> creates PROPOSED revision #1, does NOT mutate sc_products
            RmScContractPayload v3 = payload("rm-sc-post", "SC-POST", "PO-POST", "IN_PRODUCTION", 3L, List.of(
                    item("item-1", "Shaft", "25", false, false),
                    item("item-2", "Collar", "5", false, false)));
            enqueueScEvent(h, v3, Instant.parse("2026-12-02T10:03:00Z"));
            h.intakeService.processOneBatch();
            assertEquals(10, h.jdbc.queryForObject(
                    "SELECT quantity FROM sc_products WHERE id = ?", Integer.class, scProductId));
            assertEquals(1L, h.jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sc_products WHERE sc_id = ?", Long.class, scId));

            // Post-start v4 supersedes v3 PROPOSED row
            RmScContractPayload v4 = payload("rm-sc-post", "SC-POST", "PO-POST", "IN_PRODUCTION", 4L, List.of(
                    item("item-1", "Shaft", "30", false, false)));
            enqueueScEvent(h, v4, Instant.parse("2026-12-02T10:05:00Z"));
            h.intakeService.processOneBatch();

            h.queryCount.set(0);
            PageQuery.PageResult<RmRevisionSummaryResponse> listPage = h.revisionQueryService.list(scId, 0, 20);
            assertEquals(2, h.queryCount.get(), "revision list must use <= 2 SQL queries");
            assertEquals(2L, listPage.totalElements());
            RmRevisionSummaryResponse latest = listPage.items().get(0);
            RmRevisionSummaryResponse older = listPage.items().get(1);
            assertEquals(RmRevisionStatus.PROPOSED, latest.status());
            assertEquals(RmRevisionStatus.DISMISSED, older.status());
            assertTrue(older.summary().endsWith("[superseded]"));

            h.queryCount.set(0);
            RmRevisionDetailResponse detail = h.revisionQueryService.getDetail(scId, latest.id());
            assertEquals(1, h.queryCount.get(), "revision detail must use 1 SQL query");
            assertEquals(RmRevisionSource.RM, detail.source());
            assertNotNull(detail.diff());

            UUID pmId = ensurePmUser(h.jdbc);
            assertNotEquals(AuditService.SYSTEM_ACTOR_ID, pmId);
            AuthenticatedUser pmActor = new AuthenticatedUser(pmId, "PM-1", List.of("PM"), false);

            RmRevisionDetailResponse acked = h.revisionQueryService.acknowledge(
                    scId, latest.id(), "Reviewed and applied manually in workshop", pmActor);
            assertEquals(RmRevisionStatus.APPLIED, acked.status());
            assertEquals(pmId, acked.appliedBy().id());

            // Second transition loses race -> 409 ConflictException
            assertThrows(ConflictException.class, () -> h.revisionQueryService.dismiss(
                    scId, latest.id(), "Cannot dismiss already acknowledged proposal", pmActor));
        });
    }

    @Test
    void legacyAbsenceBeyondGraceAndV1TombstonesFlagAttentionItems() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_rm_18_5_absence", (conn, schema) -> {
            Harness h = Harness.create(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            Instant baseline = Instant.parse("2026-12-01T10:00:00Z");
            h.cursorRepo.upsertSuccess(RmEntityType.SC, baseline, baseline, true);
            h.cursorRepo.markBaselineCompletedIfPending(RmEntityType.SC, baseline);

            // Import SC-ABS and SC-PRESENT
            RmScContractPayload scAbs = payload("rm-sc-abs", "SC-ABS", "PO-ABS", "SUBMITTED", 1L, List.of(
                    item("item-a", "GearA", "10", false, false)));
            RmScContractPayload scPresent = payload("rm-sc-pres", "SC-PRES", "PO-PRES", "SUBMITTED", 1L, List.of(
                    item("item-p", "GearP", "10", false, false)));
            enqueueScEvent(h, scAbs, baseline.plusSeconds(10));
            enqueueScEvent(h, scPresent, baseline.plusSeconds(20));
            h.intakeService.processOneBatch();

            // Make rm-sc-abs older than grace period (PT10M), keep rm-sc-pres seen in full poll
            Instant pollStart = Instant.parse("2026-12-02T12:00:00Z");
            h.jdbc.update(
                    "UPDATE rm_sc_registry SET last_seen_at = ? WHERE rm_sc_id = 'rm-sc-abs'",
                    Timestamp.from(pollStart.minus(Duration.ofMinutes(15))));

            int flagged = h.revisionService.handlePollCompletion(new RmScPollCompletedEvent(
                    pollStart,
                    pollStart.plusSeconds(5),
                    true,
                    List.of("rm-sc-pres"),
                    List.of(new RmScContractTombstone(
                            RmTombstoneType.ITEM_DELETED,
                            "rm-sc-pres",
                            "SC-PRES",
                            "PO-PRES",
                            "item-p",
                            "GearP",
                            pollStart.plusSeconds(2),
                            "Deleted in RM"))));
            assertTrue(flagged >= 2);
            assertEquals(1L, h.jdbc.queryForObject(
                    "SELECT COUNT(*) FROM rm_intake_attention WHERE rm_sc_id = 'rm-sc-abs' AND reason_code = 'RM_SC_DELETED' AND status = 'OPEN'",
                    Long.class));
            assertEquals(1L, h.jdbc.queryForObject(
                    "SELECT COUNT(*) FROM rm_intake_attention WHERE rm_sc_id = 'rm-sc-pres' AND reason_code = 'RM_ITEM_DELETED' AND rm_item_id = 'item-p' AND status = 'OPEN'",
                    Long.class));
        });
    }

    private static String enqueueScEvent(Harness h, RmScContractPayload payload, Instant receivedAt) {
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
        return hash;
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
        final RmScRevisionService revisionService;
        final RmScIntakeService intakeService;
        final RmRevisionQueryService revisionQueryService;
        final AtomicInteger queryCount;

        private Harness(
                JdbcTemplate jdbc,
                RmInboxRepository inboxRepo,
                RmSyncCursorRepository cursorRepo,
                RmScRevisionService revisionService,
                RmScIntakeService intakeService,
                RmRevisionQueryService revisionQueryService,
                AtomicInteger queryCount) {
            this.jdbc = jdbc;
            this.inboxRepo = inboxRepo;
            this.cursorRepo = cursorRepo;
            this.revisionService = revisionService;
            this.intakeService = intakeService;
            this.revisionQueryService = revisionQueryService;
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
                            UUID.randomUUID(), event.scId(), "test-req-185", actorId, actorRole,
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
            RmRevisionQueryService revisionQueryService = new RmRevisionQueryService(
                    orderRepo, auditService, providerOf(MAPPER), providerOf(clock));

            return new Harness(
                    jdbc, inboxRepo, cursorRepo, revisionService, intakeService,
                    revisionQueryService, queryCounter);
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
                pmId, "pm_rev_" + pmId.toString().substring(0, 6), "EMP-PM-" + pmId.toString().substring(0, 6),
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
