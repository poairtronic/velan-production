package com.velan.production.order.internal.application;

import com.velan.production.order.internal.domain.ProductNameNormalizer;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditDiff;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.error.MasterDataErrors;
import com.velan.production.shared.error.ValidationException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;

/**
 * Shared product resolution and on-the-fly creation helper for Size Card intake and editing.
 */
@Component
public class OrderProductResolver {

    private final OrderRepository repository;
    private final AuditService auditService;

    public OrderProductResolver(OrderRepository repository, AuditService auditService) {
        this.repository = repository;
        this.auditService = auditService;
    }

    List<UUID> resolveAllForBatch(List<String> rawNames, boolean confirmCreateNew, UUID scId, Instant now) {
        if (rawNames == null || rawNames.isEmpty()) {
            return List.of();
        }
        List<String> trimmedNames = new ArrayList<>(rawNames.size());
        Set<String> seenNormalized = new LinkedHashSet<>();
        for (String raw : rawNames) {
            String trimmed = raw == null ? "" : raw.trim();
            if (trimmed.isEmpty()) {
                throw new ValidationException("productName must not be blank");
            }
            String norm = ProductNameNormalizer.normalize(trimmed);
            if (!seenNormalized.add(norm)) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "Duplicate product on Size Card: " + trimmed);
            }
            trimmedNames.add(trimmed);
        }

        List<String> unmatchedNames = new ArrayList<>();
        Map<String, UUID> resolvedByNorm = new LinkedHashMap<>();

        for (String trimmed : trimmedNames) {
            String norm = ProductNameNormalizer.normalize(trimmed);
            Optional<OrderRepository.ProductRow> existing = repository.findProductByNormalizedName(norm);
            if (existing.isPresent()) {
                OrderRepository.ProductRow row = existing.get();
                if (!row.active()) {
                    throw new ConflictException(
                            ErrorCode.ERR_CONFLICT,
                            "Product is inactive and cannot be added: " + row.name());
                }
                resolvedByNorm.put(norm, row.id());
            } else {
                unmatchedNames.add(trimmed);
            }
        }

        if (!unmatchedNames.isEmpty() && !confirmCreateNew) {
            throw MasterDataErrors.businessRule(
                    "Create new product? Confirmation required (confirmCreateNew=true) for unmatched products: "
                            + String.join(", ", unmatchedNames));
        }

        List<UUID> result = new ArrayList<>(trimmedNames.size());
        for (String trimmed : trimmedNames) {
            String norm = ProductNameNormalizer.normalize(trimmed);
            UUID existingId = resolvedByNorm.get(norm);
            if (existingId != null) {
                result.add(existingId);
            } else {
                result.add(createNewProduct(trimmed, norm, scId, now));
            }
        }
        return result;
    }

    UUID resolveSingle(String rawName, boolean confirmCreateNew, UUID scId, Instant now) {
        return resolveAllForBatch(List.of(rawName), confirmCreateNew, scId, now).getFirst();
    }

    private UUID createNewProduct(String trimmedName, String norm, UUID scId, Instant now) {
        UUID newId = UUID.randomUUID();
        try {
            repository.insertProduct(newId, trimmedName, now);
        } catch (DuplicateKeyException ex) {
            // Concurrent creation race: re-read and validate active status
            OrderRepository.ProductRow existing = repository.findProductByNormalizedName(norm)
                    .orElseThrow(() -> ex);
            if (!existing.active()) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "Product is inactive and cannot be added: " + existing.name());
            }
            return existing.id();
        }

        AuditDiff.DiffResult diff = AuditDiff.of(null, Map.of("name", trimmedName, "active", true));
        auditService.record(AuditEvent.of(
                AuditAction.CREATE,
                "product",
                newId.toString(),
                scId,
                diff.oldValue(),
                diff.newValue(),
                null));
        return newId;
    }
}
