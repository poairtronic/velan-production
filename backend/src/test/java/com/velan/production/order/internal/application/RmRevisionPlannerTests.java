package com.velan.production.order.internal.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velan.production.integration.api.RmScContractDtos.RmScContractItem;
import com.velan.production.integration.api.RmScContractDtos.RmScContractPayload;
import com.velan.production.order.internal.application.RmRevisionPlanner.ApplyAutoConvertToSet;
import com.velan.production.order.internal.application.RmRevisionPlanner.ApplyNewItem;
import com.velan.production.order.internal.application.RmRevisionPlanner.ApplyPlan;
import com.velan.production.order.internal.application.RmRevisionPlanner.ApplyQuantityUpdate;
import com.velan.production.order.internal.application.RmRevisionPlanner.ApplyRelink;
import com.velan.production.order.internal.application.RmRevisionPlanner.ProductMasterInfo;
import com.velan.production.order.internal.application.RmRevisionPlanner.ProductionScSnapshot;
import com.velan.production.order.internal.application.RmRevisionPlanner.StoredScProductRow;
import com.velan.production.order.internal.domain.ProductNameNormalizer;
import com.velan.production.order.internal.domain.RmAttentionReasonCode;
import com.velan.production.order.internal.domain.SetHalf;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RmRevisionPlannerTests {

    private final RmScDiff rmScDiff = new RmScDiff();
    private final SetProductSplitter splitter = new SetProductSplitter();

    @Test
    void newItemPreStartAppliesWithSetSplitAndFlagsWhenProductCapExceeded() {
        UUID scId = UUID.randomUUID();
        ProductionScSnapshot smallSnapshot = RmRevisionPlanner.buildSnapshot(
                scId, "rm-sc-1", "SC-100", "PO-100", false,
                List.of(plainRow("Bracket", 10, "item-1", false, false, false)));

        RmScContractPayload incoming = payload("rm-sc-1", "SC-100", "PO-100", "APPROVED", 2L, List.of(
                item("item-1", "Bracket", "10", null, false),
                item("item-2", "Coupler", "20", true, false)));

        ApplyPlan plan = RmRevisionPlanner.plan(smallSnapshot, incoming, Map.of(), rmScDiff, splitter);
        assertFalse(plan.headerOnly());
        assertFalse(plan.postStartProposal());
        assertEquals(1, plan.appliedChanges().size());
        assertTrue(plan.flaggedChanges().isEmpty());

        ApplyNewItem added = assertInstanceOf(ApplyNewItem.class, plan.appliedChanges().getFirst());
        assertEquals("item-2", added.rmItemId());
        assertTrue(added.isSet());
        assertEquals(2, added.expandedLines().size());
        assertEquals("Coupler hm", added.expandedLines().get(0).productName());
        assertEquals(10, added.expandedLines().get(0).quantity());
        assertEquals("Coupler lm", added.expandedLines().get(1).productName());
        assertEquals(10, added.expandedLines().get(1).quantity());

        // 16-row cap exceeded: 15 stored rows + 1 set item (+2 rows = 17)
        List<StoredScProductRow> fifteenRows = new ArrayList<>();
        List<RmScContractItem> incomingItems = new ArrayList<>();
        for (int i = 1; i <= 15; i++) {
            String name = "Part " + i;
            String itemId = "item-" + i;
            fifteenRows.add(plainRow(name, 5, itemId, false, false, false));
            incomingItems.add(item(itemId, name, "5", false, false));
        }
        incomingItems.add(item("item-16", "Extra Set", "10", true, false));
        ProductionScSnapshot capSnapshot = RmRevisionPlanner.buildSnapshot(
                scId, "rm-sc-1", "SC-100", "PO-100", false, fifteenRows);

        ApplyPlan capPlan = RmRevisionPlanner.plan(
                capSnapshot, payload("rm-sc-1", "SC-100", "PO-100", "APPROVED", 3L, incomingItems),
                Map.of(), rmScDiff, splitter);
        assertTrue(capPlan.appliedChanges().isEmpty());
        assertEquals(1, capPlan.flaggedChanges().size());
        assertEquals(RmAttentionReasonCode.PRODUCT_CAP_EXCEEDED, capPlan.flaggedChanges().getFirst().reasonCode());
    }

    @Test
    void quantityUpdatePreStartAppliesOnPlainAndSetIncludingConvertedSetWithNullIsSet() {
        UUID scId = UUID.randomUUID();
        ProductionScSnapshot snapshot = RmRevisionPlanner.buildSnapshot(
                scId, "rm-sc-1", "SC-100", "PO-100", false,
                List.of(
                        plainRow("Bracket", 10, "item-1", false, true, true),
                        setRow("Frame hm", 6, "item-2", SetHalf.HM, false, true, false),
                        setRow("Frame lm", 6, "item-2", SetHalf.LM, false, false, true)));

        // item-2 is a converted set in Production (2 rows HM/LM), RM legacy sends isSet = null -> stays set!
        RmScContractPayload incoming = payload("rm-sc-1", "SC-100", "PO-100", "APPROVED", 2L, List.of(
                item("item-1", "Bracket", "15", false, false),
                item("item-2", "Frame", "20", null, false)));

        ApplyPlan plan = RmRevisionPlanner.plan(snapshot, incoming, Map.of(), rmScDiff, splitter);
        assertEquals(2, plan.appliedChanges().size());
        assertTrue(plan.flaggedChanges().isEmpty());

        ApplyQuantityUpdate u1 = assertInstanceOf(ApplyQuantityUpdate.class, plan.appliedChanges().get(0));
        assertEquals("item-1", u1.effectiveRmItemId());
        assertEquals(10, u1.oldTotalQuantity());
        assertEquals(15, u1.newTotalQuantity());

        ApplyQuantityUpdate u2 = assertInstanceOf(ApplyQuantityUpdate.class, plan.appliedChanges().get(1));
        assertEquals("item-2", u2.effectiveRmItemId());
        assertEquals(12, u2.oldTotalQuantity());
        assertEquals(20, u2.newTotalQuantity());

        // Odd quantity for a converted set -> SET_QUANTITY_INVALID
        RmScContractPayload oddIncoming = payload("rm-sc-1", "SC-100", "PO-100", "APPROVED", 3L, List.of(
                item("item-1", "Bracket", "10", false, false),
                item("item-2", "Frame", "15", null, false)));
        ApplyPlan oddPlan = RmRevisionPlanner.plan(snapshot, oddIncoming, Map.of(), rmScDiff, splitter);
        assertTrue(oddPlan.appliedChanges().isEmpty());
        assertEquals(1, oddPlan.flaggedChanges().size());
        assertEquals(RmAttentionReasonCode.SET_QUANTITY_INVALID, oddPlan.flaggedChanges().getFirst().reasonCode());
    }

    @Test
    void removedItemNeverAutoDeletesAndFlagsRmItemDeleted() {
        ProductionScSnapshot snapshot = RmRevisionPlanner.buildSnapshot(
                UUID.randomUUID(), "rm-sc-1", "SC-100", "PO-100", false,
                List.of(
                        plainRow("Bracket", 10, "item-1", false, false, false),
                        plainRow("Bolt", 5, "item-2", false, false, false)));
        RmScContractPayload incoming = payload("rm-sc-1", "SC-100", "PO-100", "APPROVED", 2L, List.of(
                item("item-1", "Bracket", "10", false, false)));

        ApplyPlan plan = RmRevisionPlanner.plan(snapshot, incoming, Map.of(), rmScDiff, splitter);
        assertTrue(plan.appliedChanges().isEmpty());
        assertEquals(1, plan.flaggedChanges().size());
        assertEquals(RmAttentionReasonCode.RM_ITEM_DELETED, plan.flaggedChanges().getFirst().reasonCode());
        assertEquals("item-2", plan.flaggedChanges().getFirst().rmItemId());
    }

    @Test
    void productSwapSameIdOrOneRemovedPlusOneAddedNeverAppliesAndDetectsTemplateOrDynamicWipe() {
        // 1. Same rmItemId with different name, bare -> PRODUCT_SWAP_REQUIRES_CONFIRMATION
        ProductionScSnapshot bareSnapshot = RmRevisionPlanner.buildSnapshot(
                UUID.randomUUID(), "rm-sc-1", "SC-100", "PO-100", false,
                List.of(plainRow("Bracket", 10, "item-1", false, false, false)));
        RmScContractPayload sameIdSwap = payload("rm-sc-1", "SC-100", "PO-100", "APPROVED", 2L, List.of(
                item("item-1", "Flange", "10", false, false)));

        ApplyPlan barePlan = RmRevisionPlanner.plan(bareSnapshot, sameIdSwap, Map.of(), rmScDiff, splitter);
        assertTrue(barePlan.appliedChanges().isEmpty());
        assertEquals(RmAttentionReasonCode.PRODUCT_SWAP_REQUIRES_CONFIRMATION,
                barePlan.flaggedChanges().getFirst().reasonCode());

        // 2. 1 removed + 1 added with different name and dynamic values -> TEMPLATE_OR_DYNAMIC_VALUES_WIPE_REQUIRED
        ProductionScSnapshot dynSnapshot = RmRevisionPlanner.buildSnapshot(
                UUID.randomUUID(), "rm-sc-1", "SC-100", "PO-100", false,
                List.of(plainRow("Bracket", 10, "item-1", false, false, true)));
        RmScContractPayload addRemoveSwap = payload("rm-sc-1", "SC-100", "PO-100", "APPROVED", 2L, List.of(
                item("item-99", "Flange", "10", false, false)));

        ApplyPlan dynPlan = RmRevisionPlanner.plan(dynSnapshot, addRemoveSwap, Map.of(), rmScDiff, splitter);
        assertTrue(dynPlan.appliedChanges().isEmpty());
        assertEquals(RmAttentionReasonCode.TEMPLATE_OR_DYNAMIC_VALUES_WIPE_REQUIRED,
                dynPlan.flaggedChanges().getFirst().reasonCode());
    }

    @Test
    void relinkPreStartAppliesWhenSameNormalizedNameAndCompatibleSetHalves() {
        ProductionScSnapshot snapshot = RmRevisionPlanner.buildSnapshot(
                UUID.randomUUID(), "rm-sc-1", "SC-100", "PO-100", false,
                List.of(plainRow("Bracket", 10, "old-id", false, true, false)));
        RmScContractPayload incoming = payload("rm-sc-1", "SC-100", "PO-100", "APPROVED", 2L, List.of(
                item("new-id", "  bracket  ", "14", false, false)));

        ApplyPlan plan = RmRevisionPlanner.plan(snapshot, incoming, Map.of(), rmScDiff, splitter);
        assertTrue(plan.flaggedChanges().isEmpty());
        assertEquals(2, plan.appliedChanges().size());
        ApplyRelink relink = assertInstanceOf(ApplyRelink.class, plan.appliedChanges().get(0));
        assertEquals("old-id", relink.storedGroup().rmItemId());
        assertEquals("new-id", relink.newRmItemId());
        ApplyQuantityUpdate qty = assertInstanceOf(ApplyQuantityUpdate.class, plan.appliedChanges().get(1));
        assertEquals("new-id", qty.effectiveRmItemId());
        assertEquals(14, qty.newTotalQuantity());
    }

    @Test
    void extensionMismatchAndConflictWithDynamicValuesNeverApply() {
        ProductionScSnapshot snapshot = RmRevisionPlanner.buildSnapshot(
                UUID.randomUUID(), "rm-sc-1", "SC-100", "PO-100", false,
                List.of(plainRow("Bracket", 10, "item-1", false, false, true)));
        Map<String, ProductMasterInfo> masterMap = Map.of(
                ProductNameNormalizer.normalize("Bracket"),
                new ProductMasterInfo(UUID.randomUUID(), "Bracket", true, false, true));

        RmScContractPayload extTrueIncoming = payload("rm-sc-1", "SC-100", "PO-100", "APPROVED", 2L, List.of(
                item("item-1", "Bracket", "10", false, true)));
        ApplyPlan conflictPlan = RmRevisionPlanner.plan(snapshot, extTrueIncoming, masterMap, rmScDiff, splitter);
        assertTrue(conflictPlan.appliedChanges().isEmpty());
        assertEquals(RmAttentionReasonCode.EXTENSION_CONFLICT_WITH_DYNAMIC_VALUES,
                conflictPlan.flaggedChanges().getFirst().reasonCode());

        ProductionScSnapshot extSnapshot = RmRevisionPlanner.buildSnapshot(
                UUID.randomUUID(), "rm-sc-1", "SC-100", "PO-100", false,
                List.of(plainRow("Spacer", 10, "item-2", true, false, false)));
        RmScContractPayload extFalseIncoming = payload("rm-sc-1", "SC-100", "PO-100", "APPROVED", 2L, List.of(
                item("item-2", "Spacer", "10", false, false)));
        ApplyPlan mismatchPlan = RmRevisionPlanner.plan(extSnapshot, extFalseIncoming, Map.of(), rmScDiff, splitter);
        assertTrue(mismatchPlan.appliedChanges().isEmpty());
        assertEquals(RmAttentionReasonCode.EXTENSION_MISMATCH, mismatchPlan.flaggedChanges().getFirst().reasonCode());
    }

    @Test
    void setFlagChangesAutoConvertBarePlainPreStartAndFlagWipeOrSetBack() {
        // 1. Bare plain -> RM isSet=true -> auto-convert
        ProductionScSnapshot barePlain = RmRevisionPlanner.buildSnapshot(
                UUID.randomUUID(), "rm-sc-1", "SC-100", "PO-100", false,
                List.of(plainRow("Coupler", 10, "item-1", false, false, false)));
        RmScContractPayload toSet = payload("rm-sc-1", "SC-100", "PO-100", "APPROVED", 2L, List.of(
                item("item-1", "Coupler", "12", true, false)));
        ApplyPlan convertPlan = RmRevisionPlanner.plan(barePlain, toSet, Map.of(), rmScDiff, splitter);
        assertTrue(convertPlan.flaggedChanges().isEmpty());
        ApplyAutoConvertToSet conv = assertInstanceOf(ApplyAutoConvertToSet.class, convertPlan.appliedChanges().getFirst());
        assertEquals(12, conv.newTotalQuantity());
        assertEquals(2, conv.splitLines().size());

        // 2. Plain with template -> RM isSet=true -> TEMPLATE_OR_DYNAMIC_VALUES_WIPE_REQUIRED
        ProductionScSnapshot tplPlain = RmRevisionPlanner.buildSnapshot(
                UUID.randomUUID(), "rm-sc-1", "SC-100", "PO-100", false,
                List.of(plainRow("Coupler", 10, "item-1", false, true, false)));
        ApplyPlan wipeFlag = RmRevisionPlanner.plan(tplPlain, toSet, Map.of(), rmScDiff, splitter);
        assertTrue(wipeFlag.appliedChanges().isEmpty());
        assertEquals(RmAttentionReasonCode.TEMPLATE_OR_DYNAMIC_VALUES_WIPE_REQUIRED,
                wipeFlag.flaggedChanges().getFirst().reasonCode());

        // 3. Set pair -> RM explicit isSet=false -> PRODUCT_SWAP_REQUIRES_CONFIRMATION
        ProductionScSnapshot setPair = RmRevisionPlanner.buildSnapshot(
                UUID.randomUUID(), "rm-sc-1", "SC-100", "PO-100", false,
                List.of(
                        setRow("Coupler hm", 6, "item-1", SetHalf.HM, false, false, false),
                        setRow("Coupler lm", 6, "item-1", SetHalf.LM, false, false, false)));
        RmScContractPayload explicitFalse = payload("rm-sc-1", "SC-100", "PO-100", "APPROVED", 2L, List.of(
                item("item-1", "Coupler", "12", false, false)));
        ApplyPlan setBack = RmRevisionPlanner.plan(setPair, explicitFalse, Map.of(), rmScDiff, splitter);
        assertTrue(setBack.appliedChanges().isEmpty());
        assertEquals(RmAttentionReasonCode.PRODUCT_SWAP_REQUIRES_CONFIRMATION,
                setBack.flaggedChanges().getFirst().reasonCode());
    }

    @Test
    void partialApplyAppliesSafeItemsWhileFlaggingBadItems() {
        ProductionScSnapshot snapshot = RmRevisionPlanner.buildSnapshot(
                UUID.randomUUID(), "rm-sc-1", "SC-100", "PO-100", false,
                List.of(
                        plainRow("Bracket", 10, "item-1", false, false, false),
                        plainRow("OldPlate", 8, "item-2", false, false, false)));
        RmScContractPayload incoming = payload("rm-sc-1", "SC-100", "PO-100", "APPROVED", 2L, List.of(
                item("item-1", "Bracket", "20", false, false),
                item("item-2", "NewPlate", "8", false, false)));

        ApplyPlan plan = RmRevisionPlanner.plan(snapshot, incoming, Map.of(), rmScDiff, splitter);
        assertEquals(1, plan.appliedChanges().size());
        assertInstanceOf(ApplyQuantityUpdate.class, plan.appliedChanges().getFirst());
        assertEquals(1, plan.flaggedChanges().size());
        assertEquals(RmAttentionReasonCode.PRODUCT_SWAP_REQUIRES_CONFIRMATION,
                plan.flaggedChanges().getFirst().reasonCode());
    }

    @Test
    void identityChangeDraftRejectedAndHeaderOnlyFollowQ1AndQ6() {
        ProductionScSnapshot snapshot = RmRevisionPlanner.buildSnapshot(
                UUID.randomUUID(), "rm-sc-1", "SC-100", "PO-100", false,
                List.of(plainRow("Bracket", 10, "item-1", false, false, false)));

        // Identity change
        RmScContractPayload changedId = payload("rm-sc-1", "SC-999", "PO-100", "APPROVED", 2L, List.of(
                item("item-1", "Bracket", "10", false, false)));
        ApplyPlan idPlan = RmRevisionPlanner.plan(snapshot, changedId, Map.of(), rmScDiff, splitter);
        assertTrue(idPlan.appliedChanges().isEmpty());
        assertEquals(RmAttentionReasonCode.RM_SC_IDENTITY_CHANGED, idPlan.flaggedChanges().getFirst().reasonCode());

        // Returned to REJECTED
        RmScContractPayload rejected = payload("rm-sc-1", "SC-100", "PO-100", "REJECTED", 2L, List.of(
                item("item-1", "Bracket", "25", false, false)));
        ApplyPlan rejPlan = RmRevisionPlanner.plan(snapshot, rejected, Map.of(), rmScDiff, splitter);
        assertTrue(rejPlan.appliedChanges().isEmpty());
        assertEquals(RmAttentionReasonCode.RM_SC_REJECTED, rejPlan.flaggedChanges().getFirst().reasonCode());

        // Header-only (e.g., status change with identical items)
        RmScContractPayload headerOnly = payload("rm-sc-1", "SC-100", "PO-100", "IN_PROGRESS", 2L, List.of(
                item("item-1", "Bracket", "10", false, false)));
        ApplyPlan headerPlan = RmRevisionPlanner.plan(snapshot, headerOnly, Map.of(), rmScDiff, splitter);
        assertTrue(headerPlan.headerOnly());
        assertFalse(headerPlan.hasApplied());
        assertFalse(headerPlan.hasFlagged());
    }

    @Test
    void postStartNeverAppliesEvenRelinksAndProducesProposalFlags() {
        ProductionScSnapshot started = RmRevisionPlanner.buildSnapshot(
                UUID.randomUUID(), "rm-sc-1", "SC-100", "PO-100", true,
                List.of(plainRow("Bracket", 10, "old-id", false, false, false)));
        RmScContractPayload incoming = payload("rm-sc-1", "SC-100", "PO-100", "APPROVED", 4L, List.of(
                item("new-id", "Bracket", "15", false, false),
                item("item-2", "Bolt", "5", false, false)));

        ApplyPlan plan = RmRevisionPlanner.plan(started, incoming, Map.of(), rmScDiff, splitter);
        assertFalse(plan.headerOnly());
        assertTrue(plan.postStartProposal());
        assertTrue(plan.appliedChanges().isEmpty());
        assertFalse(plan.flaggedChanges().isEmpty());
        assertTrue(plan.flaggedChanges().stream()
                .allMatch(f -> f.reasonCode() == RmAttentionReasonCode.POST_START_REVISION_PROPOSAL));
    }

    private static StoredScProductRow plainRow(
            String name, int qty, String rmItemId, boolean ext, boolean tpl, boolean dyn) {
        return new StoredScProductRow(UUID.randomUUID(), UUID.randomUUID(), name, qty, rmItemId, null, ext, tpl, dyn);
    }

    private static StoredScProductRow setRow(
            String name, int qty, String rmItemId, SetHalf half, boolean ext, boolean tpl, boolean dyn) {
        return new StoredScProductRow(UUID.randomUUID(), UUID.randomUUID(), name, qty, rmItemId, half, ext, tpl, dyn);
    }

    private static RmScContractItem item(String rmItemId, String partName, String qty, Boolean isSet, boolean isExt) {
        return new RmScContractItem(
                rmItemId, null, partName, null, null, null, null,
                new BigDecimal(qty), null, isSet, isExt, null);
    }

    private static RmScContractPayload payload(
            String rmScId, String scNum, String poNum, String status, Long version, List<RmScContractItem> items) {
        return new RmScContractPayload(
                rmScId, scNum, poNum, "rm-po-1", status, version,
                Instant.parse("2026-12-01T00:00:00Z"),
                Instant.parse("2026-12-02T00:00:00Z"),
                null, null, null, 1, null, null, items);
    }
}
