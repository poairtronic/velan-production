package com.velan.production.integration.internal.infrastructure;

import com.velan.production.integration.api.RmMappingIssue;
import com.velan.production.integration.api.RmScContractDtos.RmContractParseResult;
import com.velan.production.integration.api.RmScContractDtos.RmScContractCustomer;
import com.velan.production.integration.api.RmScContractDtos.RmScContractEnvelope;
import com.velan.production.integration.api.RmScContractDtos.RmScContractItem;
import com.velan.production.integration.api.RmScContractDtos.RmScContractMaterialIssued;
import com.velan.production.integration.api.RmScContractDtos.RmScContractPayload;
import com.velan.production.integration.api.RmScContractDtos.RmScContractTombstone;
import com.velan.production.integration.api.domain.RmMappingIssueCode;
import com.velan.production.integration.api.domain.RmScStatus;
import com.velan.production.integration.api.domain.RmTombstoneType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * Parser for the frozen Phase 18 Contract V1 ({@code GET /api/integration/sc}, {@code docs/phase-18/18.1-rm-payload-contract.md}).
 * Never silently drops invalid SCs, items, or tombstones: every structural defect produces a {@link RmMappingIssue}.
 */
final class RmContractV1Mapper {

    private static final int MAX_RAW_REF_LEN = 500;

    private RmContractV1Mapper() {
    }

    static RmContractParseResult parse(JsonNode root) {
        if (root == null || root.isNull() || root.isMissingNode() || !root.isObject()) {
            return new RmContractParseResult(
                    new RmScContractEnvelope(null, null, false, null, false, List.of(), List.of()),
                    List.of(new RmMappingIssue(
                            RmMappingIssueCode.INVALID_CONTRACT_PAYLOAD,
                            null,
                            null,
                            null,
                            null,
                            "Expected JSON object envelope for Contract V1",
                            truncateRaw(root))));
        }

        List<RmMappingIssue> issues = new ArrayList<>();
        String contractVersion = textOrNull(root, "contractVersion");
        Instant serverTime = instantOrNull(root, "serverTime");
        boolean fullSnapshot = root.path("fullSnapshot").asBoolean(false);
        String nextCursor = textOrNull(root, "nextCursor");
        boolean hasMore = root.path("hasMore").asBoolean(false);

        if (!"1.0".equals(contractVersion)) {
            issues.add(new RmMappingIssue(
                    RmMappingIssueCode.INVALID_CONTRACT_PAYLOAD,
                    null,
                    null,
                    null,
                    null,
                    "Unexpected contractVersion: " + contractVersion,
                    truncateRaw(root)));
        }

        List<RmScContractPayload> items = new ArrayList<>();
        JsonNode itemsNode = root.get("items");
        if (itemsNode != null && !itemsNode.isNull()) {
            if (!itemsNode.isArray()) {
                issues.add(new RmMappingIssue(
                        RmMappingIssueCode.INVALID_CONTRACT_PAYLOAD,
                        null,
                        null,
                        null,
                        null,
                        "Envelope field 'items' must be an array",
                        truncateRaw(itemsNode)));
            } else {
                for (JsonNode scNode : itemsNode) {
                    parseScNode(scNode, items, issues);
                }
            }
        }

        List<RmScContractTombstone> tombstones = new ArrayList<>();
        JsonNode tombstonesNode = root.get("tombstones");
        if (tombstonesNode != null && !tombstonesNode.isNull()) {
            if (!tombstonesNode.isArray()) {
                issues.add(new RmMappingIssue(
                        RmMappingIssueCode.INVALID_CONTRACT_PAYLOAD,
                        null,
                        null,
                        null,
                        null,
                        "Envelope field 'tombstones' must be an array",
                        truncateRaw(tombstonesNode)));
            } else {
                for (JsonNode tombNode : tombstonesNode) {
                    parseTombstoneNode(tombNode, tombstones, issues);
                }
            }
        }

        return new RmContractParseResult(
                new RmScContractEnvelope(
                        contractVersion,
                        serverTime,
                        fullSnapshot,
                        nextCursor,
                        hasMore,
                        items,
                        tombstones),
                issues);
    }

    record ContractSingleOutcome(
            RmScContractPayload payload,
            List<RmMappingIssue> issues) {
    }

    static ContractSingleOutcome parseSingleScOrEnvelope(JsonNode root) {
        if (root == null || root.isNull() || root.isMissingNode() || !root.isObject()) {
            return new ContractSingleOutcome(
                    null,
                    List.of(new RmMappingIssue(
                            RmMappingIssueCode.INVALID_CONTRACT_PAYLOAD,
                            null,
                            null,
                            null,
                            null,
                            "Expected JSON object for Contract V1 SC payload",
                            truncateRaw(root))));
        }
        if (root.has("items") || root.has("contractVersion")) {
            RmContractParseResult envelopeResult = parse(root);
            RmScContractPayload first = envelopeResult.envelope().items().isEmpty()
                    ? null
                    : envelopeResult.envelope().items().getFirst();
            return new ContractSingleOutcome(first, envelopeResult.issues());
        }
        List<RmScContractPayload> items = new ArrayList<>(1);
        List<RmMappingIssue> issues = new ArrayList<>();
        parseScNode(root, items, issues);
        return new ContractSingleOutcome(items.isEmpty() ? null : items.getFirst(), issues);
    }

    private static void parseScNode(
            JsonNode scNode,
            List<RmScContractPayload> itemsOut,
            List<RmMappingIssue> issuesOut) {
        String rawRef = truncateRaw(scNode);
        String rmScId = textOrNull(scNode, "rmScId");
        String scNumber = textOrNull(scNode, "scNumber");
        String poNumber = textOrNull(scNode, "poNumber");
        String rawStatus = textOrNull(scNode, "status");

        boolean headerValid = true;
        if (rmScId == null) {
            issuesOut.add(new RmMappingIssue(
                    RmMappingIssueCode.MISSING_RM_SC_ID,
                    null,
                    null,
                    scNumber,
                    poNumber,
                    "Missing mandatory rmScId",
                    rawRef));
            headerValid = false;
        }
        if (scNumber == null) {
            issuesOut.add(new RmMappingIssue(
                    RmMappingIssueCode.BLANK_SC_NUMBER,
                    rmScId,
                    null,
                    null,
                    poNumber,
                    "Missing or blank scNumber",
                    rawRef));
            headerValid = false;
        }
        if (poNumber == null) {
            issuesOut.add(new RmMappingIssue(
                    RmMappingIssueCode.BLANK_PO_NUMBER,
                    rmScId,
                    null,
                    scNumber,
                    null,
                    "Missing or blank poNumber",
                    rawRef));
            headerValid = false;
        }
        if (RmScStatus.parseOrNull(rawStatus) == null) {
            issuesOut.add(new RmMappingIssue(
                    RmMappingIssueCode.UNKNOWN_STATUS,
                    rmScId,
                    null,
                    scNumber,
                    poNumber,
                    "Unknown or missing RM SC status: " + rawStatus,
                    rawRef));
            headerValid = false;
        }

        JsonNode rmItemsNode = scNode.get("rmItems");
        List<RmScContractItem> parsedItems = new ArrayList<>();
        if (rmItemsNode == null || !rmItemsNode.isArray()) {
            issuesOut.add(new RmMappingIssue(
                    RmMappingIssueCode.EMPTY_ITEMS,
                    rmScId,
                    null,
                    scNumber,
                    poNumber,
                    "Missing or non-array rmItems",
                    rawRef));
            return;
        }

        boolean allItemsStructurallyParsed = true;
        for (JsonNode itemNode : rmItemsNode) {
            String rmItemId = textOrNull(itemNode, "rmItemId");
            String partName = textOrNull(itemNode, "partName");
            String itemRawRef = truncateRaw(itemNode);
            BigDecimal quantity = parseDecimalStrict(itemNode, "quantity");
            if (itemNode.hasNonNull("quantity") && quantity == null) {
                issuesOut.add(new RmMappingIssue(
                        RmMappingIssueCode.INVALID_QUANTITY_FORMAT,
                        rmScId,
                        rmItemId,
                        scNumber,
                        poNumber,
                        "Invalid numeric quantity: " + itemNode.get("quantity").asString(""),
                        itemRawRef));
                allItemsStructurallyParsed = false;
                continue;
            }
            if (partName == null || partName.isBlank()) {
                issuesOut.add(new RmMappingIssue(
                        RmMappingIssueCode.INVALID_CONTRACT_PAYLOAD,
                        rmScId,
                        rmItemId,
                        scNumber,
                        poNumber,
                        "Missing or blank partName on RM item",
                        itemRawRef));
                allItemsStructurallyParsed = false;
                continue;
            }
            if (rmItemId == null) {
                issuesOut.add(new RmMappingIssue(
                        RmMappingIssueCode.MISSING_RM_ITEM_ID,
                        rmScId,
                        null,
                        scNumber,
                        poNumber,
                        "Missing mandatory rmItemId",
                        itemRawRef));
            }
            Boolean isSet = itemNode.hasNonNull("isSet") ? itemNode.get("isSet").asBoolean() : null;
            BigDecimal qtyPerUnit = parseDecimalStrict(itemNode, "qtyPerUnit");
            RmScContractMaterialIssued materialIssued = parseMaterialIssued(itemNode.get("materialIssued"));

            parsedItems.add(new RmScContractItem(
                    rmItemId,
                    textOrNull(itemNode, "partNumber"),
                    partName,
                    textOrNull(itemNode, "material"),
                    textOrNull(itemNode, "grade"),
                    textOrNull(itemNode, "size"),
                    textOrNull(itemNode, "weightUnit"),
                    quantity,
                    qtyPerUnit,
                    isSet,
                    materialIssued));
        }

        if (!headerValid || !allItemsStructurallyParsed) {
            return;
        }

        RmScContractCustomer customer = null;
        JsonNode custNode = scNode.get("customer");
        if (custNode != null && custNode.isObject()) {
            customer = new RmScContractCustomer(
                    textOrNull(custNode, "id"),
                    textOrNull(custNode, "code"),
                    textOrNull(custNode, "name"));
        }

        Long version = scNode.hasNonNull("version") ? scNode.get("version").asLong() : null;
        Integer revisionNumber = scNode.hasNonNull("revisionNumber") ? scNode.get("revisionNumber").asInt() : null;

        itemsOut.add(new RmScContractPayload(
                rmScId,
                scNumber,
                poNumber,
                textOrNull(scNode, "rmPoId"),
                rawStatus.trim().toUpperCase(java.util.Locale.ROOT),
                version,
                instantOrNull(scNode, "createdAt"),
                instantOrNull(scNode, "updatedAt"),
                textOrNull(scNode, "productName"),
                textOrNull(scNode, "drawingNumber"),
                parseDecimalStrict(scNode, "targetQuantity"),
                revisionNumber,
                instantOrNull(scNode, "submittedAt"),
                customer,
                parsedItems));
    }

    private static void parseTombstoneNode(
            JsonNode node,
            List<RmScContractTombstone> out,
            List<RmMappingIssue> issuesOut) {
        String rawRef = truncateRaw(node);
        String rawType = textOrNull(node, "tombstoneType");
        String rmScId = textOrNull(node, "rmScId");
        String scNumber = textOrNull(node, "scNumber");
        String poNumber = textOrNull(node, "poNumber");
        String rmItemId = textOrNull(node, "rmItemId");
        Instant deletedAt = instantOrNull(node, "deletedAt");

        RmTombstoneType type = null;
        if (rawType != null) {
            try {
                type = RmTombstoneType.valueOf(rawType.toUpperCase(java.util.Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
                type = null;
            }
        }
        if (type == null || rmScId == null || deletedAt == null
                || (type == RmTombstoneType.ITEM_DELETED && rmItemId == null)) {
            issuesOut.add(new RmMappingIssue(
                    RmMappingIssueCode.INVALID_TOMBSTONE,
                    rmScId,
                    rmItemId,
                    scNumber,
                    poNumber,
                    "Invalid tombstone payload (type=" + rawType + ", deletedAt=" + deletedAt + ")",
                    rawRef));
            return;
        }

        out.add(new RmScContractTombstone(
                type,
                rmScId,
                scNumber,
                poNumber,
                rmItemId,
                textOrNull(node, "partName"),
                deletedAt,
                textOrNull(node, "reason")));
    }

    private static RmScContractMaterialIssued parseMaterialIssued(JsonNode node) {
        if (node == null || node.isNull() || !node.isObject()) {
            return null;
        }
        boolean issued = node.path("issued").asBoolean(false);
        BigDecimal total = parseDecimalStrict(node, "totalIssuedQty");
        if (total == null) {
            total = BigDecimal.ZERO;
        }
        return new RmScContractMaterialIssued(issued, total, instantOrNull(node, "lastIssuedAt"));
    }

    private static BigDecimal parseDecimalStrict(JsonNode node, String field) {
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

    private static String truncateRaw(JsonNode node) {
        if (node == null) {
            return null;
        }
        String raw = node.toString();
        return raw.length() <= MAX_RAW_REF_LEN ? raw : raw.substring(0, MAX_RAW_REF_LEN) + "...";
    }
}
