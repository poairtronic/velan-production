package com.velan.production.order.internal.application;

import com.velan.production.order.api.PieceOperationTolerancesResponse;
import com.velan.production.order.api.ProductTolerancesResponse;
import com.velan.production.order.internal.infrastructure.JdbcOrderRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Step 3 remote Neon volume benchmark: 16 products x 18 steps x 10 parameters.
 */
class TolerancesReadVolumeTests {

    private static final UUID DEPT_ID = UUID.fromString("11111111-1111-4111-8111-111111111001");

    @Test
    void remoteNeonVolumeBenchmark16Products18Steps10Params() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p21_vol", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            TolerancesReadService service = new TolerancesReadService(new JdbcOrderRepository(providerOf(jdbc)));

            UUID secId = UUID.randomUUID();
            UUID opId = UUID.randomUUID();
            UUID scId = UUID.randomUUID();
            jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, 'SEC-VOL', 'Machining')", secId);
            jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, 'OP-VOL', 'Grind', ?, 'IN_HOUSE')", opId, secId);
            jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, 'SC-VOL', 'MANUAL', 'ACTIVE', ?)", scId, AuditService.SYSTEM_ACTOR_ID);

            UUID firstScProductId = null;
            UUID firstPieceOpId = null;
            List<UUID> productIds = new ArrayList<>();
            List<UUID> scProductIds = new ArrayList<>();
            List<Object[]> stepRows = new ArrayList<>();
            List<Object[]> paramRows = new ArrayList<>();
            List<Object[]> dynRows = new ArrayList<>();

            for (int p = 0; p < 16; p++) {
                UUID prodId = UUID.randomUUID();
                UUID scProdId = UUID.randomUUID();
                if (firstScProductId == null) {
                    firstScProductId = scProdId;
                }
                productIds.add(prodId);
                scProductIds.add(scProdId);

                for (int s = 1; s <= 18; s++) {
                    UUID stepId = UUID.randomUUID();
                    stepRows.add(new Object[]{stepId, scId, scProdId, s, opId});
                    if (p == 0 && s == 1) {
                        UUID pieceId = UUID.randomUUID();
                        firstPieceOpId = UUID.randomUUID();
                        // Will insert piece + piece_op after sc_products and steps
                        paramRows.add(new Object[]{"__PIECE__", pieceId, scProdId, firstPieceOpId, stepId});
                    }
                    for (int k = 1; k <= 10; k++) {
                        UUID paramId = UUID.randomUUID();
                        paramRows.add(new Object[]{paramId, scId, scProdId, stepId, "P" + k, "Param " + k, k});
                        dynRows.add(new Object[]{UUID.randomUUID(), scId, scProdId, stepId, paramId});
                    }
                }
            }

            jdbc.batchUpdate("INSERT INTO products (id, name, active) VALUES (?, ?, TRUE)", new BatchPreparedStatementSetter() {
                @Override public void setValues(PreparedStatement ps, int i) throws SQLException {
                    ps.setObject(1, productIds.get(i));
                    ps.setString(2, "VolProd-" + i);
                }
                @Override public int getBatchSize() { return productIds.size(); }
            });

            jdbc.batchUpdate("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 10)", new BatchPreparedStatementSetter() {
                @Override public void setValues(PreparedStatement ps, int i) throws SQLException {
                    ps.setObject(1, scProductIds.get(i));
                    ps.setObject(2, scId);
                    ps.setObject(3, productIds.get(i));
                }
                @Override public int getBatchSize() { return scProductIds.size(); }
            });

            jdbc.batchUpdate(
                    "INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id, is_extra_process) VALUES (?, ?, ?, ?, 'OPERATION', ?, FALSE)",
                    new BatchPreparedStatementSetter() {
                        @Override public void setValues(PreparedStatement ps, int i) throws SQLException {
                            Object[] r = stepRows.get(i);
                            ps.setObject(1, r[0]);
                            ps.setObject(2, r[1]);
                            ps.setObject(3, r[2]);
                            ps.setInt(4, (Integer) r[3]);
                            ps.setObject(5, r[4]);
                        }
                        @Override public int getBatchSize() { return stepRows.size(); }
                    });

            paramRows.removeIf(r -> "__PIECE__".equals(r[0]));
            UUID pieceId = UUID.randomUUID();
            // Insert piece & piece_op for first step of first product
            UUID firstStepId = (UUID) stepRows.getFirst()[0];
            jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status) VALUES (?, ?, ?, 1, 'SC-VOL/VolProd-0/001', 'IN_PRODUCTION')",
                    pieceId, scId, firstScProductId);
            jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (?, ?, ?, ?, 1, 'READY')",
                    firstPieceOpId, scId, pieceId, firstStepId);

            jdbc.batchUpdate(
                    "INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, unit, param_order) VALUES (?, ?, ?, ?, ?, ?, 'DYNAMIC', 'NUMERIC', 'mm', ?)",
                    new BatchPreparedStatementSetter() {
                        @Override public void setValues(PreparedStatement ps, int i) throws SQLException {
                            Object[] r = paramRows.get(i);
                            ps.setObject(1, r[0]);
                            ps.setObject(2, r[1]);
                            ps.setObject(3, r[2]);
                            ps.setObject(4, r[3]);
                            ps.setString(5, (String) r[4]);
                            ps.setString(6, (String) r[5]);
                            ps.setInt(7, (Integer) r[6]);
                        }
                        @Override public int getBatchSize() { return paramRows.size(); }
                    });

            jdbc.batchUpdate(
                    "INSERT INTO sc_product_dynamic_values (id, sc_id, sc_product_id, snapshot_step_id, step_parameter_id, min_value, target_value, max_value, updated_by) VALUES (?, ?, ?, ?, ?, 19.9500, 20.0000, 20.0500, ?)",
                    new BatchPreparedStatementSetter() {
                        @Override public void setValues(PreparedStatement ps, int i) throws SQLException {
                            Object[] r = dynRows.get(i);
                            ps.setObject(1, r[0]);
                            ps.setObject(2, r[1]);
                            ps.setObject(3, r[2]);
                            ps.setObject(4, r[3]);
                            ps.setObject(5, r[4]);
                            ps.setObject(6, AuditService.SYSTEM_ACTOR_ID);
                        }
                        @Override public int getBatchSize() { return dynRows.size(); }
                    });

            // Warmup once
            ProductTolerancesResponse warmupProd = service.getProductTolerances(scId, firstScProductId);
            assertEquals(18, warmupProd.steps().size());
            assertEquals(10, warmupProd.steps().getFirst().parameters().size());
            PieceOperationTolerancesResponse warmupPo = service.getPieceOperationTolerances(firstPieceOpId);
            assertEquals(10, warmupPo.parameters().size());

            long[] prodMs = new long[3];
            long[] poMs = new long[3];
            for (int i = 0; i < 3; i++) {
                long t0 = System.nanoTime();
                service.getProductTolerances(scId, firstScProductId);
                prodMs[i] = (System.nanoTime() - t0) / 1_000_000L;

                long t1 = System.nanoTime();
                service.getPieceOperationTolerances(firstPieceOpId);
                poMs[i] = (System.nanoTime() - t1) / 1_000_000L;
            }
            Arrays.sort(prodMs);
            Arrays.sort(poMs);
            System.out.println("VOLUME_BENCHMARK productTolerancesMs=" + Arrays.toString(prodMs)
                    + " p50=" + prodMs[1] + " max=" + prodMs[2]);
            System.out.println("VOLUME_BENCHMARK pieceOperationTolerancesMs=" + Arrays.toString(poMs)
                    + " p50=" + poMs[1] + " max=" + poMs[2]);

            assertTrue(prodMs[1] <= 200L, "Product tolerances p50 exceeded 200ms: " + prodMs[1]);
            assertTrue(poMs[1] <= 100L, "Piece-operation tolerances p50 exceeded 100ms: " + poMs[1]);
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
