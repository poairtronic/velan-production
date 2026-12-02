package com.velan.production.order.internal.domain;

/**
 * Post-baseline intake action for an incoming RM Size Card event.
 */
public enum PostBaselineAction {
    /** Already imported in Production (registry.importedScId != null or sc_headers.rm_sc_ref present). */
    ALREADY_IMPORTED_REGISTRY_ONLY,
    /** Registered during baseline (is_baseline = true) and not yet imported: never auto-created (Q8). */
    BASELINE_REGISTRY_ONLY,
    /** First seen post-baseline as SUBMITTED or STORES_PENDING: validate and auto-create PO + SC + products. */
    AUTO_CREATE,
    /** First seen post-baseline as PARTIALLY_ISSUED..CLOSED/ACTIVE: register as AVAILABLE_FOR_IMPORT with no attention card. */
    REGISTER_AVAILABLE_FOR_IMPORT,
    /** DRAFT or REJECTED when not imported: never auto-create, no attention card. */
    REGISTER_IGNORED_STATUS
}
