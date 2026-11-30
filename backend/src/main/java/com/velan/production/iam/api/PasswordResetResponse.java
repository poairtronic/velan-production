package com.velan.production.iam.api;

import java.util.UUID;

public record PasswordResetResponse(
        UUID userId,
        String temporaryPassword) {
}
