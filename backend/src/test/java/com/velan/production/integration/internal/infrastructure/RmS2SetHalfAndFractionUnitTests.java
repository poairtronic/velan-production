package com.velan.production.integration.internal.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import com.velan.production.integration.api.IntegrationResult;
import com.velan.production.integration.api.MaterialIssueNotice;
import com.velan.production.integration.api.RmDcDto;
import com.velan.production.integration.api.SizeCardIntakeNotice;
import com.velan.production.integration.api.domain.RmConnectorMode;
import com.velan.production.integration.api.domain.RmContractVersion;
import com.velan.production.integration.internal.domain.RmMappedItem;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class RmS2SetHalfAndFractionUnitTests {

    @Test
    void parseType1DcsPage_readsSetHalf_andAcceptsOddHmLmLinesOf1And3() {
        JsonNode root = JsonMapper.builder().build().readTree("""
                {
                  "hasMore": false,
                  "items": [
                    {
                      "id": "dc-1",
                      "dcNumber": "SDC/001",
                      "type": "PRODUCTION_PROCESS_OUTWARD",
                      "status": "DISPATCHED",
                      "vendorId": "v1",
                      "vendorName": "Vendor A",
                      "items": [
                        {
                          "lineId": "l1",
                          "dcItemId": "item-1",
                          "scNumber": "SC-1",
                          "productName": "Valve Body",
                          "setHalf": "HM",
                          "qtySent": 3,
                          "qtyReceived": 0,
                          "actualReceivedQty": 0,
                          "qcPassedQty": 0,
                          "qcRejectedQty": 0
                        },
                        {
                          "lineId": "l2",
                          "dcItemId": "item-2",
                          "scNumber": "SC-1",
                          "productName": "Valve Body",
                          "setHalf": "LM",
                          "qtySent": 1,
                          "qtyReceived": 0,
                          "actualReceivedQty": 0,
                          "qcPassedQty": 0,
                          "qcRejectedQty": 0
                        }
                      ]
                    }
                  ]
                }
                """);

        RmVendorDcV1Mapper.PageOutcome<RmDcDto> page = RmVendorDcV1Mapper.parseType1DcsPage(root);
        assertEquals(1, page.items().size());
        assertEquals(2, page.items().getFirst().items().size());
        assertEquals("HM", page.items().getFirst().items().get(0).setHalf());
        assertEquals(3, page.items().getFirst().items().get(0).qtySent());
        assertEquals("LM", page.items().getFirst().items().get(1).setHalf());
        assertEquals(1, page.items().getFirst().items().get(1).qtySent());
    }

    @Test
    void fetchSizeCardsAndMaterialIssues_neverFloorsFractionsOrOddSets() throws Exception {
        String responseJson = """
                {
                  "contractVersion": "1.0",
                  "hasMore": false,
                  "items": [
                    {
                      "rmScId": "11111111-1111-1111-1111-111111111111",
                      "scNumber": "SC-FRAC",
                      "poNumber": "PO-1",
                      "status": "SUBMITTED",
                      "rmItems": [
                        {
                          "rmItemId": "item-frac",
                          "partName": "Fractional Part",
                          "quantity": 6.5,
                          "isSet": false,
                          "materialIssued": { "totalIssuedQty": 6.5 }
                        },
                        {
                          "rmItemId": "item-odd-5",
                          "partName": "Odd Five",
                          "quantity": 5,
                          "isSet": true,
                          "materialIssued": { "totalIssuedQty": 5 }
                        },
                        {
                          "rmItemId": "item-odd-1",
                          "partName": "Odd One",
                          "quantity": 1,
                          "isSet": true,
                          "materialIssued": { "totalIssuedQty": 1 }
                        },
                        {
                          "rmItemId": "item-even",
                          "partName": "Even Set",
                          "quantity": 6,
                          "isSet": true,
                          "materialIssued": { "totalIssuedQty": 6 }
                        }
                      ]
                    }
                  ]
                }
                """;

        HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/api/integration/sc", ex -> {
            byte[] body = responseJson.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, body.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(body);
            }
        });
        server.start();
        try {
            int port = server.getAddress().getPort();
            IntegrationProperties.RmProperties props = new IntegrationProperties.RmProperties(
                    true, RmConnectorMode.LIVE, "http://127.0.0.1:" + port,
                    null, null, "test-key",
                    Duration.ofMinutes(5), Duration.ofSeconds(5), Duration.ofSeconds(5),
                    0, Duration.ofSeconds(1), 90, RmContractVersion.V1,
                    IntegrationProperties.RmIntakeProperties.disabledDefaults());
            RmHttpClient client = new RmHttpClient(RestClient.builder(), props, JsonMapper.builder().build());

            IntegrationResult<List<RmMappedItem<SizeCardIntakeNotice>>> scRes = client.fetchSizeCards();
            assertTrue(scRes.isAvailable());
            List<SizeCardIntakeNotice.SizeCardIntakeItem> items = scRes.data().getFirst().dto().items();
            // Only the even set (3 hm + 3 lm) passes; 6.5 fractional and 7 odd set are NOT floored!
            assertEquals(2, items.size());
            assertEquals("Even Set hm", items.get(0).productName());
            assertEquals(3, items.get(0).quantity());
            assertEquals("Even Set lm", items.get(1).productName());
            assertEquals(3, items.get(1).quantity());

            IntegrationResult<List<RmMappedItem<MaterialIssueNotice>>> miRes = client.fetchMaterialIssues();
            assertTrue(miRes.isAvailable());
            // S3 Item 0: Odd set material issues split HM-first (5 -> 3/2, 1 -> 1/0, 6 -> 3/3); 6.5 fraction rejected.
            assertEquals(6, miRes.data().size());
            assertEquals("Odd Five hm", miRes.data().get(0).dto().productName());
            assertEquals(0, miRes.data().get(0).dto().totalIssuedQty().compareTo(java.math.BigDecimal.valueOf(3)));
            assertTrue(miRes.data().get(0).dto().issued());
            assertEquals("Odd Five lm", miRes.data().get(1).dto().productName());
            assertEquals(0, miRes.data().get(1).dto().totalIssuedQty().compareTo(java.math.BigDecimal.valueOf(2)));
            assertTrue(miRes.data().get(1).dto().issued());
            assertEquals("Odd One hm", miRes.data().get(2).dto().productName());
            assertEquals(0, miRes.data().get(2).dto().totalIssuedQty().compareTo(java.math.BigDecimal.ONE));
            assertTrue(miRes.data().get(2).dto().issued());
            assertEquals("Odd One lm", miRes.data().get(3).dto().productName());
            assertEquals(0, miRes.data().get(3).dto().totalIssuedQty().compareTo(java.math.BigDecimal.ZERO));
            assertEquals(false, miRes.data().get(3).dto().issued());
            assertEquals("Even Set hm", miRes.data().get(4).dto().productName());
            assertEquals(0, miRes.data().get(4).dto().totalIssuedQty().compareTo(java.math.BigDecimal.valueOf(3)));
            assertEquals("Even Set lm", miRes.data().get(5).dto().productName());
            assertEquals(0, miRes.data().get(5).dto().totalIssuedQty().compareTo(java.math.BigDecimal.valueOf(3)));
        } finally {
            server.stop(0);
        }
    }
}
