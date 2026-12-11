package com.velan.production.vendor.internal.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionService;
import com.velan.production.vendor.api.domain.VendorDcSource;
import com.velan.production.vendor.api.domain.VendorDcStatus;
import com.velan.production.vendor.internal.domain.CreateDcCommand;
import com.velan.production.vendor.internal.domain.ShortCloseCommand;
import com.velan.production.vendor.internal.domain.VendorDcTracker;
import com.velan.production.vendor.internal.infrastructure.JdbcVendorDcRepository;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.RowMapper;

class VendorDcServiceAndRepoTests {

    private static final Instant NOW = Instant.parse("2026-12-11T10:00:00Z");
    private static final String VALID_REASON = "Vendor unable to process remaining balance";

    private JdbcTemplate jdbcTemplate;
    private AuditService auditService;
    private PermissionService permissionService;
    private JdbcVendorDcRepository repository;
    private VendorDcService service;
    private AuthenticatedUser pmActor;

    private UUID scId;
    private UUID scProductId;
    private UUID stepId;
    private UUID vendorId;

    @BeforeEach
    void setUp() {
        jdbcTemplate = mock(JdbcTemplate.class);
        auditService = mock(AuditService.class);
        permissionService = mock(PermissionService.class);
        when(permissionService.has(VendorDcService.PERMISSION_VENDOR_DC_MANAGE)).thenReturn(true);

        repository = new JdbcVendorDcRepository(jdbcTemplate);
        service = new VendorDcService(
                repository, auditService, permissionService, false, Clock.fixed(NOW, ZoneOffset.UTC));
        pmActor = new AuthenticatedUser(UUID.randomUUID(), "pm@velan.local", List.of("PM"), false);

        scId = UUID.randomUUID();
        scProductId = UUID.randomUUID();
        stepId = UUID.randomUUID();
        vendorId = UUID.randomUUID();
    }

    @Test
    void createManualDcSucceedsAndFixesSqlCountAtThree() {
        AtomicInteger sqlCount = new AtomicInteger(0);
        stubCreateContext(sqlCount, "ACTIVE", stepId, null, "VENDOR", true);
        stubCapacity(sqlCount, 10, 0, null);
        stubInsertSuccess(sqlCount, 4);

        VendorDcTracker created = service.create(
                new CreateDcCommand(scId, scProductId, stepId, vendorId, "DC-1001", 4), pmActor);

        assertEquals(VendorDcStatus.OPEN, created.status());
        assertEquals(VendorDcSource.MANUAL, created.source());
        assertEquals(4, created.quantitySent());
        assertEquals(0, created.quantityReceived());
        assertEquals(3, sqlCount.get());
        verify(auditService).record(any(), any(), any());
    }

    @Test
    void createWhenVendorDcLiveThrows409() {
        VendorDcService liveService = new VendorDcService(
                repository, auditService, permissionService, true, Clock.fixed(NOW, ZoneOffset.UTC));

        assertThrows(ConflictException.class, () -> liveService.create(
                new CreateDcCommand(scId, scProductId, stepId, vendorId, "DC-1001", 2), pmActor));
        verify(jdbcTemplate, never()).query(
                anyString(),
                org.mockito.ArgumentMatchers.<RowMapper<Object>>any(),
                any(), any(), any(), any());
    }

    @Test
    void createWhenSizeCardNotActiveThrows422() {
        stubCreateContext(new AtomicInteger(), "DRAFT_INTAKE", stepId, null, "VENDOR", true);

        assertThrows(BusinessRuleException.class, () -> service.create(
                new CreateDcCommand(scId, scProductId, stepId, vendorId, "DC-1001", 2), pmActor));
    }

    @Test
    void createWhenStepIsNotVendorThrows422() {
        stubCreateContext(new AtomicInteger(), "ACTIVE", stepId, null, "IN_HOUSE", true);

        assertThrows(BusinessRuleException.class, () -> service.create(
                new CreateDcCommand(scId, scProductId, stepId, vendorId, "DC-1001", 2), pmActor));
    }

    @Test
    void createWhenStepIsPieceScopedThrows422() {
        stubCreateContext(new AtomicInteger(), "ACTIVE", stepId, UUID.randomUUID(), "VENDOR", true);

        assertThrows(BusinessRuleException.class, () -> service.create(
                new CreateDcCommand(scId, scProductId, stepId, vendorId, "DC-1001", 2), pmActor));
    }

    @Test
    void createWhenVendorInactiveOrMissingThrows422() {
        stubCreateContext(new AtomicInteger(), "ACTIVE", stepId, null, "VENDOR", false);

        assertThrows(BusinessRuleException.class, () -> service.create(
                new CreateDcCommand(scId, scProductId, stepId, vendorId, "DC-1001", 2), pmActor));
    }

    @Test
    void createWhenDuplicateDcNumberThrows409() {
        AtomicInteger sqlCount = new AtomicInteger(0);
        stubCreateContext(sqlCount, "ACTIVE", stepId, null, "VENDOR", true);
        stubCapacity(sqlCount, 10, 0, null);
        when(jdbcTemplate.query(
                anyString(), org.mockito.ArgumentMatchers.<RowMapper<Object>>any(),
                any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(new DuplicateKeyException("uq_vendor_dc_number"));

        assertThrows(ConflictException.class, () -> service.create(
                new CreateDcCommand(scId, scProductId, stepId, vendorId, "DC-1001", 2), pmActor));
        verify(auditService, never()).record(any(), any(), any());
    }

    @Test
    void createWhenCapacityExceededThrows409() {
        AtomicInteger sqlCount = new AtomicInteger(0);
        stubCreateContext(sqlCount, "ACTIVE", stepId, null, "VENDOR", true);
        stubCapacity(sqlCount, 5, 3, null);

        ConflictException ex = assertThrows(ConflictException.class, () -> service.create(
                new CreateDcCommand(scId, scProductId, stepId, vendorId, "DC-1002", 3), pmActor));
        assertTrue(ex.getMessage().contains("outstanding (3)"));
        assertTrue(ex.getMessage().contains("eligible untagged PENDING pieces (5)"));
    }

    @Test
    void createCapacityQueryFiltersInProductionUntaggedPendingAndOpenStates() {
        AtomicInteger sqlCount = new AtomicInteger(0);
        AtomicReference<String> capturedSql = new AtomicReference<>();
        stubCreateContext(sqlCount, "ACTIVE", stepId, null, "VENDOR", true);
        stubCapacity(sqlCount, 6, 0, capturedSql);
        stubInsertSuccess(sqlCount, 3);

        service.create(new CreateDcCommand(scId, scProductId, stepId, vendorId, "DC-1003", 3), pmActor);

        String sql = capturedSql.get();
        assertTrue(sql.contains("po.status = 'PENDING'"));
        assertTrue(sql.contains("po.vendor_dc_tracker_id IS NULL"));
        assertTrue(sql.contains("pc.status = 'IN_PRODUCTION'"));
        assertTrue(sql.contains("vdt.status = ANY(?)"));
    }

    @Test
    void createSecondDcUsesRemainingCapacity() {
        AtomicInteger sqlCount = new AtomicInteger(0);
        stubCreateContext(sqlCount, "ACTIVE", stepId, null, "VENDOR", true);
        stubCapacity(sqlCount, 10, 6, null);
        stubInsertSuccess(sqlCount, 4);

        VendorDcTracker second = service.create(
                new CreateDcCommand(scId, scProductId, stepId, vendorId, "DC-1004", 4), pmActor);
        assertEquals(4, second.quantitySent());
    }

    @Test
    void shortCloseFromOpenPartialOrNotReceivedSucceeds() {
        for (VendorDcStatus status : VendorDcStatus.OPEN_STATES) {
            UUID dcId = UUID.randomUUID();
            stubLockAndClose(dcId, status, VendorDcStatus.SHORT_CLOSED);

            VendorDcTracker closed = service.shortClose(new ShortCloseCommand(dcId, VALID_REASON), pmActor);
            assertEquals(VendorDcStatus.SHORT_CLOSED, closed.status());
            assertEquals(VALID_REASON, closed.closedReason());
        }
    }

    @Test
    void shortCloseFromReceivedShortClosedOrCancelledThrows409() {
        for (VendorDcStatus terminal : List.of(
                VendorDcStatus.RECEIVED, VendorDcStatus.SHORT_CLOSED, VendorDcStatus.CANCELLED)) {
            UUID dcId = UUID.randomUUID();
            stubLockOnly(dcId, terminal);

            assertThrows(ConflictException.class, () ->
                    service.shortClose(new ShortCloseCommand(dcId, VALID_REASON), pmActor));
        }
    }

    @Test
    void shortCloseWithShortReasonThrows422() {
        assertThrows(ValidationException.class, () ->
                service.shortClose(new ShortCloseCommand(UUID.randomUUID(), "too short"), pmActor));
        verify(jdbcTemplate, never()).query(
                anyString(), org.mockito.ArgumentMatchers.<RowMapper<Object>>any(), any());
    }

    @SuppressWarnings("unchecked")
    private void stubCreateContext(
            AtomicInteger sqlCount,
            String scStatus,
            UUID foundStepId,
            UUID scopedPieceId,
            String opKind,
            boolean vendorActive) {
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), any(), any(), any(), any()))
                .thenAnswer(inv -> {
                    sqlCount.incrementAndGet();
                    RowMapper<Object> mapper = inv.getArgument(1);
                    ResultSet rs = mock(ResultSet.class);
                    when(rs.getObject("sc_product_id", UUID.class)).thenReturn(scProductId);
                    when(rs.getString("sc_status")).thenReturn(scStatus);
                    when(rs.getObject("snapshot_step_id", UUID.class)).thenReturn(foundStepId);
                    when(rs.getObject("scoped_piece_id", UUID.class)).thenReturn(scopedPieceId);
                    when(rs.getString("operation_kind")).thenReturn(opKind);
                    when(rs.getObject("vendor_id", UUID.class)).thenReturn(vendorId);
                    when(rs.getObject("vendor_active")).thenReturn(vendorActive);
                    return List.of(mapper.mapRow(rs, 0));
                });
    }

    @SuppressWarnings("unchecked")
    private void stubCapacity(
            AtomicInteger sqlCount, int eligible, int outstanding, AtomicReference<String> capturedSql) {
        when(jdbcTemplate.query(any(PreparedStatementCreator.class), any(ResultSetExtractor.class)))
                .thenAnswer(inv -> {
                    sqlCount.incrementAndGet();
                    PreparedStatementCreator psc = inv.getArgument(0);
                    Connection con = mock(Connection.class);
                    PreparedStatement ps = mock(PreparedStatement.class);
                    when(con.prepareStatement(anyString())).thenAnswer(psInv -> {
                        if (capturedSql != null) {
                            capturedSql.set(psInv.getArgument(0));
                        }
                        return ps;
                    });
                    psc.createPreparedStatement(con);
                    ResultSetExtractor<Object> rse = inv.getArgument(1);
                    ResultSet rs = mock(ResultSet.class);
                    when(rs.next()).thenReturn(true);
                    when(rs.getInt("eligible_count")).thenReturn(eligible);
                    when(rs.getInt("outstanding_count")).thenReturn(outstanding);
                    return rse.extractData(rs);
                });
    }

    @SuppressWarnings("unchecked")
    private void stubInsertSuccess(AtomicInteger sqlCount, int qtySent) {
        when(jdbcTemplate.query(
                anyString(), any(RowMapper.class),
                any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenAnswer(inv -> {
                    sqlCount.incrementAndGet();
                    UUID dcId = inv.getArgument(2);
                    return List.of(tracker(dcId, VendorDcStatus.OPEN, qtySent, null));
                });
    }

    @SuppressWarnings("unchecked")
    private void stubLockOnly(UUID dcId, VendorDcStatus status) {
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), any(UUID.class)))
                .thenReturn(List.of(tracker(dcId, status, 4, null)));
    }

    @SuppressWarnings("unchecked")
    private void stubLockAndClose(UUID dcId, VendorDcStatus current, VendorDcStatus next) {
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), any(UUID.class)))
                .thenReturn(List.of(tracker(dcId, current, 4, null)));
        when(jdbcTemplate.query(
                anyString(), any(RowMapper.class),
                any(), any(), any(), any(), any(), any()))
                .thenReturn(List.of(tracker(dcId, next, 4, VALID_REASON)));
    }

    private VendorDcTracker tracker(UUID dcId, VendorDcStatus status, int qtySent, String closedReason) {
        return new VendorDcTracker(
                dcId,
                scId,
                scProductId,
                stepId,
                vendorId,
                "DC-1001",
                qtySent,
                0,
                status,
                VendorDcSource.MANUAL,
                null,
                closedReason,
                closedReason != null ? pmActor.userId() : null,
                closedReason != null ? NOW : null,
                NOW,
                NOW);
    }
}
