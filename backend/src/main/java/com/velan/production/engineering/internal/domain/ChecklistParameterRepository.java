package com.velan.production.engineering.internal.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ChecklistParameterRepository {

    List<ChecklistParameterRecord> findByChecklistId(UUID checklistId);

    Optional<ChecklistParameterRecord> findByChecklistIdAndParameterId(UUID checklistId, UUID parameterId);

    boolean existsByChecklistIdAndParameterId(UUID checklistId, UUID parameterId);

    boolean isParameterAlreadyEffectiveOnAnyOperationUsingChecklist(UUID checklistId, UUID parameterId);

    int maxPosition(UUID checklistId);

    ChecklistParameterRecord insert(UUID id, UUID checklistId, UUID parameterId, int position);

    void deleteAndCompact(UUID checklistId, UUID parameterId);

    void reorder(UUID checklistId, List<UUID> orderedParameterIds);
}
