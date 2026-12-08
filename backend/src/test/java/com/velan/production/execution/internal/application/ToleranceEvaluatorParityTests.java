package com.velan.production.execution.internal.application;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.velan.production.execution.internal.domain.OperatorExecutionRepository;
import com.velan.production.execution.internal.domain.ToleranceFlag;
import com.velan.production.shared.tolerance.ValueToleranceEvaluator;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Offline parity check between Phase 25 OperatorExecutionService evaluation
 * and Phase 26 shared ValueToleranceEvaluator without modifying operator code.
 */
class ToleranceEvaluatorParityTests {

    private record Case(
            String label,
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
    }

    @Test
    void operatorAndQcToleranceEvaluatorsMatchAcrossAllCases() {
        UUID fileId = UUID.randomUUID();
        List<Case> cases = List.of(
                // Static NUMERIC
                new Case("static numeric match", "STATIC", "NUMERIC",
                        new BigDecimal("10.0000"), null, null, null, null,
                        new BigDecimal("10.0"), null, null, null, null),
                new Case("static numeric mismatch", "STATIC", "NUMERIC",
                        new BigDecimal("10.0000"), null, null, null, null,
                        new BigDecimal("10.01"), null, null, null, null),
                // Static YES_NO
                new Case("static yes_no match", "STATIC", "YES_NO",
                        null, Boolean.TRUE, null, null, null,
                        null, Boolean.TRUE, null, null, null),
                new Case("static yes_no mismatch", "STATIC", "YES_NO",
                        null, Boolean.TRUE, null, null, null,
                        null, Boolean.FALSE, null, null, null),
                // Static SINGLE_SELECT
                new Case("static single_select match", "STATIC", "SINGLE_SELECT",
                        null, null, "OK", null, null,
                        null, null, null, "OK", null),
                new Case("static single_select mismatch", "STATIC", "SINGLE_SELECT",
                        null, null, "OK", null, null,
                        null, null, null, "NG", null),
                // Dynamic NUMERIC: in range, on boundaries, out of range, no limits
                new Case("dynamic in range", "DYNAMIC", "NUMERIC",
                        null, null, null, new BigDecimal("19.9500"), new BigDecimal("20.0500"),
                        new BigDecimal("20.00"), null, null, null, null),
                new Case("dynamic on lower boundary", "DYNAMIC", "NUMERIC",
                        null, null, null, new BigDecimal("19.9500"), new BigDecimal("20.0500"),
                        new BigDecimal("19.95"), null, null, null, null),
                new Case("dynamic on upper boundary", "DYNAMIC", "NUMERIC",
                        null, null, null, new BigDecimal("19.9500"), new BigDecimal("20.0500"),
                        new BigDecimal("20.05"), null, null, null, null),
                new Case("dynamic below min", "DYNAMIC", "NUMERIC",
                        null, null, null, new BigDecimal("19.9500"), new BigDecimal("20.0500"),
                        new BigDecimal("19.9499"), null, null, null, null),
                new Case("dynamic above max", "DYNAMIC", "NUMERIC",
                        null, null, null, new BigDecimal("19.9500"), new BigDecimal("20.0500"),
                        new BigDecimal("20.0501"), null, null, null, null),
                new Case("dynamic no limits", "DYNAMIC", "NUMERIC",
                        null, null, null, null, null,
                        new BigDecimal("15.0"), null, null, null, null),
                // TEXT, SIGNATURE, IMAGE, empty
                new Case("text value", "STATIC", "TEXT",
                        null, null, null, null, null,
                        null, null, "checked", null, null),
                new Case("signature value", "STATIC", "SIGNATURE",
                        null, null, null, null, null,
                        null, null, null, null, fileId),
                new Case("image value", "STATIC", "IMAGE",
                        null, null, null, null, null,
                        null, null, null, null, fileId),
                new Case("empty cell", "DYNAMIC", "NUMERIC",
                        null, null, null, new BigDecimal("19.95"), new BigDecimal("20.05"),
                        null, null, null, null, null)
        );

        for (Case c : cases) {
            OperatorExecutionRepository.StepParameterSpecRow spec =
                    new OperatorExecutionRepository.StepParameterSpecRow(
                            UUID.randomUUID(), "C", "Case", c.kind(), c.dataType(), false,
                            c.expectedNumeric(), c.expectedBool(), c.expectedOptionCode(),
                            c.minValue(), null, c.maxValue(), null);

            String opResult = OperatorExecutionService.evaluateResult(
                    spec, c.valNumeric(), c.valBool(), c.valText(), c.valOptionCode(), c.valFileId());
            ToleranceFlag opFlag = OperatorExecutionService.deriveToleranceFlag(c.kind(), opResult);

            String qcResult = ValueToleranceEvaluator.evaluateResult(
                    c.kind(), c.dataType(), c.expectedNumeric(), c.expectedBool(), c.expectedOptionCode(),
                    c.minValue(), c.maxValue(), c.valNumeric(), c.valBool(), c.valText(), c.valOptionCode(),
                    c.valFileId());
            com.velan.production.shared.tolerance.domain.ToleranceFlag qcFlag =
                    ValueToleranceEvaluator.deriveToleranceFlag(c.kind(), qcResult);

            assertEquals(opResult, qcResult, "Result mismatch for case: " + c.label());
            assertEquals(
                    opFlag == null ? null : opFlag.name(),
                    qcFlag == null ? null : qcFlag.name(),
                    "Flag mismatch for case: " + c.label());
        }
    }
}
