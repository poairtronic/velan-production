package com.velan.production.order.internal.infrastructure;

import com.velan.production.order.internal.application.ImportBatchRepository;
import com.velan.production.order.internal.domain.PurchaseOrderStatus;
import com.velan.production.order.internal.domain.ScStatus;
import java.sql.Array;
import java.sql.Connection;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcImportBatchRepository implements ImportBatchRepository {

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
                       p.is_extension, sp.quantity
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
                       p.is_extension, sp.quantity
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
                            WHERE LOWER(code) = ANY(?)
                            """);
                    ps.setArray(1, sqlArr);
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

    private static ScopedProductRow mapScopedProduct(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new ScopedProductRow(
                UUID.fromString(rs.getString("sc_id")),
                rs.getString("sc_number"),
                ScStatus.valueOf(rs.getString("sc_status")),
                UUID.fromString(rs.getString("sc_product_id")),
                UUID.fromString(rs.getString("product_id")),
                rs.getString("product_name"),
                rs.getBoolean("is_extension"),
                rs.getInt("quantity"));
    }
}
