package com.velan.production.order.internal.application;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Canonical Excel template definition, limits, and header matching rules for Phase 17 Size Card import.
 */
public final class ExcelSizeCardTemplate {

    public static final String ALLOWED_EXTENSION = ".xlsx";
    public static final String XLSX_CONTENT_TYPE =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    public static final int MAX_FILE_SIZE_BYTES = 2 * 1024 * 1024;
    public static final int MAX_DATA_ROWS = 1_000;

    public static final double MIN_INFLATE_RATIO = 0.01d;
    public static final long MAX_ZIP_ENTRY_SIZE_BYTES = 10L * 1024 * 1024;
    public static final int MAX_ZIP_ENTRY_COUNT = 500;
    public static final long MAX_TEXT_SIZE_BYTES = 10L * 1024 * 1024;

    public static final String COL_PO_NUMBER = "PO Number";
    public static final String COL_SC_NUMBER = "Size Card Number";
    public static final String COL_PRODUCT_NAME = "Product Name";
    public static final String COL_QUANTITY = "Quantity";
    public static final String COL_SET = "Set";

    public static final List<String> CANONICAL_HEADERS = List.of(
            COL_PO_NUMBER,
            COL_SC_NUMBER,
            COL_PRODUCT_NAME,
            COL_QUANTITY,
            COL_SET);

    public enum Column {
        PO_NUMBER(COL_PO_NUMBER, true),
        SC_NUMBER(COL_SC_NUMBER, true),
        PRODUCT_NAME(COL_PRODUCT_NAME, true),
        QUANTITY(COL_QUANTITY, true),
        SET(COL_SET, false);

        private final String header;
        private final boolean required;

        Column(String header, boolean required) {
            this.header = header;
            this.required = required;
        }

        public String header() {
            return header;
        }

        public boolean required() {
            return required;
        }
    }

    private static final Map<String, Column> HEADER_ALIASES = Map.ofEntries(
            Map.entry("ponumber", Column.PO_NUMBER),
            Map.entry("pono", Column.PO_NUMBER),
            Map.entry("sizecardnumber", Column.SC_NUMBER),
            Map.entry("scnumber", Column.SC_NUMBER),
            Map.entry("scno", Column.SC_NUMBER),
            Map.entry("productname", Column.PRODUCT_NAME),
            Map.entry("quantity", Column.QUANTITY),
            Map.entry("qty", Column.QUANTITY),
            Map.entry("set", Column.SET),
            Map.entry("set(x2)", Column.SET),
            Map.entry("isset", Column.SET));

    private ExcelSizeCardTemplate() {
    }

    public static Column matchHeader(String rawHeader) {
        if (rawHeader == null) {
            return null;
        }
        String norm = rawHeader.trim()
                .replace("_", "")
                .replaceAll("\\s+", "")
                .toLowerCase(Locale.ROOT);
        return HEADER_ALIASES.get(norm);
    }
}
