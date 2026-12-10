package com.velan.production.quality;

import com.velan.production.execution.api.DailyPriorityEntryCompletionPort;
import com.velan.production.execution.internal.application.DailyPriorityEntryCompletionService;
import com.velan.production.execution.internal.application.WorklistService;
import com.velan.production.execution.internal.infrastructure.JdbcOperatorExecutionRepository;
import com.velan.production.execution.internal.infrastructure.JdbcWorklistRepository;
import com.velan.production.order.api.StepTolerancesReadPort;
import com.velan.production.quality.api.OpenQcPieceOperationsRequest;
import com.velan.production.quality.api.ReleaseQcPieceOperationsRequest;
import com.velan.production.quality.api.ReviewQcPieceOperationsRequest;
import com.velan.production.quality.api.SaveQcGridRequest;
import com.velan.production.quality.api.SubmitQcPieceOperationsRequest;
import com.velan.production.quality.internal.application.QcClaimReleaseService;
import com.velan.production.quality.internal.application.QcExecutionService;
import com.velan.production.quality.internal.application.VendorReturnQcService;
import com.velan.production.quality.internal.infrastructure.JdbcQcExecutionRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.idempotency.IdempotencyProperties;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionRepository;
import com.velan.production.shared.security.PermissionService;
import com.velan.production.shared.security.SectionScopeResolver;
import com.velan.production.shared.storage.FileService;
import com.velan.production.shared.storage.InMemoryFileStorage;
import com.velan.production.shared.storage.StorageProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

@Tag("volume")
@EnabledIfEnvironmentVariable(named = "RUN_PHASE27_VOLUME", matches = "true")
@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class QcPhase27VolumeIntegrationTests {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final UUID DEPT_ID = UUID.fromString("11111111-1111-4111-8111-111111111001");

    private static <T> ObjectProvider<T> providerOf(T instance) {
        return new ObjectProvider<>() {
            @Override public T getObject() { return instance; }
            @Override public T getObject(Object... args) { return instance; }
            @Override public T getIfAvailable() { return instance; }
            @Override public T getIfUnique() { return instance; }
        };
    }

    @Test
    void volume150x15_vendorFlow_markReturned_release_and_worklistWith200kBackgroundOps() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p27_volume", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));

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
            PermissionService permService = new PermissionService(permRepo);
            SectionScopeResolver scopeResolver = new SectionScopeResolver(permRepo);
            AuditService auditService = AuditService.forJdbc(jdbc, MAPPER);
            IdempotencyService idempotencyService = new IdempotencyService(jdbc, new IdempotencyProperties(Duration.ofHours(24)));
            InMemoryFileStorage mem = new InMemoryFileStorage();
            StorageProperties props = new StorageProperties("memory", 1024L * 1024L, Duration.ofMinutes(5), 20, null, null);
            FileService fileService = FileService.forJdbc(mem, providerOf(jdbc));
            DailyPriorityEntryCompletionPort dpPort = new DailyPriorityEntryCompletionService(
                    new JdbcOperatorExecutionRepository(providerOf(jdbc)));
            StepTolerancesReadPort tolerancesPort = scProductId -> List.of();

            JdbcQcExecutionRepository qcRepo = new JdbcQcExecutionRepository(providerOf(jdbc));
            QcExecutionService qcService = new QcExecutionService(
                    qcRepo, scopeResolver, idempotencyService, auditService, MAPPER, Clock.systemUTC(),
                    tolerancesPort, mem, fileService, props, tx, dpPort);
            QcClaimReleaseService releaseService = new QcClaimReleaseService(
                    qcRepo, scopeResolver, permService, idempotencyService, auditService, MAPPER, Clock.systemUTC());
            VendorReturnQcService vendorReturnService = new VendorReturnQcService(qcRepo, auditService);
            WorklistService worklistService = new WorklistService(new JdbcWorklistRepository(providerOf(jdbc)), scopeResolver);

            UUID sectionId = UUID.randomUUID();
            jdbc.update("INSERT INTO sections (id, code, name, active) VALUES (?, ?, 'Volume Section', TRUE)",
                    sectionId, "SEC-" + sectionId.toString().substring(0, 6));

            UUID qcUserId = UUID.randomUUID();
            UUID qcRoleId = jdbc.queryForObject("SELECT id FROM roles WHERE name = 'QC'", UUID.class);
            jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id, active) VALUES (?, 'Vol QC', ?, 'hash', ?, ?, TRUE)",
                    qcUserId, "vol_qc_" + qcUserId.toString().substring(0, 6), "EMP-VOL-" + qcUserId.toString().substring(0, 6), DEPT_ID);
            jdbc.update("INSERT INTO user_roles (id, user_id, role_id) VALUES (?, ?, ?)", UUID.randomUUID(), qcUserId, qcRoleId);
            jdbc.update("INSERT INTO user_sections (id, user_id, section_id) VALUES (?, ?, ?)", UUID.randomUUID(), qcUserId, sectionId);
            AuthenticatedUser qc = new AuthenticatedUser(qcUserId, "vol_qc", List.of("QC"), true);

            UUID productId = UUID.randomUUID();
            jdbc.update("INSERT INTO products (id, name, active) VALUES (?, ?, TRUE)", productId, "Vol Product " + productId.toString().substring(0, 6));
            UUID opVendorId = UUID.randomUUID();
            jdbc.update("INSERT INTO operations (id, code, name, kind, section_id, active) VALUES (?, ?, 'Vendor Coat', 'VENDOR', ?, TRUE)",
                    opVendorId, "OPV-" + opVendorId.toString().substring(0, 5), sectionId);
            UUID vendorId = UUID.randomUUID();
            jdbc.update("INSERT INTO vendors (id, code, name, active) VALUES (?, ?, 'Vol Vendor', TRUE)",
                    vendorId, "VND-" + vendorId.toString().substring(0, 5));

            UUID scId = UUID.randomUUID();
            UUID scProductId = UUID.randomUUID();
            UUID stepId = UUID.randomUUID();
            jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, ?, 'MANUAL', 'ACTIVE', ?)",
                    scId, "SC-VOL-" + scId.toString().substring(0, 6), qcUserId);
            jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 150)", scProductId, scId, productId);
            jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id) VALUES (?, ?, ?, 1, 'OPERATION', ?)",
                    stepId, scId, scProductId, opVendorId);
            jdbc.update("INSERT INTO daily_priority_entries (id, priority_date, sc_id, sc_product_id, snapshot_step_id, operation_id, operator_id, priority_rank, target_quantity, status, created_by) VALUES (?, ?, ?, ?, ?, ?, ?, 1, 150, 'ACTIVE', ?)",
                    UUID.randomUUID(), LocalDate.now(), scId, scProductId, stepId, opVendorId, qcUserId, qcUserId);

            List<UUID> paramIds = new ArrayList<>(15);
            for (int p = 1; p <= 15; p++) {
                UUID pid = UUID.randomUUID();
                jdbc.update("""
                        INSERT INTO sc_product_step_parameters
                          (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, param_order, is_optional)
                        VALUES (?, ?, ?, ?, ?, ?, 'DYNAMIC', 'NUMERIC', ?, FALSE)
                        """, pid, scId, scProductId, stepId, "P" + p, "Param " + p, p);
                jdbc.update("""
                        INSERT INTO sc_product_dynamic_values
                          (id, sc_id, sc_product_id, snapshot_step_id, step_parameter_id, min_value, max_value, target_value, updated_by)
                        VALUES (?, ?, ?, ?, ?, 9.5, 10.5, 10.0, ?)
                        """, UUID.randomUUID(), scId, scProductId, stepId, pid, qcUserId);
                paramIds.add(pid);
            }

            UUID trackerId = UUID.randomUUID();
            jdbc.update("INSERT INTO vendor_dc_trackers (id, sc_id, vendor_id, dc_number, quantity_sent, status) VALUES (?, ?, ?, 'DC-VOL-150', 150, 'RECEIVED')",
                    trackerId, scId, vendorId);

            List<UUID> opIds = new ArrayList<>(150);
            for (int i = 1; i <= 150; i++) {
                UUID pieceId = UUID.randomUUID();
                UUID opId = UUID.randomUUID();
                jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status) VALUES (?, ?, ?, ?, ?, 'IN_PRODUCTION')",
                        pieceId, scId, scProductId, i, "SN-VOL-" + i);
                jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, status, attempt_no, vendor_dc_tracker_id) VALUES (?, ?, ?, ?, 'PENDING', 1, ?)",
                        opId, scId, pieceId, stepId, trackerId);
                opIds.add(opId);
            }

            // 200k background piece_operations for worklist/summary volume
            jdbc.update("""
                    INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, status, attempt_no)
                    SELECT gen_random_uuid(), p.sc_id, p.id, ?, 'PASSED', g + 1
                    FROM pieces p, generate_series(1, 1334) g
                    WHERE p.sc_id = '%s'
                    LIMIT 200000
                    """.formatted(scId), stepId);
            jdbc.execute("ANALYZE");

            long tMark0 = System.nanoTime();
            vendorReturnService.markReturned(opIds, "RM_VOL", qcUserId, Instant.now());
            long markMs = (System.nanoTime() - tMark0) / 1_000_000;

            long tOpen0 = System.nanoTime();
            qcService.open(new OpenQcPieceOperationsRequest(scProductId, stepId, opIds), "vol-open", qc);
            long openMs = (System.nanoTime() - tOpen0) / 1_000_000;

            List<SaveQcGridRequest.RowInput> rows = new ArrayList<>(150);
            List<SubmitQcPieceOperationsRequest.SubmitRowRef> refs = new ArrayList<>(150);
            for (UUID opId : opIds) {
                List<SaveQcGridRequest.CellInput> cells = new ArrayList<>(15);
                for (UUID pid : paramIds) {
                    cells.add(new SaveQcGridRequest.CellInput(pid, MAPPER.valueToTree(10.0)));
                }
                rows.add(new SaveQcGridRequest.RowInput(opId, 2L, cells));
                refs.add(new SubmitQcPieceOperationsRequest.SubmitRowRef(opId, 3L));
            }

            long tSave0 = System.nanoTime();
            qcService.saveGrid(new SaveQcGridRequest(scProductId, stepId, rows), qc);
            long saveMs = (System.nanoTime() - tSave0) / 1_000_000;

            long tRev0 = System.nanoTime();
            qcService.review(new ReviewQcPieceOperationsRequest(scProductId, stepId, opIds), qc);
            long revMs = (System.nanoTime() - tRev0) / 1_000_000;

            long tSub0 = System.nanoTime();
            qcService.submit(new SubmitQcPieceOperationsRequest(scProductId, stepId, refs), "vol-sub", qc);
            long subMs = (System.nanoTime() - tSub0) / 1_000_000;

            long tWl0 = System.nanoTime();
            worklistService.qcWorklist(null, null, null, null, null, 0, 50, qc);
            long wlMs = (System.nanoTime() - tWl0) / 1_000_000;

            long tSum0 = System.nanoTime();
            worklistService.qcSummary(null, qc);
            long sumMs = (System.nanoTime() - tSum0) / 1_000_000;

            // Release 150
            List<UUID> relOps = new ArrayList<>(150);
            for (int i = 151; i <= 300; i++) {
                UUID pid = UUID.randomUUID();
                UUID opId = UUID.randomUUID();
                jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status) VALUES (?, ?, ?, ?, ?, 'IN_PRODUCTION')",
                        pid, scId, scProductId, i, "SN-VOL-" + i);
                jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, status, attempt_no) VALUES (?, ?, ?, ?, 'PENDING', 1)",
                        opId, scId, pid, stepId);
                relOps.add(opId);
            }
            qcService.open(new OpenQcPieceOperationsRequest(scProductId, stepId, relOps), "vol-rel-open", qc);
            long tRel0 = System.nanoTime();
            releaseService.release(new ReleaseQcPieceOperationsRequest(scProductId, stepId, relOps, "Volume release 150"), "vol-rel", qc);
            long relMs = (System.nanoTime() - tRel0) / 1_000_000;

            System.out.println("PERF_P27 markReturnedMs=" + markMs + " openMs=" + openMs + " saveMs=" + saveMs
                    + " reviewMs=" + revMs + " submitMs=" + subMs + " releaseMs=" + relMs
                    + " worklistMs=" + wlMs + " summaryMs=" + sumMs);
        });
    }
}
