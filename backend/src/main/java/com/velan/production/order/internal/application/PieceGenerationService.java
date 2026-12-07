package com.velan.production.order.internal.application;

import com.velan.production.order.internal.domain.PieceGenerationPlanner;
import com.velan.production.order.internal.domain.SizeCardHeader;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.MasterDataErrors;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Generates pieces and initial PENDING piece_operations inside the caller's transaction.
 * Caller must already hold sc_products -> sc_headers locks in ascending product id order.
 */
@Service
public class PieceGenerationService {

    public record PieceGenerationResult(
            int pieceCount,
            int operationCount,
            List<PieceGenerationPlanner.ProductCount> productCounts) {
    }

    private final OrderRepository repository;
    private final AuditService auditService;

    public PieceGenerationService(OrderRepository repository, AuditService auditService) {
        this.repository = repository;
        this.auditService = auditService;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public PieceGenerationResult generateForSizeCard(UUID scId, UUID actorId, Instant now) {
        if (repository.hasPiecesForSizeCard(scId)) {
            throw MasterDataErrors.businessRule(
                    "Pieces have already been generated for Size Card " + scId);
        }

        SizeCardHeader sc = repository.findSizeCardById(scId)
                .orElseThrow(() -> MasterDataErrors.notFound("SizeCard", scId));

        List<OrderRepository.GenerationProductRow> products = repository.findProductsForGeneration(scId);
        List<OrderRepository.GenerationStepRow> allSteps = repository.findFrozenStepsForGeneration(scId);

        Map<UUID, List<PieceGenerationPlanner.FrozenStepInput>> stepsByProduct = new LinkedHashMap<>();
        for (OrderRepository.GenerationStepRow step : allSteps) {
            stepsByProduct.computeIfAbsent(step.scProductId(), k -> new ArrayList<>())
                    .add(new PieceGenerationPlanner.FrozenStepInput(
                            step.snapshotStepId(),
                            step.stepOrder(),
                            step.nodeType()));
        }

        List<PieceGenerationPlanner.ProductInput> inputs = new ArrayList<>(products.size());
        for (OrderRepository.GenerationProductRow product : products) {
            inputs.add(new PieceGenerationPlanner.ProductInput(
                    product.scProductId(),
                    product.productName(),
                    product.quantity(),
                    stepsByProduct.getOrDefault(product.scProductId(), List.of())));
        }

        PieceGenerationPlanner.GenerationPlan plan =
                PieceGenerationPlanner.plan(scId, sc.scNumber(), inputs, now);

        repository.insertPiecesBatch(plan.pieces());
        repository.insertPieceOperationsBatch(plan.pieceOperations());

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("scNumber", sc.scNumber());
        summary.put("pieceCount", plan.pieces().size());
        summary.put("operationCount", plan.pieceOperations().size());
        summary.put("productCount", plan.productCounts().size());

        AuditEvent event = AuditEvent.of(
                AuditAction.CREATE,
                "size_card_pieces",
                scId.toString(),
                scId,
                null,
                summary,
                null);
        if (actorId != null) {
            auditService.record(event, actorId, null);
        } else {
            auditService.record(event);
        }

        return new PieceGenerationResult(
                plan.pieces().size(),
                plan.pieceOperations().size(),
                plan.productCounts());
    }
}
