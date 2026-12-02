package com.velan.production.integration.api;

import com.velan.production.integration.api.domain.RmTombstoneType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Frozen Contract V1 DTOs for {@code GET /api/integration/sc} ({@code docs/phase-18/18.1-rm-payload-contract.md}).
 */
public final class RmScContractDtos {

    private RmScContractDtos() {
    }

    public record RmScContractEnvelope(
            String contractVersion,
            Instant serverTime,
            boolean fullSnapshot,
            String nextCursor,
            boolean hasMore,
            List<RmScContractPayload> items,
            List<RmScContractTombstone> tombstones) {

        public RmScContractEnvelope {
            items = items == null ? List.of() : List.copyOf(items);
            tombstones = tombstones == null ? List.of() : List.copyOf(tombstones);
        }
    }

    public record RmScContractPayload(
            String rmScId,
            String scNumber,
            String poNumber,
            String rmPoId,
            String status,
            Long version,
            Instant createdAt,
            Instant updatedAt,
            String productName,
            String drawingNumber,
            BigDecimal targetQuantity,
            Integer revisionNumber,
            Instant submittedAt,
            RmScContractCustomer customer,
            List<RmScContractItem> rmItems) {

        public RmScContractPayload {
            rmItems = rmItems == null ? List.of() : List.copyOf(rmItems);
        }
    }

    public record RmScContractCustomer(
            String id,
            String code,
            String name) {
    }

    public record RmScContractItem(
            String rmItemId,
            String partNumber,
            String partName,
            String material,
            String grade,
            String size,
            String weightUnit,
            BigDecimal quantity,
            BigDecimal qtyPerUnit,
            Boolean isSet,
            boolean isExtension,
            RmScContractMaterialIssued materialIssued) {
    }

    public record RmScContractMaterialIssued(
            boolean issued,
            BigDecimal totalIssuedQty,
            Instant lastIssuedAt) {
    }

    public record RmScContractTombstone(
            RmTombstoneType tombstoneType,
            String rmScId,
            String scNumber,
            String poNumber,
            String rmItemId,
            String partName,
            Instant deletedAt,
            String reason) {

        public RmScContractTombstone {
            Objects.requireNonNull(tombstoneType, "tombstoneType must not be null");
            Objects.requireNonNull(deletedAt, "deletedAt must not be null");
        }
    }

    public record RmContractParseResult(
            RmScContractEnvelope envelope,
            List<RmMappingIssue> issues) {

        public RmContractParseResult {
            Objects.requireNonNull(envelope, "envelope must not be null");
            issues = issues == null ? List.of() : List.copyOf(issues);
        }
    }
}
