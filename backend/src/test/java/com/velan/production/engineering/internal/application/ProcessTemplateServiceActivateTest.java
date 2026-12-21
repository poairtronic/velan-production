package com.velan.production.engineering.internal.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.velan.production.engineering.internal.domain.ProcessTemplate;
import com.velan.production.engineering.internal.domain.ProcessTemplateStatus;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ProcessTemplateServiceActivateTest {

    @Test
    void activateRejectsZeroSteps() {
        Instant now = Instant.parse("2026-12-21T06:00:00Z");
        ProcessTemplate draft = ProcessTemplate.createDraft(UUID.randomUUID(), "TPL-0", "Zero Step", null, now);

        assertThatThrownBy(() -> draft.activate(0, true, now))
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    void activateAcceptsOrderedSteps() {
        Instant now = Instant.parse("2026-12-21T06:00:00Z");
        ProcessTemplate draft = ProcessTemplate.createDraft(UUID.randomUUID(), "TPL-3", "Three Step", null, now);

        ProcessTemplate activated = draft.activate(3, true, now);

        assertThat(activated.status()).isEqualTo(ProcessTemplateStatus.ACTIVE);
    }
}
