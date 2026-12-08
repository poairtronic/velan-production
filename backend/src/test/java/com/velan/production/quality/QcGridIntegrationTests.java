package com.velan.production.quality;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velan.production.execution.api.QcWorklistResponse;
import com.velan.production.execution.api.QcWorklistSummaryResponse;
import com.velan.production.execution.internal.application.WorklistService;
import com.velan.production.execution.internal.infrastructure.JdbcWorklistRepository;
import com.velan.production.order.api.StepTolerancesReadPort;
import com.velan.production.order.api.ToleranceParameterResponse;
import com.velan.production.quality.api.ApplyToAllQcRequest;
import com.velan.production.quality.api.OpenQcPieceOperationsRequest;
import com.velan.production.quality.api.OpenQcPieceOperationsResponse;
import com.velan.production.quality.api.QcGridResponse;
import com.velan.production.quality.api.QcValueFileUploadResponse;
import com.velan.production.quality.api.SaveQcGridRequest;
import com.velan.production.quality.api.SaveQcGridResponse;
import com.velan.production.quality.internal.application.QcExecutionService;
import com.velan.production.quality.internal.infrastructure.JdbcQcExecutionRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ServiceUnavailableException;
import com.velan.production.shared.idempotency.IdempotencyProperties;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionRepository;
import com.velan.production.shared.security.SectionScopeResolver;
import com.velan.production.shared.storage.DisabledFileStorage;
import com.velan.production.shared.storage.FileService;
import com.velan.production.shared.storage.FileStoragePort;
import com.velan.production.shared.storage.LocalDiskFileStorage;
import com.velan.production.shared.storage.StorageProperties;
import com.velan.production.shared.tolerance.domain.ToleranceFlag;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Phase 26.4 DB integration tests for Q26-19 worklist/open, QC grid read/save, apply-to-all,
 * file upload, section scoping, and optimistic locking.
 * Executed at the Phase 26.6 isolated Neon DB gate (V001-V033); skipped when DB tests are disabled.
 */
class QcGridIntegrationTests {

    private static final UUID DEPT_ID = UUID.fromString("11111111-1111-4111-8111-111111111001");

    @Test
    void q26_19KindQcWorklistSummaryOpenAndGrid() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p26_kind_qc", (conn, schema) -> {
            Fixture f = setupFixture(cfg, schema, "QC", "READY", new DisabledFileStorage());

            QcWorklistResponse wl = f.worklistService.qcWorklist(null, null, null, f.qc1Actor);
            assertEquals(2L, wl.totalElements());
            assertEquals("READY", wl.items().getFirst().operationStatus());

            QcWorklistSummaryResponse summary = f.worklistService.qcSummary(null, f.qc1Actor);
            assertEquals(1, summary.items().size());
            assertEquals(2L, summary.items().getFirst().qcPendingCount());

            OpenQcPieceOperationsResponse opened = f.tx.execute(s -> f.qcService.open(
                    new OpenQcPieceOperationsRequest(f.scProductId, f.stepId, List.of(f.po1Id)),
                    "open-kind-qc",
                    f.qc1Actor));
            assertNotNull(opened);
            assertEquals(1, opened.openedCount());
            assertEquals("QC_IN_PROGRESS", opened.items().getFirst().status());

            QcGridResponse grid = f.qcService.getGrid(f.scProductId, f.stepId, f.qc1Actor);
            assertEquals(1, grid.rows().size());
            assertNull(grid.rows().getFirst().cells().getFirst().operatorValue());
        });
    }

    @Test
    void gridReadBulkSaveApplyToAllFileUploadAndDisabledStorageError() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        Path localDir = Files.createTempDirectory("velan-p26-qc-files-");
        try {
            LocalDiskFileStorage localStorage = new LocalDiskFileStorage(localDir);

            DatabaseTestSupport.withMigratedSchema(cfg, "velan_p26_grid_db", (conn, schema) -> {
                Fixture f = setupFixture(cfg, schema, "IN_HOUSE", "QC_PENDING", localStorage);

                // Seed submitted operator values on po1 (flagged out of tolerance)
                f.jdbc.update(
                        "INSERT INTO operator_values (id, sc_id, piece_id, piece_operation_id, snapshot_step_id, step_parameter_id, status, val_numeric, judged_min, judged_max, judged_target, result, submitted_by, submitted_at) VALUES (?, ?, ?, ?, ?, ?, 'SUBMITTED', 22.0, 19.95, 20.05, 20.00, 'FAIL', ?, NOW())",
                        UUID.randomUUID(), f.scId, f.piece1Id, f.po1Id, f.stepId, f.paramDynId, f.opId);

                f.tx.executeWithoutResult(s -> f.qcService.open(
                        new OpenQcPieceOperationsRequest(f.scProductId, f.stepId, List.of(f.po1Id, f.po2Id)),
                        "open-grid-db",
                        f.qc1Actor));

                // Save QC values on po1 (in tolerance despite operator FAIL)
                SaveQcGridResponse saved = f.tx.execute(s -> f.qcService.saveGrid(
                        new SaveQcGridRequest(f.scProductId, f.stepId, List.of(
                                new SaveQcGridRequest.RowInput(f.po1Id, 1L, List.of(
                                        new SaveQcGridRequest.CellInput(f.paramDynId, f.mapper.readTree("20.00")),
                                        new SaveQcGridRequest.CellInput(f.paramTextId, f.mapper.readTree("\"verified\"")))))),
                        f.qc1Actor));
                assertNotNull(saved);
                assertEquals(2, saved.savedCellCount());
                assertEquals("PASS", saved.rows().getFirst().cells().getFirst().result());

                // Read grid -> shows operator FAIL read-only next to QC PASS
                QcGridResponse grid = f.qcService.getGrid(f.scProductId, f.stepId, f.qc1Actor);
                assertEquals(2, grid.rows().size());
                QcGridResponse.GridCell dynCell = grid.rows().getFirst().cells().stream()
                        .filter(c -> c.stepParameterId().equals(f.paramDynId))
                        .findFirst().orElseThrow();
                assertNotNull(dynCell.operatorValue());
                assertEquals(ToleranceFlag.OUT_OF_TOLERANCE, dynCell.operatorValue().toleranceFlag());
                assertNotNull(dynCell.qcValue());
                assertEquals("PASS", dynCell.qcValue().result());

                // Upload PNG signature on po1
                byte[] pngBytes = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x01};
                QcValueFileUploadResponse uploadResp = f.qcService.uploadValueFile(
                        f.scProductId, f.stepId, f.po1Id, f.paramSigId, 2L,
                        new MockMultipartFile("file", "qc-sig.png", "image/png", pngBytes), f.qc1Actor);
                assertNotNull(uploadResp.fileId());
                assertEquals(3L, uploadResp.version());

                // Apply-to-all from po1 to po2 copies NUMERIC/TEXT only, skips SIGNATURE
                SaveQcGridResponse applied = f.tx.execute(s -> f.qcService.applyToAll(
                        new ApplyToAllQcRequest(f.scProductId, f.stepId, f.po1Id, List.of(
                                new ApplyToAllQcRequest.TargetRowRef(f.po2Id, 1L)), false),
                        f.qc1Actor));
                assertNotNull(applied);
                assertEquals(1, applied.savedRowCount());
                assertEquals(2, applied.savedCellCount());

                // Other QC user with no claimed pieces sees empty grid & cannot save
                assertTrue(f.qcService.getGrid(f.scProductId, f.stepId, f.qc2Actor).rows().isEmpty());
                assertThrows(AccessDeniedException.class, () -> f.tx.execute(s -> f.qcService.saveGrid(
                        new SaveQcGridRequest(f.scProductId, f.stepId, List.of(
                                new SaveQcGridRequest.RowInput(f.po1Id, 3L, List.of(
                                        new SaveQcGridRequest.CellInput(f.paramDynId, f.mapper.readTree("20.0")))))),
                        f.qc2Actor)));

                // Disabled storage fails with 503 ServiceUnavailableException
                QcExecutionService disabledSvc = new QcExecutionService(
                        new JdbcQcExecutionRepository(providerOf(f.jdbc)), f.scopeResolver, f.idem, f.audit,
                        f.mapper, Clock.systemUTC(), f.tolerancesPort, new DisabledFileStorage(),
                        FileService.forJdbc(new DisabledFileStorage(), providerOf(f.jdbc)),
                        new StorageProperties("disabled", 1024L * 1024L, Duration.ofMinutes(5), 20, null, null),
                        f.tx);
                assertThrows(ServiceUnavailableException.class, () -> disabledSvc.uploadValueFile(
                        f.scProductId, f.stepId, f.po1Id, f.paramSigId, 3L,
                        new MockMultipartFile("file", "qc-sig.png", "image/png", pngBytes), f.qc1Actor));
            });
        } finally {
            localDir.toFile().delete();
        }
    }

    @Test
    void parallelSavesOnSameVersion_exactlyOneWinsAndOtherGets409() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p26_grid_race", (conn, schema) -> {
            Fixture f = setupFixture(cfg, schema, "IN_HOUSE", "QC_PENDING", new DisabledFileStorage());
            f.tx.executeWithoutResult(s -> f.qcService.open(
                    new OpenQcPieceOperationsRequest(f.scProductId, f.stepId, List.of(f.po1Id)),
                    "open-race",
                    f.qc1Actor));

            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch go = new CountDownLatch(1);
            try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
                Future<Object> f1 = pool.submit(() -> {
                    ready.countDown();
                    go.await(10, TimeUnit.SECONDS);
                    try {
                        return f.tx.execute(s -> f.qcService.saveGrid(
                                new SaveQcGridRequest(f.scProductId, f.stepId, List.of(
                                        new SaveQcGridRequest.RowInput(f.po1Id, 1L, List.of(
                                                new SaveQcGridRequest.CellInput(f.paramDynId, f.mapper.readTree("20.00")))))),
                                f.qc1Actor));
                    } catch (Exception ex) {
                        return ex;
                    }
                });
                Future<Object> f2 = pool.submit(() -> {
                    ready.countDown();
                    go.await(10, TimeUnit.SECONDS);
                    try {
                        return f.tx.execute(s -> f.qcService.saveGrid(
                                new SaveQcGridRequest(f.scProductId, f.stepId, List.of(
                                        new SaveQcGridRequest.RowInput(f.po1Id, 1L, List.of(
                                                new SaveQcGridRequest.CellInput(f.paramDynId, f.mapper.readTree("20.01")))))),
                                f.qc1Actor));
                    } catch (Exception ex) {
                        return ex;
                    }
                });

                assertTrue(ready.await(10, TimeUnit.SECONDS));
                go.countDown();

                Object o1 = f1.get(30, TimeUnit.SECONDS);
                Object o2 = f2.get(30, TimeUnit.SECONDS);

                int wins = (o1 instanceof SaveQcGridResponse ? 1 : 0) + (o2 instanceof SaveQcGridResponse ? 1 : 0);
                int conflicts = (o1 instanceof ConflictException ? 1 : 0) + (o2 instanceof ConflictException ? 1 : 0);
                assertEquals(1, wins);
                assertEquals(1, conflicts);
            }
        });
    }

    private static Fixture setupFixture(
            DatabaseTestSupport.DbConfig cfg,
            String schema,
            String opKind,
            String initialStatus,
            FileStoragePort storage) {
        DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        JsonMapper mapper = JsonMapper.builder().build();
        AuditService audit = AuditService.forJdbc(jdbc, mapper);
        IdempotencyService idem = new IdempotencyService(jdbc, new IdempotencyProperties(Duration.ofHours(24)));

        PermissionRepository permRepo = new PermissionRepository() {
            @Override public boolean isUserActive(UUID userId) { return true; }
            @Override public Set<String> findRolePermissions(UUID userId) {
                return new HashSet<>(jdbc.queryForList(
                        "SELECT rp.permission FROM user_roles ur JOIN role_permissions rp ON rp.role_id = ur.role_id WHERE ur.user_id = ?",
                        String.class, userId));
            }
            @Override public Map<String, String> findUserOverrides(UUID userId) { return Map.of(); }
            @Override public Set<UUID> findUserSections(UUID userId) {
                return new HashSet<>(jdbc.queryForList(
                        "SELECT section_id FROM user_sections WHERE user_id = ?", UUID.class, userId));
            }
        };
        SectionScopeResolver scopeResolver = new SectionScopeResolver(permRepo);

        UUID pmId = seedUser(jdbc, "PM Grid", "pm_g_" + UUID.randomUUID().toString().substring(0, 8), "PM");
        UUID opId = seedUser(jdbc, "Op Grid", "op_g_" + UUID.randomUUID().toString().substring(0, 8), "OPERATOR");
        UUID qc1Id = seedUser(jdbc, "QC1 Grid", "qc1_g_" + UUID.randomUUID().toString().substring(0, 8), "QC");
        UUID qc2Id = seedUser(jdbc, "QC2 Grid", "qc2_g_" + UUID.randomUUID().toString().substring(0, 8), "QC");

        UUID secId = UUID.randomUUID();
        jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, ?, 'Grid Sec')",
                secId, "SG-" + secId.toString().substring(0, 6));
        jdbc.update("INSERT INTO user_sections (id, user_id, section_id) VALUES (?, ?, ?)", UUID.randomUUID(), qc1Id, secId);
        jdbc.update("INSERT INTO user_sections (id, user_id, section_id) VALUES (?, ?, ?)", UUID.randomUUID(), qc2Id, secId);

        UUID operationId = UUID.randomUUID();
        jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, ?, 'QC Op', ?, ?)",
                operationId, "OPG-" + operationId.toString().substring(0, 6), secId, opKind);

        UUID prodId = UUID.randomUUID();
        jdbc.update("INSERT INTO products (id, name) VALUES (?, ?)", prodId, "ProdG-" + prodId);
        UUID scId = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, ?, 'MANUAL', 'ACTIVE', ?)",
                scId, "SCG-" + scId.toString().substring(0, 8), pmId);
        UUID scProductId = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 2)",
                scProductId, scId, prodId);
        UUID stepId = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id) VALUES (?, ?, ?, 10, 'OPERATION', ?)",
                stepId, scId, scProductId, operationId);

        UUID paramDynId = UUID.randomUUID();
        UUID paramTextId = UUID.randomUUID();
        UUID paramSigId = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, is_optional, param_order) VALUES (?, ?, ?, ?, 'OD', 'Outer Dia', 'DYNAMIC', 'NUMERIC', FALSE, 1)",
                paramDynId, scId, scProductId, stepId);
        jdbc.update("INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, is_optional, param_order) VALUES (?, ?, ?, ?, 'REM', 'Remark', 'STATIC', 'TEXT', TRUE, 2)",
                paramTextId, scId, scProductId, stepId);
        jdbc.update("INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, is_optional, param_order) VALUES (?, ?, ?, ?, 'SIG', 'Signature', 'STATIC', 'SIGNATURE', FALSE, 3)",
                paramSigId, scId, scProductId, stepId);
        jdbc.update("INSERT INTO sc_product_dynamic_values (id, sc_id, sc_product_id, snapshot_step_id, step_parameter_id, min_value, max_value, target_value, updated_by) VALUES (?, ?, ?, ?, ?, 19.95, 20.05, 20.00, ?)",
                UUID.randomUUID(), scId, scProductId, stepId, paramDynId, pmId);

        UUID piece1Id = UUID.randomUUID();
        UUID piece2Id = UUID.randomUUID();
        jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status) VALUES (?, ?, ?, 1, ?, 'IN_PRODUCTION')",
                piece1Id, scId, scProductId, "SNG-1-" + piece1Id.toString().substring(0, 6));
        jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status) VALUES (?, ?, ?, 2, ?, 'IN_PRODUCTION')",
                piece2Id, scId, scProductId, "SNG-2-" + piece2Id.toString().substring(0, 6));
        UUID po1Id = UUID.randomUUID();
        UUID po2Id = UUID.randomUUID();
        jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (?, ?, ?, ?, 1, ?)",
                po1Id, scId, piece1Id, stepId, initialStatus);
        jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (?, ?, ?, ?, 1, ?)",
                po2Id, scId, piece2Id, stepId, initialStatus);

        StepTolerancesReadPort tolerancesPort = id -> List.of(
                new ToleranceParameterResponse(paramDynId, "OD", "Outer Dia", "NUMERIC", "mm", "DYNAMIC", 1,
                        null, null, null, null, null, null,
                        new BigDecimal("19.9500"), new BigDecimal("20.0000"), new BigDecimal("20.0500"), false, false),
                new ToleranceParameterResponse(paramTextId, "REM", "Remark", "TEXT", null, "STATIC", 2,
                        null, null, null, null, null, null, null, null, null, false, true),
                new ToleranceParameterResponse(paramSigId, "SIG", "Signature", "SIGNATURE", null, "STATIC", 3,
                        null, null, null, null, null, null, null, null, null, false, false));

        StorageProperties props = new StorageProperties(
                "local", 1024L * 1024L, Duration.ofMinutes(5), 20, null, null);
        QcExecutionService qcService = new QcExecutionService(
                new JdbcQcExecutionRepository(providerOf(jdbc)),
                scopeResolver, idem, audit, mapper, Clock.systemUTC(),
                tolerancesPort, storage, FileService.forJdbc(storage, providerOf(jdbc)), props, tx);
        WorklistService worklistService = new WorklistService(
                new JdbcWorklistRepository(providerOf(jdbc)), scopeResolver);

        return new Fixture(
                jdbc, tx, mapper, audit, idem, scopeResolver, tolerancesPort, qcService, worklistService,
                scId, scProductId, stepId, paramDynId, paramTextId, paramSigId,
                piece1Id, po1Id, po2Id, opId,
                new AuthenticatedUser(qc1Id, "qc1", List.of("QC"), false),
                new AuthenticatedUser(qc2Id, "qc2", List.of("QC"), false));
    }

    private static UUID seedUser(JdbcTemplate jdbc, String name, String login, String role) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) VALUES (?, ?, ?, 'hash', ?, ?)",
                id, name, login, "EMP-" + id.toString().substring(0, 8), DEPT_ID);
        UUID roleId = jdbc.queryForObject("SELECT id FROM roles WHERE name = ?", UUID.class, role);
        assertNotNull(roleId);
        jdbc.update("INSERT INTO user_roles (id, user_id, role_id) VALUES (?, ?, ?)", UUID.randomUUID(), id, roleId);
        return id;
    }

    private static <T> ObjectProvider<T> providerOf(T instance) {
        return new ObjectProvider<>() {
            @Override public T getObject() { return instance; }
            @Override public T getIfAvailable() { return instance; }
            @Override public T getIfUnique() { return instance; }
        };
    }

    private record Fixture(
            JdbcTemplate jdbc,
            TransactionTemplate tx,
            JsonMapper mapper,
            AuditService audit,
            IdempotencyService idem,
            SectionScopeResolver scopeResolver,
            StepTolerancesReadPort tolerancesPort,
            QcExecutionService qcService,
            WorklistService worklistService,
            UUID scId,
            UUID scProductId,
            UUID stepId,
            UUID paramDynId,
            UUID paramTextId,
            UUID paramSigId,
            UUID piece1Id,
            UUID po1Id,
            UUID po2Id,
            UUID opId,
            AuthenticatedUser qc1Actor,
            AuthenticatedUser qc2Actor) {
    }
}
