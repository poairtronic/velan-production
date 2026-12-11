package com.velan.production.shared.persistence;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PieceOperationSqlAuditTests {

    record AllowListEntry(String queryName, String reason) {
    }

    private static final Map<String, AllowListEntry> ALLOW_LIST = Map.of(
            "JdbcTemplateApplyRepository.java", new AllowListEntry(
                    "applyTemplateToProduct / deleteUnlockedSteps",
                    "Product-level template apply; filters po.status <> 'PENDING' and operates on unscoped source_template_id steps"),
            "JdbcWorklistRepository.java", new AllowListEntry(
                    "findOperatorWorklist / findQcWorklist / findBoardSteps",
                    "Piece-op queries filter explicit active status (READY, QC_PENDING, QC_IN_PROGRESS); board queries filter spts.scoped_piece_id IS NULL"),
            "JdbcImportBatchRepository.java", new AllowListEntry(
                    "importDynamicValues",
                    "Product-level tolerance import on unscoped sc_product_template_steps"),
            "JdbcMaterialGateRepository.java", new AllowListEntry(
                    "releaseFirstOperations / hasStartedOperations / revokeReadyOperations",
                    "Filters explicit status = 'PENDING' AND attempt_no = 1, status NOT IN ('PENDING','READY'), or status = 'READY'"),
            "JdbcQcExceptionRepository.java", new AllowListEntry(
                    "loadFailedPieceOpContexts / lockExceptionForDecision",
                    "Joins piece_operations by primary key po.id = qe.piece_operation_id")
    );

    @Test
    void predicatesHelperConstantsAreNonBlank() {
        assertEquals("po.status <> 'SUPERSEDED'", PieceOperationSqlPredicates.NOT_SUPERSEDED_PO);
        assertEquals("prev_po.status <> 'SUPERSEDED'", PieceOperationSqlPredicates.NOT_SUPERSEDED_PREV_PO);
        assertEquals("s.scoped_piece_id IS NULL", PieceOperationSqlPredicates.UNSCOPED_STEP_S);
        assertEquals("spts.scoped_piece_id IS NULL", PieceOperationSqlPredicates.UNSCOPED_STEP_SPTS);
    }

    @Test
    void allowListRejectsGenericReasons() {
        assertTrue(isSpecificReason(ALLOW_LIST.get("JdbcQcExceptionRepository.java").reason()));
        assertFalse(isSpecificReason("allow-listed"));
        assertFalse(isSpecificReason("safe query"));
    }

    @Test
    void rejectAndRestartRepositoryWritesAreBoundToRequestIds() throws IOException {
        Path repo = Path.of("src/main/java/com/velan/production/quality/internal/infrastructure/JdbcExceptionExecutionRepository.java");
        String content = Files.readString(repo);
        int idx = content.indexOf("executeRejectAndRestartBulkWithContext");
        assertTrue(idx > 0, "executeRejectAndRestartBulkWithContext must exist");
        String methodBody = content.substring(idx);
        assertTrue(methodBody.contains("WHERE qe.id = ANY(?)"), "Reject/cancel updates must bind to qe.id = ANY(?)");
        assertTrue(methodBody.contains("WHERE qe.id = m.ex_id"), "qc_exceptions update must bind to request exception ids");
        assertTrue(methodBody.contains("spts.scoped_piece_id IS NULL"), "Replacement ops must copy unscoped template steps only");
        assertFalse(methodBody.contains("outbox_events"), "Phase 30 must not write outbox_events");
    }

    @Test
    void completionAndWorklistRepositoriesExcludeRejectedPieces() throws IOException {
        String opExec = Files.readString(Path.of(
                "src/main/java/com/velan/production/execution/internal/infrastructure/JdbcOperatorExecutionRepository.java"));
        assertTrue(opExec.contains("pc.status NOT IN ('REJECTED', 'CANCELLED')"),
                "areAllPieceOperationsQcCompleted must exclude REJECTED and CANCELLED pieces");

        String worklist = Files.readString(Path.of(
                "src/main/java/com/velan/production/execution/internal/infrastructure/JdbcWorklistRepository.java"));
        assertTrue(worklist.contains("NOT IN ('REJECTED', 'CANCELLED', 'AWAITING_REPLACEMENT_RELEASE')"),
                "QC worklist and PM board must exclude REJECTED, CANCELLED, and AWAITING_REPLACEMENT_RELEASE");
    }

    @Test
    void returnResumeQueriesBindToRequestOpIdsAndReturnDisposition() throws IOException {
        String content = Files.readString(Path.of(
                "src/main/java/com/velan/production/quality/internal/infrastructure/JdbcExceptionExecutionRepository.java"));
        int passIdx = content.indexOf("resolveReturnOnQcPass");
        int failIdx = content.indexOf("resolveReturnOnQcFail");
        assertTrue(passIdx > 0 && failIdx > passIdx);

        String passBody = content.substring(passIdx, failIdx);
        assertTrue(passBody.contains("WHERE passed_po.id = ANY(?)"));
        assertTrue(passBody.contains("failed_po.snapshot_step_id = passed_po.snapshot_step_id"));
        assertTrue(passBody.contains("pd.disposition = 'RETURN_TO_EARLIER_OPERATION'"));

        String failBody = content.substring(failIdx, content.indexOf("executeRejectAndRestartBulkWithContext", failIdx));
        assertTrue(failBody.contains("WHERE po.id = ANY(?)"));
        assertTrue(failBody.contains("pd.disposition = 'RETURN_TO_EARLIER_OPERATION'"));

        int extraBulkIdx = content.indexOf("executeExtraProcessBulk");
        assertTrue(extraBulkIdx > 0);
        String extraBulkBody = content.substring(extraBulkIdx, content.indexOf("findAwaitingAssignment", extraBulkIdx));
        assertTrue(extraBulkBody.contains("WHERE qe.id = ANY(?)"));
        assertTrue(extraBulkBody.contains("WHERE qe.id = m.ex_id"));

        int awaitAssignIdx = content.indexOf("findAwaitingAssignment");
        int awaitReplIdx = content.indexOf("findAwaitingReplacementRelease");
        String awaitingBody = content.substring(awaitAssignIdx, awaitReplIdx);
        assertTrue(awaitingBody.contains("po.status = 'READY'"));
        assertTrue(awaitingBody.contains("daily_priority_entries"));
        assertTrue(awaitingBody.contains("d.status = 'ACTIVE'"));

        String awaitReplBody = content.substring(awaitReplIdx);
        assertTrue(awaitReplBody.contains("rep.status = 'AWAITING_REPLACEMENT_RELEASE'"));
        assertTrue(awaitReplBody.contains("qe.status = 'EXECUTED'"));
    }

    @Test
    void operatorTargetQuantityExcludesSupersededAndRejectedPieces() throws IOException {
        String opExec = Files.readString(Path.of(
                "src/main/java/com/velan/production/execution/internal/infrastructure/JdbcOperatorExecutionRepository.java"));
        int idx = opExec.indexOf("countStartedOrCompletedForStep");
        String body = opExec.substring(idx, opExec.indexOf("isMachineAllowedForOperation", idx));
        assertTrue(body.contains("po.status <> 'SUPERSEDED'"));
        assertTrue(body.contains("pc.status NOT IN ('REJECTED', 'CANCELLED')"));
    }

    @Test
    void vendorPreviousOperationQueriesTreatBypassedAsResolvedAndExcludeSuperseded() throws IOException {
        String worklist = Files.readString(Path.of(
                "src/main/java/com/velan/production/execution/internal/infrastructure/JdbcWorklistRepository.java"));
        assertTrue(worklist.contains("'BYPASSED'"));
        assertTrue(worklist.contains("prev_po.status <> 'SUPERSEDED'"));

        String qcRepo = Files.readString(Path.of(
                "src/main/java/com/velan/production/quality/internal/infrastructure/JdbcQcExecutionRepository.java"));
        assertTrue(qcRepo.contains("prev_po.status <> 'SUPERSEDED'"));
        assertTrue(!qcRepo.contains("prev_po.attempt_no = 1"),
                "JdbcQcExecutionRepository must not hardcode prev_po.attempt_no = 1");

        String qcService = Files.readString(Path.of(
                "src/main/java/com/velan/production/quality/internal/application/QcExecutionService.java"));
        assertTrue(qcService.contains("\"BYPASSED\".equals(previousStatus)"));
        assertTrue(qcService.contains("\"CONCESSION_ACCEPTED\".equals(previousStatus)"));
        assertTrue(qcService.contains("\"RESOLVED_BY_EXTRA\".equals(previousStatus)"));

        String orderRepo = Files.readString(Path.of(
                "src/main/java/com/velan/production/order/internal/infrastructure/JdbcOrderRepository.java"));
        assertTrue(orderRepo.contains("'BYPASSED'"));
    }

    @Test
    void materialUnblockAndReplacementReleaseFilterScopedPieceId() throws IOException {
        String matGate = Files.readString(Path.of(
                "src/main/java/com/velan/production/order/internal/infrastructure/JdbcMaterialGateRepository.java"));
        assertTrue(matGate.contains("s.scoped_piece_id IS NULL OR s.scoped_piece_id = po.piece_id"));

        String replRel = Files.readString(Path.of(
                "src/main/java/com/velan/production/quality/internal/infrastructure/JdbcReplacementReleaseRepository.java"));
        assertTrue(replRel.contains("s.scoped_piece_id IS NULL OR s.scoped_piece_id = po.piece_id"));
    }

    @Test
    void listedRepositoriesFilterSupersededAndScopedStepsOrHaveSpecificAllowList() throws IOException {
        List<Path> repos = List.of(
                Path.of("src/main/java/com/velan/production/engineering/internal/infrastructure/JdbcTemplateApplyRepository.java"),
                Path.of("src/main/java/com/velan/production/execution/internal/infrastructure/JdbcDailyPriorityRepository.java"),
                Path.of("src/main/java/com/velan/production/execution/internal/infrastructure/JdbcOperatorExecutionRepository.java"),
                Path.of("src/main/java/com/velan/production/execution/internal/infrastructure/JdbcOperationControlRepository.java"),
                Path.of("src/main/java/com/velan/production/execution/internal/infrastructure/JdbcWorklistRepository.java"),
                Path.of("src/main/java/com/velan/production/order/internal/infrastructure/JdbcImportBatchRepository.java"),
                Path.of("src/main/java/com/velan/production/order/internal/infrastructure/JdbcMaterialGateRepository.java"),
                Path.of("src/main/java/com/velan/production/order/internal/infrastructure/JdbcOrderRepository.java"),
                Path.of("src/main/java/com/velan/production/quality/internal/infrastructure/JdbcExceptionExecutionRepository.java"),
                Path.of("src/main/java/com/velan/production/quality/internal/infrastructure/JdbcQcExceptionRepository.java"),
                Path.of("src/main/java/com/velan/production/quality/internal/infrastructure/JdbcQcExecutionRepository.java")
        );

        for (Path repo : repos) {
            String fileName = repo.getFileName().toString();
            String content = Files.readString(repo);
            AllowListEntry entry = ALLOW_LIST.get(fileName);

            if (content.contains("piece_operations")) {
                boolean hasSuperseded = content.contains("SUPERSEDED");
                boolean hasSpecificAllow = entry != null && isSpecificReason(entry.reason());
                assertTrue(
                        hasSuperseded || hasSpecificAllow,
                        fileName + " queries piece_operations without SUPERSEDED filter or specific allow-list reason");
            }

            if (content.contains("sc_product_template_steps")) {
                boolean hasScopedRule = content.contains("scoped_piece_id");
                boolean hasSpecificAllow = entry != null && isSpecificReason(entry.reason());
                assertTrue(
                        hasScopedRule || hasSpecificAllow,
                        fileName + " joins sc_product_template_steps without scoped_piece_id rule or specific allow-list reason");
            }
        }
    }

    private static boolean isSpecificReason(String reason) {
        if (reason == null || reason.isBlank()) {
            return false;
        }
        String lower = reason.toLowerCase();
        return lower.contains("status")
                || lower.contains("primary key")
                || lower.contains("po.id")
                || lower.contains("unscoped")
                || lower.contains("scoped_piece_id");
    }
}
