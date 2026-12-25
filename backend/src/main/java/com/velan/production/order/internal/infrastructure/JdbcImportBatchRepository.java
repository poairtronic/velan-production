package com.velan.production.order.internal.infrastructure;

import com.velan.production.order.api.domain.DynamicValuesScopeType;
import com.velan.production.order.internal.application.ImportBatchRepository;
import com.velan.production.order.internal.domain.PurchaseOrderStatus;
import com.velan.production.order.internal.domain.ScStatus;
import com.velan.production.shared.persistence.MasterDataQuerySupport;
import com.velan.production.shared.persistence.PageQuery;
import java.math.BigDecimal;
import java.sql.Array;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcImportBatchRepository implements ImportBatchRepository {

    private static final Map<String, String> HISTORY_SORT_COLUMNS = Map.of(
            "createdAt", "ib.created_at",
            "committedAt", "ib.committed_at",
            "fileName", "LOWER(ib.file_name)",
            "status", "ib.status",
            "totalRows", "ib.total_rows",
            "totalProducts", "ib.total_products",
            "succeededProducts", "ib.succeeded_products",
            "failedProducts", "ib.failed_products");

    private static final String SUMMARY_SELECT = """
            SELECT ib.id, ib.source, ib.scope_type, ib.scope_id,
                   COALESCE(sh.sc_number, po.po_number) AS scope_label,
                   ib.file_name, ib.file_sha256, ib.file_size_bytes, ib.status,
                   ib.total_rows, ib.total_products, ib.succeeded_products, ib.failed_products,
                   ib.preview_expires_at,
                   ib.created_by, cu.employee_id AS created_by_employee_id, cu.name AS created_by_name, ib.created_at,
                   ib.committed_by, mu.employee_id AS committed_by_employee_id, mu.name AS committed_by_name, ib.committed_at
            """;

    private static final String SUMMARY_FROM = """
            FROM import_batches ib
            JOIN users cu ON cu.id = ib.created_by
            LEFT JOIN users mu ON mu.id = ib.committed_by
            LEFT JOIN sc_headers sh ON ib.scope_type = 'SC' AND sh.id = ib.scope_id
            LEFT JOIN purchase_orders po ON ib.scope_type = 'PO' AND po.id = ib.scope_id
            """;

    private final JdbcTemplate jdbcTemplate;

    public JdbcImportBatchRepository(ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        this.jdbcTemplate = jdbcTemplateProvider.getIfAvailable();
    }

    @Override
    public Optional<PurchaseOrderScopeRow> findPurchaseOrderScope(UUID poId) {
        List<PurchaseOrderScopeRow> rows = jdbcTemplate.query(
                "SELECT id, po_number, status FROM purchase_orders WHERE id = ?",
                (rs, rowNum) -> new PurchaseOrderScopeRow(
                        UUID.fromString(rs.getString("id")),
                        rs.getString("po_number"),
                        PurchaseOrderStatus.valueOf(rs.getString("status"))),
                poId);
        return rows.stream().findFirst();
    }

    @Override
    public Optional<SizeCardScopeRow> findSizeCardScope(UUID scId) {
        List<SizeCardScopeRow> rows = jdbcTemplate.query(
                "SELECT id, sc_number, po_id, status FROM sc_headers WHERE id = ?",
                (rs, rowNum) -> {
                    String poIdStr = rs.getString("po_id");
                    return new SizeCardScopeRow(
                            UUID.fromString(rs.getString("id")),
                            rs.getString("sc_number"),
                            poIdStr != null ? UUID.fromString(poIdStr) : null,
                            ScStatus.valueOf(rs.getString("status")));
                },
                scId);
        return rows.stream().findFirst();
    }

    @Override
    public List<ScopedProductRow> findScopedProductsBySizeCard(UUID scId) {
        return jdbcTemplate.query(
                """
                SELECT sh.id AS sc_id, sh.sc_number, sh.status AS sc_status,
                       sp.id AS sc_product_id, sp.product_id, p.name AS product_name,
                       sp.quantity
                FROM sc_products sp
                JOIN sc_headers sh ON sh.id = sp.sc_id
                JOIN products p ON p.id = sp.product_id
                WHERE sp.sc_id = ?
                ORDER BY p.name ASC, sp.id ASC
                """,
                (rs, rowNum) -> mapScopedProduct(rs),
                scId);
    }

    @Override
    public List<ScopedProductRow> findScopedProductsByPurchaseOrder(UUID poId) {
        return jdbcTemplate.query(
                """
                SELECT sh.id AS sc_id, sh.sc_number, sh.status AS sc_status,
                       sp.id AS sc_product_id, sp.product_id, p.name AS product_name,
                       sp.quantity
                FROM sc_products sp
                JOIN sc_headers sh ON sh.id = sp.sc_id
                JOIN products p ON p.id = sp.product_id
                WHERE sh.po_id = ? AND sh.status IN ('DRAFT_INTAKE', 'ACTIVE')
                ORDER BY sh.sc_number ASC, p.name ASC, sp.id ASC
                """,
                (rs, rowNum) -> mapScopedProduct(rs),
                poId);
    }

    @Override
    public List<FrozenOperationStepRow> findFrozenOperationStepsForProducts(Collection<UUID> scProductIds) {
        if (scProductIds == null || scProductIds.isEmpty()) {
            return List.of();
        }
        UUID[] ids = scProductIds.toArray(UUID[]::new);
        return jdbcTemplate.query(
                con -> {
                    Array sqlArr = con.createArrayOf("uuid", ids);
                    var ps = con.prepareStatement("""
                            SELECT spts.sc_product_id, spts.id AS snapshot_step_id, spts.step_order,
                                   spts.operation_id, o.code AS op_code, o.name AS op_name, o.active AS op_active
                            FROM sc_product_template_steps spts
                            JOIN operations o ON o.id = spts.operation_id
                            WHERE spts.sc_product_id = ANY(?)
                              AND spts.node_type = 'OPERATION'
                              AND spts.is_extra_process = FALSE
                            ORDER BY spts.sc_product_id, spts.step_order ASC
                            """);
                    ps.setArray(1, sqlArr);
                    return ps;
                },
                (rs, rowNum) -> new FrozenOperationStepRow(
                        UUID.fromString(rs.getString("sc_product_id")),
                        UUID.fromString(rs.getString("snapshot_step_id")),
                        rs.getInt("step_order"),
                        UUID.fromString(rs.getString("operation_id")),
                        rs.getString("op_code"),
                        rs.getString("op_name"),
                        rs.getBoolean("op_active")));
    }

    @Override
    public List<MasterOperationRow> findOperationsByCodesLower(Collection<String> codesLower) {
        if (codesLower == null || codesLower.isEmpty()) {
            return List.of();
        }
        String[] codes = codesLower.toArray(String[]::new);
        return jdbcTemplate.query(
                con -> {
                    Array sqlArr = con.createArrayOf("text", codes);
                    var ps = con.prepareStatement("""
                            SELECT id, code, name, active
                            FROM operations
                            WHERE LOWER(code) = ANY(?) OR LOWER(TRIM(name)) = ANY(?)
                            """);
                    ps.setArray(1, sqlArr);
                    ps.setArray(2, sqlArr);
                    return ps;
                },
                (rs, rowNum) -> new MasterOperationRow(
                        UUID.fromString(rs.getString("id")),
                        rs.getString("code"),
                        rs.getString("name"),
                        rs.getBoolean("active")));
    }

    @Override
    public List<MasterParameterRow> findAllParameters() {
        return jdbcTemplate.query(
                "SELECT id, code, name, kind, data_type, active FROM parameters",
                (rs, rowNum) -> new MasterParameterRow(
                        UUID.fromString(rs.getString("id")),
                        rs.getString("code"),
                        rs.getString("name"),
                        rs.getString("kind"),
                        rs.getString("data_type"),
                        rs.getBoolean("active")));
    }

    @Override
    public List<OperationParamLinkRow> findOperationParametersForOperations(Collection<UUID> operationIds) {
        if (operationIds == null || operationIds.isEmpty()) {
            return List.of();
        }
        UUID[] ids = operationIds.toArray(UUID[]::new);
        return jdbcTemplate.query(
                con -> {
                    Array sqlArr = con.createArrayOf("uuid", ids);
                    var ps = con.prepareStatement("""
                            SELECT op.operation_id, p.id AS parameter_id, p.code AS param_code,
                                   p.name AS param_name, p.kind, p.data_type, p.active AS param_active
                            FROM operation_parameters op
                            JOIN parameters p ON p.id = op.parameter_id
                            WHERE op.operation_id = ANY(?)
                            ORDER BY op.operation_id, op.position ASC
                            """);
                    ps.setArray(1, sqlArr);
                    return ps;
                },
                (rs, rowNum) -> new OperationParamLinkRow(
                        UUID.fromString(rs.getString("operation_id")),
                        UUID.fromString(rs.getString("parameter_id")),
                        rs.getString("param_code"),
                        rs.getString("param_name"),
                        rs.getString("kind"),
                        rs.getString("data_type"),
                        rs.getBoolean("param_active")));
    }

    @Override
    public void insertPreviewBatch(PreviewBatchInsert batch) {
        jdbcTemplate.update(
                """
                INSERT INTO import_batches (
                    id, source, scope_type, scope_id, file_name, file_sha256, file_size_bytes,
                    status, total_rows, total_products, succeeded_products, failed_products,
                    parsed_payload_json, summary_json, row_results_json,
                    preview_expires_at, created_by, created_at
                ) VALUES (
                    ?, ?, ?, ?, ?, ?, ?,
                    'PREVIEWED', ?, ?, ?, ?,
                    ?::jsonb, ?::jsonb, ?::jsonb,
                    ?, ?, ?
                )
                """,
                batch.id(),
                batch.source(),
                batch.scopeType().name(),
                batch.scopeId(),
                batch.fileName(),
                batch.fileSha256(),
                batch.fileSizeBytes(),
                batch.totalRows(),
                batch.totalProducts(),
                batch.succeededProducts(),
                batch.failedProducts(),
                batch.parsedPayloadJson(),
                batch.summaryJson(),
                batch.rowResultsJson(),
                Timestamp.from(batch.previewExpiresAt()),
                batch.createdBy(),
                Timestamp.from(batch.createdAt()));
    }

    @Override
    public int deleteExpiredPreviewBatches(Instant cutoff) {
        return jdbcTemplate.update(
                "DELETE FROM import_batches WHERE status = 'PREVIEWED' AND preview_expires_at < ?",
                Timestamp.from(cutoff));
    }

    @Override
    public Optional<LockedImportBatchRow> lockImportBatchForUpdate(UUID importBatchId) {
        List<LockedImportBatchRow> rows = jdbcTemplate.query(
                """
                SELECT id, scope_type, scope_id, status, total_rows, total_products,
                       succeeded_products, failed_products, parsed_payload_json::text,
                       summary_json::text, row_results_json::text, preview_expires_at,
                       created_by, committed_at
                FROM import_batches
                WHERE id = ?
                FOR UPDATE
                """,
                (rs, rowNum) -> {
                    Timestamp committedTs = rs.getTimestamp("committed_at");
                    return new LockedImportBatchRow(
                            UUID.fromString(rs.getString("id")),
                            DynamicValuesScopeType.valueOf(rs.getString("scope_type")),
                            UUID.fromString(rs.getString("scope_id")),
                            rs.getString("status"),
                            rs.getInt("total_rows"),
                            rs.getInt("total_products"),
                            rs.getInt("succeeded_products"),
                            rs.getInt("failed_products"),
                            rs.getString("parsed_payload_json"),
                            rs.getString("summary_json"),
                            rs.getString("row_results_json"),
                            rs.getTimestamp("preview_expires_at").toInstant(),
                            UUID.fromString(rs.getString("created_by")),
                            committedTs != null ? committedTs.toInstant() : null);
                },
                importBatchId);
        return rows.stream().findFirst();
    }

    @Override
    public List<LockedScProductDetailRow> lockScProductsOrdered(Collection<UUID> scProductIds) {
        if (scProductIds == null || scProductIds.isEmpty()) {
            return List.of();
        }
        UUID[] ids = scProductIds.toArray(UUID[]::new);
        return jdbcTemplate.query(
                con -> {
                    Array sqlArr = con.createArrayOf("uuid", ids);
                    var ps = con.prepareStatement("""
                            SELECT sp.id AS sc_product_id, sp.sc_id, sh.sc_number, sh.status AS sc_status,
                                   sp.product_id, p.name AS product_name, sp.quantity
                            FROM sc_products sp
                            JOIN sc_headers sh ON sh.id = sp.sc_id
                            JOIN products p ON p.id = sp.product_id
                            WHERE sp.id = ANY(?)
                            ORDER BY sp.id ASC
                            FOR UPDATE OF sp
                            """);
                    ps.setArray(1, sqlArr);
                    return ps;
                },
                (rs, rowNum) -> new LockedScProductDetailRow(
                        UUID.fromString(rs.getString("sc_product_id")),
                        UUID.fromString(rs.getString("sc_id")),
                        rs.getString("sc_number"),
                        ScStatus.valueOf(rs.getString("sc_status")),
                        UUID.fromString(rs.getString("product_id")),
                        rs.getString("product_name"),
                        rs.getInt("quantity")));
    }

    @Override
    public void lockScHeadersOrdered(Collection<UUID> scIds) {
        if (scIds == null || scIds.isEmpty()) {
            return;
        }
        UUID[] ids = scIds.toArray(UUID[]::new);
        jdbcTemplate.query(
                con -> {
                    Array sqlArr = con.createArrayOf("uuid", ids);
                    var ps = con.prepareStatement(
                            "SELECT id FROM sc_headers WHERE id = ANY(?) ORDER BY id ASC FOR UPDATE");
                    ps.setArray(1, sqlArr);
                    return ps;
                },
                (rs, rowNum) -> rs.getString(1));
    }

    @Override
    public Set<UUID> findScProductIdsWithPiecesOrStartedOperations(Collection<UUID> scProductIds) {
        return findProductionLockReasons(scProductIds).keySet();
    }

    @Override
    public Map<UUID, String> findProductionLockReasons(Collection<UUID> scProductIds) {
        if (scProductIds == null || scProductIds.isEmpty()) {
            return Map.of();
        }
        UUID[] ids = scProductIds.toArray(UUID[]::new);
        Map<UUID, String> reasons = new HashMap<>();
        jdbcTemplate.query(
                con -> {
                    Array sqlArr = con.createArrayOf("uuid", ids);
                    var ps = con.prepareStatement("""
                            SELECT sp.id,
                                   EXISTS (SELECT 1 FROM pieces pc WHERE pc.sc_product_id = sp.id) AS has_pieces,
                                   EXISTS (
                                       SELECT 1
                                       FROM sc_product_template_steps spts
                                       JOIN piece_operations po ON po.snapshot_step_id = spts.id
                                       WHERE spts.sc_product_id = sp.id AND po.status <> 'PENDING'
                                   ) AS has_started_ops,
                                   EXISTS (
                                       SELECT 1
                                       FROM sc_product_template_steps spts
                                       JOIN operator_values ov ON ov.snapshot_step_id = spts.id
                                       WHERE spts.sc_product_id = sp.id
                                   ) AS has_operator_values,
                                   EXISTS (
                                       SELECT 1
                                       FROM sc_product_template_steps spts
                                       JOIN measurement_values mv ON mv.snapshot_step_id = spts.id
                                       WHERE spts.sc_product_id = sp.id
                                   ) AS has_measurement_values
                            FROM sc_products sp
                            WHERE sp.id = ANY(?)
                              AND (
                                  EXISTS (SELECT 1 FROM pieces pc WHERE pc.sc_product_id = sp.id)
                                  OR EXISTS (
                                      SELECT 1
                                      FROM sc_product_template_steps spts
                                      JOIN piece_operations po ON po.snapshot_step_id = spts.id
                                      WHERE spts.sc_product_id = sp.id AND po.status <> 'PENDING'
                                  )
                                  OR EXISTS (
                                      SELECT 1
                                      FROM sc_product_template_steps spts
                                      JOIN operator_values ov ON ov.snapshot_step_id = spts.id
                                      WHERE spts.sc_product_id = sp.id
                                  )
                                  OR EXISTS (
                                      SELECT 1
                                      FROM sc_product_template_steps spts
                                      JOIN measurement_values mv ON mv.snapshot_step_id = spts.id
                                      WHERE spts.sc_product_id = sp.id
                                  )
                              )
                            """);
                    ps.setArray(1, sqlArr);
                    return ps;
                },
                rs -> {
                    UUID id = UUID.fromString(rs.getString("id"));
                    List<String> parts = new ArrayList<>();
                    if (rs.getBoolean("has_pieces")) {
                        parts.add("pieces exist");
                    }
                    if (rs.getBoolean("has_started_ops")) {
                        parts.add("operations started");
                    }
                    if (rs.getBoolean("has_operator_values")) {
                        parts.add("operator values recorded");
                    }
                    if (rs.getBoolean("has_measurement_values")) {
                        parts.add("measurement values recorded");
                    }
                    reasons.put(id, String.join(", ", parts));
                });
        return reasons;
    }

    @Override
    public List<ScProductStepParamRow> findStepParametersForSteps(Collection<UUID> snapshotStepIds) {
        if (snapshotStepIds == null || snapshotStepIds.isEmpty()) {
            return List.of();
        }
        UUID[] ids = snapshotStepIds.toArray(UUID[]::new);
        return jdbcTemplate.query(
                con -> {
                    Array sqlArr = con.createArrayOf("uuid", ids);
                    var ps = con.prepareStatement("""
                            SELECT id, sc_id, sc_product_id, snapshot_step_id, source_parameter_id,
                                   code, name, kind, data_type
                            FROM sc_product_step_parameters
                            WHERE snapshot_step_id = ANY(?)
                            ORDER BY snapshot_step_id, param_order ASC
                            """);
                    ps.setArray(1, sqlArr);
                    return ps;
                },
                (rs, rowNum) -> {
                    String srcParam = rs.getString("source_parameter_id");
                    return new ScProductStepParamRow(
                            UUID.fromString(rs.getString("id")),
                            UUID.fromString(rs.getString("sc_id")),
                            UUID.fromString(rs.getString("sc_product_id")),
                            UUID.fromString(rs.getString("snapshot_step_id")),
                            srcParam != null ? UUID.fromString(srcParam) : null,
                            rs.getString("code"),
                            rs.getString("name"),
                            rs.getString("kind"),
                            rs.getString("data_type"));
                });
    }

    @Override
    public Set<UUID> findStepParameterIdsWithOperatorValues(Collection<UUID> stepParameterIds) {
        if (stepParameterIds == null || stepParameterIds.isEmpty()) {
            return Set.of();
        }
        UUID[] ids = stepParameterIds.toArray(UUID[]::new);
        List<UUID> found = jdbcTemplate.query(
                con -> {
                    Array sqlArr = con.createArrayOf("uuid", ids);
                    var ps = con.prepareStatement("""
                            SELECT DISTINCT step_parameter_id
                            FROM operator_values
                            WHERE step_parameter_id = ANY(?)
                            """);
                    ps.setArray(1, sqlArr);
                    return ps;
                },
                (rs, rowNum) -> UUID.fromString(rs.getString("step_parameter_id")));
        return new HashSet<>(found);
    }

    @Override
    public void deleteScOnlyDynamicValuesAndParameters(Collection<UUID> stepParameterIds) {
        if (stepParameterIds == null || stepParameterIds.isEmpty()) {
            return;
        }
        UUID[] ids = stepParameterIds.toArray(UUID[]::new);
        jdbcTemplate.update(con -> {
            Array sqlArr = con.createArrayOf("uuid", ids);
            var ps = con.prepareStatement("""
                    DELETE FROM sc_product_dynamic_values
                    WHERE step_parameter_id = ANY(?)
                      AND step_parameter_id IN (
                          SELECT id FROM sc_product_step_parameters
                          WHERE id = ANY(?) AND source_parameter_id IS NULL
                      )
                    """);
            ps.setArray(1, sqlArr);
            ps.setArray(2, sqlArr);
            return ps;
        });
        jdbcTemplate.update(con -> {
            Array sqlArr = con.createArrayOf("uuid", ids);
            var ps = con.prepareStatement("""
                    DELETE FROM sc_product_step_parameters
                    WHERE id = ANY(?) AND source_parameter_id IS NULL
                    """);
            ps.setArray(1, sqlArr);
            return ps;
        });
    }

    @Override
    public List<OperationParamSnapshotSource> findOperationParamSnapshotSources(Collection<UUID> operationIds) {
        if (operationIds == null || operationIds.isEmpty()) {
            return List.of();
        }
        UUID[] ids = operationIds.toArray(UUID[]::new);
        return jdbcTemplate.query(
                con -> {
                    Array sqlArr = con.createArrayOf("uuid", ids);
                    var ps = con.prepareStatement("""
                            SELECT op.operation_id, p.id AS source_parameter_id, p.code, p.name, p.kind, p.data_type, p.unit,
                                   (SELECT jsonb_agg(jsonb_build_object('code', po.code, 'label', po.label, 'position', po.position) ORDER BY po.position ASC)::text
                                    FROM parameter_options po
                                    WHERE po.parameter_id = p.id AND po.active = TRUE) AS options_json,
                                   p.expected_numeric, p.expected_bool,
                                   exp_opt.code AS expected_option_code, exp_opt.label AS expected_option_label,
                                   op.position AS param_order,
                                   p.is_optional
                            FROM operation_parameters op
                            JOIN parameters p ON p.id = op.parameter_id
                            LEFT JOIN parameter_options exp_opt ON exp_opt.id = p.expected_option_id
                            WHERE op.operation_id = ANY(?)
                            ORDER BY op.operation_id, op.position ASC
                            """);
                    ps.setArray(1, sqlArr);
                    return ps;
                },
                (rs, rowNum) -> {
                    BigDecimal expNum = rs.getBigDecimal("expected_numeric");
                    Boolean expBool = rs.getObject("expected_bool", Boolean.class);
                    return new OperationParamSnapshotSource(
                            UUID.fromString(rs.getString("operation_id")),
                            UUID.fromString(rs.getString("source_parameter_id")),
                            rs.getString("code"),
                            rs.getString("name"),
                            rs.getString("kind"),
                            rs.getString("data_type"),
                            rs.getString("unit"),
                            rs.getString("options_json"),
                            expNum,
                            expBool,
                            rs.getString("expected_option_code"),
                            rs.getString("expected_option_label"),
                            rs.getInt("param_order"),
                            rs.getBoolean("is_optional"));
                });
    }

    @Override
    public void batchInsertStepParameters(List<StepParameterInsert> inserts) {
        if (inserts == null || inserts.isEmpty()) {
            return;
        }
        jdbcTemplate.batchUpdate(
                """
                INSERT INTO sc_product_step_parameters (
                    id, sc_id, sc_product_id, snapshot_step_id, source_parameter_id,
                    code, name, kind, data_type, unit, options_json,
                    expected_numeric, expected_bool, expected_option_code, expected_option_label, param_order, is_optional
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?, ?)
                """,
                new BatchPreparedStatementSetter() {
                    @Override
                    public void setValues(PreparedStatement ps, int i) throws SQLException {
                        StepParameterInsert row = inserts.get(i);
                        ps.setObject(1, row.id());
                        ps.setObject(2, row.scId());
                        ps.setObject(3, row.scProductId());
                        ps.setObject(4, row.snapshotStepId());
                        ps.setObject(5, row.sourceParameterId());
                        ps.setString(6, row.code());
                        ps.setString(7, row.name());
                        ps.setString(8, row.kind());
                        ps.setString(9, row.dataType());
                        if (row.unit() != null) {
                            ps.setString(10, row.unit());
                        } else {
                            ps.setNull(10, Types.VARCHAR);
                        }
                        if (row.optionsJson() != null) {
                            ps.setString(11, row.optionsJson());
                        } else {
                            ps.setNull(11, Types.VARCHAR);
                        }
                        if (row.expectedNumeric() != null) {
                            ps.setBigDecimal(12, row.expectedNumeric());
                        } else {
                            ps.setNull(12, Types.NUMERIC);
                        }
                        if (row.expectedBool() != null) {
                            ps.setBoolean(13, row.expectedBool());
                        } else {
                            ps.setNull(13, Types.BOOLEAN);
                        }
                        if (row.expectedOptionCode() != null) {
                            ps.setString(14, row.expectedOptionCode());
                        } else {
                            ps.setNull(14, Types.VARCHAR);
                        }
                        if (row.expectedOptionLabel() != null) {
                            ps.setString(15, row.expectedOptionLabel());
                        } else {
                            ps.setNull(15, Types.VARCHAR);
                        }
                        ps.setInt(16, row.paramOrder());
                        ps.setBoolean(17, row.isOptional());
                    }

                    @Override
                    public int getBatchSize() {
                        return inserts.size();
                    }
                });
    }

    @Override
    public void batchUpsertDynamicValues(List<DynamicValueUpsert> upserts) {
        if (upserts == null || upserts.isEmpty()) {
            return;
        }
        jdbcTemplate.batchUpdate(
                """
                INSERT INTO sc_product_dynamic_values (
                    id, sc_id, sc_product_id, snapshot_step_id, step_parameter_id,
                    min_value, max_value, target_value, updated_by, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (snapshot_step_id, step_parameter_id) DO UPDATE SET
                    min_value = EXCLUDED.min_value,
                    max_value = EXCLUDED.max_value,
                    target_value = EXCLUDED.target_value,
                    updated_by = EXCLUDED.updated_by,
                    updated_at = EXCLUDED.updated_at
                """,
                new BatchPreparedStatementSetter() {
                    @Override
                    public void setValues(PreparedStatement ps, int i) throws SQLException {
                        DynamicValueUpsert row = upserts.get(i);
                        ps.setObject(1, row.id());
                        ps.setObject(2, row.scId());
                        ps.setObject(3, row.scProductId());
                        ps.setObject(4, row.snapshotStepId());
                        ps.setObject(5, row.stepParameterId());
                        if (row.minValue() != null) {
                            ps.setBigDecimal(6, row.minValue());
                        } else {
                            ps.setNull(6, Types.NUMERIC);
                        }
                        if (row.maxValue() != null) {
                            ps.setBigDecimal(7, row.maxValue());
                        } else {
                            ps.setNull(7, Types.NUMERIC);
                        }
                        ps.setBigDecimal(8, row.targetValue());
                        ps.setObject(9, row.updatedBy());
                        ps.setTimestamp(10, Timestamp.from(row.updatedAt()));
                    }

                    @Override
                    public int getBatchSize() {
                        return upserts.size();
                    }
                });
    }

    @Override
    public List<ProductDynamicCoverageRow> findProductDynamicCoverage(Collection<UUID> scProductIds) {
        if (scProductIds == null || scProductIds.isEmpty()) {
            return List.of();
        }
        UUID[] ids = scProductIds.toArray(UUID[]::new);
        return jdbcTemplate.query(
                con -> {
                    Array sqlArr = con.createArrayOf("uuid", ids);
                    var ps = con.prepareStatement("""
                            SELECT spsp.sc_product_id,
                                   COUNT(*) FILTER (WHERE spsp.kind = 'DYNAMIC' AND spsp.data_type = 'NUMERIC')::int AS total_dyn,
                                   COUNT(scdv.id)::int AS populated_dyn
                            FROM sc_product_step_parameters spsp
                            JOIN sc_product_template_steps spts ON spts.id = spsp.snapshot_step_id
                            LEFT JOIN sc_product_dynamic_values scdv
                                   ON scdv.step_parameter_id = spsp.id AND scdv.snapshot_step_id = spsp.snapshot_step_id
                            WHERE spsp.sc_product_id = ANY(?)
                              AND spts.node_type = 'OPERATION'
                              AND spts.is_extra_process = FALSE
                            GROUP BY spsp.sc_product_id
                            """);
                    ps.setArray(1, sqlArr);
                    return ps;
                },
                (rs, rowNum) -> new ProductDynamicCoverageRow(
                        UUID.fromString(rs.getString("sc_product_id")),
                        rs.getInt("total_dyn"),
                        rs.getInt("populated_dyn")));
    }

    @Override
    public int batchCompleteDesignNodes(Collection<UUID> scProductIds, UUID actorId, Instant now) {
        if (scProductIds == null || scProductIds.isEmpty()) {
            return 0;
        }
        UUID[] ids = scProductIds.toArray(UUID[]::new);
        return jdbcTemplate.update(con -> {
            Array sqlArr = con.createArrayOf("uuid", ids);
            var ps = con.prepareStatement("""
                    UPDATE sc_product_node_statuses pns
                    SET node_status = 'COMPLETED', updated_by = ?, updated_at = ?
                    FROM sc_product_template_steps spts
                    WHERE pns.snapshot_step_id = spts.id
                      AND spts.sc_product_id = ANY(?)
                      AND spts.node_type = 'DESIGN'
                      AND pns.node_status <> 'COMPLETED'
                    """);
            ps.setObject(1, actorId);
            ps.setTimestamp(2, Timestamp.from(now));
            ps.setArray(3, sqlArr);
            return ps;
        });
    }

    @Override
    public int batchBumpScProductVersions(Collection<UUID> scProductIds, Instant now) {
        if (scProductIds == null || scProductIds.isEmpty()) {
            return 0;
        }
        UUID[] ids = scProductIds.toArray(UUID[]::new);
        return jdbcTemplate.update(con -> {
            Array sqlArr = con.createArrayOf("uuid", ids);
            var ps = con.prepareStatement("""
                    UPDATE sc_products
                    SET version = version + 1, updated_at = ?
                    WHERE id = ANY(?)
                    """);
            ps.setTimestamp(1, Timestamp.from(now));
            ps.setArray(2, sqlArr);
            return ps;
        });
    }

    @Override
    public void batchInsertImportRecords(List<ImportRecordInsert> records) {
        if (records == null || records.isEmpty()) {
            return;
        }
        jdbcTemplate.batchUpdate(
                """
                INSERT INTO import_records (id, sc_id, source, file_id, imported_by, imported_at, import_batch_id)
                VALUES (?, ?, ?, NULL, ?, ?, ?)
                """,
                new BatchPreparedStatementSetter() {
                    @Override
                    public void setValues(PreparedStatement ps, int i) throws SQLException {
                        ImportRecordInsert row = records.get(i);
                        ps.setObject(1, row.id());
                        ps.setObject(2, row.scId());
                        ps.setString(3, row.source());
                        ps.setObject(4, row.importedBy());
                        ps.setTimestamp(5, Timestamp.from(row.importedAt()));
                        ps.setObject(6, row.importBatchId());
                    }

                    @Override
                    public int getBatchSize() {
                        return records.size();
                    }
                });
    }

    @Override
    public void markImportBatchCommitted(
            UUID importBatchId,
            int succeededProducts,
            int failedProducts,
            String summaryJson,
            String rowResultsJson,
            UUID committedBy,
            Instant committedAt) {
        jdbcTemplate.update(
                """
                UPDATE import_batches
                SET status = 'COMMITTED',
                    succeeded_products = ?,
                    failed_products = ?,
                    parsed_payload_json = NULL,
                    summary_json = ?::jsonb,
                    row_results_json = ?::jsonb,
                    committed_by = ?,
                    committed_at = ?
                WHERE id = ?
                """,
                succeededProducts,
                failedProducts,
                summaryJson,
                rowResultsJson,
                committedBy,
                Timestamp.from(committedAt),
                importBatchId);
    }

    @Override
    public PageQuery.PageResult<ImportBatchSummaryRow> listImportBatches(
            PageQuery pageQuery,
            ImportBatchHistoryFilter filter) {
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> params = new ArrayList<>();
        if (filter.status() != null) {
            where.append(" AND ib.status = ?");
            params.add(filter.status().name());
        }
        if (filter.scopeType() != null) {
            where.append(" AND ib.scope_type = ?");
            params.add(filter.scopeType().name());
        }
        if (filter.scopeId() != null) {
            where.append(" AND ib.scope_id = ?");
            params.add(filter.scopeId());
        }
        if (filter.createdBy() != null) {
            where.append(" AND ib.created_by = ?");
            params.add(filter.createdBy());
        }
        if (filter.from() != null) {
            where.append(" AND ib.created_at >= ?");
            params.add(Timestamp.from(filter.from()));
        }
        if (filter.to() != null) {
            where.append(" AND ib.created_at <= ?");
            params.add(Timestamp.from(filter.to()));
        }
        if (filter.q() != null && !filter.q().isBlank()) {
            String pattern = "%" + escapeLike(filter.q().trim().toLowerCase()) + "%";
            where.append("""
                     AND (LOWER(ib.file_name) LIKE ? ESCAPE '\\'
                          OR LOWER(cu.name) LIKE ? ESCAPE '\\'
                          OR LOWER(cu.employee_id) LIKE ? ESCAPE '\\'
                          OR LOWER(COALESCE(sh.sc_number, po.po_number, '')) LIKE ? ESCAPE '\\')
                    """);
            params.add(pattern);
            params.add(pattern);
            params.add(pattern);
            params.add(pattern);
        }

        Long totalObj = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) " + SUMMARY_FROM + where,
                Long.class,
                params.toArray());
        long total = totalObj == null ? 0L : totalObj;

        String orderBy = resolveOrderBy(pageQuery.sort());
        List<Object> pageParams = new ArrayList<>(params);
        pageParams.add(pageQuery.size());
        pageParams.add((long) pageQuery.page() * pageQuery.size());

        List<ImportBatchSummaryRow> items = jdbcTemplate.query(
                SUMMARY_SELECT + SUMMARY_FROM + where + " ORDER BY " + orderBy + " LIMIT ? OFFSET ?",
                (rs, rowNum) -> mapSummaryRow(rs),
                pageParams.toArray());

        int totalPages = total == 0 ? 0 : (int) Math.ceil((double) total / pageQuery.size());
        return new PageQuery.PageResult<>(items, pageQuery.page(), pageQuery.size(), total, totalPages);
    }

    @Override
    public Optional<ImportBatchDetailRow> findImportBatchDetail(UUID importBatchId) {
        String sql = SUMMARY_SELECT
                + ", ib.summary_json::text AS summary_json, ib.row_results_json::text AS row_results_json "
                + SUMMARY_FROM
                + " WHERE ib.id = ?";
        List<ImportBatchDetailRow> rows = jdbcTemplate.query(
                sql,
                (rs, rowNum) -> new ImportBatchDetailRow(
                        mapSummaryRow(rs),
                        rs.getString("summary_json"),
                        rs.getString("row_results_json")),
                importBatchId);
        return rows.stream().findFirst();
    }

    @Override
    public List<LinkedImportRecordRow> findImportRecordsByBatchId(UUID importBatchId) {
        return jdbcTemplate.query(
                """
                SELECT ir.id, ir.sc_id, sh.sc_number, ir.source, ir.imported_at
                FROM import_records ir
                LEFT JOIN sc_headers sh ON sh.id = ir.sc_id
                WHERE ir.import_batch_id = ?
                ORDER BY ir.imported_at ASC, sh.sc_number ASC, ir.id ASC
                """,
                (rs, rowNum) -> new LinkedImportRecordRow(
                        MasterDataQuerySupport.readUuid(rs, "id"),
                        MasterDataQuerySupport.readUuid(rs, "sc_id"),
                        rs.getString("sc_number"),
                        rs.getString("source"),
                        rs.getTimestamp("imported_at").toInstant()),
                importBatchId);
    }

    private static ImportBatchSummaryRow mapSummaryRow(ResultSet rs) throws SQLException {
        Timestamp committedAt = rs.getTimestamp("committed_at");
        return new ImportBatchSummaryRow(
                MasterDataQuerySupport.readUuid(rs, "id"),
                rs.getString("source"),
                DynamicValuesScopeType.valueOf(rs.getString("scope_type")),
                MasterDataQuerySupport.readUuid(rs, "scope_id"),
                rs.getString("scope_label"),
                rs.getString("file_name"),
                rs.getString("file_sha256"),
                rs.getInt("file_size_bytes"),
                rs.getString("status"),
                rs.getInt("total_rows"),
                rs.getInt("total_products"),
                rs.getInt("succeeded_products"),
                rs.getInt("failed_products"),
                rs.getTimestamp("preview_expires_at").toInstant(),
                MasterDataQuerySupport.readUuid(rs, "created_by"),
                rs.getString("created_by_employee_id"),
                rs.getString("created_by_name"),
                rs.getTimestamp("created_at").toInstant(),
                MasterDataQuerySupport.readUuid(rs, "committed_by"),
                rs.getString("committed_by_employee_id"),
                rs.getString("committed_by_name"),
                committedAt == null ? null : committedAt.toInstant());
    }

    private static String resolveOrderBy(String sort) {
        if (sort == null || sort.isBlank()) {
            return "ib.created_at DESC, ib.id ASC";
        }
        String[] parts = sort.split(",");
        String field = parts[0].trim();
        String column = HISTORY_SORT_COLUMNS.get(field);
        if (column == null) {
            return "ib.created_at DESC, ib.id ASC";
        }
        String direction = parts.length > 1 && "asc".equalsIgnoreCase(parts[1].trim()) ? "ASC" : "DESC";
        if (parts.length == 1) {
            direction = "createdAt".equals(field) || "committedAt".equals(field) ? "DESC" : "ASC";
        }
        return column + " " + direction + " NULLS LAST, ib.id ASC";
    }

    private static String escapeLike(String value) {
        return value
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }

    private static ScopedProductRow mapScopedProduct(ResultSet rs) throws SQLException {
        return new ScopedProductRow(
                UUID.fromString(rs.getString("sc_id")),
                rs.getString("sc_number"),
                ScStatus.valueOf(rs.getString("sc_status")),
                UUID.fromString(rs.getString("sc_product_id")),
                UUID.fromString(rs.getString("product_id")),
                rs.getString("product_name"),
                rs.getInt("quantity"));
    }
}
