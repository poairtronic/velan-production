package com.velan.production.integration.internal.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velan.production.integration.api.domain.RmMappingIssueCode;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class RmLegacyContractMappingTests {

    private static final ObjectMapper MAPPER = JsonMapper.builder().build();

    @Test
    void mapsLegacyScNodeToContractPreservingStatusPoIdAndOptionalSetExtensionFlags() {
        String json = """
                {
                  "id": "rm-sc-100",
                  "scNumber": "SC-100",
                  "status": "STORES_PENDING",
                  "drawingNumber": "DRG-100",
                  "purchaseOrder": {
                    "id": "rm-po-100",
                    "poNumber": "PO-100",
                    "customer": { "id": "c-1", "code": "VEL", "name": "Velan" }
                  },
                  "rmItems": [
                    {
                      "id": "rm-item-1",
                      "partNumber": "P-1",
                      "partName": "SRG",
                      "quantity": "10.000",
                      "isSet": true,
                      "isExtension": true
                    }
                  ]
                }
                """;
        JsonNode node = MAPPER.readTree(json);
        RmPayloadMapper.ContractMappingOutcome outcome = RmPayloadMapper.mapLegacyScNodeToContract(node);

        assertTrue(outcome.issues().isEmpty());
        assertNotNull(outcome.payload());
        assertEquals("rm-sc-100", outcome.payload().rmScId());
        assertEquals("SC-100", outcome.payload().scNumber());
        assertEquals("PO-100", outcome.payload().poNumber());
        assertEquals("rm-po-100", outcome.payload().rmPoId());
        assertEquals("STORES_PENDING", outcome.payload().status());
        assertEquals(1, outcome.payload().rmItems().size());
        assertTrue(Boolean.TRUE.equals(outcome.payload().rmItems().getFirst().isSet()));
        assertTrue(outcome.payload().rmItems().getFirst().isExtension());
    }

    @Test
    void preservesDraftAndRejectedStatusesAndFlagsBlankPartNameWithoutFallback() {
        String draftJson = """
                {
                  "id": "rm-sc-draft",
                  "scNumber": "SC-DRAFT",
                  "status": "DRAFT",
                  "purchaseOrder": { "poNumber": "PO-100" },
                  "rmItems": []
                }
                """;
        RmPayloadMapper.ContractMappingOutcome draft =
                RmPayloadMapper.mapLegacyScNodeToContract(MAPPER.readTree(draftJson));
        assertTrue(draft.issues().isEmpty());
        assertNotNull(draft.payload());
        assertEquals("DRAFT", draft.payload().status());

        String badJson = """
                {
                  "id": "rm-sc-bad",
                  "scNumber": "SC-BAD",
                  "status": "SUBMITTED",
                  "productName": "Should Not Fallback",
                  "purchaseOrder": { "poNumber": "PO-100" },
                  "rmItems": [
                    { "id": "rm-item-1", "partName": null, "material": "SS316", "quantity": "4.000" }
                  ]
                }
                """;
        RmPayloadMapper.ContractMappingOutcome bad =
                RmPayloadMapper.mapLegacyScNodeToContract(MAPPER.readTree(badJson));
        assertNull(bad.payload());
        assertFalse(bad.issues().isEmpty());
        assertEquals(RmMappingIssueCode.BLANK_PART_NAME, bad.issues().getFirst().reasonCode());
    }
}
