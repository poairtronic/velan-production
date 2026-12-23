package com.velan.production.integration.api;

import java.util.Set;

/**
 * Published after RM material issue quantities are synced to {@code sc_products}
 * and {@code sc_product_material}, so the order module can auto-start eligible product lines.
 */
public record RmMaterialQuantitiesSyncedEvent(Set<String> affectedRmScIds) {
}
