package com.velan.production.execution.internal.application;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ProductSetCompletionRepository {

    Optional<Integer> findScProductOrderedQty(UUID scId, UUID scProductId);

    UUID insertSetDefinition(UUID scId, String setCode, String setName, int orderedSetQty, boolean independentProduct);

    void insertSetComponent(UUID setDefinitionId, UUID scProductId, int qtyPerSet);

    List<SetDefinitionRow> findAndLockSetsByScId(UUID scId);

    List<SetComponentRow> findComponentsBySetId(UUID setDefinitionId);

    int countEligibleCompletedPieces(UUID scProductId);

    boolean updateCompletedSetQty(UUID setDefinitionId, int completedSetQty, long expectedVersion);

    record SetDefinitionRow(
            UUID id,
            UUID scId,
            String setCode,
            String setName,
            int orderedSetQty,
            int completedSetQty,
            boolean independentProduct,
            long version
    ) {}

    record SetComponentRow(UUID id, UUID setDefinitionId, UUID scProductId, int qtyPerSet) {}
}
