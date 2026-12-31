package com.velan.production.integration.api;

import com.velan.production.integration.api.RmVendorRequestDtos.CreateVendorDcRequestPayload;
import com.velan.production.integration.api.RmVendorRequestDtos.RemoteCallResult;
import com.velan.production.integration.api.RmVendorRequestDtos.VendorDcRequestRemoteResponse;
import com.velan.production.integration.api.RmVendorRequestDtos.VendorQcVerdictPayload;
import com.velan.production.integration.api.RmVendorRequestDtos.VendorQcVerdictRemoteResponse;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RmVendorRequestPort {

    boolean isEnabled();

    IntegrationResult<List<RmVendorDto>> listVendors();

    default Optional<String> findReworkDcItemId(
            String reworkDcId, String reworkDcNumber, String scNumber, String productName) {
        return Optional.empty();
    }

    UUID enqueueCreateRequest(CreateVendorDcRequestPayload payload, UUID scId, UUID markId);

    RemoteCallResult<VendorDcRequestRemoteResponse> createRequest(CreateVendorDcRequestPayload payload);

    RemoteCallResult<VendorDcRequestRemoteResponse> getRequest(UUID requestId);

    RemoteCallResult<VendorDcRequestRemoteResponse> cancelRequest(UUID requestId);

    default RemoteCallResult<VendorDcRequestRemoteResponse> linkDcItem(UUID requestId, String dcItemId) {
        return RemoteCallResult.featureDisabled(null, "linkDcItem is not supported by this adapter");
    }

    boolean isReturnQcEnabled();

    default boolean isV2Enabled() {
        return false;
    }

    UUID enqueueQcVerdict(VendorQcVerdictPayload payload, UUID scId, UUID markId);

    RemoteCallResult<VendorQcVerdictRemoteResponse> sendQcVerdict(VendorQcVerdictPayload payload);
}
