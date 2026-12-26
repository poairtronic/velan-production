package com.velan.production.integration.api;

import com.velan.production.integration.api.RmVendorRequestDtos.CreateVendorDcRequestPayload;
import com.velan.production.integration.api.RmVendorRequestDtos.RemoteCallResult;
import com.velan.production.integration.api.RmVendorRequestDtos.VendorDcRequestRemoteResponse;
import java.util.List;
import java.util.UUID;

public interface RmVendorRequestPort {

    boolean isEnabled();

    IntegrationResult<List<RmVendorDto>> listVendors();

    UUID enqueueCreateRequest(CreateVendorDcRequestPayload payload, UUID scId, UUID markId);

    RemoteCallResult<VendorDcRequestRemoteResponse> createRequest(CreateVendorDcRequestPayload payload);

    RemoteCallResult<VendorDcRequestRemoteResponse> getRequest(UUID requestId);

    RemoteCallResult<VendorDcRequestRemoteResponse> cancelRequest(UUID requestId);
}
