package com.velan.production.vendor.api.domain;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

public enum VendorDcStatus {
    NOT_RECEIVED,
    OPEN,
    PARTIAL,
    RECEIVED,
    SHORT_CLOSED,
    CANCELLED;

    public static final Set<VendorDcStatus> OPEN_STATES =
            Collections.unmodifiableSet(EnumSet.of(OPEN, NOT_RECEIVED, PARTIAL));

    public static String[] openStateNames() {
        return OPEN_STATES.stream().map(s -> s.name()).toArray(String[]::new);
    }
}
