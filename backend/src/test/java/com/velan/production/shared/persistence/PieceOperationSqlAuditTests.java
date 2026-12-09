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
    void listedRepositoriesFilterSupersededAndScopedStepsOrHaveSpecificAllowList() throws IOException {
        List<Path> repos = List.of(
                Path.of("src/main/java/com/velan/production/engineering/internal/infrastructure/JdbcTemplateApplyRepository.java"),
                Path.of("src/main/java/com/velan/production/execution/internal/infrastructure/JdbcDailyPriorityRepository.java"),
                Path.of("src/main/java/com/velan/production/execution/internal/infrastructure/JdbcOperatorExecutionRepository.java"),
                Path.of("src/main/java/com/velan/production/execution/internal/infrastructure/JdbcWorklistRepository.java"),
                Path.of("src/main/java/com/velan/production/order/internal/infrastructure/JdbcImportBatchRepository.java"),
                Path.of("src/main/java/com/velan/production/order/internal/infrastructure/JdbcMaterialGateRepository.java"),
                Path.of("src/main/java/com/velan/production/order/internal/infrastructure/JdbcOrderRepository.java"),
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
