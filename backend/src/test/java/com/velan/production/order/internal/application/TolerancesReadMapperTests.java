package com.velan.production.order.internal.application;

import com.velan.production.order.api.ProductTolerancesResponse;
import com.velan.production.order.api.ToleranceParameterResponse;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TolerancesReadMapperTests {

    @Test
    void groupsParametersByStepPreservesExactDecimalsAndDetectsMissingDynamic() throws Exception {
        UUID scProductId = UUID.randomUUID();
        UUID step1Id = UUID.randomUUID();
        UUID step2Id = UUID.randomUUID();

        OrderRepository.ToleranceProductHeaderRow header = new OrderRepository.ToleranceProductHeaderRow(
                scProductId, "Body 50mm", 25, "PENDING");
        List<OrderRepository.ToleranceStepRow> steps = List.of(
                new OrderRepository.ToleranceStepRow(step1Id, 1, "OPERATION", "OP-TURN", "Turning"),
                new OrderRepository.ToleranceStepRow(step2Id, 2, "QC", null, null));

        List<OrderRepository.ToleranceParameterRow> params = List.of(
                new OrderRepository.ToleranceParameterRow(
                        UUID.randomUUID(), step1Id, "LEN", "Length", "STATIC", "NUMERIC", "mm",
                        new BigDecimal("12.3450"), null, null, null, null, null, false),
                new OrderRepository.ToleranceParameterRow(
                        UUID.randomUUID(), step1Id, "ID", "Inner Dia", "DYNAMIC", "NUMERIC", "mm",
                        null, null, null,
                        new BigDecimal("9.9500"), new BigDecimal("10.0000"), new BigDecimal("10.0500"), true),
                new OrderRepository.ToleranceParameterRow(
                        UUID.randomUUID(), step1Id, "OD", "Outer Dia", "DYNAMIC", "NUMERIC", "mm",
                        null, null, null, null, null, null, false),
                new OrderRepository.ToleranceParameterRow(
                        UUID.randomUUID(), step2Id, "VIS", "Visual Check", "STATIC", "YES_NO", null,
                        null, Boolean.TRUE, null, null, null, null, false));

        ProductTolerancesResponse response = TolerancesReadMapper.toProductTolerancesResponse(header, steps, params);

        assertEquals(scProductId, response.scProductId());
        assertEquals("Body 50mm", response.productName());
        assertEquals(25, response.quantity());
        assertEquals("PENDING", response.designStatus());
        assertEquals(1, response.missingDynamicCount());
        assertEquals(2, response.steps().size());

        ProductTolerancesResponse.StepTolerances s1 = response.steps().get(0);
        assertEquals(1, s1.stepOrder());
        assertEquals("OPERATION", s1.nodeType());
        assertEquals("OP-TURN", s1.operationCode());
        assertEquals(3, s1.parameters().size());

        ToleranceParameterResponse staticNum = s1.parameters().get(0);
        assertEquals("STATIC", staticNum.kind());
        assertEquals(0, new BigDecimal("12.3450").compareTo(staticNum.staticValue()));
        assertEquals("12.3450", staticNum.staticValue().toPlainString());
        assertFalse(staticNum.missing());

        ToleranceParameterResponse presentDyn = s1.parameters().get(1);
        assertEquals("DYNAMIC", presentDyn.kind());
        assertEquals("9.9500", presentDyn.min().toPlainString());
        assertEquals("10.0000", presentDyn.target().toPlainString());
        assertEquals("10.0500", presentDyn.max().toPlainString());
        assertFalse(presentDyn.missing());

        ToleranceParameterResponse missingDyn = s1.parameters().get(2);
        assertNull(missingDyn.min());
        assertNull(missingDyn.target());
        assertNull(missingDyn.max());
        assertTrue(missingDyn.missing());

        ProductTolerancesResponse.StepTolerances s2 = response.steps().get(1);
        assertEquals("QC", s2.nodeType());
        assertEquals(1, s2.parameters().size());
        assertEquals("true", s2.parameters().get(0).staticText());
        assertFalse(s2.parameters().get(0).missing());

        String json = JsonMapper.builder().build().writeValueAsString(response);
        assertTrue(json.contains("12.3450"));
        assertTrue(json.contains("9.9500"));
        assertTrue(json.contains("10.0000"));
        assertTrue(json.contains("10.0500"));
    }
}
