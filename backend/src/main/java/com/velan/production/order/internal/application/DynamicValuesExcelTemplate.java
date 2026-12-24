package com.velan.production.order.internal.application;

import com.velan.production.order.internal.domain.DynamicValuesExcelColumn;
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

    public static final String COL_PRODUCT_CODE = "Product";
    public static final String COL_OPERATION_CODE = "Operation";
    public static final String COL_PARAMETERS_NAME = "Parameter Description";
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

    private static final Map<String, DynamicValuesExcelColumn> HEADER_ALIASES = Map.ofEntries(
            Map.entry("productcode", DynamicValuesExcelColumn.PRODUCT_CODE),
            Map.entry("productname", DynamicValuesExcelColumn.PRODUCT_CODE),
            Map.entry("product", DynamicValuesExcelColumn.PRODUCT_CODE),
            Map.entry("operationcode", DynamicValuesExcelColumn.OPERATION_CODE),
            Map.entry("opcode", DynamicValuesExcelColumn.OPERATION_CODE),
            Map.entry("operation", DynamicValuesExcelColumn.OPERATION_CODE),
            Map.entry("parameterdescription", DynamicValuesExcelColumn.PARAMETERS_NAME),
            Map.entry("paramdescription", DynamicValuesExcelColumn.PARAMETERS_NAME),
            Map.entry("description", DynamicValuesExcelColumn.PARAMETERS_NAME),
            Map.entry("parametersname", DynamicValuesExcelColumn.PARAMETERS_NAME),
            Map.entry("parametername", DynamicValuesExcelColumn.PARAMETERS_NAME),
            Map.entry("parameter", DynamicValuesExcelColumn.PARAMETERS_NAME),
            Map.entry("parametercode", DynamicValuesExcelColumn.PARAMETERS_NAME),
            Map.entry("paramcode", DynamicValuesExcelColumn.PARAMETERS_NAME),
            Map.entry("paramname", DynamicValuesExcelColumn.PARAMETERS_NAME),
            Map.entry("min", DynamicValuesExcelColumn.MIN),
            Map.entry("minvalue", DynamicValuesExcelColumn.MIN),
            Map.entry("minimum", DynamicValuesExcelColumn.MIN),
            Map.entry("max", DynamicValuesExcelColumn.MAX),
            Map.entry("maxvalue", DynamicValuesExcelColumn.MAX),
            Map.entry("maximum", DynamicValuesExcelColumn.MAX),
            Map.entry("target", DynamicValuesExcelColumn.TARGET),
            Map.entry("targetvalue", DynamicValuesExcelColumn.TARGET),
            Map.entry("nominal", DynamicValuesExcelColumn.TARGET));

    private DynamicValuesExcelTemplate() {
    }

    public static DynamicValuesExcelColumn matchHeader(String rawHeader) {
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
