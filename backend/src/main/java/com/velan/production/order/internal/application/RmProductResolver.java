package com.velan.production.order.internal.application;

import com.velan.production.order.internal.application.OrderRepository.ProductExtensionRow;
import com.velan.production.order.internal.application.RmIntakeValidator.ExpandedLine;
import com.velan.production.order.internal.application.RmIntakeValidator.ValidationFlag;
import com.velan.production.order.internal.domain.ProductNameNormalizer;
import com.velan.production.order.internal.domain.RmAttentionReasonCode;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditDiff;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;

/**
 * Extension-aware product resolver for automated RM Size Card intake (Po decision Q3).
 * Never alters manual {@link OrderProductResolver} behavior.
 * Auto-creates missing products with {@code is_extension} from the payload (audited as SYSTEM),
 * and returns attention flags for inactive matches, extension mismatches, or dynamic-value conflicts.
 */
@Component
public class RmProductResolver {

    private final OrderRepository repository;
    private final AuditService auditService;

    public RmProductResolver(OrderRepository repository, AuditService auditService) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.auditService = Objects.requireNonNull(auditService, "auditService must not be null");
    }

    public record PreflightCheckResult(
            Map<String, ProductExtensionRow> existingByNormalizedName,
            List<ValidationFlag> flags) {

        public boolean hasFlags() {
            return flags != null && !flags.isEmpty();
        }
    }

    /**
     * Batched read+lock check against existing {@code products} and {@code sc_product_dynamic_values}.
     * Mutates nothing so flagged SCs create zero rows.
     */
    public PreflightCheckResult checkExistingProducts(
            String rmScId,
            String scNumber,
            List<ExpandedLine> lines) {
        if (lines == null || lines.isEmpty()) {
            return new PreflightCheckResult(Map.of(), List.of());
        }
        Set<String> normalizedNames = new LinkedHashSet<>();
        for (ExpandedLine line : lines) {
            normalizedNames.add(line.normalizedName());
        }

        List<ProductExtensionRow> lockedRows = repository.lockProductsByNormalizedNamesForUpdate(normalizedNames);
        Map<String, ProductExtensionRow> existingByNorm = new LinkedHashMap<>(lockedRows.size());
        Set<UUID> extensionCandidateIds = new LinkedHashSet<>();
        for (ProductExtensionRow row : lockedRows) {
            existingByNorm.put(ProductNameNormalizer.normalize(row.name()), row);
        }

        for (ExpandedLine line : lines) {
            ProductExtensionRow existing = existingByNorm.get(line.normalizedName());
            if (existing != null && line.isExtension()) {
                extensionCandidateIds.add(existing.id());
            }
        }

        Set<UUID> productsWithDynamicValues = extensionCandidateIds.isEmpty()
                ? Set.of()
                : repository.findProductIdsWithDynamicValues(extensionCandidateIds);

        List<ValidationFlag> flags = new ArrayList<>();
        for (ExpandedLine line : lines) {
            ProductExtensionRow existing = existingByNorm.get(line.normalizedName());
            if (existing == null) {
                continue;
            }
            validateMatchedProduct(rmScId, scNumber, line, existing, productsWithDynamicValues, flags);
        }

        return new PreflightCheckResult(existingByNorm, List.copyOf(flags));
    }

    /**
     * Resolves all expanded lines to product UUIDs, auto-creating missing products with {@code is_extension}.
     * Throws {@link RmIntakeFlaggedException} if a concurrent product creation race hits an inactive/extension conflict.
     */
    public Map<String, UUID> resolveAndCreateMissing(
            String rmScId,
            String scNumber,
            UUID scId,
            List<ExpandedLine> lines,
            Map<String, ProductExtensionRow> precheckedExisting,
            Instant now) {
        Map<String, UUID> resolved = new LinkedHashMap<>();
        if (precheckedExisting != null) {
            for (Map.Entry<String, ProductExtensionRow> e : precheckedExisting.entrySet()) {
                resolved.put(e.getKey(), e.getValue().id());
            }
        }

        for (ExpandedLine line : lines) {
            if (resolved.containsKey(line.normalizedName())) {
                continue;
            }
            UUID productId = createProductOrHandleRace(rmScId, scNumber, scId, line, now);
            resolved.put(line.normalizedName(), productId);
        }
        return resolved;
    }

    private UUID createProductOrHandleRace(
            String rmScId,
            String scNumber,
            UUID scId,
            ExpandedLine line,
            Instant now) {
        UUID newId = UUID.randomUUID();
        try {
            repository.insertProductWithExtension(newId, line.productName(), line.isExtension(), now);
            AuditDiff.DiffResult diff = AuditDiff.of(
                    null,
                    Map.of(
                            "name", line.productName(),
                            "active", true,
                            "isExtension", line.isExtension(),
                            "source", "RM"));
            auditService.record(
                    AuditEvent.of(
                            AuditAction.CREATE,
                            "product",
                            newId.toString(),
                            scId,
                            diff.oldValue(),
                            diff.newValue(),
                            "Auto-created from RM SC intake"),
                    AuditService.SYSTEM_ACTOR_ID,
                    "SYSTEM");
            return newId;
        } catch (DuplicateKeyException raceEx) {
            ProductExtensionRow raced = repository.findProductWithExtensionByNormalizedName(line.normalizedName())
                    .orElseThrow(() -> raceEx);
            Set<UUID> dynamicIds = line.isExtension()
                    ? repository.findProductIdsWithDynamicValues(List.of(raced.id()))
                    : Set.of();
            List<ValidationFlag> raceFlags = new ArrayList<>();
            validateMatchedProduct(rmScId, scNumber, line, raced, dynamicIds, raceFlags);
            if (!raceFlags.isEmpty()) {
                throw new RmIntakeFlaggedException(raceFlags);
            }
            return raced.id();
        }
    }

    private static void validateMatchedProduct(
            String rmScId,
            String scNumber,
            ExpandedLine line,
            ProductExtensionRow existing,
            Set<UUID> productsWithDynamicValues,
            List<ValidationFlag> flags) {
        if (!existing.active()) {
            flags.add(new ValidationFlag(
                    RmAttentionReasonCode.INACTIVE_PRODUCT_MATCH,
                    rmScId,
                    line.rmItemId(),
                    scNumber,
                    "Matched product '" + existing.name() + "' is inactive"));
        }
        if (existing.isExtension() != line.isExtension()) {
            flags.add(new ValidationFlag(
                    RmAttentionReasonCode.EXTENSION_MISMATCH,
                    rmScId,
                    line.rmItemId(),
                    scNumber,
                    "Product '" + existing.name() + "' has isExtension=" + existing.isExtension()
                            + " but RM sent isExtension=" + line.isExtension()));
        } else if (line.isExtension() && productsWithDynamicValues.contains(existing.id())) {
            flags.add(new ValidationFlag(
                    RmAttentionReasonCode.EXTENSION_CONFLICT_WITH_DYNAMIC_VALUES,
                    rmScId,
                    line.rmItemId(),
                    scNumber,
                    "Product '" + existing.name() + "' has isExtension=true from RM but dynamic values already exist"));
        }
    }

    public static final class RmIntakeFlaggedException extends RuntimeException {
        private final List<ValidationFlag> flags;

        public RmIntakeFlaggedException(List<ValidationFlag> flags) {
            super("RM intake flagged");
            this.flags = flags == null ? List.of() : List.copyOf(flags);
        }

        public List<ValidationFlag> flags() {
            return flags;
        }
    }
}
