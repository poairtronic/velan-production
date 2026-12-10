package com.velan.production.integration.internal.infrastructure;

import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Set-based read query loading executed QC exception headers and failed measurement parameters
 * for 1 to 150 exception IDs in at most 2 SQL statements.
 */
@Repository
public class JdbcEcrExceptionPayloadQuery {

    public record FailedParameterRow(
            String parameterName,
            String valueText,
            BigDecimal minValue,
            BigDecimal maxValue,
            BigDecimal targetValue) {
    }

    public record ExceptionPayloadSourceRow(
            UUID exceptionId,
            UUID scId,
            String scStatus,
            String status,
            Instant executedAt,
            String disposition,
            String scNumber,
            String poNumber,
            String productName,
            String pieceSerial,
            String failedOperationName,
            String targetOrExtraOperationName,
            String raisedByName,
            String exceptionType,
            String dispositionReason,
            List<FailedParameterRow> failedParameters) {

        public ExceptionPayloadSourceRow(
                UUID exceptionId,
                UUID scId,
                String status,
                Instant executedAt,
                String disposition,
                String scNumber,
                String poNumber,
                String productName,
                String pieceSerial,
                String failedOperationName,
                String targetOrExtraOperationName,
                String raisedByName,
                String exceptionType,
                String dispositionReason,
                List<FailedParameterRow> failedParameters) {
            this(
                    exceptionId,
                    scId,
                    "ACTIVE",
                    status,
                    executedAt,
                    disposition,
                    scNumber,
                    poNumber,
                    productName,
                    pieceSerial,
                    failedOperationName,
                    targetOrExtraOperationName,
                    raisedByName,
                    exceptionType,
                    dispositionReason,
                    failedParameters);
        }

        public ExceptionPayloadSourceRow(
                UUID exceptionId,
                String status,
                Instant executedAt,
                String disposition,
                String scNumber,
                String poNumber,
                String productName,
                String pieceSerial,
                String failedOperationName,
                String targetOrExtraOperationName,
                String raisedByName,
                String exceptionType,
                String dispositionReason,
                List<FailedParameterRow> failedParameters) {
            this(
                    exceptionId,
                    null,
                    "ACTIVE",
                    status,
                    executedAt,
                    disposition,
                    scNumber,
                    poNumber,
                    productName,
                    pieceSerial,
                    failedOperationName,
                    targetOrExtraOperationName,
                    raisedByName,
                    exceptionType,
                    dispositionReason,
                    failedParameters);
        }

        public ExceptionPayloadSourceRow(
                UUID exceptionId,
                String status,
                String disposition,
                String scNumber,
                String poNumber,
                String productName,
                String pieceSerial,
                String failedOperationName,
                String targetOrExtraOperationName,
                String raisedByName,
                String exceptionType,
                String dispositionReason,
                List<FailedParameterRow> failedParameters) {
            this(
                    exceptionId,
                    null,
                    "ACTIVE",
                    status,
                    "EXECUTED".equals(status) ? Instant.EPOCH : null,
                    disposition,
                    scNumber,
                    poNumber,
                    productName,
                    pieceSerial,
                    failedOperationName,
                    targetOrExtraOperationName,
                    raisedByName,
                    exceptionType,
                    dispositionReason,
                    failedParameters);
        }
    }

    private final ObjectProvider<JdbcTemplate> jdbcProvider;

    public JdbcEcrExceptionPayloadQuery(ObjectProvider<JdbcTemplate> jdbcProvider) {
        this.jdbcProvider = Objects.requireNonNull(jdbcProvider, "jdbcProvider must not be null");
    }

    public List<ExceptionPayloadSourceRow> load(List<UUID> exceptionIds) {
        if (exceptionIds == null || exceptionIds.isEmpty()) {
            return List.of();
        }
        JdbcTemplate jdbc = jdbcProvider.getIfAvailable();
        if (jdbc == null) {
            throw new IllegalStateException("JdbcTemplate is not available");
        }

        UUID[] idArray = exceptionIds.toArray(UUID[]::new);

        // SQL 1: Header & context rows for all requested exception IDs
        List<ExceptionPayloadSourceRow> headers = jdbc.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement("""
                            SELECT qe.id AS exception_id,
                                   qe.sc_id,
                                   sh.status AS sc_status,
                                   qe.status,
                                   qe.executed_at,
                                   pd.disposition,
                                   sh.sc_number,
                                   pord.po_number,
                                   pr.name AS product_name,
                                   p.serial_number AS piece_serial,
                                   failed_op.name AS failed_operation_name,
                                   target_op.name AS target_or_extra_operation_name,
                                   raised_user.name AS raised_by_name,
                                   qe.exception_type,
                                   pd.reason AS disposition_reason
                            FROM qc_exceptions qe
                            JOIN pieces p ON p.id = qe.piece_id AND p.sc_id = qe.sc_id
                            JOIN sc_headers sh ON sh.id = qe.sc_id
                            LEFT JOIN purchase_orders pord ON pord.id = sh.po_id
                            JOIN sc_products sp ON sp.id = p.sc_product_id AND sp.sc_id = p.sc_id
                            JOIN products pr ON pr.id = sp.product_id
                            JOIN piece_operations po ON po.id = qe.piece_operation_id AND po.piece_id = qe.piece_id
                            JOIN sc_product_template_steps failed_step ON failed_step.id = po.snapshot_step_id
                            LEFT JOIN operations failed_op ON failed_op.id = failed_step.operation_id
                            LEFT JOIN sc_product_template_steps target_step
                                   ON target_step.id = COALESCE(qe.extra_step_id, qe.target_snapshot_step_id)
                            LEFT JOIN operations target_op ON target_op.id = target_step.operation_id
                            JOIN users raised_user ON raised_user.id = qe.raised_by
                            LEFT JOIN LATERAL (
                                SELECT d.disposition, d.reason
                                FROM pm_dispositions d
                                WHERE d.qc_exception_id = qe.id
                                ORDER BY d.decided_at DESC, d.id DESC
                                LIMIT 1
                            ) pd ON TRUE
                            WHERE qe.id = ANY(?)
                            ORDER BY qe.id ASC
                            """);
                    ps.setArray(1, con.createArrayOf("uuid", idArray));
                    return ps;
                },
                (rs, rowNum) -> {
                    Timestamp executedTs = rs.getTimestamp("executed_at");
                    return new ExceptionPayloadSourceRow(
                            rs.getObject("exception_id", UUID.class),
                            rs.getObject("sc_id", UUID.class),
                            rs.getString("sc_status"),
                            rs.getString("status"),
                            executedTs == null ? null : executedTs.toInstant(),
                            rs.getString("disposition"),
                            rs.getString("sc_number"),
                            rs.getString("po_number"),
                            rs.getString("product_name"),
                            rs.getString("piece_serial"),
                            rs.getString("failed_operation_name"),
                            rs.getString("target_or_extra_operation_name"),
                            rs.getString("raised_by_name"),
                            rs.getString("exception_type"),
                            rs.getString("disposition_reason"),
                            List.of());
                });

        if (headers.isEmpty()) {
            return List.of();
        }

        // SQL 2: Failed QC measurement parameters for EXECUTED exceptions
        Map<UUID, List<FailedParameterRow>> paramsByException = new LinkedHashMap<>();
        jdbc.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement("""
                            SELECT qe.id AS exception_id,
                                   spsp.name AS parameter_name,
                                   mv.val_numeric,
                                   mv.val_bool,
                                   mv.val_text,
                                   mv.val_option_label,
                                   mv.val_option_code,
                                   dv.min_value,
                                   dv.max_value,
                                   dv.target_value
                            FROM qc_exceptions qe
                            JOIN sc_headers sh ON sh.id = qe.sc_id
                            LEFT JOIN purchase_orders pord ON pord.id = sh.po_id
                            JOIN measurement_values mv ON mv.piece_operation_id = qe.piece_operation_id
                            JOIN sc_product_step_parameters spsp ON spsp.id = mv.step_parameter_id
                            LEFT JOIN sc_product_dynamic_values dv
                                   ON dv.snapshot_step_id = spsp.snapshot_step_id
                                  AND dv.step_parameter_id = spsp.id
                            WHERE qe.id = ANY(?)
                              AND qe.executed_at IS NOT NULL
                              AND qe.status IN ('EXECUTED', 'RESOLVED')
                              AND sh.status <> 'CANCELLED'
                              AND COALESCE((
                                  SELECT pd.disposition
                                  FROM pm_dispositions pd
                                  WHERE pd.qc_exception_id = qe.id
                                  ORDER BY pd.decided_at DESC, pd.id DESC
                                  LIMIT 1
                              ), '') <> 'CONTINUE'
                              AND mv.result = 'FAIL'
                            ORDER BY qe.id ASC, spsp.param_order ASC, spsp.id ASC
                            """);
                    ps.setArray(1, con.createArrayOf("uuid", idArray));
                    return ps;
                },
                rs -> {
                    UUID excId = rs.getObject("exception_id", UUID.class);
                    String val = formatValue(
                            rs.getBigDecimal("val_numeric"),
                            rs.getObject("val_bool", Boolean.class),
                            rs.getString("val_text"),
                            rs.getString("val_option_label"),
                            rs.getString("val_option_code"));
                    paramsByException
                            .computeIfAbsent(excId, k -> new ArrayList<>())
                            .add(new FailedParameterRow(
                                    rs.getString("parameter_name"),
                                    val,
                                    rs.getBigDecimal("min_value"),
                                    rs.getBigDecimal("max_value"),
                                    rs.getBigDecimal("target_value")));
                });

        return headers.stream()
                .map(h -> new ExceptionPayloadSourceRow(
                        h.exceptionId(),
                        h.scId(),
                        h.scStatus(),
                        h.status(),
                        h.executedAt(),
                        h.disposition(),
                        h.scNumber(),
                        h.poNumber(),
                        h.productName(),
                        h.pieceSerial(),
                        h.failedOperationName(),
                        h.targetOrExtraOperationName(),
                        h.raisedByName(),
                        h.exceptionType(),
                        h.dispositionReason(),
                        List.copyOf(paramsByException.getOrDefault(h.exceptionId(), List.of()))))
                .toList();
    }

    private static String formatValue(
            BigDecimal numeric,
            Boolean boolVal,
            String textVal,
            String optionLabel,
            String optionCode) {
        if (numeric != null) {
            return numeric.stripTrailingZeros().toPlainString();
        }
        if (boolVal != null) {
            return boolVal.toString();
        }
        if (optionLabel != null && !optionLabel.isBlank()) {
            return optionLabel.trim();
        }
        if (optionCode != null && !optionCode.isBlank()) {
            return optionCode.trim();
        }
        if (textVal != null && !textVal.isBlank()) {
            return textVal.trim();
        }
        return "N/A";
    }
}
