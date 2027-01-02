package com.velan.production.order.internal.infrastructure;

import com.velan.production.order.api.PieceDetailResponse;
import com.velan.production.order.api.ProductSnapshotStepResponse;
import com.velan.production.order.api.PurchaseOrderDetailResponse;
import com.velan.production.order.api.PurchaseOrderSummaryResponse;
import com.velan.production.order.api.SelectedTemplateSummary;
import com.velan.production.order.api.SizeCardDetailResponse;
import com.velan.production.order.api.SizeCardProductResponse;
import com.velan.production.order.api.SizeCardSummaryResponse;
import com.velan.production.order.internal.application.OrderRepository;
import com.velan.production.order.internal.application.RmRevisionPlanner;
import com.velan.production.order.internal.domain.IntakeSource;
import com.velan.production.order.internal.domain.PieceGenerationConstants;
import com.velan.production.order.internal.domain.PieceGenerationPlanner;
import com.velan.production.order.internal.domain.PurchaseOrder;
import com.velan.production.order.internal.domain.PurchaseOrderStatus;
import com.velan.production.order.internal.domain.RmRevisionSource;
import com.velan.production.order.internal.domain.RmRevisionStatus;
import com.velan.production.order.internal.domain.ScStatus;
import com.velan.production.order.internal.domain.SetHalf;
import com.velan.production.order.internal.domain.SizeCardHeader;
import com.velan.production.order.internal.domain.SizeCardProduct;
import com.velan.production.shared.persistence.MasterDataQuerySupport;
import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.vendor.api.domain.VendorDcStatus;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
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
public class JdbcOrderRepository implements OrderRepository {

    private static final Map<String, String> PO_SORT_COLUMNS = Map.of(
            "poNumber", "po.po_number",
            "status", "po.status",
            "createdAt", "po.created_at",
            "updatedAt", "po.updated_at");

    private static final Map<String, String> SC_SORT_COLUMNS = Map.of(
            "scNumber", "sh.sc_number",
            "poNumber", "po.po_number",
            "status", "sh.status",
            "source", "sh.source",
            "createdAt", "sh.created_at",
            "updatedAt", "sh.updated_at");

    private final JdbcTemplate jdbcTemplate;

    public JdbcOrderRepository(ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        this.jdbcTemplate = jdbcTemplateProvider.getIfAvailable();
    }

    @Override
    public boolean existsPurchaseOrderByNumberNormalized(String poNumber) {
        Boolean exists = jdbcTemplate.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM purchase_orders WHERE LOWER(TRIM(po_number)) = LOWER(TRIM(?)))",
                Boolean.class,
                poNumber);
        return Boolean.TRUE.equals(exists);
    }

    @Override
    public Optional<PurchaseOrder> findPurchaseOrderById(UUID poId) {
        List<PurchaseOrder> rows = jdbcTemplate.query(
                "SELECT id, po_number, source, rm_po_ref, status, cancel_reason, cancelled_by, cancelled_at, "
                        + "version, created_by, created_at, updated_at "
                        + "FROM purchase_orders WHERE id = ?",
                (rs, rowNum) -> mapPurchaseOrder(rs),
                poId);
        return rows.stream().findFirst();
    }

    @Override
    public Optional<PurchaseOrder> lockPurchaseOrderForUpdate(UUID poId) {
        List<PurchaseOrder> rows = jdbcTemplate.query(
                "SELECT id, po_number, source, rm_po_ref, status, cancel_reason, cancelled_by, cancelled_at, "
                        + "version, created_by, created_at, updated_at "
                        + "FROM purchase_orders WHERE id = ? FOR UPDATE",
                (rs, rowNum) -> mapPurchaseOrder(rs),
                poId);
        return rows.stream().findFirst();
    }

    @Override
    public long countNonCancelledSizeCardsByPoId(UUID poId) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM sc_headers WHERE po_id = ? AND status <> 'CANCELLED'",
                Long.class,
                poId);
        return count == null ? 0L : count;
    }

    @Override
    public void insertPurchaseOrder(PurchaseOrder po) {
        jdbcTemplate.update(
                "INSERT INTO purchase_orders "
                        + "(id, po_number, source, rm_po_ref, status, cancel_reason, cancelled_by, cancelled_at, "
                        + "version, created_by, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                po.id(),
                po.poNumber(),
                po.source().name(),
                po.rmPoRef(),
                po.status().name(),
                po.cancelReason(),
                po.cancelledBy(),
                po.cancelledAt() == null ? null : Timestamp.from(po.cancelledAt()),
                po.version(),
                po.createdBy(),
                Timestamp.from(po.createdAt()),
                Timestamp.from(po.updatedAt()));
    }

    @Override
    public PageQuery.PageResult<PurchaseOrderSummaryResponse> listPurchaseOrders(
            PageQuery pageQuery, PurchaseOrderStatus status, String q) {
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> params = new ArrayList<>();
        if (status != null) {
            where.append(" AND po.status = ?");
            params.add(status.name());
        }
        if (q != null && !q.isBlank()) {
            String pattern = "%" + escapeLike(q.trim().toLowerCase()) + "%";
            where.append(" AND (LOWER(po.po_number) LIKE ? ESCAPE '\\' OR EXISTS ("
                    + "SELECT 1 FROM sc_headers sh_q WHERE sh_q.po_id = po.id "
                    + "AND LOWER(sh_q.sc_number) LIKE ? ESCAPE '\\'))");
            params.add(pattern);
            params.add(pattern);
        }

        Long totalObj = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM purchase_orders po" + where,
                Long.class,
                params.toArray());
        long total = totalObj == null ? 0L : totalObj;

        String orderBy = resolveOrderBy(pageQuery.sort(), PO_SORT_COLUMNS, "po.created_at DESC, po.id ASC", "po.id");
        List<Object> pageParams = new ArrayList<>(params);
        pageParams.add(pageQuery.size());
        pageParams.add((long) pageQuery.page() * pageQuery.size());

        List<PurchaseOrderSummaryResponse> items = jdbcTemplate.query(
                "SELECT po.id, po.po_number, po.source, po.status, po.version, po.created_by, po.created_at, po.updated_at, "
                        + "       COALESCE(sc_cnt.cnt, 0) AS size_card_count "
                        + "FROM purchase_orders po "
                        + "LEFT JOIN ("
                        + "    SELECT po_id, COUNT(*) AS cnt FROM sc_headers WHERE status <> 'CANCELLED' GROUP BY po_id"
                        + ") sc_cnt ON sc_cnt.po_id = po.id "
                        + where
                        + " ORDER BY " + orderBy + " LIMIT ? OFFSET ?",
                (rs, rowNum) -> new PurchaseOrderSummaryResponse(
                        MasterDataQuerySupport.readUuid(rs, "id"),
                        rs.getString("po_number"),
                        IntakeSource.valueOf(rs.getString("source")),
                        PurchaseOrderStatus.valueOf(rs.getString("status")),
                        rs.getLong("size_card_count"),
                        rs.getLong("version"),
                        MasterDataQuerySupport.readUuid(rs, "created_by"),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("updated_at").toInstant()),
                pageParams.toArray());

        int totalPages = total == 0 ? 0 : (int) Math.ceil((double) total / pageQuery.size());
        return new PageQuery.PageResult<>(items, pageQuery.page(), pageQuery.size(), total, totalPages);
    }

    @Override
    public Optional<PurchaseOrderDetailResponse> findPurchaseOrderDetail(UUID poId) {
        Optional<PurchaseOrder> poOpt = findPurchaseOrderById(poId);
        if (poOpt.isEmpty()) {
            return Optional.empty();
        }
        PurchaseOrder po = poOpt.get();
        List<SizeCardSummaryResponse> sizeCards = jdbcTemplate.query(
                "SELECT sh.id, sh.sc_number, sh.po_id, ? AS po_number, sh.source, sh.status, "
                        + "       sh.version, sh.created_by, sh.created_at, sh.updated_at, "
                        + "       COALESCE(sp_cnt.cnt, 0) AS product_count "
                        + "FROM sc_headers sh "
                        + "LEFT JOIN ("
                        + "    SELECT sc_id, COUNT(*) AS cnt FROM sc_products GROUP BY sc_id"
                        + ") sp_cnt ON sp_cnt.sc_id = sh.id "
                        + "WHERE sh.po_id = ? "
                        + "ORDER BY sh.created_at DESC, sh.id ASC",
                (rs, rowNum) -> new SizeCardSummaryResponse(
                        MasterDataQuerySupport.readUuid(rs, "id"),
                        rs.getString("sc_number"),
                        MasterDataQuerySupport.readUuid(rs, "po_id"),
                        rs.getString("po_number"),
                        IntakeSource.valueOf(rs.getString("source")),
                        ScStatus.valueOf(rs.getString("status")),
                        rs.getLong("product_count"),
                        rs.getLong("version"),
                        MasterDataQuerySupport.readUuid(rs, "created_by"),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("updated_at").toInstant()),
                po.poNumber(),
                poId);

        long nonCancelledCount = sizeCards.stream()
                .filter(sc -> sc.status() != ScStatus.CANCELLED)
                .count();

        return Optional.of(new PurchaseOrderDetailResponse(
                po.id(),
                po.poNumber(),
                po.source(),
                po.rmPoRef(),
                po.status(),
                po.cancelReason(),
                po.cancelledBy(),
                po.cancelledAt(),
                nonCancelledCount,
                po.version(),
                po.createdBy(),
                po.createdAt(),
                po.updatedAt(),
                sizeCards));
    }

    @Override
    public boolean existsSizeCardByNumberNormalized(String scNumber) {
        Boolean exists = jdbcTemplate.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM sc_headers WHERE LOWER(TRIM(sc_number)) = LOWER(TRIM(?)))",
                Boolean.class,
                scNumber);
        return Boolean.TRUE.equals(exists);
    }

    @Override
    public Optional<SizeCardHeader> findSizeCardById(UUID scId) {
        List<SizeCardHeader> rows = jdbcTemplate.query(
                "SELECT id, sc_number, po_id, source, status, rm_sc_ref, cancel_reason, cancelled_by, cancelled_at, "
                        + "version, created_by, created_at, updated_at "
                        + "FROM sc_headers WHERE id = ?",
                (rs, rowNum) -> mapSizeCardHeader(rs),
                scId);
        return rows.stream().findFirst();
    }

    @Override
    public Optional<SizeCardHeader> lockSizeCardForUpdate(UUID scId) {
        List<SizeCardHeader> rows = jdbcTemplate.query(
                "SELECT id, sc_number, po_id, source, status, rm_sc_ref, cancel_reason, cancelled_by, cancelled_at, "
                        + "version, created_by, created_at, updated_at "
                        + "FROM sc_headers WHERE id = ? FOR UPDATE",
                (rs, rowNum) -> mapSizeCardHeader(rs),
                scId);
        return rows.stream().findFirst();
    }

    @Override
    public long countProductsByScId(UUID scId) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM sc_products WHERE sc_id = ?",
                Long.class,
                scId);
        return count == null ? 0L : count;
    }

    @Override
    public boolean hasPiecesForSizeCard(UUID scId) {
        Boolean exists = jdbcTemplate.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM pieces WHERE sc_id = ?)",
                Boolean.class,
                scId);
        return Boolean.TRUE.equals(exists);
    }

    @Override
    public boolean hasPiecesForProduct(UUID scProductId) {
        Boolean exists = jdbcTemplate.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM pieces WHERE sc_product_id = ?)",
                Boolean.class,
                scProductId);
        return Boolean.TRUE.equals(exists);
    }

    @Override
    public void insertSizeCard(SizeCardHeader sc) {
        jdbcTemplate.update(
                "INSERT INTO sc_headers "
                        + "(id, sc_number, po_id, source, status, rm_sc_ref, cancel_reason, cancelled_by, cancelled_at, "
                        + "version, created_by, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                sc.id(),
                sc.scNumber(),
                sc.poId(),
                sc.source().name(),
                sc.status().name(),
                sc.rmScRef(),
                sc.cancelReason(),
                sc.cancelledBy(),
                sc.cancelledAt() == null ? null : Timestamp.from(sc.cancelledAt()),
                sc.version(),
                sc.createdBy(),
                Timestamp.from(sc.createdAt()),
                Timestamp.from(sc.updatedAt()));
    }

    @Override
    public PageQuery.PageResult<SizeCardSummaryResponse> listSizeCards(
            PageQuery pageQuery, ScStatus status, UUID poId, IntakeSource source, String q) {
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> params = new ArrayList<>();
        if (status != null) {
            where.append(" AND sh.status = ?");
            params.add(status.name());
        }
        if (poId != null) {
            where.append(" AND sh.po_id = ?");
            params.add(poId);
        }
        if (source != null) {
            where.append(" AND sh.source = ?");
            params.add(source.name());
        }
        if (q != null && !q.isBlank()) {
            String pattern = "%" + escapeLike(q.trim().toLowerCase()) + "%";
            where.append(" AND (LOWER(sh.sc_number) LIKE ? ESCAPE '\\' OR LOWER(COALESCE(po.po_number, '')) LIKE ? ESCAPE '\\')");
            params.add(pattern);
            params.add(pattern);
        }

        Long totalObj = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM sc_headers sh LEFT JOIN purchase_orders po ON po.id = sh.po_id" + where,
                Long.class,
                params.toArray());
        long total = totalObj == null ? 0L : totalObj;

        String orderBy = resolveOrderBy(pageQuery.sort(), SC_SORT_COLUMNS, "sh.created_at DESC, sh.id ASC", "sh.id");
        List<Object> pageParams = new ArrayList<>(params);
        pageParams.add(pageQuery.size());
        pageParams.add((long) pageQuery.page() * pageQuery.size());

        List<SizeCardSummaryResponse> items = jdbcTemplate.query(
                "SELECT sh.id, sh.sc_number, sh.po_id, po.po_number, sh.source, sh.status, "
                        + "       sh.version, sh.created_by, sh.created_at, sh.updated_at, "
                        + "       COALESCE(sp_cnt.cnt, 0) AS product_count "
                        + "FROM sc_headers sh "
                        + "LEFT JOIN purchase_orders po ON po.id = sh.po_id "
                        + "LEFT JOIN ("
                        + "    SELECT sc_id, COUNT(*) AS cnt FROM sc_products GROUP BY sc_id"
                        + ") sp_cnt ON sp_cnt.sc_id = sh.id "
                        + where
                        + " ORDER BY " + orderBy + " LIMIT ? OFFSET ?",
                (rs, rowNum) -> new SizeCardSummaryResponse(
                        MasterDataQuerySupport.readUuid(rs, "id"),
                        rs.getString("sc_number"),
                        MasterDataQuerySupport.readUuid(rs, "po_id"),
                        rs.getString("po_number"),
                        IntakeSource.valueOf(rs.getString("source")),
                        ScStatus.valueOf(rs.getString("status")),
                        rs.getLong("product_count"),
                        rs.getLong("version"),
                        MasterDataQuerySupport.readUuid(rs, "created_by"),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("updated_at").toInstant()),
                pageParams.toArray());

        int totalPages = total == 0 ? 0 : (int) Math.ceil((double) total / pageQuery.size());
        return new PageQuery.PageResult<>(items, pageQuery.page(), pageQuery.size(), total, totalPages);
    }

    @Override
    public Optional<SizeCardDetailResponse> findSizeCardDetail(UUID scId) {
        List<SizeCardHeaderWithPo> headers = jdbcTemplate.query(
                "SELECT sh.id, sh.sc_number, sh.po_id, po.po_number, sh.source, sh.status, sh.rm_sc_ref, "
                        + "       sh.cancel_reason, sh.cancelled_by, sh.cancelled_at, sh.version, "
                        + "       sh.created_by, sh.created_at, sh.updated_at "
                        + "FROM sc_headers sh "
                        + "LEFT JOIN purchase_orders po ON po.id = sh.po_id "
                        + "WHERE sh.id = ?",
                (rs, rowNum) -> new SizeCardHeaderWithPo(
                        mapSizeCardHeader(rs),
                        rs.getString("po_number")),
                scId);
        if (headers.isEmpty()) {
            return Optional.empty();
        }
        SizeCardHeaderWithPo row = headers.getFirst();
        SizeCardHeader sc = row.header();
        List<SizeCardProductResponse> products = findSizeCardProductsByScId(scId);

        return Optional.of(new SizeCardDetailResponse(
                sc.id(),
                sc.scNumber(),
                sc.poId(),
                row.poNumber(),
                sc.source(),
                sc.status(),
                sc.rmScRef(),
                sc.cancelReason(),
                sc.cancelledBy(),
                sc.cancelledAt(),
                sc.version(),
                sc.createdBy(),
                sc.createdAt(),
                sc.updatedAt(),
                products));
    }

    @Override
    public Optional<ProductRow> findProductByNormalizedName(String normalizedName) {
        List<ProductRow> rows = jdbcTemplate.query(
                "SELECT id, name, active FROM products WHERE LOWER(REGEXP_REPLACE(name, '\\s+', '', 'g')) = ?",
                (rs, rowNum) -> new ProductRow(
                        MasterDataQuerySupport.readUuid(rs, "id"),
                        rs.getString("name"),
                        rs.getBoolean("active")),
                normalizedName);
        return rows.stream().findFirst();
    }

    @Override
    public void insertProduct(UUID id, String name, Instant now) {
        Timestamp ts = Timestamp.from(now);
        jdbcTemplate.update(
                "INSERT INTO products (id, name, active, created_at, updated_at) VALUES (?, ?, TRUE, ?, ?)",
                id,
                name,
                ts,
                ts);
    }

    @Override
    public Optional<ProductExtensionRow> lockProductByIdForUpdate(UUID productId) {
        List<ProductExtensionRow> rows = jdbcTemplate.query(
                "SELECT id, name, active, is_extension, updated_at FROM products WHERE id = ? FOR UPDATE",
                (rs, rowNum) -> new ProductExtensionRow(
                        MasterDataQuerySupport.readUuid(rs, "id"),
                        rs.getString("name"),
                        rs.getBoolean("active"),
                        rs.getBoolean("is_extension"),
                        rs.getTimestamp("updated_at").toInstant()),
                productId);
        return rows.stream().findFirst();
    }

    @Override
    public boolean existsDynamicValuesForProduct(UUID productId) {
        Boolean exists = jdbcTemplate.queryForObject(
                "SELECT EXISTS ("
                        + "SELECT 1 FROM sc_product_dynamic_values dv "
                        + "JOIN sc_products sp ON sp.id = dv.sc_product_id "
                        + "WHERE sp.product_id = ?"
                        + ")",
                Boolean.class,
                productId);
        return Boolean.TRUE.equals(exists);
    }

    @Override
    public boolean existsPiecesForProduct(UUID productId) {
        Boolean exists = jdbcTemplate.queryForObject(
                "SELECT EXISTS ("
                        + "  SELECT 1 FROM pieces p "
                        + "  JOIN sc_products sp ON sp.id = p.sc_product_id "
                        + "  WHERE sp.product_id = ?"
                        + ")",
                Boolean.class,
                productId);
        return Boolean.TRUE.equals(exists);
    }


    @Override
    public List<DeletedDynamicValueAuditRow> findDynamicValuesForProductAudit(UUID scId, UUID scProductId) {
        return jdbcTemplate.query(
                "SELECT COALESCE(o.code, '') AS operation_code, "
                        + "       psp.code AS parameter_code, "
                        + "       psp.name AS parameter_name, "
                        + "       dv.min_value, "
                        + "       dv.max_value, "
                        + "       dv.target_value "
                        + "FROM sc_product_dynamic_values dv "
                        + "JOIN sc_product_step_parameters psp ON psp.id = dv.step_parameter_id "
                        + "JOIN sc_product_template_steps pts ON pts.id = dv.snapshot_step_id "
                        + "LEFT JOIN operations o ON o.id = pts.operation_id "
                        + "WHERE dv.sc_id = ? AND dv.sc_product_id = ? "
                        + "ORDER BY pts.step_order ASC, psp.param_order ASC, dv.id ASC",
                (rs, rowNum) -> new DeletedDynamicValueAuditRow(
                        rs.getString("operation_code"),
                        rs.getString("parameter_code"),
                        rs.getString("parameter_name"),
                        rs.getBigDecimal("min_value"),
                        rs.getBigDecimal("max_value"),
                        rs.getBigDecimal("target_value")),
                scId,
                scProductId);
    }

    @Override
    public Optional<SizeCardProduct> findSizeCardProduct(UUID scId, UUID scProductId) {
        List<SizeCardProduct> rows = jdbcTemplate.query(
                "SELECT id, sc_id, product_id, quantity, version, created_at, updated_at "
                        + "FROM sc_products WHERE id = ? AND sc_id = ?",
                (rs, rowNum) -> new SizeCardProduct(
                        MasterDataQuerySupport.readUuid(rs, "id"),
                        MasterDataQuerySupport.readUuid(rs, "sc_id"),
                        MasterDataQuerySupport.readUuid(rs, "product_id"),
                        rs.getInt("quantity"),
                        rs.getLong("version"),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("updated_at").toInstant()),
                scProductId,
                scId);
        return rows.stream().findFirst();
    }

    @Override
    public Optional<SizeCardProductResponse> findSizeCardProductResponse(UUID scId, UUID scProductId) {
        List<SizeCardProductResponse> rows = jdbcTemplate.query(
                productResponseSelect() + "WHERE sp.sc_id = ? AND sp.id = ?",
                (rs, rowNum) -> mapSizeCardProductResponse(rs),
                scId,
                scProductId);
        return rows.stream().findFirst();
    }

    @Override
    public boolean existsProductOnSizeCard(UUID scId, UUID productId, UUID excludeScProductId) {
        if (excludeScProductId == null) {
            Boolean exists = jdbcTemplate.queryForObject(
                    "SELECT EXISTS (SELECT 1 FROM sc_products WHERE sc_id = ? AND product_id = ?)",
                    Boolean.class,
                    scId,
                    productId);
            return Boolean.TRUE.equals(exists);
        }
        Boolean exists = jdbcTemplate.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM sc_products WHERE sc_id = ? AND product_id = ? AND id <> ?)",
                Boolean.class,
                scId,
                productId,
                excludeScProductId);
        return Boolean.TRUE.equals(exists);
    }

    @Override
    public void insertSizeCardProduct(SizeCardProduct item) {
        jdbcTemplate.update(
                "INSERT INTO sc_products (id, sc_id, product_id, quantity, version, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?)",
                item.id(),
                item.scId(),
                item.productId(),
                item.quantity(),
                item.version(),
                Timestamp.from(item.createdAt()),
                Timestamp.from(item.updatedAt()));
    }

    @Override
    public int updateSizeCardProduct(
            UUID scId, UUID scProductId, UUID productId, int quantity, long expectedVersion, Instant now) {
        return jdbcTemplate.update(
                "UPDATE sc_products "
                        + "SET product_id = ?, quantity = ?, version = version + 1, updated_at = ? "
                        + "WHERE id = ? AND sc_id = ? AND version = ?",
                productId,
                quantity,
                Timestamp.from(now),
                scProductId,
                scId,
                expectedVersion);
    }

    @Override
    public void clearProductTemplateSnapshot(UUID scId, UUID scProductId) {
        deleteProductSnapshotRows(scId, scProductId);
        jdbcTemplate.update(
                "UPDATE sc_products SET design_confirmed = FALSE WHERE id = ? AND sc_id = ?",
                scProductId,
                scId);
    }

    @Override
    public int deleteSizeCardProductWithTemplateSnapshot(UUID scId, UUID scProductId, long expectedVersion) {
        // Check version first before removing child snapshot rows
        Integer matched = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM sc_products WHERE id = ? AND sc_id = ? AND version = ?",
                Integer.class,
                scProductId,
                scId,
                expectedVersion);
        if (matched == null || matched == 0) {
            return 0;
        }
        deleteProductSnapshotRows(scId, scProductId);
        return jdbcTemplate.update(
                "DELETE FROM sc_products WHERE id = ? AND sc_id = ? AND version = ?",
                scProductId,
                scId,
                expectedVersion);
    }

    private void deleteProductSnapshotRows(UUID scId, UUID scProductId) {
        jdbcTemplate.update(
                "DELETE FROM sc_product_dynamic_values WHERE sc_id = ? AND sc_product_id = ?",
                scId,
                scProductId);
        jdbcTemplate.update(
                "DELETE FROM sc_product_step_parameters WHERE sc_id = ? AND sc_product_id = ?",
                scId,
                scProductId);
        jdbcTemplate.update(
                "DELETE FROM sc_product_node_statuses WHERE sc_id = ? AND sc_product_id = ?",
                scId,
                scProductId);
        jdbcTemplate.update(
                "DELETE FROM sc_product_template_steps WHERE sc_id = ? AND sc_product_id = ?",
                scId,
                scProductId);
    }

    @Override
    public Optional<LockedScProduct> lockScProductForUpdate(UUID scId, UUID scProductId) {
        List<LockedScProduct> rows = jdbcTemplate.query(
                "SELECT sp.id AS sc_product_id, sp.sc_id, sh.status AS sc_status, "
                        + "       sp.product_id, pr.name AS product_name, sp.version, sp.design_confirmed "
                        + "FROM sc_products sp "
                        + "JOIN sc_headers sh ON sh.id = sp.sc_id "
                        + "JOIN products pr ON pr.id = sp.product_id "
                        + "WHERE sp.id = ? AND sp.sc_id = ? "
                        + "FOR UPDATE OF sp",
                (rs, rowNum) -> new LockedScProduct(
                        MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                        MasterDataQuerySupport.readUuid(rs, "sc_id"),
                        ScStatus.valueOf(rs.getString("sc_status")),
                        MasterDataQuerySupport.readUuid(rs, "product_id"),
                        rs.getString("product_name"),
                        rs.getLong("version"),
                        rs.getBoolean("design_confirmed")),
                scProductId,
                scId);
        return rows.stream().findFirst();
    }

    @Override
    public boolean hasStartedOperationOnProduct(UUID scProductId) {
        Boolean started = jdbcTemplate.queryForObject(
                "SELECT ("
                        + "  EXISTS ("
                        + "    SELECT 1 FROM piece_operations po "
                        + "    JOIN sc_product_template_steps s ON s.id = po.snapshot_step_id "
                        + "    WHERE s.sc_product_id = ? AND po.status <> 'PENDING'"
                        + "  ) "
                        + "  OR EXISTS ("
                        + "    SELECT 1 FROM operator_values ov "
                        + "    JOIN sc_product_template_steps s ON s.id = ov.snapshot_step_id "
                        + "    WHERE s.sc_product_id = ?"
                        + "  ) "
                        + "  OR EXISTS ("
                        + "    SELECT 1 FROM measurement_values mv "
                        + "    JOIN sc_product_template_steps s ON s.id = mv.snapshot_step_id "
                        + "    WHERE s.sc_product_id = ?"
                        + "  )"
                        + ")",
                Boolean.class,
                scProductId,
                scProductId,
                scProductId);
        return Boolean.TRUE.equals(started);
    }

    @Override
    public Optional<UUID> findSelectedTemplateIdForProduct(UUID scProductId) {
        List<UUID> rows = jdbcTemplate.query(
                "SELECT DISTINCT source_template_id "
                        + "FROM sc_product_template_steps "
                        + "WHERE sc_product_id = ? AND source_template_id IS NOT NULL "
                        + "LIMIT 1",
                (rs, rowNum) -> MasterDataQuerySupport.readUuid(rs, "source_template_id"),
                scProductId);
        return rows.stream().findFirst();
    }

    @Override
    public void replaceProductTemplateSteps(
            UUID scId,
            UUID scProductId,
            List<SnapshotStepInsert> steps,
            UUID actorId,
            Instant now) {
        // Capture SC-only parameters (source_parameter_id IS NULL) and their dynamic values before deleting old steps
        record PreservedScParam(
                UUID operationId,
                String code,
                String name,
                String kind,
                String dataType,
                String unit,
                String optionsJson,
                java.math.BigDecimal expectedNumeric,
                Boolean expectedBool,
                String expectedOptionCode,
                String expectedOptionLabel,
                int paramOrder,
                boolean isOptional,
                java.math.BigDecimal minValue,
                java.math.BigDecimal targetValue,
                java.math.BigDecimal maxValue) {}

        List<PreservedScParam> preserved = jdbcTemplate.query(
                """
                SELECT s.operation_id, p.code, p.name, p.kind, p.data_type, p.unit,
                       p.options_json::text AS options_json,
                       p.expected_numeric, p.expected_bool, p.expected_option_code, p.expected_option_label,
                       p.param_order, p.is_optional,
                       dv.min_value, dv.target_value, dv.max_value
                FROM sc_product_step_parameters p
                JOIN sc_product_template_steps s ON s.id = p.snapshot_step_id AND s.sc_id = p.sc_id
                LEFT JOIN sc_product_dynamic_values dv
                       ON dv.snapshot_step_id = p.snapshot_step_id AND dv.step_parameter_id = p.id
                WHERE p.sc_id = ?
                  AND p.sc_product_id = ?
                  AND p.source_parameter_id IS NULL
                  AND s.operation_id IS NOT NULL
                ORDER BY s.step_order ASC, p.param_order ASC
                """,
                (rs, rowNum) -> new PreservedScParam(
                        MasterDataQuerySupport.readUuid(rs, "operation_id"),
                        rs.getString("code"),
                        rs.getString("name"),
                        rs.getString("kind"),
                        rs.getString("data_type"),
                        rs.getString("unit"),
                        rs.getString("options_json"),
                        rs.getBigDecimal("expected_numeric"),
                        rs.getObject("expected_bool", Boolean.class),
                        rs.getString("expected_option_code"),
                        rs.getString("expected_option_label"),
                        rs.getInt("param_order"),
                        rs.getBoolean("is_optional"),
                        rs.getBigDecimal("min_value"),
                        rs.getBigDecimal("target_value"),
                        rs.getBigDecimal("max_value")),
                scId,
                scProductId);

        deleteProductSnapshotRows(scId, scProductId);

        if (steps.isEmpty()) {
            return;
        }

        List<String> matStatuses = jdbcTemplate.query(
                "SELECT status FROM sc_product_material WHERE sc_product_id = ?",
                (rs, rowNum) -> rs.getString("status"),
                scProductId);
        String rmInitialStatus = (!matStatuses.isEmpty() && "ISSUED".equals(matStatuses.getFirst()))
                ? "COMPLETED"
                : "PENDING";

        List<Object[]> stepBatch = new ArrayList<>(steps.size());
        List<Object[]> nodeStatusBatch = new ArrayList<>();
        java.util.Map<UUID, UUID> newStepIdByOperationId = new java.util.HashMap<>();
        Timestamp ts = Timestamp.from(now);
        for (SnapshotStepInsert step : steps) {
            if (step.operationId() != null) {
                newStepIdByOperationId.putIfAbsent(step.operationId(), step.id());
            }
            stepBatch.add(new Object[]{
                    step.id(),
                    scId,
                    scProductId,
                    step.sourceTemplateId(),
                    step.sourceTemplateStepId(),
                    step.stepOrder(),
                    step.nodeType(),
                    step.operationId()
            });
            if ("DESIGN".equals(step.nodeType()) || "RM".equals(step.nodeType())) {
                String initialNodeStatus = "RM".equals(step.nodeType()) ? rmInitialStatus : "PENDING";
                nodeStatusBatch.add(new Object[]{
                        UUID.randomUUID(),
                        scId,
                        scProductId,
                        step.id(),
                        initialNodeStatus,
                        actorId,
                        ts
                });
            }
        }

        jdbcTemplate.batchUpdate(
                "INSERT INTO sc_product_template_steps "
                        + "(id, sc_id, sc_product_id, source_template_id, source_template_step_id, "
                        + " step_order, node_type, operation_id, is_extra_process, scoped_piece_id) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, FALSE, NULL)",
                stepBatch);

        if (!nodeStatusBatch.isEmpty()) {
            jdbcTemplate.batchUpdate(
                    "INSERT INTO sc_product_node_statuses "
                            + "(id, sc_id, sc_product_id, snapshot_step_id, node_status, updated_by, updated_at) "
                            + "VALUES (?, ?, ?, ?, ?, ?, ?)",
                    nodeStatusBatch);
        }

        // S4.2: Snapshot static + dynamic operation parameters immediately when template steps are frozen
        jdbcTemplate.update(
                """
                INSERT INTO sc_product_step_parameters (
                    id, sc_id, sc_product_id, snapshot_step_id, source_parameter_id,
                    code, name, kind, data_type, unit, options_json,
                    expected_numeric, expected_bool, expected_option_code, expected_option_label,
                    param_order, is_optional
                )
                SELECT gen_random_uuid(), s.sc_id, s.sc_product_id, s.id, p.id,
                       p.code, p.name, p.kind, p.data_type, p.unit,
                       (SELECT jsonb_agg(jsonb_build_object('code', po.code, 'label', po.label, 'position', po.position) ORDER BY po.position ASC)
                        FROM parameter_options po
                        WHERE po.parameter_id = p.id AND po.active = TRUE),
                       p.expected_numeric, p.expected_bool,
                       exp_opt.code, exp_opt.label,
                       op.position, p.is_optional
                FROM sc_product_template_steps s
                JOIN operation_parameters op ON op.operation_id = s.operation_id
                JOIN parameters p ON p.id = op.parameter_id
                LEFT JOIN parameter_options exp_opt ON exp_opt.id = p.expected_option_id
                WHERE s.sc_id = ?
                  AND s.sc_product_id = ?
                  AND s.node_type = 'OPERATION'
                  AND s.operation_id IS NOT NULL
                  AND p.kind <> 'DYNAMIC'
                  AND NOT EXISTS (
                      SELECT 1 FROM sc_product_step_parameters existing
                      WHERE existing.snapshot_step_id = s.id
                        AND existing.source_parameter_id = p.id
                  )
                ORDER BY s.step_order ASC, op.position ASC
                """,
                scId,
                scProductId);

        // Re-attach preserved SC-only tolerance parameters (source_parameter_id IS NULL) to matching new steps
        for (PreservedScParam pp : preserved) {
            UUID newStepId = newStepIdByOperationId.get(pp.operationId());
            if (newStepId == null) {
                continue; // Operation no longer in template; drop its SC-only tolerance row
            }
            Boolean dupExists = jdbcTemplate.queryForObject(
                    """
                    SELECT EXISTS(
                        SELECT 1 FROM sc_product_step_parameters
                        WHERE snapshot_step_id = ?
                          AND LOWER(TRIM(name)) = LOWER(TRIM(?))
                    )
                    """,
                    Boolean.class,
                    newStepId,
                    pp.name());
            if (Boolean.TRUE.equals(dupExists)) {
                continue;
            }
            Integer nextOrder = jdbcTemplate.queryForObject(
                    "SELECT COALESCE(MAX(param_order), 0) + 1 FROM sc_product_step_parameters WHERE snapshot_step_id = ?",
                    Integer.class,
                    newStepId);
            UUID newParamId = UUID.randomUUID();
            jdbcTemplate.update(
                    """
                    INSERT INTO sc_product_step_parameters (
                        id, sc_id, sc_product_id, snapshot_step_id, source_parameter_id,
                        code, name, kind, data_type, unit, options_json,
                        expected_numeric, expected_bool, expected_option_code, expected_option_label,
                        param_order, is_optional
                    )
                    VALUES (?, ?, ?, ?, NULL, ?, ?, ?, ?, ?, CAST(? AS jsonb), ?, ?, ?, ?, ?, ?)
                    """,
                    newParamId,
                    scId,
                    scProductId,
                    newStepId,
                    pp.code(),
                    pp.name(),
                    pp.kind(),
                    pp.dataType(),
                    pp.unit(),
                    pp.optionsJson(),
                    pp.expectedNumeric(),
                    pp.expectedBool(),
                    pp.expectedOptionCode(),
                    pp.expectedOptionLabel(),
                    nextOrder != null ? nextOrder : pp.paramOrder(),
                    pp.isOptional());
            if (pp.minValue() != null || pp.maxValue() != null || pp.targetValue() != null) {
                jdbcTemplate.update(
                        """
                        INSERT INTO sc_product_dynamic_values (
                            id, sc_id, sc_product_id, snapshot_step_id, step_parameter_id,
                            min_value, target_value, max_value, updated_by, updated_at
                        )
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                        UUID.randomUUID(),
                        scId,
                        scProductId,
                        newStepId,
                        newParamId,
                        pp.minValue(),
                        pp.targetValue(),
                        pp.maxValue(),
                        actorId,
                        ts);
            }
        }
    }

    @Override
    public int bumpScProductVersion(UUID scId, UUID scProductId, long expectedVersion, Instant now) {
        return jdbcTemplate.update(
                "UPDATE sc_products SET version = version + 1, updated_at = ? "
                        + "WHERE id = ? AND sc_id = ? AND version = ?",
                Timestamp.from(now),
                scProductId,
                scId,
                expectedVersion);
    }

    @Override
    public List<ProductSnapshotStepResponse> findProductSnapshotSteps(UUID scProductId) {
        return jdbcTemplate.query(
                "SELECT s.id, s.step_order, s.node_type, s.operation_id, o.code AS operation_code, o.name AS operation_name, "
                        + "       s.source_template_id, s.source_template_step_id, pns.node_status "
                        + "FROM sc_product_template_steps s "
                        + "LEFT JOIN operations o ON o.id = s.operation_id "
                        + "LEFT JOIN sc_product_node_statuses pns ON pns.snapshot_step_id = s.id "
                        + "WHERE s.sc_product_id = ? "
                        + "ORDER BY s.step_order ASC",
                (rs, rowNum) -> new ProductSnapshotStepResponse(
                        MasterDataQuerySupport.readUuid(rs, "id"),
                        rs.getInt("step_order"),
                        rs.getString("node_type"),
                        MasterDataQuerySupport.readUuid(rs, "operation_id"),
                        rs.getString("operation_code"),
                        rs.getString("operation_name"),
                        MasterDataQuerySupport.readUuid(rs, "source_template_id"),
                        MasterDataQuerySupport.readUuid(rs, "source_template_step_id"),
                        rs.getString("node_status")),
                scProductId);
    }

    @Override
    public List<ScProductLockItem> findScProductsOrdered(UUID scId, boolean forUpdate) {
        String sql = "SELECT sp.id AS sc_product_id, sp.product_id, pr.name AS product_name, "
                + "       sp.design_confirmed, "
                + "       COALESCE(pm.status = 'ISSUED', FALSE) AS material_issued "
                + "FROM sc_products sp "
                + "JOIN products pr ON pr.id = sp.product_id "
                + "LEFT JOIN sc_product_material pm ON pm.sc_product_id = sp.id "
                + "WHERE sp.sc_id = ? "
                + "ORDER BY sp.id ASC"
                + (forUpdate ? " FOR UPDATE OF sp" : "");
        return jdbcTemplate.query(
                sql,
                (rs, rowNum) -> new ScProductLockItem(
                        MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                        MasterDataQuerySupport.readUuid(rs, "product_id"),
                        rs.getString("product_name"),
                        rs.getBoolean("design_confirmed"),
                        rs.getBoolean("material_issued")),
                scId);
    }

    @Override
    public List<FrozenStepReadinessRow> findFrozenStepsForStartReadiness(UUID scId) {
        return jdbcTemplate.query(
                "SELECT s.sc_product_id, s.node_type, s.source_template_id, s.operation_id, "
                        + "       o.code AS operation_code, o.active AS operation_active "
                        + "FROM sc_product_template_steps s "
                        + "LEFT JOIN operations o ON o.id = s.operation_id "
                        + "WHERE s.sc_id = ? AND s.is_extra_process = FALSE "
                        + "ORDER BY s.sc_product_id ASC, s.step_order ASC",
                (rs, rowNum) -> {
                    boolean opActive = rs.getBoolean("operation_active");
                    Boolean opActiveObj = rs.wasNull() ? null : opActive;
                    return new FrozenStepReadinessRow(
                            MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                            rs.getString("node_type"),
                            MasterDataQuerySupport.readUuid(rs, "source_template_id"),
                            MasterDataQuerySupport.readUuid(rs, "operation_id"),
                            rs.getString("operation_code"),
                            opActiveObj);
                },
                scId);
    }

    @Override
    public int markSizeCardActive(UUID scId, long expectedVersion, Instant now) {
        return jdbcTemplate.update(
                "UPDATE sc_headers SET status = 'ACTIVE', version = version + 1, updated_at = ? "
                        + "WHERE id = ? AND version = ? AND status = 'DRAFT_INTAKE'",
                Timestamp.from(now),
                scId,
                expectedVersion);
    }

    @Override
    public int cancelSizeCard(UUID scId, String reason, UUID actorId, Instant now, long expectedVersion) {
        Timestamp ts = Timestamp.from(now);
        return jdbcTemplate.update(
                "UPDATE sc_headers "
                        + "SET status = 'CANCELLED', cancel_reason = ?, cancelled_by = ?, cancelled_at = ?, "
                        + "    version = version + 1, updated_at = ? "
                        + "WHERE id = ? AND version = ? AND status IN ('DRAFT_INTAKE', 'ACTIVE')",
                reason,
                actorId,
                ts,
                ts,
                scId,
                expectedVersion);
    }

    @Override
    public int cancelPurchaseOrder(UUID poId, String reason, UUID actorId, Instant now, long expectedVersion) {
        Timestamp ts = Timestamp.from(now);
        return jdbcTemplate.update(
                "UPDATE purchase_orders "
                        + "SET status = 'CANCELLED', cancel_reason = ?, cancelled_by = ?, cancelled_at = ?, "
                        + "    version = version + 1, updated_at = ? "
                        + "WHERE id = ? AND version = ? AND status = 'ACTIVE'",
                reason,
                actorId,
                ts,
                ts,
                poId,
                expectedVersion);
    }

    private List<SizeCardProductResponse> findSizeCardProductsByScId(UUID scId) {
        return jdbcTemplate.query(
                productResponseSelect() + "WHERE sp.sc_id = ? ORDER BY sp.created_at ASC, sp.id ASC",
                (rs, rowNum) -> mapSizeCardProductResponse(rs),
                scId);
    }

    private static String productResponseSelect() {
        return "SELECT sp.id, sp.sc_id, sp.product_id, pr.name AS product_name, sp.quantity, sp.version, "
                + "       sp.design_confirmed, sp.is_stock, sp.rm_issued_qty, sp.rm_requested_qty, sp.created_at, sp.updated_at, "
                + "       tpl.template_id, tpl.template_code, tpl.template_name, COALESCE(tpl.step_count, 0) AS step_count, "
                + "       COALESCE(pc.awaiting_material, 0) AS awaiting_material, "
                + "       COALESCE(pc.in_production, 0) AS in_production, "
                + "       COALESCE(pc.waiting, 0) AS waiting, "
                + "       COALESCE(pc.qc, 0) AS qc, "
                + "       COALESCE(pc.vendor, 0) AS vendor, "
                + "       COALESCE(pc.completed, 0) AS completed, "
                + "       COALESCE(pc.released_count, 0) AS released_count "
                + "FROM sc_products sp "
                + "JOIN products pr ON pr.id = sp.product_id "
                + "LEFT JOIN LATERAL ("
                + "    SELECT s.source_template_id AS template_id, pt.code AS template_code, pt.name AS template_name, "
                + "           COUNT(*) FILTER (WHERE s.node_type = 'OPERATION' AND s.is_extra_process = FALSE) AS step_count "
                + "    FROM sc_product_template_steps s "
                + "    LEFT JOIN process_templates pt ON pt.id = s.source_template_id "
                + "    WHERE s.sc_product_id = sp.id AND s.source_template_id IS NOT NULL "
                + "    GROUP BY s.source_template_id, pt.code, pt.name "
                + "    LIMIT 1"
                + ") tpl ON TRUE "
                + "LEFT JOIN LATERAL ("
                + "    SELECT "
                + "        COUNT(*) FILTER (WHERE p.status = 'AWAITING_MATERIAL') AS awaiting_material, "
                + "        COUNT(*) FILTER (WHERE p.status = 'IN_PRODUCTION') AS in_production, "
                + "        COUNT(*) FILTER (WHERE p.status LIKE 'WAITING%') AS waiting, "
                + "        COUNT(*) FILTER (WHERE p.status LIKE 'QC%') AS qc, "
                + "        COUNT(*) FILTER (WHERE p.status LIKE '%VENDOR%') AS vendor, "
                + "        COUNT(*) FILTER (WHERE p.status = 'COMPLETED') AS completed, "
                + "        COUNT(DISTINCT p.serial_number) FILTER (WHERE p.is_replacement = FALSE) AS released_count "
                + "    FROM pieces p "
                + "    WHERE p.sc_product_id = sp.id"
                + ") pc ON TRUE ";
    }

    private static SizeCardProductResponse mapSizeCardProductResponse(ResultSet rs) throws SQLException {
        UUID templateId = MasterDataQuerySupport.readUuid(rs, "template_id");
        SelectedTemplateSummary selectedTemplate = templateId == null
                ? null
                : new SelectedTemplateSummary(
                        templateId,
                        rs.getString("template_code"),
                        rs.getString("template_name"),
                        rs.getLong("step_count"));
        long awaiting = rs.getLong("awaiting_material");
        long inProd = rs.getLong("in_production");
        long waiting = rs.getLong("waiting");
        long qc = rs.getLong("qc");
        long vendor = rs.getLong("vendor");
        long completed = rs.getLong("completed");
        long releasedCount = rs.getLong("released_count");
        SizeCardProductResponse.StageCounts stageCounts = new SizeCardProductResponse.StageCounts(
                awaiting, inProd, waiting, qc, vendor, completed);
        int qty = rs.getInt("quantity");
        long released = inProd + waiting + qc + vendor + completed;
        java.math.BigDecimal rmIssued = rs.getBigDecimal("rm_issued_qty");
        java.math.BigDecimal rmRequested = rs.getBigDecimal("rm_requested_qty");
        return new SizeCardProductResponse(
                MasterDataQuerySupport.readUuid(rs, "id"),
                MasterDataQuerySupport.readUuid(rs, "sc_id"),
                MasterDataQuerySupport.readUuid(rs, "product_id"),
                rs.getString("product_name"),
                qty,
                rs.getLong("version"),
                selectedTemplate,
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant(),
                null,
                rs.getBoolean("design_confirmed"),
                stageCounts,
                rmIssued != null ? rmIssued : java.math.BigDecimal.valueOf(released),
                rmRequested != null ? rmRequested : java.math.BigDecimal.valueOf(qty),
                rs.getBoolean("is_stock"),
                releasedCount);
    }

    private static PurchaseOrder mapPurchaseOrder(ResultSet rs) throws SQLException {
        Timestamp cancelledAt = rs.getTimestamp("cancelled_at");
        return new PurchaseOrder(
                MasterDataQuerySupport.readUuid(rs, "id"),
                rs.getString("po_number"),
                IntakeSource.valueOf(rs.getString("source")),
                rs.getString("rm_po_ref"),
                PurchaseOrderStatus.valueOf(rs.getString("status")),
                rs.getString("cancel_reason"),
                MasterDataQuerySupport.readUuid(rs, "cancelled_by"),
                cancelledAt == null ? null : cancelledAt.toInstant(),
                rs.getLong("version"),
                MasterDataQuerySupport.readUuid(rs, "created_by"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant());
    }

    private static SizeCardHeader mapSizeCardHeader(ResultSet rs) throws SQLException {
        Timestamp cancelledAt = rs.getTimestamp("cancelled_at");
        return new SizeCardHeader(
                MasterDataQuerySupport.readUuid(rs, "id"),
                rs.getString("sc_number"),
                MasterDataQuerySupport.readUuid(rs, "po_id"),
                IntakeSource.valueOf(rs.getString("source")),
                ScStatus.valueOf(rs.getString("status")),
                rs.getString("rm_sc_ref"),
                rs.getString("cancel_reason"),
                MasterDataQuerySupport.readUuid(rs, "cancelled_by"),
                cancelledAt == null ? null : cancelledAt.toInstant(),
                rs.getLong("version"),
                MasterDataQuerySupport.readUuid(rs, "created_by"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant());
    }

    private static String resolveOrderBy(
            String sort, Map<String, String> sortColumns, String defaultOrderBy, String tieBreakerId) {
        if (sort == null || sort.isBlank()) {
            return defaultOrderBy;
        }
        String[] parts = sort.split(",");
        String field = parts[0].trim();
        String column = sortColumns.get(field);
        if (column == null) {
            return defaultOrderBy;
        }
        String direction = parts.length > 1 && "desc".equalsIgnoreCase(parts[1].trim()) ? "DESC" : "ASC";
        return column + " " + direction + ", " + tieBreakerId + " ASC";
    }

    private static String escapeLike(String value) {
        return value
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }

    private record SizeCardHeaderWithPo(SizeCardHeader header, String poNumber) {
    }

    // --- RM intake methods (manual intake methods above remain unchanged per Q10) ---

    @Override
    public Optional<PurchaseOrder> findPurchaseOrderByNumberNormalized(String poNumber) {
        List<PurchaseOrder> rows = jdbcTemplate.query(
                "SELECT id, po_number, source, rm_po_ref, status, cancel_reason, cancelled_by, cancelled_at, "
                        + "version, created_by, created_at, updated_at "
                        + "FROM purchase_orders WHERE LOWER(TRIM(po_number)) = LOWER(TRIM(?))",
                (rs, rowNum) -> mapPurchaseOrder(rs),
                poNumber);
        return rows.stream().findFirst();
    }

    @Override
    public Optional<PurchaseOrder> lockPurchaseOrderByNumberForUpdate(String poNumber) {
        List<PurchaseOrder> rows = jdbcTemplate.query(
                "SELECT id, po_number, source, rm_po_ref, status, cancel_reason, cancelled_by, cancelled_at, "
                        + "version, created_by, created_at, updated_at "
                        + "FROM purchase_orders WHERE LOWER(TRIM(po_number)) = LOWER(TRIM(?)) FOR UPDATE",
                (rs, rowNum) -> mapPurchaseOrder(rs),
                poNumber);
        return rows.stream().findFirst();
    }

    @Override
    public boolean insertPurchaseOrderIgnoreConflict(PurchaseOrder po) {
        int rows = jdbcTemplate.update(
                "INSERT INTO purchase_orders "
                        + "(id, po_number, source, rm_po_ref, status, cancel_reason, cancelled_by, cancelled_at, "
                        + "version, created_by, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                        + "ON CONFLICT (LOWER(TRIM(po_number))) DO NOTHING",
                po.id(),
                po.poNumber(),
                po.source().name(),
                po.rmPoRef(),
                po.status().name(),
                po.cancelReason(),
                po.cancelledBy(),
                po.cancelledAt() == null ? null : Timestamp.from(po.cancelledAt()),
                po.version(),
                po.createdBy(),
                Timestamp.from(po.createdAt()),
                Timestamp.from(po.updatedAt()));
        return rows > 0;
    }

    @Override
    public int backfillPurchaseOrderRmRef(UUID poId, String rmPoRef, Instant now) {
        return jdbcTemplate.update(
                "UPDATE purchase_orders SET rm_po_ref = ?, updated_at = ? WHERE id = ? AND rm_po_ref IS NULL",
                rmPoRef,
                Timestamp.from(now),
                poId);
    }

    @Override
    public Map<String, UUID> findSizeCardIdsByRmScRefs(Collection<String> rmScRefs) {
        if (rmScRefs == null || rmScRefs.isEmpty()) {
            return Map.of();
        }
        List<String> refs = new ArrayList<>(rmScRefs);
        String placeholders = String.join(",", Collections.nCopies(refs.size(), "?"));
        Map<String, UUID> result = new LinkedHashMap<>();
        jdbcTemplate.query(
                "SELECT rm_sc_ref, id FROM sc_headers WHERE rm_sc_ref IN (" + placeholders + ")",
                rs -> {
                    String ref = rs.getString("rm_sc_ref");
                    if (ref != null) {
                        result.put(ref, MasterDataQuerySupport.readUuid(rs, "id"));
                    }
                },
                refs.toArray());
        return result;
    }

    @Override
    public Optional<UUID> findSizeCardIdByRmScRef(String rmScRef) {
        if (rmScRef == null || rmScRef.isBlank()) {
            return Optional.empty();
        }
        List<UUID> rows = jdbcTemplate.query(
                "SELECT id FROM sc_headers WHERE rm_sc_ref = ?",
                (rs, rowNum) -> MasterDataQuerySupport.readUuid(rs, "id"),
                rmScRef);
        return rows.stream().findFirst();
    }

    @Override
    public void insertRmSizeCard(
            SizeCardHeader sc, String rmContentHash, Integer rmRevisionNo, String rmStatus) {
        jdbcTemplate.update(
                "INSERT INTO sc_headers "
                        + "(id, sc_number, po_id, source, status, rm_sc_ref, rm_content_hash, rm_revision_no, rm_status, "
                        + "cancel_reason, cancelled_by, cancelled_at, version, created_by, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                sc.id(),
                sc.scNumber(),
                sc.poId(),
                sc.source().name(),
                sc.status().name(),
                sc.rmScRef(),
                rmContentHash,
                rmRevisionNo,
                rmStatus,
                sc.cancelReason(),
                sc.cancelledBy(),
                sc.cancelledAt() == null ? null : Timestamp.from(sc.cancelledAt()),
                sc.version(),
                sc.createdBy(),
                Timestamp.from(sc.createdAt()),
                Timestamp.from(sc.updatedAt()));
    }

    @Override
    public List<ProductExtensionRow> lockProductsByNormalizedNamesForUpdate(Collection<String> normalizedNames) {
        if (normalizedNames == null || normalizedNames.isEmpty()) {
            return List.of();
        }
        List<String> names = new ArrayList<>(normalizedNames);
        String placeholders = String.join(",", Collections.nCopies(names.size(), "?"));
        return jdbcTemplate.query(
                "SELECT id, name, active, is_extension, updated_at FROM products "
                        + "WHERE LOWER(REGEXP_REPLACE(name, '\\s+', '', 'g')) IN (" + placeholders + ") "
                        + "ORDER BY id ASC FOR UPDATE",
                (rs, rowNum) -> new ProductExtensionRow(
                        MasterDataQuerySupport.readUuid(rs, "id"),
                        rs.getString("name"),
                        rs.getBoolean("active"),
                        rs.getBoolean("is_extension"),
                        rs.getTimestamp("updated_at").toInstant()),
                names.toArray());
    }

    @Override
    public Optional<ProductExtensionRow> findProductWithExtensionByNormalizedName(String normalizedName) {
        List<ProductExtensionRow> rows = jdbcTemplate.query(
                "SELECT id, name, active, is_extension, updated_at FROM products "
                        + "WHERE LOWER(REGEXP_REPLACE(name, '\\s+', '', 'g')) = ?",
                (rs, rowNum) -> new ProductExtensionRow(
                        MasterDataQuerySupport.readUuid(rs, "id"),
                        rs.getString("name"),
                        rs.getBoolean("active"),
                        rs.getBoolean("is_extension"),
                        rs.getTimestamp("updated_at").toInstant()),
                normalizedName);
        return rows.stream().findFirst();
    }

    @Override
    public Set<UUID> findProductIdsWithDynamicValues(Collection<UUID> productIds) {
        if (productIds == null || productIds.isEmpty()) {
            return Set.of();
        }
        List<UUID> ids = new ArrayList<>(productIds);
        String placeholders = String.join(",", Collections.nCopies(ids.size(), "?"));
        Set<UUID> result = new LinkedHashSet<>();
        jdbcTemplate.query(
                "SELECT DISTINCT sp.product_id "
                        + "FROM sc_product_dynamic_values dv "
                        + "JOIN sc_products sp ON sp.id = dv.sc_product_id "
                        + "WHERE sp.product_id IN (" + placeholders + ")",
                rs -> {
                    result.add(MasterDataQuerySupport.readUuid(rs, "product_id"));
                },
                ids.toArray());
        return result;
    }

    @Override
    public void insertProductWithExtension(UUID id, String name, boolean isExtension, Instant now) {
        Timestamp ts = Timestamp.from(now);
        jdbcTemplate.update(
                "INSERT INTO products (id, name, active, created_at, updated_at) "
                        + "VALUES (?, ?, TRUE, ?, ?)",
                id,
                name,
                ts,
                ts);
    }

    @Override
    public void insertRmSizeCardProductsBatch(List<RmSizeCardProductInsert> items) {
        if (items == null || items.isEmpty()) {
            return;
        }
        jdbcTemplate.batchUpdate(
                "INSERT INTO sc_products (id, sc_id, product_id, quantity, rm_item_id, set_half, version, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                new BatchPreparedStatementSetter() {
                    @Override
                    public void setValues(PreparedStatement ps, int i) throws SQLException {
                        RmSizeCardProductInsert entry = items.get(i);
                        SizeCardProduct p = entry.product();
                        ps.setObject(1, p.id());
                        ps.setObject(2, p.scId());
                        ps.setObject(3, p.productId());
                        ps.setInt(4, p.quantity());
                        ps.setString(5, entry.rmItemId());
                        if (entry.setHalf() != null) {
                            ps.setString(6, entry.setHalf().name());
                        } else {
                            ps.setNull(6, Types.VARCHAR);
                        }
                        ps.setLong(7, p.version());
                        ps.setTimestamp(8, Timestamp.from(p.createdAt()));
                        ps.setTimestamp(9, Timestamp.from(p.updatedAt()));
                    }

                    @Override
                    public int getBatchSize() {
                        return items.size();
                    }
                });
    }

    @Override
    public Optional<RmScProductRow> findRmScProduct(UUID scId, UUID scProductId) {
        List<RmScProductRow> rows = jdbcTemplate.query(
                "SELECT sp.id, sp.sc_id, sp.product_id, pr.name AS product_name, sp.quantity, "
                        + "       sp.rm_item_id, sp.set_half, sp.version "
                        + "FROM sc_products sp "
                        + "JOIN products pr ON pr.id = sp.product_id "
                        + "WHERE sp.id = ? AND sp.sc_id = ?",
                (rs, rowNum) -> {
                    String rawHalf = rs.getString("set_half");
                    return new RmScProductRow(
                            MasterDataQuerySupport.readUuid(rs, "id"),
                            MasterDataQuerySupport.readUuid(rs, "sc_id"),
                            MasterDataQuerySupport.readUuid(rs, "product_id"),
                            rs.getString("product_name"),
                            rs.getInt("quantity"),
                            rs.getString("rm_item_id"),
                            rawHalf == null ? null : SetHalf.valueOf(rawHalf),
                            rs.getLong("version"));
                },
                scProductId,
                scId);
        return rows.stream().findFirst();
    }

    // --- Phase 18.5 RM revision & history methods ---

    @Override
    public Optional<RmRevisionScHeader> findRmRevisionScHeader(UUID scId) {
        List<RmRevisionScHeader> rows = jdbcTemplate.query(
                "SELECT sh.id, sh.sc_number, sh.po_id, po.po_number, sh.status, sh.rm_sc_ref, "
                        + "       sh.rm_content_hash, sh.rm_revision_no, sh.rm_status "
                        + "FROM sc_headers sh "
                        + "LEFT JOIN purchase_orders po ON po.id = sh.po_id "
                        + "WHERE sh.id = ?",
                (rs, rowNum) -> {
                    int revRaw = rs.getInt("rm_revision_no");
                    Integer revNo = rs.wasNull() ? null : revRaw;
                    return new RmRevisionScHeader(
                            MasterDataQuerySupport.readUuid(rs, "id"),
                            rs.getString("sc_number"),
                            MasterDataQuerySupport.readUuid(rs, "po_id"),
                            rs.getString("po_number"),
                            ScStatus.valueOf(rs.getString("status")),
                            rs.getString("rm_sc_ref"),
                            rs.getString("rm_content_hash"),
                            revNo,
                            rs.getString("rm_status"));
                },
                scId);
        return rows.stream().findFirst();
    }

    @Override
    public List<RmRevisionPlanner.StoredScProductRow> findStoredScProductsForRevision(UUID scId) {
        return jdbcTemplate.query(
                "SELECT sp.id AS sc_product_id, sp.product_id, pr.name AS product_name, sp.quantity, "
                        + "       sp.rm_item_id, sp.set_half, pr.is_extension, "
                        + "       EXISTS (SELECT 1 FROM sc_product_template_steps ts WHERE ts.sc_product_id = sp.id) AS has_template, "
                        + "       EXISTS (SELECT 1 FROM sc_product_dynamic_values dv WHERE dv.sc_product_id = sp.id) AS has_dynamic_values "
                        + "FROM sc_products sp "
                        + "JOIN products pr ON pr.id = sp.product_id "
                        + "WHERE sp.sc_id = ? "
                        + "ORDER BY sp.id ASC",
                (rs, rowNum) -> {
                    String rawHalf = rs.getString("set_half");
                    return new RmRevisionPlanner.StoredScProductRow(
                            MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                            MasterDataQuerySupport.readUuid(rs, "product_id"),
                            rs.getString("product_name"),
                            rs.getInt("quantity"),
                            rs.getString("rm_item_id"),
                            rawHalf == null ? null : SetHalf.valueOf(rawHalf),
                            rs.getBoolean("is_extension"),
                            rs.getBoolean("has_template"),
                            rs.getBoolean("has_dynamic_values"));
                },
                scId);
    }

    @Override
    public boolean hasStartedOperationsOnSizeCard(UUID scId) {
        Boolean started = jdbcTemplate.queryForObject(
                "SELECT ("
                        + "  EXISTS (SELECT 1 FROM piece_operations po JOIN pieces p ON p.id = po.piece_id WHERE p.sc_id = ? AND po.status <> 'PENDING') "
                        + "  OR EXISTS (SELECT 1 FROM operator_values ov WHERE ov.sc_id = ?) "
                        + "  OR EXISTS (SELECT 1 FROM measurement_values mv WHERE mv.sc_id = ?)"
                        + ")",
                Boolean.class,
                scId,
                scId,
                scId);
        return Boolean.TRUE.equals(started);
    }

    @Override
    public int updateRmSizeCardHeaderMetadata(
            UUID scId, String rmContentHash, Integer rmRevisionNo, String rmStatus, Instant now) {
        return jdbcTemplate.update(
                "UPDATE sc_headers "
                        + "SET rm_content_hash = ?, rm_revision_no = COALESCE(?, rm_revision_no), "
                        + "    rm_status = ?, updated_at = ? "
                        + "WHERE id = ?",
                rmContentHash,
                rmRevisionNo,
                rmStatus,
                Timestamp.from(now),
                scId);
    }

    @Override
    public void updateScProductsRmItemIdBatch(UUID scId, List<RelinkUpdate> updates, Instant now) {
        if (updates == null || updates.isEmpty()) {
            return;
        }
        Timestamp ts = Timestamp.from(now);
        jdbcTemplate.batchUpdate(
                "UPDATE sc_products SET rm_item_id = ?, version = version + 1, updated_at = ? "
                        + "WHERE id = ? AND sc_id = ?",
                new BatchPreparedStatementSetter() {
                    @Override
                    public void setValues(PreparedStatement ps, int i) throws SQLException {
                        RelinkUpdate u = updates.get(i);
                        ps.setString(1, u.newRmItemId());
                        ps.setTimestamp(2, ts);
                        ps.setObject(3, u.scProductId());
                        ps.setObject(4, scId);
                    }

                    @Override
                    public int getBatchSize() {
                        return updates.size();
                    }
                });
    }

    @Override
    public void updateScProductsQuantityBatch(UUID scId, List<QuantityUpdate> updates, Instant now) {
        if (updates == null || updates.isEmpty()) {
            return;
        }
        Timestamp ts = Timestamp.from(now);
        jdbcTemplate.batchUpdate(
                "UPDATE sc_products SET quantity = ?, version = version + 1, updated_at = ? "
                        + "WHERE id = ? AND sc_id = ?",
                new BatchPreparedStatementSetter() {
                    @Override
                    public void setValues(PreparedStatement ps, int i) throws SQLException {
                        QuantityUpdate u = updates.get(i);
                        ps.setInt(1, u.newQuantity());
                        ps.setTimestamp(2, ts);
                        ps.setObject(3, u.scProductId());
                        ps.setObject(4, scId);
                    }

                    @Override
                    public int getBatchSize() {
                        return updates.size();
                    }
                });
    }

    @Override
    public void deleteScProductsByIdsBatch(UUID scId, List<UUID> scProductIds) {
        if (scProductIds == null || scProductIds.isEmpty()) {
            return;
        }
        String placeholders = String.join(",", Collections.nCopies(scProductIds.size(), "?"));
        List<Object> params = new ArrayList<>(1 + scProductIds.size());
        params.add(scId);
        params.addAll(scProductIds);
        jdbcTemplate.update(
                "DELETE FROM sc_products WHERE sc_id = ? AND id IN (" + placeholders + ")",
                params.toArray());
    }

    @Override
    public int nextRevisionNumber(UUID scId) {
        Integer next = jdbcTemplate.queryForObject(
                "SELECT COALESCE(MAX(revision_no), 0) + 1 FROM sc_revisions WHERE sc_id = ?",
                Integer.class,
                scId);
        return next == null ? 1 : next;
    }

    @Override
    public int supersedeProposedRevisions(UUID scId, UUID actorId, Instant now) {
        return jdbcTemplate.update(
                "UPDATE sc_revisions "
                        + "SET status = 'DISMISSED', applied_by = ?, applied_at = ?, "
                        + "    summary = summary || ' [superseded]' "
                        + "WHERE sc_id = ? AND status = 'PROPOSED'",
                actorId,
                Timestamp.from(now),
                scId);
    }

    @Override
    public void insertRmRevision(RmRevisionInsert rev) {
        jdbcTemplate.update(
                "INSERT INTO sc_revisions "
                        + "(id, sc_id, revision_no, summary, created_by, created_at, "
                        + " rm_version, source, status, diff_json, applied_by, applied_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?)",
                rev.id(),
                rev.scId(),
                rev.revisionNo(),
                rev.summary(),
                rev.createdBy(),
                Timestamp.from(rev.createdAt()),
                rev.rmVersion(),
                rev.source().name(),
                rev.status().name(),
                rev.diffJson(),
                rev.appliedBy(),
                rev.appliedAt() == null ? null : Timestamp.from(rev.appliedAt()));
    }

    @Override
    public PageQuery.PageResult<RmRevisionRow> listRmRevisions(UUID scId, PageQuery pageQuery) {
        Long totalObj = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM sc_revisions WHERE sc_id = ?",
                Long.class,
                scId);
        long total = totalObj == null ? 0L : totalObj;

        List<RmRevisionRow> items = jdbcTemplate.query(
                "SELECT r.id, r.sc_id, r.revision_no, r.summary, r.rm_version, r.source, r.status, "
                        + "       NULL::text AS diff_json, "
                        + "       r.created_by, cb.employee_id AS cb_emp, cb.name AS cb_name, r.created_at, "
                        + "       r.applied_by, ab.employee_id AS ab_emp, ab.name AS ab_name, r.applied_at "
                        + "FROM sc_revisions r "
                        + "LEFT JOIN users cb ON cb.id = r.created_by "
                        + "LEFT JOIN users ab ON ab.id = r.applied_by "
                        + "WHERE r.sc_id = ? "
                        + "ORDER BY r.revision_no DESC, r.id DESC "
                        + "LIMIT ? OFFSET ?",
                (rs, rowNum) -> mapRmRevisionRow(rs),
                scId,
                pageQuery.size(),
                (long) pageQuery.page() * pageQuery.size());

        int totalPages = total == 0 ? 0 : (int) Math.ceil((double) total / pageQuery.size());
        return new PageQuery.PageResult<>(items, pageQuery.page(), pageQuery.size(), total, totalPages);
    }

    @Override
    public Optional<RmRevisionRow> findRmRevisionDetail(UUID scId, UUID revisionId) {
        List<RmRevisionRow> rows = jdbcTemplate.query(
                "SELECT r.id, r.sc_id, r.revision_no, r.summary, r.rm_version, r.source, r.status, "
                        + "       r.diff_json::text AS diff_json, "
                        + "       r.created_by, cb.employee_id AS cb_emp, cb.name AS cb_name, r.created_at, "
                        + "       r.applied_by, ab.employee_id AS ab_emp, ab.name AS ab_name, r.applied_at "
                        + "FROM sc_revisions r "
                        + "LEFT JOIN users cb ON cb.id = r.created_by "
                        + "LEFT JOIN users ab ON ab.id = r.applied_by "
                        + "WHERE r.id = ? AND r.sc_id = ?",
                (rs, rowNum) -> mapRmRevisionRow(rs),
                revisionId,
                scId);
        return rows.stream().findFirst();
    }

    @Override
    public Optional<RmRevisionStatus> findRmRevisionStatus(UUID scId, UUID revisionId) {
        List<RmRevisionStatus> rows = jdbcTemplate.query(
                "SELECT status FROM sc_revisions WHERE id = ? AND sc_id = ?",
                (rs, rowNum) -> RmRevisionStatus.valueOf(rs.getString("status")),
                revisionId,
                scId);
        return rows.stream().findFirst();
    }

    @Override
    public int transitionProposedRevision(
            UUID scId,
            UUID revisionId,
            RmRevisionStatus targetStatus,
            UUID actorId,
            Instant now,
            String note) {
        return jdbcTemplate.update(
                "UPDATE sc_revisions "
                        + "SET status = ?, applied_by = ?, applied_at = ?, "
                        + "    diff_json = jsonb_set(COALESCE(diff_json, '{}'::jsonb), '{resolutionNote}', to_jsonb(?::text)) "
                        + "WHERE id = ? AND sc_id = ? AND status = 'PROPOSED'",
                targetStatus.name(),
                actorId,
                Timestamp.from(now),
                note,
                revisionId,
                scId);
    }

    private static RmRevisionRow mapRmRevisionRow(ResultSet rs) throws SQLException {
        long rmVerRaw = rs.getLong("rm_version");
        Long rmVersion = rs.wasNull() ? null : rmVerRaw;
        Timestamp appliedAt = rs.getTimestamp("applied_at");
        return new RmRevisionRow(
                MasterDataQuerySupport.readUuid(rs, "id"),
                MasterDataQuerySupport.readUuid(rs, "sc_id"),
                rs.getInt("revision_no"),
                rs.getString("summary"),
                rmVersion,
                RmRevisionSource.valueOf(rs.getString("source")),
                RmRevisionStatus.valueOf(rs.getString("status")),
                rs.getString("diff_json"),
                MasterDataQuerySupport.readUuid(rs, "created_by"),
                rs.getString("cb_emp"),
                rs.getString("cb_name"),
                rs.getTimestamp("created_at").toInstant(),
                MasterDataQuerySupport.readUuid(rs, "applied_by"),
                rs.getString("ab_emp"),
                rs.getString("ab_name"),
                appliedAt == null ? null : appliedAt.toInstant());
    }

    @Override
    public List<GenerationProductRow> findProductsForGeneration(UUID scId) {
        return jdbcTemplate.query(
                "SELECT sp.id AS sc_product_id, p.name AS product_name, sp.quantity "
                        + "FROM sc_products sp "
                        + "JOIN products p ON p.id = sp.product_id "
                        + "WHERE sp.sc_id = ? "
                        + "ORDER BY sp.id ASC",
                (rs, rowNum) -> new GenerationProductRow(
                        MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                        rs.getString("product_name"),
                        rs.getInt("quantity")),
                scId);
    }

    @Override
    public List<GenerationStepRow> findFrozenStepsForGeneration(UUID scId) {
        return jdbcTemplate.query(
                "SELECT id AS snapshot_step_id, sc_product_id, step_order, node_type "
                        + "FROM sc_product_template_steps "
                        + "WHERE sc_id = ? "
                        + "  AND node_type IN ('OPERATION', 'QC') "
                        + "  AND is_extra_process = FALSE "
                        + "  AND scoped_piece_id IS NULL "
                        + "ORDER BY sc_product_id ASC, step_order ASC",
                (rs, rowNum) -> new GenerationStepRow(
                        MasterDataQuerySupport.readUuid(rs, "snapshot_step_id"),
                        MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                        rs.getInt("step_order"),
                        rs.getString("node_type")),
                scId);
    }

    @Override
    public void insertPiecesBatch(List<PieceGenerationPlanner.PieceInsert> pieces) {
        for (List<PieceGenerationPlanner.PieceInsert> chunk
                : PieceGenerationPlanner.chunk(pieces, PieceGenerationConstants.PIECE_BATCH_CHUNK)) {
            StringBuilder sql = new StringBuilder(
                    "INSERT INTO pieces "
                            + "(id, sc_id, sc_product_id, serial_no, serial_number, status, is_replacement, version, created_at, updated_at) "
                            + "VALUES ");
            Object[] args = new Object[chunk.size() * 10];
            for (int i = 0; i < chunk.size(); i++) {
                if (i > 0) {
                    sql.append(", ");
                }
                sql.append("(?, ?, ?, ?, ?, ?, ?, ?, ?, ?)");
                PieceGenerationPlanner.PieceInsert p = chunk.get(i);
                int base = i * 10;
                args[base] = p.id();
                args[base + 1] = p.scId();
                args[base + 2] = p.scProductId();
                args[base + 3] = p.serialNo();
                args[base + 4] = p.serialNumber();
                args[base + 5] = p.status();
                args[base + 6] = p.isReplacement();
                args[base + 7] = p.version();
                args[base + 8] = Timestamp.from(p.createdAt());
                args[base + 9] = Timestamp.from(p.updatedAt());
            }
            jdbcTemplate.update(sql.toString(), args);
        }
    }

    @Override
    public void insertPieceOperationsBatch(List<PieceGenerationPlanner.PieceOperationInsert> operations) {
        for (List<PieceGenerationPlanner.PieceOperationInsert> chunk
                : PieceGenerationPlanner.chunk(operations, PieceGenerationConstants.PIECE_BATCH_CHUNK)) {
            StringBuilder sql = new StringBuilder(
                    "INSERT INTO piece_operations "
                            + "(id, sc_id, piece_id, snapshot_step_id, attempt_no, status, version) "
                            + "VALUES ");
            Object[] args = new Object[chunk.size() * 7];
            for (int i = 0; i < chunk.size(); i++) {
                if (i > 0) {
                    sql.append(", ");
                }
                sql.append("(?, ?, ?, ?, ?, ?, ?)");
                PieceGenerationPlanner.PieceOperationInsert op = chunk.get(i);
                int base = i * 7;
                args[base] = op.id();
                args[base + 1] = op.scId();
                args[base + 2] = op.pieceId();
                args[base + 3] = op.snapshotStepId();
                args[base + 4] = op.attemptNo();
                args[base + 5] = op.status();
                args[base + 6] = op.version();
            }
            jdbcTemplate.update(sql.toString(), args);
        }
    }

    @Override
    public void cascadeCancelPiecesAndOperations(UUID scId, UUID actorId, Instant now, String reason) {
        Timestamp ts = Timestamp.from(now);
        // (c) Record one PIECE_CANCELLED event per non-terminal piece before mutating piece status
        jdbcTemplate.update(
                "INSERT INTO piece_events "
                        + "(id, sc_id, piece_id, piece_operation_id, event_type, from_status, to_status, actor_id, occurred_at, note) "
                        + "SELECT gen_random_uuid(), sc_id, id, NULL, 'PIECE_CANCELLED', status, 'CANCELLED', ?, ?, ? "
                        + "FROM pieces "
                        + "WHERE sc_id = ? "
                        + "  AND status NOT IN ('COMPLETED', 'SCRAPPED', 'REJECTED', 'CANCELLED')",
                actorId,
                ts,
                reason,
                scId);
        // (b) Cancel non-terminal piece_operations of those non-terminal pieces
        jdbcTemplate.update(
                "UPDATE piece_operations po "
                        + "SET status = 'CANCELLED', version = po.version + 1 "
                        + "FROM pieces p "
                        + "WHERE po.piece_id = p.id "
                        + "  AND p.sc_id = ? "
                        + "  AND p.status NOT IN ('COMPLETED', 'SCRAPPED', 'REJECTED', 'CANCELLED') "
                        + "  AND po.status NOT IN ('PASSED', 'CONCESSION_ACCEPTED', 'BYPASSED', 'FAILED', 'CANCELLED', 'SUPERSEDED', 'RESOLVED_BY_EXTRA', 'RESOLVED_BY_RETURN')",
                scId);
        // (a) Cancel non-terminal pieces
        jdbcTemplate.update(
                "UPDATE pieces "
                        + "SET status = 'CANCELLED', version = version + 1, updated_at = ? "
                        + "WHERE sc_id = ? "
                        + "  AND status NOT IN ('COMPLETED', 'SCRAPPED', 'REJECTED', 'CANCELLED')",
                ts,
                scId);
        // (d) Short-close/cancel open vendor DCs of this Size Card (Q34-12)
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "UPDATE vendor_dc_trackers "
                            + "SET status = 'CANCELLED', closed_reason = ?, closed_by = ?, closed_at = ?, updated_at = ? "
                            + "WHERE sc_id = ? AND status = ANY(?)");
            ps.setString(1, reason);
            ps.setObject(2, actorId);
            ps.setTimestamp(3, ts);
            ps.setTimestamp(4, ts);
            ps.setObject(5, scId);
            ps.setArray(6, con.createArrayOf("varchar", VendorDcStatus.openStateNames()));
            return ps;
        });
    }

    @Override
    public PieceListCheck checkProductAndCountPieces(
            UUID scId, UUID scProductId, String status, Integer serialNo) {
        StringBuilder where = new StringBuilder("p.sc_id = ? AND p.sc_product_id = ?");
        List<Object> args = new ArrayList<>();
        args.add(scProductId);
        args.add(scId);
        args.add(scId);
        args.add(scProductId);
        if (status != null) {
            where.append(" AND p.status = ?");
            args.add(status);
        }
        if (serialNo != null) {
            where.append(" AND p.serial_no = ?");
            args.add(serialNo);
        }
        return jdbcTemplate.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM sc_products WHERE id = ? AND sc_id = ?) AS product_exists, "
                        + "       (SELECT COUNT(*) FROM pieces p WHERE " + where + ") AS total_count",
                (rs, rowNum) -> new PieceListCheck(
                        rs.getBoolean("product_exists"),
                        rs.getLong("total_count")),
                args.toArray());
    }

    @Override
    public List<PieceListRow> findProductPiecesPage(
            UUID scId, UUID scProductId, String status, Integer serialNo, int limit, int offset) {
        StringBuilder sql = new StringBuilder(
                "SELECT id, serial_no, serial_number, status, is_replacement "
                        + "FROM pieces "
                        + "WHERE sc_id = ? AND sc_product_id = ?");
        List<Object> args = new ArrayList<>();
        args.add(scId);
        args.add(scProductId);
        if (status != null) {
            sql.append(" AND status = ?");
            args.add(status);
        }
        if (serialNo != null) {
            sql.append(" AND serial_no = ?");
            args.add(serialNo);
        }
        sql.append(" ORDER BY serial_no ASC LIMIT ? OFFSET ?");
        args.add(limit);
        args.add(offset);
        return jdbcTemplate.query(
                sql.toString(),
                (rs, rowNum) -> new PieceListRow(
                        MasterDataQuerySupport.readUuid(rs, "id"),
                        rs.getInt("serial_no"),
                        rs.getString("serial_number"),
                        rs.getString("status"),
                        rs.getBoolean("is_replacement")),
                args.toArray());
    }

    @Override
    public List<PieceOperationSummaryRow> findPieceOperationsForPieceIds(Collection<UUID> pieceIds) {
        if (pieceIds == null || pieceIds.isEmpty()) {
            return List.of();
        }
        String placeholders = String.join(", ", Collections.nCopies(pieceIds.size(), "?"));
        return jdbcTemplate.query(
                "SELECT po.piece_id, s.step_order, o.code AS operation_code, o.name AS operation_name, po.status "
                        + "FROM piece_operations po "
                        + "JOIN sc_product_template_steps s ON s.id = po.snapshot_step_id "
                        + "LEFT JOIN operations o ON o.id = s.operation_id "
                        + "WHERE po.piece_id IN (" + placeholders + ") "
                        + "ORDER BY po.piece_id ASC, s.step_order ASC, po.attempt_no ASC",
                (rs, rowNum) -> new PieceOperationSummaryRow(
                        MasterDataQuerySupport.readUuid(rs, "piece_id"),
                        rs.getInt("step_order"),
                        rs.getString("operation_code"),
                        rs.getString("operation_name"),
                        rs.getString("status")),
                pieceIds.toArray());
    }

    @Override
    public Optional<PieceHeaderRow> findPieceHeader(UUID pieceId) {
        List<PieceHeaderRow> rows = jdbcTemplate.query(
                "SELECT p.id AS piece_id, p.serial_no, p.serial_number, p.status, p.is_replacement, p.version, "
                        + "       p.sc_id, sh.sc_number, p.sc_product_id, pr.name AS product_name, "
                        + "       p.created_at, p.updated_at "
                        + "FROM pieces p "
                        + "JOIN sc_headers sh ON sh.id = p.sc_id "
                        + "JOIN sc_products sp ON sp.id = p.sc_product_id "
                        + "JOIN products pr ON pr.id = sp.product_id "
                        + "WHERE p.id = ?",
                (rs, rowNum) -> new PieceHeaderRow(
                        MasterDataQuerySupport.readUuid(rs, "piece_id"),
                        rs.getInt("serial_no"),
                        rs.getString("serial_number"),
                        rs.getString("status"),
                        rs.getBoolean("is_replacement"),
                        rs.getLong("version"),
                        MasterDataQuerySupport.readUuid(rs, "sc_id"),
                        rs.getString("sc_number"),
                        MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                        rs.getString("product_name"),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("updated_at").toInstant()),
                pieceId);
        return rows.stream().findFirst();
    }

    @Override
    public List<PieceDetailResponse.PieceOperationDetail> findPieceOperationsDetail(UUID pieceId) {
        return jdbcTemplate.query(
                "SELECT po.id AS operation_id, s.step_order, s.node_type, "
                        + "       o.code AS operation_code, o.name AS operation_name, "
                        + "       o.kind AS operation_kind, s.is_extra_process, "
                        + "       (s.scoped_piece_id IS NOT NULL) AS piece_scoped, "
                        + "       po.status, po.attempt_no, po.started_at, po.completed_at, "
                        + "       po.started_by, po.completed_by, po.version "
                        + "FROM piece_operations po "
                        + "JOIN sc_product_template_steps s ON s.id = po.snapshot_step_id "
                        + "LEFT JOIN operations o ON o.id = s.operation_id "
                        + "WHERE po.piece_id = ? "
                        + "ORDER BY s.step_order ASC, po.attempt_no ASC",
                (rs, rowNum) -> {
                    Timestamp startedAt = rs.getTimestamp("started_at");
                    Timestamp completedAt = rs.getTimestamp("completed_at");
                    return new PieceDetailResponse.PieceOperationDetail(
                            MasterDataQuerySupport.readUuid(rs, "operation_id"),
                            rs.getInt("step_order"),
                            rs.getString("node_type"),
                            rs.getString("operation_code"),
                            rs.getString("operation_name"),
                            rs.getString("operation_kind"),
                            rs.getBoolean("is_extra_process"),
                            rs.getBoolean("piece_scoped"),
                            rs.getString("status"),
                            rs.getInt("attempt_no"),
                            startedAt == null ? null : startedAt.toInstant(),
                            completedAt == null ? null : completedAt.toInstant(),
                            MasterDataQuerySupport.readUuid(rs, "started_by"),
                            MasterDataQuerySupport.readUuid(rs, "completed_by"),
                            rs.getLong("version"));
                },
                pieceId);
    }

    @Override
    public Optional<List<SummaryProductRow>> findSummaryProductsForSizeCard(UUID scId) {
        List<SummaryProductRow> rows = new ArrayList<>();
        boolean[] scExists = {false};
        jdbcTemplate.query(
                "SELECT sp.id AS sc_product_id, pr.name AS product_name, sp.quantity "
                        + "FROM sc_headers sh "
                        + "LEFT JOIN sc_products sp ON sp.sc_id = sh.id "
                        + "LEFT JOIN products pr ON pr.id = sp.product_id "
                        + "WHERE sh.id = ? "
                        + "ORDER BY sp.id ASC",
                rs -> {
                    scExists[0] = true;
                    UUID scProductId = MasterDataQuerySupport.readUuid(rs, "sc_product_id");
                    if (scProductId != null) {
                        rows.add(new SummaryProductRow(
                                scProductId,
                                rs.getString("product_name"),
                                rs.getInt("quantity")));
                    }
                },
                scId);
        return scExists[0] ? Optional.of(rows) : Optional.empty();
    }

    @Override
    public List<GroupedStatusCountRow> countPiecesByProductAndStatus(UUID scId) {
        return jdbcTemplate.query(
                "SELECT sc_product_id, status, COUNT(*) AS cnt "
                        + "FROM pieces "
                        + "WHERE sc_id = ? "
                        + "GROUP BY sc_product_id, status",
                (rs, rowNum) -> new GroupedStatusCountRow(
                        MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                        rs.getString("status"),
                        rs.getInt("cnt")),
                scId);
    }

    @Override
    public List<GroupedStatusCountRow> countOperationsByProductAndStatus(UUID scId) {
        return jdbcTemplate.query(
                "SELECT p.sc_product_id, po.status, COUNT(*) AS cnt "
                        + "FROM piece_operations po "
                        + "JOIN pieces p ON p.id = po.piece_id "
                        + "WHERE po.sc_id = ? "
                        + "GROUP BY p.sc_product_id, po.status",
                (rs, rowNum) -> new GroupedStatusCountRow(
                        MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                        rs.getString("status"),
                        rs.getInt("cnt")),
                scId);
    }

    @Override
    public Optional<ToleranceProductHeaderRow> findToleranceProductHeader(UUID scId, UUID scProductId) {
        List<ToleranceProductHeaderRow> rows = jdbcTemplate.query(
                "SELECT sp.id AS sc_product_id, pr.name AS product_name, sp.quantity, "
                        + "       COALESCE(pns.node_status, 'PENDING') AS design_status "
                        + "FROM sc_products sp "
                        + "JOIN products pr ON pr.id = sp.product_id "
                        + "LEFT JOIN sc_product_template_steps ds "
                        + "       ON ds.sc_id = sp.sc_id AND ds.sc_product_id = sp.id AND ds.node_type = 'DESIGN' "
                        + "LEFT JOIN sc_product_node_statuses pns ON pns.snapshot_step_id = ds.id "
                        + "WHERE sp.sc_id = ? AND sp.id = ?",
                (rs, rowNum) -> new ToleranceProductHeaderRow(
                        MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                        rs.getString("product_name"),
                        rs.getInt("quantity"),
                        rs.getString("design_status")),
                scId,
                scProductId);
        return rows.stream().findFirst();
    }

    @Override
    public List<ToleranceStepRow> findToleranceStepsForProduct(UUID scId, UUID scProductId) {
        return jdbcTemplate.query(
                "SELECT s.id AS snapshot_step_id, s.step_order, s.node_type, "
                        + "       o.code AS operation_code, o.name AS operation_name "
                        + "FROM sc_product_template_steps s "
                        + "LEFT JOIN operations o ON o.id = s.operation_id "
                        + "WHERE s.sc_id = ? AND s.sc_product_id = ? "
                        + "  AND s.node_type IN ('OPERATION', 'QC') "
                        + "ORDER BY s.step_order ASC",
                (rs, rowNum) -> new ToleranceStepRow(
                        MasterDataQuerySupport.readUuid(rs, "snapshot_step_id"),
                        rs.getInt("step_order"),
                        rs.getString("node_type"),
                        rs.getString("operation_code"),
                        rs.getString("operation_name")),
                scId,
                scProductId);
    }

    @Override
    public List<ToleranceParameterRow> findToleranceParametersForProduct(UUID scId, UUID scProductId) {
        return jdbcTemplate.query(
                "SELECT p.id AS parameter_id, p.snapshot_step_id, p.code, p.name, p.kind, p.data_type, p.unit, "
                        + "       p.param_order, p.options_json::text AS options_json, p.is_optional, "
                        + "       p.expected_numeric, p.expected_bool, p.expected_option_code, p.expected_option_label, "
                        + "       dv.id AS dv_id, dv.min_value, dv.target_value, dv.max_value "
                        + "FROM sc_product_step_parameters p "
                        + "JOIN sc_product_template_steps s ON s.id = p.snapshot_step_id "
                        + "LEFT JOIN sc_product_dynamic_values dv "
                        + "       ON dv.snapshot_step_id = p.snapshot_step_id AND dv.step_parameter_id = p.id "
                        + "WHERE p.sc_id = ? AND p.sc_product_id = ? "
                        + "  AND s.node_type IN ('OPERATION', 'QC') "
                        + "ORDER BY s.step_order ASC, p.param_order ASC",
                JdbcOrderRepository::mapToleranceParameterRow,
                scId,
                scProductId);
    }

    @Override
    public Optional<PieceOperationToleranceHeaderRow> findPieceOperationToleranceHeader(UUID pieceOperationId) {
        List<PieceOperationToleranceHeaderRow> rows = jdbcTemplate.query(
                "SELECT po.id AS piece_operation_id, po.piece_id, p.serial_number, p.sc_product_id, "
                        + "       po.snapshot_step_id, s.step_order, o.code AS operation_code, o.name AS operation_name "
                        + "FROM piece_operations po "
                        + "JOIN pieces p ON p.id = po.piece_id "
                        + "JOIN sc_product_template_steps s ON s.id = po.snapshot_step_id "
                        + "LEFT JOIN operations o ON o.id = s.operation_id "
                        + "WHERE po.id = ?",
                (rs, rowNum) -> new PieceOperationToleranceHeaderRow(
                        MasterDataQuerySupport.readUuid(rs, "piece_operation_id"),
                        MasterDataQuerySupport.readUuid(rs, "piece_id"),
                        rs.getString("serial_number"),
                        MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                        MasterDataQuerySupport.readUuid(rs, "snapshot_step_id"),
                        rs.getInt("step_order"),
                        rs.getString("operation_code"),
                        rs.getString("operation_name")),
                pieceOperationId);
        return rows.stream().findFirst();
    }

    @Override
    public List<ToleranceParameterRow> findToleranceParametersForStep(UUID snapshotStepId) {
        return jdbcTemplate.query(
                "SELECT p.id AS parameter_id, p.snapshot_step_id, p.code, p.name, p.kind, p.data_type, p.unit, "
                        + "       p.param_order, p.options_json::text AS options_json, p.is_optional, "
                        + "       p.expected_numeric, p.expected_bool, p.expected_option_code, p.expected_option_label, "
                        + "       dv.id AS dv_id, dv.min_value, dv.target_value, dv.max_value "
                        + "FROM sc_product_step_parameters p "
                        + "LEFT JOIN sc_product_dynamic_values dv "
                        + "       ON dv.snapshot_step_id = p.snapshot_step_id AND dv.step_parameter_id = p.id "
                        + "WHERE p.snapshot_step_id = ? "
                        + "ORDER BY p.param_order ASC",
                JdbcOrderRepository::mapToleranceParameterRow,
                snapshotStepId);
    }

    private static ToleranceParameterRow mapToleranceParameterRow(ResultSet rs, int rowNum) throws SQLException {
        return new ToleranceParameterRow(
                MasterDataQuerySupport.readUuid(rs, "parameter_id"),
                MasterDataQuerySupport.readUuid(rs, "snapshot_step_id"),
                rs.getString("code"),
                rs.getString("name"),
                rs.getString("kind"),
                rs.getString("data_type"),
                rs.getString("unit"),
                rs.getInt("param_order"),
                rs.getString("options_json"),
                rs.getBigDecimal("expected_numeric"),
                rs.getObject("expected_bool", Boolean.class),
                rs.getString("expected_option_code"),
                rs.getString("expected_option_label"),
                rs.getBigDecimal("min_value"),
                rs.getBigDecimal("target_value"),
                rs.getBigDecimal("max_value"),
                MasterDataQuerySupport.readUuid(rs, "dv_id") != null,
                rs.getBoolean("is_optional"));
    }

    @Override
    public void confirmScProductDesign(UUID scId, UUID scProductId, Instant now) {
        jdbcTemplate.update(
                "UPDATE sc_products SET design_confirmed = TRUE, updated_at = ? WHERE id = ? AND sc_id = ?",
                Timestamp.from(now),
                scProductId,
                scId);
    }

    @Override
    public void clearScProductDesignConfirmed(UUID scId, UUID scProductId, Instant now) {
        jdbcTemplate.update(
                "UPDATE sc_products SET design_confirmed = FALSE, updated_at = ? WHERE id = ? AND sc_id = ?",
                Timestamp.from(now),
                scProductId,
                scId);
    }
}
