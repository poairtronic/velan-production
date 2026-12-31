package com.velan.production.vendor.internal.application;

import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ValidationException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class VendorRoutingQuantityGuard {

    private final NamedParameterJdbcTemplate jdbc;

    public VendorRoutingQuantityGuard(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Autowired
    public VendorRoutingQuantityGuard(ObjectProvider<NamedParameterJdbcTemplate> jdbcProvider) {
        this(jdbcProvider != null ? jdbcProvider.getIfAvailable() : null);
    }

    public void assertWithinRoutedQuantity(UUID scProductId, UUID snapshotStepId, int requestedQty) {
        if (scProductId == null || snapshotStepId == null || requestedQty <= 0) {
            throw new ValidationException("scProductId, snapshotStepId, and positive requestedQty are required");
        }
        Long available = jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM piece_operations po
                JOIN pieces p ON p.id = po.piece_id
                JOIN sc_product_template_steps s ON s.id = po.snapshot_step_id
                JOIN operations o ON o.id = s.operation_id
                WHERE p.sc_product_id = :scProductId
                  AND po.snapshot_step_id = :snapshotStepId
                  AND (CASE
    WHEN po.route_type IS NOT NULL THEN po.route_type
    WHEN po.vendor_mark_id IS NOT NULL OR po.vendor_dc_tracker_id IS NOT NULL THEN 'VENDOR'
    WHEN po.daily_priority_entry_id IS NOT NULL OR po.scheduled_operator_id IS NOT NULL THEN 'IN_HOUSE'
    ELSE o.kind
END) = 'VENDOR'
                  AND po.status IN ('WAITING', 'READY', 'PENDING')
                """, new MapSqlParameterSource()
                .addValue("scProductId", scProductId)
                .addValue("snapshotStepId", snapshotStepId), Long.class);
        long avail = available != null ? available : 0L;
        if (requestedQty > avail) {
            throw new BusinessRuleException(
                    "Requested vendor DC quantity (" + requestedQty + ") exceeds routed available pieces (" + avail + ")");
        }
    }
}
