package com.velan.production.integration.internal.infrastructure;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.velan.production.integration.api.EcrReplacementIssueNotice;
import com.velan.production.integration.api.IntegrationResult;
import com.velan.production.integration.api.MaterialIssueNotice;
import com.velan.production.integration.api.RmDcDto;
import com.velan.production.integration.api.RmVendorDto;
import com.velan.production.integration.api.RmVendorRequestDtos.CreateVendorDcRequestPayload;
import com.velan.production.integration.api.RmVendorRequestDtos.RemoteCallResult;
import com.velan.production.integration.api.RmVendorRequestDtos.RemoteDcLine;
import com.velan.production.integration.api.RmVendorRequestDtos.RmReworkCycleRemote;
import com.velan.production.integration.api.RmVendorRequestDtos.RmVerdictRecord;
import com.velan.production.integration.api.RmVendorRequestDtos.VendorDcRequestRemoteResponse;
import com.velan.production.integration.api.RmVendorRequestDtos.VendorQcVerdictPayload;
import com.velan.production.integration.api.RmVendorRequestDtos.VendorQcVerdictRemoteResponse;
import com.velan.production.integration.api.SizeCardIntakeNotice;
import com.velan.production.integration.api.VendorReturnNotice;
import com.velan.production.integration.api.RmScContractDtos.RmContractParseResult;
import com.velan.production.integration.api.RmScContractDtos.RmScContractItem;
import com.velan.production.integration.api.RmScContractDtos.RmScContractPayload;
import com.velan.production.integration.api.domain.RmContractVersion;
import com.velan.production.integration.internal.domain.RmMappedItem;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import com.velan.production.shared.error.CorrelationIdFilter;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.LongConsumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Read-only HTTP client for RM ({@code rm-workflow-system}).
 * Uses {@code POST /api/auth/login} exclusively for service-account JWT acquisition and {@code GET} for all data calls.
 * Never logs credentials or tokens; maps all transport/HTTP errors to {@link IntegrationResult#failed(String)}.
 */
class RmHttpClient {

    private static final Logger log = LoggerFactory.getLogger(RmHttpClient.class);
    private static final int MAX_LOGGED_INVALID_KEYS = 1000;
    private final java.util.Set<String> loggedInvalidItemKeys =
            java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());

    private void logInvalidItemOnce(String key, String message, Object... args) {
        if (loggedInvalidItemKeys.size() >= MAX_LOGGED_INVALID_KEYS) {
            loggedInvalidItemKeys.clear();
        }
        if (loggedInvalidItemKeys.add(key)) {
            log.warn(message, args);
        } else {
            log.debug(message, args);
        }
    }

    private static final Duration TOKEN_SAFETY_MARGIN = Duration.ofSeconds(30);
    private static final Duration DEFAULT_TOKEN_TTL = Duration.ofMinutes(14);

    private final RestClient restClient;
    private final IntegrationProperties.RmProperties properties;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final LongConsumer backoffSleeper;
    private final Object tokenLock = new Object();

    private volatile CachedToken cachedToken;

    RmHttpClient(
            RestClient.Builder restClientBuilder,
            IntegrationProperties.RmProperties properties,
            ObjectMapper objectMapper) {
        this(configureTimeouts(restClientBuilder, properties), properties, objectMapper,
                Clock.systemUTC(), RmHttpClient::sleepQuietly);
    }

    RmHttpClient(
            RestClient.Builder restClientBuilder,
            IntegrationProperties.RmProperties properties,
            ObjectMapper objectMapper,
            Clock clock,
            LongConsumer backoffSleeper) {
        Objects.requireNonNull(restClientBuilder, "restClientBuilder must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.backoffSleeper = Objects.requireNonNull(backoffSleeper, "backoffSleeper must not be null");

        this.restClient = restClientBuilder
                .baseUrl(normalizeBaseUrl(properties.baseUrl()))
                .build();
    }

    private static RestClient.Builder configureTimeouts(
            RestClient.Builder builder,
            IntegrationProperties.RmProperties properties) {
        Objects.requireNonNull(builder, "restClientBuilder must not be null");
        Objects.requireNonNull(properties, "properties must not be null");
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(properties.connectTimeout());
        requestFactory.setReadTimeout(properties.readTimeout());
        return builder.requestFactory(requestFactory);
    }

    IntegrationResult<List<RmMappedItem<SizeCardIntakeNotice>>> fetchSizeCards() {
        IntegrationResult<com.velan.production.integration.internal.application.RmLiveFetchPort.RmSizeCardSnapshot> snap =
                fetchSizeCardsSnapshot();
        if (!snap.isAvailable()) {
            return IntegrationResult.failed(snap.message());
        }
        return IntegrationResult.available(snap.data().items());
    }

    IntegrationResult<com.velan.production.integration.internal.application.RmLiveFetchPort.RmSizeCardSnapshot> fetchSizeCardsSnapshot() {
        if (properties.contract() == RmContractVersion.V1) {
            return fetchSizeCardsV1Snapshot();
        }
        IntegrationResult<JsonNode> raw = getJsonWithRetry("/api/sc");
        if (!raw.isAvailable()) {
            return IntegrationResult.failed(raw.message());
        }
        java.util.LinkedHashSet<String> seenIds = new java.util.LinkedHashSet<>();
        boolean fullSnapshot = !raw.data().has("fullSnapshot") || raw.data().path("fullSnapshot").asBoolean(true);
        JsonNode rootArray = raw.data().isArray() ? raw.data() : raw.data().path("items");
        if (rootArray.isArray()) {
            for (JsonNode scNode : rootArray) {
                String id = scNode.path("rmScId").asString(null);
                if (id == null || id.isBlank()) id = scNode.path("id").asString(null);
                if (id != null && !id.isBlank()) seenIds.add(id.trim());
            }
        }
        RmPayloadMapper.MappingOutcome<SizeCardIntakeNotice> outcome = RmPayloadMapper.mapSizeCards(raw.data());
        if (!outcome.issues().isEmpty()) {
            log.warn("RM GET /api/sc returned {} unmappable SC/item issue(s)", outcome.issues().size());
        }
        for (RmMappedItem<SizeCardIntakeNotice> item : outcome.mapped()) {
            String id = item.dto().rmScId();
            if (id != null && !id.isBlank()) seenIds.add(id.trim());
        }
        return IntegrationResult.available(
                new com.velan.production.integration.internal.application.RmLiveFetchPort.RmSizeCardSnapshot(
                        outcome.mapped(), List.copyOf(seenIds), fullSnapshot));
    }

    IntegrationResult<List<RmMappedItem<MaterialIssueNotice>>> fetchMaterialIssues() {
        if (properties.contract() == RmContractVersion.V1) {
            return fetchMaterialIssuesV1();
        }
        IntegrationResult<JsonNode> raw = getJsonWithRetry("/api/material-issues");
        if (!raw.isAvailable()) {
            return IntegrationResult.failed(raw.message());
        }
        return IntegrationResult.available(RmPayloadMapper.mapMaterialIssues(raw.data()));
    }

    private IntegrationResult<com.velan.production.integration.internal.application.RmLiveFetchPort.RmSizeCardSnapshot> fetchSizeCardsV1Snapshot() {
        List<RmMappedItem<SizeCardIntakeNotice>> result = new ArrayList<>();
        java.util.LinkedHashSet<String> seenIds = new java.util.LinkedHashSet<>();
        List<com.velan.production.integration.api.RmScPollCompletedEvent.AutoImportFailure> skippedItems = new ArrayList<>();
        boolean fullSnapshot = true;
        String cursor = null;
        int pageGuard = 0;
        do {
            String path = cursor == null ? "/api/integration/sc" : "/api/integration/sc?cursor=" + cursor;
            IntegrationResult<JsonNode> raw = getJsonWithRetry(path);
            if (!raw.isAvailable()) {
                return IntegrationResult.failed(raw.message());
            }
            if (raw.data().has("fullSnapshot") && !raw.data().path("fullSnapshot").asBoolean(true)) {
                fullSnapshot = false;
            }
            RmContractParseResult parsed = RmContractV1Mapper.parse(raw.data());
            if (!parsed.issues().isEmpty()) {
                log.warn("RM GET {} returned {} mapping issue(s)", path, parsed.issues().size());
                for (var issue : parsed.issues()) {
                    if (issue.rmScId() != null && !issue.rmScId().isBlank()) {
                        seenIds.add(issue.rmScId().trim());
                    }
                    String itemPart = issue.rmItemId() != null && !issue.rmItemId().isBlank()
                            ? " (item=" + issue.rmItemId() + ")" : "";
                    skippedItems.add(new com.velan.production.integration.api.RmScPollCompletedEvent.AutoImportFailure(
                            issue.rmScId(),
                            issue.scNumber(),
                            "Skipped: " + issue.detail() + itemPart));
                }
            }
            java.util.Map<String, JsonNode> rawScById = new java.util.HashMap<>();
            JsonNode itemsArray = raw.data().path("items");
            if (itemsArray.isArray()) {
                for (JsonNode scNode : itemsArray) {
                    String id = scNode.path("rmScId").asString(null);
                    if (id != null && !id.isBlank()) {
                        String trimmed = id.trim();
                        rawScById.put(trimmed, scNode);
                        seenIds.add(trimmed);
                    }
                }
            }
            for (RmScContractPayload sc : parsed.envelope().items()) {
                if (sc.rmScId() != null && !sc.rmScId().isBlank()) {
                    seenIds.add(sc.rmScId().trim());
                }
                List<SizeCardIntakeNotice.SizeCardIntakeItem> items = new ArrayList<>();
                for (RmScContractItem item : sc.rmItems()) {
                    if (item.partName() == null || item.partName().isBlank()) {
                        String reason = "Skipped RM item " + item.rmItemId() + ": missing partName";
                        logInvalidItemOnce(
                                "missing-part:" + sc.scNumber() + ":" + item.rmItemId(),
                                "Skipping RM item with missing partName for sc={} rmScId={} item={}",
                                sc.scNumber(), sc.rmScId(), item.rmItemId());
                        skippedItems.add(new com.velan.production.integration.api.RmScPollCompletedEvent.AutoImportFailure(
                                sc.rmScId(), sc.scNumber(), reason));
                        continue;
                    }
                    if (item.quantity() == null) {
                        continue;
                    }
                    BigDecimal rawQty = item.quantity();
                    if (rawQty.stripTrailingZeros().scale() > 0) {
                        logInvalidItemOnce(
                                "frac-sc:" + sc.scNumber() + ":" + item.rmItemId() + ":" + rawQty.toPlainString(),
                                "Rejecting fractional SC quantity {} for sc={} item={} (fractions are never floored)",
                                rawQty.toPlainString(), sc.scNumber(), item.partName());
                        continue;
                    }
                    int qty = rawQty.intValueExact();
                    if (qty <= 0) {
                        continue;
                    }
                    if (Boolean.TRUE.equals(item.isSet())) {
                        if (qty >= 2 && qty % 2 == 0) {
                            int half = qty / 2;
                            items.add(new SizeCardIntakeNotice.SizeCardIntakeItem(
                                    item.rmItemId(), item.partNumber(), item.partName() + " hm",
                                    item.partName() + " hm", item.material(), item.grade(), item.size(), half));
                            items.add(new SizeCardIntakeNotice.SizeCardIntakeItem(
                                    item.rmItemId(), item.partNumber(), item.partName() + " lm",
                                    item.partName() + " lm", item.material(), item.grade(), item.size(), half));
                        } else {
                            logInvalidItemOnce(
                                    "odd-set:" + sc.scNumber() + ":" + item.rmItemId() + ":" + qty,
                                    "Rejecting odd set quantity {} for sc={} item={} (HM/LM assignment required; never floored)",
                                    qty, sc.scNumber(), item.partName());
                        }
                    } else {
                        items.add(new SizeCardIntakeNotice.SizeCardIntakeItem(
                                item.rmItemId(), item.partNumber(), item.partName(),
                                item.partName(), item.material(), item.grade(), item.size(), qty));
                    }
                }
                SizeCardIntakeNotice notice = new SizeCardIntakeNotice(
                        sc.rmScId(),
                        sc.poNumber(),
                        sc.scNumber(),
                        sc.customer() != null ? sc.customer().code() : null,
                        sc.customer() != null ? sc.customer().name() : null,
                        sc.drawingNumber(),
                        sc.revisionNumber(),
                        sc.submittedAt(),
                        items);
                JsonNode scRawNode = rawScById.getOrDefault(sc.rmScId(), raw.data());
                result.add(new RmMappedItem<>(notice, scRawNode));
            }
            cursor = parsed.envelope().hasMore() ? parsed.envelope().nextCursor() : null;
        } while (cursor != null && !cursor.isBlank() && ++pageGuard < 50);
        if (cursor != null && !cursor.isBlank()) {
            log.warn("RM GET /api/integration/sc stopped at 50-page guard; marking fullSnapshot=false to skip deletion checks");
            fullSnapshot = false;
        }
        return IntegrationResult.available(
                new com.velan.production.integration.internal.application.RmLiveFetchPort.RmSizeCardSnapshot(
                        result, List.copyOf(seenIds), fullSnapshot, skippedItems));
    }

    private IntegrationResult<List<RmMappedItem<MaterialIssueNotice>>> fetchMaterialIssuesV1() {
        List<RmMappedItem<MaterialIssueNotice>> result = new ArrayList<>();
        String cursor = null;
        int pageGuard = 0;
        do {
            String path = cursor == null ? "/api/integration/sc" : "/api/integration/sc?cursor=" + cursor;
            IntegrationResult<JsonNode> raw = getJsonWithRetry(path);
            if (!raw.isAvailable()) {
                return IntegrationResult.failed(raw.message());
            }
            RmContractParseResult parsed = RmContractV1Mapper.parse(raw.data());
            for (RmScContractPayload sc : parsed.envelope().items()) {
                for (RmScContractItem item : sc.rmItems()) {
                    if (item.partName() == null || item.partName().isBlank()
                            || item.quantity() == null || item.materialIssued() == null) {
                        continue;
                    }
                    BigDecimal reqQty = item.quantity();
                    BigDecimal totalIssued = item.materialIssued().totalIssuedQty();
                    if (reqQty.stripTrailingZeros().scale() > 0
                            || totalIssued.stripTrailingZeros().scale() > 0) {
                        logInvalidItemOnce(
                                "frac-mi:" + sc.scNumber() + ":" + item.rmItemId() + ":" + reqQty.toPlainString() + ":" + totalIssued.toPlainString(),
                                "Rejecting fractional material issue qty (requested={}, issued={}) for sc={} item={} (fractions are never floored)",
                                reqQty.toPlainString(), totalIssued.toPlainString(), sc.scNumber(), item.partName());
                        continue;
                    }
                    if (Boolean.TRUE.equals(item.isSet())) {
                        // Odd set material issues split HM-first (e.g., 5 -> HM 3, LM 2; 1 -> HM 1, LM 0)
                        BigDecimal two = BigDecimal.valueOf(2);
                        BigDecimal hmReq = reqQty.remainder(two).signum() != 0
                                ? reqQty.add(BigDecimal.ONE).divide(two, 0, RoundingMode.UNNECESSARY)
                                : reqQty.divide(two, 0, RoundingMode.UNNECESSARY);
                        BigDecimal lmReq = reqQty.subtract(hmReq);
                        BigDecimal hmIssued = totalIssued.remainder(two).signum() != 0
                                ? totalIssued.add(BigDecimal.ONE).divide(two, 0, RoundingMode.UNNECESSARY)
                                : totalIssued.divide(two, 0, RoundingMode.UNNECESSARY);
                        BigDecimal lmIssued = totalIssued.subtract(hmIssued);
                        result.add(new RmMappedItem<>(new MaterialIssueNotice(
                                sc.rmScId(), sc.scNumber(), item.rmItemId(), item.partName() + " hm",
                                hmIssued.signum() > 0, hmIssued, hmReq, null, item.materialIssued().lastIssuedAt()),
                                raw.data()));
                        result.add(new RmMappedItem<>(new MaterialIssueNotice(
                                sc.rmScId(), sc.scNumber(), item.rmItemId(), item.partName() + " lm",
                                lmIssued.signum() > 0, lmIssued, lmReq, null, item.materialIssued().lastIssuedAt()),
                                raw.data()));
                    } else {
                        boolean issuedFlag = totalIssued.signum() > 0;
                        result.add(new RmMappedItem<>(new MaterialIssueNotice(
                                sc.rmScId(), sc.scNumber(), item.rmItemId(), item.partName(),
                                issuedFlag, totalIssued, reqQty, null, item.materialIssued().lastIssuedAt()),
                                raw.data()));
                    }
                }
            }
            cursor = parsed.envelope().hasMore() ? parsed.envelope().nextCursor() : null;
        } while (cursor != null && !cursor.isBlank() && ++pageGuard < 50);
        return IntegrationResult.available(result);
    }

    IntegrationResult<List<RmVendorDto>> fetchVendorsV1() {
        if (properties.contract() != RmContractVersion.V1) {
            return IntegrationResult.disabled();
        }
        return fetchVendorsWithKeyDirect();
    }

    IntegrationResult<List<RmVendorDto>> fetchVendorsWithKeyDirect() {
        if (properties.integrationKey() == null || properties.integrationKey().isBlank()) {
            return IntegrationResult.failed("RM_INTEGRATION_KEY is not configured");
        }
        List<RmVendorDto> result = new ArrayList<>();
        String cursor = null;
        int pageGuard = 0;
        do {
            String path = cursor == null
                    ? "/api/integration/vendors"
                    : "/api/integration/vendors?cursor=" + URLEncoder.encode(cursor, StandardCharsets.UTF_8);
            IntegrationResult<JsonNode> raw = getJsonWithKeyDirect(path);
            if (!raw.isAvailable()) {
                return IntegrationResult.failed(sanitizeMessage(raw.message()));
            }
            RmVendorDcV1Mapper.PageOutcome<RmVendorDto> page = RmVendorDcV1Mapper.parseVendorsPage(raw.data());
            result.addAll(page.items());
            cursor = page.hasMore() ? page.nextCursor() : null;
        } while (cursor != null && !cursor.isBlank() && ++pageGuard < 50);
        return IntegrationResult.available(List.copyOf(result));
    }

    RemoteCallResult<VendorDcRequestRemoteResponse> postVendorDcRequest(CreateVendorDcRequestPayload payload) {
        if (properties.integrationKey() == null || properties.integrationKey().isBlank()) {
            return RemoteCallResult.failed(null, "MISSING_API_KEY", "RM_INTEGRATION_KEY is not configured");
        }
        try {
            Map<String, Object> body = new java.util.LinkedHashMap<>();
            body.put("requestId", payload.requestId().toString());
            body.put("vendorId", payload.vendorId());
            if (payload.rmScId() != null && !payload.rmScId().isBlank()) {
                body.put("rmScId", payload.rmScId());
            }
            body.put("scNumber", payload.scNumber());
            if (payload.poNumber() != null && !payload.poNumber().isBlank()) {
                body.put("poNumber", payload.poNumber());
            }
            body.put("productName", payload.productName());
            body.put("operationName", payload.operationName());
            body.put("quantity", payload.quantity());
            body.put("verificationMode", payload.verificationMode());
            if (payload.qcMode() != null && !payload.qcMode().isBlank()) {
                body.put("qcMode", payload.qcMode());
            }
            if (payload.setHalf() != null && !payload.setHalf().isBlank()) {
                body.put("setHalf", payload.setHalf());
            }
            if (payload.notes() != null && !payload.notes().isBlank()) {
                body.put("notes", payload.notes());
            }

            RestClient.RequestBodySpec spec = restClient.post()
                    .uri("/api/integration/vendor-dc-requests")
                    .header("x-integration-key", properties.integrationKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON);
            String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
            if (correlationId != null && !correlationId.isBlank()) {
                spec = spec.header("X-Correlation-Id", correlationId);
            }
            JsonNode response = spec.body(body).retrieve().body(JsonNode.class);
            if (response == null) {
                return RemoteCallResult.failed(200, "EMPTY_RESPONSE", "RM returned empty response");
            }
            return RemoteCallResult.ok(mapVendorDcRequestResponse(response), 200);
        } catch (HttpClientErrorException ex) {
            return mapClientError(ex);
        } catch (Exception ex) {
            return RemoteCallResult.failed(null, "NETWORK_ERROR", sanitizeMessage(safeErrorMessage("RM POST vendor-dc-requests failed", ex)));
        }
    }

    RemoteCallResult<VendorDcRequestRemoteResponse> getVendorDcRequest(java.util.UUID requestId) {
        if (properties.integrationKey() == null || properties.integrationKey().isBlank()) {
            return RemoteCallResult.failed(null, "MISSING_API_KEY", "RM_INTEGRATION_KEY is not configured");
        }
        try {
            JsonNode response = executeGetWithKey(
                    "/api/integration/vendor-dc-requests/" + requestId,
                    properties.integrationKey());
            if (response == null) {
                return RemoteCallResult.failed(200, "EMPTY_RESPONSE", "RM returned empty response");
            }
            return RemoteCallResult.ok(mapVendorDcRequestResponse(response), 200);
        } catch (HttpClientErrorException ex) {
            return mapClientError(ex);
        } catch (Exception ex) {
            return RemoteCallResult.failed(null, "NETWORK_ERROR", sanitizeMessage(safeErrorMessage("RM GET vendor-dc-request failed", ex)));
        }
    }

    RemoteCallResult<VendorDcRequestRemoteResponse> cancelVendorDcRequest(java.util.UUID requestId) {
        if (properties.integrationKey() == null || properties.integrationKey().isBlank()) {
            return RemoteCallResult.failed(null, "MISSING_API_KEY", "RM_INTEGRATION_KEY is not configured");
        }
        try {
            RestClient.RequestBodySpec spec = restClient.post()
                    .uri("/api/integration/vendor-dc-requests/" + requestId + "/cancel")
                    .header("x-integration-key", properties.integrationKey())
                    .accept(MediaType.APPLICATION_JSON);
            String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
            if (correlationId != null && !correlationId.isBlank()) {
                spec = spec.header("X-Correlation-Id", correlationId);
            }
            JsonNode response = spec.retrieve().body(JsonNode.class);
            if (response == null) {
                return RemoteCallResult.failed(200, "EMPTY_RESPONSE", "RM returned empty response");
            }
            return RemoteCallResult.ok(mapVendorDcRequestResponse(response), 200);
        } catch (HttpClientErrorException ex) {
            return mapClientError(ex);
        } catch (Exception ex) {
            return RemoteCallResult.failed(null, "NETWORK_ERROR", sanitizeMessage(safeErrorMessage("RM POST cancel vendor-dc-request failed", ex)));
        }
    }

    RemoteCallResult<VendorDcRequestRemoteResponse> postLinkDcItem(java.util.UUID requestId, String dcItemId) {
        if (properties.integrationKey() == null || properties.integrationKey().isBlank()) {
            return RemoteCallResult.failed(null, "MISSING_API_KEY", "RM_INTEGRATION_KEY is not configured");
        }
        try {
            RestClient.RequestBodySpec spec = restClient.post()
                    .uri("/api/integration/vendor-dc-requests/" + requestId + "/link-dc-item")
                    .header("x-integration-key", properties.integrationKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON);
            String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
            if (correlationId != null && !correlationId.isBlank()) {
                spec = spec.header("X-Correlation-Id", correlationId);
            }
            JsonNode response = spec.body(Map.of("dcItemId", dcItemId)).retrieve().body(JsonNode.class);
            if (response == null) {
                return RemoteCallResult.failed(200, "EMPTY_RESPONSE", "RM returned empty response");
            }
            return RemoteCallResult.ok(mapVendorDcRequestResponse(response), 200);
        } catch (HttpClientErrorException ex) {
            return mapClientError(ex);
        } catch (Exception ex) {
            return RemoteCallResult.failed(null, "NETWORK_ERROR", sanitizeMessage(safeErrorMessage("RM POST link-dc-item failed", ex)));
        }
    }

    RemoteCallResult<VendorQcVerdictRemoteResponse> postVendorQcVerdict(VendorQcVerdictPayload payload) {
        if (properties.integrationKey() == null || properties.integrationKey().isBlank()) {
            return RemoteCallResult.failed(null, "MISSING_API_KEY", "RM_INTEGRATION_KEY is not configured");
        }
        try {
            Map<String, Object> body = new java.util.LinkedHashMap<>();
            body.put("verdictId", payload.verdictId().toString());
            if (payload.dcItemId() != null && !payload.dcItemId().isBlank()) {
                body.put("dcItemId", payload.dcItemId());
            }
            if (payload.action() != null && !payload.action().isBlank()) {
                body.put("action", payload.action());
            }
            if (payload.quantity() != null && payload.quantity() > 0) {
                body.put("quantity", payload.quantity());
            }
            if (payload.rmVendorId() != null && !payload.rmVendorId().isBlank()) {
                body.put("rmVendorId", payload.rmVendorId());
            }
            body.put("passedQty", payload.passedQty());
            body.put("rejectedQty", payload.rejectedQty());
            if (payload.remarks() != null && !payload.remarks().isBlank()) {
                body.put("remarks", payload.remarks());
            }
            if (payload.qcMode() != null && !payload.qcMode().isBlank()) {
                body.put("qcMode", payload.qcMode());
            }
            if (payload.isFinal() != null) {
                body.put("isFinal", payload.isFinal());
            }
            if (payload.reworkRef() != null) {
                body.put("reworkRef", payload.reworkRef().toString());
            }
            if (payload.parentReworkRef() != null) {
                body.put("parentReworkRef", payload.parentReworkRef().toString());
            }

            RestClient.RequestBodySpec spec = restClient.post()
                    .uri("/api/integration/vendor-dc-requests/" + payload.requestId() + "/qc-verdict")
                    .header("x-integration-key", properties.integrationKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON);
            String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
            if (correlationId != null && !correlationId.isBlank()) {
                spec = spec.header("X-Correlation-Id", correlationId);
            }
            JsonNode response = spec.body(body).retrieve().body(JsonNode.class);
            if (response == null) {
                return RemoteCallResult.failed(200, "EMPTY_RESPONSE", "RM returned empty response");
            }
            String rawReqId = textOrNull(response, "requestId");
            String rawVerdictId = textOrNull(response, "verdictId");
            return RemoteCallResult.ok(
                    new VendorQcVerdictRemoteResponse(
                            rawVerdictId != null ? java.util.UUID.fromString(rawVerdictId) : payload.verdictId(),
                            rawReqId != null ? java.util.UUID.fromString(rawReqId) : payload.requestId(),
                            decimalOrNull(response, "qcPassedQty"),
                            decimalOrNull(response, "qcRejectedQty"),
                            decimalOrNull(response, "qcPendingQty"),
                            textOrNull(response, "dcStatus")),
                    200);
        } catch (HttpClientErrorException ex) {
            return mapClientError(ex);
        } catch (Exception ex) {
            return RemoteCallResult.failed(null, "NETWORK_ERROR", sanitizeMessage(safeErrorMessage("RM POST qc-verdict failed", ex)));
        }
    }

    private IntegrationResult<JsonNode> getJsonWithKeyDirect(String path) {
        int maxAttempts = Math.max(1, properties.retryAttempts() + 1);
        String lastError = "RM request failed";
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                JsonNode body = executeGetWithKey(path, properties.integrationKey());
                return IntegrationResult.available(body);
            } catch (HttpClientErrorException ex) {
                lastError = "RM returned HTTP " + ex.getStatusCode().value() + " for GET " + path;
                log.warn("RM GET {} failed with client error: {}", path, lastError);
                return IntegrationResult.failed(lastError);
            } catch (RestClientException ex) {
                lastError = sanitizeMessage(safeErrorMessage("RM GET " + path + " failed", ex));
                if (attempt < maxAttempts) {
                    backoffSleeper.accept(computeBackoffMs(attempt));
                }
            } catch (Exception ex) {
                lastError = sanitizeMessage(safeErrorMessage("RM GET " + path + " failed", ex));
                return IntegrationResult.failed(lastError);
            }
        }
        return IntegrationResult.failed(lastError);
    }

    private <T> RemoteCallResult<T> mapClientError(HttpClientErrorException ex) {
        int status = ex.getStatusCode().value();
        String code = null;
        String message = "RM returned HTTP " + status;
        try {
            String rawBody = ex.getResponseBodyAsString();
            if (rawBody != null && !rawBody.isBlank()) {
                JsonNode node = objectMapper.readTree(rawBody);
                if (node.hasNonNull("code")) {
                    code = node.get("code").asString();
                }
                if (node.hasNonNull("message")) {
                    JsonNode msgNode = node.get("message");
                    message = msgNode.isArray() ? msgNode.toString() : msgNode.asString();
                }
            }
        } catch (Exception ignored) {
            // Keep default message; never treat unparseable 404 as REQUEST_NOT_FOUND
        }
        message = sanitizeMessage(message);
        if (status == 404 && "REQUEST_NOT_FOUND".equals(code)) {
            return RemoteCallResult.notFoundRequest(status, message);
        }
        if (status == 404 && "FEATURE_DISABLED".equals(code)) {
            return RemoteCallResult.featureDisabled(status, message);
        }
        if (status == 409) {
            return RemoteCallResult.conflict(status, code != null ? code : "CONFLICT", message);
        }
        return RemoteCallResult.failed(status, code != null ? code : ("HTTP_" + status), message);
    }

    private static VendorDcRequestRemoteResponse mapVendorDcRequestResponse(JsonNode node) {
        String rawReqId = textOrNull(node, "requestId");
        java.util.UUID reqId = rawReqId != null ? java.util.UUID.fromString(rawReqId) : null;
        BigDecimal qty = node.hasNonNull("quantity") ? node.get("quantity").decimalValue() : null;
        return new VendorDcRequestRemoteResponse(
                reqId,
                textOrNull(node, "status"),
                textOrNull(node, "verificationMode"),
                textOrNull(node, "vendorId"),
                textOrNull(node, "vendorName"),
                textOrNull(node, "rmScId"),
                textOrNull(node, "scNumber"),
                textOrNull(node, "poNumber"),
                textOrNull(node, "productName"),
                textOrNull(node, "operationName"),
                qty,
                textOrNull(node, "notes"),
                textOrNull(node, "dcId"),
                textOrNull(node, "dcNumber"),
                textOrNull(node, "dcItemId"),
                textOrNull(node, "dcStatus"),
                textOrNull(node, "createdAt"),
                textOrNull(node, "dcRaisedAt"),
                textOrNull(node, "cancelledAt"),
                decimalOrNull(node, "totalReturnedQty"),
                decimalOrNull(node, "qcPendingQty"),
                decimalOrNull(node, "qcPassedQty"),
                decimalOrNull(node, "qcRejectedQty"),
                decimalOrNull(node, "actualReceivedQty"),
                textOrNull(node, "qcMode"),
                booleanOrNull(node, "dcLineClosed"),
                parseRmVerdictRecord(node),
                parseReworkCycles(node),
                decimalOrNull(node, "pendingQty"),
                parseDcLines(node));
    }

    private static List<RemoteDcLine> parseDcLines(JsonNode node) {
        if (node == null || !node.hasNonNull("dcLines") || !node.get("dcLines").isArray()) {
            return null;
        }
        List<RemoteDcLine> list = new ArrayList<>();
        for (JsonNode l : node.get("dcLines")) {
            if (l == null || !l.isObject()) {
                continue;
            }
            list.add(new RemoteDcLine(
                    textOrNull(l, "dcId"),
                    textOrNull(l, "dcNumber"),
                    textOrNull(l, "dcItemId"),
                    textOrNull(l, "vendorId"),
                    textOrNull(l, "vendorName"),
                    decimalOrNull(l, "quantity"),
                    textOrNull(l, "dcStatus"),
                    decimalOrNull(l, "returnedQty"),
                    decimalOrNull(l, "qcPendingQty"),
                    decimalOrNull(l, "qcPassedQty"),
                    decimalOrNull(l, "qcRejectedQty"),
                    textOrNull(l, "setHalf"),
                    booleanOrNull(l, "dcLineClosed"),
                    decimalOrNull(l, "actualReceivedQty"),
                    booleanOrNull(l, "adminClosed"),
                    decimalOrNull(l, "adminClosedQty"),
                    textOrNull(l, "adminClosedAt"),
                    textOrNull(l, "adminClosedBy"),
                    textOrNull(l, "adminCloseReason")));
        }
        return list;
    }

    private static Boolean booleanOrNull(JsonNode node, String field) {
        if (node == null || !node.hasNonNull(field)) {
            return null;
        }
        JsonNode child = node.get(field);
        return child.isBoolean() ? child.asBoolean() : null;
    }

    private static RmVerdictRecord parseRmVerdictRecord(JsonNode node) {
        if (node == null || !node.hasNonNull("rmVerdictRecord") || !node.get("rmVerdictRecord").isObject()) {
            return null;
        }
        JsonNode r = node.get("rmVerdictRecord");
        return new RmVerdictRecord(
                decimalOrNull(r, "passedQty"),
                decimalOrNull(r, "rejectedQty"),
                textOrNull(r, "remarks"),
                textOrNull(r, "recordedAt"));
    }

    private static List<RmReworkCycleRemote> parseReworkCycles(JsonNode node) {
        if (node == null || !node.hasNonNull("reworkCycles") || !node.get("reworkCycles").isArray()) {
            return null;
        }
        List<RmReworkCycleRemote> list = new ArrayList<>();
        for (JsonNode c : node.get("reworkCycles")) {
            if (c == null || !c.isObject()) {
                continue;
            }
            list.add(new RmReworkCycleRemote(
                    textOrNull(c, "reworkRef"),
                    textOrNull(c, "parentReworkRef"),
                    textOrNull(c, "rmReworkItemId"),
                    textOrNull(c, "status"),
                    decimalOrNull(c, "quantity"),
                    textOrNull(c, "reworkDcId"),
                    textOrNull(c, "reworkDcNumber"),
                    textOrNull(c, "reworkVendorId"),
                    textOrNull(c, "reworkVendorName"),
                    textOrNull(c, "dispatchedAt"),
                    decimalOrNull(c, "totalReturnedQty"),
                    decimalOrNull(c, "qcPendingQty"),
                    decimalOrNull(c, "qcPassedQty"),
                    decimalOrNull(c, "qcRejectedQty")));
        }
        return list;
    }

    private static BigDecimal decimalOrNull(JsonNode node, String field) {
        if (node == null || !node.hasNonNull(field)) {
            return null;
        }
        JsonNode child = node.get(field);
        if (child.isNumber()) {
            return child.decimalValue();
        }
        try {
            String text = child.asString();
            return (text == null || text.isBlank()) ? null : new BigDecimal(text.trim());
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String textOrNull(JsonNode node, String field) {
        if (node == null || !node.hasNonNull(field)) {
            return null;
        }
        String val = node.get(field).asString();
        return (val == null || val.isBlank()) ? null : val;
    }

    IntegrationResult<List<RmDcDto>> fetchType1DcsV1() {
        if (properties.contract() != RmContractVersion.V1) {
            return IntegrationResult.disabled();
        }
        return fetchType1DcsWithKeyDirect();
    }

    IntegrationResult<List<RmDcDto>> fetchType1DcsWithKeyDirect() {
        if (properties.integrationKey() == null || properties.integrationKey().isBlank()) {
            return IntegrationResult.failed("RM_INTEGRATION_KEY is not configured");
        }
        List<RmDcDto> result = new ArrayList<>();
        String cursor = null;
        int pageGuard = 0;
        do {
            String path = cursor == null
                    ? "/api/integration/dcs"
                    : "/api/integration/dcs?cursor=" + URLEncoder.encode(cursor, StandardCharsets.UTF_8);
            IntegrationResult<JsonNode> raw = getJsonWithKeyDirect(path);
            if (!raw.isAvailable()) {
                return IntegrationResult.failed(sanitizeMessage(raw.message()));
            }
            RmVendorDcV1Mapper.PageOutcome<RmDcDto> page = RmVendorDcV1Mapper.parseType1DcsPage(raw.data());
            result.addAll(page.items());
            cursor = page.hasMore() ? page.nextCursor() : null;
        } while (cursor != null && !cursor.isBlank() && ++pageGuard < 50);
        return IntegrationResult.available(List.copyOf(result));
    }

    IntegrationResult<List<RmMappedItem<VendorReturnNotice>>> fetchVendorReturns() {
        IntegrationResult<JsonNode> raw = getJsonWithRetry("/api/delivery-challans?type=PRODUCTION_PROCESS_OUTWARD");
        if (!raw.isAvailable()) {
            return IntegrationResult.failed(raw.message());
        }
        List<RmMappedItem<VendorReturnNotice>> mapped = RmPayloadMapper.mapVendorReturns(
                raw.data(),
                dcId -> {
                    IntegrationResult<JsonNode> detail = getJsonWithRetry("/api/delivery-challans/" + dcId);
                    return detail.optionalData();
                });
        return IntegrationResult.available(mapped);
    }

    IntegrationResult<List<RmMappedItem<EcrReplacementIssueNotice>>> fetchEcrIssues() {
        IntegrationResult<JsonNode> raw = getJsonWithRetry("/api/ecr-issues");
        if (!raw.isAvailable()) {
            return IntegrationResult.failed(raw.message());
        }
        return IntegrationResult.available(RmPayloadMapper.mapEcrIssues(raw.data()));
    }

    private IntegrationResult<JsonNode> getJsonWithRetry(String path) {
        boolean useIntegrationKey = properties.contract() == RmContractVersion.V1;
        if (useIntegrationKey && (properties.integrationKey() == null || properties.integrationKey().isBlank())) {
            return IntegrationResult.failed("RM_INTEGRATION_KEY is not configured for V1 mode");
        }
        int maxAttempts = Math.max(1, properties.retryAttempts() + 1);
        boolean refreshedOn401 = false;
        String lastError = "RM request failed";

        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                JsonNode body;
                if (useIntegrationKey) {
                    body = executeGetWithKey(path, properties.integrationKey());
                } else {
                    String token = getValidToken(false);
                    body = executeGet(path, token);
                }
                return IntegrationResult.available(body);
            } catch (HttpClientErrorException ex) {
                HttpStatusCode status = ex.getStatusCode();
                if (!useIntegrationKey && status.value() == 401 && !refreshedOn401) {
                    refreshedOn401 = true;
                    log.warn("RM returned 401 on GET {}; performing single re-login and retry", path);
                    invalidateToken();
                    try {
                        String freshToken = getValidToken(true);
                        JsonNode body = executeGet(path, freshToken);
                        return IntegrationResult.available(body);
                    } catch (Exception retryEx) {
                lastError = sanitizeMessage(safeErrorMessage("RM authentication/retry failed", retryEx));
                        log.warn("RM GET {} failed after 401 re-login: {}", path, lastError);
                        return IntegrationResult.failed(lastError);
                    }
                }
                lastError = "RM returned HTTP " + status.value() + " for GET " + path;
                log.warn("RM GET {} failed with non-retryable client error: {}", path, lastError);
                return IntegrationResult.failed(lastError);
            } catch (RestClientException ex) {
                lastError = sanitizeMessage(safeErrorMessage("RM GET " + path + " failed", ex));
                if (attempt < maxAttempts) {
                    long delayMs = computeBackoffMs(attempt);
                    log.warn("RM GET {} attempt {}/{} failed ({}); retrying in {} ms",
                            path, attempt, maxAttempts, lastError, delayMs);
                    backoffSleeper.accept(delayMs);
                } else {
                    log.error("RM GET {} exhausted {} attempts: {}", path, maxAttempts, lastError);
                }
            } catch (Exception ex) {
                lastError = sanitizeMessage(safeErrorMessage("RM GET " + path + " failed", ex));
                log.error("RM GET {} failed unexpectedly: {}", path, lastError);
                return IntegrationResult.failed(lastError);
            }
        }
        return IntegrationResult.failed(lastError);
    }

    private JsonNode executeGetWithKey(String path, String integrationKey) {
        RestClient.RequestHeadersSpec<?> spec = restClient.get()
                .uri(path)
                .header("x-integration-key", integrationKey)
                .accept(MediaType.APPLICATION_JSON);

        String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
        if (correlationId != null && !correlationId.isBlank()) {
            spec = spec.header("X-Correlation-Id", correlationId);
        }

        return spec.retrieve().body(JsonNode.class);
    }

    private JsonNode executeGet(String path, String accessToken) {
        RestClient.RequestHeadersSpec<?> spec = restClient.get()
                .uri(path)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                .accept(MediaType.APPLICATION_JSON);

        String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
        if (correlationId != null && !correlationId.isBlank()) {
            spec = spec.header("X-Correlation-Id", correlationId);
        }

        return spec.retrieve().body(JsonNode.class);
    }

    private String getValidToken(boolean forceRefresh) {
        CachedToken current = cachedToken;
        Instant now = clock.instant();
        if (!forceRefresh && current != null && current.expiresAt().isAfter(now.plus(TOKEN_SAFETY_MARGIN))) {
            return current.accessToken();
        }
        synchronized (tokenLock) {
            current = cachedToken;
            now = clock.instant();
            if (!forceRefresh && current != null && current.expiresAt().isAfter(now.plus(TOKEN_SAFETY_MARGIN))) {
                return current.accessToken();
            }
            CachedToken fresh = performLogin();
            cachedToken = fresh;
            return fresh.accessToken();
        }
    }

    private void invalidateToken() {
        cachedToken = null;
    }

    private CachedToken performLogin() {
        RestClient.RequestBodySpec spec = restClient.post()
                .uri("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON);

        String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
        if (correlationId != null && !correlationId.isBlank()) {
            spec = spec.header("X-Correlation-Id", correlationId);
        }

        JsonNode response = spec
                .body(Map.of(
                        "email", properties.serviceAccountUsername(),
                        "password", properties.serviceAccountPassword()))
                .retrieve()
                .body(JsonNode.class);

        if (response == null || !response.hasNonNull("accessToken")) {
            throw new IllegalStateException("RM login response missing accessToken");
        }
        String token = response.get("accessToken").asString();
        if (token == null || token.isBlank()) {
            throw new IllegalStateException("RM login response contained blank accessToken");
        }
        Instant expiresAt = extractJwtExpiry(token).orElse(clock.instant().plus(DEFAULT_TOKEN_TTL));
        return new CachedToken(token, expiresAt);
    }

    private Optional<Instant> extractJwtExpiry(String jwt) {
        try {
            String[] parts = jwt.split("\\.");
            if (parts.length < 2) {
                return Optional.empty();
            }
            byte[] decoded = Base64.getUrlDecoder().decode(parts[1]);
            JsonNode payload = objectMapper.readTree(new String(decoded, StandardCharsets.UTF_8));
            if (payload.hasNonNull("exp")) {
                return Optional.of(Instant.ofEpochSecond(payload.get("exp").asLong()));
            }
            return Optional.empty();
        } catch (Exception ex) {
            return Optional.empty();
        }
    }

    private long computeBackoffMs(int attempt) {
        long baseMs = properties.retryBackoff().toMillis();
        long multiplier = 1L << Math.min(attempt - 1, 10);
        return Math.multiplyExact(baseMs, multiplier);
    }

    private static String normalizeBaseUrl(String baseUrl) {
        if (baseUrl == null) {
            return "";
        }
        String trimmed = baseUrl.trim();
        return trimmed.endsWith("/") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
    }

    private String sanitizeMessage(String message) {
        if (message == null || message.isBlank()) {
            return "RM request failed";
        }
        String key = properties.integrationKey();
        if (key != null && !key.isBlank() && message.contains(key)) {
            return message.replace(key, "[REDACTED]");
        }
        return message;
    }

    private static String safeErrorMessage(String prefix, Exception ex) {
        String msg = ex.getMessage();
        if (msg == null || msg.isBlank()) {
            return prefix + " (" + ex.getClass().getSimpleName() + ")";
        }
        return prefix + ": " + msg;
    }

    private static void sleepQuietly(long millis) {
        if (millis <= 0) {
            return;
        }
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private record CachedToken(String accessToken, Instant expiresAt) {
    }
}
