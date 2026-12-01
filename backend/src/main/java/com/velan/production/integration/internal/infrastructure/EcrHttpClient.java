package com.velan.production.integration.internal.infrastructure;

import com.velan.production.integration.api.EcrAck;
import com.velan.production.integration.api.EcrExceptionPayload;
import com.velan.production.integration.api.EcrGateway;
import com.velan.production.integration.api.EcrSendResult;
import com.velan.production.shared.error.CorrelationIdFilter;
import java.io.IOException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Live HTTP client for ECR ({@code POST /api/internal/rm-intake}).
 * <p>
 * Performs strictly one HTTP attempt per {@link #dispatch} call (no internal retries)
 * and classifies every response or transport failure into {@link EcrSendResult}.
 * Never logs {@code ECR_INTERNAL_SECRET} or full request bodies.
 */
class EcrHttpClient implements EcrGateway {

    private static final Logger log = LoggerFactory.getLogger(EcrHttpClient.class);
    static final String INTAKE_PATH = "/api/internal/rm-intake";
    static final String HEADER_INTERNAL_SECRET = "x-internal-secret";
    static final String HEADER_IDEMPOTENCY_KEY = "x-idempotency-key";
    static final int MAX_ERROR_MESSAGE_LENGTH = 500;

    private final RestClient restClient;
    private final IntegrationProperties.EcrProperties properties;
    private final ObjectMapper objectMapper;

    EcrHttpClient(
            RestClient.Builder restClientBuilder,
            IntegrationProperties.EcrProperties properties,
            ObjectMapper objectMapper) {
        this(configureTimeouts(restClientBuilder, properties), properties, objectMapper, true);
    }

    /**
     * Package-private test constructor that preserves a caller-supplied {@link RestClient.Builder}
     * (for example {@code MockRestServiceServer}) without replacing its request factory.
     */
    EcrHttpClient(
            RestClient.Builder restClientBuilder,
            IntegrationProperties.EcrProperties properties,
            ObjectMapper objectMapper,
            boolean ignoredTestMarker) {
        Objects.requireNonNull(restClientBuilder, "restClientBuilder must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.restClient = restClientBuilder
                .baseUrl(normalizeBaseUrl(properties.baseUrl()))
                .build();
    }

    private static RestClient.Builder configureTimeouts(
            RestClient.Builder builder,
            IntegrationProperties.EcrProperties properties) {
        Objects.requireNonNull(builder, "restClientBuilder must not be null");
        Objects.requireNonNull(properties, "properties must not be null");
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(properties.connectTimeout());
        requestFactory.setReadTimeout(properties.readTimeout());
        return builder.requestFactory(requestFactory);
    }

    @Override
    public EcrSendResult dispatch(EcrExceptionPayload payload, UUID idempotencyKey) {
        Objects.requireNonNull(payload, "payload must not be null");
        Objects.requireNonNull(idempotencyKey, "idempotencyKey must not be null");

        Map<String, Object> body = EcrRequestMapper.toRmIntakeBody(payload);
        String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);

        try {
            ResponseEntity<String> response = restClient.post()
                    .uri(INTAKE_PATH)
                    .contentType(MediaType.APPLICATION_JSON)
                    .headers(headers -> {
                        headers.set(HEADER_INTERNAL_SECRET, properties.internalSecret());
                        headers.set(HEADER_IDEMPOTENCY_KEY, idempotencyKey.toString());
                        if (correlationId != null && !correlationId.isBlank()) {
                            headers.set(CorrelationIdFilter.HEADER_NAME, correlationId);
                        }
                    })
                    .body(body)
                    .retrieve()
                    .toEntity(String.class);

            int status = response.getStatusCode().value();
            EcrSendResult result = parseSuccessResponse(status, response.getBody());
            logOutcome(idempotencyKey, payload.sizeCardNo(), status, result);
            return result;
        } catch (HttpStatusCodeException ex) {
            int status = ex.getStatusCode().value();
            EcrSendResult result = classifyHttpStatus(status, ex.getResponseBodyAsString());
            logOutcome(idempotencyKey, payload.sizeCardNo(), status, result);
            return result;
        } catch (RestClientException ex) {
            EcrSendResult result = classifyTransportException(ex);
            logOutcome(idempotencyKey, payload.sizeCardNo(), null, result);
            return result;
        }
    }

    private EcrSendResult parseSuccessResponse(int status, String rawBody) {
        if (rawBody == null || rawBody.isBlank()) {
            return EcrSendResult.ambiguousTimeout(status,
                    "ECR returned HTTP " + status + " with empty body; reportNumber missing");
        }
        try {
            JsonNode root = objectMapper.readTree(rawBody);
            String reportNumber = textOrNull(root, "reportNumber");
            if (reportNumber == null || reportNumber.isBlank()) {
                return EcrSendResult.ambiguousTimeout(status,
                        "ECR returned HTTP " + status + " without reportNumber");
            }
            String reportId = textOrNull(root, "reportId");
            return EcrSendResult.sent(new EcrAck(reportNumber.trim(), reportId));
        } catch (Exception ex) {
            return EcrSendResult.ambiguousTimeout(status,
                    sanitizeMessage("ECR returned HTTP " + status + " with unparseable JSON response"));
        }
    }

    private EcrSendResult classifyHttpStatus(int status, String responseBody) {
        String detail = extractShortDetail(responseBody);
        String msg = sanitizeMessage("ECR HTTP " + status + (detail.isEmpty() ? "" : ": " + detail));

        if (status == 408 || status == 504 || status == 409) {
            return EcrSendResult.ambiguousTimeout(status, msg);
        }
        if (status == 429 || status == 500 || status == 502 || status == 503) {
            return EcrSendResult.retryableFailure(status, msg);
        }
        if (status >= 400 && status < 500) {
            return EcrSendResult.fatal(status, msg);
        }
        return EcrSendResult.ambiguousTimeout(status, msg);
    }

    private EcrSendResult classifyTransportException(RestClientException ex) {
        Throwable cause = ex;
        while (cause != null) {
            if (cause instanceof ConnectException
                    || cause instanceof UnknownHostException
                    || cause instanceof NoRouteToHostException) {
                return EcrSendResult.retryableFailure(null,
                        sanitizeMessage("ECR connection failed before send: " + cause.getClass().getSimpleName()));
            }
            if (cause instanceof SocketTimeoutException ste) {
                String msg = ste.getMessage() == null ? "" : ste.getMessage().toLowerCase(Locale.ROOT);
                if (msg.contains("connect timed out")) {
                    return EcrSendResult.retryableFailure(null,
                            sanitizeMessage("ECR connect timeout: " + ste.getMessage()));
                }
                return EcrSendResult.ambiguousTimeout(null,
                        sanitizeMessage("ECR socket read timeout: " + ste.getMessage()));
            }
            if (cause instanceof IOException ioe && cause == getRootCause(ex)) {
                return EcrSendResult.ambiguousTimeout(null,
                        sanitizeMessage("ECR I/O error after send: " + ioe.getClass().getSimpleName()));
            }
            cause = cause.getCause();
        }
        return EcrSendResult.ambiguousTimeout(null,
                sanitizeMessage("ECR transport error: " + ex.getClass().getSimpleName()));
    }

    private void logOutcome(UUID idempotencyKey, String scNumber, Integer status, EcrSendResult result) {
        if (result.outcome() == com.velan.production.integration.api.domain.EcrSendOutcome.SENT) {
            log.info("ECR dispatch key={} sc={} status={} outcome={}",
                    idempotencyKey, scNumber, status, result.outcome());
        } else {
            log.warn("ECR dispatch key={} sc={} status={} outcome={} message={}",
                    idempotencyKey, scNumber, status, result.outcome(), result.message());
        }
    }

    private String sanitizeMessage(String raw) {
        if (raw == null || raw.isBlank()) {
            return "ECR request failed";
        }
        String scrubbed = raw;
        String secret = properties.internalSecret();
        if (secret != null && !secret.isBlank()) {
            scrubbed = scrubbed.replace(secret, "[REDACTED]");
        }
        scrubbed = scrubbed.replaceAll("[\\r\\n]+", " ").trim();
        if (scrubbed.length() > MAX_ERROR_MESSAGE_LENGTH) {
            return scrubbed.substring(0, MAX_ERROR_MESSAGE_LENGTH - 3) + "...";
        }
        return scrubbed;
    }

    private String extractShortDetail(String responseBody) {
        if (responseBody == null || responseBody.isBlank()) {
            return "";
        }
        try {
            JsonNode root = objectMapper.readTree(responseBody);
            String msg = textOrNull(root, "message");
            if (msg != null && !msg.isBlank()) {
                return msg;
            }
            String err = textOrNull(root, "error");
            if (err != null && !err.isBlank()) {
                return err;
            }
        } catch (Exception ignored) {
            // Fall back to truncated plain body
        }
        return responseBody.trim();
    }

    private static String textOrNull(JsonNode node, String field) {
        JsonNode child = node.get(field);
        return (child != null && child.isString()) ? child.asString() : null;
    }

    private static Throwable getRootCause(Throwable t) {
        Throwable cur = t;
        while (cur.getCause() != null) {
            cur = cur.getCause();
        }
        return cur;
    }

    private static String normalizeBaseUrl(String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalArgumentException("ECR_API_BASE_URL must not be blank");
        }
        String trimmed = baseUrl.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }
}
