package com.velan.production.shared.tolerance;

import com.velan.production.shared.tolerance.domain.ToleranceFlag;
import java.math.BigDecimal;
import java.util.UUID;

/**
 * Shared pure value-level tolerance evaluation matching Phase 25 operator rules.
 */
public final class ValueToleranceEvaluator {

    private ValueToleranceEvaluator() {
    }

    public static String evaluateResult(
            String kind,
            String dataType,
            BigDecimal expectedNumeric,
            Boolean expectedBool,
            String expectedOptionCode,
            BigDecimal minValue,
            BigDecimal maxValue,
            BigDecimal valNumeric,
            Boolean valBool,
            String valText,
            String valOptionCode,
            UUID valFileId) {
        if (valNumeric == null && valBool == null && valText == null && valOptionCode == null && valFileId == null) {
            return null;
        }
        if ("TEXT".equals(dataType) || "SIGNATURE".equals(dataType) || "IMAGE".equals(dataType)) {
            return "NA";
        }
        if ("STATIC".equals(kind)) {
            return switch (dataType) {
                case "NUMERIC" -> expectedNumeric != null && valNumeric != null
                        && valNumeric.compareTo(expectedNumeric) == 0 ? "PASS" : "FAIL";
                case "YES_NO" -> expectedBool != null && expectedBool.equals(valBool) ? "PASS" : "FAIL";
                case "SINGLE_SELECT" -> expectedOptionCode != null && expectedOptionCode.equals(valOptionCode)
                        ? "PASS" : "FAIL";
                default -> "FAIL";
            };
        }
        if ("DYNAMIC".equals(kind) && "NUMERIC".equals(dataType)) {
            if (valNumeric == null || (minValue == null && maxValue == null)) {
                return "NA";
            }
            boolean geMin = minValue == null || valNumeric.compareTo(minValue) >= 0;
            boolean leMax = maxValue == null || valNumeric.compareTo(maxValue) <= 0;
            return (geMin && leMax) ? "PASS" : "FAIL";
        }
        return "NA";
    }

    public static ToleranceFlag deriveToleranceFlag(String kind, String result) {
        if (!"FAIL".equals(result)) {
            return null;
        }
        if ("STATIC".equals(kind)) {
            return ToleranceFlag.STATIC_MISMATCH;
        }
        if ("DYNAMIC".equals(kind)) {
            return ToleranceFlag.OUT_OF_TOLERANCE;
        }
        return null;
    }
}
