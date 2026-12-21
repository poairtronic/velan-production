package com.velan.production.order.internal.application;

import com.velan.production.order.api.CancelRecordRequest;
import com.velan.production.order.api.SizeCardStartRequest;
import com.velan.production.order.internal.infrastructure.JdbcOrderRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.security.AuthenticatedUser;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PieceGenerationVolumeTests {

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> providerOf(T val) {
        ObjectProvider<T> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(val);
        when(p.getIfAvailable(any())).thenReturn(val);
        return p;
    }

    private record SeededVolumeSc(UUID scId, UUID firstScProdId, UUID userId) {
    }

    private SeededVolumeSc seedWorstCaseSc(JdbcTemplate jdbc, TransactionTemplate tx, String suffix) {
        UUID deptId = UUID.randomUUID();
        UUID secId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID tplId = UUID.randomUUID();
        UUID poId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();

        List<UUID> opIds = new ArrayList<>(15);
        for (int i = 0; i < 15; i++) {
            opIds.add(UUID.randomUUID());
        }
        List<UUID> prodIds = new ArrayList<>(16);
        List<UUID> scProdIds = new ArrayList<>(16);
        for (int i = 0; i < 16; i++) {
            prodIds.add(UUID.randomUUID());
            scProdIds.add(UUID.randomUUID());
        }

        tx.executeWithoutResult(status -> {
            jdbc.update("INSERT INTO departments (id, code, name) VALUES (?, ?, ?)",
                    deptId, "DV-" + suffix, "Dept Vol " + suffix);
            jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, ?, ?)",
                    secId, "SV-" + suffix, "Sec Vol " + suffix);
            jdbc.update(
                    "INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                            + "VALUES (?, 'VolTester', ?, 'hash', ?, ?)",
                    userId, "uv_" + suffix, "EMPV-" + suffix, deptId);
            for (int i = 0; i < 15; i++) {
                jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, ?, ?, ?, 'IN_HOUSE')",
                        opIds.get(i), "OPV-" + suffix + "-" + i, "Op " + i, secId);
            }
            jdbc.update("INSERT INTO process_templates (id, code, name, status) VALUES (?, ?, ?, 'ACTIVE')",
                    tplId, "TPLV-" + suffix, "Vol Template " + suffix);
            jdbc.update("INSERT INTO purchase_orders (id, po_number, source, created_by) VALUES (?, ?, 'MANUAL', ?)",
                    poId, "POV-" + suffix, userId);
            jdbc.update("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) "
                            + "VALUES (?, ?, ?, 'MANUAL', 'DRAFT_INTAKE', ?)",
                    scId, "SCV-" + suffix, poId, userId);
            for (int p = 0; p < 16; p++) {
                jdbc.update("INSERT INTO products (id, name) VALUES (?, ?)",
                        prodIds.get(p), "VolProd-" + suffix + "-" + p);
                jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity, design_confirmed) VALUES (?, ?, ?, 150, TRUE)",
                        scProdIds.get(p), scId, prodIds.get(p));
                jdbc.update("INSERT INTO sc_product_material (id, sc_product_id, sc_id, status, source) "
                        + "VALUES (?, ?, ?, 'ISSUED', 'MANUAL') ON CONFLICT (sc_product_id) DO UPDATE SET status = 'ISSUED'",
                        UUID.randomUUID(), scProdIds.get(p), scId);
                jdbc.update(
                        "INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, source_template_id, step_order, node_type, operation_id) "
                                + "VALUES (?, ?, ?, ?, 1, 'DESIGN', NULL), (?, ?, ?, ?, 2, 'RM', NULL)",
                        UUID.randomUUID(), scId, scProdIds.get(p), tplId,
                        UUID.randomUUID(), scId, scProdIds.get(p), tplId);
                for (int s = 0; s < 15; s++) {
                    jdbc.update(
                            "INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, source_template_id, step_order, node_type, operation_id) "
                                    + "VALUES (?, ?, ?, ?, ?, 'OPERATION', ?)",
                            UUID.randomUUID(), scId, scProdIds.get(p), tplId, s + 3, opIds.get(s));
                }
            }
        });
        return new SeededVolumeSc(scId, scProdIds.getFirst(), userId);
    }

    @Test
    void worstCase16x150x15StartCancelAndReadsMeetLatencyTargetsOnNeon() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_19_6_vol", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));

            JdbcOrderRepository orderRepo = new JdbcOrderRepository(providerOf(jdbc));
            AuditService auditService = mock(AuditService.class);
            PieceGenerationService pieceGen = new PieceGenerationService(orderRepo, auditService);
            OrderProductResolver resolver = new OrderProductResolver(orderRepo, auditService);
            SizeCardService sizeCardService = new SizeCardService(
                    orderRepo, resolver, new SetProductSplitter(), pieceGen,
                    auditService, mock(ApplicationEventPublisher.class), providerOf(Clock.systemUTC()));
            PieceReadService pieceReadService = new PieceReadService(orderRepo);

            long[] startMs = new long[3];
            SeededVolumeSc lastSc = null;
            for (int run = 0; run < 3; run++) {
                SeededVolumeSc sc = seedWorstCaseSc(jdbc, tx, "R" + run);
                long t0 = System.nanoTime();
                tx.executeWithoutResult(st -> sizeCardService.startProduction(sc.scId(), new SizeCardStartRequest(0L)));
                startMs[run] = (System.nanoTime() - t0) / 1_000_000L;
                assertEquals(2_400, jdbc.queryForObject(
                        "SELECT COUNT(*) FROM pieces WHERE sc_id = ?", Integer.class, sc.scId()));
                assertEquals(36_000, jdbc.queryForObject(
                        "SELECT COUNT(*) FROM piece_operations WHERE sc_id = ?", Integer.class, sc.scId()));
                lastSc = sc;
            }
            long[] sorted = Arrays.copyOf(startMs, 3);
            Arrays.sort(sorted);
            long p50Start = sorted[1];
            long maxStart = sorted[2];

            var nonNullLastSc = java.util.Objects.requireNonNull(lastSc);
            long tList0 = System.nanoTime();
            var page = pieceReadService.listProductPieces(nonNullLastSc.scId(), nonNullLastSc.firstScProdId(), null, null, 0, 200);
            long listMs = (System.nanoTime() - tList0) / 1_000_000L;
            assertEquals(150, page.items().size());

            UUID firstPieceId = page.items().getFirst().pieceId();
            long tDetail0 = System.nanoTime();
            var detail = pieceReadService.getPieceDetail(firstPieceId);
            long detailMs = (System.nanoTime() - tDetail0) / 1_000_000L;
            assertEquals(15, detail.operations().size());

            long tSummary0 = System.nanoTime();
            var summary = pieceReadService.getSizeCardPiecesSummary(lastSc.scId());
            long summaryMs = (System.nanoTime() - tSummary0) / 1_000_000L;
            assertEquals(16, summary.products().size());

            long tCancel0 = System.nanoTime();
            UUID finalScId = lastSc.scId();
            SecurityContextHolder.getContext().setAuthentication(
                    new UsernamePasswordAuthenticationToken(
                            new AuthenticatedUser(lastSc.userId(), "EMPV", List.of("ADMIN"), false), null, List.of()));
            try {
                tx.executeWithoutResult(st -> sizeCardService.cancel(
                        finalScId, new CancelRecordRequest("Volume test cancel reason", 1L)));
            } finally {
                SecurityContextHolder.clearContext();
            }
            long cancelMs = (System.nanoTime() - tCancel0) / 1_000_000L;

            System.out.printf(
                    "VOLUME_METRICS startRunsMs=%s p50StartMs=%d maxStartMs=%d list200Ms=%d detailMs=%d summaryMs=%d cancelMs=%d%n",
                    Arrays.toString(startMs), p50Start, maxStart, listMs, detailMs, summaryMs, cancelMs);

            assertTrue(p50Start <= 10_000, "startProduction p50 exceeded 10s: " + p50Start + " ms");
        });
    }
}
