package com.velan.production.order.internal.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velan.production.integration.api.RmScContractDtos.RmScContractItem;
import com.velan.production.integration.api.RmScContractDtos.RmScContractPayload;
import com.velan.production.order.internal.domain.RmAttentionReasonCode;
import com.velan.production.order.internal.domain.SetHalf;
import com.velan.production.order.internal.domain.SetProductOrigin;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class RmIntakeValidatorTests {

        private final RmIntakeValidator validator = new RmIntakeValidator(new SetProductSplitter());

        @Test
        void acceptsValidPlainSetExtensionAndMissingIsSetDefaultsToNotSet() {
                RmScContractPayload payload = sc(
                                "rm-sc-1", "SC-2579", "PO-1", "SUBMITTED",
                                List.of(
                                                item("item-1", "APG", new BigDecimal("50.000"), false, false),
                                                item("item-2", "SRG", new BigDecimal("100.000"), true, false),
                                                item("item-3", "Ext Sleeve", new BigDecimal("20"), null, true)));

                RmIntakeValidator.ValidationResult res = validator.validate(payload);

                assertTrue(res.accepted());
                assertTrue(res.flags().isEmpty());
                assertEquals(5, res.expandedLines().size());

                assertEquals("Valve", res.expandedLines().get(0).productName());
                assertEquals("APG", res.expandedLines().get(1).productName());
                assertEquals(50, res.expandedLines().get(1).quantity());
                assertNull(res.expandedLines().get(1).setHalf());
                assertEquals(SetProductOrigin.PLAIN, res.expandedLines().get(1).origin());

                assertEquals("SRG hm", res.expandedLines().get(2).productName());
                assertEquals(50, res.expandedLines().get(2).quantity());
                assertEquals(SetHalf.HM, res.expandedLines().get(2).setHalf());
                assertEquals(SetProductOrigin.SET_HM, res.expandedLines().get(2).origin());

                assertEquals("SRG lm", res.expandedLines().get(3).productName());
                assertEquals(50, res.expandedLines().get(3).quantity());
                assertEquals(SetHalf.LM, res.expandedLines().get(3).setHalf());
                assertEquals(SetProductOrigin.SET_LM, res.expandedLines().get(3).origin());

                assertEquals("Ext Sleeve", res.expandedLines().get(4).productName());
                assertFalse(res.expandedLines().get(4).isSetSource());
                assertNull(res.expandedLines().get(4).setHalf());
        }

        @Test
        void rejectsNullOrBlankPartNameWholeScFlagged() {
                RmScContractPayload payload = sc(
                                "rm-sc-2", "SC-2", "PO-1", "SUBMITTED",
                                List.of(
                                                item("item-1", "APG", new BigDecimal("10"), false, false),
                                                new RmScContractItem("item-2", "PRD 2", "  ", "SS316", null, null, null,
                                                                new BigDecimal("10"), null, false, null)));

                RmIntakeValidator.ValidationResult res = validator.validate(payload);
                assertFalse(res.accepted());
                assertTrue(res.expandedLines().isEmpty());
                assertTrue(hasFlag(res, RmAttentionReasonCode.BLANK_PART_NAME));
        }

        @Test
        void rejectsMissingRmScIdBlankPoOrScAndUnknownStatus() {
                RmScContractPayload missingId = sc(null, "SC-3", "PO-1", "SUBMITTED",
                                List.of(item("i1", "APG", new BigDecimal("5"), false, false)));
                assertFlag(missingId, RmAttentionReasonCode.MISSING_RM_SC_ID);

                RmScContractPayload blankSc = sc("rm-sc-3", " ", "PO-1", "SUBMITTED",
                                List.of(item("i1", "APG", new BigDecimal("5"), false, false)));
                assertFlag(blankSc, RmAttentionReasonCode.BLANK_SC_NUMBER);

                RmScContractPayload blankPo = sc("rm-sc-3", "SC-3", " ", "SUBMITTED",
                                List.of(item("i1", "APG", new BigDecimal("5"), false, false)));
                assertFlag(blankPo, RmAttentionReasonCode.BLANK_PO_NUMBER);

                RmScContractPayload badStatus = sc("rm-sc-3", "SC-3", "PO-1", "WEIRD_STATUS",
                                List.of(item("i1", "APG", new BigDecimal("5"), false, false)));
                assertFlag(badStatus, RmAttentionReasonCode.UNKNOWN_RM_STATUS);
        }

        @Test
        void rejectsFractionalNonPositiveOverMaxAndInvalidSetQuantities() {
                assertFlag(sc("rm-1", "SC-1", "PO-1", "SUBMITTED",
                                List.of(item("i1", "APG", new BigDecimal("4.5"), false, false))),
                                RmAttentionReasonCode.FRACTIONAL_QUANTITY);

                assertFlag(sc("rm-1", "SC-1", "PO-1", "SUBMITTED",
                                List.of(item("i1", "APG", BigDecimal.ZERO, false, false))),
                                RmAttentionReasonCode.NON_POSITIVE_QUANTITY);

                assertFlag(sc("rm-1", "SC-1", "PO-1", "SUBMITTED",
                                List.of(item("i1", "APG", new BigDecimal("151"), false, false))),
                                RmAttentionReasonCode.QUANTITY_EXCEEDS_MAX);

                assertFlag(sc("rm-1", "SC-1", "PO-1", "SUBMITTED",
                                List.of(item("i1", "SRG", new BigDecimal("15"), true, false))),
                                RmAttentionReasonCode.SET_QUANTITY_INVALID);

                assertFlag(sc("rm-1", "SC-1", "PO-1", "SUBMITTED",
                                List.of(item("i1", "SRG", new BigDecimal("302"), true, false))),
                                RmAttentionReasonCode.SET_QUANTITY_INVALID);
        }

        @Test
        void rejectsHmLmSuffixedSetNameDuplicateNamesAndOver16ProductsAfterSplit() {
                assertFlag(sc("rm-1", "SC-1", "PO-1", "SUBMITTED",
                                List.of(item("i1", "SRG hm", new BigDecimal("20"), true, false))),
                                RmAttentionReasonCode.SET_NAME_ALREADY_SUFFIXED);

                assertFlag(sc("rm-1", "SC-1", "PO-1", "SUBMITTED",
                                List.of(
                                                item("i1", "APG Flange", new BigDecimal("10"), false, false),
                                                item("i2", "apgflange", new BigDecimal("12"), false, false))),
                                RmAttentionReasonCode.DUPLICATE_PRODUCT_IN_SC);

                // Collision between split "SRG hm" and plain "SRG hm"
                assertFlag(sc("rm-1", "SC-1", "PO-1", "SUBMITTED",
                                List.of(
                                                item("i1", "SRG", new BigDecimal("20"), true, false),
                                                item("i2", "srg  hm", new BigDecimal("5"), false, false))),
                                RmAttentionReasonCode.DUPLICATE_PRODUCT_IN_SC);

                // 9 set items -> 18 products > 16
                List<RmScContractItem> nineSets = new ArrayList<>();
                for (int i = 1; i <= 9; i++) {
                        nineSets.add(item("i-" + i, "SRG-" + i, new BigDecimal("10"), true, false));
                }
                assertFlag(sc("rm-1", "SC-1", "PO-1", "SUBMITTED", nineSets),
                                RmAttentionReasonCode.PRODUCT_CAP_EXCEEDED);
        }

        @Test
        void doesNotAddPhantomUnsplitRowForEvenSetScs() {
                RmScContractPayload exactNameSet = new RmScContractPayload(
                                "rm-set-6", "SC-R2-SET-6", "PO-1", "po-uuid", "SUBMITTED", 1L,
                                Instant.parse("2026-12-30T10:00:00Z"),
                                Instant.parse("2026-12-30T10:00:00Z"),
                                "R2 Valve Set Six", null, null, 6, null, null,
                                List.of(item("item-s6", "R2 Valve Set Six", new BigDecimal("6"), true, false)));
                RmIntakeValidator.ValidationResult res1 = validator.validate(exactNameSet);
                assertTrue(res1.accepted());
                assertEquals(2, res1.expandedLines().size());
                assertEquals("R2 Valve Set Six hm", res1.expandedLines().get(0).productName());
                assertEquals(3, res1.expandedLines().get(0).quantity());
                assertEquals(SetHalf.HM, res1.expandedLines().get(0).setHalf());
                assertEquals("R2 Valve Set Six lm", res1.expandedLines().get(1).productName());
                assertEquals(3, res1.expandedLines().get(1).quantity());
                assertEquals(SetHalf.LM, res1.expandedLines().get(1).setHalf());

                RmScContractPayload labeledHeaderSet = new RmScContractPayload(
                                "rm-set-even", "SC-E2E-SET-EVEN-001", "PO-1", "po-uuid", "SUBMITTED", 1L,
                                Instant.parse("2026-12-30T10:00:00Z"),
                                Instant.parse("2026-12-30T10:00:00Z"),
                                "5/8 Body Set (Even)", null, null, 2, null, null,
                                List.of(item("item-se", "5/8 Body Set", new BigDecimal("4"), true, false)));
                RmIntakeValidator.ValidationResult res2 = validator.validate(labeledHeaderSet);
                assertTrue(res2.accepted());
                assertEquals(2, res2.expandedLines().size());
                assertEquals("5/8 Body Set hm", res2.expandedLines().get(0).productName());
                assertEquals(2, res2.expandedLines().get(0).quantity());
                assertEquals("5/8 Body Set lm", res2.expandedLines().get(1).productName());
                assertEquals(2, res2.expandedLines().get(1).quantity());
        }

        private void assertFlag(RmScContractPayload payload, RmAttentionReasonCode expected) {
                RmIntakeValidator.ValidationResult res = validator.validate(payload);
                assertFalse(res.accepted());
                assertTrue(res.expandedLines().isEmpty());
                assertTrue(hasFlag(res, expected),
                                "Expected flag " + expected + " but got " + res.flags());
        }

        private static boolean hasFlag(RmIntakeValidator.ValidationResult res, RmAttentionReasonCode expected) {
                return res.flags().stream().anyMatch(f -> f.reasonCode() == expected);
        }

        private static RmScContractPayload sc(
                        String rmScId, String scNumber, String poNumber, String status, List<RmScContractItem> items) {
                return new RmScContractPayload(
                                rmScId, scNumber, poNumber, "po-uuid", status, 1L,
                                Instant.parse("2026-12-02T10:00:00Z"),
                                Instant.parse("2026-12-02T10:00:00Z"),
                                "Valve", null, null, 1, null, null, items);
        }

        private static RmScContractItem item(
                        String rmItemId, String partName, BigDecimal qty, Boolean isSet, boolean isExt) {
                return new RmScContractItem(
                                rmItemId, "PRD 001", partName, "SS316", "F316", "100mm", "KG",
                                qty, BigDecimal.ONE, isSet, null);
        }
}
