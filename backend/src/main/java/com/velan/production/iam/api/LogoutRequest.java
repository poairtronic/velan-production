package com.velan.production.iam.api;

import jakarta.validation.constraints.NotBlank;

public record LogoutRequest(
        @NotBlank(message = "Refresh token is required") String refreshToken,
        Boolean allSessions) {

    public boolean allSessionsOrFalse() {
        return Boolean.TRUE.equals(allSessions);
    }
}
