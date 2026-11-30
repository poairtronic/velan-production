package com.velan.production.engineering.internal.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ParameterOptionRepository {

    List<ParameterOptionRecord> findByParameterId(UUID parameterId);

    Optional<ParameterOptionRecord> findByIdAndParameterId(UUID optionId, UUID parameterId);

    boolean existsByParameterIdAndCodeIgnoreCase(UUID parameterId, String code);

    int maxPosition(UUID parameterId);

    ParameterOptionRecord insert(UUID id, UUID parameterId, String code, String label, int position);

    ParameterOptionRecord updateLabel(UUID optionId, UUID parameterId, String label);

    ParameterOptionRecord updateActive(UUID optionId, UUID parameterId, boolean active);

    void deactivateAllByParameterId(UUID parameterId);

    void reorder(UUID parameterId, List<UUID> orderedOptionIds);
}
