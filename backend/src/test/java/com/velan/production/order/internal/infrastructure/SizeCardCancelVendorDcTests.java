package com.velan.production.order.internal.infrastructure;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.velan.production.vendor.api.domain.VendorDcStatus;
import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;

class SizeCardCancelVendorDcTests {

    @Test
    @SuppressWarnings("unchecked")
    void cascadeCancelCancelsOpenDcsAndLeavesClosedDcsUntouched() throws Exception {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        ObjectProvider<JdbcTemplate> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(jdbcTemplate);
        JdbcOrderRepository repository = new JdbcOrderRepository(provider);

        AtomicReference<String> dcCancelSql = new AtomicReference<>();
        AtomicReference<Object[]> capturedOpenStates = new AtomicReference<>();
        PreparedStatement ps = mock(PreparedStatement.class);
        Connection con = mock(Connection.class);
        Array sqlArray = mock(Array.class);
        when(con.prepareStatement(anyString())).thenAnswer(inv -> {
            dcCancelSql.set(inv.getArgument(0));
            return ps;
        });
        when(con.createArrayOf(anyString(), any(Object[].class))).thenAnswer(inv -> {
            capturedOpenStates.set(inv.getArgument(1));
            return sqlArray;
        });
        when(jdbcTemplate.update(any(PreparedStatementCreator.class))).thenAnswer(inv -> {
            PreparedStatementCreator psc = inv.getArgument(0);
            psc.createPreparedStatement(con);
            return 2;
        });

        UUID scId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-11T10:00:00Z");

        repository.cascadeCancelPiecesAndOperations(scId, actorId, now, "Customer cancelled order");

        String sql = dcCancelSql.get();
        assertTrue(sql.contains("UPDATE vendor_dc_trackers"));
        assertTrue(sql.contains("SET status = 'CANCELLED'"));
        assertTrue(sql.contains("WHERE sc_id = ? AND status = ANY(?)"));
        assertArrayEquals(VendorDcStatus.openStateNames(), capturedOpenStates.get());

        verify(ps).setString(1, "Customer cancelled order");
        verify(ps).setObject(2, actorId);
        verify(ps).setTimestamp(3, Timestamp.from(now));
        verify(ps).setTimestamp(4, Timestamp.from(now));
        verify(ps).setObject(5, scId);
        verify(ps).setArray(6, sqlArray);
        assertEquals(3, VendorDcStatus.openStateNames().length);
    }
}
