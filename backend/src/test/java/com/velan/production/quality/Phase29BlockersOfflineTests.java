package com.velan.production.quality;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/**
 * Offline regression tests for the 4 Phase 29 production blockers listed in
 * {@code docs/phase-29/29.8-db-gate-plan.md} section 4.
 */
class Phase29BlockersOfflineTests {

    @Test
    void blocker1_returnDispositionUsesV017LiteralEverywhere() throws Exception {
        String content = Files.readString(Path.of(
                "src/main/java/com/velan/production/quality/internal/infrastructure/JdbcExceptionExecutionRepository.java"));
        assertFalse(content.contains("pd.disposition = 'RETURN'"),
                "Blocker 1: SQL must not compare pd.disposition = 'RETURN' (V017 requires RETURN_TO_EARLIER_OPERATION)");
        assertFalse(content.contains("'EXTRA_PROCESS', 'RETURN'"),
                "Blocker 1: SQL must not use 'RETURN' in IN list");
        assertFalse(content.contains("!\"RETURN\".equals"),
                "Blocker 1: Java disposition check must use RETURN_TO_EARLIER_OPERATION");
        assertTrue(content.contains("RETURN_TO_EARLIER_OPERATION"));
    }

    @Test
    void blocker2_extraProcessFailIncrementsPreviousExceptionAttemptNo() throws Exception {
        String content = Files.readString(Path.of(
                "src/main/java/com/velan/production/quality/internal/infrastructure/JdbcQcExceptionRepository.java"));
        int start = content.indexOf("createExceptionsForFailedPieceOperations");
        int end = content.indexOf("insertAttentionItemsForExceptions", start);
        String body = content.substring(start, end);

        assertTrue(body.contains("COALESCE((SELECT MAX(prev.attempt_no) FROM qc_exceptions prev WHERE prev.piece_id = po.piece_id), 0) + 1"),
                "Blocker 2: createExceptionsForFailedPieceOperations must increment previous exception attempt_no (Q29-11)");
        assertFalse(body.contains(",\n                       po.attempt_no,\n"),
                "Blocker 2: must not insert raw po.attempt_no (leaves extra-process FAIL at attempt_no = 1)");
    }

    @Test
    void blocker3_findNextPendingOperationsIgnoresSupersededAndResolvedByExtraAcrossAllAttempts() throws Exception {
        String content = Files.readString(Path.of(
                "src/main/java/com/velan/production/quality/internal/infrastructure/JdbcQcExecutionRepository.java"));
        int start = content.indexOf("findNextPendingOperationsForPieces");
        int end = content.indexOf("findPiecesWithUnresolvedOperations", start);
        String body = content.substring(start, end);

        assertFalse(body.contains("prev_po.attempt_no = 1"),
                "Blocker 3: must not restrict prev_po to attempt_no = 1");
        assertTrue(body.contains("'SUPERSEDED'"),
                "Blocker 3: prev_po.status NOT IN must exclude SUPERSEDED");
        assertTrue(body.contains("'RESOLVED_BY_EXTRA'"),
                "Blocker 3: prev_po.status NOT IN must exclude RESOLVED_BY_EXTRA");
    }

    @Test
    void blocker4_materialGateReadyFirstPendingDoesNotSkipRewoundStepToStepTwo() throws Exception {
        String content = Files.readString(Path.of(
                "src/main/java/com/velan/production/order/internal/infrastructure/JdbcMaterialGateRepository.java"));
        int start = content.indexOf("readyFirstPendingOperations");
        int end = content.indexOf("existsStartedOperationForProducts", start);
        String body = content.substring(start, end);

        int cteEnd = body.indexOf("UPDATE piece_operations");
        String cte = body.substring(0, cteEnd);
        String update = body.substring(cteEnd);

        assertFalse(cte.contains("po.attempt_no = 1"),
                "Blocker 4: first_ops CTE must not filter po.attempt_no = 1 (otherwise rewound step 1 attempt 2 is skipped)");
        assertTrue(cte.contains("po.attempt_no DESC"),
                "Blocker 4: first_ops CTE must order by po.attempt_no DESC");
        assertTrue(update.contains("f.attempt_no = 1"),
                "Blocker 4: outer UPDATE must guard f.attempt_no = 1 so rewound pieces are not readied");
    }
}
