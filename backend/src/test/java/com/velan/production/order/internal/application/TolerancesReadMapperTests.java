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
                        1, null, new BigDecimal("12.3450"), null, null, null, null, null, null, false),
                new OrderRepository.ToleranceParameterRow(
                        UUID.randomUUID(), step1Id, "ID", "Inner Dia", "DYNAMIC", "NUMERIC", "mm",
                        2, null, null, null, null, null,
                        new BigDecimal("9.9500"), new BigDecimal("10.0000"), new BigDecimal("10.0500"), true),
                new OrderRepository.ToleranceParameterRow(
                        UUID.randomUUID(), step1Id, "OD", "Outer Dia", "DYNAMIC", "NUMERIC", "mm",
                        3, null, null, null, null, null, null, null, null, false),
                new OrderRepository.ToleranceParameterRow(
                        UUID.randomUUID(), step2Id, "VIS", "Visual Check", "STATIC", "YES_NO", null,
                        1, null, null, Boolean.TRUE, null, null, null, null, null, false),
                new OrderRepository.ToleranceParameterRow(
                        UUID.randomUUID(), step2Id, "FIN", "Surface Finish", "STATIC", "SINGLE_SELECT", null,
                        2, "[{\"code\":\"RA1\",\"label\":\"Smooth\"},{\"code\":\"RA2\",\"label\":\"Matte\"}]",
                        null, null, "RA1", "Smooth", null, null, null, false));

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
        assertEquals(1, staticNum.paramOrder());
        assertNull(staticNum.options());
        assertEquals(0, new BigDecimal("12.3450").compareTo(staticNum.staticValue()));
        assertEquals("12.3450", staticNum.staticValue().toPlainString());
        assertFalse(staticNum.missing());

        ToleranceParameterResponse presentDyn = s1.parameters().get(1);
        assertEquals("DYNAMIC", presentDyn.kind());
        assertEquals(2, presentDyn.paramOrder());
        assertEquals("9.9500", presentDyn.min().toPlainString());
        assertEquals("10.0000", presentDyn.target().toPlainString());
        assertEquals("10.0500", presentDyn.max().toPlainString());
        assertFalse(presentDyn.missing());

        ToleranceParameterResponse missingDyn = s1.parameters().get(2);
        assertEquals(3, missingDyn.paramOrder());
        assertNull(missingDyn.min());
        assertNull(missingDyn.target());
        assertNull(missingDyn.max());
        assertTrue(missingDyn.missing());

        ProductTolerancesResponse.StepTolerances s2 = response.steps().get(1);
        assertEquals("QC", s2.nodeType());
        assertEquals(2, s2.parameters().size());
        ToleranceParameterResponse yesNo = s2.parameters().get(0);
        assertEquals("true", yesNo.staticText());
        assertEquals(Boolean.TRUE, yesNo.expectedBool());
        assertFalse(yesNo.missing());

        ToleranceParameterResponse singleSelect = s2.parameters().get(1);
        assertEquals(2, singleSelect.paramOrder());
        assertEquals("RA1", singleSelect.staticText());
        assertEquals("RA1", singleSelect.expectedOptionCode());
        assertEquals("Smooth", singleSelect.expectedOptionLabel());
        assertEquals(2, singleSelect.options().size());
        assertEquals("RA1", singleSelect.options().get(0).get("code").asString());

        String json = JsonMapper.builder().build().writeValueAsString(response);
        assertTrue(json.contains("12.3450"));
        assertTrue(json.contains("9.9500"));
        assertTrue(json.contains("10.0000"));
        assertTrue(json.contains("10.0500"));
        assertTrue(json.contains("\"expectedOptionLabel\":\"Smooth\""));
        assertTrue(json.contains("\"paramOrder\":2"));
    }
}
