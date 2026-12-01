package com.velan.production.integration.internal.infrastructure;

import com.velan.production.integration.api.EcrReplacementIssueNotice;
import com.velan.production.integration.api.MaterialIssueNotice;
import com.velan.production.integration.api.SizeCardIntakeNotice;
import com.velan.production.integration.api.VendorReturnNotice;
import com.velan.production.integration.api.domain.EcrReplacementIssueStatus;
import com.velan.production.vendor.api.domain.VendorDcStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Deterministic in-memory fixture dataset for {@code app.integration.rm.mode=FAKE}.
 */
final class FakeRmFixtures {

    static final Instant FIXTURE_TIME = Instant.parse("2026-12-01T08:00:00Z");

    static final List<SizeCardIntakeNotice> SIZE_CARDS = List.of(
            new SizeCardIntakeNotice(
                    "rm-sc-2579",
                    "PO-2026-0730",
                    "SC-2579",
                    "CUST-VEL-01",
                    "Velan Industrial Flow",
                    "DRG-2579-REV2",
                    2,
                    FIXTURE_TIME,
                    List.of(
                            new SizeCardIntakeNotice.SizeCardIntakeItem(
                                    "rm-item-2579-1",
                                    "PN-ARG-01",
                                    "Flange",
                                    "Flange",
                                    "SS316",
                                    "A182-F316",
                                    "100mm",
                                    4),
                            new SizeCardIntakeNotice.SizeCardIntakeItem(
                                    "rm-item-2579-2",
                                    "PN-SPG-02",
                                    "Spindle",
                                    "Spindle",
                                    "SS410",
                                    "A276-410",
                                    "25mm",
                                    8))));

    static final List<MaterialIssueNotice> MATERIAL_ISSUES = List.of(
            new MaterialIssueNotice(
                    "rm-sc-2579",
                    "SC-2579",
                    "rm-item-2579-1",
                    "Flange",
                    true,
                    new BigDecimal("4.000"),
                    new BigDecimal("4.000"),
                    "MI-2026-001",
                    FIXTURE_TIME),
            new MaterialIssueNotice(
                    "rm-sc-2579",
                    "SC-2579",
                    "rm-item-2579-2",
                    "Spindle",
                    false,
                    BigDecimal.ZERO,
                    new BigDecimal("8.000"),
                    null,
                    null));

    static final List<EcrReplacementIssueNotice> ECR_ISSUES = List.of(
            new EcrReplacementIssueNotice(
                    "ecr-101",
                    "ECR-2026-0001",
                    "SC-2579",
                    "Flange",
                    1,
                    EcrReplacementIssueStatus.ISSUED,
                    FIXTURE_TIME),
            new EcrReplacementIssueNotice(
                    "ecr-102",
                    "ECR-2026-0002",
                    "SC-2579",
                    "Spindle",
                    1,
                    EcrReplacementIssueStatus.PENDING,
                    null));

    static final List<VendorReturnNotice> VENDOR_RETURNS = List.of(
            new VendorReturnNotice(
                    "rm-dc-101",
                    "SDC/2026/0101",
                    "SC-2579",
                    "rm-item-2579-1",
                    "Flange",
                    "VEND-HT-01",
                    "Precision Heat Treaters",
                    "Heat Treatment",
                    "HEAT-2026-A1",
                    4,
                    0,
                    VendorDcStatus.NOT_RECEIVED),
            new VendorReturnNotice(
                    "rm-dc-102",
                    "SDC/2026/0102",
                    "SC-2579",
                    "rm-item-2579-2",
                    "Spindle",
                    "VEND-GR-02",
                    "Apex Grinding Works",
                    "Cylindrical Grinding",
                    "HEAT-2026-B2",
                    8,
                    5,
                    VendorDcStatus.PARTIAL),
            new VendorReturnNotice(
                    "rm-dc-103",
                    "SDC/2026/0103",
                    "SC-2579",
                    "rm-item-2579-1",
                    "Flange",
                    "VEND-PL-03",
                    "Bright Coat Plating",
                    "Electroless Nickel Plating",
                    "HEAT-2026-C3",
                    4,
                    4,
                    VendorDcStatus.RECEIVED));

    private FakeRmFixtures() {
    }
}
