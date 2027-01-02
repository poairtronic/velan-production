package com.velan.production.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.velan.production.execution.api.ProductPackedEvent;
import com.velan.production.execution.api.ProductUnpackedEvent;
import com.velan.production.execution.api.SizeCardDeliveredEvent;
import com.velan.production.execution.internal.application.OptionBCompletionService;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.persistence.StageClassification;
import com.velan.production.shared.persistence.StageClassification.PieceStageInput;
import com.velan.production.shared.persistence.StageClassification.Stage;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class AutoCompletionRulesTests {

    private static final LocalDate TODAY = LocalDate.of(2027, 1, 2);
    private static final UUID SC_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID PROD_A = UUID.fromString("22222222-2222-2222-2222-222222222221");
    private static final UUID PIECE_1 = UUID.fromString("33333333-3333-3333-3333-333333333331");
    private static final UUID ACTOR = UUID.fromString("44444444-4444-4444-4444-444444444441");

    @SuppressWarnings("unchecked")
    private OptionBCompletionService buildService(
            JdbcTemplate jdbc, List<Object> publishedEvents) {
        ObjectProvider<JdbcTemplate> jdbcProvider = mock(ObjectProvider.class);
        ObjectProvider<AuditService> auditProvider = mock(ObjectProvider.class);
        when(jdbcProvider.getIfAvailable()).thenReturn(jdbc);
        when(auditProvider.getIfAvailable()).thenReturn(mock(AuditService.class));
        ApplicationEventPublisher publisher = publishedEvents::add;
        return new OptionBCompletionService(jdbcProvider, publisher, auditProvider);
    }

    @Test
    void fullOrderedQtyCompletedMarksProductPackedAndScDelivered() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        List<Object> events = new ArrayList<>();
        OptionBCompletionService service = buildService(jdbc, events);

        when(jdbc.query(contains("UPDATE pieces"), ArgumentMatchers.<RowMapper<Object>>any(), any(Object[].class), any(Object[].class)))
                .thenReturn(List.of());
        when(jdbc.query(contains("UPDATE sc_products"), ArgumentMatchers.<RowMapper<Object[]>>any(), any(Object[].class)))
                .thenReturn(List.<Object[]>of(new Object[]{SC_ID, PROD_A, Boolean.TRUE}));
        when(jdbc.queryForList(anyString(), any(Object[].class)))
                .thenReturn(List.of(Map.of("sc_id", SC_ID, "lifecycle_stage", "DELIVERED")));

        service.recalculateForPieces(List.of(PIECE_1), ACTOR);

        assertTrue(events.stream().anyMatch(e -> e instanceof ProductPackedEvent p && p.scProductId().equals(PROD_A)));
        assertTrue(events.stream().anyMatch(e -> e instanceof SizeCardDeliveredEvent d && d.scId().equals(SC_ID)));

        // Stage classifier agrees: packed + delivered => DELIVERED
        assertEquals(Stage.DELIVERED, StageClassification.classifyPiece(new PieceStageInput(
                "COMPLETED", false, null, "IN_HOUSE", false, false, null, null, true, true, TODAY)));
    }

    @Test
    void pendingRemakeBlocksProductPackedAndScDelivered() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        List<Object> events = new ArrayList<>();
        OptionBCompletionService service = buildService(jdbc, events);

        // When 1 piece is rejected and its remake is still AWAITING_REPLACEMENT_RELEASE,
        // the SQL leaves packed_at = NULL and lifecycle_stage = BUILDING.
        when(jdbc.query(contains("UPDATE pieces"), ArgumentMatchers.<RowMapper<Object>>any(), any(Object[].class), any(Object[].class)))
                .thenReturn(List.of());
        when(jdbc.query(contains("UPDATE sc_products"), ArgumentMatchers.<RowMapper<Object[]>>any(), any(Object[].class)))
                .thenReturn(List.<Object[]>of(new Object[]{SC_ID, PROD_A, Boolean.FALSE}));
        when(jdbc.queryForList(anyString(), any(Object[].class)))
                .thenReturn(List.of(Map.of("sc_id", SC_ID, "lifecycle_stage", "BUILDING")));

        service.recalculateForPieces(List.of(PIECE_1), ACTOR);

        assertTrue(events.stream().anyMatch(e -> e instanceof ProductUnpackedEvent));
        assertFalse(events.stream().anyMatch(e -> e instanceof ProductPackedEvent));
        assertFalse(events.stream().anyMatch(e -> e instanceof SizeCardDeliveredEvent));

        assertEquals(Stage.REJECTED_WAITING_RM, StageClassification.classifyPiece(new PieceStageInput(
                "AWAITING_REPLACEMENT_RELEASE", true, "READY", "IN_HOUSE", false, false, null, null, false, false, TODAY)));
    }

    @Test
    void productWithNoPiecesNeverBecomesPackedOrDelivered() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        List<Object> events = new ArrayList<>();
        OptionBCompletionService service = buildService(jdbc, events);

        when(jdbc.query(anyString(), ArgumentMatchers.<RowMapper<Object[]>>any(), any(Object[].class)))
                .thenReturn(List.<Object[]>of(new Object[]{SC_ID, PROD_A, Boolean.FALSE}));
        when(jdbc.queryForList(anyString(), any(Object[].class)))
                .thenReturn(List.of(Map.of("sc_id", SC_ID, "lifecycle_stage", "BUILDING")));

        service.recalculateForSizeCards(List.of(SC_ID), ACTOR);

        assertFalse(events.stream().anyMatch(e -> e instanceof ProductPackedEvent));
        assertFalse(events.stream().anyMatch(e -> e instanceof SizeCardDeliveredEvent));
    }

    @Test
    void siblingStillRunningKeepsPackedProductPackedAndScNotDelivered() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        List<Object> events = new ArrayList<>();
        OptionBCompletionService service = buildService(jdbc, events);

        when(jdbc.query(contains("UPDATE pieces"), ArgumentMatchers.<RowMapper<Object>>any(), any(Object[].class), any(Object[].class)))
                .thenReturn(List.of());
        when(jdbc.query(contains("UPDATE sc_products"), ArgumentMatchers.<RowMapper<Object[]>>any(), any(Object[].class)))
                .thenReturn(List.<Object[]>of(new Object[]{SC_ID, PROD_A, Boolean.TRUE}));
        when(jdbc.queryForList(anyString(), any(Object[].class)))
                .thenReturn(List.of(Map.of("sc_id", SC_ID, "lifecycle_stage", "BUILDING")));

        service.recalculateForPieces(List.of(PIECE_1), ACTOR);

        assertTrue(events.stream().anyMatch(e -> e instanceof ProductPackedEvent));
        assertFalse(events.stream().anyMatch(e -> e instanceof SizeCardDeliveredEvent));

        assertEquals(Stage.PACKED, StageClassification.classifyPiece(new PieceStageInput(
                "COMPLETED", false, null, "IN_HOUSE", false, false, null, null, true, false, TODAY)));
    }
}
