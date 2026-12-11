package com.velan.production.execution.api;

import java.util.UUID;

public record ProductPackedEvent(UUID scId, UUID scProductId) {}
