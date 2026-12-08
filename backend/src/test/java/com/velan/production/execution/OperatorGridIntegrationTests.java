package com.velan.production.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.velan.production.execution.api.ApplyToAllRequest;
import com.velan.production.execution.api.OpenPieceOperationsRequest;
import com.velan.production.execution.api.OperatorGridResponse;
import com.velan.production.execution.api.OperatorValueFileUploadResponse;
import com.velan.production.execution.api.SaveOperatorGridRequest;
import com.velan.production.execution.api.SaveOperatorGridResponse;
import com.velan.production.execution.internal.application.OperatorExecutionService;
import com.velan.production.execution.internal.domain.ToleranceFlag;
import com.velan.production.execution.internal.infrastructure.JdbcOperatorExecutionRepository;
import com.velan.production.order.internal.application.TolerancesReadService;
import com.velan.production.order.internal.infrastructure.JdbcOrderRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.idempotency.IdempotencyProperties;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.storage.FileService;
import com.velan.production.shared.storage.InMemoryFileStorage;
import com.velan.production.shared.storage.StorageProperties;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Phase 25.4 DB integration tests (executed at 25.6 Neon gate with V032).
 */
@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class OperatorGridIntegrationTests {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    @Test
    void gridReadBulkSaveApplyToAllAndFileUpload() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p25_4_grid", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
            Fixture f = seedFixture(jdbc, 2, 0);

            OperatorExecutionService service = createService(jdbc, tx);

            // Open both pieces
            tx.executeWithoutResult(s -> service.open(
                    new OpenPieceOperationsRequest(f.entryId, f.poIds), "open-25-4", f.opActor));

            // Read grid
            OperatorGridResponse grid = service.getGrid(f.entryId, f.opActor);
            assertEquals(2, grid.rows().size());
            assertEquals(4, grid.parameters().size());

            UUID po1 = f.poIds.get(0);
            UUID po2 = f.poIds.get(1);

            // Save piece 1: static mismatch + dynamic out-of-range + optional text
            SaveOperatorGridResponse save1 = tx.execute(s -> service.saveGrid(
                    new SaveOperatorGridRequest(f.entryId, List.of(
                            new SaveOperatorGridRequest.RowInput(po1, 1L, List.of(
                                    new SaveOperatorGridRequest.CellInput(f.staticNumParamId, MAPPER.readTree("55.0")),
                                    new SaveOperatorGridRequest.CellInput(f.dynNumParamId, MAPPER.readTree("25.0")),
                                    new SaveOperatorGridRequest.CellInput(f.textParamId, MAPPER.readTree("\"ok\"")))))),
                    f.opActor));
            assertNotNull(save1);
            assertEquals(1, save1.savedRowCount());
            assertEquals(3, save1.savedCellCount());
            assertEquals(2L, save1.rows().getFirst().version());
            assertEquals(ToleranceFlag.STATIC_MISMATCH, save1.rows().getFirst().cells().get(0).toleranceFlag());
            assertEquals(ToleranceFlag.OUT_OF_TOLERANCE, save1.rows().getFirst().cells().get(1).toleranceFlag());

            // Stale version returns 409 and saves nothing
            assertThrows(ConflictException.class, () -> tx.executeWithoutResult(s -> service.saveGrid(
                    new SaveOperatorGridRequest(f.entryId, List.of(
                            new SaveOperatorGridRequest.RowInput(po1, 1L, List.of(
                                    new SaveOperatorGridRequest.CellInput(f.staticNumParamId, MAPPER.readTree("50.0")))))),
                    f.opActor)));

            // Upload signature on piece 1 (version 2 -> 3)
            MockMultipartFile png = new MockMultipartFile(
                    "file", "sig.png", "image/png",
                    new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x01});
            OperatorValueFileUploadResponse uploadResp = service.uploadValueFile(
                    f.entryId, po1, f.sigParamId, 2L, png, f.opActor);
            assertEquals(3L, uploadResp.version());

            // Apply-to-all from po1 to po2 (skips SIGNATURE, copies NUMERIC/TEXT)
            SaveOperatorGridResponse applyResp = tx.execute(s -> service.applyToAll(
                    new ApplyToAllRequest(f.entryId, po1, List.of(
                            new ApplyToAllRequest.TargetRowRef(po2, 1L)), false),
                    f.opActor));
            assertNotNull(applyResp);
            assertEquals(1, applyResp.savedRowCount());
            assertEquals(3, applyResp.savedCellCount());

            OperatorGridResponse afterApply = service.getGrid(f.entryId, f.opActor);
            OperatorGridResponse.GridRow row2 = afterApply.rows().stream()
                    .filter(r -> r.pieceOperationId().equals(po2))
                    .findFirst().orElseThrow();
            assertEquals(2L, row2.version());
            assertNull(row2.cells().stream()
                    .filter(c -> c.stepParameterId().equals(f.sigParamId))
                    .findFirst().orElseThrow().valFileId());

            Integer auditCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM audit_logs WHERE entity_type = 'OPERATOR_VALUES_GRID'",
                    Integer.class);
            assertEquals(3, auditCount);
        });
    }

    @Test
    void bulkSave150By15Scale() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p25_4_scale", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
            Fixture f = seedFixture(jdbc, 150, 15);

            OperatorExecutionService service = createService(jdbc, tx);
            tx.executeWithoutResult(s -> service.open(
                    new OpenPieceOperationsRequest(f.entryId, f.poIds), "open-scale-150", f.opActor));

            List<SaveOperatorGridRequest.RowInput> rows = new ArrayList<>(150);
            for (UUID poId : f.poIds) {
                List<SaveOperatorGridRequest.CellInput> cells = new ArrayList<>(15);
                for (UUID paramId : f.extraDynamicParamIds) {
                    cells.add(new SaveOperatorGridRequest.CellInput(paramId, MAPPER.readTree("15.0")));
                }
                rows.add(new SaveOperatorGridRequest.RowInput(poId, 1L, cells));
            }

            SaveOperatorGridResponse resp = tx.execute(s -> service.saveGrid(
                    new SaveOperatorGridRequest(f.entryId, rows), f.opActor));
            assertNotNull(resp);
            assertEquals(150, resp.savedRowCount());
            assertEquals(2250, resp.savedCellCount());

            Integer stored = jdbc.queryForObject("SELECT COUNT(*) FROM operator_values", Integer.class);
            assertEquals(2250, stored);
        });
    }

    private static OperatorExecutionService createService(JdbcTemplate jdbc, TransactionTemplate tx) {
        AuditService audit = AuditService.forJdbc(jdbc, MAPPER);
        IdempotencyService idem = new IdempotencyService(jdbc, new IdempotencyProperties(Duration.ofHours(24)));
        InMemoryFileStorage storage = new InMemoryFileStorage();
        FileService fileService = FileService.forJdbc(storage, providerOf(jdbc));
        StorageProperties props = new StorageProperties(
                "memory", 1024L * 1024L, Duration.ofMinutes(5), 20,
                new StorageProperties.LocalConfig("./.data/test"), null);
        TolerancesReadService tolerances = new TolerancesReadService(new JdbcOrderRepository(providerOf(jdbc)));
        return new OperatorExecutionService(
                new JdbcOperatorExecutionRepository(providerOf(jdbc)),
                idem, audit, MAPPER, Clock.systemUTC(),
                tolerances, storage, fileService, props, tx);
    }

    private static Fixture seedFixture(JdbcTemplate jdbc, int pieceCount, int extraDynCount) {
        UUID pmId = seedUser(jdbc, "PM 25.4", "pm_25_4", "PM");
        UUID op1Id = seedUser(jdbc, "Op 25.4", "op_25_4", "OPERATOR");

        UUID secId = UUID.randomUUID();
        jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, 'SEC25-4', 'Grid Section')", secId);
        jdbc.update("INSERT INTO user_sections (id, user_id, section_id) VALUES (?, ?, ?)",
                UUID.randomUUID(), op1Id, secId);

        UUID opId = UUID.randomUUID();
        jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, 'OP25-4', 'Grind', ?, 'IN_HOUSE')",
                opId, secId);

        UUID productId = UUID.randomUUID();
        jdbc.update("INSERT INTO products (id, code, name) VALUES (?, 'PROD25-4', 'Shaft 25.4')", productId);

        UUID scId = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_headers (id, sc_number, status, intake_source, created_by) VALUES (?, 'SC-25-4', 'ACTIVE', 'MANUAL', ?)",
                scId, pmId);

        UUID scProductId = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, ?)",
                scProductId, scId, productId, pieceCount);

        jdbc.update(
                "INSERT INTO sc_product_material (id, sc_product_id, sc_id, status, source, issued_at, override_by, override_reason) VALUES (?, ?, ?, 'ISSUED', 'MANUAL', NOW(), ?, 'Issued for grid test')",
                UUID.randomUUID(), scProductId, scId, pmId);

        UUID stepId = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id) VALUES (?, ?, ?, 10, 'OPERATION', ?)",
                stepId, scId, scProductId, opId);

        UUID staticNumId = UUID.randomUUID();
        UUID dynNumId = UUID.randomUUID();
        UUID textId = UUID.randomUUID();
        UUID sigId = UUID.randomUUID();
        List<UUID> extraDynIds = new ArrayList<>();

        if (extraDynCount > 0) {
            for (int i = 0; i < extraDynCount; i++) {
                UUID pid = UUID.randomUUID();
                extraDynIds.add(pid);
                jdbc.update(
                        "INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, param_order, is_optional) VALUES (?, ?, ?, ?, ?, ?, 'DYNAMIC', 'NUMERIC', ?, FALSE)",
                        pid, scId, scProductId, stepId, "D" + i, "Dyn " + i, i + 1);
                jdbc.update(
                        "INSERT INTO sc_product_dynamic_values (id, sc_id, sc_product_id, snapshot_step_id, step_parameter_id, min_value, max_value, target_value, updated_by) VALUES (?, ?, ?, ?, ?, 10.0, 20.0, 15.0, ?)",
                        UUID.randomUUID(), scId, scProductId, stepId, pid, pmId);
            }
        } else {
            jdbc.update(
                    "INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, expected_numeric, param_order, is_optional) VALUES (?, ?, ?, ?, 'LEN', 'Length', 'STATIC', 'NUMERIC', 50.0, 1, FALSE)",
                    staticNumId, scId, scProductId, stepId);
            jdbc.update(
                    "INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, param_order, is_optional) VALUES (?, ?, ?, ?, 'OD', 'Outer Dia', 'DYNAMIC', 'NUMERIC', 2, FALSE)",
                    dynNumId, scId, scProductId, stepId);
            jdbc.update(
                    "INSERT INTO sc_product_dynamic_values (id, sc_id, sc_product_id, snapshot_step_id, step_parameter_id, min_value, max_value, target_value, updated_by) VALUES (?, ?, ?, ?, ?, 19.95, 20.05, 20.00, ?)",
                    UUID.randomUUID(), scId, scProductId, stepId, dynNumId, pmId);
            jdbc.update(
                    "INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, param_order, is_optional) VALUES (?, ?, ?, ?, 'REM', 'Remark', 'STATIC', 'TEXT', 3, TRUE)",
                    textId, scId, scProductId, stepId);
            jdbc.update(
                    "INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, param_order, is_optional) VALUES (?, ?, ?, ?, 'SIG', 'Signature', 'STATIC', 'SIGNATURE', 4, FALSE)",
                    sigId, scId, scProductId, stepId);
        }

        List<UUID> poIds = new ArrayList<>(pieceCount);
        for (int i = 1; i <= pieceCount; i++) {
            UUID pieceId = UUID.randomUUID();
            jdbc.update(
                    "INSERT INTO pieces (id, sc_id, sc_product_id, serial_number, serial_no, status) VALUES (?, ?, ?, ?, ?, 'IN_PRODUCTION')",
                    pieceId, scId, scProductId, "SC-25-4/Shaft/" + String.format("%03d", i), i);
            UUID poId = UUID.randomUUID();
            jdbc.update(
                    "INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (?, ?, ?, ?, 1, 'READY')",
                    poId, scId, pieceId, stepId);
            poIds.add(poId);
        }

        UUID entryId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO daily_priority_entries (id, sc_id, sc_product_id, snapshot_step_id, operation_id, operator_id, priority_date, priority_rank, status, created_by) VALUES (?, ?, ?, ?, ?, ?, ?, 1, 'ACTIVE', ?)",
                entryId, scId, scProductId, stepId, opId, op1Id, java.sql.Date.valueOf(LocalDate.now()), pmId);

        return new Fixture(
                entryId, poIds, staticNumId, dynNumId, textId, sigId, extraDynIds,
                new AuthenticatedUser(op1Id, "op_25_4", List.of("OPERATOR"), false));
    }

    private static UUID seedUser(JdbcTemplate jdbc, String name, String login, String role) {
        UUID userId = UUID.randomUUID();
        jdbc.update("INSERT INTO users (id, login, display_name, password_hash, active) VALUES (?, ?, ?, 'hash', TRUE)",
                userId, login, name);
        UUID roleId = jdbc.queryForObject("SELECT id FROM roles WHERE name = ?", UUID.class, role);
        jdbc.update("INSERT INTO user_roles (id, user_id, role_id) VALUES (?, ?, ?)",
                UUID.randomUUID(), userId, roleId);
        return userId;
    }

    private static <T> ObjectProvider<T> providerOf(T instance) {
        return new ObjectProvider<>() {
            @Override public T getObject() { return instance; }
            @Override public T getIfAvailable() { return instance; }
            @Override public T getIfUnique() { return instance; }
        };
    }

    private record Fixture(
            UUID entryId,
            List<UUID> poIds,
            UUID staticNumParamId,
            UUID dynNumParamId,
            UUID textParamId,
            UUID sigParamId,
            List<UUID> extraDynamicParamIds,
            AuthenticatedUser opActor) {
    }
}
