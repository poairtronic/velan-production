package com.velan.production.engineering.internal.infrastructure;

import com.velan.production.engineering.internal.domain.InProgressProductSnapshot;
import com.velan.production.engineering.internal.domain.InProgressProductSnapshot.ProductOpStep;
import com.velan.production.engineering.internal.domain.ProcessTemplateStep;
import com.velan.production.engineering.internal.domain.TemplateApplyOutcome;
import com.velan.production.engineering.internal.domain.TemplateApplyReportItemRecord;
import com.velan.production.engineering.internal.domain.TemplateApplyReportRecord;
import com.velan.production.engineering.internal.domain.TemplateApplyRepository;
import com.velan.production.shared.persistence.MasterDataQuerySupport;
import com.velan.production.shared.persistence.PageQuery;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcTemplateApplyRepository implements TemplateApplyRepository {

    private static final String IN_PROGRESS_PRODUCTS_SQL =
            "SELECT sp.id AS sc_product_id, sp.sc_id, sh.sc_number, sp.product_id, pr.name AS product_name "
                    + "FROM sc_products sp "
                    + "JOIN sc_headers sh ON sh.id = sp.sc_id "
                    + "JOIN products pr ON pr.id = sp.product_id "
                    + "WHERE sh.status IN ('DRAFT_INTAKE', 'ACTIVE') "
                    + "  AND EXISTS ("
                    + "      SELECT 1 FROM sc_product_template_steps s "
                    + "      WHERE s.sc_product_id = sp.id AND s.source_template_id = ?"
                    + "  ) "
                    + "  AND ("
                    + "      NOT EXISTS (SELECT 1 FROM pieces p WHERE p.sc_product_id = sp.id) "
                    + "      OR EXISTS (SELECT 1 FROM pieces p WHERE p.sc_product_id = sp.id AND p.status NOT IN ('COMPLETED', 'SCRAPPED'))"
                    + "  ) "
                    + "ORDER BY sh.sc_number ASC, pr.name ASC";

    private static final String PRODUCT_STEPS_FOR_TEMPLATE_SQL =
            "SELECT s.id AS snapshot_step_id, s.sc_product_id, s.step_order, s.operation_id, "
                    + "       COALESCE(o.code, '') AS operation_code, "
                    + "       ("
                    + "           EXISTS (SELECT 1 FROM piece_operations po WHERE po.snapshot_step_id = s.id AND po.status <> 'PENDING') "
                    + "           OR EXISTS (SELECT 1 FROM operator_values ov WHERE ov.snapshot_step_id = s.id) "
                    + "           OR EXISTS (SELECT 1 FROM measurement_values mv WHERE mv.snapshot_step_id = s.id)"
                    + "       ) AS started "
                    + "FROM sc_product_template_steps s "
                    + "LEFT JOIN operations o ON o.id = s.operation_id "
                    + "WHERE s.node_type = 'OPERATION' "
                    + "  AND s.is_extra_process = FALSE "
                    + "  AND s.sc_product_id IN ("
                    + "      SELECT sp.id FROM sc_products sp "
                    + "      JOIN sc_headers sh ON sh.id = sp.sc_id "
                    + "      WHERE sh.status IN ('DRAFT_INTAKE', 'ACTIVE') "
                    + "        AND EXISTS (SELECT 1 FROM sc_product_template_steps s2 WHERE s2.sc_product_id = sp.id AND s2.source_template_id = ?) "
                    + "        AND (NOT EXISTS (SELECT 1 FROM pieces p WHERE p.sc_product_id = sp.id) "
                    + "             OR EXISTS (SELECT 1 FROM pieces p WHERE p.sc_product_id = sp.id AND p.status NOT IN ('COMPLETED', 'SCRAPPED')))"
                    + "  ) "
                    + "ORDER BY s.sc_product_id, s.step_order ASC";

    private final JdbcTemplate jdbcTemplate;

    public JdbcTemplateApplyRepository(ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        this.jdbcTemplate = jdbcTemplateProvider.getIfAvailable();
    }

    @Override
    public List<InProgressProductSnapshot> findInProgressProductsForTemplate(UUID templateId) {
        if (jdbcTemplate == null || templateId == null) {
            return List.of();
        }
        Map<UUID, ProductHeader> headers = new LinkedHashMap<>();
        jdbcTemplate.query(IN_PROGRESS_PRODUCTS_SQL, rs -> {
            UUID scProductId = MasterDataQuerySupport.readUuid(rs, "sc_product_id");
            headers.put(scProductId, new ProductHeader(
                    MasterDataQuerySupport.readUuid(rs, "sc_id"),
                    rs.getString("sc_number"),
                    scProductId,
                    MasterDataQuerySupport.readUuid(rs, "product_id"),
                    rs.getString("product_name")));
        }, templateId);

        if (headers.isEmpty()) {
            return List.of();
        }

        Map<UUID, List<ProductOpStep>> stepsByProduct = new HashMap<>();
        jdbcTemplate.query(PRODUCT_STEPS_FOR_TEMPLATE_SQL, rs -> {
            UUID scProductId = MasterDataQuerySupport.readUuid(rs, "sc_product_id");
            List<ProductOpStep> list = stepsByProduct.computeIfAbsent(scProductId, k -> new ArrayList<>());
            int ordinal = list.size() + 1;
            list.add(new ProductOpStep(
                    MasterDataQuerySupport.readUuid(rs, "snapshot_step_id"),
                    rs.getInt("step_order"),
                    ordinal,
                    MasterDataQuerySupport.readUuid(rs, "operation_id"),
                    rs.getString("operation_code"),
                    rs.getBoolean("started")));
        }, templateId);

        List<InProgressProductSnapshot> result = new ArrayList<>(headers.size());
        for (ProductHeader h : headers.values()) {
            result.add(new InProgressProductSnapshot(
                    h.scId(),
                    h.scNumber(),
                    h.scProductId(),
                    h.productId(),
                    h.productName(),
                    stepsByProduct.getOrDefault(h.scProductId(), List.of())));
        }
        return result;
    }

    @Override
    public Optional<InProgressProductSnapshot> lockAndLoadInProgressProduct(UUID scProductId, UUID templateId) {
        if (jdbcTemplate == null || scProductId == null) {
            return Optional.empty();
        }
        List<ProductHeader> locked = jdbcTemplate.query(
                "SELECT sp.id AS sc_product_id, sp.sc_id, sh.sc_number, sp.product_id, pr.name AS product_name "
                        + "FROM sc_products sp "
                        + "JOIN sc_headers sh ON sh.id = sp.sc_id "
                        + "JOIN products pr ON pr.id = sp.product_id "
                        + "WHERE sp.id = ? "
                        + "  AND sh.status IN ('DRAFT_INTAKE', 'ACTIVE') "
                        + "  AND (NOT EXISTS (SELECT 1 FROM pieces p WHERE p.sc_product_id = sp.id) "
                        + "       OR EXISTS (SELECT 1 FROM pieces p WHERE p.sc_product_id = sp.id AND p.status NOT IN ('COMPLETED', 'SCRAPPED'))) "
                        + "FOR UPDATE OF sp",
                (rs, rowNum) -> new ProductHeader(
                        MasterDataQuerySupport.readUuid(rs, "sc_id"),
                        rs.getString("sc_number"),
                        MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                        MasterDataQuerySupport.readUuid(rs, "product_id"),
                        rs.getString("product_name")),
                scProductId);
        if (locked.isEmpty()) {
            return Optional.empty();
        }
        ProductHeader h = locked.getFirst();
        List<ProductOpStep> steps = new ArrayList<>();
        jdbcTemplate.query(
                "SELECT s.id AS snapshot_step_id, s.step_order, s.operation_id, COALESCE(o.code, '') AS operation_code, "
                        + "       (EXISTS (SELECT 1 FROM piece_operations po WHERE po.snapshot_step_id = s.id AND po.status <> 'PENDING') "
                        + "        OR EXISTS (SELECT 1 FROM operator_values ov WHERE ov.snapshot_step_id = s.id) "
                        + "        OR EXISTS (SELECT 1 FROM measurement_values mv WHERE mv.snapshot_step_id = s.id)) AS started "
                        + "FROM sc_product_template_steps s "
                        + "LEFT JOIN operations o ON o.id = s.operation_id "
                        + "WHERE s.sc_product_id = ? AND s.node_type = 'OPERATION' AND s.is_extra_process = FALSE "
                        + "ORDER BY s.step_order ASC",
                rs -> {
                    int ordinal = steps.size() + 1;
                    steps.add(new ProductOpStep(
                            MasterDataQuerySupport.readUuid(rs, "snapshot_step_id"),
                            rs.getInt("step_order"),
                            ordinal,
                            MasterDataQuerySupport.readUuid(rs, "operation_id"),
                            rs.getString("operation_code"),
                            rs.getBoolean("started")));
                },
                scProductId);
        return Optional.of(new InProgressProductSnapshot(
                h.scId(), h.scNumber(), h.scProductId(), h.productId(), h.productName(), steps));
    }

    @Override
    public void applyUnlockedTailToProduct(
            UUID scId,
            UUID scProductId,
            UUID templateId,
            int maxStartedOrdinal,
            List<ProcessTemplateStep> newTemplateSteps) {

        List<AllStepRow> allRows = jdbcTemplate.query(
                "SELECT id, step_order, node_type, is_extra_process "
                        + "FROM sc_product_template_steps "
                        + "WHERE sc_product_id = ? "
                        + "ORDER BY step_order ASC",
                (rs, rowNum) -> new AllStepRow(
                        MasterDataQuerySupport.readUuid(rs, "id"),
                        rs.getInt("step_order"),
                        rs.getString("node_type"),
                        rs.getBoolean("is_extra_process")),
                scProductId);

        List<UUID> unlockedTailStepIds = new ArrayList<>();
        List<UUID> keptStepIds = new ArrayList<>();
        int opOrdinal = 0;
        for (AllStepRow row : allRows) {
            boolean isTemplateOp = "OPERATION".equals(row.nodeType()) && !row.isExtraProcess();
            if (isTemplateOp) {
                opOrdinal++;
                if (opOrdinal > maxStartedOrdinal) {
                    unlockedTailStepIds.add(row.id());
                    continue;
                }
            }
            keptStepIds.add(row.id());
        }

        // Remove unlocked PENDING piece_operations and unlocked snapshot steps in one round trip
        if (!unlockedTailStepIds.isEmpty()) {
            String placeholders = String.join(",", unlockedTailStepIds.stream().map(id -> "?").toList());
            Object[] idsArr = new Object[unlockedTailStepIds.size() * 2];
            for (int i = 0; i < unlockedTailStepIds.size(); i++) {
                UUID uid = unlockedTailStepIds.get(i);
                idsArr[i] = uid;
                idsArr[unlockedTailStepIds.size() + i] = uid;
            }
            jdbcTemplate.update(
                    "WITH del_po AS ("
                            + "    DELETE FROM piece_operations "
                            + "    WHERE snapshot_step_id IN (" + placeholders + ") AND status = 'PENDING'"
                            + ") "
                            + "DELETE FROM sc_product_template_steps WHERE id IN (" + placeholders + ")",
                    idsArr);
        }

        // Compact kept rows to step_order 1..keptStepIds.size() only if any step_order is out of sequence
        int nextOrder = 1;
        List<Object[]> compactBatch = new ArrayList<>();
        for (AllStepRow row : allRows) {
            if (keptStepIds.contains(row.id())) {
                if (row.stepOrder() != nextOrder) {
                    compactBatch.add(new Object[]{nextOrder, row.id()});
                }
                nextOrder++;
            }
        }
        if (!compactBatch.isEmpty()) {
            jdbcTemplate.batchUpdate(
                    "UPDATE sc_product_template_steps SET step_order = ? WHERE id = ?",
                    compactBatch);
        }

        // Insert new unlocked tail steps in a single multi-row INSERT
        List<UUID> newSnapshotStepIds = new ArrayList<>();
        if (maxStartedOrdinal < newTemplateSteps.size()) {
            int count = newTemplateSteps.size() - maxStartedOrdinal;
            StringBuilder valuesSql = new StringBuilder();
            List<Object> params = new ArrayList<>(count * 9);
            for (int i = maxStartedOrdinal; i < newTemplateSteps.size(); i++) {
                ProcessTemplateStep ts = newTemplateSteps.get(i);
                UUID snapId = UUID.randomUUID();
                newSnapshotStepIds.add(snapId);
                if (!valuesSql.isEmpty()) {
                    valuesSql.append(", ");
                }
                valuesSql.append("(?, ?, ?, ?, ?, ?, ?, ?, ?)");
                params.add(snapId);
                params.add(scId);
                params.add(scProductId);
                params.add(templateId);
                params.add(ts.id());
                params.add(nextOrder++);
                params.add("OPERATION");
                params.add(ts.operationId());
                params.add(false);
            }
            jdbcTemplate.update(
                    "INSERT INTO sc_product_template_steps "
                            + "(id, sc_id, sc_product_id, source_template_id, source_template_step_id, "
                            + " step_order, node_type, operation_id, is_extra_process) "
                            + "VALUES " + valuesSql,
                    params.toArray());
        }

        // If non-scrapped pieces exist, create PENDING piece_operations in one INSERT ... SELECT statement
        if (!newSnapshotStepIds.isEmpty()) {
            StringBuilder snapValues = new StringBuilder();
            List<Object> poParams = new ArrayList<>(2 + newSnapshotStepIds.size());
            poParams.add(scId);
            for (UUID snapStepId : newSnapshotStepIds) {
                if (!snapValues.isEmpty()) {
                    snapValues.append(", ");
                }
                snapValues.append("(?::uuid)");
                poParams.add(snapStepId.toString());
            }
            poParams.add(scProductId);
            jdbcTemplate.update(
                    "INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) "
                            + "SELECT gen_random_uuid(), ?, p.id, v.snap_id, 1, 'PENDING' "
                            + "FROM pieces p "
                            + "CROSS JOIN (VALUES " + snapValues + ") AS v(snap_id) "
                            + "WHERE p.sc_product_id = ? AND p.status <> 'SCRAPPED'",
                    poParams.toArray());
        }
    }

    @Override
    public Optional<TemplateApplyReportRecord> findReportByTemplateAndToken(UUID templateId, String previewToken) {
        if (jdbcTemplate == null || templateId == null || previewToken == null) {
            return Optional.empty();
        }
        List<TemplateApplyReportRecord> rows = jdbcTemplate.query(
                "SELECT id, template_id, template_version, preview_token, applied_by, applied_at, "
                        + "total_count, updated_count, skipped_count, failed_count "
                        + "FROM template_apply_reports WHERE template_id = ? AND preview_token = ?",
                (rs, rowNum) -> mapReportHeader(rs, List.of()),
                templateId,
                previewToken);
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        TemplateApplyReportRecord header = rows.getFirst();
        return Optional.of(withItems(header, findReportItems(header.id())));
    }

    @Override
    public Optional<TemplateApplyReportRecord> findReportById(UUID templateId, UUID reportId) {
        if (jdbcTemplate == null || templateId == null || reportId == null) {
            return Optional.empty();
        }
        List<TemplateApplyReportRecord> rows = jdbcTemplate.query(
                "SELECT id, template_id, template_version, preview_token, applied_by, applied_at, "
                        + "total_count, updated_count, skipped_count, failed_count "
                        + "FROM template_apply_reports WHERE id = ? AND template_id = ?",
                (rs, rowNum) -> mapReportHeader(rs, List.of()),
                reportId,
                templateId);
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        TemplateApplyReportRecord header = rows.getFirst();
        return Optional.of(withItems(header, findReportItems(header.id())));
    }

    @Override
    public PageQuery.PageResult<TemplateApplyReportRecord> findReportsPage(UUID templateId, PageQuery pageQuery) {
        if (jdbcTemplate == null || templateId == null) {
            return new PageQuery.PageResult<>(List.of(), pageQuery.page(), pageQuery.size(), 0L, 0);
        }
        Long totalObj = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM template_apply_reports WHERE template_id = ?",
                Long.class,
                templateId);
        long total = totalObj == null ? 0L : totalObj;
        List<TemplateApplyReportRecord> items = jdbcTemplate.query(
                "SELECT id, template_id, template_version, preview_token, applied_by, applied_at, "
                        + "total_count, updated_count, skipped_count, failed_count "
                        + "FROM template_apply_reports "
                        + "WHERE template_id = ? "
                        + "ORDER BY applied_at DESC "
                        + "LIMIT ? OFFSET ?",
                (rs, rowNum) -> mapReportHeader(rs, List.of()),
                templateId,
                pageQuery.size(),
                (long) pageQuery.page() * pageQuery.size());
        int totalPages = total == 0 ? 0 : (int) Math.ceil((double) total / pageQuery.size());
        return new PageQuery.PageResult<>(items, pageQuery.page(), pageQuery.size(), total, totalPages);
    }

    @Override
    public void insertReportHeader(TemplateApplyReportRecord report) {
        jdbcTemplate.update(
                "INSERT INTO template_apply_reports "
                        + "(id, template_id, template_version, preview_token, applied_by, applied_at, "
                        + " total_count, updated_count, skipped_count, failed_count) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                report.id(),
                report.templateId(),
                report.templateVersion(),
                report.previewToken(),
                report.appliedBy(),
                Timestamp.from(report.appliedAt()),
                report.totalCount(),
                report.updatedCount(),
                report.skippedCount(),
                report.failedCount());
    }

    @Override
    public void insertReportItem(TemplateApplyReportItemRecord item) {
        jdbcTemplate.update(
                "INSERT INTO template_apply_report_items "
                        + "(id, report_id, sc_id, sc_number, sc_product_id, product_id, product_name, "
                        + " outcome, max_started_step_order, reason) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                item.id(),
                item.reportId(),
                item.scId(),
                item.scNumber(),
                item.scProductId(),
                item.productId(),
                item.productName(),
                item.outcome().name(),
                item.maxStartedStepOrder(),
                item.reason());
    }

    @Override
    public void batchInsertReportItems(List<TemplateApplyReportItemRecord> items) {
        if (jdbcTemplate == null || items == null || items.isEmpty()) {
            return;
        }
        final int chunkSize = 200;
        for (int start = 0; start < items.size(); start += chunkSize) {
            List<TemplateApplyReportItemRecord> chunk = items.subList(
                    start, Math.min(start + chunkSize, items.size()));
            StringBuilder valuesSql = new StringBuilder();
            List<Object> params = new ArrayList<>(chunk.size() * 10);
            for (TemplateApplyReportItemRecord item : chunk) {
                if (!valuesSql.isEmpty()) {
                    valuesSql.append(", ");
                }
                valuesSql.append("(?, ?, ?, ?, ?, ?, ?, ?, ?, ?)");
                params.add(item.id());
                params.add(item.reportId());
                params.add(item.scId());
                params.add(item.scNumber());
                params.add(item.scProductId());
                params.add(item.productId());
                params.add(item.productName());
                params.add(item.outcome().name());
                params.add(item.maxStartedStepOrder());
                params.add(item.reason());
            }
            jdbcTemplate.update(
                    "INSERT INTO template_apply_report_items "
                            + "(id, report_id, sc_id, sc_number, sc_product_id, product_id, product_name, "
                            + " outcome, max_started_step_order, reason) "
                            + "VALUES " + valuesSql,
                    params.toArray());
        }
    }

    @Override
    public void batchInsertReportItems(List<TemplateApplyReportItemRecord> items) {
        if (items == null || items.isEmpty()) {
            return;
        }
        jdbcTemplate.batchUpdate(
                "INSERT INTO template_apply_report_items "
                        + "(id, report_id, sc_id, sc_number, sc_product_id, product_id, product_name, "
                        + " outcome, max_started_step_order, reason) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                items,
                items.size(),
                (ps, item) -> {
                    ps.setObject(1, item.id());
                    ps.setObject(2, item.reportId());
                    ps.setObject(3, item.scId());
                    ps.setString(4, item.scNumber());
                    ps.setObject(5, item.scProductId());
                    ps.setObject(6, item.productId());
                    ps.setString(7, item.productName());
                    ps.setString(8, item.outcome().name());
                    if (item.maxStartedStepOrder() != null) {
                        ps.setInt(9, item.maxStartedStepOrder());
                    } else {
                        ps.setNull(9, java.sql.Types.INTEGER);
                    }
                    ps.setString(10, item.reason());
                });
    }

    @Override
    public void updateReportCounts(UUID reportId, int updatedCount, int skippedCount, int failedCount) {
        jdbcTemplate.update(
                "UPDATE template_apply_reports SET updated_count = ?, skipped_count = ?, failed_count = ? WHERE id = ?",
                updatedCount,
                skippedCount,
                failedCount,
                reportId);
    }

    private List<TemplateApplyReportItemRecord> findReportItems(UUID reportId) {
        return jdbcTemplate.query(
                "SELECT id, report_id, sc_id, sc_number, sc_product_id, product_id, product_name, "
                        + "outcome, max_started_step_order, reason "
                        + "FROM template_apply_report_items "
                        + "WHERE report_id = ? "
                        + "ORDER BY sc_number ASC, product_name ASC",
                (rs, rowNum) -> new TemplateApplyReportItemRecord(
                        MasterDataQuerySupport.readUuid(rs, "id"),
                        MasterDataQuerySupport.readUuid(rs, "report_id"),
                        MasterDataQuerySupport.readUuid(rs, "sc_id"),
                        rs.getString("sc_number"),
                        MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                        MasterDataQuerySupport.readUuid(rs, "product_id"),
                        rs.getString("product_name"),
                        TemplateApplyOutcome.valueOf(rs.getString("outcome")),
                        rs.getObject("max_started_step_order", Integer.class),
                        rs.getString("reason")),
                reportId);
    }

    private static TemplateApplyReportRecord mapReportHeader(
            java.sql.ResultSet rs, List<TemplateApplyReportItemRecord> items) throws java.sql.SQLException {
        return new TemplateApplyReportRecord(
                MasterDataQuerySupport.readUuid(rs, "id"),
                MasterDataQuerySupport.readUuid(rs, "template_id"),
                rs.getLong("template_version"),
                rs.getString("preview_token"),
                MasterDataQuerySupport.readUuid(rs, "applied_by"),
                rs.getTimestamp("applied_at").toInstant(),
                rs.getInt("total_count"),
                rs.getInt("updated_count"),
                rs.getInt("skipped_count"),
                rs.getInt("failed_count"),
                items);
    }

    private static TemplateApplyReportRecord withItems(
            TemplateApplyReportRecord h, List<TemplateApplyReportItemRecord> items) {
        return new TemplateApplyReportRecord(
                h.id(), h.templateId(), h.templateVersion(), h.previewToken(),
                h.appliedBy(), h.appliedAt(), h.totalCount(),
                h.updatedCount(), h.skippedCount(), h.failedCount(), items);
    }

    private record ProductHeader(UUID scId, String scNumber, UUID scProductId, UUID productId, String productName) {
    }

    private record AllStepRow(UUID id, int stepOrder, String nodeType, boolean isExtraProcess) {
    }
}
