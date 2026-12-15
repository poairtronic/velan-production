package com.velan.production.reconciliation.internal.application;

import java.time.Instant;

public interface VendorDcAndEcrReconciliationQueryPort {
    VendorDcAndEcrReconciliationData loadSnapshot(Instant vendorDcCutoverAt, Instant now);
}
