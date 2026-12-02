package com.velan.production.integration.internal.infrastructure;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import com.velan.production.integration.api.MaterialIssueGate;
import com.velan.production.integration.api.SizeCardIntakeSource;
import com.velan.production.integration.api.VendorReturnNotice;
import com.velan.production.integration.api.VendorReturnSource;
import com.velan.production.integration.api.domain.EcrReplacementIssueStatus;
import com.velan.production.integration.api.domain.RmConnectorMode;
import com.velan.production.shared.error.CorrelationIdFilter;
import com.velan.production.vendor.api.domain.VendorDcStatus;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.ExpectedCount.times;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class RmHttpClientAndMapperTests {

    private static final String BASE_URL = "https://rm.test.local";
    private static final String SECRET_PASSWORD = "super-secret-rm-password";
    private static final ObjectMapper MAPPER = JsonMapper.builder().build();

    private static IntegrationProperties.RmProperties liveProps() {
        return new IntegrationProperties.RmProperties(
                true,
                RmConnectorMode.LIVE,
                BASE_URL,
                "prod-connector@velan.local",
                SECRET_PASSWORD,
                Duration.ofMinutes(5),
                Duration.ofSeconds(5),
                Duration.ofSeconds(15),
                3,
                Duration.ofSeconds(2),
                90);
    }

    private static String jwtWithExp(Instant exp) {
        String header = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        String payload = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(("{\"sub\":\"svc\",\"exp\":" + exp.getEpochSecond() + "}").getBytes(StandardCharsets.UTF_8));
        return header + "." + payload + ".sig-secret-part";
    }

    @Test
    void liveModeWiresLiveBeansWhenConfigured() {
        var props = new IntegrationProperties(liveProps(), new IntegrationProperties.Toggle(false));
        new ApplicationContextRunner()
                .withUserConfiguration(IntegrationConfig.class)
                .withBean(IntegrationProperties.class, () -> props)
                .run(ctx -> {
                    assertInstanceOf(LiveSizeCardIntakeSource.class, ctx.getBean(SizeCardIntakeSource.class));
                    assertInstanceOf(LiveMaterialIssueGate.class, ctx.getBean(MaterialIssueGate.class));
                    assertInstanceOf(LiveVendorReturnSource.class, ctx.getBean(VendorReturnSource.class));
                });
    }

    @Test
    void loginReusesTokenRefreshesOnExpiryAndPassesCorrelationId() {
        AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-01T10:00:00Z"));
        Clock clock = new Clock() {
            @Override
            public ZoneOffset getZone() { return ZoneOffset.UTC; }
            @Override
            public Clock withZone(java.time.ZoneId zone) { return this; }
            @Override
            public Instant instant() { return now.get(); }
        };

        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        RmHttpClient client = new RmHttpClient(builder, liveProps(), MAPPER, clock, ms -> {});

        String token1 = jwtWithExp(now.get().plusSeconds(300));
        String token2 = jwtWithExp(now.get().plusSeconds(900));

        // 1st login
        server.expect(once(), requestTo(BASE_URL + "/api/auth/login"))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.method(HttpMethod.POST))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.header("X-Correlation-Id", "corr-123"))
                .andRespond(withSuccess("{\"accessToken\":\"" + token1 + "\"}", MediaType.APPLICATION_JSON));

        // 2 GETs reuse token1
        server.expect(once(), requestTo(BASE_URL + "/api/sc"))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.method(HttpMethod.GET))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.header(HttpHeaders.AUTHORIZATION, "Bearer " + token1))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.header("X-Correlation-Id", "corr-123"))
                .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));

        server.expect(once(), requestTo(BASE_URL + "/api/ecr-issues"))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.method(HttpMethod.GET))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.header(HttpHeaders.AUTHORIZATION, "Bearer " + token1))
                .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));

        // Advance clock within safety margin -> triggers fresh login
        server.expect(once(), requestTo(BASE_URL + "/api/auth/login"))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.method(HttpMethod.POST))
                .andRespond(withSuccess("{\"accessToken\":\"" + token2 + "\"}", MediaType.APPLICATION_JSON));

        server.expect(once(), requestTo(BASE_URL + "/api/sc"))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.method(HttpMethod.GET))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.header(HttpHeaders.AUTHORIZATION, "Bearer " + token2))
                .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));

        MDC.put(CorrelationIdFilter.MDC_KEY, "corr-123");
        try {
            assertTrue(client.fetchSizeCards().isAvailable());
            assertTrue(client.fetchEcrIssues().isAvailable());
            now.set(now.get().plusSeconds(280));
            assertTrue(client.fetchSizeCards().isAvailable());
        } finally {
            MDC.remove(CorrelationIdFilter.MDC_KEY);
        }
        server.verify();
    }

    @Test
    void fortyOneTriggersSingleReLoginAndRetry() {
        Instant now = Instant.parse("2026-12-01T10:00:00Z");
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        RmHttpClient client = new RmHttpClient(builder, liveProps(), MAPPER, Clock.fixed(now, ZoneOffset.UTC), ms -> {});

        String token1 = jwtWithExp(now.plusSeconds(600));
        String token2 = jwtWithExp(now.plusSeconds(900));

        server.expect(once(), requestTo(BASE_URL + "/api/auth/login"))
                .andRespond(withSuccess("{\"accessToken\":\"" + token1 + "\"}", MediaType.APPLICATION_JSON));
        server.expect(once(), requestTo(BASE_URL + "/api/sc"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED));
        server.expect(once(), requestTo(BASE_URL + "/api/auth/login"))
                .andRespond(withSuccess("{\"accessToken\":\"" + token2 + "\"}", MediaType.APPLICATION_JSON));
        server.expect(once(), requestTo(BASE_URL + "/api/sc"))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.header(HttpHeaders.AUTHORIZATION, "Bearer " + token2))
                .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));

        var res = client.fetchSizeCards();
        assertTrue(res.isAvailable());
        server.verify();
    }

    @Test
    void fiveXxRetriesWithExponentialBackoffAndMapsFailureNeverThrowingOrLoggingSecrets() {
        Instant now = Instant.parse("2026-12-01T10:00:00Z");
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        List<Long> sleepDelays = new ArrayList<>();
        RmHttpClient client = new RmHttpClient(builder, liveProps(), MAPPER, Clock.fixed(now, ZoneOffset.UTC), sleepDelays::add);

        String token = jwtWithExp(now.plusSeconds(600));
        Logger logger = (Logger) LoggerFactory.getLogger(RmHttpClient.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);

        try {
            server.expect(once(), requestTo(BASE_URL + "/api/auth/login"))
                    .andRespond(withSuccess("{\"accessToken\":\"" + token + "\"}", MediaType.APPLICATION_JSON));
            server.expect(times(4), requestTo(BASE_URL + "/api/sc"))
                    .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));

            var res = client.fetchSizeCards();
            assertTrue(res.isFailed());
            assertNotNull(res.message());
            assertEquals(List.of(2000L, 4000L, 8000L), sleepDelays);
            server.verify();

            for (ILoggingEvent event : appender.list) {
                String msg = event.getFormattedMessage();
                assertFalse(msg.contains(SECRET_PASSWORD), "Password leaked in logs");
                assertFalse(msg.contains(token), "Token leaked in logs");
            }
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void mappersHandleRealisticRmPayloadsNullPartNameAndVendorDcDetailCalls() {
        Instant now = Instant.parse("2026-12-01T10:00:00Z");
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        RmHttpClient client = new RmHttpClient(builder, liveProps(), MAPPER, Clock.fixed(now, ZoneOffset.UTC), ms -> {});
        String token = jwtWithExp(now.plusSeconds(600));

        server.expect(once(), requestTo(BASE_URL + "/api/auth/login"))
                .andRespond(withSuccess("{\"accessToken\":\"" + token + "\"}", MediaType.APPLICATION_JSON));

        // 1. SC payload: 1 DRAFT (skipped), 1 SUBMITTED with valid partName (mapped), 1 SUBMITTED with null partName (not mapped; logged)
        String scJson = """
                [
                  {"id":"sc-draft","scNumber":"SC-0","status":"DRAFT","purchaseOrder":{"poNumber":"PO-0"}},
                  {
                    "id":"rm-sc-1",
                    "scNumber":"SC-2579",
                    "productName":"Gate Valve",
                    "drawingNumber":"DRG-2579",
                    "status":"SUBMITTED",
                    "purchaseOrder":{"poNumber":"PO-730","customer":{"code":"C01","name":"Velan Cust"}},
                    "rmRequest":{"revisionNumber":3,"submittedAt":"2026-12-01T08:00:00Z"},
                    "rmItems":[
                      {"id":"item-1","partNumber":"SC-2579","partName":"Flange","material":"SS316","grade":"F316","size":"100mm","quantity":4},
                      {"id":"item-2","partNumber":"SC-2579","partName":"Spindle","material":"SS410","grade":"410","size":"25mm","quantity":8}
                    ]
                  },
                  {
                    "id":"rm-sc-bad-part",
                    "scNumber":"SC-2580",
                    "productName":"Fallback Valve",
                    "status":"SUBMITTED",
                    "purchaseOrder":{"poNumber":"PO-730"},
                    "rmItems":[
                      {"id":"item-3","partNumber":"SC-2580","partName":null,"material":"SS410","quantity":8}
                    ]
                  }
                ]
                """;
        server.expect(once(), requestTo(BASE_URL + "/api/sc"))
                .andRespond(withSuccess(scJson, MediaType.APPLICATION_JSON));

        // 2. Material issues: two issue slips summed for item-1
        String miJson = """
                [
                  {
                    "id":"mi-1","issueNumber":"MI-001","scId":"rm-sc-1","createdAt":"2026-12-01T09:00:00Z",
                    "salesOrderComponent":{"id":"rm-sc-1","scNumber":"SC-2579"},
                    "items":[{"id":"mii-1","rmItemId":"item-1","quantityIssued":"2.000","rmItem":{"id":"item-1","partName":"Flange","quantity":"4.000"}}]
                  },
                  {
                    "id":"mi-2","issueNumber":"MI-002","scId":"rm-sc-1","createdAt":"2026-12-01T09:30:00Z",
                    "salesOrderComponent":{"id":"rm-sc-1","scNumber":"SC-2579"},
                    "items":[{"id":"mii-2","rmItemId":"item-1","quantityIssued":"1.500","rmItem":{"id":"item-1","partName":"Flange","quantity":"4.000"}}]
                  }
                ]
                """;
        server.expect(once(), requestTo(BASE_URL + "/api/material-issues"))
                .andRespond(withSuccess(miJson, MediaType.APPLICATION_JSON));

        // 3. Vendor DCs: 1 GENERAL (ignored), 1 NOT_RECEIVED (calls :id), 1 PARTIAL (calls :id), 1 RECEIVED (no :id call even with status PARTIALLY_RETURNED)
        String dcListJson = """
                [
                  {"id":"dc-gen","challanNumber":"DC-G1","type":"GENERAL_INVENTORY_OUTWARD","status":"DISPATCHED"},
                  {
                    "id":"dc-1","challanNumber":"SDC/2026/0001","type":"PRODUCTION_PROCESS_OUTWARD","status":"DISPATCHED","processName":"Heat Treat",
                    "vendor":{"id":"v1","code":"V-HT","name":"Heat Co"},"sc":{"id":"rm-sc-1","scNumber":"SC-2579"},
                    "items":[{"id":"dci-1","partNumber":"SC-2579","partName":"Flange","quantityDispatched":4,"actualReceivedQty":0}]
                  },
                  {
                    "id":"dc-2","challanNumber":"SDC/2026/0002","type":"PRODUCTION_PROCESS_OUTWARD","status":"PARTIALLY_RETURNED","processName":"Grinding",
                    "vendor":{"id":"v2","code":"V-GR","name":"Grind Co"},"sc":{"id":"rm-sc-1","scNumber":"SC-2579"},
                    "items":[{"id":"dci-2","partNumber":"SC-2579","partName":"Spindle","quantityDispatched":8,"actualReceivedQty":5}]
                  },
                  {
                    "id":"dc-3","challanNumber":"SDC/2026/0003","type":"PRODUCTION_PROCESS_OUTWARD","status":"PARTIALLY_RETURNED","processName":"Plating",
                    "vendor":{"id":"v3","code":"V-PL","name":"Plate Co"},"sc":{"id":"rm-sc-1","scNumber":"SC-2579"},
                    "items":[{"id":"dci-3","partNumber":"SC-2579","partName":"Flange","quantityDispatched":4,"actualReceivedQty":4}]
                  }
                ]
                """;
        String dc1Detail = """
                {
                  "id":"dc-1","challanNumber":"SDC/2026/0001","type":"PRODUCTION_PROCESS_OUTWARD","status":"DISPATCHED","processName":"Heat Treat",
                  "vendor":{"id":"v1","code":"V-HT","name":"Heat Co"},"sc":{"id":"rm-sc-1","scNumber":"SC-2579"},
                  "items":[{"id":"dci-1","partNumber":"SC-2579","partName":"Flange","batchNumber":"BATCH-HT-1","quantityDispatched":4,"actualReceivedQty":0}]
                }
                """;
        String dc2Detail = """
                {
                  "id":"dc-2","challanNumber":"SDC/2026/0002","type":"PRODUCTION_PROCESS_OUTWARD","status":"PARTIALLY_RETURNED","processName":"Grinding",
                  "vendor":{"id":"v2","code":"V-GR","name":"Grind Co"},"sc":{"id":"rm-sc-1","scNumber":"SC-2579"},
                  "items":[{"id":"dci-2","partNumber":"SC-2579","partName":"Spindle","batchNumber":"BATCH-GR-2","quantityDispatched":8,"actualReceivedQty":5}]
                }
                """;
        server.expect(once(), requestTo(BASE_URL + "/api/delivery-challans?type=PRODUCTION_PROCESS_OUTWARD"))
                .andRespond(withSuccess(dcListJson, MediaType.APPLICATION_JSON));
        server.expect(once(), requestTo(BASE_URL + "/api/delivery-challans/dc-1"))
                .andRespond(withSuccess(dc1Detail, MediaType.APPLICATION_JSON));
        server.expect(once(), requestTo(BASE_URL + "/api/delivery-challans/dc-2"))
                .andRespond(withSuccess(dc2Detail, MediaType.APPLICATION_JSON));

        // 4. ECR issues
        String ecrJson = """
                [
                  {"id":"e1","ecrId":"ecr-10","reportNumber":"ECR-2026-010","scNumber":"SC-2579","component":"Flange","quantityAffected":1,"status":"ISSUED","issuedAt":"2026-12-01T09:45:00Z"}
                ]
                """;
        server.expect(once(), requestTo(BASE_URL + "/api/ecr-issues"))
                .andRespond(withSuccess(ecrJson, MediaType.APPLICATION_JSON));

        var scRes = client.fetchSizeCards();
        assertTrue(scRes.isAvailable());
        assertEquals(1, scRes.data().size());
        var sc = scRes.data().getFirst().dto();
        assertEquals("SC-2579", sc.sizeCardNo());
        assertEquals("C01", sc.customerCode());
        assertEquals(3, sc.revisionNumber());
        assertEquals(2, sc.items().size());
        assertEquals("Flange", sc.items().get(0).productName());
        assertEquals("Spindle", sc.items().get(1).productName());
        assertNotNull(scRes.data().getFirst().rawPayload());

        var miRes = client.fetchMaterialIssues();
        assertTrue(miRes.isAvailable());
        assertEquals(1, miRes.data().size());
        var mi = miRes.data().getFirst().dto();
        assertTrue(mi.issued());
        assertEquals(new BigDecimal("3.500"), mi.totalIssuedQty());
        assertEquals(new BigDecimal("4.000"), mi.requestedQty());
        assertEquals("MI-002", mi.issueRef());

        var dcRes = client.fetchVendorReturns();
        assertTrue(dcRes.isAvailable());
        assertEquals(3, dcRes.data().size());
        VendorReturnNotice dc1 = dcRes.data().get(0).dto();
        VendorReturnNotice dc2 = dcRes.data().get(1).dto();
        VendorReturnNotice dc3 = dcRes.data().get(2).dto();
        assertEquals(VendorDcStatus.NOT_RECEIVED, dc1.status());
        assertEquals("BATCH-HT-1", dc1.batchNumber());
        assertEquals(VendorDcStatus.PARTIAL, dc2.status());
        assertEquals("BATCH-GR-2", dc2.batchNumber());
        assertEquals(VendorDcStatus.RECEIVED, dc3.status()); // derived from actualReceivedQty=4 >= 4, NOT dc.status!
        assertEquals("Flange", dc3.productName()); // matched by partName, not partNumber ("SC-2579")

        var ecrRes = client.fetchEcrIssues();
        assertTrue(ecrRes.isAvailable());
        assertEquals(1, ecrRes.data().size());
        assertEquals(EcrReplacementIssueStatus.ISSUED, ecrRes.data().getFirst().dto().status());

        server.verify();
    }
}
