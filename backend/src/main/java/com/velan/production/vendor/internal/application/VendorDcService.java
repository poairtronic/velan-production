package com.velan.production.vendor.internal.application;

import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.vendor.internal.domain.CreateDcCommand;
import com.velan.production.vendor.internal.domain.ShortCloseCommand;
import com.velan.production.vendor.internal.domain.VendorDcTracker;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class VendorDcService {

    private final boolean vendorDcLive;

    public VendorDcService(@Value("${app.integration.rm.vendor-dc-live:false}") boolean vendorDcLive) {
        this.vendorDcLive = vendorDcLive;
    }

    public boolean isVendorDcLive() {
        return vendorDcLive;
    }

    public VendorDcTracker create(CreateDcCommand command, String idempotencyKey, AuthenticatedUser actor) {
        throw new UnsupportedOperationException("VendorDcService.create will be implemented in Phase 34.3");
    }

    public VendorDcTracker shortClose(ShortCloseCommand command, String idempotencyKey, AuthenticatedUser actor) {
        throw new UnsupportedOperationException("VendorDcService.shortClose will be implemented in Phase 34.3");
    }
}
