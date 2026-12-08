package com.velan.production.order.internal.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velan.production.order.api.ToleranceParameterResponse;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class IsOptionalSnapshotAndToleranceTests {

    @Test
    void toleranceMapperExposesIsOptionalFromSnapshotRow() {
        UUID paramId = UUID.randomUUID();
        UUID stepId = UUID.randomUUID();

        OrderRepository.ToleranceParameterRow optionalTextRow = new OrderRepository.ToleranceParameterRow(
                paramId, stepId, "REMARK", "Operator Remark", "DYNAMIC", "TEXT", null,
                1, null, null, null, null, null, null, null, null, false, true);
        OrderRepository.ToleranceParameterRow requiredNumericRow = new OrderRepository.ToleranceParameterRow(
                UUID.randomUUID(), stepId, "OD", "Outer Dia", "DYNAMIC", "NUMERIC", "mm",
                2, null, null, null, null, null,
                new BigDecimal("9.9000"), new BigDecimal("10.0000"), new BigDecimal("10.1000"), true, false);

        ToleranceParameterResponse optResp = TolerancesReadMapper.toParameterResponse(optionalTextRow);
        ToleranceParameterResponse reqResp = TolerancesReadMapper.toParameterResponse(requiredNumericRow);

        assertTrue(optResp.isOptional());
        assertFalse(reqResp.isOptional());
    }

    @Test
    void snapshotInsertCarriesIsOptionalFlag() {
        UUID opId = UUID.randomUUID();
        UUID srcParamId = UUID.randomUUID();
        ImportBatchRepository.OperationParamSnapshotSource src =
                new ImportBatchRepository.OperationParamSnapshotSource(
                        opId, srcParamId, "NOTE", "Note", "DYNAMIC", "TEXT",
                        null, null, null, null, null, null, 1, true);
        ImportBatchRepository.StepParameterInsert insert = new ImportBatchRepository.StepParameterInsert(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                src.sourceParameterId(), src.code(), src.name(), src.kind(), src.dataType(),
                src.unit(), src.optionsJson(), src.expectedNumeric(), src.expectedBool(),
                src.expectedOptionCode(), src.expectedOptionLabel(), src.paramOrder(), src.isOptional());

        assertTrue(insert.isOptional());
        assertEquals("TEXT", insert.dataType());
    }
}
