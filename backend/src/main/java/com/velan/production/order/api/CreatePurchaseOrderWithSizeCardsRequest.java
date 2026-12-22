package com.velan.production.order.api;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.util.List;

public record CreatePurchaseOrderWithSizeCardsRequest(
        @NotBlank(message = "poNumber is required")
        @Size(max = 64, message = "poNumber must be at most 64 characters")
        String poNumber,
        @NotEmpty(message = "At least one Size Card is required")
        List<@Valid SizeCardItem> sizeCards) {

    public record SizeCardItem(
            @NotBlank(message = "scNumber is required")
            @Size(max = 64, message = "scNumber must be at most 64 characters")
            String scNumber,
            @Size(max = 16, message = "At most 16 products allowed per Size Card")
            List<@Valid SizeCardProductLineRequest> products,
            Boolean confirmCreateNew) {
    }
}
