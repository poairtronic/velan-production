package com.velan.production.engineering.internal.application;

import com.velan.production.engineering.api.TemplateApplyPreviewResponse;
import com.velan.production.engineering.internal.domain.InProgressProductSnapshot;
import com.velan.production.engineering.internal.domain.InProgressProductSnapshot.ProductOpStep;
import com.velan.production.engineering.internal.domain.TemplateApplyVerdict;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TemplateApplyPieceGuardTests {

    @Test
    void skipsProductWithGeneratedPiecesAndReasonPiecesGenerated() {
        UUID templateId = UUID.randomUUID();
        UUID opId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID scProductId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();

        InProgressProductSnapshot withPieces = new InProgressProductSnapshot(
                scId,
                "SC-ACTIVE",
                scProductId,
                productId,
                "Body",
                List.of(new ProductOpStep(UUID.randomUUID(), 3, 1, opId, "OP1", false)),
                true);

        InProgressProductSnapshot draftWithoutPieces = new InProgressProductSnapshot(
                UUID.randomUUID(),
                "SC-DRAFT",
                UUID.randomUUID(),
                productId,
                "Body",
                List.of(new ProductOpStep(UUID.randomUUID(), 3, 1, opId, "OP1", false)),
                false);

        TemplateApplyService.Evaluation skipEval =
                TemplateApplyService.evaluateProduct(withPieces, List.of(opId));
        assertEquals(TemplateApplyVerdict.SKIPPED, skipEval.verdict());
        assertEquals("PIECES_GENERATED", skipEval.reason());

        TemplateApplyPreviewResponse preview = TemplateApplyService.buildPreview(
                templateId, 1L, List.of(opId), List.of(withPieces, draftWithoutPieces));
        assertEquals(2, preview.totalCount());
        assertEquals(1, preview.applicableCount());
        assertEquals(1, preview.skippedCount());
        assertEquals(TemplateApplyVerdict.SKIPPED, preview.items().get(0).verdict());
        assertEquals("PIECES_GENERATED", preview.items().get(0).reason());
        assertEquals(TemplateApplyVerdict.APPLICABLE, preview.items().get(1).verdict());
    }
}
