package com.velan.production.order.internal.application;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Canonical Excel template definition, security limits, and header matching rules
 * for Dynamic Interval Values Excel import (Phase 17).
 */
public final class DynamicValuesExcelTemplate {

    public static final String ALLOWED_EXTENSION = ".xlsx";
    public static final String XLSX_CONTENT_TYPE =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    public static final int MAX_FILE_SIZE_BYTES = 2 * 1024 * 1024;
    public static final int MAX_DATA_ROWS = 1_000;

    public static final double MIN_INFLATE_RATIO = 0.01d;
    public static final long MAX_ZIP_ENTRY_SIZE_BYTES = 10L * 1024 * 1024;
    public static final int MAX_ZIP_ENTRY_COUNT = 500;
    public static final long MAX_TEXT_SIZE_BYTES = 10L * 1024 * 1024;

    public static final String COL_PRODUCT_CODE = "Product Code";
    public static final String COL_OPERATION_CODE = "Operation Code";
    public static final String COL_PARAMETERS_NAME = "Parameters Name";
    public static final String COL_MIN = "Min";
    public static final String COL_MAX = "Max";
    public static final String COL_TARGET = "Target";

    public static final List<String> CANONICAL_HEADERS = List.of(
            COL_PRODUCT_CODE,
            COL_OPERATION_CODE,
            COL_PARAMETERS_NAME,
            COL_MIN,
            COL_MAX,
            COL_TARGET);

    public enum Column {
        PRODUCT_CODE(COL_PRODUCT_CODE, true),
        OPERATION_CODE(COL_OPERATION_CODE, true),
        PARAMETERS_NAME(COL_PARAMETERS_NAME, true),
        MIN(COL_MIN, false),
        MAX(COL_MAX, false),
        TARGET(COL_TARGET, true);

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
            Map.entry("productcode", Column.PRODUCT_CODE),
            Map.entry("productname", Column.PRODUCT_CODE),
            Map.entry("product", Column.PRODUCT_CODE),
            Map.entry("operationcode", Column.OPERATION_CODE),
            Map.entry("opcode", Column.OPERATION_CODE),
            Map.entry("operation", Column.OPERATION_CODE),
            Map.entry("parametersname", Column.PARAMETERS_NAME),
            Map.entry("parametername", Column.PARAMETERS_NAME),
            Map.entry("parameter", Column.PARAMETERS_NAME),
            Map.entry("parametercode", Column.PARAMETERS_NAME),
            Map.entry("paramcode", Column.PARAMETERS_NAME),
            Map.entry("paramname", Column.PARAMETERS_NAME),
            Map.entry("min", Column.MIN),
            Map.entry("minvalue", Column.MIN),
            Map.entry("minimum", Column.MIN),
            Map.entry("max", Column.MAX),
            Map.entry("maxvalue", Column.MAX),
            Map.entry("maximum", Column.MAX),
            Map.entry("target", Column.TARGET),
            Map.entry("targetvalue", Column.TARGET),
            Map.entry("nominal", Column.TARGET));

    private DynamicValuesExcelTemplate() {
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
