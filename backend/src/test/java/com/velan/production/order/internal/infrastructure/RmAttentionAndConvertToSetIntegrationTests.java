package com.velan.production.order.internal.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velan.production.integration.api.RmScInboxPort;
import com.velan.production.integration.api.RmScPollCompletedEvent;
import com.velan.production.integration.api.domain.RmContractVersion;
import com.velan.production.integration.internal.domain.RmEntityType;
import com.velan.production.integration.internal.domain.RmInboxEvent;
import com.velan.production.integration.internal.domain.RmInboxRepository;
import com.velan.production.integration.internal.domain.RmSyncCursorRepository;
import com.velan.production.integration.internal.infrastructure.RmIntegrationTestSupport;
import com.velan.production.order.api.ConvertSizeCardProductToSetRequest;
import com.velan.production.order.api.RmAttentionDetailResponse;
import com.velan.production.order.api.RmAttentionQueueSummaryResponse;
import com.velan.production.order.api.RmAttentionSummaryResponse;
import com.velan.production.order.api.SizeCardProductResponse;
import com.velan.production.order.internal.application.OrderProductResolver;
import com.velan.production.order.internal.application.OrderRepository;
import com.velan.production.order.internal.application.RmAttentionService;
import com.velan.production.order.internal.application.RmIntakeRepository;
import com.velan.production.order.internal.application.RmIntakeValidator;
import com.velan.production.order.internal.application.RmProductResolver;
import com.velan.production.order.internal.application.RmScIntakeService;
import com.velan.production.order.internal.application.SetProductSplitter;
import com.velan.production.order.internal.application.SizeCardProductService;
import com.velan.production.order.internal.domain.RmAttentionReasonCode;
import com.velan.production.order.internal.domain.RmAttentionSeverity;
import com.velan.production.order.internal.domain.RmAttentionStatus;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditProperties;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.shared.security.AuthenticatedUser;
import java.lang.reflect.Proxy;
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
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * DB-backed integration tests for Phase 18.4 (attention queue API, dismiss/resolve/re-evaluate,
 * fixed SQL counts, double-transition race, and pre-start convert-to-set).
 * Written for the Phase 18.6 gate; NOT executed in Phase 18.4.
 */
class RmAttentionAndConvertToSetIntegrationTests {

    private static final ObjectMapper MAPPER = JsonMapper.builder().build();

    @Test
    void listFiltersDetailSummaryUseFixedSqlCounts() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_rm_18_4_query", (conn, schema) -> {
            Harness h = Harness.create(DatabaseTestSupport.getSharedDataSource(cfg, schema));

            UUID att1 = UUID.randomUUID();
            UUID att2 = UUID.randomUUID();
            UUID att3 = UUID.randomUUID();
            Instant t1 = Instant.parse("2026-12-02T09:00:00Z");
            Instant t2 = Instant.parse("2026-12-02T10:00:00Z");

            h.jdbc.update("""
                    INSERT INTO rm_intake_attention
                        (id, reason_code, severity, rm_sc_id, sc_number, detail_json, fingerprint, status, created_at)
                    VALUES
                        (?, 'BLANK_PART_NAME', 'ERROR', 'rm-1', 'SC-100', '{"message":"blank"}'::jsonb, ?, 'OPEN', ?),
                        (?, 'SC_NUMBER_CLASH', 'ERROR', 'rm-2', 'SC-200', '{"message":"clash"}'::jsonb, ?, 'OPEN', ?)
                    """,
                    att1, sha256("fp1"), Timestamp.from(t1),
                    att2, sha256("fp2"), Timestamp.from(t2));
            h.jdbc.update("""
                    INSERT INTO rm_intake_attention
                        (id, reason_code, severity, rm_sc_id, sc_number, detail_json, fingerprint, status,
                         created_at, resolved_by, resolved_at, resolution_note)
                    VALUES (?, 'EMPTY_ITEMS', 'WARN', 'rm-3', 'SC-300', '{"message":"empty"}'::jsonb, ?, 'DISMISSED',
                            ?, ?, ?, 'dismissed earlier')
                    """,
                    att3, sha256("fp3"), Timestamp.from(t2),
                    AuditService.SYSTEM_ACTOR_ID, Timestamp.from(t2));

            h.queryCount.set(0);
            PageQuery.PageResult<RmAttentionSummaryResponse> page = h.attentionService.list(
                    0, 20, "createdAt,desc", RmAttentionStatus.OPEN, RmAttentionSeverity.ERROR,
                    null, null, "SC-", t1, t2);
            assertEquals(2, h.queryCount.get(), "List endpoint must execute exactly 2 SQL statements");
            assertEquals(2L, page.totalElements());
            assertEquals("SC-200", page.items().get(0).scNumber());

            h.queryCount.set(0);
            RmAttentionQueueSummaryResponse summary = h.attentionService.getSummary();
            assertEquals(1, h.queryCount.get(), "Summary endpoint must execute exactly 1 SQL statement");
            assertEquals(2L, summary.totalOpen());
            assertEquals(2L, summary.bySeverity().get("ERROR"));

            h.queryCount.set(0);
            RmAttentionDetailResponse detail = h.attentionService.getDetail(att2);
            assertEquals(1, h.queryCount.get(), "Detail endpoint must execute exactly 1 SQL statement");
            assertEquals("clash", detail.detail().get("message").asString());
        });
    }

    @Test
    void dismissResolveReEvaluateAndDoubleDismissRaceFlow() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_rm_18_4_actions", (conn, schema) -> {
            Harness h = Harness.create(DatabaseTestSupport.getSharedDataSource(cfg, schema));

            // Seed real PM actor
            UUID deptId = h.jdbc.queryForObject("SELECT id FROM departments WHERE code = 'SYSTEM'", UUID.class);
            UUID pmId = UUID.randomUUID();
            h.jdbc.update("""
                    INSERT INTO users (id, name, login, password_hash, employee_id, department_id, active)
                    VALUES (?, 'PM User', 'pm.user', 'hash', 'EMP-PM-1', ?, TRUE)
                    """, pmId, deptId);
            AuthenticatedUser pmActor = new AuthenticatedUser(pmId, "EMP-PM-1", List.of("PM"), false);

            // Seed baseline completed
            h.cursorRepo.upsertSuccess(RmEntityType.SC, h.now.get(), h.now.get(), true);
            h.cursorRepo.markBaselineCompletedIfPending(RmEntityType.SC, h.now.get());

            // Seed existing manual SC causing SC_NUMBER_CLASH
            UUID manualScId = UUID.randomUUID();
            h.jdbc.update("""
                    INSERT INTO sc_headers (id, sc_number, source, status, created_by)
                    VALUES (?, 'SC-CLASH-1', 'MANUAL', 'DRAFT_INTAKE', ?)
                    """, manualScId, pmId);

            String rawJson = """
                    {
                      "rmScId": "rm-sc-clash",
                      "scNumber": "SC-CLASH-1",
                      "poNumber": "PO-CLASH-1",
                      "rmPoId": "rm-po-clash",
                      "status": "SUBMITTED",
                      "version": 1,
                      "rmItems": [
                        { "rmItemId": "item-1", "partName": "APG", "quantity": "10.000", "isSet": false, "isExtension": false }
                      ]
                    }
                    """;
            h.inboxRepo.insert(RmInboxEvent.createPending(
                    UUID.randomUUID(), RmEntityType.SC, "rm-sc-clash", "SC-CLASH-1",
                    sha256(rawJson), rawJson, rawJson, h.now.get()));
            h.intakeService.processOneBatch();

            UUID clashAttId = h.jdbc.queryForObject(
                    "SELECT id FROM rm_intake_attention WHERE rm_sc_id = 'rm-sc-clash' AND reason_code = 'SC_NUMBER_CLASH'",
                    UUID.class);

            // Cancel clashing manual SC, then re-evaluate -> re-queues event & publishes event after commit
            h.jdbc.update("""
                    UPDATE sc_headers
                    SET status = 'CANCELLED', cancel_reason = 'Cancelled duplicate manual SC',
                        cancelled_by = ?, cancelled_at = NOW(), sc_number = 'SC-CLASH-1-OLD'
                    WHERE id = ?
                    """, pmId, manualScId);

            RmAttentionDetailResponse reEvalResp = h.attentionService.reEvaluate(clashAttId, pmActor);
            assertEquals(RmAttentionStatus.OPEN, reEvalResp.status());
            assertEquals(1, h.publishedEvents.size());
            assertEquals("PENDING", h.jdbc.queryForObject(
                    "SELECT status FROM rm_inbox_events WHERE external_id = 'rm-sc-clash'", String.class));

            // Worker picks up re-queued event, creates SC, and auto-resolves attention
            h.intakeService.processOneBatch();
            assertEquals("RESOLVED", h.jdbc.queryForObject(
                    "SELECT status FROM rm_intake_attention WHERE id = ?", String.class, clashAttId));
            // Re-evaluate after already imported -> 409
            assertThrows(ConflictException.class, () -> h.attentionService.reEvaluate(clashAttId, pmActor));

            // RM-only item: dismiss works, resolve/re-evaluate reject 422, double-dismiss returns 409
            UUID rmOnlyId = UUID.randomUUID();
            h.jdbc.update("""
                    INSERT INTO rm_intake_attention
                        (id, reason_code, severity, rm_sc_id, sc_number, detail_json, fingerprint, status, created_at)
                    VALUES (?, 'BLANK_PART_NAME', 'ERROR', 'rm-only-1', 'SC-BAD', '{}'::jsonb, ?, 'OPEN', NOW())
                    """, rmOnlyId, sha256("fp-rm-only"));

            assertThrows(ValidationException.class, () -> h.attentionService.dismiss(rmOnlyId, "short", pmActor));
            assertThrows(BusinessRuleException.class,
                    () -> h.attentionService.resolve(rmOnlyId, "Tried resolving in prod", pmActor));
            assertThrows(BusinessRuleException.class,
                    () -> h.attentionService.reEvaluate(rmOnlyId, pmActor));

            RmAttentionDetailResponse dismissed = h.attentionService.dismiss(
                    rmOnlyId, "Confirmed typo in RM, waiting for RM fix", pmActor);
            assertEquals(RmAttentionStatus.DISMISSED, dismissed.status());
            assertThrows(ConflictException.class, () -> h.attentionService.dismiss(
                    rmOnlyId, "Second dismiss loses race", pmActor));
        });
    }

    @Test
    void convertToSetSplitsRmRowHandlesDynamicValuesWipeAndGuards() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_rm_18_4_set", (conn, schema) -> {
            Harness h = Harness.create(DatabaseTestSupport.getSharedDataSource(cfg, schema));

            UUID deptId = h.jdbc.queryForObject("SELECT id FROM departments WHERE code = 'SYSTEM'", UUID.class);
            UUID secId = UUID.randomUUID();
            h.jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, 'SEC-1', 'Machining')", secId);
            UUID opId = UUID.randomUUID();
            h.jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, 'OP-1', 'Turn', ?, 'IN_HOUSE')",
                    opId, secId);
            UUID tplId = UUID.randomUUID();
            h.jdbc.update("INSERT INTO process_templates (id, code, name, active, version) VALUES (?, 'TPL-1', 'Tpl 1', TRUE, 0)",
                    tplId);
            UUID paramId = UUID.randomUUID();
            h.jdbc.update("INSERT INTO parameters (id, code, name, kind, data_type) VALUES (?, 'P-1', 'Dia', 'DYNAMIC', 'NUMERIC')",
                    paramId);

            UUID poId = UUID.randomUUID();
            h.jdbc.update("INSERT INTO purchase_orders (id, po_number, source, status, created_by) VALUES (?, 'PO-SET', 'RM', 'ACTIVE', ?)",
                    poId, AuditService.SYSTEM_ACTOR_ID);
            UUID scId = UUID.randomUUID();
            h.jdbc.update("INSERT INTO sc_headers (id, sc_number, po_id, source, status, rm_sc_ref, created_by) VALUES (?, 'SC-SET', ?, 'RM', 'DRAFT_INTAKE', 'rm-sc-set', ?)",
                    scId, poId, AuditService.SYSTEM_ACTOR_ID);
            UUID prodId = UUID.randomUUID();
            h.jdbc.update("INSERT INTO products (id, name, active) VALUES (?, 'SRG', TRUE)", prodId);
            UUID rmScProductId = UUID.randomUUID();
            h.jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity, rm_item_id, set_half, version) VALUES (?, ?, ?, 100, 'rm-item-srg', NULL, 0)",
                    rmScProductId, scId, prodId);

            // Seed frozen template step + dynamic value to verify 409 then 17.7 wipe + audit
            UUID snapStepId = UUID.randomUUID();
            UUID stepParamId = UUID.randomUUID();
            h.jdbc.update("""
                    INSERT INTO sc_product_template_steps
                        (id, sc_id, sc_product_id, step_order, node_type, operation_id, source_template_id, is_extra_process)
                    VALUES (?, ?, ?, 1, 'OPERATION', ?, ?, FALSE)
                    """, snapStepId, scId, rmScProductId, opId, tplId);
            h.jdbc.update("""
                    INSERT INTO sc_product_step_parameters
                        (id, sc_id, sc_product_id, snapshot_step_id, source_parameter_id, code, name, kind, data_type, param_order)
                    VALUES (?, ?, ?, ?, ?, 'P-1', 'Width', 'DYNAMIC', 'NUMERIC', 1)
                    """, stepParamId, scId, rmScProductId, snapStepId, paramId);
            h.jdbc.update("""
                    INSERT INTO sc_product_dynamic_values
                        (id, sc_id, sc_product_id, snapshot_step_id, step_parameter_id, target_value, updated_by)
                    VALUES (?, ?, ?, ?, ?, 12.500, ?)
                    """, UUID.randomUUID(), scId, rmScProductId, snapStepId, stepParamId, AuditService.SYSTEM_ACTOR_ID);

            // 409 on stale version
            assertThrows(ConflictException.class, () -> h.scProductService.convertToSet(
                    scId, rmScProductId, new ConvertSizeCardProductToSetRequest(99L, true)));

            // 409 without confirmOverwriteDynamicValues=true
            assertThrows(ConflictException.class, () -> h.scProductService.convertToSet(
                    scId, rmScProductId, new ConvertSizeCardProductToSetRequest(0L, false)));

            // Success with confirmOverwriteDynamicValues=true
            SizeCardProductResponse converted = h.scProductService.convertToSet(
                    scId, rmScProductId, new ConvertSizeCardProductToSetRequest(0L, true));
            assertEquals("SRG hm", converted.productName());
            assertEquals(50, converted.quantity());
            assertNotNull(converted.pairedProduct());
            assertEquals("SRG lm", converted.pairedProduct().productName());
            assertEquals(50, converted.pairedProduct().quantity());

            assertEquals("HM", h.jdbc.queryForObject(
                    "SELECT set_half FROM sc_products WHERE id = ?", String.class, converted.id()));
            assertEquals("LM", h.jdbc.queryForObject(
                    "SELECT set_half FROM sc_products WHERE id = ?", String.class, converted.pairedProduct().id()));
            assertEquals("rm-item-srg", h.jdbc.queryForObject(
                    "SELECT rm_item_id FROM sc_products WHERE id = ?", String.class, converted.id()));
            assertEquals(0L, h.jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sc_product_dynamic_values WHERE sc_product_id = ?", Long.class, rmScProductId));

            // Manual row (rm_item_id IS NULL) rejected with 422
            UUID manualProdId = UUID.randomUUID();
            h.jdbc.update("INSERT INTO products (id, name, active) VALUES (?, 'ManualBolt', TRUE)", manualProdId);
            UUID manualLineId = UUID.randomUUID();
            h.jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity, rm_item_id, set_half, version) VALUES (?, ?, ?, 10, NULL, NULL, 0)",
                    manualLineId, scId, manualProdId);
            assertThrows(BusinessRuleException.class, () -> h.scProductService.convertToSet(
                    scId, manualLineId, new ConvertSizeCardProductToSetRequest(0L, false)));
        });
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
        final RmAttentionService attentionService;
        final SizeCardProductService scProductService;
        final AtomicInteger queryCount;
        final List<RmScPollCompletedEvent> publishedEvents;
        final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-02T10:00:00Z"));

        private Harness(
                JdbcTemplate jdbc,
                RmInboxRepository inboxRepo,
                RmSyncCursorRepository cursorRepo,
                RmScIntakeService intakeService,
                RmAttentionService attentionService,
                SizeCardProductService scProductService,
                AtomicInteger queryCount,
                List<RmScPollCompletedEvent> publishedEvents) {
            this.jdbc = jdbc;
            this.inboxRepo = inboxRepo;
            this.cursorRepo = cursorRepo;
            this.intakeService = intakeService;
            this.attentionService = attentionService;
            this.scProductService = scProductService;
            this.queryCount = queryCount;
            this.publishedEvents = publishedEvents;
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

            List<RmScPollCompletedEvent> events = new ArrayList<>();
            ApplicationEventPublisher publisher = evt -> {
                if (evt instanceof RmScPollCompletedEvent e) {
                    events.add(e);
                }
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
                public void record(AuditEvent event) {
                    record(event, AuditService.SYSTEM_ACTOR_ID, "SYSTEM");
                }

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

            SetProductSplitter splitter = new SetProductSplitter();
            RmIntakeValidator validator = new RmIntakeValidator(splitter);
            RmProductResolver rmProductResolver = new RmProductResolver(orderRepo, auditService);
            RmScIntakeService intakeService = new RmScIntakeService(
                    inboxPort, intakeRepo, orderRepo, validator, rmProductResolver, auditService,
                    providerOf(txTemplate), providerOf(MAPPER), providerOf(clock));
            RmAttentionService attentionService = new RmAttentionService(
                    intakeRepo, inboxPort, auditService, publisher, providerOf(MAPPER), providerOf(clock));
            OrderProductResolver manualProductResolver = new OrderProductResolver(orderRepo, auditService);
            SizeCardProductService scProductService = new SizeCardProductService(
                    orderRepo, manualProductResolver, splitter, auditService, providerOf(clock));

            return new Harness(
                    jdbc, inboxRepo, cursorRepo, intakeService, attentionService, scProductService,
                    queryCounter, events);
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
