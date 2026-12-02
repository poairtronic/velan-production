package com.velan.production.order.internal.application;

import com.velan.production.integration.api.RmScContractDtos.RmScContractItem;
import com.velan.production.integration.api.RmScContractDtos.RmScContractPayload;
import com.velan.production.integration.api.domain.RmScStatus;
import com.velan.production.order.internal.application.RmScDiff.DiffEntry;
import com.velan.production.order.internal.application.RmScDiff.DiffResult;
import com.velan.production.order.internal.application.RmScDiff.IncomingItem;
import com.velan.production.order.internal.application.RmScDiff.IncomingScState;
import com.velan.production.order.internal.application.RmScDiff.StoredItem;
import com.velan.production.order.internal.application.RmScDiff.StoredScState;
import com.velan.production.order.internal.domain.IntakeConstraints;
import com.velan.production.order.internal.domain.ProductNameNormalizer;
import com.velan.production.order.internal.domain.RmAttentionReasonCode;
import com.velan.production.order.internal.domain.RmDiffChangeType;
import com.velan.production.order.internal.domain.RmDiffClassification;
import com.velan.production.order.internal.domain.SetHalf;
import com.velan.production.order.internal.domain.SetProductOrigin;
import com.velan.production.shared.error.ApiException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Pure, stateless Phase 18.5 revision planner (zero DB access).
 * Evaluates stored Production SC state against an incoming RM payload using {@link RmScDiff}
 * and {@link SetProductSplitter}, enforcing Po's Q1–Q6 decisions.
 */
public final class RmRevisionPlanner {

    private static final int MAX_PRODUCT_NAME_LENGTH = 150;

    public record StoredScProductRow(
            UUID scProductId,
            UUID productId,
            String productName,
            int quantity,
            String rmItemId,
            SetHalf setHalf,
            boolean isExtension,
            boolean hasSelectedTemplate,
            boolean hasDynamicValues) {
    }

    public record StoredProductGroup(
            String rmItemId,
            String baseProductName,
            int totalQuantity,
            boolean isSet,
            boolean isExtension,
            boolean hasSelectedTemplate,
            boolean hasDynamicValues,
            List<StoredScProductRow> rows) {

        public boolean hasTemplateOrDynamicValues() {
            return hasSelectedTemplate || hasDynamicValues;
        }
    }

    public record ProductionScSnapshot(
            UUID scId,
            String rmScId,
            String scNumber,
            String poNumber,
            boolean productionStarted,
            int totalScProductRows,
            List<StoredProductGroup> rmGroups,
            Set<String> manualProductNormalizedNames) {

        public ProductionScSnapshot {
            rmGroups = rmGroups == null ? List.of() : List.copyOf(rmGroups);
            manualProductNormalizedNames = manualProductNormalizedNames == null
                    ? Set.of()
                    : Set.copyOf(manualProductNormalizedNames);
        }
    }

    public record ProductMasterInfo(
            UUID productId,
            String name,
            boolean active,
            boolean isExtension,
            boolean hasDynamicValues) {
    }

    public sealed interface AppliedChange permits
            ApplyRelink,
            ApplyQuantityUpdate,
            ApplyNewItem,
            ApplyAutoConvertToSet {
    }

    public record ApplyRelink(
            StoredProductGroup storedGroup,
            String newRmItemId) implements AppliedChange {
    }

    public record ApplyQuantityUpdate(
            StoredProductGroup storedGroup,
            String effectiveRmItemId,
            int oldTotalQuantity,
            int newTotalQuantity) implements AppliedChange {
    }

    public record ApplyNewItem(
            String rmItemId,
            String partName,
            boolean isSet,
            boolean isExtension,
            List<RmIntakeValidator.ExpandedLine> expandedLines) implements AppliedChange {
    }

    public record ApplyAutoConvertToSet(
            StoredProductGroup storedGroup,
            String effectiveRmItemId,
            int oldQuantity,
            int newTotalQuantity,
            List<RmIntakeValidator.ExpandedLine> splitLines) implements AppliedChange {
    }

    public record FlaggedChange(
            RmAttentionReasonCode reasonCode,
            String rmItemId,
            String scNumber,
            String changeType,
            String detail,
            Map<String, Object> diffMetadata) {
    }

    public record ApplyPlan(
            boolean headerOnly,
            boolean postStartProposal,
            List<AppliedChange> appliedChanges,
            List<FlaggedChange> flaggedChanges) {

        public ApplyPlan {
            appliedChanges = appliedChanges == null ? List.of() : List.copyOf(appliedChanges);
            flaggedChanges = flaggedChanges == null ? List.of() : List.copyOf(flaggedChanges);
        }

        public boolean hasApplied() {
            return !appliedChanges.isEmpty();
        }

        public boolean hasFlagged() {
            return !flaggedChanges.isEmpty();
        }
    }

    private RmRevisionPlanner() {
    }

    /**
     * Groups raw {@code sc_products} rows into RM item groups (plain 1-row or set 2-row HM/LM pairs)
     * plus manual row normalized names.
     */
    public static ProductionScSnapshot buildSnapshot(
            UUID scId,
            String rmScId,
            String scNumber,
            String poNumber,
            boolean productionStarted,
            List<StoredScProductRow> allRows) {
        Map<String, List<StoredScProductRow>> byRmItemId = new LinkedHashMap<>();
        Set<String> manualNormNames = new LinkedHashSet<>();

        for (StoredScProductRow row : allRows) {
            if (row.rmItemId() == null || row.rmItemId().isBlank()) {
                manualNormNames.add(ProductNameNormalizer.normalize(row.productName()));
            } else {
                byRmItemId.computeIfAbsent(row.rmItemId(), k -> new ArrayList<>()).add(row);
            }
        }

        List<StoredProductGroup> groups = new ArrayList<>(byRmItemId.size());
        for (Map.Entry<String, List<StoredScProductRow>> e : byRmItemId.entrySet()) {
            List<StoredScProductRow> rows = e.getValue();
            boolean isSet = rows.size() > 1 || rows.stream().anyMatch(r -> r.setHalf() != null);
            int totalQty = rows.stream().mapToInt(StoredScProductRow::quantity).sum();
            String baseName = deriveBaseProductName(rows, isSet);
            boolean isExt = rows.stream().anyMatch(StoredScProductRow::isExtension);
            boolean hasTpl = rows.stream().anyMatch(StoredScProductRow::hasSelectedTemplate);
            boolean hasDyn = rows.stream().anyMatch(StoredScProductRow::hasDynamicValues);
            groups.add(new StoredProductGroup(
                    e.getKey(), baseName, totalQty, isSet, isExt, hasTpl, hasDyn, List.copyOf(rows)));
        }

        return new ProductionScSnapshot(
                scId, rmScId, scNumber, poNumber, productionStarted, allRows.size(), groups, manualNormNames);
    }

    public static ApplyPlan plan(
            ProductionScSnapshot stored,
            RmScContractPayload incoming,
            Map<String, ProductMasterInfo> productMasterByNorm,
            RmScDiff rmScDiff,
            SetProductSplitter splitter) {
        Objects.requireNonNull(stored, "stored must not be null");
        Objects.requireNonNull(incoming, "incoming must not be null");
        Map<String, ProductMasterInfo> products = productMasterByNorm == null ? Map.of() : productMasterByNorm;

        // 1. Q1 line 8: SC/PO identity change is never applied
        if (!sameNormalized(stored.scNumber(), incoming.scNumber())
                || !sameNormalized(stored.poNumber(), incoming.poNumber())) {
            FlaggedChange flag = new FlaggedChange(
                    RmAttentionReasonCode.RM_SC_IDENTITY_CHANGED,
                    null,
                    incoming.scNumber(),
                    "IDENTITY_CHANGED",
                    "RM scNumber/poNumber changed for imported SC (stored: "
                            + stored.scNumber() + " / " + stored.poNumber()
                            + ", incoming: " + incoming.scNumber() + " / " + incoming.poNumber() + ")",
                    Map.of(
                            "storedScNumber", stored.scNumber(),
                            "storedPoNumber", stored.poNumber(),
                            "incomingScNumber", incoming.scNumber(),
                            "incomingPoNumber", incoming.poNumber()));
            return new ApplyPlan(false, false, List.of(), List.of(flag));
        }

        // 2. Q6: Imported SC returning to DRAFT or REJECTED -> flag RM_SC_REJECTED, change nothing
        RmScStatus rmStatus = RmScStatus.parseOrNull(incoming.status());
        if (rmStatus == RmScStatus.DRAFT || rmStatus == RmScStatus.REJECTED) {
            FlaggedChange flag = new FlaggedChange(
                    RmAttentionReasonCode.RM_SC_REJECTED,
                    null,
                    stored.scNumber(),
                    RmDiffChangeType.HEADER_REJECTED_IN_RM.name(),
                    "Imported SC transitioned to RM status " + rmStatus.name() + "; Production unchanged",
                    Map.of("rmStatus", rmStatus.name()));
            return new ApplyPlan(false, false, List.of(), List.of(flag));
        }

        // 3. Post-start strict proposal (Q4): never mutate sc_headers/sc_products except rm_status/rm_content_hash
        if (stored.productionStarted()) {
            return planPostStart(stored, incoming, rmStatus, products, rmScDiff);
        }

        // 4. Pre-start planning (Q1 + Q2 partial apply)
        return planPreStart(stored, incoming, products, splitter);
    }

    private static ApplyPlan planPostStart(
            ProductionScSnapshot stored,
            RmScContractPayload incoming,
            RmScStatus rmStatus,
            Map<String, ProductMasterInfo> products,
            RmScDiff rmScDiff) {
        List<StoredItem> storedItems = stored.rmGroups().stream()
                .map(g -> new StoredItem(
                        g.rmItemId(),
                        g.baseProductName(),
                        g.totalQuantity(),
                        g.isSet(),
                        g.isExtension(),
                        g.hasSelectedTemplate(),
                        g.hasDynamicValues()))
                .toList();
        Map<String, StoredProductGroup> storedById = new LinkedHashMap<>();
        Map<String, StoredProductGroup> storedByNorm = new LinkedHashMap<>();
        for (StoredProductGroup g : stored.rmGroups()) {
            storedById.put(g.rmItemId(), g);
            storedByNorm.put(ProductNameNormalizer.normalize(g.baseProductName()), g);
        }

        List<IncomingItem> incomingItems = new ArrayList<>();
        List<FlaggedChange> flags = new ArrayList<>();
        for (RmScContractItem item : incoming.rmItems()) {
            if (item == null || item.rmItemId() == null || item.partName() == null) {
                continue;
            }
            StoredProductGroup direct = storedById.get(item.rmItemId());
            if (direct == null) {
                direct = storedByNorm.get(ProductNameNormalizer.normalize(item.partName()));
            }
            boolean effectiveIsSet = item.isSet() != null
                    ? item.isSet()
                    : (direct != null && direct.isSet());
            Integer exactIntQty = parseExactPositiveInt(item.quantity());
            if (exactIntQty == null) {
                flags.add(new FlaggedChange(
                        RmAttentionReasonCode.POST_START_REVISION_PROPOSAL,
                        item.rmItemId(),
                        stored.scNumber(),
                        "POST_START_INVALID_QTY",
                        "Post-start RM item '" + item.partName() + "' has invalid quantity: " + item.quantity(),
                        Map.of("partName", item.partName(), "quantity", String.valueOf(item.quantity()))));
                continue;
            }
            ProductMasterInfo master = products.get(ProductNameNormalizer.normalize(item.partName()));
            incomingItems.add(new IncomingItem(
                    item.rmItemId(),
                    item.partName().trim(),
                    exactIntQty,
                    effectiveIsSet,
                    item.isExtension(),
                    master != null && master.hasDynamicValues()));
        }

        DiffResult diff = rmScDiff.diff(
                new StoredScState(stored.rmScId(), stored.scNumber(), true, storedItems),
                new IncomingScState(stored.rmScId(), stored.scNumber(), rmStatus, incomingItems));

        if (!diff.hasChanges() && flags.isEmpty()) {
            return new ApplyPlan(true, false, List.of(), List.of());
        }

        for (DiffEntry entry : diff.entries()) {
            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("changeType", entry.changeType().name());
            if (entry.oldProductName() != null) meta.put("oldProductName", entry.oldProductName());
            if (entry.newProductName() != null) meta.put("newProductName", entry.newProductName());
            if (entry.oldQuantity() != null) meta.put("oldQuantity", entry.oldQuantity());
            if (entry.newQuantity() != null) meta.put("newQuantity", entry.newQuantity());
            if (entry.oldRmItemId() != null) meta.put("oldRmItemId", entry.oldRmItemId());
            if (entry.newRmItemId() != null) meta.put("newRmItemId", entry.newRmItemId());

            String itemRef = entry.newRmItemId() != null ? entry.newRmItemId() : entry.oldRmItemId();
            flags.add(new FlaggedChange(
                    RmAttentionReasonCode.POST_START_REVISION_PROPOSAL,
                    itemRef,
                    stored.scNumber(),
                    entry.changeType().name(),
                    entry.detail(),
                    meta));
        }

        return new ApplyPlan(false, true, List.of(), flags);
    }

    private static ApplyPlan planPreStart(
            ProductionScSnapshot stored,
            RmScContractPayload incoming,
            Map<String, ProductMasterInfo> products,
            SetProductSplitter splitter) {
        Map<String, StoredProductGroup> storedById = new LinkedHashMap<>();
        for (StoredProductGroup g : stored.rmGroups()) {
            storedById.put(g.rmItemId(), g);
        }
        Map<String, RmScContractItem> incomingById = new LinkedHashMap<>();
        for (RmScContractItem item : incoming.rmItems()) {
            if (item != null && item.rmItemId() != null) {
                incomingById.put(item.rmItemId(), item);
            }
        }

        Set<String> matchedStoredIds = new LinkedHashSet<>();
        Set<String> matchedIncomingIds = new LinkedHashSet<>();
        List<MatchedPair> matchedPairs = new ArrayList<>();

        // 1. Direct rm_item_id matches
        for (StoredProductGroup st : stored.rmGroups()) {
            RmScContractItem inc = incomingById.get(st.rmItemId());
            if (inc != null) {
                matchedStoredIds.add(st.rmItemId());
                matchedIncomingIds.add(inc.rmItemId());
                matchedPairs.add(new MatchedPair(st, inc, false));
            }
        }

        // 2. Q1 line 5: re-link (disappeared rm_item_id + new rm_item_id with same normalized name & set state)
        Map<String, List<StoredProductGroup>> unmatchedStoredByNorm = new LinkedHashMap<>();
        for (StoredProductGroup st : stored.rmGroups()) {
            if (!matchedStoredIds.contains(st.rmItemId())) {
                unmatchedStoredByNorm
                        .computeIfAbsent(ProductNameNormalizer.normalize(st.baseProductName()), k -> new ArrayList<>())
                        .add(st);
            }
        }
        for (RmScContractItem inc : incoming.rmItems()) {
            if (inc == null || inc.rmItemId() == null || inc.partName() == null
                    || matchedIncomingIds.contains(inc.rmItemId())) {
                continue;
            }
            String norm = ProductNameNormalizer.normalize(inc.partName());
            List<StoredProductGroup> candidates = unmatchedStoredByNorm.get(norm);
            if (candidates != null && !candidates.isEmpty()) {
                StoredProductGroup candidate = candidates.getFirst();
                boolean setCompatible = inc.isSet() == null || candidate.isSet() == inc.isSet();
                if (setCompatible) {
                    candidates.removeFirst();
                    matchedStoredIds.add(candidate.rmItemId());
                    matchedIncomingIds.add(inc.rmItemId());
                    matchedPairs.add(new MatchedPair(candidate, inc, true));
                }
            }
        }

        List<StoredProductGroup> unmatchedStored = new ArrayList<>();
        for (StoredProductGroup st : stored.rmGroups()) {
            if (!matchedStoredIds.contains(st.rmItemId())) {
                unmatchedStored.add(st);
            }
        }
        List<RmScContractItem> unmatchedIncoming = new ArrayList<>();
        for (RmScContractItem inc : incoming.rmItems()) {
            if (inc != null && inc.rmItemId() != null && !matchedIncomingIds.contains(inc.rmItemId())) {
                unmatchedIncoming.add(inc);
            }
        }

        List<AppliedChange> applied = new ArrayList<>();
        List<FlaggedChange> flagged = new ArrayList<>();

        // Track active normalized names and product row count for cap + duplicate checks
        Set<String> occupiedNormNames = new LinkedHashSet<>(stored.manualProductNormalizedNames());
        for (StoredProductGroup st : stored.rmGroups()) {
            for (StoredScProductRow row : st.rows()) {
                occupiedNormNames.add(ProductNameNormalizer.normalize(row.productName()));
            }
        }
        int projectedRowCount = stored.totalScProductRows();

        // 3. Process matched pairs (direct & re-linked)
        for (MatchedPair pair : matchedPairs) {
            StoredProductGroup st = pair.stored();
            RmScContractItem inc = pair.incoming();
            String incName = inc.partName() == null ? "" : inc.partName().trim();

            // Name swap on same rmItemId -> never applied
            if (!pair.relinked() && !ProductNameNormalizer.matches(st.baseProductName(), incName)) {
                RmAttentionReasonCode swapReason = st.hasTemplateOrDynamicValues()
                        ? RmAttentionReasonCode.TEMPLATE_OR_DYNAMIC_VALUES_WIPE_REQUIRED
                        : RmAttentionReasonCode.PRODUCT_SWAP_REQUIRES_CONFIRMATION;
                flagged.add(new FlaggedChange(
                        swapReason,
                        st.rmItemId(),
                        stored.scNumber(),
                        RmDiffChangeType.ITEM_PRODUCT_SWAPPED.name(),
                        "Product swapped on rmItemId " + st.rmItemId() + ": '"
                                + st.baseProductName() + "' -> '" + incName + "'",
                        Map.of("oldProductName", st.baseProductName(), "newProductName", incName)));
                continue;
            }

            if (pair.relinked()) {
                applied.add(new ApplyRelink(st, inc.rmItemId()));
            }

            // Extension check (Q1 line 6: never applied)
            if (st.isExtension() != inc.isExtension()) {
                ProductMasterInfo master = products.get(ProductNameNormalizer.normalize(st.baseProductName()));
                boolean hasDyn = st.hasDynamicValues() || (master != null && master.hasDynamicValues());
                RmAttentionReasonCode extReason = (inc.isExtension() && hasDyn)
                        ? RmAttentionReasonCode.EXTENSION_CONFLICT_WITH_DYNAMIC_VALUES
                        : RmAttentionReasonCode.EXTENSION_MISMATCH;
                flagged.add(new FlaggedChange(
                        extReason,
                        inc.rmItemId(),
                        stored.scNumber(),
                        RmDiffChangeType.ITEM_EXTENSION_CHANGED.name(),
                        "Extension flag mismatch for '" + st.baseProductName() + "'",
                        Map.of("oldIsExtension", st.isExtension(), "newIsExtension", inc.isExtension())));
            }

            // Set flag evaluation (Q1 line 7)
            Boolean rawIsSet = inc.isSet();
            if (rawIsSet != null && rawIsSet && !st.isSet()) {
                // RM isSet = true vs Production plain
                if (st.hasTemplateOrDynamicValues()) {
                    flagged.add(new FlaggedChange(
                            RmAttentionReasonCode.TEMPLATE_OR_DYNAMIC_VALUES_WIPE_REQUIRED,
                            inc.rmItemId(),
                            stored.scNumber(),
                            RmDiffChangeType.ITEM_SET_FLAG_CHANGED.name(),
                            "Set conversion for '" + st.baseProductName()
                                    + "' requires PM confirmation because template/dynamic values exist",
                            Map.of("productName", st.baseProductName(), "oldIsSet", false, "newIsSet", true)));
                } else {
                    projectedRowCount = tryPlanAutoConvertToSet(
                            stored, st, inc, products, splitter, occupiedNormNames, projectedRowCount, applied, flagged);
                }
                continue;
            }
            if (rawIsSet != null && !rawIsSet && st.isSet()) {
                // RM explicit false vs Production set pair -> flag, never convert back
                RmAttentionReasonCode setBackReason = st.hasTemplateOrDynamicValues()
                        ? RmAttentionReasonCode.TEMPLATE_OR_DYNAMIC_VALUES_WIPE_REQUIRED
                        : RmAttentionReasonCode.PRODUCT_SWAP_REQUIRES_CONFIRMATION;
                flagged.add(new FlaggedChange(
                        setBackReason,
                        inc.rmItemId(),
                        stored.scNumber(),
                        RmDiffChangeType.ITEM_SET_FLAG_CHANGED.name(),
                        "RM sent isSet=false for existing set product '" + st.baseProductName() + "'",
                        Map.of("productName", st.baseProductName(), "oldIsSet", true, "newIsSet", false)));
                continue;
            }

            // Same set state (or rawIsSet == null preserving Production's set state): check quantity
            Integer validQty = validateItemQty(inc.quantity(), st.isSet(), inc.rmItemId(), stored.scNumber(), flagged);
            if (validQty != null && validQty != st.totalQuantity()) {
                applied.add(new ApplyQuantityUpdate(st, inc.rmItemId(), st.totalQuantity(), validQty));
            }
        }

        // 4. Q1 line 4: 1 removed + 1 added with different names -> PRODUCT_SWAP (never applied)
        if (unmatchedStored.size() == 1 && unmatchedIncoming.size() == 1) {
            StoredProductGroup removed = unmatchedStored.getFirst();
            RmScContractItem added = unmatchedIncoming.getFirst();
            RmAttentionReasonCode swapReason = removed.hasTemplateOrDynamicValues()
                    ? RmAttentionReasonCode.TEMPLATE_OR_DYNAMIC_VALUES_WIPE_REQUIRED
                    : RmAttentionReasonCode.PRODUCT_SWAP_REQUIRES_CONFIRMATION;
            flagged.add(new FlaggedChange(
                    swapReason,
                    removed.rmItemId(),
                    stored.scNumber(),
                    RmDiffChangeType.ITEM_PRODUCT_SWAPPED.name(),
                    "Product replaced: '" + removed.baseProductName() + "' (" + removed.rmItemId()
                            + ") -> '" + added.partName() + "' (" + added.rmItemId() + ")",
                    Map.of(
                            "oldRmItemId", removed.rmItemId(),
                            "newRmItemId", added.rmItemId(),
                            "oldProductName", removed.baseProductName(),
                            "newProductName", String.valueOf(added.partName()))));
        } else {
            // 5. Q1 line 3: Removed items -> NEVER auto-deleted, always RM_ITEM_DELETED
            for (StoredProductGroup removed : unmatchedStored) {
                flagged.add(new FlaggedChange(
                        RmAttentionReasonCode.RM_ITEM_DELETED,
                        removed.rmItemId(),
                        stored.scNumber(),
                        RmDiffChangeType.ITEM_REMOVED.name(),
                        "RM item '" + removed.baseProductName() + "' (" + removed.rmItemId()
                                + ") removed in RM; delete manually in Production if confirmed",
                        Map.of("oldRmItemId", removed.rmItemId(), "productName", removed.baseProductName())));
            }

            // 6. Q1 line 1: New items -> validate, check cap & product master conflicts, apply safe ones
            for (RmScContractItem added : unmatchedIncoming) {
                projectedRowCount = tryPlanNewItem(
                        stored, added, products, splitter, occupiedNormNames, projectedRowCount, applied, flagged);
            }
        }

        if (applied.isEmpty() && flagged.isEmpty()) {
            return new ApplyPlan(true, false, List.of(), List.of());
        }
        return new ApplyPlan(false, false, applied, flagged);
    }

    private static int tryPlanAutoConvertToSet(
            ProductionScSnapshot stored,
            StoredProductGroup st,
            RmScContractItem inc,
            Map<String, ProductMasterInfo> products,
            SetProductSplitter splitter,
            Set<String> occupiedNormNames,
            int projectedRowCount,
            List<AppliedChange> applied,
            List<FlaggedChange> flagged) {
        Integer validQty = validateItemQty(inc.quantity(), true, inc.rmItemId(), stored.scNumber(), flagged);
        if (validQty == null) {
            return projectedRowCount;
        }
        if (projectedRowCount + 1 > IntakeConstraints.MAX_PRODUCTS_PER_SIZE_CARD) {
            flagged.add(new FlaggedChange(
                    RmAttentionReasonCode.PRODUCT_CAP_EXCEEDED,
                    inc.rmItemId(),
                    stored.scNumber(),
                    RmDiffChangeType.ITEM_SET_FLAG_CHANGED.name(),
                    "Auto-converting '" + st.baseProductName() + "' to set exceeds max "
                            + IntakeConstraints.MAX_PRODUCTS_PER_SIZE_CARD + " products",
                    Map.of("productName", st.baseProductName())));
            return projectedRowCount;
        }
        List<SetProductSplitter.SplitProduct> split;
        try {
            split = splitter.splitSingle(st.baseProductName(), validQty, true);
        } catch (ApiException ex) {
            flagged.add(new FlaggedChange(
                    RmAttentionReasonCode.SET_NAME_ALREADY_SUFFIXED,
                    inc.rmItemId(),
                    stored.scNumber(),
                    RmDiffChangeType.ITEM_SET_FLAG_CHANGED.name(),
                    ex.getMessage(),
                    Map.of("productName", st.baseProductName())));
            return projectedRowCount;
        }

        String hmNorm = ProductNameNormalizer.normalize(split.get(0).productName());
        String lmNorm = ProductNameNormalizer.normalize(split.get(1).productName());
        if (occupiedNormNames.contains(hmNorm) || occupiedNormNames.contains(lmNorm)) {
            flagged.add(new FlaggedChange(
                    RmAttentionReasonCode.DUPLICATE_PRODUCT_IN_SC,
                    inc.rmItemId(),
                    stored.scNumber(),
                    RmDiffChangeType.ITEM_SET_FLAG_CHANGED.name(),
                    "Derived set product already exists on Size Card: " + st.baseProductName(),
                    Map.of("productName", st.baseProductName())));
            return projectedRowCount;
        }

        for (SetProductSplitter.SplitProduct sp : split) {
            String norm = ProductNameNormalizer.normalize(sp.productName());
            ProductMasterInfo master = products.get(norm);
            if (master != null && !master.active()) {
                flagged.add(new FlaggedChange(
                        RmAttentionReasonCode.INACTIVE_PRODUCT_MATCH,
                        inc.rmItemId(),
                        stored.scNumber(),
                        RmDiffChangeType.ITEM_SET_FLAG_CHANGED.name(),
                        "Derived set product '" + master.name() + "' is inactive",
                        Map.of("productName", sp.productName())));
                return projectedRowCount;
            }
        }

        occupiedNormNames.add(hmNorm);
        occupiedNormNames.add(lmNorm);
        List<RmIntakeValidator.ExpandedLine> lines = List.of(
                new RmIntakeValidator.ExpandedLine(
                        inc.rmItemId(), inc.partNumber(), split.get(0).productName(), hmNorm,
                        split.get(0).quantity(), SetProductOrigin.SET_HM, SetHalf.HM, true, st.isExtension()),
                new RmIntakeValidator.ExpandedLine(
                        inc.rmItemId(), inc.partNumber(), split.get(1).productName(), lmNorm,
                        split.get(1).quantity(), SetProductOrigin.SET_LM, SetHalf.LM, true, st.isExtension()));
        applied.add(new ApplyAutoConvertToSet(st, inc.rmItemId(), st.totalQuantity(), validQty, lines));
        return projectedRowCount + 1;
    }

    private static int tryPlanNewItem(
            ProductionScSnapshot stored,
            RmScContractItem added,
            Map<String, ProductMasterInfo> products,
            SetProductSplitter splitter,
            Set<String> occupiedNormNames,
            int projectedRowCount,
            List<AppliedChange> applied,
            List<FlaggedChange> flagged) {
        String partName = added.partName() == null ? "" : added.partName().trim();
        if (partName.isEmpty()) {
            flagged.add(new FlaggedChange(
                    RmAttentionReasonCode.BLANK_PART_NAME,
                    added.rmItemId(),
                    stored.scNumber(),
                    RmDiffChangeType.ITEM_ADDED.name(),
                    "New RM item has blank partName",
                    Map.of("rmItemId", added.rmItemId())));
            return projectedRowCount;
        }

        boolean isSet = Boolean.TRUE.equals(added.isSet());
        Integer validQty = validateItemQty(added.quantity(), isSet, added.rmItemId(), stored.scNumber(), flagged);
        if (validQty == null) {
            return projectedRowCount;
        }
        int deltaRows = isSet ? 2 : 1;
        if (projectedRowCount + deltaRows > IntakeConstraints.MAX_PRODUCTS_PER_SIZE_CARD) {
            flagged.add(new FlaggedChange(
                    RmAttentionReasonCode.PRODUCT_CAP_EXCEEDED,
                    added.rmItemId(),
                    stored.scNumber(),
                    RmDiffChangeType.ITEM_ADDED.name(),
                    "Adding '" + partName + "' exceeds max "
                            + IntakeConstraints.MAX_PRODUCTS_PER_SIZE_CARD + " products",
                    Map.of("partName", partName)));
            return projectedRowCount;
        }
        if (partName.length() > MAX_PRODUCT_NAME_LENGTH) {
            flagged.add(new FlaggedChange(
                    RmAttentionReasonCode.PRODUCT_NAME_TOO_LONG,
                    added.rmItemId(),
                    stored.scNumber(),
                    RmDiffChangeType.ITEM_ADDED.name(),
                    "partName exceeds " + MAX_PRODUCT_NAME_LENGTH + " characters",
                    Map.of("partName", partName)));
            return projectedRowCount;
        }

        List<SetProductSplitter.SplitProduct> split;
        try {
            split = splitter.splitSingle(partName, validQty, isSet);
        } catch (ApiException ex) {
            RmAttentionReasonCode code = ex.getMessage() != null && ex.getMessage().contains("hm/lm")
                    ? RmAttentionReasonCode.SET_NAME_ALREADY_SUFFIXED
                    : RmAttentionReasonCode.PRODUCT_NAME_TOO_LONG;
            flagged.add(new FlaggedChange(
                    code,
                    added.rmItemId(),
                    stored.scNumber(),
                    RmDiffChangeType.ITEM_ADDED.name(),
                    ex.getMessage(),
                    Map.of("partName", partName)));
            return projectedRowCount;
        }

        for (SetProductSplitter.SplitProduct sp : split) {
            String norm = ProductNameNormalizer.normalize(sp.productName());
            if (occupiedNormNames.contains(norm)) {
                flagged.add(new FlaggedChange(
                        RmAttentionReasonCode.DUPLICATE_PRODUCT_IN_SC,
                        added.rmItemId(),
                        stored.scNumber(),
                        RmDiffChangeType.ITEM_ADDED.name(),
                        "Product already exists on Size Card: " + sp.productName(),
                        Map.of("partName", sp.productName())));
                return projectedRowCount;
            }
            ProductMasterInfo master = products.get(norm);
            if (master != null) {
                if (!master.active()) {
                    flagged.add(new FlaggedChange(
                            RmAttentionReasonCode.INACTIVE_PRODUCT_MATCH,
                            added.rmItemId(),
                            stored.scNumber(),
                            RmDiffChangeType.ITEM_ADDED.name(),
                            "Matched product '" + master.name() + "' is inactive",
                            Map.of("partName", sp.productName())));
                    return projectedRowCount;
                }
                if (master.isExtension() != added.isExtension()) {
                    flagged.add(new FlaggedChange(
                            RmAttentionReasonCode.EXTENSION_MISMATCH,
                            added.rmItemId(),
                            stored.scNumber(),
                            RmDiffChangeType.ITEM_ADDED.name(),
                            "Product '" + master.name() + "' has isExtension=" + master.isExtension()
                                    + " but RM sent " + added.isExtension(),
                            Map.of("partName", sp.productName())));
                    return projectedRowCount;
                }
                if (added.isExtension() && master.hasDynamicValues()) {
                    flagged.add(new FlaggedChange(
                            RmAttentionReasonCode.EXTENSION_CONFLICT_WITH_DYNAMIC_VALUES,
                            added.rmItemId(),
                            stored.scNumber(),
                            RmDiffChangeType.ITEM_ADDED.name(),
                            "Product '" + master.name() + "' has dynamic values and cannot accept isExtension=true",
                            Map.of("partName", sp.productName())));
                    return projectedRowCount;
                }
            }
        }

        List<RmIntakeValidator.ExpandedLine> lines = new ArrayList<>(split.size());
        for (SetProductSplitter.SplitProduct sp : split) {
            String norm = ProductNameNormalizer.normalize(sp.productName());
            occupiedNormNames.add(norm);
            SetHalf half = switch (sp.origin()) {
                case PLAIN -> null;
                case SET_HM -> SetHalf.HM;
                case SET_LM -> SetHalf.LM;
            };
            lines.add(new RmIntakeValidator.ExpandedLine(
                    added.rmItemId(), added.partNumber(), sp.productName(), norm,
                    sp.quantity(), sp.origin(), half, isSet, added.isExtension()));
        }
        applied.add(new ApplyNewItem(added.rmItemId(), partName, isSet, added.isExtension(), lines));
        return projectedRowCount + deltaRows;
    }

    private static Integer validateItemQty(
            BigDecimal qty,
            boolean isSet,
            String rmItemId,
            String scNumber,
            List<FlaggedChange> flagged) {
        if (qty == null) {
            flagged.add(new FlaggedChange(
                    RmAttentionReasonCode.INVALID_QUANTITY_FORMAT,
                    rmItemId, scNumber, RmDiffChangeType.ITEM_QUANTITY_CHANGED.name(),
                    "Missing quantity", Map.of()));
            return null;
        }
        if (qty.signum() <= 0) {
            flagged.add(new FlaggedChange(
                    RmAttentionReasonCode.NON_POSITIVE_QUANTITY,
                    rmItemId, scNumber, RmDiffChangeType.ITEM_QUANTITY_CHANGED.name(),
                    "Quantity must be >= 1 (got " + qty.toPlainString() + ")",
                    Map.of("quantity", qty.toPlainString())));
            return null;
        }
        BigDecimal normalized = qty.stripTrailingZeros();
        if (normalized.scale() > 0) {
            flagged.add(new FlaggedChange(
                    RmAttentionReasonCode.FRACTIONAL_QUANTITY,
                    rmItemId, scNumber, RmDiffChangeType.ITEM_QUANTITY_CHANGED.name(),
                    "Fractional quantity is not allowed (got " + qty.toPlainString() + ")",
                    Map.of("quantity", qty.toPlainString())));
            return null;
        }
        int intQty;
        try {
            intQty = normalized.intValueExact();
        } catch (ArithmeticException ex) {
            flagged.add(new FlaggedChange(
                    RmAttentionReasonCode.QUANTITY_EXCEEDS_MAX,
                    rmItemId, scNumber, RmDiffChangeType.ITEM_QUANTITY_CHANGED.name(),
                    "Quantity overflows integer range",
                    Map.of("quantity", qty.toPlainString())));
            return null;
        }
        if (!isSet) {
            if (intQty > IntakeConstraints.MAX_PRODUCT_QUANTITY) {
                flagged.add(new FlaggedChange(
                        RmAttentionReasonCode.QUANTITY_EXCEEDS_MAX,
                        rmItemId, scNumber, RmDiffChangeType.ITEM_QUANTITY_CHANGED.name(),
                        "Non-set quantity must be <= " + IntakeConstraints.MAX_PRODUCT_QUANTITY
                                + " (got " + intQty + ")",
                        Map.of("quantity", intQty)));
                return null;
            }
            return intQty;
        }
        if (intQty < 2 || intQty % 2 != 0 || intQty > IntakeConstraints.MAX_SET_TOTAL_QUANTITY) {
            flagged.add(new FlaggedChange(
                    RmAttentionReasonCode.SET_QUANTITY_INVALID,
                    rmItemId, scNumber, RmDiffChangeType.ITEM_QUANTITY_CHANGED.name(),
                    "Set total quantity must be even between 2 and "
                            + IntakeConstraints.MAX_SET_TOTAL_QUANTITY + " (got " + intQty + ")",
                    Map.of("quantity", intQty)));
            return null;
        }
        return intQty;
    }

    private static Integer parseExactPositiveInt(BigDecimal qty) {
        if (qty == null || qty.signum() <= 0) {
            return null;
        }
        BigDecimal norm = qty.stripTrailingZeros();
        if (norm.scale() > 0) {
            return null;
        }
        try {
            return norm.intValueExact();
        } catch (ArithmeticException ex) {
            return null;
        }
    }

    private static String deriveBaseProductName(List<StoredScProductRow> rows, boolean isSet) {
        StoredScProductRow primary = rows.stream()
                .filter(r -> r.setHalf() == SetHalf.HM)
                .findFirst()
                .orElse(rows.getFirst());
        String name = primary.productName().trim();
        if (isSet) {
            String lower = name.toLowerCase(Locale.ROOT);
            if (lower.endsWith(" hm") || lower.endsWith(" lm")) {
                return name.substring(0, name.length() - 3).trim();
            }
            if (lower.endsWith("hm") || lower.endsWith("lm")) {
                return name.substring(0, name.length() - 2).trim();
            }
        }
        return name;
    }

    private static boolean sameNormalized(String a, String b) {
        String na = a == null ? "" : a.trim().toLowerCase(Locale.ROOT);
        String nb = b == null ? "" : b.trim().toLowerCase(Locale.ROOT);
        return na.equals(nb);
    }

    private record MatchedPair(StoredProductGroup stored, RmScContractItem incoming, boolean relinked) {
    }
}
