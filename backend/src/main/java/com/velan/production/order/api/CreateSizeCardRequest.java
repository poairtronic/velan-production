package com.velan.production.order.api;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

public record CreateSizeCardRequest(
        @NotBlank(message = "scNumber is required")
        @Size(max = 64, message = "scNumber must be at most 64 characters")
        String scNumber,
        @NotNull(message = "poId is required")
        UUID poId,
        @Size(max = 16, message = "At most 16 products allowed per Size Card")
        List<@Valid SizeCardProductLineRequest> products,
        Boolean confirmCreateNew) {
}
