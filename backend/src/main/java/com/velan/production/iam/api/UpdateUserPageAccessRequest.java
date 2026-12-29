package com.velan.production.iam.api;

import com.velan.production.shared.security.domain.PageAccessLevel;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

public record UpdateUserPageAccessRequest(
        @Valid
        List<PageAccessEntry> overrides,
        Boolean resetToDefaults,
        @Size(max = 255, message = "Reason must not exceed 255 characters")
        String reason) {

    public record PageAccessEntry(
            @NotBlank(message = "Page key is required")
            String pageKey,
            @NotNull(message = "Access level is required")
            PageAccessLevel level) {
    }
}
