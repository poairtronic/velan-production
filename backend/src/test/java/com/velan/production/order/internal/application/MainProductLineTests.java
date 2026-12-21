package com.velan.production.order.internal.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.velan.production.integration.api.RmScContractDtos.RmScContractItem;
import com.velan.production.integration.api.RmScContractDtos.RmScContractPayload;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class MainProductLineTests {

    @Test
    void rmIntakeAddsMainProductWhenMissingFromRmItems() {
        RmIntakeValidator validator = new RmIntakeValidator();
        RmScContractItem sub = new RmScContractItem(
                "item-1", "PRD-1", "SRG 45 dia", "SS316", null, null, null,
                new BigDecimal("2"), BigDecimal.ONE, true, null);
        RmScContractPayload payload = new RmScContractPayload(
                "rm-sc-1", "SC-1", "PO-1", "rm-po-1", "SUBMITTED", 1L,
                Instant.parse("2026-12-21T00:00:00Z"), null, "APG 45 dia +/- 0.45", null,
                new BigDecimal("3"), 1, null, null, List.of(sub));

        RmIntakeValidator.ValidationResult result = validator.validate(payload);

        assertThat(result.accepted()).isTrue();
        assertThat(result.expandedLines()).hasSize(3);
        assertThat(result.expandedLines().getFirst().productName()).isEqualTo("APG 45 dia +/- 0.45");
        assertThat(result.expandedLines().getFirst().quantity()).isEqualTo(3);
    }

    @Test
    void rmIntakeDoesNotDuplicateMainProductWhenAlreadyInRmItems() {
        RmIntakeValidator validator = new RmIntakeValidator();
        RmScContractItem main = new RmScContractItem(
                "item-0", "PRD-0", "  apg 45 dia +/- 0.45 ", "SS316", null, null, null,
                new BigDecimal("3"), BigDecimal.ONE, false, null);
        RmScContractPayload payload = new RmScContractPayload(
                "rm-sc-2", "SC-2", "PO-2", "rm-po-2", "SUBMITTED", 1L,
                Instant.parse("2026-12-21T00:00:00Z"), null, "APG 45 dia +/- 0.45", null,
                new BigDecimal("3"), 1, null, null, List.of(main));

        RmIntakeValidator.ValidationResult result = validator.validate(payload);

        assertThat(result.accepted()).isTrue();
        assertThat(result.expandedLines()).hasSize(1);
    }
}
