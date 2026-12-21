package com.velan.production.order.internal.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.velan.production.integration.api.RmScContractDtos.RmScContractItem;
import com.velan.production.integration.api.RmScContractDtos.RmScContractPayload;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class ExtensionRemovalTests {

    @Test
    void rmIntakeValidatorIgnoresExtensionAndAcceptsNormalProduct() {
        RmIntakeValidator validator = new RmIntakeValidator();
        RmScContractItem item = new RmScContractItem(
                "item-1", "PRD-1", "APG 45 dia", "SS316", null, null, null,
                new BigDecimal("5"), BigDecimal.ONE, false, null);
        RmScContractPayload payload = new RmScContractPayload(
                "rm-sc-1", "SC-1", "PO-1", "rm-po-1", "SUBMITTED", 1L,
                Instant.parse("2026-12-21T00:00:00Z"), null, "APG 45 dia", null,
                BigDecimal.valueOf(5), 1, null, null, List.of(item));

        RmIntakeValidator.ValidationResult result = validator.validate(payload);

        assertThat(result.accepted()).isTrue();
        assertThat(result.expandedLines()).hasSize(1);
        assertThat(result.expandedLines().getFirst().productName()).isEqualTo("APG 45 dia");
    }

    @Test
    void importBatchScopedProductRowHasNoExtensionFlag() {
        assertThat(ImportBatchRepository.ScopedProductRow.class.getRecordComponents())
                .noneMatch(c -> c.getName().equals("isExtension"));
    }
}
