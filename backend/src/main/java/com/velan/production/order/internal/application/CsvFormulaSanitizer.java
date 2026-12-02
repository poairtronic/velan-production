package com.velan.production.order.internal.application;

import java.util.List;

/**
 * Neutralizes spreadsheet formula triggers and encodes RFC 4180 CSV fields.
 */
final class CsvFormulaSanitizer {

    private CsvFormulaSanitizer() {
    }

    static String neutralizeFormula(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        char first = raw.charAt(0);
        if (first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r') {
            return "'" + raw;
        }
        String trimmedLeading = raw.stripLeading();
        if (!trimmedLeading.isEmpty()) {
            char firstNonSpace = trimmedLeading.charAt(0);
            if (firstNonSpace == '=' || firstNonSpace == '+' || firstNonSpace == '-' || firstNonSpace == '@') {
                return "'" + raw;
            }
        }
        return raw;
    }

    static String encodeCell(String raw) {
        String safe = neutralizeFormula(raw);
        boolean needsQuotes = safe.indexOf(',') >= 0
                || safe.indexOf('"') >= 0
                || safe.indexOf('\n') >= 0
                || safe.indexOf('\r') >= 0;
        if (!needsQuotes) {
            return safe;
        }
        return "\"" + safe.replace("\"", "\"\"") + "\"";
    }

    static String formatRow(List<String> cells) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < cells.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(encodeCell(cells.get(i)));
        }
        sb.append("\r\n");
        return sb.toString();
    }
}
