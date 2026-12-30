package com.velan.production.execution.traceability;

import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;

class PieceTraceabilityDbTests {

    private static final UUID SYSTEM_USER_ID = UUID.fromString("00000000-0000-0000-0000-000000000000");
    private static final UUID SYSTEM_DEPT_ID = UUID.fromString("11111111-1111-4111-8111-111111111001");

    @Test
    void fullTraceReturnsAllAttemptsSideBySideValuesExceptionsUpcomingAndExports() throws Exception {
        DatabaseTestSupport.DbConfig cfg = DatabaseTestSupport.requireDatabaseUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_trace_e2e", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            NamedParameterJdbcTemplate jdbc = new NamedParameterJdbcTemplate(ds);
            JdbcPieceTraceabilityRepository repo = new JdbcPieceTraceabilityRepository(jdbc);
            PieceTraceabilityService service = new PieceTraceabilityService(repo);
            PieceTraceabilityExportService exporter = new PieceTraceabilityExportService();

            // Seed master data
            UUID sectionId = insertSection(conn, "SEC-TRC", "Trace Section");
            UUID opUser = insertUser(conn, "op_trc", "Operator Ravi");
            UUID qcUser = insertUser(conn, "qc_trc", "QC Priya");
            UUID pmUser = insertUser(conn, "pm_trc", "PM Arun");
            UUID machineId = insertMachine(conn, "CNC-01", "VMC Alpha", sectionId);

            UUID op1 = insertOperation(conn, "OP10", "Turning", sectionId, "IN_HOUSE");
            UUID op2 = insertOperation(conn, "OP20", "Grinding", sectionId, "IN_HOUSE");
            UUID opExtra = insertOperation(conn, "OP_EX", "Deburring", sectionId, "IN_HOUSE");
            UUID productId = insertProduct(conn, "JIG FEET");
            UUID poId = insertPo(conn, "PO-TRC-1");
            UUID scId = insertSc(conn, "SC-TRC-1", poId, "ACTIVE");
            UUID scProductId = insertScProduct(conn, scId, productId, 2);

            UUID step1 = insertStep(conn, scId, scProductId, 1, "OPERATION", op1, false, null);
            UUID step2 = insertStep(conn, scId, scProductId, 2, "OPERATION", op2, false, null);
            UUID param1 = insertStepParam(conn, scId, scProductId, step1, "DIA", "Outer Dia", "DYNAMIC", "NUMERIC", "mm", 1);
            insertDynamicVal(conn, scId, scProductId, step1, param1, new BigDecimal("9.90"), new BigDecimal("10.10"), new BigDecimal("10.00"));

            UUID piece1 = insertPiece(conn, scId, scProductId, 1, "JIG FEET - 1", "IN_PRODUCTION", false);
            UUID piece2 = insertPiece(conn, scId, scProductId, 2, "JIG FEET - 2", "ON_HOLD_QC_FAILED", false);
            // Piece-scoped ad-hoc step on piece 1 only
            UUID adhocStep = insertStep(conn, scId, scProductId, 3, "OPERATION", opExtra, true, piece1);

            // Piece 1: Step 1 PASSED with Operator + QC values; Step 2 UPCOMING; Step 3 AD-HOC UPCOMING
            UUID p1op1 = insertPieceOp(conn, scId, piece1, step1, machineId, 1, "PASSED", opUser);
            insertOperatorVal(conn, scId, piece1, p1op1, step1, param1, new BigDecimal("10.02"),
                    new BigDecimal("9.90"), new BigDecimal("10.10"), new BigDecimal("10.00"), "PASS", opUser);
            UUID p1qc = insertQcInspection(conn, scId, piece1, p1op1, qcUser, "PASSED", "Looks good");
            insertMeasurementVal(conn, scId, p1qc, piece1, p1op1, step1, param1, new BigDecimal("10.01"),
                    new BigDecimal("9.90"), new BigDecimal("10.10"), new BigDecimal("10.00"), "PASS", qcUser);
            insertPieceEvent(conn, scId, piece1, p1op1, "OP_PASSED", "QC_IN_PROGRESS", "PASSED", qcUser, "Passed check");

            // Piece 2: Step 1 attempt 1 SUPERSEDED (OOT + FAIL + exception + PM disposition), attempt 2 OPENED
            UUID p2op1 = insertPieceOp(conn, scId, piece2, step1, machineId, 1, "SUPERSEDED", opUser);
            insertOperatorVal(conn, scId, piece2, p2op1, step1, param1, new BigDecimal("10.45"),
                    new BigDecimal("9.90"), new BigDecimal("10.10"), new BigDecimal("10.00"), "PASS", opUser);
            UUID p2qc = insertQcInspection(conn, scId, piece2, p2op1, qcUser, "FAILED", "Oversize OD");
            insertMeasurementVal(conn, scId, p2qc, piece2, p2op1, step1, param1, new BigDecimal("10.42"),
                    new BigDecimal("9.90"), new BigDecimal("10.10"), new BigDecimal("10.00"), "FAIL", qcUser);
            UUID excId = insertQcException(conn, scId, piece2, p2op1, "DIMENSION_OUT", "OD exceeded 10.10", "EXECUTED", qcUser);
            insertPmDisposition(conn, scId, excId, piece2, p2op1, "RETURN_TO_EARLIER_OPERATION", "Re-turn OD", pmUser);
            insertPieceOp(conn, scId, piece2, step1, machineId, 2, "OPENED", opUser);

            // Assert SC list & detail
            var scPage = service.listSizeCards("SC-TRC-1", "ALL", "ALL", 0, 10);
            assertThat(scPage.items()).hasSize(1);
            assertThat(scPage.items().getFirst().pieceCount()).isEqualTo(2);

            var scDetail = service.getScDetail(scId);
            assertThat(scDetail.products()).hasSize(1);
            assertThat(scDetail.products().getFirst().pieceCount()).isEqualTo(2);

            // Assert piece list flags
            var allPieces = service.listPieces(scProductId, null, null, false);
            assertThat(allPieces).hasSize(2);
            var p1Sum = allPieces.stream().filter(p -> p.pieceId().equals(piece1)).findFirst().orElseThrow();
            var p2Sum = allPieces.stream().filter(p -> p.pieceId().equals(piece2)).findFirst().orElseThrow();
            assertThat(p1Sum.hasExtraOrAdhoc()).isTrue();
            assertThat(p1Sum.hasFail()).isFalse();
            assertThat(p2Sum.hasFail()).isTrue();
            assertThat(p2Sum.hasOot()).isTrue();
            assertThat(p2Sum.hasException()).isTrue();
            assertThat(p2Sum.hasRework()).isTrue();

            var issuesOnly = service.listPieces(scProductId, null, null, true);
            assertThat(issuesOnly).hasSize(2);

            // Assert piece 1 full trace
            var p1Trace = service.getPieceTrace(piece1);
            assertThat(p1Trace.steps()).hasSize(3); // step1 + step2 (UPCOMING) + adhocStep (UPCOMING)
            assertThat(p1Trace.steps().get(0).operatorName()).isEqualTo("Operator Ravi");
            assertThat(p1Trace.steps().get(0).qcInspectorName()).isEqualTo("QC Priya");
            assertThat(p1Trace.steps().get(0).machineName()).isEqualTo("VMC Alpha");
            assertThat(p1Trace.steps().get(0).parameters().getFirst().operatorValue()).isEqualTo("10.02 mm");
            assertThat(p1Trace.steps().get(0).parameters().getFirst().qcValue()).isEqualTo("10.01 mm");
            assertThat(p1Trace.steps().get(1).isUpcoming()).isTrue();
            assertThat(p1Trace.steps().get(2).snapshotStepId()).isEqualTo(adhocStep);
            assertThat(p1Trace.steps().get(2).isPieceScopedAdhoc()).isTrue();
            assertThat(p1Trace.events()).hasSize(1);

            // Assert piece 2 full trace (both attempts, OOT, exception + disposition, adhoc NOT leaked to piece 2)
            var p2Trace = service.getPieceTrace(piece2);
            assertThat(p2Trace.steps()).hasSize(3); // step1 attempt 1, step1 attempt 2, step2 UPCOMING
            assertThat(p2Trace.steps().get(0).status()).isEqualTo("SUPERSEDED");
            assertThat(p2Trace.steps().get(0).parameters().getFirst().operatorOot()).isTrue();
            assertThat(p2Trace.steps().get(0).exceptions()).hasSize(1);
            assertThat(p2Trace.steps().get(0).exceptions().getFirst().dispositions()).hasSize(1);
            assertThat(p2Trace.steps().get(1).attemptNo()).isEqualTo(2);
            assertThat(p2Trace.steps().get(1).status()).isEqualTo("OPENED");
            assertThat(p2Trace.steps().get(2).isUpcoming()).isTrue();

            // Assert all 3 export scopes produce valid CSV / XLSX / PDF
            var scBundle = service.buildScExport(scId);
            String csv = new String(exporter.exportCsv(scBundle), StandardCharsets.UTF_8);
            assertThat(csv).contains("JIG FEET - 1", "JIG FEET - 2", "10.02 mm", "10.45 mm", "UPCOMING", "SUPERSEDED");
            assertThat(exporter.exportExcel(scBundle).length).isGreaterThan(1000);
            byte[] pdf = exporter.exportPdf(scBundle);
            assertThat(new String(pdf, 0, 5, StandardCharsets.US_ASCII)).isEqualTo("%PDF-");
        });
    }

    private static UUID insertSection(Connection conn, String code, String name) throws Exception {
        UUID id = UUID.randomUUID();
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO sections (id, code, name, active) VALUES (?, ?, ?, TRUE)")) {
            ps.setObject(1, id);
            ps.setString(2, code);
            ps.setString(3, name);
            ps.executeUpdate();
        }
        return id;
    }

    private static UUID insertUser(Connection conn, String login, String name) throws Exception {
        UUID id = UUID.randomUUID();
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO users (id, name, login, password_hash, employee_id, department_id, active) VALUES (?, ?, ?, 'x', ?, ?, TRUE)")) {
            ps.setObject(1, id);
            ps.setString(2, name);
            ps.setString(3, login);
            ps.setString(4, "EMP-" + login);
            ps.setObject(5, SYSTEM_DEPT_ID);
            ps.executeUpdate();
        }
        return id;
    }

    private static UUID insertMachine(Connection conn, String code, String name, UUID sectionId) throws Exception {
        UUID id = UUID.randomUUID();
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO machines (id, code, name, section_id, active) VALUES (?, ?, ?, ?, TRUE)")) {
            ps.setObject(1, id);
            ps.setString(2, code);
            ps.setString(3, name);
            ps.setObject(4, sectionId);
            ps.executeUpdate();
        }
        return id;
    }

    private static UUID insertOperation(Connection conn, String code, String name, UUID sectionId, String kind) throws Exception {
        UUID id = UUID.randomUUID();
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO operations (id, code, name, section_id, kind, active) VALUES (?, ?, ?, ?, ?, TRUE)")) {
            ps.setObject(1, id);
            ps.setString(2, code);
            ps.setString(3, name);
            ps.setObject(4, sectionId);
            ps.setString(5, kind);
            ps.executeUpdate();
        }
        return id;
    }

    private static UUID insertProduct(Connection conn, String name) throws Exception {
        UUID id = UUID.randomUUID();
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO products (id, name, active) VALUES (?, ?, TRUE)")) {
            ps.setObject(1, id);
            ps.setString(2, name);
            ps.executeUpdate();
        }
        return id;
    }

    private static UUID insertPo(Connection conn, String poNumber) throws Exception {
        UUID id = UUID.randomUUID();
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO purchase_orders (id, po_number, source, created_by) VALUES (?, ?, 'MANUAL', ?)")) {
            ps.setObject(1, id);
            ps.setString(2, poNumber);
            ps.setObject(3, SYSTEM_USER_ID);
            ps.executeUpdate();
        }
        return id;
    }

    private static UUID insertSc(Connection conn, String scNumber, UUID poId, String status) throws Exception {
        UUID id = UUID.randomUUID();
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) VALUES (?, ?, ?, 'MANUAL', ?, ?)")) {
            ps.setObject(1, id);
            ps.setString(2, scNumber);
            ps.setObject(3, poId);
            ps.setString(4, status);
            ps.setObject(5, SYSTEM_USER_ID);
            ps.executeUpdate();
        }
        return id;
    }

    private static UUID insertScProduct(Connection conn, UUID scId, UUID productId, int qty) throws Exception {
        UUID id = UUID.randomUUID();
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, ?)")) {
            ps.setObject(1, id);
            ps.setObject(2, scId);
            ps.setObject(3, productId);
            ps.setInt(4, qty);
            ps.executeUpdate();
        }
        return id;
    }

    private static UUID insertStep(Connection conn, UUID scId, UUID scProductId, int order, String nodeType, UUID opId, boolean extra, UUID scopedPieceId) throws Exception {
        UUID id = UUID.randomUUID();
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id, is_extra_process, scoped_piece_id) VALUES (?, ?, ?, ?, ?, ?, ?, ?)")) {
            ps.setObject(1, id);
            ps.setObject(2, scId);
            ps.setObject(3, scProductId);
            ps.setInt(4, order);
            ps.setString(5, nodeType);
            ps.setObject(6, opId);
            ps.setBoolean(7, extra);
            ps.setObject(8, scopedPieceId);
            ps.executeUpdate();
        }
        return id;
    }

    private static UUID insertStepParam(Connection conn, UUID scId, UUID scProductId, UUID stepId, String code, String name, String kind, String dataType, String unit, int order) throws Exception {
        UUID id = UUID.randomUUID();
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, unit, param_order) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
            ps.setObject(1, id);
            ps.setObject(2, scId);
            ps.setObject(3, scProductId);
            ps.setObject(4, stepId);
            ps.setString(5, code);
            ps.setString(6, name);
            ps.setString(7, kind);
            ps.setString(8, dataType);
            ps.setString(9, unit);
            ps.setInt(10, order);
            ps.executeUpdate();
        }
        return id;
    }

    private static void insertDynamicVal(Connection conn, UUID scId, UUID scProductId, UUID stepId, UUID paramId, BigDecimal min, BigDecimal max, BigDecimal target) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO sc_product_dynamic_values (id, sc_id, sc_product_id, snapshot_step_id, step_parameter_id, min_value, max_value, target_value, updated_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
            ps.setObject(1, UUID.randomUUID());
            ps.setObject(2, scId);
            ps.setObject(3, scProductId);
            ps.setObject(4, stepId);
            ps.setObject(5, paramId);
            ps.setBigDecimal(6, min);
            ps.setBigDecimal(7, max);
            ps.setBigDecimal(8, target);
            ps.setObject(9, SYSTEM_USER_ID);
            ps.executeUpdate();
        }
    }

    private static UUID insertPiece(Connection conn, UUID scId, UUID scProductId, int serialNo, String serial, String status, boolean isRepl) throws Exception {
        UUID id = UUID.randomUUID();
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status, is_replacement) VALUES (?, ?, ?, ?, ?, ?, ?)")) {
            ps.setObject(1, id);
            ps.setObject(2, scId);
            ps.setObject(3, scProductId);
            ps.setInt(4, serialNo);
            ps.setString(5, serial);
            ps.setString(6, status);
            ps.setBoolean(7, isRepl);
            ps.executeUpdate();
        }
        return id;
    }

    private static UUID insertPieceOp(Connection conn, UUID scId, UUID pieceId, UUID stepId, UUID machineId, int attemptNo, String status, UUID actor) throws Exception {
        UUID id = UUID.randomUUID();
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, machine_id, attempt_no, status, started_by, completed_by, started_at, completed_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, NOW(), NOW())")) {
            ps.setObject(1, id);
            ps.setObject(2, scId);
            ps.setObject(3, pieceId);
            ps.setObject(4, stepId);
            ps.setObject(5, machineId);
            ps.setInt(6, attemptNo);
            ps.setString(7, status);
            ps.setObject(8, actor);
            ps.setObject(9, actor);
            ps.executeUpdate();
        }
        return id;
    }

    private static void insertOperatorVal(Connection conn, UUID scId, UUID pieceId, UUID opId, UUID stepId, UUID paramId,
                                          BigDecimal val, BigDecimal min, BigDecimal max, BigDecimal target, String result, UUID by) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO operator_values (id, sc_id, piece_id, piece_operation_id, snapshot_step_id, step_parameter_id, status, val_numeric, judged_min, judged_max, judged_target, result, submitted_by, submitted_at) VALUES (?, ?, ?, ?, ?, ?, 'SUBMITTED', ?, ?, ?, ?, ?, ?, NOW())")) {
            ps.setObject(1, UUID.randomUUID());
            ps.setObject(2, scId);
            ps.setObject(3, pieceId);
            ps.setObject(4, opId);
            ps.setObject(5, stepId);
            ps.setObject(6, paramId);
            ps.setBigDecimal(7, val);
            ps.setBigDecimal(8, min);
            ps.setBigDecimal(9, max);
            ps.setBigDecimal(10, target);
            ps.setString(11, result);
            ps.setObject(12, by);
            ps.executeUpdate();
        }
    }

    private static UUID insertQcInspection(Connection conn, UUID scId, UUID pieceId, UUID opId, UUID inspector, String decision, String notes) throws Exception {
        UUID id = UUID.randomUUID();
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO qc_inspections (id, sc_id, piece_id, piece_operation_id, inspector_id, decision, notes, inspected_at) VALUES (?, ?, ?, ?, ?, ?, ?, NOW())")) {
            ps.setObject(1, id);
            ps.setObject(2, scId);
            ps.setObject(3, pieceId);
            ps.setObject(4, opId);
            ps.setObject(5, inspector);
            ps.setString(6, decision);
            ps.setString(7, notes);
            ps.executeUpdate();
        }
        return id;
    }

    private static void insertMeasurementVal(Connection conn, UUID scId, UUID inspId, UUID pieceId, UUID opId, UUID stepId, UUID paramId,
                                             BigDecimal val, BigDecimal min, BigDecimal max, BigDecimal target, String result, UUID by) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO measurement_values (id, sc_id, qc_inspection_id, piece_id, piece_operation_id, snapshot_step_id, step_parameter_id, val_numeric, judged_min, judged_max, judged_target, result, recorded_by, recorded_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, NOW())")) {
            ps.setObject(1, UUID.randomUUID());
            ps.setObject(2, scId);
            ps.setObject(3, inspId);
            ps.setObject(4, pieceId);
            ps.setObject(5, opId);
            ps.setObject(6, stepId);
            ps.setObject(7, paramId);
            ps.setBigDecimal(8, val);
            ps.setBigDecimal(9, min);
            ps.setBigDecimal(10, max);
            ps.setBigDecimal(11, target);
            ps.setString(12, result);
            ps.setObject(13, by);
            ps.executeUpdate();
        }
    }

    private static UUID insertQcException(Connection conn, UUID scId, UUID pieceId, UUID opId, String type, String reason, String status, UUID raisedBy) throws Exception {
        UUID id = UUID.randomUUID();
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO qc_exceptions (id, sc_id, piece_id, piece_operation_id, exception_type, reason, status, ecr_status, raised_by, raised_at) VALUES (?, ?, ?, ?, ?, ?, ?, 'PENDING', ?, NOW())")) {
            ps.setObject(1, id);
            ps.setObject(2, scId);
            ps.setObject(3, pieceId);
            ps.setObject(4, opId);
            ps.setString(5, type);
            ps.setString(6, reason);
            ps.setString(7, status);
            ps.setObject(8, raisedBy);
            ps.executeUpdate();
        }
        return id;
    }

    private static void insertPmDisposition(Connection conn, UUID scId, UUID excId, UUID pieceId, UUID opId, String disp, String reason, UUID decidedBy) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO pm_dispositions (id, sc_id, qc_exception_id, piece_id, piece_operation_id, disposition, reason, decided_by, decided_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, NOW())")) {
            ps.setObject(1, UUID.randomUUID());
            ps.setObject(2, scId);
            ps.setObject(3, excId);
            ps.setObject(4, pieceId);
            ps.setObject(5, opId);
            ps.setString(6, disp);
            ps.setString(7, reason);
            ps.setObject(8, decidedBy);
            ps.executeUpdate();
        }
    }

    private static void insertPieceEvent(Connection conn, UUID scId, UUID pieceId, UUID opId, String eventType, String from, String to, UUID actor, String note) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO piece_events (id, sc_id, piece_id, piece_operation_id, event_type, from_status, to_status, actor_id, occurred_at, note) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
            ps.setObject(1, UUID.randomUUID());
            ps.setObject(2, scId);
            ps.setObject(3, pieceId);
            ps.setObject(4, opId);
            ps.setString(5, eventType);
            ps.setString(6, from);
            ps.setString(7, to);
            ps.setObject(8, actor);
            ps.setObject(9, java.sql.Timestamp.from(Instant.now()));
            ps.setString(10, note);
            ps.executeUpdate();
        }
    }
}
