package com.velan.production.quality.internal.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.velan.production.execution.internal.domain.OperatorExecutionRepository;
import com.velan.production.execution.internal.infrastructure.JdbcOperatorExecutionRepository;
import com.velan.production.shared.storage.StorageKeyBuilder;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;

class QcFoundationTests {

    private static final Path MIGRATIONS_DIR = Path.of("src/main/resources/db/migration");

    @Test
    void markValuesSubmittedUsesPieceOperationIdFilter() throws Exception {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<JdbcTemplate> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(jdbcTemplate);

        JdbcOperatorExecutionRepository repository = new JdbcOperatorExecutionRepository(provider);

        UUID op1 = UUID.randomUUID();
        UUID op2 = UUID.randomUUID();
        UUID p1 = UUID.randomUUID();
        UUID p2 = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-08T15:00:00Z");

        List<OperatorExecutionRepository.SubmittedValueUpdate> updates = List.of(
                new OperatorExecutionRepository.SubmittedValueUpdate(
                        op1, p1, new BigDecimal("9.9"), new BigDecimal("10.1"), new BigDecimal("10.0"), "PASS"),
                new OperatorExecutionRepository.SubmittedValueUpdate(
                        op1, p2, null, null, new BigDecimal("5.0"), "PASS"),
                new OperatorExecutionRepository.SubmittedValueUpdate(
                        op2, p1, new BigDecimal("9.9"), new BigDecimal("10.1"), new BigDecimal("10.0"), "FAIL"));

        ArgumentCaptor<PreparedStatementCreator> pscCaptor = ArgumentCaptor.forClass(PreparedStatementCreator.class);
        when(jdbcTemplate.update(pscCaptor.capture())).thenReturn(3);

        int count = repository.markValuesSubmitted(updates, actorId, now);
        assertEquals(3, count);

        Connection conn = mock(Connection.class);
        PreparedStatement ps = mock(PreparedStatement.class);
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        when(conn.prepareStatement(sqlCaptor.capture())).thenReturn(ps);

        List<Object[]> capturedArrays = new ArrayList<>();
        when(conn.createArrayOf(anyString(), any(Object[].class))).thenAnswer(inv -> {
            Object[] arr = inv.getArgument(1);
            capturedArrays.add(arr);
            return mock(Array.class);
        });

        pscCaptor.getValue().createPreparedStatement(conn);

        String sql = sqlCaptor.getValue();
        assertTrue(sql.contains("piece_operation_id = ANY(?)"),
                "Expected SQL to filter by piece_operation_id = ANY(?), got:\n" + sql);

        // Parameter 9 is the distinct pieceOperationId array bound to piece_operation_id = ANY(?)
        ArgumentCaptor<Integer> idxCaptor = ArgumentCaptor.forClass(Integer.class);
        ArgumentCaptor<Array> arrCaptor = ArgumentCaptor.forClass(Array.class);
        org.mockito.Mockito.verify(ps, org.mockito.Mockito.atLeast(7)).setArray(idxCaptor.capture(), arrCaptor.capture());
        assertTrue(idxCaptor.getAllValues().contains(9), "Expected parameter 9 array binding for ANY(?)");

        Object[] boundFilterIds = capturedArrays.getLast();
        assertEquals(List.of(op1, op2), Arrays.asList(boundFilterIds));
    }

    @Test
    void migrationV033TouchesOnlyAllowedObjects() throws Exception {
        Path v033 = MIGRATIONS_DIR.resolve("V033__qc_execution_foundation.sql");
        assertTrue(Files.isRegularFile(v033), "V033__qc_execution_foundation.sql must exist");

        String sql = Files.readString(v033);
        String upper = sql.toUpperCase();

        assertFalse(upper.contains("CREATE TABLE"), "V033 must not create any new table");
        assertFalse(upper.contains("PURGE_SC"), "V033 must not modify purge_sc");
        assertFalse(upper.contains("QC_EXCEPTIONS"), "V033 must not touch qc_exceptions");
        assertFalse(upper.contains("ROLE_PERMISSIONS"), "V033 must not add permissions");
        assertFalse(upper.contains("INSERT INTO"), "V033 must not insert seed data");

        long migrationCount;
        try (Stream<Path> files = Files.list(MIGRATIONS_DIR)) {
            migrationCount = files.filter(p -> p.getFileName().toString().matches("V\\d+__.*\\.sql")).count();
        }
        assertEquals(33L, migrationCount, "Expected V001..V033 migrations");
    }

    @Test
    void migrationV033MirrorsOperatorValuesConstraints() throws Exception {
        String sql = Files.readString(MIGRATIONS_DIR.resolve("V033__qc_execution_foundation.sql"));

        for (String expectedToken : List.of(
                "qc_started_at",
                "qc_started_by",
                "qc_decided_at",
                "qc_decided_by",
                "idx_piece_operations_qc_started_by",
                "idx_piece_operations_qc_decided_by",
                "chk_meas_status",
                "chk_meas_value_count",
                "chk_meas_submitted_complete",
                "uq_measurement_values_op_param",
                "trg_measurement_values_immutable",
                "measurement_values_immutable_guard",
                "velan.purge_active",
                "uq_qc_inspections_active_op",
                "idx_operator_values_draft_op_id",
                "idx_measurement_values_draft_op_id")) {
            assertTrue(sql.contains(expectedToken), "Missing expected token in V033: " + expectedToken);
        }
    }

    @Test
    void qcEnumsMatchDatabaseCheckValues() throws Exception {
        String v008 = Files.readString(MIGRATIONS_DIR.resolve("V008__create_quality_tables.sql"));
        String v017 = Files.readString(MIGRATIONS_DIR.resolve("V017__align_statuses_with_phase2.sql"));
        String v033 = Files.readString(MIGRATIONS_DIR.resolve("V033__qc_execution_foundation.sql"));

        Set<String> decisionDbValues = extractInValues(v017, "chk_qc_inspections_decision\\s+CHECK\\s*\\(decision IN \\(([^)]+)\\)");
        Set<String> decisionEnumValues = Arrays.stream(QcInspectionDecision.values())
                .map(Enum::name)
                .collect(Collectors.toSet());
        assertEquals(decisionDbValues, decisionEnumValues);

        Set<String> resultDbValues = extractInValues(v008, "result\\s+VARCHAR\\(16\\)\\s+NOT NULL\\s+CHECK\\s*\\(result IN \\(([^)]+)\\)");
        Set<String> resultEnumValues = Arrays.stream(MeasurementResult.values())
                .map(Enum::name)
                .collect(Collectors.toSet());
        assertEquals(resultDbValues, resultEnumValues);

        Set<String> statusDbValues = extractInValues(v033, "chk_meas_status\\s+CHECK\\s*\\(status IN \\(([^)]+)\\)");
        Set<String> statusEnumValues = Arrays.stream(QcValueStatus.values())
                .map(Enum::name)
                .collect(Collectors.toSet());
        assertEquals(statusDbValues, statusEnumValues);

        assertEquals(
                Set.of("PASSED", "FAILED", "INCOMPLETE"),
                Arrays.stream(QcSubmissionOutcome.values()).map(Enum::name).collect(Collectors.toSet()));
    }

    @Test
    void storageKeyForQcValueFileIsPrefixedAndSafe() {
        UUID scId = UUID.randomUUID();
        UUID poId = UUID.randomUUID();

        String k1 = StorageKeyBuilder.forQcValueFile(scId, poId, "PNG");
        String k2 = StorageKeyBuilder.forQcValueFile(scId, poId, ".jpg");

        String expectedPrefix = "sc/" + scId + "/piece-operations/" + poId + "/qc-values/";
        assertTrue(k1.startsWith(expectedPrefix), "Expected prefix " + expectedPrefix + ", got " + k1);
        assertTrue(k1.endsWith(".png"));
        assertTrue(k2.startsWith(expectedPrefix));
        assertTrue(k2.endsWith(".jpg"));
        assertNotEquals(k1, k2);
        assertFalse(k1.contains(".."));

        assertThrows(IllegalArgumentException.class, () -> StorageKeyBuilder.forQcValueFile(null, poId, "png"));
        assertThrows(IllegalArgumentException.class, () -> StorageKeyBuilder.forQcValueFile(scId, null, "png"));
        assertThrows(IllegalArgumentException.class, () -> StorageKeyBuilder.forQcValueFile(scId, poId, " "));
        assertThrows(IllegalArgumentException.class, () -> StorageKeyBuilder.forQcValueFile(scId, poId, "../png"));
    }

    private static Set<String> extractInValues(String sql, String regex) {
        Matcher sectionMatcher = Pattern.compile(regex, Pattern.DOTALL).matcher(sql);
        assertTrue(sectionMatcher.find(), "Could not match regex: " + regex);
        String listText = sectionMatcher.group(1);
        Matcher itemMatcher = Pattern.compile("'([^']+)'").matcher(listText);
        Set<String> values = new java.util.HashSet<>();
        while (itemMatcher.find()) {
            values.add(itemMatcher.group(1));
        }
        assertFalse(values.isEmpty(), "No quoted values found for regex: " + regex);
        return values;
    }
}
