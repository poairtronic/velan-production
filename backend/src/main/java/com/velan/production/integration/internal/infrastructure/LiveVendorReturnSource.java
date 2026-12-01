package com.velan.production.integration.internal.infrastructure;

import com.velan.production.integration.api.IntegrationResult;
import com.velan.production.integration.api.VendorReturnNotice;
import com.velan.production.integration.api.VendorReturnSource;
import com.velan.production.integration.internal.domain.RmMappedItem;
import java.time.Instant;
import java.util.List;

/**
 * LIVE implementation of {@link VendorReturnSource} backed by {@link RmHttpClient}.
 */
class LiveVendorReturnSource implements VendorReturnSource {

    private final RmHttpClient client;

    LiveVendorReturnSource(RmHttpClient client) {
        this.client = client;
    }

    @Override
    public IntegrationResult<List<VendorReturnNotice>> fetchSince(Instant since) {
        IntegrationResult<List<RmMappedItem<VendorReturnNotice>>> res = client.fetchVendorReturns();
        if (!res.isAvailable()) {
            return IntegrationResult.failed(res.message());
        }
        return IntegrationResult.available(res.data().stream().map(item -> item.dto()).toList());
    }
}
