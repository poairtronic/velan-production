package com.velan.production.order.internal.application;

import com.velan.production.engineering.api.ProductTemplateSnapshotService;
import com.velan.production.engineering.api.TemplateSelectionService;
import com.velan.production.order.api.ProductSnapshotStepResponse;
import com.velan.production.order.api.ProductTemplateSelectionResponse;
import com.velan.production.order.api.SelectProductTemplateRequest;
import com.velan.production.order.api.SizeCardProductResponse;
import com.velan.production.order.internal.domain.ScStatus;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditDiff;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.MasterDataErrors;
import com.velan.production.shared.security.AuthenticatedUser;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProductTemplateSelectionService {

    private final OrderRepository repository;
    private final TemplateSelectionService templateSelectionService;
    private final ProductTemplateSnapshotService snapshotService;
    private final AuditService auditService;
    private final Clock clock;

    public ProductTemplateSelectionService(
            OrderRepository repository,
            TemplateSelectionService templateSelectionService,
            ProductTemplateSnapshotService snapshotService,
            AuditService auditService,
            ObjectProvider<Clock> clockProvider) {
        this.repository = repository;
        this.templateSelectionService = templateSelectionService;
        this.snapshotService = snapshotService;
        this.auditService = auditService;
        this.clock = clockProvider.getIfAvailable(Clock::systemUTC);
    }

    @Transactional(readOnly = true)
    public List<TemplateSelectionService.SelectableTemplateSummary> listSelectableTemplates(UUID scId, UUID scProductId) {
        repository.findSizeCardProduct(scId, scProductId)
                .orElseThrow(() -> MasterDataErrors.notFound("SizeCardProduct", scProductId));
        return templateSelectionService.listSelectableTemplates();
    }

    @Transactional
    public ProductTemplateSelectionResponse selectTemplate(
            UUID scId, UUID scProductId, SelectProductTemplateRequest request) {
        // 1. Acquire sc_products row lock (same FOR UPDATE OF sp lock as Phase 15 TemplateApplyService)
        OrderRepository.LockedScProduct locked = repository.lockScProductForUpdate(scId, scProductId)
                .orElseThrow(() -> MasterDataErrors.notFound("SizeCardProduct", scProductId));

        // 2. Check SC status (DRAFT_INTAKE or ACTIVE only)
        if (locked.scStatus() != ScStatus.DRAFT_INTAKE && locked.scStatus() != ScStatus.ACTIVE) {
            throw MasterDataErrors.businessRule(
                    "Cannot select template when Size Card status is " + locked.scStatus());
        }

        // 2b. Block template change once design is confirmed/locked (Admin must reopen first)
        if (locked.designConfirmed()) {
            throw MasterDataErrors.businessRule(
                    "Design is already completed and locked. Ask an Admin to reopen before changing the template.");
        }

        // 3. Optimistic lock version check
        if (locked.version() != request.version()) {
            throw MasterDataErrors.staleVersion("SizeCardProduct", scProductId);
        }

        // 4. Block template change once pieces exist for THIS product or any operation has started
        if (repository.hasPiecesForProduct(scProductId)) {
            throw MasterDataErrors.businessRule(
                    "Cannot change template once pieces have been generated for this product");
        }
        if (repository.hasStartedOperationOnProduct(scProductId)) {
            throw MasterDataErrors.businessRule(
                    "Cannot change template after an operation has started on this product");
        }

        // 5. Validate startability and load frozen steps from Phase 15 service
        List<ProductTemplateSnapshotService.FrozenTemplateStep> frozenSteps =
                snapshotService.getStepsToFreezeForProduct(request.templateId());

        Optional<UUID> oldTemplateId = repository.findSelectedTemplateIdForProduct(scProductId);

        // 5b. Require explicit confirmation if imported dynamic values would be wiped
        List<OrderRepository.DeletedDynamicValueAuditRow> dynamicValuesToDelete =
                DynamicValueWipeAuditSupport.requireConfirmationIfDynamicValuesExist(
                        repository,
                        scId,
                        scProductId,
                        request.confirmOverwriteDynamicValues(),
                        "Switching template");

        // 6. Build DESIGN (step_order 1), RM (step_order 2), and OPERATION steps (3..M+2)
        List<OrderRepository.SnapshotStepInsert> inserts = new ArrayList<>(frozenSteps.size() + 2);
        inserts.add(new OrderRepository.SnapshotStepInsert(
                UUID.randomUUID(), 1, "DESIGN", null, null, null));
        inserts.add(new OrderRepository.SnapshotStepInsert(
                UUID.randomUUID(), 2, "RM", null, null, null));
        int nextOrder = 3;
        for (ProductTemplateSnapshotService.FrozenTemplateStep step : frozenSteps) {
            inserts.add(new OrderRepository.SnapshotStepInsert(
                    UUID.randomUUID(),
                    nextOrder++,
                    "OPERATION",
                    step.operationId(),
                    step.sourceTemplateId(),
                    step.sourceTemplateStepId()));
        }

        Instant now = Instant.now(clock);
        UUID actorId = currentUserId();
        repository.replaceProductTemplateSteps(scId, scProductId, inserts, actorId, now);
        repository.clearScProductDesignConfirmed(scId, scProductId, now);

        int bumped = repository.bumpScProductVersion(scId, scProductId, request.version(), now);
        if (bumped == 0) {
            throw MasterDataErrors.staleVersion("SizeCardProduct", scProductId);
        }

        Map<String, Object> oldState = new LinkedHashMap<>();
        oldState.put("productId", locked.productId().toString());
        oldState.put("productName", locked.productName());
        oldState.put("templateId", oldTemplateId.map(id -> id.toString()).orElse(null));

        Map<String, Object> newState = new LinkedHashMap<>();
        newState.put("productId", locked.productId().toString());
        newState.put("productName", locked.productName());
        newState.put("templateId", request.templateId().toString());

        AuditDiff.DiffResult diff = AuditDiff.of(oldState, newState);
        auditService.record(AuditEvent.of(
                AuditAction.UPDATE,
                "size_card_product_template",
                scProductId.toString(),
                scId,
                diff.oldValue(),
                diff.newValue(),
                null));

        DynamicValueWipeAuditSupport.recordDeletedValuesAudit(
                auditService,
                scId,
                scProductId,
                locked.productId(),
                locked.productName(),
                dynamicValuesToDelete,
                "Template switched with confirmOverwriteDynamicValues=true");

        SizeCardProductResponse updated = repository.findSizeCardProductResponse(scId, scProductId)
                .orElseThrow(() -> MasterDataErrors.notFound("SizeCardProduct", scProductId));
        List<ProductSnapshotStepResponse> steps = repository.findProductSnapshotSteps(scProductId);

        return new ProductTemplateSelectionResponse(
                updated.id(),
                updated.scId(),
                updated.productId(),
                updated.productName(),
                updated.quantity(),
                updated.version(),
                updated.selectedTemplate(),
                steps,
                updated.createdAt(),
                updated.updatedAt());
    }

    private static UUID currentUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof AuthenticatedUser user) {
            return user.userId();
        }
        return AuditService.SYSTEM_ACTOR_ID;
    }
}
