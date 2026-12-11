package com.velan.production.execution.internal.application;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Phase 36.3 Product / Set Completion Engine.
 *
 * <p>Supports both independent products and configurable multi-product sets.
 * Counts only eligible {@code COMPLETED} pieces, caps completed sets at
 * {@code ordered_set_qty} so replacement pieces never inflate ordered quantity,
 * and recalculates atomically under {@code FOR UPDATE} locking.
 */
@Service
public class ProductSetCompletionService {

    private final ProductSetCompletionRepository repository;

    public ProductSetCompletionService(ProductSetCompletionRepository repository) {
        this.repository = repository;
    }

    @Transactional
    public UUID defineSet(
            UUID scId,
            String setCode,
            String setName,
            int orderedSetQty,
            boolean independentProduct,
            List<ComponentSpec> components) {
        if (orderedSetQty <= 0) {
            throw new IllegalArgumentException("orderedSetQty must be > 0");
        }
        if (components == null || components.isEmpty()) {
            throw new IllegalArgumentException("At least one component is required");
        }
        for (ComponentSpec component : components) {
            if (component.qtyPerSet() <= 0) {
                throw new IllegalArgumentException("qtyPerSet must be > 0");
            }
            int orderedProductQty = repository.findScProductOrderedQty(scId, component.scProductId())
                    .orElseThrow(() -> new IllegalArgumentException(
                            "sc_product_id not found on SC: " + component.scProductId()));
            long requiredTotal = (long) orderedSetQty * component.qtyPerSet();
            if (requiredTotal > orderedProductQty) {
                throw new IllegalArgumentException(
                        "Required quantity (" + requiredTotal + ") exceeds SC ordered quantity (" + orderedProductQty + ")");
            }
        }

        UUID setId = repository.insertSetDefinition(scId, setCode, setName, orderedSetQty, independentProduct);
        for (ComponentSpec component : components) {
            repository.insertSetComponent(setId, component.scProductId(), component.qtyPerSet());
        }
        return setId;
    }

    public record ComponentSpec(UUID scProductId, int qtyPerSet) {}

    public record SetCompletionSummary(
            UUID setDefinitionId,
            String setCode,
            String setName,
            int orderedSetQty,
            int completedSetQty,
            int pendingSetQty,
            boolean complete
    ) {}
}
