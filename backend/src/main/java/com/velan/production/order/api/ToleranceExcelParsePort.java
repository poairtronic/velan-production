package com.velan.production.order.api;

import java.math.BigDecimal;
import java.util.List;

/**
 * Public port over DynamicValuesExcelParser so other modules (e.g., S6 RM for Rejection)
 * can parse .xlsx tolerance sheets without violating module boundaries.
 */
public interface ToleranceExcelParsePort {

    ParsedSheet parse(byte[] bytes, String originalFilename);

    record ParsedSheet(
            boolean fileValid,
            String fileErrorCode,
            String fileErrorMessage,
            List<ParsedRow> rows,
            List<String> fileErrors) {
    }

    record ParsedRow(
            int rowNumber,
            String productCode,
            String operationCode,
            String parameterName,
            BigDecimal minValue,
            BigDecimal maxValue,
            BigDecimal targetValue,
            List<String> errors) {

        public boolean valid() {
            return errors == null || errors.isEmpty();
        }
    }
}
