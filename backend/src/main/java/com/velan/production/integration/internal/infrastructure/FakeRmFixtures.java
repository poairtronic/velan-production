package com.velan.production.integration.internal.infrastructure;

import com.velan.production.integration.api.EcrReplacementIssueNotice;
import com.velan.production.integration.api.MaterialIssueNotice;
import com.velan.production.integration.api.RmScContractDtos.RmContractParseResult;
import com.velan.production.integration.api.RmScContractDtos.RmScContractPayload;
import com.velan.production.integration.api.SizeCardIntakeNotice;
import com.velan.production.integration.api.VendorReturnNotice;
import com.velan.production.integration.api.domain.EcrReplacementIssueStatus;
import com.velan.production.vendor.api.domain.VendorDcStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Deterministic in-memory fixture dataset for {@code app.integration.rm.mode=FAKE},
 * including frozen Contract V1 examples and malformed test fixtures.
 */
final class FakeRmFixtures {

    private static final ObjectMapper MAPPER = JsonMapper.builder().build();

    static final Instant FIXTURE_TIME = Instant.parse("2026-12-01T08:00:00Z");

    static final List<SizeCardIntakeNotice> SIZE_CARDS = List.of(
            new SizeCardIntakeNotice(
                    "rm-sc-2579",
                    "PO-2026-0730",
                    "SC-2579",
                    "CUST-VEL-01",
                    "Velan Industrial Flow",
                    "DRG-2579-REV2",
                    2,
                    FIXTURE_TIME,
                    List.of(
                            new SizeCardIntakeNotice.SizeCardIntakeItem(
                                    "rm-item-2579-1",
                                    "PN-ARG-01",
                                    "Flange",
                                    "Flange",
                                    "SS316",
                                    "A182-F316",
                                    "100mm",
                                    4),
                            new SizeCardIntakeNotice.SizeCardIntakeItem(
                                    "rm-item-2579-2",
                                    "PN-SPG-02",
                                    "Spindle",
                                    "Spindle",
                                    "SS410",
                                    "A276-410",
                                    "25mm",
                                    8))));

    static final List<MaterialIssueNotice> MATERIAL_ISSUES = List.of(
            new MaterialIssueNotice(
                    "rm-sc-2579",
                    "SC-2579",
                    "rm-item-2579-1",
                    "Flange",
                    true,
                    new BigDecimal("4.000"),
                    new BigDecimal("4.000"),
                    "MI-2026-001",
                    FIXTURE_TIME),
            new MaterialIssueNotice(
                    "rm-sc-2579",
                    "SC-2579",
                    "rm-item-2579-2",
                    "Spindle",
                    false,
                    BigDecimal.ZERO,
                    new BigDecimal("8.000"),
                    null,
                    null));

    static final List<EcrReplacementIssueNotice> ECR_ISSUES = List.of(
            new EcrReplacementIssueNotice(
                    "ecr-101",
                    "ECR-2026-0001",
                    "SC-2579",
                    "Flange",
                    1,
                    EcrReplacementIssueStatus.ISSUED,
                    FIXTURE_TIME),
            new EcrReplacementIssueNotice(
                    "ecr-102",
                    "ECR-2026-0002",
                    "SC-2579",
                    "Spindle",
                    1,
                    EcrReplacementIssueStatus.PENDING,
                    null));

    static final List<VendorReturnNotice> VENDOR_RETURNS = List.of(
            new VendorReturnNotice(
                    "rm-dc-101",
                    "SDC/2026/0101",
                    "SC-2579",
                    "rm-item-2579-1",
                    "Flange",
                    "VEND-HT-01",
                    "Precision Heat Treaters",
                    "Heat Treatment",
                    "HEAT-2026-A1",
                    4,
                    0,
                    VendorDcStatus.NOT_RECEIVED),
            new VendorReturnNotice(
                    "rm-dc-102",
                    "SDC/2026/0102",
                    "SC-2579",
                    "rm-item-2579-2",
                    "Spindle",
                    "VEND-GR-02",
                    "Apex Grinding Works",
                    "Cylindrical Grinding",
                    "HEAT-2026-B2",
                    8,
                    5,
                    VendorDcStatus.PARTIAL),
            new VendorReturnNotice(
                    "rm-dc-103",
                    "SDC/2026/0103",
                    "SC-2579",
                    "rm-item-2579-1",
                    "Flange",
                    "VEND-PL-03",
                    "Bright Coat Plating",
                    "Electroless Nickel Plating",
                    "HEAT-2026-C3",
                    4,
                    4,
                    VendorDcStatus.RECEIVED));

    // --- Frozen Contract V1 Examples (docs/phase-18/18.1-rm-payload-contract.md) ---

    static final String CONTRACT_V1_NORMAL_SC_JSON = """
            {
              "contractVersion": "1.0",
              "serverTime": "2026-12-02T10:15:00Z",
              "fullSnapshot": false,
              "nextCursor": null,
              "hasMore": false,
              "items": [
                {
                  "rmScId": "3a7e1f2c-8b4d-4d9a-9c12-100000000001",
                  "scNumber": "SC-2579",
                  "poNumber": "PO-2026-0730",
                  "rmPoId": "9f10b220-1111-4222-8333-000000000730",
                  "status": "SUBMITTED",
                  "version": 1,
                  "createdAt": "2026-12-02T09:00:00Z",
                  "updatedAt": "2026-12-02T09:05:00Z",
                  "productName": "Gate Valve 4in",
                  "drawingNumber": "DRG-2579-REV2",
                  "targetQuantity": "50.000",
                  "revisionNumber": 1,
                  "submittedAt": "2026-12-02T09:05:00Z",
                  "customer": {
                    "id": "c1111111-2222-4333-8444-555555555555",
                    "code": "CUST-VEL-01",
                    "name": "Velan Industrial Flow"
                  },
                  "rmItems": [
                    {
                      "rmItemId": "4b8e2a10-0001-4000-8000-000000000001",
                      "partNumber": "PRD 001",
                      "partName": "APG",
                      "material": "SS316 Bar",
                      "grade": "A182-F316",
                      "size": "100mm",
                      "weightUnit": "KG",
                      "quantity": "50.000",
                      "qtyPerUnit": "1.000",
                      "isSet": false,
                      "isExtension": false,
                      "materialIssued": {
                        "issued": false,
                        "totalIssuedQty": "0.000",
                        "lastIssuedAt": null
                      }
                    }
                  ]
                }
              ],
              "tombstones": []
            }
            """;

    static final String CONTRACT_V1_SET_SC_JSON = """
            {
              "contractVersion": "1.0",
              "serverTime": "2026-12-02T10:15:00Z",
              "fullSnapshot": false,
              "nextCursor": null,
              "hasMore": false,
              "items": [
                {
                  "rmScId": "3a7e1f2c-8b4d-4d9a-9c12-100000000002",
                  "scNumber": "SC-2580",
                  "poNumber": "PO-2026-0730",
                  "rmPoId": "9f10b220-1111-4222-8333-000000000730",
                  "status": "STORES_PENDING",
                  "version": 1,
                  "createdAt": "2026-12-02T09:10:00Z",
                  "updatedAt": "2026-12-02T09:15:00Z",
                  "productName": "Set Valve Assembly",
                  "drawingNumber": "DRG-2580-REV1",
                  "targetQuantity": "50.000",
                  "revisionNumber": 1,
                  "submittedAt": "2026-12-02T09:15:00Z",
                  "customer": {
                    "id": "c1111111-2222-4333-8444-555555555555",
                    "code": "CUST-VEL-01",
                    "name": "Velan Industrial Flow"
                  },
                  "rmItems": [
                    {
                      "rmItemId": "4b8e2a10-0001-4000-8000-000000000002",
                      "partNumber": "PRD 002",
                      "partName": "SRG",
                      "material": "SS410 Forging",
                      "grade": "A276-410",
                      "size": "25mm",
                      "weightUnit": "KG",
                      "quantity": "100.000",
                      "qtyPerUnit": "1.000",
                      "isSet": true,
                      "isExtension": false,
                      "materialIssued": {
                        "issued": true,
                        "totalIssuedQty": "100.000",
                        "lastIssuedAt": "2026-12-02T09:45:00Z"
                      }
                    }
                  ]
                }
              ],
              "tombstones": []
            }
            """;

    static final String CONTRACT_V1_EXTENSION_SC_JSON = """
            {
              "contractVersion": "1.0",
              "serverTime": "2026-12-02T10:15:00Z",
              "fullSnapshot": false,
              "nextCursor": null,
              "hasMore": false,
              "items": [
                {
                  "rmScId": "3a7e1f2c-8b4d-4d9a-9c12-100000000003",
                  "scNumber": "SC-2581",
                  "poNumber": "PO-2026-0730",
                  "rmPoId": "9f10b220-1111-4222-8333-000000000730",
                  "status": "SUBMITTED",
                  "version": 1,
                  "createdAt": "2026-12-02T09:20:00Z",
                  "updatedAt": "2026-12-02T09:25:00Z",
                  "productName": "Cryo Valve Extension",
                  "drawingNumber": "DRG-2581-REV1",
                  "targetQuantity": "20.000",
                  "revisionNumber": 1,
                  "submittedAt": "2026-12-02T09:25:00Z",
                  "customer": {
                    "id": "c1111111-2222-4333-8444-555555555555",
                    "code": "CUST-VEL-01",
                    "name": "Velan Industrial Flow"
                  },
                  "rmItems": [
                    {
                      "rmItemId": "4b8e2a10-0001-4000-8000-000000000003",
                      "partNumber": "PRD 003",
                      "partName": "Pup Piece Extension",
                      "material": "CS Seamless Pipe",
                      "grade": "A106-B",
                      "size": "150mm",
                      "weightUnit": "KG",
                      "quantity": "20.000",
                      "qtyPerUnit": "1.000",
                      "isSet": false,
                      "isExtension": true,
                      "materialIssued": {
                        "issued": false,
                        "totalIssuedQty": "0.000",
                        "lastIssuedAt": null
                      }
                    }
                  ]
                }
              ],
              "tombstones": []
            }
            """;

    static final String CONTRACT_V1_TOMBSTONES_JSON = """
            {
              "contractVersion": "1.0",
              "serverTime": "2026-12-02T11:00:00Z",
              "fullSnapshot": false,
              "nextCursor": null,
              "hasMore": false,
              "items": [],
              "tombstones": [
                {
                  "tombstoneType": "SC_DELETED",
                  "rmScId": "3a7e1f2c-8b4d-4d9a-9c12-100000000099",
                  "scNumber": "SC-2599",
                  "poNumber": "PO-2026-0730",
                  "rmItemId": null,
                  "partName": null,
                  "deletedAt": "2026-12-02T10:50:12Z",
                  "reason": "Deleted in RM before stores issue"
                },
                {
                  "tombstoneType": "ITEM_DELETED",
                  "rmScId": "3a7e1f2c-8b4d-4d9a-9c12-100000000001",
                  "scNumber": "SC-2579",
                  "poNumber": "PO-2026-0730",
                  "rmItemId": "4b8e2a10-0001-4000-8000-000000000003",
                  "partName": "Pup Piece Extension",
                  "deletedAt": "2026-12-02T10:55:00Z",
                  "reason": "Removed from RM request"
                }
              ]
            }
            """;

    static final String CONTRACT_V1_REVISION_SC_JSON = """
            {
              "contractVersion": "1.0",
              "serverTime": "2026-12-02T11:05:00Z",
              "fullSnapshot": false,
              "nextCursor": null,
              "hasMore": false,
              "items": [
                {
                  "rmScId": "3a7e1f2c-8b4d-4d9a-9c12-100000000001",
                  "scNumber": "SC-2579",
                  "poNumber": "PO-2026-0730",
                  "rmPoId": "9f10b220-1111-4222-8333-000000000730",
                  "status": "STORES_PENDING",
                  "version": 2,
                  "createdAt": "2026-12-02T09:00:00Z",
                  "updatedAt": "2026-12-02T10:55:00Z",
                  "productName": "Gate Valve 4in",
                  "drawingNumber": "DRG-2579-REV3",
                  "targetQuantity": "60.000",
                  "revisionNumber": 2,
                  "submittedAt": "2026-12-02T10:55:00Z",
                  "customer": {
                    "id": "c1111111-2222-4333-8444-555555555555",
                    "code": "CUST-VEL-01",
                    "name": "Velan Industrial Flow"
                  },
                  "rmItems": [
                    {
                      "rmItemId": "4b8e2a10-0001-4000-8000-000000000101",
                      "partNumber": "PRD 001",
                      "partName": "APG",
                      "material": "SS316 Bar",
                      "grade": "A182-F316",
                      "size": "100mm",
                      "weightUnit": "KG",
                      "quantity": "60.000",
                      "qtyPerUnit": "1.000",
                      "isSet": false,
                      "isExtension": false,
                      "materialIssued": {
                        "issued": false,
                        "totalIssuedQty": "0.000",
                        "lastIssuedAt": null
                      }
                    },
                    {
                      "rmItemId": "4b8e2a10-0001-4000-8000-000000000002",
                      "partNumber": "PRD 002",
                      "partName": "SRG",
                      "material": "SS410 Forging",
                      "grade": "A276-410",
                      "size": "25mm",
                      "weightUnit": "KG",
                      "quantity": "120.000",
                      "qtyPerUnit": "1.000",
                      "isSet": true,
                      "isExtension": false,
                      "materialIssued": {
                        "issued": true,
                        "totalIssuedQty": "100.000",
                        "lastIssuedAt": "2026-12-02T09:45:00Z"
                      }
                    }
                  ]
                }
              ],
              "tombstones": []
            }
            """;

    // --- Malformed / Invalid Contract V1 Fixtures (one per rule) ---

    static final String CONTRACT_V1_BAD_BLANK_PART_NAME_JSON = """
            {
              "contractVersion": "1.0",
              "serverTime": "2026-12-02T11:10:00Z",
              "fullSnapshot": false,
              "nextCursor": null,
              "hasMore": false,
              "items": [
                {
                  "rmScId": "3a7e1f2c-8b4d-4d9a-9c12-200000000001",
                  "scNumber": "SC-BAD-01",
                  "poNumber": "PO-2026-0730",
                  "status": "SUBMITTED",
                  "version": 1,
                  "createdAt": "2026-12-02T11:00:00Z",
                  "updatedAt": "2026-12-02T11:00:00Z",
                  "productName": "Should Not Fallback",
                  "rmItems": [
                    {
                      "rmItemId": "4b8e2a10-9001-4000-8000-000000000001",
                      "partNumber": "PRD 001",
                      "partName": null,
                      "material": "SS316",
                      "quantity": "10.000",
                      "isSet": false,
                      "isExtension": false
                    }
                  ]
                }
              ],
              "tombstones": []
            }
            """;

    static final String CONTRACT_V1_BAD_FRACTIONAL_QTY_JSON = """
            {
              "contractVersion": "1.0",
              "serverTime": "2026-12-02T11:10:00Z",
              "fullSnapshot": false,
              "nextCursor": null,
              "hasMore": false,
              "items": [
                {
                  "rmScId": "3a7e1f2c-8b4d-4d9a-9c12-200000000002",
                  "scNumber": "SC-BAD-02",
                  "poNumber": "PO-2026-0730",
                  "status": "SUBMITTED",
                  "version": 1,
                  "createdAt": "2026-12-02T11:00:00Z",
                  "updatedAt": "2026-12-02T11:00:00Z",
                  "rmItems": [
                    {
                      "rmItemId": "4b8e2a10-9002-4000-8000-000000000001",
                      "partNumber": "PRD 001",
                      "partName": "APG",
                      "quantity": "4.500",
                      "isSet": false,
                      "isExtension": false
                    }
                  ]
                }
              ],
              "tombstones": []
            }
            """;

    static final String CONTRACT_V1_BAD_ODD_SET_QTY_JSON = """
            {
              "contractVersion": "1.0",
              "serverTime": "2026-12-02T11:10:00Z",
              "fullSnapshot": false,
              "nextCursor": null,
              "hasMore": false,
              "items": [
                {
                  "rmScId": "3a7e1f2c-8b4d-4d9a-9c12-200000000003",
                  "scNumber": "SC-BAD-03",
                  "poNumber": "PO-2026-0730",
                  "status": "SUBMITTED",
                  "version": 1,
                  "createdAt": "2026-12-02T11:00:00Z",
                  "updatedAt": "2026-12-02T11:00:00Z",
                  "rmItems": [
                    {
                      "rmItemId": "4b8e2a10-9003-4000-8000-000000000001",
                      "partNumber": "PRD 002",
                      "partName": "SRG",
                      "quantity": "15.000",
                      "isSet": true,
                      "isExtension": false
                    }
                  ]
                }
              ],
              "tombstones": []
            }
            """;

    static final String CONTRACT_V1_BAD_OVER_16_PRODUCTS_JSON = buildOver16ProductsJson();

    static final String CONTRACT_V1_BAD_MISSING_RM_SC_ID_JSON = """
            {
              "contractVersion": "1.0",
              "serverTime": "2026-12-02T11:10:00Z",
              "fullSnapshot": false,
              "nextCursor": null,
              "hasMore": false,
              "items": [
                {
                  "rmScId": null,
                  "scNumber": "SC-BAD-05",
                  "poNumber": "PO-2026-0730",
                  "status": "SUBMITTED",
                  "version": 1,
                  "createdAt": "2026-12-02T11:00:00Z",
                  "updatedAt": "2026-12-02T11:00:00Z",
                  "rmItems": [
                    {
                      "rmItemId": "4b8e2a10-9005-4000-8000-000000000001",
                      "partNumber": "PRD 001",
                      "partName": "APG",
                      "quantity": "10.000",
                      "isSet": false,
                      "isExtension": false
                    }
                  ]
                }
              ],
              "tombstones": []
            }
            """;

    static final String CONTRACT_V1_BAD_DUPLICATE_PART_NAMES_JSON = """
            {
              "contractVersion": "1.0",
              "serverTime": "2026-12-02T11:10:00Z",
              "fullSnapshot": false,
              "nextCursor": null,
              "hasMore": false,
              "items": [
                {
                  "rmScId": "3a7e1f2c-8b4d-4d9a-9c12-200000000006",
                  "scNumber": "SC-BAD-06",
                  "poNumber": "PO-2026-0730",
                  "status": "SUBMITTED",
                  "version": 1,
                  "createdAt": "2026-12-02T11:00:00Z",
                  "updatedAt": "2026-12-02T11:00:00Z",
                  "rmItems": [
                    {
                      "rmItemId": "4b8e2a10-9006-4000-8000-000000000001",
                      "partNumber": "PRD 001",
                      "partName": "APG Flange",
                      "quantity": "10.000",
                      "isSet": false,
                      "isExtension": false
                    },
                    {
                      "rmItemId": "4b8e2a10-9006-4000-8000-000000000002",
                      "partNumber": "PRD 002",
                      "partName": "apg flange",
                      "quantity": "12.000",
                      "isSet": false,
                      "isExtension": false
                    }
                  ]
                }
              ],
              "tombstones": []
            }
            """;

    static final String CONTRACT_V1_BAD_SUFFIXED_SET_JSON = """
            {
              "contractVersion": "1.0",
              "serverTime": "2026-12-02T11:10:00Z",
              "fullSnapshot": false,
              "nextCursor": null,
              "hasMore": false,
              "items": [
                {
                  "rmScId": "3a7e1f2c-8b4d-4d9a-9c12-200000000007",
                  "scNumber": "SC-BAD-07",
                  "poNumber": "PO-2026-0730",
                  "status": "SUBMITTED",
                  "version": 1,
                  "createdAt": "2026-12-02T11:00:00Z",
                  "updatedAt": "2026-12-02T11:00:00Z",
                  "rmItems": [
                    {
                      "rmItemId": "4b8e2a10-9007-4000-8000-000000000001",
                      "partNumber": "PRD 001",
                      "partName": "SRG hm",
                      "quantity": "20.000",
                      "isSet": true,
                      "isExtension": false
                    }
                  ]
                }
              ],
              "tombstones": []
            }
            """;

    static RmContractParseResult parseContractJson(String json) {
        JsonNode root = MAPPER.readTree(json);
        return RmContractV1Mapper.parse(root);
    }

    static RmScContractPayload singleContractPayload(String json) {
        return parseContractJson(json).envelope().items().getFirst();
    }

    private static String buildOver16ProductsJson() {
        StringBuilder itemsJson = new StringBuilder();
        for (int i = 1; i <= 9; i++) {
            if (i > 1) {
                itemsJson.append(",");
            }
            itemsJson.append("""
                    {
                      "rmItemId": "4b8e2a10-9004-4000-8000-00000000000%d",
                      "partNumber": "PRD 00%d",
                      "partName": "SRG-%d",
                      "quantity": "10.000",
                      "isSet": true,
                      "isExtension": false
                    }
                    """.formatted(i, i, i));
        }
        return """
                {
                  "contractVersion": "1.0",
                  "serverTime": "2026-12-02T11:10:00Z",
                  "fullSnapshot": false,
                  "nextCursor": null,
                  "hasMore": false,
                  "items": [
                    {
                      "rmScId": "3a7e1f2c-8b4d-4d9a-9c12-200000000004",
                      "scNumber": "SC-BAD-04",
                      "poNumber": "PO-2026-0730",
                      "status": "SUBMITTED",
                      "version": 1,
                      "createdAt": "2026-12-02T11:00:00Z",
                      "updatedAt": "2026-12-02T11:00:00Z",
                      "rmItems": [%s]
                    }
                  ],
                  "tombstones": []
                }
                """.formatted(itemsJson);
    }

    private FakeRmFixtures() {
    }
}
