package com.velan.production.execution.internal.application;

import com.velan.production.execution.api.CompletionRecalculationPort;
import com.velan.production.execution.api.ProductPackedEvent;
import com.velan.production.execution.api.ProductUnpackedEvent;
import com.velan.production.execution.api.SizeCardDeliveredEvent;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Phase 36.13 Option B Completion Engine.
 * At most 4 SQL statements for 1-150 pieces; lock order: sc_products -> sc_headers -> pieces.
 */
@Service
public class OptionBCompletionService implements CompletionRecalculationPort {

    private record PieceStatusChange(UUID id, UUID scId, String fromStatus, String toStatus) {
    }

    private final JdbcTemplate jdbcTemplate;
    private final ApplicationEventPublisher eventPublisher;
    private final AuditService auditService;

    public OptionBCompletionService(JdbcTemplate jdbcTemplate, ApplicationEventPublisher eventPublisher) {
        this.jdbcTemplate = jdbcTemplate;
        this.eventPublisher = eventPublisher;
        this.auditService = null;
    }

    @Autowired
    public OptionBCompletionService(
            ObjectProvider<JdbcTemplate> jdbcTemplateProvider,
            ApplicationEventPublisher eventPublisher,
            ObjectProvider<AuditService> auditServiceProvider) {
        this.jdbcTemplate = jdbcTemplateProvider != null ? jdbcTemplateProvider.getIfAvailable() : null;
        this.eventPublisher = eventPublisher;
        this.auditService = auditServiceProvider != null ? auditServiceProvider.getIfAvailable() : null;
    }

    @Override
    @Transactional
    public void recalculateForPieces(Collection<UUID> pieceIds, UUID actorId) {
        if (pieceIds == null || pieceIds.isEmpty()) {
            return;
        }
        UUID[] ids = pieceIds.toArray(UUID[]::new);

        // 1. Lock pieces in canonical order and return each changed status for event creation.
        List<PieceStatusChange> pieceChanges = jdbcTemplate.query(
                """
                WITH previous AS (
                    SELECT p0.id, p0.status AS old_status
                    FROM pieces p0
                    WHERE p0.id = ANY (?)
                    ORDER BY p0.id
                    FOR UPDATE
                )
                UPDATE pieces p
                SET status = CASE
                    WHEN NOT EXISTS (
                        SELECT 1 FROM piece_operations po
                        WHERE po.piece_id = p.id
                          AND po.status NOT IN ('PASSED', 'CONCESSION_ACCEPTED', 'BYPASSED', 'RESOLVED_BY_EXTRA', 'RESOLVED_BY_RETURN', 'SUPERSEDED', 'CANCELLED')
                    ) AND NOT EXISTS (
                        SELECT 1 FROM qc_exceptions qe
                        WHERE qe.piece_id = p.id AND qe.status IN ('OPEN', 'DECIDED')
                    ) THEN 'COMPLETED'
                    ELSE 'IN_PRODUCTION'
                END,
                version = version + 1,
                updated_at = NOW()
                FROM previous
                WHERE p.id = previous.id
                  AND p.id = ANY (?)
                  AND p.status IN ('IN_PRODUCTION', 'IN_PRODUCTION_REWORK', 'IN_PRODUCTION_EXTRA_PROCESS', 'COMPLETED')
                  AND p.status IS DISTINCT FROM CASE
                      WHEN NOT EXISTS (
                          SELECT 1 FROM piece_operations po
                          WHERE po.piece_id = p.id
                            AND po.status NOT IN ('PASSED', 'CONCESSION_ACCEPTED', 'BYPASSED', 'RESOLVED_BY_EXTRA', 'RESOLVED_BY_RETURN', 'SUPERSEDED', 'CANCELLED')
                      ) AND NOT EXISTS (
                          SELECT 1 FROM qc_exceptions qe
                          WHERE qe.piece_id = p.id AND qe.status IN ('OPEN', 'DECIDED')
                      ) THEN 'COMPLETED'
                      ELSE 'IN_PRODUCTION'
                  END
                RETURNING p.id, p.sc_id, previous.old_status AS old_status, p.status AS new_status
                """,
                (rs, rowNum) -> new PieceStatusChange(
                        rs.getObject("id", UUID.class),
                        rs.getObject("sc_id", UUID.class),
                        rs.getString("old_status"),
                        rs.getString("new_status")),
                (Object) ids,
                (Object) ids);

        if (!pieceChanges.isEmpty()) {
            UUID[] changedScIds = pieceChanges.stream().map(c -> c.scId()).toArray(UUID[]::new);
            UUID[] changedPieceIds = pieceChanges.stream().map(c -> c.id()).toArray(UUID[]::new);
            String[] fromStatuses = pieceChanges.stream().map(c -> c.fromStatus()).toArray(String[]::new);
            String[] toStatuses = pieceChanges.stream().map(c -> c.toStatus()).toArray(String[]::new);
            jdbcTemplate.update(
                    """
                    INSERT INTO piece_events (
                        id, sc_id, piece_id, piece_operation_id, event_type,
                        from_status, to_status, actor_id, occurred_at, note
                    )
                    SELECT gen_random_uuid(), e.sc_id, e.piece_id, NULL,
                           CASE
                               WHEN e.from_status IN ('IN_PRODUCTION', 'IN_PRODUCTION_REWORK', 'IN_PRODUCTION_EXTRA_PROCESS') AND e.to_status = 'COMPLETED'
                                   THEN 'PIECE_COMPLETED'
                               WHEN e.from_status = 'COMPLETED' AND e.to_status = 'IN_PRODUCTION'
                                   THEN 'PIECE_REOPENED'
                               WHEN e.from_status IN ('IN_PRODUCTION_REWORK', 'IN_PRODUCTION_EXTRA_PROCESS') AND e.to_status = 'IN_PRODUCTION'
                                   THEN 'PIECE_RESUMED'
                           END,
                           e.from_status, e.to_status, ?::uuid, NOW(), NULL
                    FROM unnest(?::uuid[], ?::uuid[], ?::text[], ?::text[])
                         AS e(sc_id, piece_id, from_status, to_status)
                    """,
                    actorId,
                    (Object) changedScIds,
                    (Object) changedPieceIds,
                    (Object) fromStatuses,
                    (Object) toStatuses);
        }

        List<AuditEvent> auditEvents = new ArrayList<>();
        for (PieceStatusChange change : pieceChanges) {
            auditEvents.add(AuditEvent.of(
                    AuditAction.STATUS_CHANGE,
                    "PIECE",
                    change.id().toString(),
                    change.scId(),
                    Map.of("status", change.fromStatus()),
                    Map.of("status", change.toStatus()),
                    "Option B completion recalculation"));
        }

        List<Object> domainEvents = new ArrayList<>();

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
                domainEvents.add(new ProductPackedEvent(scId, scProductId));
                auditEvents.add(AuditEvent.of(
                        AuditAction.STATUS_CHANGE,
                        "SC_PRODUCT",
                        scProductId.toString(),
                        scId,
                        Map.of("packed", false),
                        Map.of("packed", true),
                        "Product packed"));
            } else {
                domainEvents.add(new ProductUnpackedEvent(scId, scProductId));
                auditEvents.add(AuditEvent.of(
                        AuditAction.STATUS_CHANGE,
                        "SC_PRODUCT",
                        scProductId.toString(),
                        scId,
                        Map.of("packed", true),
                        Map.of("packed", false),
                        "Product unpacked"));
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
            UUID scId = (UUID) row.get("sc_id");
            String stage = (String) row.get("lifecycle_stage");
            auditEvents.add(AuditEvent.of(
                    AuditAction.STATUS_CHANGE,
                    "SIZE_CARD",
                    scId.toString(),
                    scId,
                    Map.of(),
                    Map.of("lifecycleStage", stage),
                    "SC lifecycle stage recalculated"));
            if ("DELIVERED".equals(stage)) {
                domainEvents.add(new SizeCardDeliveredEvent(scId));
            }
        }

        if (auditService != null && !auditEvents.isEmpty()) {
            auditService.recordBatch(auditEvents, actorId, null);
        }

        publishAfterCommit(domainEvents);
    }

    @Override
    @Transactional
    public void recalculateForSizeCards(Collection<UUID> scIds, UUID actorId) {
        if (scIds == null || scIds.isEmpty()) {
            return;
        }
        UUID[] ids = scIds.toArray(UUID[]::new);
        List<AuditEvent> auditEvents = new ArrayList<>();
        List<Object> domainEvents = new ArrayList<>();

        // 1. Recalculate sc_products.packed_at for the given SCs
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
                WHERE sp.sc_id = ANY (?)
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
                domainEvents.add(new ProductPackedEvent(scId, scProductId));
            } else {
                domainEvents.add(new ProductUnpackedEvent(scId, scProductId));
            }
        }

        // 2. Upsert sc_completion_summaries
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
                WHERE h.id = ANY (?)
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
            UUID scId = (UUID) row.get("sc_id");
            String stage = (String) row.get("lifecycle_stage");
            auditEvents.add(AuditEvent.of(
                    AuditAction.STATUS_CHANGE,
                    "SIZE_CARD",
                    scId.toString(),
                    scId,
                    Map.of(),
                    Map.of("lifecycleStage", stage),
                    "SC lifecycle stage recalculated"));
            if ("DELIVERED".equals(stage)) {
                domainEvents.add(new SizeCardDeliveredEvent(scId));
            }
        }

        if (auditService != null && !auditEvents.isEmpty()) {
            auditService.recordBatch(auditEvents, actorId, null);
        }

        publishAfterCommit(domainEvents);
    }

    private void publishAfterCommit(List<Object> domainEvents) {
        if (domainEvents.isEmpty()) {
            return;
        }
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    domainEvents.forEach(eventPublisher::publishEvent);
                }
            });
        } else {
            domainEvents.forEach(eventPublisher::publishEvent);
        }
    }
}
