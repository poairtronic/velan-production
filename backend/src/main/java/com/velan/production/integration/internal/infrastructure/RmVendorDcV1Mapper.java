package com.velan.production.integration.internal.infrastructure;

import com.velan.production.integration.api.RmDcDto;
import com.velan.production.integration.api.RmDcLineDto;
import com.velan.production.integration.api.RmVendorDto;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * Parser for RM V1 read-only endpoints {@code GET /api/integration/vendors}
 * and {@code GET /api/integration/dcs}.
 */
final class RmVendorDcV1Mapper {

    static final String TYPE_1_DC = "PRODUCTION_PROCESS_OUTWARD";

    private RmVendorDcV1Mapper() {
    }

    static PageOutcome<RmVendorDto> parseVendorsPage(JsonNode root) {
        if (root == null || root.isNull() || root.isMissingNode() || !root.isObject()) {
            return new PageOutcome<>(List.of(), false, null);
        }
        boolean hasMore = root.path("hasMore").asBoolean(false);
        String nextCursor = textOrNull(root, "nextCursor");
        JsonNode itemsNode = root.get("items");
        List<RmVendorDto> items = new ArrayList<>();
        if (itemsNode != null && itemsNode.isArray()) {
            for (JsonNode node : itemsNode) {
                if (node == null || !node.isObject()) {
                    continue;
                }
                String id = textOrNull(node, "id");
                String code = textOrNull(node, "code");
                String name = textOrNull(node, "name");
                boolean active = !node.has("active") || node.path("active").asBoolean(true);
                if (id == null && code == null && name == null) {
                    continue;
                }
                items.add(new RmVendorDto(id, code, name, active));
            }
        }
        return new PageOutcome<>(List.copyOf(items), hasMore, nextCursor);
    }

    static PageOutcome<RmDcDto> parseType1DcsPage(JsonNode root) {
        if (root == null || root.isNull() || root.isMissingNode() || !root.isObject()) {
            return new PageOutcome<>(List.of(), false, null);
        }
        boolean hasMore = root.path("hasMore").asBoolean(false);
        String nextCursor = textOrNull(root, "nextCursor");
        JsonNode itemsNode = root.get("items");
        List<RmDcDto> items = new ArrayList<>();
        if (itemsNode != null && itemsNode.isArray()) {
            for (JsonNode node : itemsNode) {
                if (node == null || !node.isObject()) {
                    continue;
                }
                String type = textOrNull(node, "type");
                if (type == null || !TYPE_1_DC.equalsIgnoreCase(type)) {
                    continue;
                }
                List<RmDcLineDto> lines = new ArrayList<>();
                JsonNode linesNode = node.get("items");
                if (linesNode != null && linesNode.isArray()) {
                    for (JsonNode line : linesNode) {
                        if (line == null || !line.isObject()) {
                            continue;
                        }
                        String lineId = textOrNull(line, "lineId");
                        String dcItemId = textOrNull(line, "dcItemId");
                        lines.add(new RmDcLineDto(
                                lineId,
                                dcItemId != null ? dcItemId : lineId,
                                textOrNull(line, "requestId"),
                                textOrNull(line, "scId"),
                                textOrNull(line, "scNumber"),
                                textOrNull(line, "productName"),
                                intOrZero(line, "qtySent"),
                                intOrZero(line, "qtyReceived"),
                                intOrZero(line, "actualReceivedQty"),
                                intOrZero(line, "qcPassedQty"),
                                intOrZero(line, "qcRejectedQty"),
                                textOrNull(line, "setHalf")));
                    }
                }
                items.add(new RmDcDto(
                        textOrNull(node, "id"),
                        textOrNull(node, "dcNumber"),
                        type,
                        instantOrNull(node, "date"),
                        textOrNull(node, "status"),
                        textOrNull(node, "vendorId"),
                        textOrNull(node, "vendorName"),
                        textOrNull(node, "processName"),
                        lines));
            }
        }
        return new PageOutcome<>(List.copyOf(items), hasMore, nextCursor);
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

    private static int intOrZero(JsonNode node, String field) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return 0;
        }
        JsonNode val = node.get(field);
        if (val == null || val.isNull()) {
            return 0;
        }
        if (val.isNumber()) {
            return val.asInt(0);
        }
        try {
            String text = val.asString("").trim();
            return text.isEmpty() ? 0 : Integer.parseInt(text);
        } catch (NumberFormatException ex) {
            return 0;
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

    record PageOutcome<T>(List<T> items, boolean hasMore, String nextCursor) {
    }
}
