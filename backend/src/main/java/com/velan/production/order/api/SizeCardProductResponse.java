package com.velan.production.order.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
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
        StageCounts stageCounts,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        BigDecimal totalIssuedQty,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        BigDecimal requestedQty,
        boolean isStock,
        long releasedCount) {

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
            boolean designConfirmed,
            StageCounts stageCounts,
            BigDecimal totalIssuedQty,
            BigDecimal requestedQty,
            boolean isStock) {
        this(id, scId, productId, productName, quantity, version, selectedTemplate, createdAt, updatedAt, pairedProduct, designConfirmed, stageCounts, totalIssuedQty, requestedQty, isStock, 0L);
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
            boolean designConfirmed,
            StageCounts stageCounts,
            BigDecimal totalIssuedQty,
            BigDecimal requestedQty) {
        this(id, scId, productId, productName, quantity, version, selectedTemplate, createdAt, updatedAt, pairedProduct, designConfirmed, stageCounts, totalIssuedQty, requestedQty, false);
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
            boolean designConfirmed,
            StageCounts stageCounts) {
        this(id, scId, productId, productName, quantity, version, selectedTemplate, createdAt, updatedAt, pairedProduct, designConfirmed, stageCounts, null, null);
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
