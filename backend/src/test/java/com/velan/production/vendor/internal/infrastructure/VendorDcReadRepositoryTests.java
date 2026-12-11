package com.velan.production.vendor.internal.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.velan.production.vendor.api.VendorDcDtos.AttentionType;
import com.velan.production.vendor.api.VendorDcDtos.InwardCandidatesResponse;
import com.velan.production.vendor.api.VendorDcDtos.ProductVendorStatusResponse;
import com.velan.production.vendor.api.VendorDcDtos.VendorAttentionResponse;
import com.velan.production.vendor.api.VendorDcDtos.VendorDcDetailResponse;
import com.velan.production.vendor.api.VendorDcDtos.VendorDcPageResponse;
import com.velan.production.vendor.api.domain.VendorDcSource;
import com.velan.production.vendor.api.domain.VendorDcStatus;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.core.RowMapper;

class VendorDcReadRepositoryTests {

    private static final Instant NOW = Instant.parse("2026-12-11T10:00:00Z");

    private JdbcTemplate jdbcTemplate;
    private JdbcVendorDcReadRepository repository;

    @BeforeEach
    void setUp() {
        jdbcTemplate = mock(JdbcTemplate.class);
        repository = new JdbcVendorDcReadRepository(jdbcTemplate);
    }

    @Test
    @SuppressWarnings("unchecked")
    void listVendorDcsAppliesFiltersPagingAndUsesTwoSqls() {
        AtomicInteger sqlCount = new AtomicInteger(0);
        AtomicReference<String> countSql = new AtomicReference<>();
        AtomicReference<String> listSql = new AtomicReference<>();

        when(jdbcTemplate.queryForObject(anyString(), eq(Long.class), any(Object[].class)))
                .thenAnswer(inv -> {
                    sqlCount.incrementAndGet();
                    countSql.set(inv.getArgument(0));
                    return 25L;
                });
        when(jdbcTemplate.query(anyString(), org.mockito.ArgumentMatchers.<RowMapper<Object>>any(), any(Object[].class)))
                .thenAnswer(inv -> {
                    sqlCount.incrementAndGet();
                    listSql.set(inv.getArgument(0));
                    RowMapper<Object> mapper = inv.getArgument(1);
                    ResultSet rs = mockSummaryResultSet(UUID.randomUUID(), "DC-1", VendorDcStatus.OPEN, VendorDcSource.MANUAL);
                    return List.of(mapper.mapRow(rs, 0));
                });

        UUID scId = UUID.randomUUID();
        VendorDcPageResponse page = repository.listVendorDcs(
                scId, null, null, VendorDcStatus.OPEN, VendorDcSource.MANUAL, 1, 10);

        assertEquals(2, sqlCount.get());
        assertEquals(25L, page.totalElements());
        assertEquals(3, page.totalPages());
        assertEquals(1, page.items().size());
        assertTrue(countSql.get().contains("vdt.sc_id = ?"));
        assertTrue(countSql.get().contains("vdt.status = ?"));
        assertTrue(countSql.get().contains("vdt.source = ?"));
        assertTrue(listSql.get().contains("LIMIT ? OFFSET ?"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void getVendorDcDetailReturnsHeaderAndTaggedPiecesInTwoSqls() {
        AtomicInteger sqlCount = new AtomicInteger(0);
        UUID dcId = UUID.randomUUID();

        when(jdbcTemplate.query(anyString(), org.mockito.ArgumentMatchers.<RowMapper<Object>>any(), eq(dcId)))
                .thenAnswer(inv -> {
                    int c = sqlCount.incrementAndGet();
                    RowMapper<Object> mapper = inv.getArgument(1);
                    if (c == 1) {
                        return List.of(mapper.mapRow(
                                mockSummaryResultSet(dcId, "DC-2", VendorDcStatus.PARTIAL, VendorDcSource.MANUAL), 0));
                    }
                    ResultSet rs = mock(ResultSet.class);
                    when(rs.getObject("piece_id", UUID.class)).thenReturn(UUID.randomUUID());
                    when(rs.getString("serial_number")).thenReturn("SN-001");
                    when(rs.getString("piece_status")).thenReturn("IN_PRODUCTION");
                    when(rs.getObject("piece_operation_id", UUID.class)).thenReturn(UUID.randomUUID());
                    when(rs.getString("op_status")).thenReturn("QC_PENDING");
                    return List.of(mapper.mapRow(rs, 0));
                });

        VendorDcDetailResponse detail = repository.getVendorDcDetail(dcId);

        assertEquals(2, sqlCount.get());
        assertEquals("DC-2", detail.dc().dcNumber());
        assertEquals(1, detail.taggedPieces().size());
        assertEquals("SN-001", detail.taggedPieces().getFirst().serialNumber());
    }

    @Test
    @SuppressWarnings("unchecked")
    void getInwardCandidatesMatchesInwardRulesInTwoSqls() {
        AtomicInteger sqlCount = new AtomicInteger(0);
        AtomicReference<String> candSql = new AtomicReference<>();
        UUID dcId = UUID.randomUUID();
        UUID scProdId = UUID.randomUUID();
        UUID stepId = UUID.randomUUID();

        when(jdbcTemplate.query(anyString(), org.mockito.ArgumentMatchers.<RowMapper<Object>>any(), eq(dcId)))
                .thenAnswer(inv -> {
                    sqlCount.incrementAndGet();
                    RowMapper<Object> mapper = inv.getArgument(1);
                    ResultSet rs = mock(ResultSet.class);
                    when(rs.getObject("id", UUID.class)).thenReturn(dcId);
                    when(rs.getObject("sc_product_id", UUID.class)).thenReturn(scProdId);
                    when(rs.getObject("snapshot_step_id", UUID.class)).thenReturn(stepId);
                    when(rs.getInt("quantity_sent")).thenReturn(5);
                    when(rs.getInt("quantity_received")).thenReturn(2);
                    when(rs.getString("status")).thenReturn("PARTIAL");
                    when(rs.getString("source")).thenReturn("MANUAL");
                    return List.of(mapper.mapRow(rs, 0));
                });

        when(jdbcTemplate.query(anyString(), org.mockito.ArgumentMatchers.<RowMapper<Object>>any(), eq(stepId), eq(scProdId)))
                .thenAnswer(inv -> {
                    sqlCount.incrementAndGet();
                    candSql.set(inv.getArgument(0));
                    RowMapper<Object> mapper = inv.getArgument(1);
                    ResultSet rs = mock(ResultSet.class);
                    when(rs.getObject("piece_id", UUID.class)).thenReturn(UUID.randomUUID());
                    when(rs.getString("serial_number")).thenReturn("SN-003");
                    when(rs.getString("piece_status")).thenReturn("IN_PRODUCTION");
                    when(rs.getObject("piece_operation_id", UUID.class)).thenReturn(UUID.randomUUID());
                    return List.of(mapper.mapRow(rs, 0));
                });

        InwardCandidatesResponse res = repository.getInwardCandidates(dcId);

        assertEquals(2, sqlCount.get());
        assertEquals(3, res.remainingCapacity());
        assertEquals(1, res.candidates().size());
        assertTrue(candSql.get().contains("po.status = 'PENDING'"));
        assertTrue(candSql.get().contains("po.vendor_dc_tracker_id IS NULL"));
        assertTrue(candSql.get().contains("pc.status = 'IN_PRODUCTION'"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void getProductVendorStatusComputesCapacityConflictTrueAndFalseInTwoSqls() throws Exception {
        AtomicInteger sqlCount = new AtomicInteger(0);
        UUID scProdId = UUID.randomUUID();

        when(jdbcTemplate.queryForObject(anyString(), eq(Integer.class), eq(scProdId)))
                .thenAnswer(inv -> {
                    sqlCount.incrementAndGet();
                    return 1;
                });

        Connection con = mock(Connection.class);
        PreparedStatement ps = mock(PreparedStatement.class);
        when(con.prepareStatement(anyString())).thenReturn(ps);
        when(jdbcTemplate.query(
                any(PreparedStatementCreator.class),
                org.mockito.ArgumentMatchers.<RowMapper<Object>>any()))
                .thenAnswer(inv -> {
                    sqlCount.incrementAndGet();
                    PreparedStatementCreator psc = inv.getArgument(0);
                    psc.createPreparedStatement(con);
                    RowMapper<Object> mapper = inv.getArgument(1);

                    ResultSet r1 = mockStepStatusRow(UUID.randomUUID(), 10, "PLT", "Plating", 5, 1, 4, 2);
                    ResultSet r2 = mockStepStatusRow(UUID.randomUUID(), 20, "ANO", "Anodize", 3, 1, 2, 5);
                    return List.of(mapper.mapRow(r1, 0), mapper.mapRow(r2, 1));
                });

        ProductVendorStatusResponse res = repository.getProductVendorStatus(scProdId);

        assertEquals(2, sqlCount.get());
        assertEquals(2, res.steps().size());
        assertTrue(res.steps().get(0).capacityConflict());
        assertFalse(res.steps().get(1).capacityConflict());
    }

    @Test
    @SuppressWarnings("unchecked")
    void getVendorAttentionReturnsAllAlertTypesInOneSql() throws Exception {
        AtomicInteger sqlCount = new AtomicInteger(0);
        Connection con = mock(Connection.class);
        PreparedStatement ps = mock(PreparedStatement.class);
        when(con.prepareStatement(anyString())).thenReturn(ps);

        when(jdbcTemplate.query(
                any(PreparedStatementCreator.class),
                org.mockito.ArgumentMatchers.<RowMapper<Object>>any()))
                .thenAnswer(inv -> {
                    sqlCount.incrementAndGet();
                    PreparedStatementCreator psc = inv.getArgument(0);
                    psc.createPreparedStatement(con);
                    RowMapper<Object> mapper = inv.getArgument(1);

                    ResultSet r1 = mockAttentionRow("CAPACITY_CONFLICT", "SC-10", "Shaft", null, null, 2);
                    ResultSet r2 = mockAttentionRow("RETURNED_AWAITING_QC", "SC-10", "Shaft", "DC-9", "Acme", 3);
                    ResultSet r3 = mockAttentionRow("OPEN_DC_ON_CANCELLED_SC", "SC-11", "Bolt", "DC-8", "Beta", 1);
                    return List.of(mapper.mapRow(r1, 0), mapper.mapRow(r2, 1), mapper.mapRow(r3, 2));
                });

        VendorAttentionResponse res = repository.getVendorAttention();

        assertEquals(1, sqlCount.get());
        assertEquals(3, res.items().size());
        assertEquals(AttentionType.CAPACITY_CONFLICT, res.items().get(0).type());
        assertEquals(AttentionType.RETURNED_AWAITING_QC, res.items().get(1).type());
        assertTrue(res.items().get(1).message().contains("SC SC-10 Shaft returned via DC DC-9 from vendor Acme"));
        assertEquals(AttentionType.OPEN_DC_ON_CANCELLED_SC, res.items().get(2).type());
    }

    private ResultSet mockSummaryResultSet(
            UUID id, String dcNum, VendorDcStatus status, VendorDcSource source) throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(id);
        when(rs.getString("dc_number")).thenReturn(dcNum);
        when(rs.getObject("vendor_id", UUID.class)).thenReturn(UUID.randomUUID());
        when(rs.getString("vendor_name")).thenReturn("Acme");
        when(rs.getObject("sc_id", UUID.class)).thenReturn(UUID.randomUUID());
        when(rs.getString("sc_number")).thenReturn("SC-100");
        when(rs.getObject("sc_product_id", UUID.class)).thenReturn(UUID.randomUUID());
        when(rs.getString("product_name")).thenReturn("Bracket");
        when(rs.getObject("snapshot_step_id", UUID.class)).thenReturn(UUID.randomUUID());
        when(rs.getString("step_name")).thenReturn("Plating");
        when(rs.getInt("quantity_sent")).thenReturn(5);
        when(rs.getInt("quantity_received")).thenReturn(2);
        when(rs.getInt("outstanding")).thenReturn(3);
        when(rs.getString("status")).thenReturn(status.name());
        when(rs.getString("source")).thenReturn(source.name());
        when(rs.getTimestamp("created_at")).thenReturn(Timestamp.from(NOW));
        when(rs.getTimestamp("updated_at")).thenReturn(Timestamp.from(NOW));
        return rs;
    }

    private ResultSet mockStepStatusRow(
            UUID stepId, int order, String code, String name, int sent, int rec, int out, int elig) throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("snapshot_step_id", UUID.class)).thenReturn(stepId);
        when(rs.getInt("step_order")).thenReturn(order);
        when(rs.getString("operation_code")).thenReturn(code);
        when(rs.getString("operation_name")).thenReturn(name);
        when(rs.getInt("sent")).thenReturn(sent);
        when(rs.getInt("received")).thenReturn(rec);
        when(rs.getInt("outstanding")).thenReturn(out);
        when(rs.getInt("eligible")).thenReturn(elig);
        return rs;
    }

    private ResultSet mockAttentionRow(
            String type, String scNum, String prod, String dcNum, String vendor, int count) throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getString("alert_type")).thenReturn(type);
        when(rs.getObject("sc_id", UUID.class)).thenReturn(UUID.randomUUID());
        when(rs.getString("sc_number")).thenReturn(scNum);
        when(rs.getObject("sc_product_id", UUID.class)).thenReturn(UUID.randomUUID());
        when(rs.getString("product_name")).thenReturn(prod);
        when(rs.getObject("snapshot_step_id", UUID.class)).thenReturn(UUID.randomUUID());
        when(rs.getString("step_name")).thenReturn("Plating");
        when(rs.getObject("dc_id", UUID.class)).thenReturn(dcNum != null ? UUID.randomUUID() : null);
        when(rs.getString("dc_number")).thenReturn(dcNum);
        when(rs.getObject("vendor_id", UUID.class)).thenReturn(vendor != null ? UUID.randomUUID() : null);
        when(rs.getString("vendor_name")).thenReturn(vendor);
        when(rs.getInt("alert_count")).thenReturn(count);
        return rs;
    }
}
