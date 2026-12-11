package com.velan.production.integration.internal.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velan.production.integration.api.VendorReturnNotice;
import com.velan.production.integration.api.domain.RmMappingIssueCode;
import com.velan.production.vendor.api.domain.VendorDcStatus;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class RmVendorDcMapperAndFixturesTests {

    private static final ObjectMapper MAPPER = JsonMapper.builder().build();

    @Test
    void extractsRmScIdAndRmCreatedAtAndBatchViaDetailFetcher() throws Exception {
        String listJson = """
                [
                  {
                    "id": "dc-100",
                    "type": "PRODUCTION_PROCESS_OUTWARD",
                    "challanNumber": "SDC/2026/100",
                    "createdAt": "2026-12-05T10:15:30Z",
                    "sc": { "id": "rm-sc-100", "scNumber": "SC-2579" },
                    "vendor": { "code": "V-01", "name": "Heat Co" },
                    "processName": "Heat Treatment",
                    "items": [
                      {
                        "id": "dc-line-1",
                        "partName": "Flange",
                        "quantityDispatched": 5,
                        "actualReceivedQty": 2
                      }
                    ]
                  }
                ]
                """;
        String detailJson = """
                {
                  "id": "dc-100",
                  "type": "PRODUCTION_PROCESS_OUTWARD",
                  "challanNumber": "SDC/2026/100",
                  "createdAt": "2026-12-05T10:15:30Z",
                  "sc": { "id": "rm-sc-100", "scNumber": "SC-2579" },
                  "vendor": { "code": "V-01", "name": "Heat Co" },
                  "processName": "Heat Treatment",
                  "items": [
                    {
                      "id": "dc-line-1",
                      "partName": "Flange",
                      "batchNumber": "HEAT-99",
                      "quantityDispatched": 5,
                      "actualReceivedQty": 2
                    }
                  ]
                }
                """;

        JsonNode root = MAPPER.readTree(listJson);
        JsonNode detail = MAPPER.readTree(detailJson);

        RmPayloadMapper.MappingOutcome<VendorReturnNotice> outcome =
                RmPayloadMapper.mapVendorReturnsWithIssues(root, id -> "dc-100".equals(id) ? Optional.of(detail) : Optional.empty());

        assertTrue(outcome.issues().isEmpty());
        assertEquals(1, outcome.mapped().size());
        VendorReturnNotice dto = outcome.mapped().getFirst().dto();
        assertEquals("rm-sc-100", dto.rmScId());
        assertEquals(Instant.parse("2026-12-05T10:15:30Z"), dto.rmCreatedAt());
        assertEquals("HEAT-99", dto.batchNumber());
        assertEquals(VendorDcStatus.PARTIAL, dto.status());
    }

    @Test
    void emitsMappingIssuesInsteadOfSilentDropsForMalformedDcOrLine() throws Exception {
        String json = """
                [
                  {
                    "id": "dc-bad-hdr",
                    "type": "PRODUCTION_PROCESS_OUTWARD",
                    "challanNumber": "SDC/BAD/1",
                    "sc": { "id": "rm-sc-1" },
                    "vendor": { "name": "Heat Co" },
                    "items": []
                  },
                  {
                    "id": "dc-bad-item",
                    "type": "PRODUCTION_PROCESS_OUTWARD",
                    "challanNumber": "SDC/BAD/2",
                    "sc": { "id": "rm-sc-2", "scNumber": "SC-2579" },
                    "vendor": { "code": "V-01", "name": "Heat Co" },
                    "items": [
                      { "id": "line-1", "partName": "", "processName": "HT", "quantityDispatched": 4, "actualReceivedQty": 0 },
                      { "id": "line-2", "partName": "Flange", "processName": "HT", "quantityDispatched": 0, "actualReceivedQty": 0 }
                    ]
                  }
                ]
                """;

        RmPayloadMapper.MappingOutcome<VendorReturnNotice> outcome =
                RmPayloadMapper.mapVendorReturnsWithIssues(MAPPER.readTree(json), null);

        assertTrue(outcome.mapped().isEmpty());
        assertEquals(3, outcome.issues().size());
        assertEquals(RmMappingIssueCode.BLANK_SC_NUMBER, outcome.issues().get(0).reasonCode());
        assertEquals(RmMappingIssueCode.BLANK_PART_NAME, outcome.issues().get(1).reasonCode());
        assertEquals(RmMappingIssueCode.NON_POSITIVE_QUANTITY, outcome.issues().get(2).reasonCode());
    }

    @Test
    void fakeRmFixturesCoverAllPhase35VendorDcCases() {
        assertEquals(15, FakeRmFixtures.VENDOR_DC_PHASE35_CASES.size());
        assertEquals(VendorDcStatus.NOT_RECEIVED, FakeRmFixtures.DC_NOT_RECEIVED.status());
        assertEquals(VendorDcStatus.PARTIAL, FakeRmFixtures.DC_PARTIAL.status());
        assertEquals(VendorDcStatus.RECEIVED, FakeRmFixtures.DC_FULL.status());
        assertEquals(2, FakeRmFixtures.DC_MULTI_LINE.size());
        assertEquals(FakeRmFixtures.DC_MULTI_LINE.get(0).rmDcId(), FakeRmFixtures.DC_MULTI_LINE.get(1).rmDcId());
        assertEquals("SRG", FakeRmFixtures.DC_SET_LINE.productName());
        assertEquals("VEND-NEW-99", FakeRmFixtures.DC_UNKNOWN_VENDOR.vendorCode());
        assertNull(FakeRmFixtures.DC_SIZE_CARD_NO_ONLY_MANUAL_SC.rmScId());
        assertNotNull(FakeRmFixtures.DC_PRE_CUTOVER.rmCreatedAt());
        assertTrue(FakeRmFixtures.DC_RECEIVED_EXCEEDS_SENT.receivedQuantity()
                > FakeRmFixtures.DC_RECEIVED_EXCEEDS_SENT.dispatchedQuantity());
        assertFalse(FakeRmFixtures.DC_STATUS_REGRESS_LATER.status() == FakeRmFixtures.DC_STATUS_REGRESS_INITIAL.status());
    }
}
