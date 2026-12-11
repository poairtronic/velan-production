package com.velan.production.integration.internal.infrastructure;

import tools.jackson.databind.JsonNode;
import com.velan.production.integration.api.EcrReplacementIssueNotice;
import com.velan.production.integration.api.MaterialIssueNotice;
import com.velan.production.integration.api.RmMappingIssue;
import com.velan.production.integration.api.RmScContractDtos.RmScContractCustomer;
import com.velan.production.integration.api.RmScContractDtos.RmScContractItem;
import com.velan.production.integration.api.RmScContractDtos.RmScContractPayload;
import com.velan.production.integration.api.SizeCardIntakeNotice;
import com.velan.production.integration.api.VendorReturnNotice;
import com.velan.production.integration.api.domain.EcrReplacementIssueStatus;
import com.velan.production.integration.api.domain.RmMappingIssueCode;
import com.velan.production.integration.api.domain.RmScStatus;
import com.velan.production.integration.internal.domain.RmMappedItem;
import com.velan.production.vendor.api.domain.VendorDcStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Maps raw RM JSON payloads (camelCase NestJS/TypeORM responses) into normalized Production DTOs.
 * Never silently drops unmappable Size Cards or items: all rejections are returned as {@link RmMappingIssue}s.
 */
final class RmPayloadMapper {

    private static final String DC_TYPE_PRODUCTION_OUTWARD = "PRODUCTION_PROCESS_OUTWARD";
    private static final Pattern ALL_WHITESPACE = Pattern.compile("\\s+");
    private static final int MAX_RAW_REF_LEN = 500;

    record MappingOutcome<T>(
            List<RmMappedItem<T>> mapped,
            List<RmMappingIssue> issues) {

        MappingOutcome {
            mapped = mapped == null ? List.of() : List.copyOf(mapped);
            issues = issues == null ? List.of() : List.copyOf(issues);
        }
    }

    record ContractMappingOutcome(
            RmScContractPayload payload,
            List<RmMappingIssue> issues) {

        ContractMappingOutcome {
            issues = issues == null ? List.of() : List.copyOf(issues);
        }
    }

    private RmPayloadMapper() {
    }

    static ContractMappingOutcome mapLegacyScNodeToContract(JsonNode scNode) {
        if (scNode == null || scNode.isNull() || scNode.isMissingNode() || !scNode.isObject()) {
            return new ContractMappingOutcome(
                    null,
                    List.of(new RmMappingIssue(
                            RmMappingIssueCode.INVALID_CONTRACT_PAYLOAD,
                            null,
                            null,
                            null,
                            null,
                            "Expected JSON object for legacy SC payload",
                            truncateRaw(scNode))));
        }
        List<RmMappingIssue> issues = new ArrayList<>();
        RmScContractPayload payload = parseLegacyScToContract(scNode, false, issues);
        return new ContractMappingOutcome(payload, issues);
    }

    static MappingOutcome<SizeCardIntakeNotice> mapSizeCards(JsonNode root) {
        if (root == null || root.isNull() || root.isMissingNode()) {
            return new MappingOutcome<>(List.of(), List.of());
        }
        if (!root.isArray()) {
            return new MappingOutcome<>(
                    List.of(),
                    List.of(new RmMappingIssue(
                            RmMappingIssueCode.INVALID_CONTRACT_PAYLOAD,
                            null,
                            null,
                            null,
                            null,
                            "Expected JSON array from /api/sc",
                            truncateRaw(root))));
        }

        List<RmMappedItem<SizeCardIntakeNotice>> results = new ArrayList<>();
        List<RmMappingIssue> issues = new ArrayList<>();

        for (JsonNode scNode : root) {
            RmScContractPayload contract = parseLegacyScToContract(scNode, true, issues);
            if (contract == null) {
                continue;
            }
            List<SizeCardIntakeNotice.SizeCardIntakeItem> items = contract.rmItems().stream()
                    .map(item -> new SizeCardIntakeNotice.SizeCardIntakeItem(
                            item.rmItemId(),
                            item.partNumber(),
                            item.partName(),
                            item.partName(),
                            item.material(),
                            item.grade(),
                            item.size(),
                            item.quantity().intValueExact()))
                    .toList();
            SizeCardIntakeNotice notice = new SizeCardIntakeNotice(
                    contract.rmScId(),
                    contract.poNumber(),
                    contract.scNumber(),
                    contract.customer() != null ? contract.customer().code() : null,
                    contract.customer() != null ? contract.customer().name() : null,
                    contract.drawingNumber(),
                    contract.revisionNumber(),
                    contract.submittedAt(),
                    items);
            results.add(new RmMappedItem<>(notice, scNode));
        }

        return new MappingOutcome<>(results, issues);
    }

    private static RmScContractPayload parseLegacyScToContract(
            JsonNode scNode,
            boolean skipDraftAndRejected,
            List<RmMappingIssue> issuesOut) {
        String rawStatus = textOrNull(scNode, "status");
        String rmScId = textOrNull(scNode, "id");
        String scNumber = textOrNull(scNode, "scNumber");
        JsonNode poNode = scNode.path("purchaseOrder");
        String poNumber = textOrNull(poNode, "poNumber");
        String rawRef = truncateRaw(scNode);

        RmScStatus parsedStatus = RmScStatus.parseOrNull(rawStatus);
        if (parsedStatus == null) {
            issuesOut.add(new RmMappingIssue(
                    RmMappingIssueCode.UNKNOWN_STATUS,
                    rmScId,
                    null,
                    scNumber,
                    poNumber,
                    "Unknown or missing RM SC status: " + rawStatus,
                    rawRef));
            return null;
        }
        if (skipDraftAndRejected && (parsedStatus == RmScStatus.DRAFT || parsedStatus == RmScStatus.REJECTED)) {
            return null;
        }

        List<RmMappingIssue> scIssues = new ArrayList<>();
        if (rmScId == null) {
            scIssues.add(new RmMappingIssue(
                    RmMappingIssueCode.MISSING_RM_SC_ID,
                    null,
                    null,
                    scNumber,
                    poNumber,
                    "Missing mandatory RM SC id",
                    rawRef));
        }
        if (scNumber == null) {
            scIssues.add(new RmMappingIssue(
                    RmMappingIssueCode.BLANK_SC_NUMBER,
                    rmScId,
                    null,
                    null,
                    poNumber,
                    "Missing or blank scNumber",
                    rawRef));
        }
        if (poNumber == null) {
            scIssues.add(new RmMappingIssue(
                    RmMappingIssueCode.BLANK_PO_NUMBER,
                    rmScId,
                    null,
                    scNumber,
                    null,
                    "Missing or blank purchaseOrder.poNumber",
                    rawRef));
        }

        JsonNode customerNode = poNode.path("customer");
        RmScContractCustomer customer = null;
        if (customerNode != null && customerNode.isObject()) {
            customer = new RmScContractCustomer(
                    textOrNull(customerNode, "id"),
                    textOrNull(customerNode, "code"),
                    textOrNull(customerNode, "name"));
        }
        String drawingNumber = textOrNull(scNode, "drawingNumber");
        JsonNode rmRequestNode = scNode.path("rmRequest");
        Integer revisionNumber = null;
        if (rmRequestNode.hasNonNull("revisionNumber")) {
            revisionNumber = rmRequestNode.get("revisionNumber").asInt();
        } else if (scNode.hasNonNull("revisionNumber")) {
            revisionNumber = scNode.get("revisionNumber").asInt();
        }
        Instant submittedAt = firstInstant(
                instantOrNull(rmRequestNode, "submittedAt"),
                instantOrNull(scNode, "submittedAt"));

        JsonNode itemsArray = scNode.path("rmItems");
        if (!itemsArray.isArray() || itemsArray.isEmpty()) {
            itemsArray = rmRequestNode.path("items");
        }

        List<RmScContractItem> items = new ArrayList<>();
        if (!itemsArray.isArray() || itemsArray.isEmpty()) {
            if (parsedStatus != RmScStatus.DRAFT && parsedStatus != RmScStatus.REJECTED) {
                scIssues.add(new RmMappingIssue(
                        RmMappingIssueCode.EMPTY_ITEMS,
                        rmScId,
                        null,
                        scNumber,
                        poNumber,
                        "RM Size Card has no items",
                        rawRef));
            }
        } else {
            Set<String> seenNormalizedNames = new LinkedHashSet<>();
            for (JsonNode itemNode : itemsArray) {
                String rmItemId = textOrNull(itemNode, "id");
                String partName = textOrNull(itemNode, "partName");
                String material = textOrNull(itemNode, "material");
                String itemRawRef = truncateRaw(itemNode);
                boolean itemValid = true;

                if (rmItemId == null) {
                    scIssues.add(new RmMappingIssue(
                            RmMappingIssueCode.MISSING_RM_ITEM_ID,
                            rmScId,
                            null,
                            scNumber,
                            poNumber,
                            "Missing rmItems[].id",
                            itemRawRef));
                    itemValid = false;
                }
                if (partName == null) {
                    scIssues.add(new RmMappingIssue(
                            RmMappingIssueCode.BLANK_PART_NAME,
                            rmScId,
                            rmItemId,
                            scNumber,
                            poNumber,
                            "partName is null/blank (fallback to material/productName prohibited)",
                            itemRawRef));
                    itemValid = false;
                } else {
                    String normName = normalizeProductName(partName);
                    if (!seenNormalizedNames.add(normName)) {
                        scIssues.add(new RmMappingIssue(
                                RmMappingIssueCode.DUPLICATE_PART_NAME_IN_SC,
                                rmScId,
                                rmItemId,
                                scNumber,
                                poNumber,
                                "Duplicate normalized partName in SC: " + partName,
                                itemRawRef));
                        itemValid = false;
                    }
                }

                Integer exactQty = parseExactIntegerQuantity(
                        itemNode, "quantity", rmScId, rmItemId, scNumber, poNumber, itemRawRef, scIssues);
                if (exactQty == null) {
                    itemValid = false;
                }

                if (itemValid && exactQty != null && scIssues.isEmpty()) {
                    Boolean isSet = itemNode.hasNonNull("isSet") ? itemNode.get("isSet").asBoolean() : null;
                    boolean isExtension = itemNode.path("isExtension").asBoolean(false);
                    BigDecimal qtyPerUnit = optionalDecimalOrNull(itemNode, "qtyPerUnit");
                    items.add(new RmScContractItem(
                            rmItemId,
                            textOrNull(itemNode, "partNumber"),
                            partName,
                            material,
                            textOrNull(itemNode, "grade"),
                            textOrNull(itemNode, "size"),
                            textOrNull(itemNode, "weightUnit"),
                            BigDecimal.valueOf(exactQty),
                            qtyPerUnit,
                            isSet,
                            isExtension,
                            null));
                }
            }
        }

        if (!scIssues.isEmpty()) {
            issuesOut.addAll(scIssues);
            return null;
        }

        Long version = scNode.hasNonNull("version") ? scNode.get("version").asLong() : null;
        return new RmScContractPayload(
                rmScId,
                scNumber,
                poNumber,
                textOrNull(poNode, "id"),
                parsedStatus.name(),
                version,
                instantOrNull(scNode, "createdAt"),
                instantOrNull(scNode, "updatedAt"),
                textOrNull(scNode, "productName"),
                drawingNumber,
                optionalDecimalOrNull(scNode, "targetQuantity"),
                revisionNumber,
                submittedAt,
                customer,
                items);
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
        return mapVendorReturnsWithIssues(listRoot, detailFetcher).mapped();
    }

    static MappingOutcome<VendorReturnNotice> mapVendorReturnsWithIssues(
            JsonNode listRoot,
            Function<String, Optional<JsonNode>> detailFetcher) {
        if (listRoot == null || listRoot.isNull() || listRoot.isMissingNode()) {
            return new MappingOutcome<>(List.of(), List.of());
        }
        if (!listRoot.isArray()) {
            return new MappingOutcome<>(
                    List.of(),
                    List.of(new RmMappingIssue(
                            RmMappingIssueCode.INVALID_CONTRACT_PAYLOAD,
                            null,
                            null,
                            null,
                            null,
                            "Expected JSON array for VENDOR_DC payload",
                            truncateRaw(listRoot))));
        }
        List<RmMappedItem<VendorReturnNotice>> results = new ArrayList<>();
        List<RmMappingIssue> issues = new ArrayList<>();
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
            JsonNode scNode = effectiveDc.path("sc");
            String rmScId = firstNonBlank(textOrNull(scNode, "id"), textOrNull(effectiveDc, "scId"));
            String scNumber = textOrNull(scNode, "scNumber");
            JsonNode vendorNode = effectiveDc.path("vendor");
            String vendorCode = textOrNull(vendorNode, "code");
            String vendorName = textOrNull(vendorNode, "name");
            String dcProcessName = textOrNull(effectiveDc, "processName");
            Instant rmCreatedAt = instantOrNull(effectiveDc, "createdAt");
            String dcRawRef = truncateRaw(effectiveDc);

            if (dcNumber == null || scNumber == null || vendorName == null) {
                issues.add(new RmMappingIssue(
                        scNumber == null ? RmMappingIssueCode.BLANK_SC_NUMBER : RmMappingIssueCode.INVALID_CONTRACT_PAYLOAD,
                        rmScId,
                        null,
                        scNumber,
                        null,
                        "Malformed VENDOR_DC header (dcNumber=" + dcNumber + ", scNumber=" + scNumber
                                + ", vendorName=" + vendorName + ")",
                        dcRawRef));
                continue;
            }

            JsonNode itemsArray = effectiveDc.path("items");
            if (!itemsArray.isArray() || itemsArray.isEmpty()) {
                issues.add(new RmMappingIssue(
                        RmMappingIssueCode.EMPTY_ITEMS,
                        rmScId,
                        null,
                        scNumber,
                        null,
                        "VENDOR_DC " + dcNumber + " has no items",
                        dcRawRef));
                continue;
            }
            for (JsonNode itemNode : itemsArray) {
                String rmItemId = textOrNull(itemNode, "id");
                // Match DC items by part name (or poPartLabel fallback), NEVER by partNumber
                String productName = firstNonBlank(
                        textOrNull(itemNode, "partName"),
                        textOrNull(itemNode, "poPartLabel"));
                String processName = firstNonBlank(
                        textOrNull(itemNode, "processName"),
                        dcProcessName);
                int dispatched = decimalOrZero(itemNode, "quantityDispatched").intValue();
                int received = decimalOrZero(itemNode, "actualReceivedQty").intValue();
                String itemRawRef = truncateRaw(itemNode);
                if (productName == null) {
                    issues.add(new RmMappingIssue(
                            RmMappingIssueCode.BLANK_PART_NAME,
                            rmScId,
                            rmItemId,
                            scNumber,
                            null,
                            "VENDOR_DC " + dcNumber + " item missing partName/poPartLabel",
                            itemRawRef));
                    continue;
                }
                if (processName == null) {
                    issues.add(new RmMappingIssue(
                            RmMappingIssueCode.INVALID_CONTRACT_PAYLOAD,
                            rmScId,
                            rmItemId,
                            scNumber,
                            null,
                            "VENDOR_DC " + dcNumber + " item missing processName",
                            itemRawRef));
                    continue;
                }
                if (dispatched <= 0) {
                    issues.add(new RmMappingIssue(
                            RmMappingIssueCode.NON_POSITIVE_QUANTITY,
                            rmScId,
                            rmItemId,
                            scNumber,
                            null,
                            "VENDOR_DC " + dcNumber + " item quantityDispatched must be > 0 (got " + dispatched + ")",
                            itemRawRef));
                    continue;
                }
                if (received < 0) {
                    issues.add(new RmMappingIssue(
                            RmMappingIssueCode.INVALID_QUANTITY_FORMAT,
                            rmScId,
                            rmItemId,
                            scNumber,
                            null,
                            "VENDOR_DC " + dcNumber + " item actualReceivedQty must be >= 0 (got " + received + ")",
                            itemRawRef));
                    continue;
                }
                VendorDcStatus derivedStatus = VendorReturnNotice.deriveReturnStatus(dispatched, received);
                VendorReturnNotice notice = new VendorReturnNotice(
                        dcId,
                        dcNumber,
                        rmScId,
                        scNumber,
                        rmItemId,
                        productName,
                        vendorCode,
                        vendorName,
                        processName,
                        textOrNull(itemNode, "batchNumber"),
                        dispatched,
                        received,
                        derivedStatus,
                        rmCreatedAt);
                results.add(new RmMappedItem<>(notice, effectiveDc));
            }
        }
        return new MappingOutcome<>(results, issues);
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

    private static Integer parseExactIntegerQuantity(
            JsonNode itemNode,
            String field,
            String rmScId,
            String rmItemId,
            String scNumber,
            String poNumber,
            String rawRef,
            List<RmMappingIssue> issues) {
        JsonNode val = itemNode.get(field);
        if (val == null || val.isNull()) {
            issues.add(new RmMappingIssue(
                    RmMappingIssueCode.INVALID_QUANTITY_FORMAT,
                    rmScId,
                    rmItemId,
                    scNumber,
                    poNumber,
                    "Missing quantity",
                    rawRef));
            return null;
        }
        BigDecimal bd;
        try {
            if (val.isNumber()) {
                bd = val.decimalValue();
            } else {
                String text = val.asString("").trim();
                if (text.isEmpty()) {
                    issues.add(new RmMappingIssue(
                            RmMappingIssueCode.INVALID_QUANTITY_FORMAT,
                            rmScId,
                            rmItemId,
                            scNumber,
                            poNumber,
                            "Blank quantity",
                            rawRef));
                    return null;
                }
                bd = new BigDecimal(text);
            }
        } catch (NumberFormatException ex) {
            issues.add(new RmMappingIssue(
                    RmMappingIssueCode.INVALID_QUANTITY_FORMAT,
                    rmScId,
                    rmItemId,
                    scNumber,
                    poNumber,
                    "Invalid numeric quantity: " + val.asString(""),
                    rawRef));
            return null;
        }

        if (bd.signum() <= 0) {
            issues.add(new RmMappingIssue(
                    RmMappingIssueCode.NON_POSITIVE_QUANTITY,
                    rmScId,
                    rmItemId,
                    scNumber,
                    poNumber,
                    "Quantity must be > 0 (got " + bd.toPlainString() + ")",
                    rawRef));
            return null;
        }
        BigDecimal normalized = bd.stripTrailingZeros();
        if (normalized.scale() > 0) {
            issues.add(new RmMappingIssue(
                    RmMappingIssueCode.FRACTIONAL_QUANTITY,
                    rmScId,
                    rmItemId,
                    scNumber,
                    poNumber,
                    "Fractional quantity is not allowed (got " + bd.toPlainString() + ")",
                    rawRef));
            return null;
        }
        try {
            return normalized.intValueExact();
        } catch (ArithmeticException ex) {
            issues.add(new RmMappingIssue(
                    RmMappingIssueCode.INVALID_QUANTITY_FORMAT,
                    rmScId,
                    rmItemId,
                    scNumber,
                    poNumber,
                    "Quantity overflows integer range: " + bd.toPlainString(),
                    rawRef));
            return null;
        }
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

    private static String normalizeProductName(String name) {
        return ALL_WHITESPACE.matcher(name).replaceAll("").toLowerCase(Locale.ROOT);
    }

    private static String truncateRaw(JsonNode node) {
        if (node == null) {
            return null;
        }
        String raw = node.toString();
        return raw.length() <= MAX_RAW_REF_LEN ? raw : raw.substring(0, MAX_RAW_REF_LEN) + "...";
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

    private static Instant firstInstant(Instant primary, Instant fallback) {
        return primary != null ? primary : fallback;
    }

    private static BigDecimal optionalDecimalOrNull(JsonNode node, String field) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }
        JsonNode val = node.get(field);
        if (val == null || val.isNull()) {
            return null;
        }
        try {
            if (val.isNumber()) {
                return val.decimalValue();
            }
            String text = val.asString("").trim();
            return text.isEmpty() ? null : new BigDecimal(text);
        } catch (NumberFormatException ex) {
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
