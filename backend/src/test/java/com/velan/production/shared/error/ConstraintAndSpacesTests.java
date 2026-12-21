package com.velan.production.shared.error;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velan.production.order.internal.domain.PieceGenerationPlanner;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

class ConstraintAndSpacesTests {

    @Test
    void sqlState23514ReturnsSafeMessageWithoutLeakingConstraintName() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();
        SQLException sqlEx = new SQLException(
                "new row for relation \"piece_operations\" violates check constraint \"chk_piece_operations_status\"",
                "23514");
        DataIntegrityViolationException ex = new DataIntegrityViolationException("wrapped", sqlEx);

        ResponseEntity<ErrorResponse> response = handler.handleDataIntegrity(ex);
        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertEquals("Constraint validation failed", response.getBody().message());
        assertFalse(response.getBody().message().contains("chk_piece_operations_status"));
    }

    @Test
    void pieceGenerationPlannerHandlesSpacesInScNumberAndProductName() {
        UUID scId = UUID.randomUUID();
        UUID scProdId = UUID.randomUUID();
        UUID stepId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-21T11:40:00Z");

        var plan = PieceGenerationPlanner.plan(
                scId,
                "sc 450",
                List.of(new PieceGenerationPlanner.ProductInput(
                        scProdId,
                        "apg dia 25",
                        2,
                        List.of(new PieceGenerationPlanner.FrozenStepInput(stepId, 3, "OPERATION")))),
                now);

        assertEquals(2, plan.pieces().size());
        assertEquals("sc 450/apg dia 25/001", plan.pieces().get(0).serialNumber());
        assertEquals("sc 450/apg dia 25/002", plan.pieces().get(1).serialNumber());
    }

    @Test
    void v079FixesChkPieceOperationsStatusAndAllowsWaiting() throws Exception {
        Path migration = Path.of("src/main/resources/db/migration/V079__fix_piece_operations_status_check.sql");
        assertTrue(Files.exists(migration), "V079 migration must exist");
        String sql = Files.readString(migration);
        assertTrue(sql.contains("DROP CONSTRAINT IF EXISTS chk_piece_operations_status"));
        assertTrue(sql.contains("DROP CONSTRAINT IF EXISTS piece_operations_status_check"));
        assertTrue(sql.contains("'WAITING'"));
    }
}
