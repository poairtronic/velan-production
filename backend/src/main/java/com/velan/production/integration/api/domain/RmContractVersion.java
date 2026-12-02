package com.velan.production.integration.api.domain;

/**
 * Selects which RM SC payload contract the connector expects ({@code LEGACY} = {@code /api/sc}, {@code V1} = {@code /api/integration/sc}).
 */
public enum RmContractVersion {
    LEGACY,
    V1
}
