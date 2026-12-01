package com.velan.production.integration.internal.infrastructure;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.velan.production.integration.api.EcrExceptionPayload;
import com.velan.production.integration.api.EcrGateway;
import com.velan.production.integration.api.EcrSendResult;
import com.velan.production.integration.api.domain.EcrConnectorMode;
import com.velan.production.integration.api.domain.EcrSendOutcome;
import com.velan.production.shared.error.CorrelationIdFilter;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

class EcrHttpClientTests {

    private static final String SECRET = "super-secret-ecr-token-value";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void sendsExactPostWithHeadersAndMapperBodyAndParses201Ack() throws Exception {
        UUID key = UUID.randomUUID();
        UUID excId = UUID.randomUUID();
        var payload = samplePayload(excId);
        String expectedJson = MAPPER.writeValueAsString(EcrRequestMapper.toRmIntakeBody(payload));

        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        EcrHttpClient client = new EcrHttpClient(builder, liveProps("https://ecr.example.test"), MAPPER, true);

        Logger logger = (Logger) LoggerFactory.getLogger(EcrHttpClient.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);

        MDC.put(CorrelationIdFilter.MDC_KEY, "corr-12345");
        try {
            server.expect(ExpectedCount.once(), requestTo("https://ecr.example.test/api/internal/rm-intake"))
                    .andExpect(method(HttpMethod.POST))
                    .andExpect(header("x-internal-secret", SECRET))
                    .andExpect(header("x-idempotency-key", key.toString()))
                    .andExpect(header(CorrelationIdFilter.HEADER_NAME, "corr-12345"))
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                    .andExpect(content().json(expectedJson, JsonCompareMode.STRICT))
                    .andRespond(withStatus(HttpStatus.CREATED)
                            .contentType(MediaType.APPLICATION_JSON)
                            .body("{\"reportId\":\"rep-uuid-1\",\"reportNumber\":\"AGIPL-2026-ERR-00142\"}"));

            EcrSendResult res = client.dispatch(payload, key);
            server.verify();

            assertEquals(EcrSendOutcome.SENT, res.outcome());
            assertEquals("AGIPL-2026-ERR-00142", res.ack().ecrReference());
            assertEquals("rep-uuid-1", res.ack().reportId());

            assertFalse(appender.list.isEmpty());
            for (ILoggingEvent event : appender.list) {
                assertFalse(event.getFormattedMessage().contains(SECRET), "Secret must never appear in logs");
            }
            assertTrue(appender.list.stream().anyMatch(e ->
                    e.getFormattedMessage().contains(key.toString())
                            && e.getFormattedMessage().contains("SC-2579")
                            && e.getFormattedMessage().contains("SENT")));
        } finally {
            MDC.remove(CorrelationIdFilter.MDC_KEY);
            logger.detachAppender(appender);
        }
    }

    @Test
    void classifies201MissingReportNumberAndUnparseableBodyAsAmbiguousTimeout() {
        UUID key = UUID.randomUUID();
        var payload = samplePayload(UUID.randomUUID());

        for (String body : List.of("{\"reportId\":\"1\"}", "{\"reportNumber\":\" \"}", "not-json")) {
            RestClient.Builder builder = RestClient.builder();
            MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
            EcrHttpClient client = new EcrHttpClient(builder, liveProps("https://ecr.example.test"), MAPPER, true);

            server.expect(ExpectedCount.once(), requestTo("https://ecr.example.test/api/internal/rm-intake"))
                    .andRespond(withStatus(HttpStatus.CREATED).contentType(MediaType.APPLICATION_JSON).body(body));

            EcrSendResult res = client.dispatch(payload, key);
            server.verify();
            assertEquals(EcrSendOutcome.AMBIGUOUS_TIMEOUT, res.outcome());
        }
    }

    @Test
    void classifies4xx5xx408409504WithoutInternalRetryAndTruncatesLongMessage() {
        var payload = samplePayload(UUID.randomUUID());

        // 400, 401, 403, 404, 422 -> FATAL
        for (int status : List.of(400, 401, 403, 404, 422)) {
            RestClient.Builder builder = RestClient.builder();
            MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
            EcrHttpClient client = new EcrHttpClient(builder, liveProps("https://ecr.example.test"), MAPPER, true);

            server.expect(ExpectedCount.once(), requestTo("https://ecr.example.test/api/internal/rm-intake"))
                    .andRespond(withStatus(HttpStatus.valueOf(status))
                            .contentType(MediaType.APPLICATION_JSON)
                            .body("{\"message\":\"err " + SECRET + " " + "x".repeat(600) + "\"}"));

            EcrSendResult res = client.dispatch(payload, UUID.randomUUID());
            server.verify();
            assertEquals(EcrSendOutcome.FATAL, res.outcome());
            assertEquals(status, res.httpStatus());
            assertTrue(res.message().length() <= EcrHttpClient.MAX_ERROR_MESSAGE_LENGTH);
            assertFalse(res.message().contains(SECRET));
        }

        // 408, 409, 504 -> AMBIGUOUS_TIMEOUT
        for (int status : List.of(408, 409, 504)) {
            RestClient.Builder builder = RestClient.builder();
            MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
            EcrHttpClient client = new EcrHttpClient(builder, liveProps("https://ecr.example.test"), MAPPER, true);

            server.expect(ExpectedCount.once(), requestTo("https://ecr.example.test/api/internal/rm-intake"))
                    .andRespond(withStatus(HttpStatus.valueOf(status)));

            EcrSendResult res = client.dispatch(payload, UUID.randomUUID());
            server.verify();
            assertEquals(EcrSendOutcome.AMBIGUOUS_TIMEOUT, res.outcome());
            assertEquals(status, res.httpStatus());
        }

        // 429, 500, 502, 503 -> RETRYABLE_FAILURE (strictly 1 request per call)
        for (int status : List.of(429, 500, 502, 503)) {
            RestClient.Builder builder = RestClient.builder();
            MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
            EcrHttpClient client = new EcrHttpClient(builder, liveProps("https://ecr.example.test"), MAPPER, true);

            server.expect(ExpectedCount.once(), requestTo("https://ecr.example.test/api/internal/rm-intake"))
                    .andRespond(withStatus(HttpStatus.valueOf(status)));

            EcrSendResult res = client.dispatch(payload, UUID.randomUUID());
            server.verify();
            assertEquals(EcrSendOutcome.RETRYABLE_FAILURE, res.outcome());
            assertEquals(status, res.httpStatus());
        }
    }

    @Test
    void classifiesConnectionRefusedAsRetryableAndReadTimeoutAsAmbiguousTimeout() throws Exception {
        // 1. Find an unused port and close it immediately -> connection refused
        int closedPort;
        try (ServerSocket ss = new ServerSocket(0)) {
            closedPort = ss.getLocalPort();
        }
        EcrHttpClient refusedClient = new EcrHttpClient(
                RestClient.builder(),
                new IntegrationProperties.EcrProperties(
                        true, EcrConnectorMode.LIVE, "http://127.0.0.1:" + closedPort, SECRET,
                        Duration.ofSeconds(2), Duration.ofSeconds(2), Duration.ofSeconds(10),
                        IntegrationProperties.EcrProperties.DEFAULT_RETRY_DELAYS, 20, Duration.ofMinutes(2)),
                MAPPER);

        EcrSendResult refusedRes = refusedClient.dispatch(samplePayload(UUID.randomUUID()), UUID.randomUUID());
        assertEquals(EcrSendOutcome.RETRYABLE_FAILURE, refusedRes.outcome());
        assertNull(refusedRes.httpStatus());

        // 2. Local server that accepts connection and stalls beyond readTimeout -> AMBIGUOUS_TIMEOUT
        CountDownLatch accepted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (ServerSocket serverSocket = new ServerSocket(0)) {
            int port = serverSocket.getLocalPort();
            Thread serverThread = new Thread(() -> {
                try (Socket _ = serverSocket.accept()) {
                    accepted.countDown();
                    release.await(2, TimeUnit.SECONDS);
                } catch (IOException | InterruptedException ignored) {
                }
            });
            serverThread.start();

            EcrHttpClient timeoutClient = new EcrHttpClient(
                    RestClient.builder(),
                    new IntegrationProperties.EcrProperties(
                            true, EcrConnectorMode.LIVE, "http://127.0.0.1:" + port, SECRET,
                            Duration.ofSeconds(2), Duration.ofMillis(200), Duration.ofSeconds(10),
                            IntegrationProperties.EcrProperties.DEFAULT_RETRY_DELAYS, 20, Duration.ofMinutes(2)),
                    MAPPER);

            EcrSendResult timeoutRes = timeoutClient.dispatch(samplePayload(UUID.randomUUID()), UUID.randomUUID());
            release.countDown();
            assertTrue(accepted.await(2, TimeUnit.SECONDS));
            assertEquals(EcrSendOutcome.AMBIGUOUS_TIMEOUT, timeoutRes.outcome());
            assertNull(timeoutRes.httpStatus());
        }
    }

    @Test
    void liveModeWiresEcrHttpClientAndFailsFastWithoutSecretOrUrl() {
        var validLive = new IntegrationProperties(
                IntegrationProperties.RmProperties.disabledDefaults(),
                liveProps("https://ecr.example.test"));

        new ApplicationContextRunner()
                .withUserConfiguration(IntegrationConfig.class)
                .withBean(IntegrationProperties.class, () -> validLive)
                .run(ctx -> {
                    assertNull(ctx.getStartupFailure());
                    assertInstanceOf(EcrHttpClient.class, ctx.getBean(EcrGateway.class));
                });

        var missingSecret = new IntegrationProperties(
                IntegrationProperties.RmProperties.disabledDefaults(),
                new IntegrationProperties.EcrProperties(
                        true, EcrConnectorMode.LIVE, "https://ecr.example.test", null,
                        Duration.ofSeconds(5), Duration.ofSeconds(20), Duration.ofSeconds(10),
                        IntegrationProperties.EcrProperties.DEFAULT_RETRY_DELAYS, 20, Duration.ofMinutes(2)));

        new ApplicationContextRunner()
                .withUserConfiguration(IntegrationConfig.class)
                .withBean(IntegrationProperties.class, () -> missingSecret)
                .run(ctx -> assertNotNull(ctx.getStartupFailure()));
    }

    private static IntegrationProperties.EcrProperties liveProps(String baseUrl) {
        return new IntegrationProperties.EcrProperties(
                true, EcrConnectorMode.LIVE, baseUrl, SECRET,
                Duration.ofSeconds(5), Duration.ofSeconds(20), Duration.ofSeconds(10),
                IntegrationProperties.EcrProperties.DEFAULT_RETRY_DELAYS, 20, Duration.ofMinutes(2));
    }

    private static EcrExceptionPayload samplePayload(UUID excId) {
        return new EcrExceptionPayload(
                excId, "SC-2579", "PO-88219", "Flange", "SC-2579-ARG-001", "CNC Turning",
                "DIMENSION_OUT", "REJECT_AND_RESTART", "Bore oversize",
                1, "John Doe (PM)", "Op 20", "Machining", null, "Scrap");
    }
}
