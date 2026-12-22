package com.velan.production.order.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.UUID;

public record SizeCardProductResponse(
        UUID id,
        UUID scId,
        UUID productId,
        String productName,
        int quantity,
        long version,
        SelectedTemplateSummary selectedTemplate,
        Instant createdAt,
        Instant updatedAt,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        SizeCardProductResponse pairedProduct,
        boolean designConfirmed,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        StageCounts stageCounts) {

    public record StageCounts(
            long awaitingMaterial,
            long inProduction,
            long waiting,
            long qc,
            long vendor,
            long completed) {
    }

    public SizeCardProductResponse(
            UUID id,
            UUID scId,
            UUID productId,
            String productName,
            int quantity,
            long version,
            SelectedTemplateSummary selectedTemplate,
            Instant createdAt,
            Instant updatedAt,
            SizeCardProductResponse pairedProduct,
            boolean designConfirmed) {
        this(id, scId, productId, productName, quantity, version, selectedTemplate, createdAt, updatedAt, pairedProduct, designConfirmed, null);
    }

    public SizeCardProductResponse(
            UUID id,
            UUID scId,
            UUID productId,
            String productName,
            int quantity,
            long version,
            SelectedTemplateSummary selectedTemplate,
            Instant createdAt,
            Instant updatedAt,
            SizeCardProductResponse pairedProduct) {
        this(id, scId, productId, productName, quantity, version, selectedTemplate, createdAt, updatedAt, pairedProduct, false);
    }

    public SizeCardProductResponse(
            UUID id,
            UUID scId,
            UUID productId,
            String productName,
            int quantity,
            long version,
            SelectedTemplateSummary selectedTemplate,
            Instant createdAt,
            Instant updatedAt) {
        this(id, scId, productId, productName, quantity, version, selectedTemplate, createdAt, updatedAt, null, false);
    }
}
