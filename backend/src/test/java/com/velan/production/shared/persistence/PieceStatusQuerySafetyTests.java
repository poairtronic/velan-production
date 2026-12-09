package com.velan.production.shared.persistence;

import com.velan.production.order.api.SizeCardPiecesSummaryResponse;
import com.velan.production.order.internal.application.OrderRepository;
import com.velan.production.order.internal.application.PieceReadMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PieceStatusQuerySafetyTests {

    @Test
    void pieceReadMapperIncludesAndCountsRejectedAndAwaitingReplacementRelease() {
        assertTrue(PieceReadMapper.ALL_PIECE_STATUSES.contains("REJECTED"));
        assertTrue(PieceReadMapper.ALL_PIECE_STATUSES.contains("AWAITING_REPLACEMENT_RELEASE"));
        assertEquals("REJECTED", PieceReadMapper.normalizeStatusFilter("rejected"));
        assertEquals("AWAITING_REPLACEMENT_RELEASE",
                PieceReadMapper.normalizeStatusFilter(" awaiting_replacement_release "));

        OrderRepository.SummaryProductRow product =
                new OrderRepository.SummaryProductRow(UUID.randomUUID(), "Valve", 5);
        SizeCardPiecesSummaryResponse.ProductPiecesSummary summary = PieceReadMapper.toProductSummary(
                product,
                Map.of("REJECTED", 2, "AWAITING_REPLACEMENT_RELEASE", 2, "COMPLETED", 3),
                Map.of());

        assertEquals(11, summary.piecesByStatus().size());
        assertEquals(2, summary.piecesByStatus().get("REJECTED"));
        assertEquals(2, summary.piecesByStatus().get("AWAITING_REPLACEMENT_RELEASE"));
        assertEquals(3, summary.piecesByStatus().get("COMPLETED"));
    }

    @Test
    void cascadeCancelExcludesRejectedAndCancelsAwaitingReplacementRelease() throws IOException {
        String sql = Files.readString(Path.of(
                "src/main/java/com/velan/production/order/internal/infrastructure/JdbcOrderRepository.java"));
        int start = sql.indexOf("cascadeCancelPiecesAndOperations");
        assertTrue(start > 0);
        String body = sql.substring(start, sql.indexOf("checkProductAndCountPieces", start));
        assertTrue(body.contains("NOT IN ('COMPLETED', 'SCRAPPED', 'REJECTED', 'CANCELLED')"),
                "SC cancel cascade must preserve REJECTED and cancel AWAITING_REPLACEMENT_RELEASE");
        assertFalse(body.contains("AWAITING_REPLACEMENT_RELEASE"),
                "AWAITING_REPLACEMENT_RELEASE must not be excluded from SC cancel cascade");
    }

    @Test
    void dailyPriorityCompletionExcludesRejectedAndCancelledPieces() throws IOException {
        String sql = Files.readString(Path.of(
                "src/main/java/com/velan/production/execution/internal/infrastructure/JdbcOperatorExecutionRepository.java"));
        int start = sql.indexOf("areAllPieceOperationsQcCompleted");
        assertTrue(start > 0);
        String body = sql.substring(start, sql.indexOf("markDailyPriorityEntriesDone", start));
        int occurrences = body.split("pc\\.status NOT IN \\('REJECTED', 'CANCELLED'\\)", -1).length - 1;
        assertEquals(2, occurrences, "Both EXISTS and NOT EXISTS must exclude REJECTED and CANCELLED pieces");
    }

    @Test
    void templateInProgressChecksTreatRejectedAndCancelledAsTerminal() throws IOException {
        String processTpl = Files.readString(Path.of(
                "src/main/java/com/velan/production/engineering/internal/infrastructure/JdbcProcessTemplateRepository.java"));
        assertTrue(processTpl.contains("p.status NOT IN ('COMPLETED', 'SCRAPPED', 'REJECTED', 'CANCELLED')"));
        assertFalse(processTpl.contains("p.status NOT IN ('COMPLETED', 'SCRAPPED')"));

        String applyRepo = Files.readString(Path.of(
                "src/main/java/com/velan/production/engineering/internal/infrastructure/JdbcTemplateApplyRepository.java"));
        assertTrue(applyRepo.contains("p.status NOT IN ('COMPLETED', 'SCRAPPED', 'REJECTED', 'CANCELLED')"));
        assertFalse(applyRepo.contains("p.status NOT IN ('COMPLETED', 'SCRAPPED')"));
        assertTrue(applyRepo.contains("p.status NOT IN ('SCRAPPED', 'REJECTED', 'CANCELLED')"));
        assertFalse(applyRepo.contains("p.status <> 'SCRAPPED'"));
    }

    @Test
    void materialGateUnblockAndRevertNeverTouchAwaitingReplacementRelease() throws IOException {
        String materialRepo = Files.readString(Path.of(
                "src/main/java/com/velan/production/order/internal/infrastructure/JdbcMaterialGateRepository.java"));
        int unblockStart = materialRepo.indexOf("unblockAwaitingMaterialPieces");
        String unblockBody = materialRepo.substring(unblockStart, materialRepo.indexOf("readyFirstPendingOperations", unblockStart));
        assertTrue(unblockBody.contains("AND status = 'AWAITING_MATERIAL'"),
                "T03 unblock must strictly filter status = 'AWAITING_MATERIAL'");

        int revertStart = materialRepo.indexOf("revertInProductionPieces");
        String revertBody = materialRepo.substring(revertStart, materialRepo.indexOf("unreadyFirstOperations", revertStart));
        assertTrue(revertBody.contains("AND status = 'IN_PRODUCTION'"),
                "T03R revert must strictly filter status = 'IN_PRODUCTION'");
    }

    @Test
    void operatorQcAndBoardWorklistsExcludeRejectedAndAwaitingReplacementRelease() throws IOException {
        String worklistRepo = Files.readString(Path.of(
                "src/main/java/com/velan/production/execution/internal/infrastructure/JdbcWorklistRepository.java"));
        assertTrue(worklistRepo.contains("pc.status IN ('IN_PRODUCTION', 'IN_PRODUCTION_REWORK', 'IN_PRODUCTION_EXTRA_PROCESS')"));
        int exclusions = worklistRepo.split("NOT IN \\('REJECTED', 'CANCELLED', 'AWAITING_REPLACEMENT_RELEASE'\\)", -1).length - 1;
        assertEquals(4, exclusions, "QC worklist, board summary, board count, and board list must exclude REJECTED, CANCELLED, AWAITING_REPLACEMENT_RELEASE");
    }
}
