package com.velan.production.order.internal.application;

import com.velan.production.integration.api.RmMaterialQuantitiesSyncedEvent;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Per-product-line idempotent auto-start service.
 * Event listeners hold NO outer transaction and NO row lock. Each product line runs
 * in its own REQUIRES_NEW transaction with FOR UPDATE locking on sc_products -> sc_headers.
 */
@Service
public class AutoStartProductionService {

    public record AutoStartSizeCardRequestedEvent(UUID scId) {
    }

    private static final Logger log = LoggerFactory.getLogger(AutoStartProductionService.class);
    private static final String REASON_QTY_REDUCED = "RM_ISSUED_QTY_REDUCED";

    private final NamedParameterJdbcTemplate jdbcTemplate;
    private final TransactionTemplate requiresNewTx;

    @Autowired
    public AutoStartProductionService(
            NamedParameterJdbcTemplate jdbcTemplate,
            PlatformTransactionManager transactionManager) {
        this.jdbcTemplate = jdbcTemplate;
        this.requiresNewTx = new TransactionTemplate(transactionManager);
        this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onRmMaterialQuantitiesSynced(RmMaterialQuantitiesSyncedEvent event) {
        if (event == null || event.affectedRmScIds() == null || event.affectedRmScIds().isEmpty()) {
            return;
        }
        Set<String> rmScIds = event.affectedRmScIds();
        List<UUID> scIds = jdbcTemplate.queryForList("""
                SELECT id
                FROM sc_headers
                WHERE rm_sc_ref IN (:rmScIds)
                  AND status NOT IN ('CANCELLED', 'ARCHIVED')
                """, new MapSqlParameterSource("rmScIds", rmScIds), UUID.class);
        for (UUID scId : scIds) {
            try {
                autoStartForSizeCard(scId);
            } catch (Exception ex) {
                log.warn("Auto-start failed for scId={}: {}", scId, ex.getMessage());
            }
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onAutoStartRequested(AutoStartSizeCardRequestedEvent event) {
        if (event == null || event.scId() == null) {
            return;
        }
        try {
            autoStartForSizeCard(event.scId());
        } catch (Exception ex) {
            log.warn("Auto-start failed for scId={}: {}", event.scId(), ex.getMessage());
        }
    }

    /**
     * Runs each product line in its own REQUIRES_NEW transaction so a failed SQL
     * statement on one line never aborts PostgreSQL's transaction for other lines
     * or for the caller (RM sync / design Save / manual override).
     */
    public int autoStartForSizeCard(UUID scId) {
        List<UUID> productIds = jdbcTemplate.queryForList("""
                SELECT sp.id
                FROM sc_products sp
                JOIN sc_headers sh ON sh.id = sp.sc_id
                WHERE sp.sc_id = :scId
                  AND sh.status NOT IN ('CANCELLED', 'ARCHIVED')
                  AND sh.rm_deleted_at IS NULL
                  AND sp.rm_deleted_at IS NULL
                ORDER BY sp.id ASC
                """, new MapSqlParameterSource("scId", scId), UUID.class);

        int totalReleased = 0;
        for (UUID scProductId : productIds) {
            try {
                Integer released = requiresNewTx.execute(status -> processProductLineInNewTx(scId, scProductId));
                if (released != null && released > 0) {
                    totalReleased += released;
                }
            } catch (Exception ex) {
                log.warn("Auto-start failed for scId={} scProductId={}: {}", scId, scProductId, ex.getMessage());
            }
        }
        return totalReleased;
    }

    private int processProductLineInNewTx(UUID scId, UUID scProductId) {
        // Canonical lock order inside the per-line REQUIRES_NEW transaction:
        // sc_products (FOR UPDATE) -> sc_headers (FOR UPDATE)
        List<ProductRow> products = jdbcTemplate.query("""
                SELECT sp.id,
                       sp.quantity,
                       sp.is_stock,
                       sp.design_confirmed,
                       sp.rm_item_id,
                       sp.rm_issued_qty,
                       sp.rm_requested_qty,
                       sp.rm_deleted_at IS NOT NULL AS rm_deleted,
                       sp.set_half,
                       pm.status AS mat_status,
                       pm.source AS mat_source
                FROM sc_products sp
                LEFT JOIN sc_product_material pm ON pm.sc_product_id = sp.id
                WHERE sp.sc_id = :scId
                ORDER BY sp.id ASC
                FOR UPDATE OF sp
                """,
                new MapSqlParameterSource("scId", scId),
                (rs, rowNum) -> new ProductRow(
                        UUID.fromString(rs.getString("id")),
                        rs.getInt("quantity"),
                        rs.getBoolean("is_stock"),
                        rs.getBoolean("design_confirmed"),
                        rs.getString("rm_item_id"),
                        rs.getBigDecimal("rm_issued_qty"),
                        rs.getBigDecimal("rm_requested_qty"),
                        rs.getBoolean("rm_deleted"),
                        rs.getString("set_half"),
                        rs.getString("mat_status"),
                        rs.getString("mat_source")));

        List<ScHeaderRow> headers = jdbcTemplate.query("""
                SELECT id, sc_number, status, rm_sc_ref, rm_deleted_at IS NOT NULL AS rm_deleted
                FROM sc_headers
                WHERE id = :scId
                FOR UPDATE
                """,
                new MapSqlParameterSource("scId", scId),
                (rs, rowNum) -> new ScHeaderRow(
                        UUID.fromString(rs.getString("id")),
                        rs.getString("sc_number"),
                        rs.getString("status"),
                        rs.getString("rm_sc_ref"),
                        rs.getBoolean("rm_deleted")));
        if (headers.isEmpty()) {
            return 0;
        }
        ScHeaderRow header = headers.getFirst();
        if ("CANCELLED".equals(header.status()) || "ARCHIVED".equals(header.status()) || header.rmDeleted()) {
            return 0;
        }

        ProductRow p = products.stream()
                .filter(row -> row.id().equals(scProductId))
                .findFirst()
                .orElse(null);
        if (p == null || p.isStock() || p.rmDeleted() || p.quantity() <= 0 || !p.designConfirmed()) {
            return 0;
        }

        boolean hasAnyRmLinked = false;
        boolean allRmLinkedFullyIssued = true;
        for (ProductRow row : products) {
            if (row.isStock() || row.rmDeleted()) {
                continue;
            }
            if (isNonBlank(row.rmItemId())) {
                hasAnyRmLinked = true;
                boolean rowManualIssued = "MANUAL".equals(row.matSource()) && "ISSUED".equals(row.matStatus());
                boolean rowRmFullyIssued = row.rmRequestedQty() != null
                        && row.rmRequestedQty().signum() > 0
                        && row.rmIssuedQty() != null
                        && row.rmIssuedQty().compareTo(row.rmRequestedQty()) >= 0;
                if (!rowManualIssued && !rowRmFullyIssued) {
                    allRmLinkedFullyIssued = false;
                }
            }
        }
        boolean mainProductEligibleAsIssued = hasAnyRmLinked && allRmLinkedFullyIssued;

        List<UUID> operationStepIds = jdbcTemplate.queryForList("""
                SELECT id
                FROM sc_product_template_steps
                WHERE sc_id = :scId
                  AND sc_product_id = :scProductId
                  AND node_type = 'OPERATION'
                  AND scoped_piece_id IS NULL
                ORDER BY step_order ASC
                """,
                new MapSqlParameterSource()
                        .addValue("scId", header.id())
                        .addValue("scProductId", p.id()),
                UUID.class);
        if (operationStepIds.isEmpty()) {
            return 0;
        }

        boolean isManualIssued = "MANUAL".equals(p.matSource()) && "ISSUED".equals(p.matStatus());
        int targetPieces;
        if (isManualIssued) {
            targetPieces = p.quantity();
        } else if (isNonBlank(p.rmItemId())) {
            if ("HM".equalsIgnoreCase(p.setHalf()) || "LM".equalsIgnoreCase(p.setHalf())) {
                int totalSetPieces = p.quantity() * 2;
                int releasedTotal = computeIssuedPieces(totalSetPieces, p.rmIssuedQty(), p.rmRequestedQty());
                targetPieces = "HM".equalsIgnoreCase(p.setHalf())
                        ? (releasedTotal + 1) / 2
                        : releasedTotal / 2;
            } else {
                targetPieces = computeIssuedPieces(p.quantity(), p.rmIssuedQty(), p.rmRequestedQty());
            }
        } else {
            targetPieces = mainProductEligibleAsIssued ? p.quantity() : 0;
        }

        Integer existingObj = jdbcTemplate.queryForObject("""
                SELECT COUNT(DISTINCT serial_number)
                FROM pieces
                WHERE sc_id = :scId
                  AND sc_product_id = :scProductId
                  AND is_replacement = FALSE
                """,
                new MapSqlParameterSource()
                        .addValue("scId", header.id())
                        .addValue("scProductId", p.id()),
                Integer.class);
        int existingCount = existingObj == null ? 0 : existingObj;

        if (!isManualIssued && isNonBlank(p.rmItemId()) && existingCount > targetPieces) {
            upsertQtyReducedAttention(header, p, existingCount, targetPieces);
            return 0;
        }

        int toRelease = targetPieces - existingCount;
        if (toRelease <= 0) {
            return 0;
        }

        if (!"ACTIVE".equals(header.status())) {
            jdbcTemplate.update("""
                    UPDATE sc_headers
                    SET status = 'ACTIVE',
                        version = version + 1,
                        updated_at = NOW()
                    WHERE id = :scId
                      AND status = 'DRAFT_INTAKE'
                    """, new MapSqlParameterSource("scId", header.id()));
        }

        String shortId = p.id().toString().substring(0, 4).toUpperCase();
        List<MapSqlParameterSource> pieceBatch = new ArrayList<>(toRelease);
        List<MapSqlParameterSource> opBatch = new ArrayList<>(toRelease * operationStepIds.size());
        for (int i = 1; i <= toRelease; i++) {
            int serialNo = existingCount + i;
            UUID pieceId = UUID.randomUUID();
            String serialNumber = header.scNumber() + "-" + shortId + "-" + String.format("%03d", serialNo);
            pieceBatch.add(new MapSqlParameterSource()
                    .addValue("id", pieceId)
                    .addValue("scId", header.id())
                    .addValue("scProductId", p.id())
                    .addValue("serialNo", serialNo)
                    .addValue("serialNumber", serialNumber));
            for (int stepIdx = 0; stepIdx < operationStepIds.size(); stepIdx++) {
                opBatch.add(new MapSqlParameterSource()
                        .addValue("id", UUID.randomUUID())
                        .addValue("scId", header.id())
                        .addValue("pieceId", pieceId)
                        .addValue("snapshotStepId", operationStepIds.get(stepIdx))
                        .addValue("status", stepIdx == 0 ? "READY" : "PENDING"));
            }
        }

        jdbcTemplate.batchUpdate("""
                INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status, is_replacement, version, created_at, updated_at)
                VALUES (:id, :scId, :scProductId, :serialNo, :serialNumber, 'IN_PRODUCTION', FALSE, 0, NOW(), NOW())
                ON CONFLICT (serial_number) DO NOTHING
                """, pieceBatch.toArray(new MapSqlParameterSource[0]));

        jdbcTemplate.batchUpdate("""
                INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status, version)
                VALUES (:id, :scId, :pieceId, :snapshotStepId, 1, :status, 0)
                ON CONFLICT (piece_id, snapshot_step_id, attempt_no) DO NOTHING
                """, opBatch.toArray(new MapSqlParameterSource[0]));

        log.info("Auto-started {} pieces for scId={} scProductId={} (total={}/{})",
                toRelease, header.id(), p.id(), existingCount + toRelease, p.quantity());
        return toRelease;
    }

    private int computeIssuedPieces(int quantity, BigDecimal issuedQty, BigDecimal requestedQty) {
        if (quantity <= 0 || issuedQty == null || requestedQty == null
                || requestedQty.signum() <= 0 || issuedQty.signum() <= 0) {
            return 0;
        }
        int computed = BigDecimal.valueOf(quantity)
                .multiply(issuedQty)
                .divide(requestedQty, 0, RoundingMode.FLOOR)
                .intValue();
        return Math.max(0, Math.min(quantity, computed));
    }

    private void upsertQtyReducedAttention(
            ScHeaderRow header,
            ProductRow p,
            int releasedCount,
            int newTargetPieces) {
        String fingerprint = sha256Hex(REASON_QTY_REDUCED + ":" + p.id());
        String detailJson = String.format(
                "{\"scProductId\":\"%s\",\"releasedPieces\":%d,\"newTargetPieces\":%d,\"rmIssuedQty\":%s,\"rmRequestedQty\":%s,\"message\":\"RM lowered issued qty below already released pieces\"}",
                p.id(),
                releasedCount,
                newTargetPieces,
                p.rmIssuedQty() == null ? "0" : p.rmIssuedQty().toPlainString(),
                p.rmRequestedQty() == null ? "0" : p.rmRequestedQty().toPlainString());

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("id", UUID.randomUUID())
                .addValue("reasonCode", REASON_QTY_REDUCED)
                .addValue("rmScId", header.rmScRef())
                .addValue("scId", header.id())
                .addValue("rmItemId", p.rmItemId())
                .addValue("scNumber", header.scNumber())
                .addValue("detailJson", detailJson)
                .addValue("fingerprint", fingerprint);

        int updated = jdbcTemplate.update("""
                UPDATE rm_intake_attention
                SET detail_json = CAST(:detailJson AS JSONB),
                    sc_id = :scId,
                    rm_item_id = :rmItemId,
                    sc_number = :scNumber
                WHERE COALESCE(rm_sc_id, '') = COALESCE(:rmScId, '')
                  AND reason_code = :reasonCode
                  AND fingerprint = :fingerprint
                  AND status = 'OPEN'
                """, params);
        if (updated == 0) {
            jdbcTemplate.update("""
                    INSERT INTO rm_intake_attention (
                        id, reason_code, severity, rm_sc_id, sc_id, rm_item_id, sc_number,
                        detail_json, fingerprint, status, created_at
                    )
                    VALUES (
                        :id, :reasonCode, 'WARN', :rmScId, :scId, :rmItemId, :scNumber,
                        CAST(:detailJson AS JSONB), :fingerprint, 'OPEN', NOW()
                    )
                    ON CONFLICT (COALESCE(rm_sc_id, ''), reason_code, fingerprint)
                    WHERE status IN ('OPEN', 'DISMISSED')
                    DO UPDATE SET detail_json = CAST(:detailJson AS JSONB)
                    WHERE rm_intake_attention.status = 'OPEN'
                    """, params);
        }
    }

    private static boolean isNonBlank(String s) {
        return s != null && !s.isBlank();
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    private record ScHeaderRow(UUID id, String scNumber, String status, String rmScRef, boolean rmDeleted) {
    }

    private record ProductRow(
            UUID id,
            int quantity,
            boolean isStock,
            boolean designConfirmed,
            String rmItemId,
            BigDecimal rmIssuedQty,
            BigDecimal rmRequestedQty,
            boolean rmDeleted,
            String setHalf,
            String matStatus,
            String matSource) {
    }
}
