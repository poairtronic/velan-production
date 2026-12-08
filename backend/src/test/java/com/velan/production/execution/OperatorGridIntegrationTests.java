package com.velan.production.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
import com.velan.production.shared.error.ServiceUnavailableException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.idempotency.IdempotencyProperties;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.storage.DisabledFileStorage;
import com.velan.production.shared.storage.FileService;
import com.velan.production.shared.storage.FileStoragePort;
import com.velan.production.shared.storage.InMemoryFileStorage;
import com.velan.production.shared.storage.LocalDiskFileStorage;
import com.velan.production.shared.storage.StorageProperties;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;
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

    @Test
    void wrongDataTypeOrInvalidOptionIsRejected() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p25_4_types", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
            Fixture f = seedFixture(jdbc, 1, 0);

            UUID selectParamId = UUID.randomUUID();
            jdbc.update(
                    "INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, options_json, expected_option_code, expected_option_label, param_order, is_optional) VALUES (?, ?, ?, ?, 'GRD', 'Grade', 'STATIC', 'SINGLE_SELECT', '[{\"code\":\"OK\",\"label\":\"OK\"}]'::jsonb, 'OK', 'OK', 5, FALSE)",
                    selectParamId,
                    jdbc.queryForObject("SELECT sc_id FROM daily_priority_entries WHERE id = ?", UUID.class, f.entryId),
                    jdbc.queryForObject("SELECT sc_product_id FROM daily_priority_entries WHERE id = ?", UUID.class, f.entryId),
                    jdbc.queryForObject("SELECT snapshot_step_id FROM daily_priority_entries WHERE id = ?", UUID.class, f.entryId));

            OperatorExecutionService service = createService(jdbc, tx);
            tx.executeWithoutResult(s -> service.open(
                    new OpenPieceOperationsRequest(f.entryId, f.poIds), "open-types", f.opActor));
            UUID poId = f.poIds.getFirst();

            assertThrows(ValidationException.class, () -> tx.executeWithoutResult(s -> service.saveGrid(
                    new SaveOperatorGridRequest(f.entryId, List.of(
                            new SaveOperatorGridRequest.RowInput(poId, 1L, List.of(
                                    new SaveOperatorGridRequest.CellInput(f.staticNumParamId, MAPPER.readTree("\"not-a-number\"")))))),
                    f.opActor)));

            assertThrows(ValidationException.class, () -> tx.executeWithoutResult(s -> service.saveGrid(
                    new SaveOperatorGridRequest(f.entryId, List.of(
                            new SaveOperatorGridRequest.RowInput(poId, 1L, List.of(
                                    new SaveOperatorGridRequest.CellInput(selectParamId, MAPPER.readTree("\"INVALID_CODE\"")))))),
                    f.opActor)));
        });
    }

    @Test
    void parallelSavesOnSameVersionExactlyOneWinsAndOtherGets409() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p25_4_parallel", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
            Fixture f = seedFixture(jdbc, 1, 0);

            OperatorExecutionService service = createService(jdbc, tx);
            tx.executeWithoutResult(s -> service.open(
                    new OpenPieceOperationsRequest(f.entryId, f.poIds), "open-parallel", f.opActor));
            UUID poId = f.poIds.getFirst();

            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch go = new CountDownLatch(1);
            try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
                Future<String> r1 = pool.submit(raceSave(ready, go, tx, service, f, poId, "50.0"));
                Future<String> r2 = pool.submit(raceSave(ready, go, tx, service, f, poId, "51.0"));
                go.countDown();
                String out1 = r1.get();
                String out2 = r2.get();
                assertTrue(("OK".equals(out1) && "409".equals(out2)) || ("409".equals(out1) && "OK".equals(out2)),
                        "Expected one OK and one 409, got: " + out1 + ", " + out2);
            }
            Long finalVersion = jdbc.queryForObject(
                    "SELECT version FROM piece_operations WHERE id = ?", Long.class, poId);
            assertEquals(2L, finalVersion);
        });
    }

    @Test
    void anotherOperatorCannotOpenOrSaveEntry() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p25_4_other_op", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
            Fixture f = seedFixture(jdbc, 1, 0);

            UUID otherOpId = seedUser(jdbc, "Other Op", "other_op_25_4", "OPERATOR");
            AuthenticatedUser otherOp = new AuthenticatedUser(otherOpId, "other_op_25_4", List.of("OPERATOR"), false);
            OperatorExecutionService service = createService(jdbc, tx);

            assertThrows(AccessDeniedException.class, () -> tx.executeWithoutResult(s -> service.open(
                    new OpenPieceOperationsRequest(f.entryId, f.poIds), "other-open", otherOp)));

            tx.executeWithoutResult(s -> service.open(
                    new OpenPieceOperationsRequest(f.entryId, f.poIds), "own-open", f.opActor));
            assertThrows(AccessDeniedException.class, () -> tx.executeWithoutResult(s -> service.saveGrid(
                    new SaveOperatorGridRequest(f.entryId, List.of(
                            new SaveOperatorGridRequest.RowInput(f.poIds.getFirst(), 1L, List.of(
                                    new SaveOperatorGridRequest.CellInput(f.staticNumParamId, MAPPER.readTree("50.0")))))),
                    otherOp)));
        });
    }

    @Test
    void signatureAndImageUploadWithLocalStorageAndDisabledStorageError(@TempDir Path tempDir) throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p25_4_storage", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
            Fixture f = seedFixture(jdbc, 1, 0);

            LocalDiskFileStorage localStorage = new LocalDiskFileStorage(tempDir);
            OperatorExecutionService localService = createServiceWithStorage(jdbc, tx, localStorage);
            tx.executeWithoutResult(s -> localService.open(
                    new OpenPieceOperationsRequest(f.entryId, f.poIds), "open-storage", f.opActor));

            UUID poId = f.poIds.getFirst();
            MockMultipartFile png = new MockMultipartFile(
                    "file", "sig.png", "image/png",
                    new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x01});
            OperatorValueFileUploadResponse upload = localService.uploadValueFile(
                    f.entryId, poId, f.sigParamId, 1L, png, f.opActor);
            assertNotNull(upload.fileId());
            assertEquals(2L, upload.version());

            String storageKey = jdbc.queryForObject(
                    "SELECT storage_key FROM files WHERE id = ?", String.class, upload.fileId());
            assertTrue(Files.exists(tempDir.resolve(storageKey)));

            OperatorExecutionService disabledService = createServiceWithStorage(jdbc, tx, new DisabledFileStorage());
            assertThrows(ServiceUnavailableException.class, () -> disabledService.uploadValueFile(
                    f.entryId, poId, f.sigParamId, 2L, png, f.opActor));
        });
    }

    private static Callable<String> raceSave(
            CountDownLatch ready,
            CountDownLatch go,
            TransactionTemplate tx,
            OperatorExecutionService service,
            Fixture f,
            UUID poId,
            String val) {
        return () -> {
            ready.countDown();
            go.await();
            try {
                tx.executeWithoutResult(s -> {
                    try {
                        service.saveGrid(
                                new SaveOperatorGridRequest(f.entryId, List.of(
                                        new SaveOperatorGridRequest.RowInput(poId, 1L, List.of(
                                                new SaveOperatorGridRequest.CellInput(
                                                        f.staticNumParamId, MAPPER.readTree(val)))))),
                                f.opActor);
                    } catch (RuntimeException e) {
                        throw e;
                    }
                });
                return "OK";
            } catch (ConflictException ex) {
                return "409";
            }
        };
    }

    private static OperatorExecutionService createService(JdbcTemplate jdbc, TransactionTemplate tx) {
        return createServiceWithStorage(jdbc, tx, new InMemoryFileStorage());
    }

    private static OperatorExecutionService createServiceWithStorage(
            JdbcTemplate jdbc, TransactionTemplate tx, FileStoragePort storage) {
        AuditService audit = AuditService.forJdbc(jdbc, MAPPER);
        IdempotencyService idem = new IdempotencyService(jdbc, new IdempotencyProperties(Duration.ofHours(24)));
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
        jdbc.update("INSERT INTO products (id, name, active) VALUES (?, 'Shaft 25.4', TRUE)", productId);

        UUID purchaseOrderId = UUID.randomUUID();
        jdbc.update("INSERT INTO purchase_orders (id, po_number, source, created_by) VALUES (?, 'PO-25-4', 'MANUAL', ?)",
                purchaseOrderId, pmId);

        UUID scId = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) VALUES (?, 'SC-25-4', ?, 'MANUAL', 'ACTIVE', ?)",
                scId, purchaseOrderId, pmId);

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
        UUID deptId = UUID.fromString("11111111-1111-4111-8111-111111111001");
        jdbc.update(
                "INSERT INTO users (id, name, login, password_hash, employee_id, department_id, active) VALUES (?, ?, ?, 'hash', ?, ?, TRUE)",
                userId, name, login, "EMP-" + login, deptId);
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
