package com.velan.production.shared.persistence;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PieceOperationSqlAuditTests {

    private static final Set<String> ALLOW_LISTED_FILES = Set.of(
            "JdbcTemplateApplyRepository.java",
            "JdbcWorklistRepository.java",
            "JdbcImportBatchRepository.java",
            "JdbcMaterialGateRepository.java",
            "JdbcOrderRepository.java",
            "JdbcQcExceptionRepository.java",
            "JdbcQcExecutionRepository.java"
    );

    @Test
    void predicatesHelperConstantsAreNonBlank() {
        assertEquals("po.status <> 'SUPERSEDED'", PieceOperationSqlPredicates.NOT_SUPERSEDED_PO);
        assertEquals("prev_po.status <> 'SUPERSEDED'", PieceOperationSqlPredicates.NOT_SUPERSEDED_PREV_PO);
        assertEquals("s.scoped_piece_id IS NULL", PieceOperationSqlPredicates.UNSCOPED_STEP_S);
        assertEquals("spts.scoped_piece_id IS NULL", PieceOperationSqlPredicates.UNSCOPED_STEP_SPTS);
    }

    @Test
    void listedRepositoriesEitherFilterSupersededOrAreAllowListed() throws IOException {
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
            String content = Files.readString(repo);
            if (content.contains("piece_operations")) {
                boolean hasFilter = content.contains("SUPERSEDED");
                boolean isAllowListed = ALLOW_LISTED_FILES.contains(repo.getFileName().toString());
                assertTrue(
                        hasFilter || isAllowListed,
                        "Repository " + repo.getFileName() + " queries piece_operations without SUPERSEDED filter or allow-list entry");
            }
        }
    }
}
