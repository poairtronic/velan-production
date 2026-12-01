package com.velan.production.engineering.internal.domain;

import com.velan.production.shared.error.BusinessRuleException;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProcessTemplateDomainTests {

    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");

    @Test
    void draftCreationAndLifecycleTransitionsFollowOwnerRules() {
        ProcessTemplate draft = ProcessTemplate.createDraft(
                UUID.randomUUID(), "TPL-01", "  APG Jet Press  ", "  ", NOW);
        assertEquals(ProcessTemplateStatus.DRAFT, draft.status());
        assertFalse(draft.active());
        assertEquals("APG Jet Press", draft.name());
        assertNull(draft.description());
        assertEquals(0L, draft.version());

        // Cannot activate with 0 steps or inactive operation
        assertThrows(BusinessRuleException.class, () -> draft.activate(0, true, NOW));
        assertThrows(BusinessRuleException.class, () -> draft.activate(3, false, NOW));
        // Cannot deactivate a draft
        assertThrows(BusinessRuleException.class, () -> draft.deactivate(NOW));

        // Activate with >= 1 active step
        ProcessTemplate active = draft.activate(3, true, NOW.plusSeconds(10));
        assertEquals(ProcessTemplateStatus.ACTIVE, active.status());
        assertTrue(active.active());
        assertEquals(1L, active.version());

        // Cannot activate or reactivate an already active template
        assertThrows(BusinessRuleException.class, () -> active.activate(3, true, NOW));
        assertThrows(BusinessRuleException.class, () -> active.reactivate(3, true, NOW));

        // Deactivate ACTIVE -> INACTIVE
        ProcessTemplate inactive = active.deactivate(NOW.plusSeconds(20));
        assertEquals(ProcessTemplateStatus.INACTIVE, inactive.status());
        assertFalse(inactive.active());
        assertEquals(2L, inactive.version());

        // Reactivate INACTIVE -> ACTIVE requires >= 1 step and all operations active
        assertThrows(BusinessRuleException.class, () -> inactive.reactivate(0, true, NOW));
        assertThrows(BusinessRuleException.class, () -> inactive.reactivate(3, false, NOW));
        ProcessTemplate reactivated = inactive.reactivate(3, true, NOW.plusSeconds(30));
        assertEquals(ProcessTemplateStatus.ACTIVE, reactivated.status());
        assertTrue(reactivated.active());
        assertEquals(3L, reactivated.version());
    }

    @Test
    void cloneAsDraftProducesFreshDraftAndStepValidatesOperation() {
        ProcessTemplate active = ProcessTemplate.createDraft(
                UUID.randomUUID(), "TPL-01", "APG Jet Press", "Desc", NOW)
                .activate(2, true, NOW.plusSeconds(5));

        UUID cloneId = UUID.randomUUID();
        ProcessTemplate clone = active.cloneAsDraft(cloneId, "TPL-02", "APG Jet Press Copy", null, NOW.plusSeconds(15));
        assertNotEquals(active.id(), clone.id());
        assertEquals(ProcessTemplateStatus.DRAFT, clone.status());
        assertFalse(clone.active());
        assertEquals(0L, clone.version());
        assertEquals("Desc", clone.description());

        UUID opId = UUID.randomUUID();
        ProcessTemplateStep step = ProcessTemplateStep.ofOperation(UUID.randomUUID(), cloneId, 1, opId);
        assertEquals(TemplateNodeType.OPERATION, step.nodeType());
        assertEquals(opId, step.operationId());

        assertThrows(BusinessRuleException.class,
                () -> ProcessTemplateStep.ofOperation(UUID.randomUUID(), cloneId, 0, opId));
        assertThrows(BusinessRuleException.class,
                () -> ProcessTemplateStep.ofOperation(UUID.randomUUID(), cloneId, 1, null));
        assertThrows(BusinessRuleException.class,
                () -> new ProcessTemplateStep(UUID.randomUUID(), cloneId, 1, TemplateNodeType.DESIGN, opId));
    }
}
