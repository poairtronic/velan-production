package com.velan.production.order.internal.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velan.production.integration.api.domain.RmScStatus;
import com.velan.production.order.internal.application.RmScDiff.DiffEntry;
import com.velan.production.order.internal.application.RmScDiff.DiffResult;
import com.velan.production.order.internal.application.RmScDiff.IncomingItem;
import com.velan.production.order.internal.application.RmScDiff.IncomingScState;
import com.velan.production.order.internal.application.RmScDiff.StoredItem;
import com.velan.production.order.internal.application.RmScDiff.StoredScState;
import com.velan.production.order.internal.domain.RmAttentionReasonCode;
import com.velan.production.order.internal.domain.RmDiffChangeType;
import com.velan.production.order.internal.domain.RmDiffClassification;
import java.util.List;
import org.junit.jupiter.api.Test;

class RmScDiffTests {

    private final RmScDiff diffEngine = new RmScDiff();

    @Test
    void preStartSafeChangesAddQuantityEditAndRelinkByNormalizedName() {
        StoredScState stored = new StoredScState("rm-sc-1", "SC-2579", false, List.of(
                new StoredItem("old-id-1", "APG Flange", 50, false, false, true, true),
                new StoredItem("id-2", "SRG", 100, true, false, true, false)));
        IncomingScState incoming = new IncomingScState("rm-sc-1", "SC-2579", RmScStatus.STORES_PENDING, List.of(
                new IncomingItem("new-id-1", "apg  flange", 60, false, false, false),
                new IncomingItem("id-2", "SRG", 120, true, false, false),
                new IncomingItem("id-3", "New Bonnet", 25, false, false, false)));

        DiffResult res = diffEngine.diff(stored, incoming);

        assertTrue(res.hasChanges());
        assertTrue(res.entries().stream().allMatch(e -> e.classification() == RmDiffClassification.SAFE));
        assertTrue(hasEntry(res, RmDiffChangeType.ITEM_RELINKED, RmDiffClassification.SAFE));
        assertEquals(2L, res.entries().stream().filter(e -> e.changeType() == RmDiffChangeType.ITEM_QUANTITY_CHANGED).count());
        assertTrue(hasEntry(res, RmDiffChangeType.ITEM_ADDED, RmDiffClassification.SAFE));
    }

    @Test
    void preStartRemovalProductSwapAndSetChangeRequirePmWhenTemplateOrDynamicValuesExist() {
        StoredScState stored = new StoredScState("rm-sc-1", "SC-2579", false, List.of(
                new StoredItem("id-swap-protected", "APG", 50, false, false, true, true),
                new StoredItem("id-swap-bare", "Stem", 50, false, false, false, false),
                new StoredItem("id-set-protected", "SRG", 100, true, false, true, false),
                new StoredItem("id-removed", "Gasket", 10, false, false, false, false)));
        IncomingScState incoming = new IncomingScState("rm-sc-1", "SC-2579", RmScStatus.SUBMITTED, List.of(
                new IncomingItem("id-swap-protected", "Body", 50, false, false, false),
                new IncomingItem("id-swap-bare", "New Stem", 50, false, false, false),
                new IncomingItem("id-set-protected", "SRG", 100, false, false, false)));

        DiffResult res = diffEngine.diff(stored, incoming);

        DiffEntry swapProtected = find(res, RmDiffChangeType.ITEM_PRODUCT_SWAPPED, "id-swap-protected");
        assertEquals(RmDiffClassification.NEEDS_PM, swapProtected.classification());
        assertEquals(RmAttentionReasonCode.PRODUCT_SWAP_REQUIRES_CONFIRMATION, swapProtected.attentionReasonCode());

        DiffEntry swapBare = find(res, RmDiffChangeType.ITEM_PRODUCT_SWAPPED, "id-swap-bare");
        assertEquals(RmDiffClassification.SAFE, swapBare.classification());

        DiffEntry setProtected = find(res, RmDiffChangeType.ITEM_SET_FLAG_CHANGED, "id-set-protected");
        assertEquals(RmDiffClassification.NEEDS_PM, setProtected.classification());
        assertEquals(RmAttentionReasonCode.TEMPLATE_OR_DYNAMIC_VALUES_WIPE_REQUIRED, setProtected.attentionReasonCode());

        // Removed item never auto-deleted (Q6)
        DiffEntry removed = find(res, RmDiffChangeType.ITEM_REMOVED, "id-removed");
        assertEquals(RmDiffClassification.NEEDS_PM, removed.classification());
        assertEquals(RmAttentionReasonCode.RM_ITEM_DELETED, removed.attentionReasonCode());
    }

    @Test
    void postStartClassifiesAllMutationsAsPostStartProposal() {
        StoredScState stored = new StoredScState("rm-sc-1", "SC-2579", true, List.of(
                new StoredItem("id-1", "APG", 50, false, false, true, true),
                new StoredItem("id-2", "Old Part", 20, false, false, true, false)));
        IncomingScState incoming = new IncomingScState("rm-sc-1", "SC-2579", RmScStatus.IN_PRODUCTION, List.of(
                new IncomingItem("id-1", "APG", 60, false, false, false),
                new IncomingItem("id-3", "Added Part", 15, false, false, false)));

        DiffResult res = diffEngine.diff(stored, incoming);

        assertEquals(3, res.entries().size());
        assertTrue(res.entries().stream().allMatch(e -> e.classification() == RmDiffClassification.POST_START_PROPOSAL));
        assertTrue(res.entries().stream().allMatch(e -> e.attentionReasonCode() == RmAttentionReasonCode.POST_START_REVISION_PROPOSAL));
    }

    @Test
    void extensionMismatchAndRejectedStatusAlwaysFlagPm() {
        StoredScState stored = new StoredScState("rm-sc-1", "SC-2579", false, List.of(
                new StoredItem("id-1", "Pup Piece", 20, false, false, true, true)));
        IncomingScState extMismatch = new IncomingScState("rm-sc-1", "SC-2579", RmScStatus.SUBMITTED, List.of(
                new IncomingItem("id-1", "Pup Piece", 20, false, true, true)));

        DiffResult extRes = diffEngine.diff(stored, extMismatch);
        assertEquals(1, extRes.entries().size());
        assertEquals(RmDiffChangeType.ITEM_EXTENSION_CHANGED, extRes.entries().getFirst().changeType());
        assertEquals(RmDiffClassification.NEEDS_PM, extRes.entries().getFirst().classification());
        assertEquals(RmAttentionReasonCode.EXTENSION_CONFLICT_WITH_DYNAMIC_VALUES, extRes.entries().getFirst().attentionReasonCode());

        IncomingScState rejected = new IncomingScState("rm-sc-1", "SC-2579", RmScStatus.REJECTED, List.of());
        DiffResult rejRes = diffEngine.diff(stored, rejected);
        assertEquals(1, rejRes.entries().size());
        assertEquals(RmDiffChangeType.HEADER_REJECTED_IN_RM, rejRes.entries().getFirst().changeType());
        assertEquals(RmDiffClassification.NEEDS_PM, rejRes.entries().getFirst().classification());
        assertEquals(RmAttentionReasonCode.RM_SC_REJECTED, rejRes.entries().getFirst().attentionReasonCode());
    }

    @Test
    void unchangedItemsReturnNoChanges() {
        StoredScState stored = new StoredScState("rm-sc-1", "SC-2579", false, List.of(
                new StoredItem("id-1", "APG", 50, false, false, true, false)));
        IncomingScState incoming = new IncomingScState("rm-sc-1", "SC-2579", RmScStatus.SUBMITTED, List.of(
                new IncomingItem("id-1", "apg", 50, false, false, false)));

        DiffResult res = diffEngine.diff(stored, incoming);
        assertFalse(res.hasChanges());
        assertTrue(res.entries().isEmpty());
    }

    private static boolean hasEntry(DiffResult res, RmDiffChangeType type, RmDiffClassification cls) {
        return res.entries().stream().anyMatch(e -> e.changeType() == type && e.classification() == cls);
    }

    private static DiffEntry find(DiffResult res, RmDiffChangeType type, String oldRmItemId) {
        return res.entries().stream()
                .filter(e -> e.changeType() == type && oldRmItemId.equals(e.oldRmItemId()))
                .findFirst()
                .orElseThrow();
    }
}
