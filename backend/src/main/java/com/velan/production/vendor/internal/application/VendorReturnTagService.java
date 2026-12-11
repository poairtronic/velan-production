package com.velan.production.vendor.internal.application;

import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.vendor.internal.domain.InwardCommand;
import com.velan.production.vendor.internal.domain.VendorDcTracker;
import org.springframework.stereotype.Service;

@Service
public class VendorReturnTagService {

    public VendorDcTracker inwardAndTag(InwardCommand command, String idempotencyKey, AuthenticatedUser actor) {
        throw new UnsupportedOperationException("VendorReturnTagService.inwardAndTag will be implemented in Phase 34.3");
    }
}
