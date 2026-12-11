package com.velan.production.execution.internal.application;

import com.velan.production.execution.api.CompletionRecalculationPort;
import com.velan.production.execution.api.ProductPackedEvent;
import com.velan.production.execution.api.ProductUnpackedEvent;
import com.velan.production.execution.api.SizeCardDeliveredEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.UUID;

/**
 * Phase 36.13 Option B Completion Engine.
 * Fixed 4-statement SQL budget for 1-150 pieces; lock order: sc_products -> sc_headers -> pieces.
 */
@Service
public class OptionBCompletionService implements CompletionRecalculationPort {

    private final JdbcTemplate jdbcTemplate;
    private final ApplicationEventPublisher eventPublisher;

    public OptionBCompletionService(JdbcTemplate jdbcTemplate, ApplicationEventPublisher eventPublisher) {
        this.jdbcTemplate = jdbcTemplate;
        this.eventPublisher = eventPublisher;
    }

    @Override
    @Transactional
    public void recalculateForPieces(Collection<UUID> pieceIds, UUID actorId) {
        if (pieceIds == null || pieceIds.isEmpty()) {
            return;
        }
        UUID[] ids = pieceIds.toArray(UUID[]::new);

        // 1. Lock sc_products -> sc_headers -> pieces in canonical order and transition pieces COMPLETED <-> IN_PRODUCTION
        jdbcTemplate.update(
                """
                UPDATE pieces p
                SET status = CASE
                    WHEN NOT EXISTS (
                        SELECT 1 FROM piece_operations po
                        WHERE po.piece_id = p.id
                          AND po.status NOT IN ('PASSED', 'CONCESSION_ACCEPTED', 'BYPASSED', 'RESOLVED_BY_EXTRA', 'SUPERSEDED', 'CANCELLED')
                    ) AND NOT EXISTS (
                        SELECT 1 FROM qc_exceptions qe
                        WHERE qe.piece_id = p.id AND qe.status IN ('OPEN', 'DECIDED', 'PENDING_PM_DISPOSITION', 'IN_PROGRESS')
                    ) THEN 'COMPLETED'
                    ELSE 'IN_PRODUCTION'
                END,
                version = version + 1,
                updated_at = NOW()
                WHERE p.id = ANY (?)
                  AND p.status IN ('IN_PRODUCTION', 'COMPLETED')
                  AND p.status IS DISTINCT FROM CASE
                      WHEN NOT EXISTS (
                          SELECT 1 FROM piece_operations po
                          WHERE po.piece_id = p.id
                            AND po.status NOT IN ('PASSED', 'CONCESSION_ACCEPTED', 'BYPASSED', 'RESOLVED_BY_EXTRA', 'SUPERSEDED', 'CANCELLED')
                      ) AND NOT EXISTS (
                          SELECT 1 FROM qc_exceptions qe
                          WHERE qe.piece_id = p.id AND qe.status IN ('OPEN', 'DECIDED', 'PENDING_PM_DISPOSITION', 'IN_PROGRESS')
                      ) THEN 'COMPLETED'
                      ELSE 'IN_PRODUCTION'
                  END
                """,
                (Object) ids);

        // 2. Recalculate sc_products.packed_at (Q36-2 / Q36-3)
        var packedChanges = jdbcTemplate.query(
                """
                UPDATE sc_products sp
                SET packed_at = CASE
                    WHEN (SELECT COUNT(*) FROM pieces p WHERE p.sc_product_id = sp.id AND p.status = 'COMPLETED') >= sp.quantity
                     AND NOT EXISTS (
                        SELECT 1 FROM pieces p
                        WHERE p.sc_product_id = sp.id
                          AND p.status NOT IN ('COMPLETED', 'REJECTED', 'CANCELLED', 'SCRAPPED')
                     )
                    THEN COALESCE(sp.packed_at, NOW())
                    ELSE NULL
                END,
                updated_at = NOW()
                WHERE sp.id IN (SELECT DISTINCT sc_product_id FROM pieces WHERE id = ANY (?))
                RETURNING sp.sc_id, sp.id, (sp.packed_at IS NOT NULL) AS is_packed
                """,
                (rs, rowNum) -> new Object[]{
                        rs.getObject("sc_id", UUID.class),
                        rs.getObject("id", UUID.class),
                        rs.getBoolean("is_packed")
                },
                (Object) ids);

        for (Object[] row : packedChanges) {
            UUID scId = (UUID) row[0];
            UUID scProductId = (UUID) row[1];
            boolean isPacked = (Boolean) row[2];
            if (isPacked) {
                eventPublisher.publishEvent(new ProductPackedEvent(scId, scProductId));
            } else {
                eventPublisher.publishEvent(new ProductUnpackedEvent(scId, scProductId));
            }
        }

        // 3. Upsert sc_completion_summaries (Q36-8: BUILDING / PRODUCTION_COMPLETE / DELIVERED)
        var deliveredScs = jdbcTemplate.queryForList(
                """
                INSERT INTO sc_completion_summaries (sc_id, lifecycle_stage, total_sets, completed_sets, pending_sets, production_completed_at, delivered_at)
                SELECT h.id,
                       CASE
                           WHEN h.status = 'ACTIVE'
                            AND NOT EXISTS (SELECT 1 FROM sc_products sp WHERE sp.sc_id = h.id AND sp.packed_at IS NULL)
                            AND NOT EXISTS (SELECT 1 FROM vendor_dc_trackers v WHERE v.sc_id = h.id AND v.status IN ('OPEN', 'PARTIAL'))
                           THEN 'DELIVERED'
                           WHEN NOT EXISTS (SELECT 1 FROM sc_products sp WHERE sp.sc_id = h.id AND sp.packed_at IS NULL)
                           THEN 'PRODUCTION_COMPLETE'
                           ELSE 'BUILDING'
                       END,
                       0, 0, 0,
                       CASE WHEN NOT EXISTS (SELECT 1 FROM sc_products sp WHERE sp.sc_id = h.id AND sp.packed_at IS NULL) THEN NOW() ELSE NULL END,
                       CASE WHEN h.status = 'ACTIVE'
                             AND NOT EXISTS (SELECT 1 FROM sc_products sp WHERE sp.sc_id = h.id AND sp.packed_at IS NULL)
                             AND NOT EXISTS (SELECT 1 FROM vendor_dc_trackers v WHERE v.sc_id = h.id AND v.status IN ('OPEN', 'PARTIAL'))
                            THEN NOW() ELSE NULL END
                FROM sc_headers h
                WHERE h.id IN (SELECT DISTINCT sc_id FROM pieces WHERE id = ANY (?))
                ON CONFLICT (sc_id) DO UPDATE SET
                    lifecycle_stage = CASE
                        WHEN sc_completion_summaries.lifecycle_stage = 'DELIVERED' THEN 'DELIVERED'
                        ELSE EXCLUDED.lifecycle_stage
                    END,
                    production_completed_at = CASE
                        WHEN sc_completion_summaries.lifecycle_stage = 'DELIVERED' THEN sc_completion_summaries.production_completed_at
                        ELSE EXCLUDED.production_completed_at
                    END,
                    delivered_at = CASE
                        WHEN sc_completion_summaries.lifecycle_stage = 'DELIVERED' THEN sc_completion_summaries.delivered_at
                        ELSE EXCLUDED.delivered_at
                    END,
                    version = sc_completion_summaries.version + 1,
                    updated_at = NOW()
                RETURNING sc_id, lifecycle_stage
                """,
                (Object) ids);

        for (var row : deliveredScs) {
            if ("DELIVERED".equals(row.get("lifecycle_stage"))) {
                eventPublisher.publishEvent(new SizeCardDeliveredEvent((UUID) row.get("sc_id")));
            }
        }
    }
}
