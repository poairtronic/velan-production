package com.velan.production.execution.api;

import java.util.UUID;

public record ProductUnpackedEvent(UUID scId, UUID scProductId) {}
