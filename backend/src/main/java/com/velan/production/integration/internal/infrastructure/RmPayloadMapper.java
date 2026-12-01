package com.velan.production.integration.internal.infrastructure;

import tools.jackson.databind.JsonNode;
import com.velan.production.integration.api.EcrReplacementIssueNotice;
import com.velan.production.integration.api.MaterialIssueNotice;
import com.velan.production.integration.api.SizeCardIntakeNotice;
import com.velan.production.integration.api.VendorReturnNotice;
import com.velan.production.integration.api.domain.EcrReplacementIssueStatus;
import com.velan.production.integration.internal.domain.RmMappedItem;
import com.velan.production.vendor.api.domain.VendorDcStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * Maps raw RM JSON payloads (camelCase NestJS/TypeORM responses) into normalized Production DTOs.
 */
final class RmPayloadMapper {

    private static final String DC_TYPE_PRODUCTION_OUTWARD = "PRODUCTION_PROCESS_OUTWARD";

    private RmPayloadMapper() {
    }

    static List<RmMappedItem<SizeCardIntakeNotice>> mapSizeCards(JsonNode root) {
        if (root == null || !root.isArray()) {
            return List.of();
        }
        List<RmMappedItem<SizeCardIntakeNotice>> results = new ArrayList<>();
        for (JsonNode scNode : root) {
            String status = textOrNull(scNode, "status");
            if ("DRAFT".equalsIgnoreCase(status) || "REJECTED".equalsIgnoreCase(status)) {
                continue;
            }
            String rmScId = textOrNull(scNode, "id");
            String scNumber = textOrNull(scNode, "scNumber");
            JsonNode poNode = scNode.path("purchaseOrder");
            String poNumber = textOrNull(poNode, "poNumber");
            if (scNumber == null || poNumber == null) {
                continue;
            }
            JsonNode customerNode = poNode.path("customer");
            String customerCode = textOrNull(customerNode, "code");
            String customerName = textOrNull(customerNode, "name");
            String drawingNumber = textOrNull(scNode, "drawingNumber");
            JsonNode rmRequestNode = scNode.path("rmRequest");
            Integer revisionNumber = rmRequestNode.hasNonNull("revisionNumber")
                    ? rmRequestNode.get("revisionNumber").asInt()
                    : null;
            Instant submittedAt = instantOrNull(rmRequestNode, "submittedAt");
            String scProductFallback = textOrNull(scNode, "productName");

            JsonNode itemsArray = scNode.path("rmItems");
            if (!itemsArray.isArray() || itemsArray.isEmpty()) {
                itemsArray = rmRequestNode.path("items");
            }

            List<SizeCardIntakeNotice.SizeCardIntakeItem> items = new ArrayList<>();
            if (itemsArray.isArray()) {
                for (JsonNode itemNode : itemsArray) {
                    int qty = decimalOrZero(itemNode, "quantity").intValue();
                    if (qty <= 0) {
                        continue;
                    }
                    String partName = textOrNull(itemNode, "partName");
                    String material = textOrNull(itemNode, "material");
                    String productName = firstNonBlank(partName, material, scProductFallback);
                    if (productName == null) {
                        continue;
                    }
                    items.add(new SizeCardIntakeNotice.SizeCardIntakeItem(
                            textOrNull(itemNode, "id"),
                            textOrNull(itemNode, "partNumber"),
                            partName,
                            productName,
                            material,
                            textOrNull(itemNode, "grade"),
                            textOrNull(itemNode, "size"),
                            qty));
                }
            }

            SizeCardIntakeNotice notice = new SizeCardIntakeNotice(
                    rmScId,
                    poNumber,
                    scNumber,
                    customerCode,
                    customerName,
                    drawingNumber,
                    revisionNumber,
                    submittedAt,
                    items);
            results.add(new RmMappedItem<>(notice, scNode));
        }
        return List.copyOf(results);
    }

    static List<RmMappedItem<MaterialIssueNotice>> mapMaterialIssues(JsonNode root) {
        if (root == null || !root.isArray()) {
            return List.of();
        }

        final class Agg {
            String rmScId;
            String scNumber;
            String rmItemId;
            String productName;
            BigDecimal totalIssued = BigDecimal.ZERO;
            BigDecimal requestedQty = BigDecimal.ZERO;
            String issueRef;
            Instant issuedAt;
            JsonNode latestRaw;
        }

        Map<String, Agg> grouped = new LinkedHashMap<>();
        for (JsonNode issueNode : root) {
            JsonNode scNode = issueNode.path("salesOrderComponent");
            String rmScId = firstNonBlank(textOrNull(issueNode, "scId"), textOrNull(scNode, "id"));
            String scNumber = textOrNull(scNode, "scNumber");
            if (scNumber == null) {
                continue;
            }
            String issueRef = textOrNull(issueNode, "issueNumber");
            Instant createdAt = instantOrNull(issueNode, "createdAt");

            JsonNode itemsArray = issueNode.path("items");
            if (!itemsArray.isArray()) {
                continue;
            }
            for (JsonNode itemNode : itemsArray) {
                JsonNode rmItemNode = itemNode.path("rmItem");
                String rmItemId = firstNonBlank(textOrNull(itemNode, "rmItemId"), textOrNull(rmItemNode, "id"));
                String productName = firstNonBlank(
                        textOrNull(rmItemNode, "partName"),
                        textOrNull(rmItemNode, "material"),
                        textOrNull(scNode, "productName"));
                if (productName == null) {
                    continue;
                }
                String key = scNumber + "::" + (rmItemId != null ? rmItemId : productName);
                Agg agg = grouped.computeIfAbsent(key, k -> new Agg());
                agg.rmScId = rmScId;
                agg.scNumber = scNumber;
                agg.rmItemId = rmItemId;
                agg.productName = productName;
                agg.totalIssued = agg.totalIssued.add(decimalOrZero(itemNode, "quantityIssued"));
                BigDecimal req = decimalOrZero(rmItemNode, "quantity");
                if (req.compareTo(agg.requestedQty) > 0) {
                    agg.requestedQty = req;
                }
                if (agg.issuedAt == null || (createdAt != null && createdAt.isAfter(agg.issuedAt))) {
                    agg.issuedAt = createdAt;
                    agg.issueRef = issueRef;
                }
                agg.latestRaw = issueNode;
            }
        }

        List<RmMappedItem<MaterialIssueNotice>> results = new ArrayList<>(grouped.size());
        for (Agg agg : grouped.values()) {
            boolean issued = agg.totalIssued.signum() > 0;
            MaterialIssueNotice notice = new MaterialIssueNotice(
                    agg.rmScId,
                    agg.scNumber,
                    agg.rmItemId,
                    agg.productName,
                    issued,
                    agg.totalIssued,
                    agg.requestedQty,
                    agg.issueRef,
                    agg.issuedAt);
            results.add(new RmMappedItem<>(notice, agg.latestRaw));
        }
        return List.copyOf(results);
    }

    static List<RmMappedItem<VendorReturnNotice>> mapVendorReturns(
            JsonNode listRoot,
            Function<String, Optional<JsonNode>> detailFetcher) {
        if (listRoot == null || !listRoot.isArray()) {
            return List.of();
        }
        List<RmMappedItem<VendorReturnNotice>> results = new ArrayList<>();
        for (JsonNode dcNode : listRoot) {
            if (!DC_TYPE_PRODUCTION_OUTWARD.equalsIgnoreCase(textOrNull(dcNode, "type"))) {
                continue;
            }
            String dcId = textOrNull(dcNode, "id");
            JsonNode effectiveDc = dcNode;
            if (needsDetailForBatchNumber(dcNode) && dcId != null && detailFetcher != null) {
                effectiveDc = detailFetcher.apply(dcId).orElse(dcNode);
            }

            String dcNumber = textOrNull(effectiveDc, "challanNumber");
            String scNumber = textOrNull(effectiveDc.path("sc"), "scNumber");
            JsonNode vendorNode = effectiveDc.path("vendor");
            String vendorCode = textOrNull(vendorNode, "code");
            String vendorName = textOrNull(vendorNode, "name");
            String dcProcessName = textOrNull(effectiveDc, "processName");

            if (dcNumber == null || scNumber == null || vendorName == null) {
                continue;
            }

            JsonNode itemsArray = effectiveDc.path("items");
            if (!itemsArray.isArray()) {
                continue;
            }
            for (JsonNode itemNode : itemsArray) {
                // Match DC items by part name (or poPartLabel fallback), NEVER by partNumber
                String productName = firstNonBlank(
                        textOrNull(itemNode, "partName"),
                        textOrNull(itemNode, "poPartLabel"));
                String processName = firstNonBlank(
                        textOrNull(itemNode, "processName"),
                        dcProcessName);
                int dispatched = decimalOrZero(itemNode, "quantityDispatched").intValue();
                int received = decimalOrZero(itemNode, "actualReceivedQty").intValue();
                if (productName == null || processName == null || dispatched <= 0 || received < 0) {
                    continue;
                }
                VendorDcStatus derivedStatus = VendorReturnNotice.deriveReturnStatus(dispatched, received);
                VendorReturnNotice notice = new VendorReturnNotice(
                        dcId,
                        dcNumber,
                        scNumber,
                        textOrNull(itemNode, "id"),
                        productName,
                        vendorCode,
                        vendorName,
                        processName,
                        textOrNull(itemNode, "batchNumber"),
                        dispatched,
                        received,
                        derivedStatus);
                results.add(new RmMappedItem<>(notice, effectiveDc));
            }
        }
        return List.copyOf(results);
    }

    static List<RmMappedItem<EcrReplacementIssueNotice>> mapEcrIssues(JsonNode root) {
        if (root == null || !root.isArray()) {
            return List.of();
        }
        List<RmMappedItem<EcrReplacementIssueNotice>> results = new ArrayList<>();
        for (JsonNode node : root) {
            String reportNumber = textOrNull(node, "reportNumber");
            String scNumber = textOrNull(node, "scNumber");
            String component = textOrNull(node, "component");
            int qty = node.hasNonNull("quantityAffected") ? node.get("quantityAffected").asInt(0) : 0;
            String rawStatus = textOrNull(node, "status");
            if (reportNumber == null || scNumber == null || component == null || qty <= 0 || rawStatus == null) {
                continue;
            }
            EcrReplacementIssueStatus status = "ISSUED".equalsIgnoreCase(rawStatus)
                    ? EcrReplacementIssueStatus.ISSUED
                    : EcrReplacementIssueStatus.PENDING;
            EcrReplacementIssueNotice notice = new EcrReplacementIssueNotice(
                    textOrNull(node, "ecrId"),
                    reportNumber,
                    scNumber,
                    component,
                    qty,
                    status,
                    instantOrNull(node, "issuedAt"));
            results.add(new RmMappedItem<>(notice, node));
        }
        return List.copyOf(results);
    }

    private static boolean needsDetailForBatchNumber(JsonNode dcNode) {
        JsonNode items = dcNode.path("items");
        if (!items.isArray() || items.isEmpty()) {
            return false;
        }
        for (JsonNode item : items) {
            int dispatched = decimalOrZero(item, "quantityDispatched").intValue();
            int received = decimalOrZero(item, "actualReceivedQty").intValue();
            boolean notFullyReceived = dispatched > 0 && VendorReturnNotice.deriveReturnStatus(dispatched, received) != VendorDcStatus.RECEIVED;
            boolean missingBatch = textOrNull(item, "batchNumber") == null;
            if (notFullyReceived && missingBatch) {
                return true;
            }
        }
        return false;
    }

    private static String textOrNull(JsonNode node, String field) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }
        JsonNode val = node.get(field);
        if (val == null || val.isNull()) {
            return null;
        }
        String text = val.asString(null);
        return (text == null || text.isBlank()) ? null : text.trim();
    }

    private static BigDecimal decimalOrZero(JsonNode node, String field) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return BigDecimal.ZERO;
        }
        JsonNode val = node.get(field);
        if (val == null || val.isNull()) {
            return BigDecimal.ZERO;
        }
        try {
            if (val.isNumber()) {
                return val.decimalValue();
            }
            String text = val.asString("").trim();
            return text.isEmpty() ? BigDecimal.ZERO : new BigDecimal(text);
        } catch (NumberFormatException ex) {
            return BigDecimal.ZERO;
        }
    }

    private static Instant instantOrNull(JsonNode node, String field) {
        String text = textOrNull(node, field);
        if (text == null) {
            return null;
        }
        try {
            return Instant.parse(text);
        } catch (Exception ex) {
            return null;
        }
    }

    private static String firstNonBlank(String... candidates) {
        for (String c : candidates) {
            if (c != null && !c.isBlank()) {
                return c;
            }
        }
        return null;
    }
}
