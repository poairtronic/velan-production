package com.velan.production.order.internal.application;

import com.velan.production.integration.api.MaterialIssueGate;
import com.velan.production.integration.api.MaterialIssueNotice;
import com.velan.production.integration.api.RmMaterialInboxPort;
import com.velan.production.order.api.MaterialReasonRequest;
import com.velan.production.order.internal.infrastructure.JdbcMaterialGateRepository;
import com.velan.production.order.internal.infrastructure.JdbcOrderRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.idempotency.IdempotencyProperties;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.security.AuthenticatedUser;
import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Step 3 remote Neon volume benchmarks for Phase 22.4.
 */
class MaterialGateVolumeTests {

    private static final UUID DEPT_ID = UUID.fromString("11111111-1111-4111-8111-111111111001");

    @Test
    void remoteNeonT03UnblockAndRevoke2400Pieces36000OpsBenchmark() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p22_vol_t03", (conn, schema) -> {
            var ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));

            UUID pmId = UUID.randomUUID();
            UUID secId = UUID.randomUUID();
            UUID tplId = UUID.randomUUID();
            UUID poId = UUID.randomUUID();
            UUID scId = UUID.randomUUID();

            List<UUID> opIds = new ArrayList<>(15);
            for (int i = 0; i < 15; i++) {
                opIds.add(UUID.randomUUID());
            }
            List<UUID> prodIds = new ArrayList<>(16);
            List<UUID> scProdIds = new ArrayList<>(16);
            for (int p = 0; p < 16; p++) {
                prodIds.add(UUID.randomUUID());
                scProdIds.add(UUID.randomUUID());
            }

            tx.executeWithoutResult(s -> {
                jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, 'SEC-V22', 'Sec V22')", secId);
                jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) VALUES (?, 'PM V', 'pmv22', 'hash', 'EMPV22', ?)", pmId, DEPT_ID);
                jdbc.batchUpdate("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, ?, ?, ?, 'IN_HOUSE')",
                        new BatchPreparedStatementSetter() {
                            @Override public void setValues(PreparedStatement ps, int i) throws SQLException {
                                ps.setObject(1, opIds.get(i));
                                ps.setString(2, "OPV-" + i);
                                ps.setString(3, "Op V " + i);
                                ps.setObject(4, secId);
                            }
                            @Override public int getBatchSize() { return 15; }
                        });
                jdbc.update("INSERT INTO process_templates (id, code, name, status) VALUES (?, 'TPL-V22', 'Tpl V22', 'ACTIVE')", tplId);
                jdbc.batchUpdate("INSERT INTO products (id, name, active) VALUES (?, ?, TRUE)",
                        new BatchPreparedStatementSetter() {
                            @Override public void setValues(PreparedStatement ps, int i) throws SQLException {
                                ps.setObject(1, prodIds.get(i));
                                ps.setString(2, "VolProd22-" + i);
                            }
                            @Override public int getBatchSize() { return 16; }
                        });
                jdbc.update("INSERT INTO purchase_orders (id, po_number, source, created_by) VALUES (?, 'PO-V22', 'MANUAL', ?)", poId, pmId);
                jdbc.update("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) VALUES (?, 'SC-V22', ?, 'MANUAL', 'ACTIVE', ?)", scId, poId, pmId);
                jdbc.batchUpdate("INSERT INTO sc_products (id, sc_id, product_id, quantity, rm_item_id) VALUES (?, ?, ?, 150, ?)",
                        new BatchPreparedStatementSetter() {
                            @Override public void setValues(PreparedStatement ps, int i) throws SQLException {
                                ps.setObject(1, scProdIds.get(i));
                                ps.setObject(2, scId);
                                ps.setObject(3, prodIds.get(i));
                                ps.setString(4, "RM-V-" + i);
                            }
                            @Override public int getBatchSize() { return 16; }
                        });
                List<Object[]> steps = new ArrayList<>();
                for (int p = 0; p < 16; p++) {
                    UUID spId = scProdIds.get(p);
                    steps.add(new Object[]{UUID.randomUUID(), spId, 1, "DESIGN", null});
                    steps.add(new Object[]{UUID.randomUUID(), spId, 2, "RM", null});
                    for (int o = 0; o < 15; o++) {
                        steps.add(new Object[]{UUID.randomUUID(), spId, o + 3, "OPERATION", opIds.get(o)});
                    }
                }
                jdbc.batchUpdate("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, source_template_id, step_order, node_type, operation_id) VALUES (?, ?, ?, ?, ?, ?, ?)",
                        new BatchPreparedStatementSetter() {
                            @Override public void setValues(PreparedStatement ps, int i) throws SQLException {
                                Object[] r = steps.get(i);
                                ps.setObject(1, r[0]);
                                ps.setObject(2, scId);
                                ps.setObject(3, r[1]);
                                ps.setObject(4, tplId);
                                ps.setInt(5, (Integer) r[2]);
                                ps.setString(6, (String) r[3]);
                                ps.setObject(7, r[4]);
                            }
                            @Override public int getBatchSize() { return steps.size(); }
                        });
                new PieceGenerationService(new JdbcOrderRepository(providerOf(jdbc)), mock(AuditService.class))
                        .generateForSizeCard(scId, pmId, Instant.now());
            });

            JdbcMaterialGateRepository matRepo = new JdbcMaterialGateRepository(providerOf(jdbc));
            AuditService audit = mock(AuditService.class);
            MaterialUnblockService unblock = new MaterialUnblockService(matRepo, audit);
            IdempotencyService idemp = new IdempotencyService(jdbc, new IdempotencyProperties(Duration.ofHours(24)));
            MaterialStatusService statusSvc = new MaterialStatusService(
                    matRepo, unblock, mock(MaterialIssueGate.class), idemp, audit,
                    JsonMapper.builder().build(), Clock.systemUTC());

            long[] t03Runs = new long[3];
            for (int r = 0; r < 3; r++) {
                // Reset pieces & ops for clean T03 timing on each run
                if (r > 0) {
                    tx.executeWithoutResult(s -> {
                        jdbc.update("UPDATE piece_operations SET status = 'PENDING' WHERE sc_id = ? AND status = 'READY'", scId);
                        jdbc.update("UPDATE pieces SET status = 'AWAITING_MATERIAL' WHERE sc_id = ?", scId);
                    });
                }
                long t0 = System.nanoTime();
                Integer cnt = tx.execute(s -> unblock.unblockForIssuedProducts(scId, scProdIds, pmId, Instant.now(), "bench"));
                t03Runs[r] = (System.nanoTime() - t0) / 1_000_000L;
                assertEquals(2400, cnt);
            }
            Arrays.sort(t03Runs);
            System.out.println("VOLUME_P22 t03Unblock2400Ms=" + Arrays.toString(t03Runs)
                    + " p50=" + t03Runs[1] + " max=" + t03Runs[2]);
            assertTrue(t03Runs[1] <= 3000L, "T03 p50 exceeded 3000ms: " + t03Runs[1]);

            // Seed MANUAL ISSUED rows and measure revoke of 2,400 pieces
            jdbc.batchUpdate("INSERT INTO sc_product_material (id, sc_product_id, sc_id, status, source, issued_at, override_by, override_reason) VALUES (?, ?, ?, 'ISSUED', 'MANUAL', NOW(), ?, 'Volume benchmark override')",
                    new BatchPreparedStatementSetter() {
                        @Override public void setValues(PreparedStatement ps, int i) throws SQLException {
                            ps.setObject(1, UUID.randomUUID());
                            ps.setObject(2, scProdIds.get(i));
                            ps.setObject(3, scId);
                            ps.setObject(4, pmId);
                        }
                        @Override public int getBatchSize() { return 16; }
                    });

            setUser(pmId, "PM");
            try {
                long tRev0 = System.nanoTime();
                int totalRev = 0;
                for (int i = 0; i < 16; i++) {
                    UUID spId = scProdIds.get(i);
                    String key = "vol-rev-" + i;
                    totalRev += tx.execute(s -> statusSvc.revokeManualOverride(
                            scId, spId, new MaterialReasonRequest("Volume benchmark revoke"), key)).revertedPieces();
                }
                long revMs = (System.nanoTime() - tRev0) / 1_000_000L;
                assertEquals(2400, totalRev);
                System.out.println("VOLUME_P22 revoke2400Ms=" + revMs);
            } finally {
                SecurityContextHolder.clearContext();
            }
        });
    }

    @Test
    void remoteNeonPollerTick100ActiveSizeCards16ProductsBenchmark() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p22_vol_poll", (conn, schema) -> {
            var ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
            JsonMapper jsonMapper = JsonMapper.builder().build();

            UUID pmId = UUID.randomUUID();
            List<UUID> prodIds = new ArrayList<>(16);
            for (int p = 0; p < 16; p++) {
                prodIds.add(UUID.randomUUID());
            }
            List<UUID> scIds = new ArrayList<>(100);
            List<Object[]> spRows = new ArrayList<>(1600);
            List<RmMaterialInboxPort.PendingMaterialIssueEvent> events = new ArrayList<>(1600);

            for (int s = 0; s < 100; s++) {
                UUID scId = UUID.randomUUID();
                scIds.add(scId);
                for (int p = 0; p < 16; p++) {
                    UUID spId = UUID.randomUUID();
                    String rmItemId = "RM-" + s + "-" + p;
                    spRows.add(new Object[]{spId, scId, prodIds.get(p), rmItemId});
                    MaterialIssueNotice notice = new MaterialIssueNotice(
                            "rm-sc-" + s, "SC-P-" + s, rmItemId, "P-" + p,
                            true, new BigDecimal("10"), new BigDecimal("10"), "ISS-" + s, Instant.now());
                    events.add(new RmMaterialInboxPort.PendingMaterialIssueEvent(
                            UUID.randomUUID(), "SC-P-" + s + ":" + rmItemId, "SC-P-" + s,
                            "h".repeat(64), jsonMapper.writeValueAsString(notice), 0, Instant.now()));
                }
            }

            tx.executeWithoutResult(st -> {
                jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) VALUES (?, 'PM P', 'pmp22', 'hash', 'EMPP22', ?)", pmId, DEPT_ID);
                jdbc.batchUpdate("INSERT INTO products (id, name, active) VALUES (?, ?, TRUE)",
                        new BatchPreparedStatementSetter() {
                            @Override public void setValues(PreparedStatement ps, int i) throws SQLException {
                                ps.setObject(1, prodIds.get(i));
                                ps.setString(2, "PollProd-" + i);
                            }
                            @Override public int getBatchSize() { return 16; }
                        });
                StringBuilder scSql = new StringBuilder(
                        "INSERT INTO sc_headers (id, sc_number, source, status, rm_sc_ref, created_by) VALUES ");
                List<Object> scArgs = new ArrayList<>(400);
                for (int i = 0; i < 100; i++) {
                    if (i > 0) scSql.append(", ");
                    scSql.append("(?, ?, 'RM', 'ACTIVE', ?, ?)");
                    scArgs.add(scIds.get(i));
                    scArgs.add("SC-P-" + i);
                    scArgs.add("rm-sc-" + i);
                    scArgs.add(pmId);
                }
                jdbc.update(scSql.toString(), scArgs.toArray());

                for (int offset = 0; offset < spRows.size(); offset += 400) {
                    int end = Math.min(offset + 400, spRows.size());
                    StringBuilder spSql = new StringBuilder(
                            "INSERT INTO sc_products (id, sc_id, product_id, quantity, rm_item_id) VALUES ");
                    List<Object> spArgs = new ArrayList<>((end - offset) * 4);
                    for (int i = offset; i < end; i++) {
                        if (i > offset) spSql.append(", ");
                        spSql.append("(?, ?, ?, 10, ?)");
                        Object[] r = spRows.get(i);
                        spArgs.add(r[0]);
                        spArgs.add(r[1]);
                        spArgs.add(r[2]);
                        spArgs.add(r[3]);
                    }
                    jdbc.update(spSql.toString(), spArgs.toArray());
                }
            });

            List<RmMaterialInboxPort.PendingMaterialIssueEvent> pendingQueue = new ArrayList<>(events);
            RmMaterialInboxPort inboxPort = new RmMaterialInboxPort() {
                @Override
                public List<PendingMaterialIssueEvent> loadPendingMaterialIssueEvents(int limit) {
                    int end = Math.min(limit, pendingQueue.size());
                    return List.copyOf(pendingQueue.subList(0, end));
                }

                @Override
                public void markConsumed(UUID eventId, Instant consumedAt) {
                    pendingQueue.removeIf(e -> e.id().equals(eventId));
                }

                @Override
                public void markConsumedBatch(List<UUID> eventIds, Instant consumedAt) {
                    var idSet = new java.util.HashSet<>(eventIds);
                    pendingQueue.removeIf(e -> idSet.contains(e.id()));
                }

                @Override
                public void markIgnored(UUID eventId, String reason, Instant ignoredAt) {
                    pendingQueue.removeIf(e -> e.id().equals(eventId));
                }

                @Override
                public void markFailedOrRetry(UUID eventId, int retryCount, String err, int maxRetries, Instant at) {
                    if (retryCount + 1 >= maxRetries) {
                        pendingQueue.removeIf(e -> e.id().equals(eventId));
                    } else {
                        for (int i = 0; i < pendingQueue.size(); i++) {
                            var e = pendingQueue.get(i);
                            if (e.id().equals(eventId)) {
                                pendingQueue.set(i, new PendingMaterialIssueEvent(
                                        e.id(), e.externalId(), e.externalRef(), e.payloadHash(),
                                        e.normalizedPayloadJson(), retryCount + 1, e.firstSeenAt()));
                                break;
                            }
                        }
                    }
                }
            };

            JdbcMaterialGateRepository matRepo = new JdbcMaterialGateRepository(providerOf(jdbc));
            AuditService audit = mock(AuditService.class);
            MaterialStatusService statusSvc = new MaterialStatusService(
                    matRepo, new MaterialUnblockService(matRepo, audit), mock(MaterialIssueGate.class),
                    new IdempotencyService(jdbc, new IdempotencyProperties(Duration.ofHours(24))),
                    audit, jsonMapper, Clock.systemUTC());
            MaterialSyncProperties props = MaterialSyncProperties.defaults();
            MaterialSyncWorker worker = new MaterialSyncWorker(
                    inboxPort, matRepo, statusSvc, props,
                    providerOf(jsonMapper), providerOf(Clock.systemUTC()));

            long drainStart = System.nanoTime();
            List<Long> tickDurations = new ArrayList<>();
            List<Long> allPerScMs = new ArrayList<>();
            int totalProcessed = 0;
            while (!pendingQueue.isEmpty()) {
                MaterialSyncWorker.TickReport tick = worker.runTick();
                tickDurations.add(tick.tickDurationMs());
                allPerScMs.addAll(tick.perSizeCardDurationMs());
                totalProcessed += tick.eventsProcessed();
                assertTrue(tick.sizeCardsProcessed() > 0, "Tick must make progress");
            }
            long totalDrainMs = (System.nanoTime() - drainStart) / 1_000_000L;
            long[] sortedPerSc = allPerScMs.stream().mapToLong(Long::longValue).sorted().toArray();
            long perScP50 = sortedPerSc[sortedPerSc.length / 2];
            long perScMax = sortedPerSc[sortedPerSc.length - 1];

            System.out.println("VOLUME_P22 pollerDrain ticks=" + tickDurations.size()
                    + " tickMs=" + tickDurations
                    + " totalDrainMs=" + totalDrainMs
                    + " perScP50Ms=" + perScP50
                    + " perScMaxMs=" + perScMax
                    + " processed=" + totalProcessed);

            assertEquals(1600, totalProcessed);
            assertEquals(0, pendingQueue.size());
            assertEquals(1600, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sc_product_material WHERE status = 'ISSUED'", Integer.class));
            assertTrue(perScMax <= 2000L, "Per-SC apply exceeded 2000ms: " + perScMax);
            for (long tMs : tickDurations) {
                assertTrue(tMs <= props.tickTimeBudget().toMillis() + perScMax,
                        "Tick exceeded tickTimeBudget + 1 SC: " + tMs);
            }
        });
    }

    private static void setUser(UUID userId, String role) {
        AuthenticatedUser principal = new AuthenticatedUser(userId, "EMP-" + role, List.of(role), false);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, List.of()));
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> providerOf(T instance) {
        ObjectProvider<T> p = mock(ObjectProvider.class);
        org.mockito.Mockito.lenient().when(p.getIfAvailable()).thenReturn(instance);
        org.mockito.Mockito.lenient().when(p.getIfAvailable(any())).thenReturn(instance);
        return p;
    }
}
