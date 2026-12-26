package com.velan.production.integration.internal.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.velan.production.integration.api.IntegrationResult;
import com.velan.production.integration.api.RmDcDto;
import com.velan.production.integration.api.RmVendorDto;
import com.velan.production.integration.api.domain.RmConnectorMode;
import com.velan.production.integration.api.domain.RmContractVersion;
import com.velan.production.integration.api.domain.IntegrationResultState;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class RmVendorDcV1ClientTests {

    private static final String BASE_URL = "https://rm.example.test";
    private static final String SECRET_KEY = "super-secret-rm-integration-key-123456";
    private static final ObjectMapper MAPPER = JsonMapper.builder().build();
    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-26T05:00:00Z"), ZoneOffset.UTC);

    private static IntegrationProperties.RmProperties v1Props() {
        return new IntegrationProperties.RmProperties(
                true,
                RmConnectorMode.LIVE,
                BASE_URL,
                null,
                null,
                SECRET_KEY,
                Duration.ofMinutes(5),
                Duration.ofSeconds(5),
                Duration.ofSeconds(15),
                0,
                Duration.ofMillis(1),
                90,
                RmContractVersion.V1,
                IntegrationProperties.RmIntakeProperties.disabledDefaults());
    }

    private static ClientFixture newFixture() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        RmHttpClient client = new RmHttpClient(builder, v1Props(), MAPPER, FIXED_CLOCK, ms -> {});
        return new ClientFixture(client, server);
    }

    @Test
    void fetchVendorsV1SendsKeyAndSupportsPagination() {
        ClientFixture fx = newFixture();
        fx.server().expect(requestTo(BASE_URL + "/api/integration/vendors"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("x-integration-key", SECRET_KEY))
                .andRespond(withSuccess("""
                        {
                          "contractVersion": "1.0",
                          "hasMore": true,
                          "nextCursor": "page2",
                          "items": [
                            {"id": "v-1", "code": "VND-001", "name": "Alpha", "active": true}
                          ]
                        }
                        """, MediaType.APPLICATION_JSON));
        fx.server().expect(requestTo(BASE_URL + "/api/integration/vendors?cursor=page2"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("x-integration-key", SECRET_KEY))
                .andRespond(withSuccess("""
                        {
                          "contractVersion": "1.0",
                          "hasMore": false,
                          "nextCursor": null,
                          "items": [
                            {"id": "v-2", "code": "VND-053", "name": "FLAMETECH (MADRAS) PVT.LTD", "active": true}
                          ]
                        }
                        """, MediaType.APPLICATION_JSON));

        IntegrationResult<List<RmVendorDto>> result = fx.client().fetchVendorsV1();

        assertThat(result.isAvailable()).isTrue();
        assertThat(result.data()).hasSize(2);
        assertThat(result.data().get(1).code()).isEqualTo("VND-053");
        assertThat(result.data().get(1).name()).isEqualTo("FLAMETECH (MADRAS) PVT.LTD");
        fx.server().verify();
    }

    @Test
    void fetchType1DcsHandlesEmptyList() {
        ClientFixture fx = newFixture();
        fx.server().expect(requestTo(BASE_URL + "/api/integration/dcs"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("x-integration-key", SECRET_KEY))
                .andRespond(withSuccess("""
                        {"contractVersion":"1.0","hasMore":false,"nextCursor":null,"items":[]}
                        """, MediaType.APPLICATION_JSON));

        IntegrationResult<List<RmDcDto>> result = fx.client().fetchType1DcsV1();

        assertThat(result.isAvailable()).isTrue();
        assertThat(result.data()).isEmpty();
        fx.server().verify();
    }

    @Test
    void fetchType1DcsParsesMultiLinePartialReceiptAndFiltersNonType1() {
        ClientFixture fx = newFixture();
        fx.server().expect(requestTo(BASE_URL + "/api/integration/dcs"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("x-integration-key", SECRET_KEY))
                .andRespond(withSuccess("""
                        {
                          "contractVersion": "1.0",
                          "hasMore": false,
                          "nextCursor": null,
                          "items": [
                            {
                              "id": "dc-1",
                              "dcNumber": "SDC/2627/0100",
                              "type": "PRODUCTION_PROCESS_OUTWARD",
                              "date": "2026-11-10T08:00:00.000Z",
                              "status": "PARTIALLY_RETURNED",
                              "vendorId": "v-1",
                              "vendorName": "FLAMETECH (MADRAS) PVT.LTD",
                              "processName": "Heat Treatment",
                              "items": [
                                {
                                  "lineId": "l-1",
                                  "scId": "sc-1",
                                  "scNumber": "2397",
                                  "productName": "ARG DIA 34.975 / 34.959",
                                  "qtySent": 5,
                                  "qtyReceived": 0,
                                  "actualReceivedQty": 5,
                                  "qcPassedQty": 0,
                                  "qcRejectedQty": 0
                                },
                                {
                                  "lineId": "l-2",
                                  "scId": "sc-2",
                                  "scNumber": "2398",
                                  "productName": "SRG DIA 12.00 +0.02",
                                  "qtySent": 4,
                                  "qtyReceived": 2,
                                  "actualReceivedQty": 3,
                                  "qcPassedQty": 2,
                                  "qcRejectedQty": 1
                                }
                              ]
                            },
                            {
                              "id": "dc-2",
                              "dcNumber": "OTHER/0001",
                              "type": "SCRAP_OUTWARD",
                              "items": []
                            }
                          ]
                        }
                        """, MediaType.APPLICATION_JSON));

        IntegrationResult<List<RmDcDto>> result = fx.client().fetchType1DcsV1();

        assertThat(result.isAvailable()).isTrue();
        assertThat(result.data()).hasSize(1);
        RmDcDto dc = result.data().getFirst();
        assertThat(dc.dcNumber()).isEqualTo("SDC/2627/0100");
        assertThat(dc.items()).hasSize(2);
        assertThat(dc.items().get(0).qtyReceived()).isEqualTo(0);
        assertThat(dc.items().get(0).actualReceivedQty()).isEqualTo(5);
        assertThat(dc.items().get(1).qtySent()).isEqualTo(4);
        assertThat(dc.items().get(1).actualReceivedQty()).isEqualTo(3);
        assertThat(dc.items().get(1).qcPassedQty()).isEqualTo(2);
        assertThat(dc.items().get(1).qcRejectedQty()).isEqualTo(1);
        fx.server().verify();
    }

    @Test
    void fetchHandles404And401AndTimeoutWithoutLeakingKey() {
        // 404
        ClientFixture fx404 = newFixture();
        fx404.server().expect(requestTo(BASE_URL + "/api/integration/vendors"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));
        IntegrationResult<List<RmVendorDto>> r404 = fx404.client().fetchVendorsV1();
        assertThat(r404.isFailed()).isTrue();
        assertThat(r404.message()).contains("404").doesNotContain(SECRET_KEY);

        // 401
        ClientFixture fx401 = newFixture();
        fx401.server().expect(requestTo(BASE_URL + "/api/integration/dcs"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED));
        IntegrationResult<List<RmDcDto>> r401 = fx401.client().fetchType1DcsV1();
        assertThat(r401.isFailed()).isTrue();
        assertThat(r401.message()).contains("401").doesNotContain(SECRET_KEY);

        // Timeout (also verify key redaction if exception message ever echoes key)
        ClientFixture fxTimeout = newFixture();
        fxTimeout.server().expect(requestTo(BASE_URL + "/api/integration/dcs"))
                .andRespond(req -> {
                    throw new ResourceAccessException("Read timed out while sending key " + SECRET_KEY);
                });
        IntegrationResult<List<RmDcDto>> rTimeout = fxTimeout.client().fetchType1DcsV1();
        assertThat(rTimeout.isFailed()).isTrue();
        assertThat(rTimeout.message()).contains("timed out").doesNotContain(SECRET_KEY);
    }

    @Test
    void readAdapterReturnsDisabledWhenRmFlagOffOrLegacy() {
        IntegrationProperties.RmProperties disabledRm = new IntegrationProperties.RmProperties(
                false, RmConnectorMode.LIVE, BASE_URL, null, null, SECRET_KEY,
                Duration.ofMinutes(5), Duration.ofSeconds(5), Duration.ofSeconds(15),
                0, Duration.ofMillis(1), 90, RmContractVersion.V1,
                IntegrationProperties.RmIntakeProperties.disabledDefaults());
        IntegrationProperties props = new IntegrationProperties(
                disabledRm, IntegrationProperties.EcrProperties.disabledDefaults());
        StaticListableBeanFactory bf = new StaticListableBeanFactory();
        RmVendorDcReadAdapter adapter = new RmVendorDcReadAdapter(
                props, new MockEnvironment(), bf.getBeanProvider(RmHttpClient.class));

        assertThat(adapter.fetchVendors().state()).isEqualTo(IntegrationResultState.DISABLED);
        assertThat(adapter.fetchType1Dcs().state()).isEqualTo(IntegrationResultState.DISABLED);

        IntegrationProperties.RmProperties legacyRm = new IntegrationProperties.RmProperties(
                true, RmConnectorMode.LIVE, BASE_URL, "u", "p", null,
                Duration.ofMinutes(5), Duration.ofSeconds(5), Duration.ofSeconds(15),
                0, Duration.ofMillis(1), 90, RmContractVersion.LEGACY,
                IntegrationProperties.RmIntakeProperties.disabledDefaults());
        RmVendorDcReadAdapter legacyAdapter = new RmVendorDcReadAdapter(
                new IntegrationProperties(legacyRm, IntegrationProperties.EcrProperties.disabledDefaults()),
                new MockEnvironment(), bf.getBeanProvider(RmHttpClient.class));
        assertThat(legacyAdapter.fetchVendors().state()).isEqualTo(IntegrationResultState.DISABLED);
        assertThat(legacyAdapter.fetchType1Dcs().state()).isEqualTo(IntegrationResultState.DISABLED);
    }

    private record ClientFixture(RmHttpClient client, MockRestServiceServer server) {
    }
}
