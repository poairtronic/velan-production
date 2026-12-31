package com.velan.production.integration.internal.infrastructure;

import com.velan.production.integration.api.IntegrationResult;
import com.velan.production.integration.api.RmDcDto;
import com.velan.production.integration.api.RmDcLineDto;
import com.velan.production.integration.api.RmVendorDto;
import com.velan.production.integration.api.RmVendorRequestDtos.CreateVendorDcRequestPayload;
import com.velan.production.integration.api.RmVendorRequestDtos.RemoteCallResult;
import com.velan.production.integration.api.RmVendorRequestDtos.VendorDcRequestRemoteResponse;
import com.velan.production.integration.api.RmVendorRequestDtos.VendorQcVerdictPayload;
import com.velan.production.integration.api.RmVendorRequestDtos.VendorQcVerdictRemoteResponse;
import com.velan.production.integration.api.RmVendorRequestPort;
import com.velan.production.integration.internal.application.OutboxService;
import com.velan.production.integration.internal.domain.OutboxEventType;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@Component
class RmVendorRequestAdapter implements RmVendorRequestPort {

    private final boolean enabled;
    private final boolean returnQcEnabled;
    private final boolean v2Enabled;
    private final IntegrationProperties properties;
    private final OutboxService outboxService;
    private final RmHttpClient sharedClient;
    private final ObjectProvider<RestClient.Builder> restClientBuilderProvider;
    private final ObjectProvider<ObjectMapper> objectMapperProvider;
    private volatile RmHttpClient fallbackClient;

    RmVendorRequestAdapter(
            @Value("${app.integration.rm.vendor-request-enabled:false}") boolean enabled,
            @Value("${app.integration.rm.vendor-return-qc-enabled:false}") boolean returnQcEnabled,
            @Value("${app.integration.rm.vendor-dc-v2-enabled:false}") boolean v2Enabled,
            IntegrationProperties properties,
            OutboxService outboxService,
            ObjectProvider<RmHttpClient> sharedClientProvider,
            ObjectProvider<RestClient.Builder> restClientBuilderProvider,
            ObjectProvider<ObjectMapper> objectMapperProvider) {
        this.enabled = enabled;
        this.returnQcEnabled = returnQcEnabled;
        this.v2Enabled = v2Enabled;
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.outboxService = Objects.requireNonNull(outboxService, "outboxService must not be null");
        this.sharedClient = sharedClientProvider.getIfAvailable();
        this.restClientBuilderProvider = restClientBuilderProvider;
        this.objectMapperProvider = objectMapperProvider;
    }

    @Override
    public boolean isEnabled() {
        return enabled;
    }

    @Override
    public IntegrationResult<List<RmVendorDto>> listVendors() {
        if (!enabled) {
            return IntegrationResult.disabled();
        }
        RmHttpClient client = resolveClient();
        if (client == null) {
            return IntegrationResult.failed("RM_API_BASE_URL is not configured");
        }
        return client.fetchVendorsWithKeyDirect();
    }

    @Override
    public Optional<String> findReworkDcItemId(
            String reworkDcId, String reworkDcNumber, String scNumber, String productName) {
        if (!enabled || (reworkDcId == null && reworkDcNumber == null)) {
            return Optional.empty();
        }
        RmHttpClient client = resolveClient();
        if (client == null) {
            return Optional.empty();
        }
        IntegrationResult<List<RmDcDto>> dcsRes = client.fetchType1DcsWithKeyDirect();
        if (!dcsRes.isAvailable() || dcsRes.data() == null) {
            return Optional.empty();
        }
        RmDcDto matchedDc = dcsRes.data().stream()
                .filter(dc -> (reworkDcId != null && reworkDcId.equalsIgnoreCase(dc.id()))
                        || (reworkDcNumber != null && reworkDcNumber.equalsIgnoreCase(dc.dcNumber())))
                .findFirst()
                .orElse(null);
        if (matchedDc == null || matchedDc.items().isEmpty()) {
            return Optional.empty();
        }
        List<RmDcLineDto> scMatches = matchedDc.items().stream()
                .filter(it -> scNumber == null || scNumber.equalsIgnoreCase(it.scNumber()))
                .toList();
        List<RmDcLineDto> pool = scMatches.isEmpty() ? matchedDc.items() : scMatches;
        if (productName != null && !productName.isBlank() && pool.size() > 1) {
            for (RmDcLineDto it : pool) {
                if (productName.equalsIgnoreCase(it.productName())) {
                    return Optional.ofNullable(it.dcItemId() != null ? it.dcItemId() : it.lineId());
                }
            }
        }
        RmDcLineDto first = pool.getFirst();
        String itemId = first.dcItemId() != null && !first.dcItemId().isBlank() ? first.dcItemId() : first.lineId();
        return Optional.ofNullable(itemId);
    }

    @Override
    public UUID enqueueCreateRequest(CreateVendorDcRequestPayload payload, UUID scId, UUID markId) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("requestId", payload.requestId().toString());
        map.put("markId", markId.toString());
        map.put("vendorId", payload.vendorId());
        if (payload.rmScId() != null && !payload.rmScId().isBlank()) {
            map.put("rmScId", payload.rmScId());
        }
        map.put("scNumber", payload.scNumber());
        if (payload.poNumber() != null && !payload.poNumber().isBlank()) {
            map.put("poNumber", payload.poNumber());
        }
        map.put("productName", payload.productName());
        map.put("operationName", payload.operationName());
        map.put("quantity", payload.quantity());
        map.put("verificationMode", payload.verificationMode());
        if (v2Enabled && payload.qcMode() != null && !payload.qcMode().isBlank()) {
            map.put("qcMode", payload.qcMode());
        }
        if (payload.setHalf() != null && !payload.setHalf().isBlank()) {
            map.put("setHalf", payload.setHalf());
        }
        if (payload.notes() != null && !payload.notes().isBlank()) {
            map.put("notes", payload.notes());
        }
        return outboxService.enqueue(
                OutboxEventType.RM_VENDOR_DC_REQUEST_CREATE,
                "VENDOR_MARK",
                markId.toString(),
                scId,
                map);
    }

    @Override
    public RemoteCallResult<VendorDcRequestRemoteResponse> createRequest(CreateVendorDcRequestPayload payload) {
        if (!enabled) {
            return RemoteCallResult.featureDisabled(null, "VENDOR_REQUEST_ENABLED is false");
        }
        RmHttpClient client = resolveClient();
        if (client == null) {
            return RemoteCallResult.failed(null, "MISSING_BASE_URL", "RM_API_BASE_URL is not configured");
        }
        return client.postVendorDcRequest(payload);
    }

    @Override
    public RemoteCallResult<VendorDcRequestRemoteResponse> getRequest(UUID requestId) {
        if (!enabled) {
            return RemoteCallResult.featureDisabled(null, "VENDOR_REQUEST_ENABLED is false");
        }
        RmHttpClient client = resolveClient();
        if (client == null) {
            return RemoteCallResult.failed(null, "MISSING_BASE_URL", "RM_API_BASE_URL is not configured");
        }
        return client.getVendorDcRequest(requestId);
    }

    @Override
    public RemoteCallResult<VendorDcRequestRemoteResponse> cancelRequest(UUID requestId) {
        if (!enabled) {
            return RemoteCallResult.featureDisabled(null, "VENDOR_REQUEST_ENABLED is false");
        }
        RmHttpClient client = resolveClient();
        if (client == null) {
            return RemoteCallResult.failed(null, "MISSING_BASE_URL", "RM_API_BASE_URL is not configured");
        }
        return client.cancelVendorDcRequest(requestId);
    }

    @Override
    public RemoteCallResult<VendorDcRequestRemoteResponse> linkDcItem(UUID requestId, String dcItemId) {
        if (!enabled) {
            return RemoteCallResult.featureDisabled(null, "VENDOR_REQUEST_ENABLED is false");
        }
        RmHttpClient client = resolveClient();
        if (client == null) {
            return RemoteCallResult.failed(null, "MISSING_BASE_URL", "RM_API_BASE_URL is not configured");
        }
        return client.postLinkDcItem(requestId, dcItemId);
    }

    @Override
    public boolean isReturnQcEnabled() {
        return returnQcEnabled;
    }

    @Override
    public boolean isV2Enabled() {
        return v2Enabled;
    }

    @Override
    public UUID enqueueQcVerdict(VendorQcVerdictPayload payload, UUID scId, UUID markId) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("verdictId", payload.verdictId().toString());
        map.put("requestId", payload.requestId().toString());
        map.put("markId", markId.toString());
        if (payload.dcItemId() != null && !payload.dcItemId().isBlank()) {
            map.put("dcItemId", payload.dcItemId());
        }
        if (payload.action() != null && !payload.action().isBlank()) {
            map.put("action", payload.action());
        }
        if (payload.quantity() != null && payload.quantity() > 0) {
            map.put("quantity", payload.quantity());
        }
        if (payload.rmVendorId() != null && !payload.rmVendorId().isBlank()) {
            map.put("rmVendorId", payload.rmVendorId());
        }
        map.put("passedQty", payload.passedQty());
        map.put("rejectedQty", payload.rejectedQty());
        if (payload.remarks() != null && !payload.remarks().isBlank()) {
            map.put("remarks", payload.remarks());
        }
        if (v2Enabled) {
            if (payload.qcMode() != null && !payload.qcMode().isBlank()) {
                map.put("qcMode", payload.qcMode());
            }
            if (payload.isFinal() != null) {
                map.put("isFinal", payload.isFinal());
            }
            if (payload.reworkRef() != null) {
                map.put("reworkRef", payload.reworkRef().toString());
            }
            if (payload.parentReworkRef() != null) {
                map.put("parentReworkRef", payload.parentReworkRef().toString());
            }
        }
        return outboxService.enqueue(
                OutboxEventType.RM_VENDOR_QC_VERDICT,
                "VENDOR_MARK",
                markId.toString(),
                scId,
                map);
    }

    @Override
    public RemoteCallResult<VendorQcVerdictRemoteResponse> sendQcVerdict(VendorQcVerdictPayload payload) {
        if (!returnQcEnabled && !v2Enabled) {
            return RemoteCallResult.featureDisabled(null, "VENDOR_RETURN_QC_ENABLED and VENDOR_DC_V2_ENABLED are false");
        }
        RmHttpClient client = resolveClient();
        if (client == null) {
            return RemoteCallResult.failed(null, "MISSING_BASE_URL", "RM_API_BASE_URL is not configured");
        }
        return client.postVendorQcVerdict(payload);
    }

    private RmHttpClient resolveClient() {
        if (sharedClient != null) {
            return sharedClient;
        }
        String baseUrl = properties.rm().baseUrl();
        if (baseUrl == null || baseUrl.isBlank()) {
            return null;
        }
        RmHttpClient existing = fallbackClient;
        if (existing != null) {
            return existing;
        }
        synchronized (this) {
            if (fallbackClient == null) {
                RestClient.Builder builder = restClientBuilderProvider.getIfAvailable(RestClient::builder);
                ObjectMapper mapper = objectMapperProvider.getIfAvailable(() -> JsonMapper.builder().build());
                fallbackClient = new RmHttpClient(builder, properties.rm(), mapper);
            }
            return fallbackClient;
        }
    }
}
