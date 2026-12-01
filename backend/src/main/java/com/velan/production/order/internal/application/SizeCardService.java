package com.velan.production.order.internal.application;

import com.velan.production.order.api.CreateSizeCardRequest;
import com.velan.production.order.api.SizeCardDetailResponse;
import com.velan.production.order.api.SizeCardProductLineRequest;
import com.velan.production.order.api.SizeCardSummaryResponse;
import com.velan.production.order.internal.domain.IntakeConstraints;
import com.velan.production.order.internal.domain.IntakeSource;
import com.velan.production.order.internal.domain.PurchaseOrder;
import com.velan.production.order.internal.domain.PurchaseOrderStatus;
import com.velan.production.order.internal.domain.ScStatus;
import com.velan.production.order.internal.domain.SizeCardHeader;
import com.velan.production.order.internal.domain.SizeCardProduct;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditDiff;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.error.MasterDataErrors;
import com.velan.production.shared.persistence.MasterDataQuerySupport;
import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.shared.security.AuthenticatedUser;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SizeCardService {

    private static final Set<String> ALLOWED_SORT_FIELDS =
            Set.of("scNumber", "poNumber", "status", "source", "createdAt", "updatedAt");

    private final OrderRepository repository;
    private final OrderProductResolver productResolver;
    private final AuditService auditService;
    private final Clock clock;

    public SizeCardService(
            OrderRepository repository,
            OrderProductResolver productResolver,
            AuditService auditService,
            ObjectProvider<Clock> clockProvider) {
        this.repository = repository;
        this.productResolver = productResolver;
        this.auditService = auditService;
        this.clock = clockProvider.getIfAvailable(Clock::systemUTC);
    }

    @Transactional
    public SizeCardDetailResponse createManual(CreateSizeCardRequest request) {
        UUID poId = request.poId();
        PurchaseOrder po = repository.lockPurchaseOrderForUpdate(poId)
                .orElseThrow(() -> MasterDataErrors.notFound("PurchaseOrder", poId));
        if (po.status() != PurchaseOrderStatus.ACTIVE) {
            throw MasterDataErrors.businessRule("Cannot add a Size Card to a cancelled Purchase Order");
        }

        long activeCount = repository.countNonCancelledSizeCardsByPoId(poId);
        if (activeCount >= IntakeConstraints.MAX_SIZE_CARDS_PER_PO) {
            throw MasterDataErrors.businessRule(
                    "Purchase order has reached the maximum of "
                            + IntakeConstraints.MAX_SIZE_CARDS_PER_PO + " non-cancelled Size Cards");
        }

        String scNumber = request.scNumber().trim();
        if (repository.existsSizeCardByNumberNormalized(scNumber)) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Size Card number already exists: " + scNumber);
        }

        List<SizeCardProductLineRequest> lines = request.products() == null ? List.of() : request.products();
        if (lines.size() > IntakeConstraints.MAX_PRODUCTS_PER_SIZE_CARD) {
            throw MasterDataErrors.businessRule(
                    "Size Card cannot exceed " + IntakeConstraints.MAX_PRODUCTS_PER_SIZE_CARD + " products");
        }

        UUID actorId = currentUserId();
        Instant now = Instant.now(clock);
        SizeCardHeader sc = SizeCardHeader.createManual(UUID.randomUUID(), scNumber, poId, actorId, now);
        try {
            repository.insertSizeCard(sc);
        } catch (DuplicateKeyException ex) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Size Card number already exists: " + scNumber);
        }

        AuditDiff.DiffResult scDiff = AuditDiff.of(
                null,
                Map.of("scNumber", sc.scNumber(), "poId", poId.toString(), "status", sc.status().name()));
        auditService.record(AuditEvent.of(
                AuditAction.CREATE,
                "size_card",
                sc.id().toString(),
                sc.id(),
                scDiff.oldValue(),
                scDiff.newValue(),
                null));

        if (!lines.isEmpty()) {
            boolean confirmCreateNew = Boolean.TRUE.equals(request.confirmCreateNew());
            List<String> rawNames = lines.stream().map(SizeCardProductLineRequest::productName).toList();
            List<UUID> productIds = productResolver.resolveAllForBatch(rawNames, confirmCreateNew, sc.id(), now);
            for (int i = 0; i < lines.size(); i++) {
                SizeCardProductLineRequest line = lines.get(i);
                UUID productId = productIds.get(i);
                SizeCardProduct item = new SizeCardProduct(
                        UUID.randomUUID(),
                        sc.id(),
                        productId,
                        line.quantity(),
                        0L,
                        now,
                        now);
                repository.insertSizeCardProduct(item);

                AuditDiff.DiffResult itemDiff = AuditDiff.of(
                        null,
                        Map.of("productId", productId.toString(), "quantity", item.quantity()));
                auditService.record(AuditEvent.of(
                        AuditAction.CREATE,
                        "size_card_product",
                        item.id().toString(),
                        sc.id(),
                        itemDiff.oldValue(),
                        itemDiff.newValue(),
                        null));
            }
        }

        return repository.findSizeCardDetail(sc.id())
                .orElseThrow(() -> MasterDataErrors.notFound("SizeCard", sc.id()));
    }

    @Transactional(readOnly = true)
    public PageQuery.PageResult<SizeCardSummaryResponse> list(
            Integer page, Integer size, String sort, ScStatus status, UUID poId, IntakeSource source, String q) {
        PageQuery pq = MasterDataQuerySupport.buildPageQuery(page, size, sort, ALLOWED_SORT_FIELDS);
        return repository.listSizeCards(pq, status, poId, source, q);
    }

    @Transactional(readOnly = true)
    public SizeCardDetailResponse getDetail(UUID scId) {
        return repository.findSizeCardDetail(scId)
                .orElseThrow(() -> MasterDataErrors.notFound("SizeCard", scId));
    }

    private static UUID currentUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof AuthenticatedUser user) {
            return user.userId();
        }
        return AuditService.SYSTEM_ACTOR_ID;
    }
}
