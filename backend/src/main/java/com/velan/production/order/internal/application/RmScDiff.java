package com.velan.production.order.internal.application;

import com.velan.production.integration.api.domain.RmScStatus;
import com.velan.production.order.internal.domain.ProductNameNormalizer;
import com.velan.production.order.internal.domain.RmAttentionReasonCode;
import com.velan.production.order.internal.domain.RmDiffChangeType;
import com.velan.production.order.internal.domain.RmDiffClassification;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Pure, stateless diff engine comparing stored Production SC state against an incoming validated RM SC payload.
 * Implements Po's Q4, Q5, Q6, Q7, and Q9 classification rules with zero DB access.
 */
@Component
public class RmScDiff {

    public record StoredItem(
            String rmItemId,
            String baseProductName,
            int totalQuantity,
            boolean isSet,
            boolean isExtension,
            boolean hasSelectedTemplate,
            boolean hasDynamicValues) {

        public boolean hasTemplateOrDynamicValues() {
            return hasSelectedTemplate || hasDynamicValues;
        }
    }

    public record StoredScState(
            String rmScId,
            String scNumber,
            boolean productionStarted,
            List<StoredItem> items) {

        public StoredScState {
            items = items == null ? List.of() : List.copyOf(items);
        }
    }

    public record IncomingItem(
            String rmItemId,
            String partName,
            int totalQuantity,
            boolean isSet,
            boolean isExtension,
            boolean existingProductHasDynamicValues) {
    }

    public record IncomingScState(
            String rmScId,
            String scNumber,
            RmScStatus rmStatus,
            List<IncomingItem> items) {

        public IncomingScState {
            items = items == null ? List.of() : List.copyOf(items);
        }
    }

    public record DiffEntry(
            RmDiffChangeType changeType,
            RmDiffClassification classification,
            RmAttentionReasonCode attentionReasonCode,
            String oldRmItemId,
            String newRmItemId,
            String oldProductName,
            String newProductName,
            Integer oldQuantity,
            Integer newQuantity,
            Boolean oldIsSet,
            Boolean newIsSet,
            Boolean oldIsExtension,
            Boolean newIsExtension,
            String detail) {
    }

    public record DiffResult(
            boolean hasChanges,
            List<DiffEntry> entries) {

        public DiffResult {
            entries = entries == null ? List.of() : List.copyOf(entries);
        }
    }

    public DiffResult diff(StoredScState stored, IncomingScState incoming) {
        if (stored == null || incoming == null) {
            throw new IllegalArgumentException("stored and incoming states must not be null");
        }

        List<DiffEntry> entries = new ArrayList<>();
        if (incoming.rmStatus() == RmScStatus.REJECTED) {
            entries.add(new DiffEntry(
                    RmDiffChangeType.HEADER_REJECTED_IN_RM,
                    RmDiffClassification.NEEDS_PM,
                    RmAttentionReasonCode.RM_SC_REJECTED,
                    null, null, null, null, null, null, null, null, null, null,
                    "Imported SC became REJECTED in RM; flag PM and keep Production unchanged"));
            return new DiffResult(true, entries);
        }

        boolean postStart = stored.productionStarted();

        Map<String, StoredItem> storedById = new LinkedHashMap<>();
        for (StoredItem item : stored.items()) {
            if (item.rmItemId() != null) {
                storedById.put(item.rmItemId(), item);
            }
        }
        Map<String, IncomingItem> incomingById = new LinkedHashMap<>();
        for (IncomingItem item : incoming.items()) {
            if (item.rmItemId() != null) {
                incomingById.put(item.rmItemId(), item);
            }
        }

        Set<String> matchedStoredIds = new LinkedHashSet<>();
        Set<String> matchedIncomingIds = new LinkedHashSet<>();

        // 1. Direct rm_item_id matches
        for (Map.Entry<String, StoredItem> e : storedById.entrySet()) {
            String rmItemId = e.getKey();
            IncomingItem inc = incomingById.get(rmItemId);
            if (inc == null) {
                continue;
            }
            matchedStoredIds.add(rmItemId);
            matchedIncomingIds.add(rmItemId);
            compareMatchedItem(e.getValue(), inc, false, postStart, entries);
        }

        // 2. Q5 re-link: disappeared rm_item_id + new rm_item_id with same normalized product name in the same SC
        Map<String, List<StoredItem>> unmatchedStoredByNorm = new LinkedHashMap<>();
        for (StoredItem st : stored.items()) {
            if (!matchedStoredIds.contains(st.rmItemId())) {
                unmatchedStoredByNorm
                        .computeIfAbsent(ProductNameNormalizer.normalize(st.baseProductName()), k -> new ArrayList<>())
                        .add(st);
            }
        }

        for (IncomingItem inc : incoming.items()) {
            if (matchedIncomingIds.contains(inc.rmItemId())) {
                continue;
            }
            String norm = ProductNameNormalizer.normalize(inc.partName());
            List<StoredItem> candidates = unmatchedStoredByNorm.get(norm);
            if (candidates != null && !candidates.isEmpty()) {
                StoredItem st = candidates.removeFirst();
                matchedStoredIds.add(st.rmItemId());
                matchedIncomingIds.add(inc.rmItemId());
                entries.add(new DiffEntry(
                        RmDiffChangeType.ITEM_RELINKED,
                        RmDiffClassification.SAFE,
                        null,
                        st.rmItemId(),
                        inc.rmItemId(),
                        st.baseProductName(),
                        inc.partName(),
                        st.totalQuantity(),
                        inc.totalQuantity(),
                        st.isSet(),
                        inc.isSet(),
                        st.isExtension(),
                        inc.isExtension(),
                        "Re-link sc_products.rm_item_id by normalized product name (audited)"));
                compareMatchedItem(st, inc, true, postStart, entries);
            }
        }

        // 3. Remaining unmatched incoming items -> ITEM_ADDED
        for (IncomingItem inc : incoming.items()) {
            if (matchedIncomingIds.contains(inc.rmItemId())) {
                continue;
            }
            RmDiffClassification cls = postStart ? RmDiffClassification.POST_START_PROPOSAL : RmDiffClassification.SAFE;
            RmAttentionReasonCode reason = postStart ? RmAttentionReasonCode.POST_START_REVISION_PROPOSAL : null;
            entries.add(new DiffEntry(
                    RmDiffChangeType.ITEM_ADDED,
                    cls,
                    reason,
                    null,
                    inc.rmItemId(),
                    null,
                    inc.partName(),
                    null,
                    inc.totalQuantity(),
                    null,
                    inc.isSet(),
                    null,
                    inc.isExtension(),
                    postStart ? "Post-start item addition proposed for PM review" : "Add new RM item"));
            if (inc.isExtension() && inc.existingProductHasDynamicValues()) {
                entries.add(new DiffEntry(
                        RmDiffChangeType.ITEM_EXTENSION_CHANGED,
                        postStart ? RmDiffClassification.POST_START_PROPOSAL : RmDiffClassification.NEEDS_PM,
                        RmAttentionReasonCode.EXTENSION_CONFLICT_WITH_DYNAMIC_VALUES,
                        null,
                        inc.rmItemId(),
                        null,
                        inc.partName(),
                        null,
                        null,
                        null,
                        null,
                        false,
                        true,
                        "Incoming isExtension=true conflicts with existing dynamic values for product"));
            }
        }

        // 4. Remaining unmatched stored items -> ITEM_REMOVED (Q6/Q9: never auto-delete; flag PM or propose post-start)
        for (StoredItem st : stored.items()) {
            if (matchedStoredIds.contains(st.rmItemId())) {
                continue;
            }
            RmDiffClassification cls = postStart ? RmDiffClassification.POST_START_PROPOSAL : RmDiffClassification.NEEDS_PM;
            RmAttentionReasonCode reason = postStart
                    ? RmAttentionReasonCode.POST_START_REVISION_PROPOSAL
                    : (st.hasTemplateOrDynamicValues()
                            ? RmAttentionReasonCode.TEMPLATE_OR_DYNAMIC_VALUES_WIPE_REQUIRED
                            : RmAttentionReasonCode.RM_ITEM_DELETED);
            entries.add(new DiffEntry(
                    RmDiffChangeType.ITEM_REMOVED,
                    cls,
                    reason,
                    st.rmItemId(),
                    null,
                    st.baseProductName(),
                    null,
                    st.totalQuantity(),
                    null,
                    st.isSet(),
                    null,
                    st.isExtension(),
                    null,
                    postStart
                            ? "Post-start item removal proposed for PM review"
                            : (st.hasTemplateOrDynamicValues()
                                    ? "RM item removed; PM confirmation required before wiping template/dynamic values"
                                    : "RM item removed; flagged for PM confirmation (never auto-deleted)")));
        }

        return new DiffResult(!entries.isEmpty(), entries);
    }

    private static void compareMatchedItem(
            StoredItem st,
            IncomingItem inc,
            boolean relinked,
            boolean postStart,
            List<DiffEntry> entries) {
        boolean nameChanged = !relinked && !ProductNameNormalizer.matches(st.baseProductName(), inc.partName());
        if (nameChanged) {
            RmDiffClassification cls;
            RmAttentionReasonCode reason;
            if (postStart) {
                cls = RmDiffClassification.POST_START_PROPOSAL;
                reason = RmAttentionReasonCode.POST_START_REVISION_PROPOSAL;
            } else if (st.hasTemplateOrDynamicValues()) {
                cls = RmDiffClassification.NEEDS_PM;
                reason = RmAttentionReasonCode.PRODUCT_SWAP_REQUIRES_CONFIRMATION;
            } else {
                cls = RmDiffClassification.SAFE;
                reason = null;
            }
            entries.add(new DiffEntry(
                    RmDiffChangeType.ITEM_PRODUCT_SWAPPED,
                    cls,
                    reason,
                    st.rmItemId(),
                    inc.rmItemId(),
                    st.baseProductName(),
                    inc.partName(),
                    st.totalQuantity(),
                    inc.totalQuantity(),
                    st.isSet(),
                    inc.isSet(),
                    st.isExtension(),
                    inc.isExtension(),
                    "Product swapped on existing rmItemId (delete + add, never in-place product_id update)"));
            return;
        }

        if (st.isSet() != inc.isSet()) {
            RmDiffClassification cls;
            RmAttentionReasonCode reason;
            if (postStart) {
                cls = RmDiffClassification.POST_START_PROPOSAL;
                reason = RmAttentionReasonCode.POST_START_REVISION_PROPOSAL;
            } else if (st.hasTemplateOrDynamicValues()) {
                cls = RmDiffClassification.NEEDS_PM;
                reason = RmAttentionReasonCode.TEMPLATE_OR_DYNAMIC_VALUES_WIPE_REQUIRED;
            } else {
                cls = RmDiffClassification.SAFE;
                reason = null;
            }
            entries.add(new DiffEntry(
                    RmDiffChangeType.ITEM_SET_FLAG_CHANGED,
                    cls,
                    reason,
                    st.rmItemId(),
                    inc.rmItemId(),
                    st.baseProductName(),
                    inc.partName(),
                    st.totalQuantity(),
                    inc.totalQuantity(),
                    st.isSet(),
                    inc.isSet(),
                    st.isExtension(),
                    inc.isExtension(),
                    "Set flag changed between PLAIN and HM/LM split"));
        } else if (st.totalQuantity() != inc.totalQuantity()) {
            entries.add(new DiffEntry(
                    RmDiffChangeType.ITEM_QUANTITY_CHANGED,
                    postStart ? RmDiffClassification.POST_START_PROPOSAL : RmDiffClassification.SAFE,
                    postStart ? RmAttentionReasonCode.POST_START_REVISION_PROPOSAL : null,
                    st.rmItemId(),
                    inc.rmItemId(),
                    st.baseProductName(),
                    inc.partName(),
                    st.totalQuantity(),
                    inc.totalQuantity(),
                    st.isSet(),
                    inc.isSet(),
                    st.isExtension(),
                    inc.isExtension(),
                    postStart ? "Post-start quantity change proposed for PM review" : "Pre-start quantity updated"));
        }

        if (st.isExtension() != inc.isExtension()) {
            RmDiffClassification cls = postStart ? RmDiffClassification.POST_START_PROPOSAL : RmDiffClassification.NEEDS_PM;
            RmAttentionReasonCode reason = (inc.isExtension() && (st.hasDynamicValues() || inc.existingProductHasDynamicValues()))
                    ? RmAttentionReasonCode.EXTENSION_CONFLICT_WITH_DYNAMIC_VALUES
                    : RmAttentionReasonCode.EXTENSION_MISMATCH;
            entries.add(new DiffEntry(
                    RmDiffChangeType.ITEM_EXTENSION_CHANGED,
                    cls,
                    reason,
                    st.rmItemId(),
                    inc.rmItemId(),
                    st.baseProductName(),
                    inc.partName(),
                    null,
                    null,
                    null,
                    null,
                    st.isExtension(),
                    inc.isExtension(),
                    "isExtension differs from stored product flag; flagged for PM"));
        }
    }
}
