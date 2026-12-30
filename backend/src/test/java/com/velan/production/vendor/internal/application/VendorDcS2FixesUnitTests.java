package com.velan.production.vendor.internal.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.velan.production.execution.internal.application.WaitingQueueService;
import com.velan.production.execution.internal.application.WaitingQueueService.AllocationItem;
import com.velan.production.integration.api.IntegrationResult;
import com.velan.production.integration.api.RmDcDto;
import com.velan.production.integration.api.RmDcLineDto;
import com.velan.production.integration.api.RmVendorDcReadPort;
import com.velan.production.integration.api.RmVendorRequestDtos.CreateVendorDcRequestPayload;
import com.velan.production.integration.api.RmVendorRequestDtos.RemoteCallResult;
import com.velan.production.integration.api.RmVendorRequestDtos.RemoteDcLine;
import com.velan.production.integration.api.RmVendorRequestDtos.VendorDcRequestRemoteResponse;
import com.velan.production.integration.api.RmVendorRequestPort;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.vendor.api.VendorDcController;
import com.velan.production.vendor.api.VendorRequestController;
import com.velan.production.vendor.internal.application.VendorRequestService.AssignmentCheckInput;
import com.velan.production.vendor.internal.application.VendorRequestService.AssignmentCheckResult;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class VendorDcS2FixesUnitTests {

    private NamedParameterJdbcTemplate jdbc;
    private RmVendorRequestPort rmPort;
    private RmVendorDcReadPort rmDcReadPort;
    private VendorRequestService service;
    private List<CapturedUpdate> updates;

    @BeforeEach
    void setUp() {
        jdbc = mock(NamedParameterJdbcTemplate.class);
        rmPort = mock(RmVendorRequestPort.class);
        rmDcReadPort = mock(RmVendorDcReadPort.class);
        updates = new ArrayList<>();

        when(rmPort.isEnabled()).thenReturn(true);
        when(rmPort.isV2Enabled()).thenReturn(true);
        when(jdbc.update(anyString(), any(SqlParameterSource.class))).thenAnswer(inv -> {
            updates.add(new CapturedUpdate(
                    inv.getArgument(0, String.class),
                    inv.getArgument(1, SqlParameterSource.class)));
            return 1;
        });

        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenAnswer(inv -> new SimpleTransactionStatus());
        ObjectMapper mapper = JsonMapper.builder().build();

        service = new VendorRequestService(
                jdbc,
                providerOf(rmPort),
                providerOf(rmDcReadPort),
                mapper,
                providerOf(txManager),
                emptyProvider());
    }

    @Test
    void cancelMarkWithRm_clearsPendingQtyAndUnlinksPendingPieces() {
        UUID markId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        Map<String, Object> mark = new HashMap<>();
        mark.put("id", markId);
        mark.put("quantity", 10);
        mark.put("dc_linked_quantity", 6);
        mark.put("cancelled_quantity", 0);
        mark.put("request_id", null);
        mark.put("status", "AT_VENDOR");

        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class))).thenReturn(List.of(mark));

        Map<String, Object> res = service.cancelMarkWithRm(markId, actorId);

        assertEquals(4, res.get("cancelledQuantity"));
        CapturedUpdate vmUpdate = findUpdates("UPDATE vendor_marks").getFirst();
        assertTrue(vmUpdate.sql.contains("pending_qty = 0"));
        CapturedUpdate poUpdate = findUpdates("UPDATE piece_operations").getFirst();
        assertTrue(poUpdate.sql.contains("IN ('WAITING', 'READY', 'PENDING')"));
    }

    @Test
    void enqueueVendorDcRequest_hmProduct_sendsSetHalfHm() {
        UUID markId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class), eq(String.class)))
                .thenReturn(List.of());

        service.enqueueVendorDcRequest(
                markId, scId, "rm-v1", "SC-100", "PO-10",
                "Valve Body hm", "Plating", 4, "PRODUCTION", requestId);

        ArgumentCaptor<CreateVendorDcRequestPayload> captor =
                ArgumentCaptor.forClass(CreateVendorDcRequestPayload.class);
        verify(rmPort).enqueueCreateRequest(captor.capture(), eq(scId), eq(markId));
        assertEquals("HM", captor.getValue().setHalf());
        assertEquals("PRODUCTION", captor.getValue().qcMode());
    }

    @Test
    void enqueueVendorDcRequest_plainProduct_sendsNullSetHalf() {
        UUID markId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class), eq(String.class)))
                .thenReturn(List.of());

        service.enqueueVendorDcRequest(
                markId, scId, "rm-v1", "SC-100", "PO-10",
                "Shaft", "Plating", 4, "RM", requestId);

        ArgumentCaptor<CreateVendorDcRequestPayload> captor =
                ArgumentCaptor.forClass(CreateVendorDcRequestPayload.class);
        verify(rmPort).enqueueCreateRequest(captor.capture(), eq(scId), eq(markId));
        assertNull(captor.getValue().setHalf());
        assertEquals("RM", captor.getValue().qcMode());
    }

    @Test
    void checkAssignment_otherPiecesAvailableOnStep_doesNotBlockWholeProduct() {
        UUID scProductId = UUID.randomUUID();
        UUID stepId = UUID.randomUUID();
        RmDcLineDto linkedLine = new RmDcLineDto(
                "l1", "dc-item-1", UUID.randomUUID().toString(),
                null, "SC-1", "Valve Body hm", 2, 0, 0, 0, 0, "HM");
        RmDcDto dc = new RmDcDto(
                "dc-1", "SDC/001", "PRODUCTION_PROCESS_OUTWARD",
                Instant.now(), "DISPATCHED", "v1", "Vendor A", "Plating", List.of(linkedLine));

        when(rmDcReadPort.fetchType1Dcs()).thenReturn(IntegrationResult.available(List.of(dc)));
        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class)))
                .thenReturn(List.of(Map.of("sc_number", "SC-1", "product_name", "Valve Body hm")));
        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), eq(Integer.class)))
                .thenReturn(3);

        List<AssignmentCheckResult> results = service.checkAssignment(
                List.of(new AssignmentCheckInput(scProductId, stepId, "SC-1", "Valve Body hm")));

        assertEquals(1, results.size());
        assertFalse(results.getFirst().blocked());
    }

    @Test
    void applyRemoteStatus_singleLineOverLinked_recordsVisibleAnomaly() throws Exception {
        UUID markId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        Map<String, Object> mark = markRow(markId, requestId, 5);
        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class))).thenReturn(List.of(mark));

        VendorDcRequestRemoteResponse remote = new VendorDcRequestRemoteResponse(
                requestId, "DC_RAISED", "DUAL", "v1", "Vendor A", null, "SC-1", "PO-1",
                "Shaft", "Plating", BigDecimal.valueOf(7), null, "dc1", "SDC/001", "item-1", "OPEN",
                null, null, null,
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                "PRODUCTION", Boolean.FALSE, null, null, BigDecimal.ZERO, null);

        Method m = VendorRequestService.class.getDeclaredMethod(
                "applyRemoteStatus", UUID.class, VendorDcRequestRemoteResponse.class);
        m.setAccessible(true);
        boolean changed = (boolean) m.invoke(service, markId, remote);

        assertTrue(changed);
        CapturedUpdate vmUpdate = findUpdates("UPDATE vendor_marks").getFirst();
        assertEquals(Boolean.TRUE, vmUpdate.param("qtyMismatch"));
        assertTrue(String.valueOf(vmUpdate.param("qtyAnomaly")).contains("Over-linked"));
    }

    @Test
    void applyRemoteStatus_multiLineOverLinked_recordsVisibleAnomaly() throws Exception {
        UUID markId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        Map<String, Object> mark = markRow(markId, requestId, 5);
        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class))).thenReturn(List.of(mark));

        List<RemoteDcLine> lines = List.of(
                new RemoteDcLine("dc1", "SDC/001", "item-1", "v1", "Vendor A",
                        BigDecimal.valueOf(4), "OPEN", BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, null),
                new RemoteDcLine("dc2", "SDC/002", "item-2", "v1", "Vendor A",
                        BigDecimal.valueOf(3), "OPEN", BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, null));
        VendorDcRequestRemoteResponse remote = new VendorDcRequestRemoteResponse(
                requestId, "DC_RAISED", "DUAL", "v1", "Vendor A", null, "SC-1", "PO-1",
                "Shaft", "Plating", BigDecimal.valueOf(7), null, "dc1", "SDC/001", "item-1", "OPEN",
                null, null, null,
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                "PRODUCTION", Boolean.FALSE, null, null, BigDecimal.ZERO, lines);

        Method m = VendorRequestService.class.getDeclaredMethod(
                "applyRemoteStatus", UUID.class, VendorDcRequestRemoteResponse.class);
        m.setAccessible(true);
        boolean changed = (boolean) m.invoke(service, markId, remote);

        assertTrue(changed);
        CapturedUpdate vmUpdate = findUpdates("UPDATE vendor_marks").getFirst();
        assertEquals(Boolean.TRUE, vmUpdate.param("overLinked"));
        assertTrue(String.valueOf(vmUpdate.param("overLinkedAnomaly")).contains("Over-linked"));
        assertEquals(5, vmUpdate.param("dcLinkedQty"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void scheduleAllocations_samePieceAndOpAlreadySent_throwsConflict() {
        NamedParameterJdbcTemplate wqJdbc = mock(NamedParameterJdbcTemplate.class);
        AuditService audit = mock(AuditService.class);
        WaitingQueueService wq = new WaitingQueueService(wqJdbc, audit);

        UUID poId = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();
        when(wqJdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of(poId));
        when(wqJdbc.queryForList(anyString(), any(SqlParameterSource.class)))
                .thenAnswer(inv -> {
                    String sql = inv.getArgument(0, String.class);
                    if (sql.contains("po_existing")) {
                        return List.of(Map.of(
                                "serial_number", "SC1-001",
                                "operation_name", "Plating",
                                "vendor_name", "Vendor A",
                                "dc_number", "SDC/001"));
                    }
                    return List.of(Map.of("po_id", poId, "piece_id", pieceId));
                });

        AllocationItem alloc = new AllocationItem(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                "VENDOR", 1, null, null, UUID.randomUUID(), "rm-v1", "V1", "Vendor A");

        ConflictException ex = assertThrows(ConflictException.class,
                () -> wq.scheduleAllocations(List.of(alloc), UUID.randomUUID()));
        assertTrue(ex.getMessage().contains("Cannot send the same piece and operation twice"));
    }

    @Test
    void controllerAnnotations_matchS2Permissions() throws Exception {
        Method useDc = VendorRequestController.class.getMethod(
                "useExistingDc", VendorRequestService.UseExistingDcCommand.class,
                com.velan.production.shared.security.AuthenticatedUser.class);
        assertEquals("hasAnyRole('ADMIN', 'PM')", useDc.getAnnotation(PreAuthorize.class).value());

        Method linkDc = VendorRequestController.class.getMethod(
                "linkDcItem", UUID.class, VendorRequestController.LinkDcItemRequest.class);
        assertEquals("hasRole('ADMIN')", linkDc.getAnnotation(PreAuthorize.class).value());

        Method manualCreate = VendorDcController.class.getMethod(
                "create", String.class,
                com.velan.production.vendor.api.VendorDcDtos.CreateVendorDcRequest.class,
                com.velan.production.shared.security.AuthenticatedUser.class);
        assertEquals("hasRole('ADMIN')", manualCreate.getAnnotation(PreAuthorize.class).value());
        assertNotNull(VendorRequestController.class.getMethod(
                "checkAssignment", VendorRequestController.CheckAssignmentRequest.class)
                .getAnnotation(PreAuthorize.class));
    }

    private List<CapturedUpdate> findUpdates(String sqlSubstring) {
        return updates.stream().filter(u -> u.sql.contains(sqlSubstring)).toList();
    }

    private static Map<String, Object> markRow(UUID markId, UUID requestId, int qty) {
        Map<String, Object> m = new HashMap<>();
        m.put("id", markId);
        m.put("request_id", requestId);
        m.put("vendor_id", UUID.randomUUID());
        m.put("rm_vendor_id", "v1");
        m.put("requested_rm_vendor_id", "v1");
        m.put("requested_vendor_name", "Vendor A");
        m.put("vendor_changed", false);
        m.put("vendor_change_note", null);
        m.put("status", "WAITING_FOR_DC");
        m.put("quantity", qty);
        m.put("cancelled_quantity", 0);
        m.put("returned_quantity", 0);
        m.put("rm_returned_qty_seen", 0);
        m.put("dc_number", null);
        m.put("rm_dc_id", null);
        m.put("dc_linked_quantity", 0);
        m.put("pending_qty", qty);
        m.put("return_anomaly", null);
        return m;
    }

    private record CapturedUpdate(String sql, SqlParameterSource params) {
        Object param(String name) {
            return params instanceof MapSqlParameterSource ms ? ms.getValue(name) : null;
        }
    }

    private static <T> ObjectProvider<T> providerOf(T instance) {
        return new ObjectProvider<>() {
            @Override
            public T getObject(Object... args) {
                return instance;
            }

            @Override
            public T getIfAvailable() {
                return instance;
            }

            @Override
            public T getIfUnique() {
                return instance;
            }

            @Override
            public T getObject() {
                return instance;
            }

            @Override
            public void forEach(Consumer<? super T> action) {
                if (instance != null) {
                    action.accept(instance);
                }
            }
        };
    }

    private static <T> ObjectProvider<T> emptyProvider() {
        return new ObjectProvider<>() {
            @Override
            public T getObject(Object... args) {
                return null;
            }

            @Override
            public T getIfAvailable() {
                return null;
            }

            @Override
            public T getIfUnique() {
                return null;
            }

            @Override
            public T getObject() {
                return null;
            }

            @Override
            public void forEach(Consumer<? super T> action) {
            }
        };
    }
}
