package com.velan.production.iam.api;

public record UserCreatedResponse(
        UserDetailResponse user,
        String temporaryPassword) {
}
