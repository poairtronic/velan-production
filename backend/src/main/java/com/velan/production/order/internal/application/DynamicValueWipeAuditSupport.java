package com.velan.production.order.internal.application;

import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Shared confirmation check and capped audit logging when wiping pre-start dynamic values
 * during template switching or Size Card product deletion.
 */
final class DynamicValueWipeAuditSupport {

    static final int MAX_AUDIT_ROWS = 500;

    private DynamicValueWipeAuditSupport() {
    }

    static List<OrderRepository.DeletedDynamicValueAuditRow> requireConfirmationIfDynamicValuesExist(
            OrderRepository repository,
            UUID scId,
            UUID scProductId,
            Boolean confirmOverwriteDynamicValues,
            String actionLabel) {
        List<OrderRepository.DeletedDynamicValueAuditRow> rows =
                repository.findDynamicValuesForProductAudit(scId, scProductId);
        if (!rows.isEmpty() && !Boolean.TRUE.equals(confirmOverwriteDynamicValues)) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    actionLabel + " will delete " + rows.size()
                            + " imported dynamic value(s); pass confirmOverwriteDynamicValues=true to proceed");
        }
        return rows;
    }

    static void recordDeletedValuesAudit(
            AuditService auditService,
            UUID scId,
            UUID scProductId,
            UUID productId,
            String productName,
            List<OrderRepository.DeletedDynamicValueAuditRow> deletedRows,
            String reason) {
        if (deletedRows.isEmpty()) {
            return;
        }
        int totalCount = deletedRows.size();
        int storedCount = Math.min(totalCount, MAX_AUDIT_ROWS);
        List<Map<String, Object>> rowMaps = new ArrayList<>(storedCount);
        for (int i = 0; i < storedCount; i++) {
            OrderRepository.DeletedDynamicValueAuditRow r = deletedRows.get(i);
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("operationCode", r.operationCode());
            item.put("parameterCode", r.parameterCode());
            item.put("parameter", r.parameterName());
            item.put("min", r.minValue() == null ? null : r.minValue().toPlainString());
            item.put("max", r.maxValue() == null ? null : r.maxValue().toPlainString());
            item.put("target", r.targetValue().toPlainString());
            rowMaps.add(item);
        }
        Map<String, Object> oldValue = new LinkedHashMap<>();
        oldValue.put("productId", productId.toString());
        oldValue.put("productName", productName);
        oldValue.put("totalDeletedCount", totalCount);
        oldValue.put("storedRowCount", storedCount);
        oldValue.put("truncated", totalCount > MAX_AUDIT_ROWS);
        oldValue.put("deletedValues", rowMaps);

        auditService.record(AuditEvent.of(
                AuditAction.DELETE,
                "sc_product_dynamic_values",
                scProductId.toString(),
                scId,
                oldValue,
                Map.of("totalRemainingCount", 0),
                reason));
    }
}
