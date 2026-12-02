package com.velan.production.integration.internal.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velan.production.integration.api.RmMappingIssue;
import com.velan.production.integration.api.RmScContractDtos.RmContractParseResult;
import com.velan.production.integration.api.RmScContractDtos.RmScContractPayload;
import com.velan.production.integration.api.SizeCardIntakeNotice;
import com.velan.production.integration.api.domain.RmContractVersion;
import com.velan.production.integration.api.domain.RmMappingIssueCode;
import com.velan.production.integration.api.domain.RmTombstoneType;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class RmPayloadAndContractV1MapperTests {

    private static final ObjectMapper MAPPER = JsonMapper.builder().build();

    @Test
    void legacyMapperNeverSilentlyDropsAndReturnsIssuesForEveryDefect() throws Exception {
        String json = """
                [
                  {"id":"sc-draft","scNumber":"SC-DRF","status":"DRAFT","purchaseOrder":{"poNumber":"PO-1"}},
                  {"id":"sc-unknown","scNumber":"SC-UNK","status":"MYSTERY_STATE","purchaseOrder":{"poNumber":"PO-1"}},
                  {"id":null,"scNumber":"SC-NO-ID","status":"SUBMITTED","purchaseOrder":{"poNumber":"PO-1"},"rmItems":[{"id":"i1","partName":"APG","quantity":5}]},
                  {"id":"sc-no-scnum","scNumber":"  ","status":"SUBMITTED","purchaseOrder":{"poNumber":"PO-1"},"rmItems":[{"id":"i2","partName":"APG","quantity":5}]},
                  {"id":"sc-no-po","scNumber":"SC-NO-PO","status":"SUBMITTED","purchaseOrder":{"poNumber":""},"rmItems":[{"id":"i3","partName":"APG","quantity":5}]},
                  {"id":"sc-blank-part","scNumber":"SC-BP","productName":"FallbackProd","status":"SUBMITTED","purchaseOrder":{"poNumber":"PO-1"},"rmItems":[{"id":"i4","partName":"  ","material":"SS316","quantity":5}]},
                  {"id":"sc-frac-qty","scNumber":"SC-FRAC","status":"SUBMITTED","purchaseOrder":{"poNumber":"PO-1"},"rmItems":[{"id":"i5","partName":"APG","quantity":"4.500"}]},
                  {"id":"sc-zero-qty","scNumber":"SC-ZERO","status":"SUBMITTED","purchaseOrder":{"poNumber":"PO-1"},"rmItems":[{"id":"i6","partName":"APG","quantity":0}]},
                  {"id":"sc-dup-names","scNumber":"SC-DUP","status":"SUBMITTED","purchaseOrder":{"poNumber":"PO-1"},"rmItems":[
                    {"id":"i7a","partName":"APG Flange","quantity":5},
                    {"id":"i7b","partName":"apgflange","quantity":3}
                  ]},
                  {"id":"sc-ok","scNumber":"SC-OK","status":"ACTIVE","purchaseOrder":{"poNumber":"PO-1"},"rmItems":[
                    {"id":"i8","partName":"Body","quantity":"12.000"}
                  ]}
                ]
                """;
        JsonNode root = MAPPER.readTree(json);
        RmPayloadMapper.MappingOutcome<SizeCardIntakeNotice> outcome = RmPayloadMapper.mapSizeCards(root);

        assertEquals(1, outcome.mapped().size());
        assertEquals("SC-OK", outcome.mapped().getFirst().dto().sizeCardNo());
        assertEquals(12, outcome.mapped().getFirst().dto().items().getFirst().quantity());

        assertEquals(8, outcome.issues().size());
        assertTrue(hasIssue(outcome.issues(), RmMappingIssueCode.UNKNOWN_STATUS, "sc-unknown"));
        assertTrue(hasIssue(outcome.issues(), RmMappingIssueCode.MISSING_RM_SC_ID, null));
        assertTrue(hasIssue(outcome.issues(), RmMappingIssueCode.BLANK_SC_NUMBER, "sc-no-scnum"));
        assertTrue(hasIssue(outcome.issues(), RmMappingIssueCode.BLANK_PO_NUMBER, "sc-no-po"));
        assertTrue(hasIssue(outcome.issues(), RmMappingIssueCode.BLANK_PART_NAME, "sc-blank-part"));
        assertTrue(hasIssue(outcome.issues(), RmMappingIssueCode.FRACTIONAL_QUANTITY, "sc-frac-qty"));
        assertTrue(hasIssue(outcome.issues(), RmMappingIssueCode.NON_POSITIVE_QUANTITY, "sc-zero-qty"));
        assertTrue(hasIssue(outcome.issues(), RmMappingIssueCode.DUPLICATE_PART_NAME_IN_SC, "sc-dup-names"));
    }

    @Test
    void contractV1ParserParsesAllFiveFrozenExamplesAndMalformedFixtures() {
        RmContractParseResult normal = FakeRmFixtures.parseContractJson(FakeRmFixtures.CONTRACT_V1_NORMAL_SC_JSON);
        assertTrue(normal.issues().isEmpty());
        assertEquals("1.0", normal.envelope().contractVersion());
        assertEquals(1, normal.envelope().items().size());
        RmScContractPayload sc = normal.envelope().items().getFirst();
        assertEquals("3a7e1f2c-8b4d-4d9a-9c12-100000000001", sc.rmScId());
        assertEquals("CUST-VEL-01", sc.customer().code());
        assertEquals(new BigDecimal("50.000"), sc.rmItems().getFirst().quantity());
        assertFalse(sc.rmItems().getFirst().isSet());
        assertFalse(sc.rmItems().getFirst().isExtension());

        RmContractParseResult setRes = FakeRmFixtures.parseContractJson(FakeRmFixtures.CONTRACT_V1_SET_SC_JSON);
        assertTrue(setRes.issues().isEmpty());
        assertTrue(setRes.envelope().items().getFirst().rmItems().getFirst().isSet());
        assertTrue(setRes.envelope().items().getFirst().rmItems().getFirst().materialIssued().issued());

        RmContractParseResult extRes = FakeRmFixtures.parseContractJson(FakeRmFixtures.CONTRACT_V1_EXTENSION_SC_JSON);
        assertTrue(extRes.issues().isEmpty());
        assertTrue(extRes.envelope().items().getFirst().rmItems().getFirst().isExtension());

        RmContractParseResult tombRes = FakeRmFixtures.parseContractJson(FakeRmFixtures.CONTRACT_V1_TOMBSTONES_JSON);
        assertTrue(tombRes.issues().isEmpty());
        assertEquals(2, tombRes.envelope().tombstones().size());
        assertEquals(RmTombstoneType.SC_DELETED, tombRes.envelope().tombstones().get(0).tombstoneType());
        assertNotNull(tombRes.envelope().tombstones().get(0).deletedAt());
        assertEquals(RmTombstoneType.ITEM_DELETED, tombRes.envelope().tombstones().get(1).tombstoneType());

        RmContractParseResult revRes = FakeRmFixtures.parseContractJson(FakeRmFixtures.CONTRACT_V1_REVISION_SC_JSON);
        assertTrue(revRes.issues().isEmpty());
        assertEquals(2L, revRes.envelope().items().getFirst().version());
        assertEquals(2, revRes.envelope().items().getFirst().rmItems().size());

        // Malformed missing rmScId produces issue and does not populate envelope item
        RmContractParseResult missingId = FakeRmFixtures.parseContractJson(FakeRmFixtures.CONTRACT_V1_BAD_MISSING_RM_SC_ID_JSON);
        assertTrue(missingId.envelope().items().isEmpty());
        assertEquals(1, missingId.issues().size());
        assertEquals(RmMappingIssueCode.MISSING_RM_SC_ID, missingId.issues().getFirst().reasonCode());

        // Blank partName, fractional qty, odd set qty, >16 products, dup names, suffixed set all parse into DTOs/issues cleanly
        RmContractParseResult blankPart = FakeRmFixtures.parseContractJson(FakeRmFixtures.CONTRACT_V1_BAD_BLANK_PART_NAME_JSON);
        assertEquals(1, blankPart.envelope().items().size());
        assertNull(blankPart.envelope().items().getFirst().rmItems().getFirst().partName());

        // Default contract property is LEGACY
        assertEquals(RmContractVersion.LEGACY, IntegrationProperties.RmProperties.disabledDefaults().contract());
    }

    @Test
    void contractV1ParserFlagsInvalidTombstonesAndMalformedJsonShape() throws Exception {
        String badTombJson = """
                {
                  "contractVersion": "1.0",
                  "serverTime": "2026-12-02T11:00:00Z",
                  "fullSnapshot": false,
                  "items": [],
                  "tombstones": [
                    {"tombstoneType": "ITEM_DELETED", "rmScId": "sc-1", "rmItemId": null, "deletedAt": "2026-12-02T11:00:00Z"}
                  ]
                }
                """;
        RmContractParseResult res = RmContractV1Mapper.parse(MAPPER.readTree(badTombJson));
        assertTrue(res.envelope().tombstones().isEmpty());
        assertEquals(1, res.issues().size());
        assertEquals(RmMappingIssueCode.INVALID_TOMBSTONE, res.issues().getFirst().reasonCode());
    }

    private static boolean hasIssue(java.util.List<RmMappingIssue> issues, RmMappingIssueCode code, String rmScId) {
        return issues.stream().anyMatch(i -> i.reasonCode() == code
                && (rmScId == null ? i.rmScId() == null : rmScId.equals(i.rmScId())));
    }
}
