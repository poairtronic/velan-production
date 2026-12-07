package com.velan.production.order.internal.domain;

import com.velan.production.shared.error.MasterDataErrors;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * Pure in-memory planner for Phase 19 piece and piece-operation generation.
 * No Spring or database dependencies.
 */
public final class PieceGenerationPlanner {

    public record FrozenStepInput(
            UUID snapshotStepId,
            int stepOrder,
            String nodeType) {
    }

    public record ProductInput(
            UUID scProductId,
            String productName,
            int quantity,
            List<FrozenStepInput> steps) {
    }

    public record PieceInsert(
            UUID id,
            UUID scId,
            UUID scProductId,
            int serialNo,
            String serialNumber,
            String status,
            boolean isReplacement,
            long version,
            Instant createdAt,
            Instant updatedAt) {
    }

    public record PieceOperationInsert(
            UUID id,
            UUID scId,
            UUID pieceId,
            UUID snapshotStepId,
            int attemptNo,
            String status,
            long version) {
    }

    public record ProductCount(
            UUID scProductId,
            String productName,
            int pieceCount,
            int operationCount) {
    }

    public record GenerationPlan(
            List<PieceInsert> pieces,
            List<PieceOperationInsert> pieceOperations,
            List<ProductCount> productCounts) {
    }

    private PieceGenerationPlanner() {
    }

    public static GenerationPlan plan(
            UUID scId,
            String scNumber,
            List<ProductInput> products,
            Instant now) {
        if (scId == null) {
            throw MasterDataErrors.businessRule("scId must not be null");
        }
        if (scNumber == null || scNumber.trim().isEmpty()) {
            throw MasterDataErrors.businessRule("scNumber must not be blank");
        }
        if (products == null || products.isEmpty()) {
            throw MasterDataErrors.businessRule("Size Card must have at least 1 product for piece generation");
        }
        if (now == null) {
            throw MasterDataErrors.businessRule("Timestamp must not be null");
        }

        int expectedPieces = 0;
        int expectedOperations = 0;
        List<PieceInsert> pieces = new ArrayList<>();
        List<PieceOperationInsert> operations = new ArrayList<>();
        List<ProductCount> productCounts = new ArrayList<>(products.size());

        for (ProductInput product : products) {
            if (product == null || product.scProductId() == null) {
                throw MasterDataErrors.businessRule("Product entry must not be null");
            }
            int qty = product.quantity();
            if (qty < 1 || qty > IntakeConstraints.MAX_PRODUCT_QUANTITY) {
                throw MasterDataErrors.businessRule(
                        "Product quantity must be between 1 and " + IntakeConstraints.MAX_PRODUCT_QUANTITY
                                + " for product '" + product.productName() + "' (got " + qty + ")");
            }
            if (product.steps() == null || product.steps().isEmpty()) {
                throw MasterDataErrors.businessRule(
                        "Product '" + product.productName() + "' has no frozen OPERATION/QC steps");
            }

            List<FrozenStepInput> orderedSteps = product.steps().stream()
                    .sorted(Comparator.comparingInt(FrozenStepInput::stepOrder))
                    .toList();
            for (FrozenStepInput step : orderedSteps) {
                if (step.snapshotStepId() == null) {
                    throw MasterDataErrors.businessRule("Frozen step id must not be null");
                }
                if (!"OPERATION".equals(step.nodeType()) && !"QC".equals(step.nodeType())) {
                    throw MasterDataErrors.businessRule(
                            "Only OPERATION and QC steps map to piece_operations (got " + step.nodeType() + ")");
                }
            }

            expectedPieces += qty;
            int productOps = qty * orderedSteps.size();
            expectedOperations += productOps;

            for (int serialNo = 1; serialNo <= qty; serialNo++) {
                String serialLabel;
                try {
                    serialLabel = PieceSerialFormatter.format(scNumber, product.productName(), serialNo);
                } catch (IllegalArgumentException ex) {
                    throw MasterDataErrors.businessRule(ex.getMessage());
                }
                UUID pieceId = UUID.randomUUID();
                pieces.add(new PieceInsert(
                        pieceId,
                        scId,
                        product.scProductId(),
                        serialNo,
                        serialLabel,
                        PieceGenerationConstants.INITIAL_PIECE_STATUS,
                        false,
                        PieceGenerationConstants.INITIAL_VERSION,
                        now,
                        now));

                for (FrozenStepInput step : orderedSteps) {
                    operations.add(new PieceOperationInsert(
                            UUID.randomUUID(),
                            scId,
                            pieceId,
                            step.snapshotStepId(),
                            PieceGenerationConstants.INITIAL_ATTEMPT_NO,
                            PieceGenerationConstants.INITIAL_PIECE_OPERATION_STATUS,
                            PieceGenerationConstants.INITIAL_VERSION));
                }
            }

            productCounts.add(new ProductCount(
                    product.scProductId(),
                    product.productName(),
                    qty,
                    productOps));
        }

        if (pieces.size() != expectedPieces || operations.size() != expectedOperations) {
            throw MasterDataErrors.businessRule("Generated piece/operation counts did not match expected totals");
        }

        return new GenerationPlan(
                List.copyOf(pieces),
                List.copyOf(operations),
                List.copyOf(productCounts));
    }

    public static <T> List<List<T>> chunk(List<T> items, int chunkSize) {
        if (chunkSize < 1) {
            throw new IllegalArgumentException("chunkSize must be >= 1");
        }
        if (items == null || items.isEmpty()) {
            return List.of();
        }
        List<List<T>> chunks = new ArrayList<>((items.size() + chunkSize - 1) / chunkSize);
        for (int i = 0; i < items.size(); i += chunkSize) {
            chunks.add(items.subList(i, Math.min(i + chunkSize, items.size())));
        }
        return chunks;
    }
}
