package com.velan.production.integration.internal.infrastructure;

import com.velan.production.integration.api.IntegrationResult;
import com.velan.production.integration.api.VendorReturnNotice;
import com.velan.production.integration.api.VendorReturnSource;
import java.time.Instant;
import java.util.List;

/**
 * Deterministic in-memory fake vendor DC return source for {@code app.integration.rm.mode=FAKE}.
 */
class FakeVendorReturnSource implements VendorReturnSource {

    @Override
    public IntegrationResult<List<VendorReturnNotice>> fetchSince(Instant since) {
        return IntegrationResult.available(FakeRmFixtures.VENDOR_RETURNS);
    }
}
