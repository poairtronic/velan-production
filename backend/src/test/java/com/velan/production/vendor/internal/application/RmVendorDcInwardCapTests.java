package com.velan.production.vendor.internal.application;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.velan.production.quality.api.VendorReturnQcPort;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionService;
import com.velan.production.vendor.api.domain.VendorDcSource;
import com.velan.production.vendor.api.domain.VendorDcStatus;
import com.velan.production.vendor.internal.domain.InwardCommand;
import com.velan.production.vendor.internal.domain.VendorDcTracker;
import com.velan.production.vendor.internal.infrastructure.JdbcVendorDcRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.RowMapper;

class RmVendorDcInwardCapTests {

    private static final Instant NOW = Instant.parse("2026-12-11T10:00:00Z");

    @Test
    @SuppressWarnings("unchecked")
    void rejectsRmInwardExceedingRmReceivedQtyIncludingSplitSiblings() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        VendorReturnQcPort qcPort = mock(VendorReturnQcPort.class);
        PermissionService perm = mock(PermissionService.class);
        when(perm.has(VendorReturnTagService.PERMISSION_VENDOR_RETURN_TAG)).thenReturn(true);

        UUID dcId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID prodId = UUID.randomUUID();
        UUID stepId = UUID.randomUUID();
        UUID vendId = UUID.randomUUID();

        when(jdbc.query(anyString(), any(ResultSetExtractor.class), any())).thenReturn(null);
        when(jdbc.query(anyString(), any(RowMapper.class), any())).thenReturn(List.of(
                new VendorDcTracker(
                        dcId, scId, prodId, stepId, vendId, "SDC/1", 6, 1,
                        VendorDcStatus.PARTIAL, VendorDcSource.RM, "rm-dc-1",
                        null, null, null, NOW, NOW)));
        when(jdbc.queryForObject(anyString(), any(RowMapper.class), any()))
                .thenReturn(2); // fallback

        // Use Answer on queryForObject to return RmCapRow(rmReceivedQty=3, lineTaggedQty=2)
        when(jdbc.queryForObject(anyString(), any(RowMapper.class), any(UUID.class)))
                .thenAnswer(inv -> {
                    RowMapper<?> mapper = inv.getArgument(1);
                    java.sql.ResultSet rs = mock(java.sql.ResultSet.class);
                    when(rs.getInt("rm_received_qty")).thenReturn(3);
                    when(rs.getInt("line_tagged_qty")).thenReturn(2);
                    return mapper.mapRow(rs, 0);
                });

        JdbcVendorDcRepository repo = new JdbcVendorDcRepository(jdbc);
        VendorReturnTagService service = new VendorReturnTagService(
                repo, qcPort, mock(AuditService.class), perm, Clock.fixed(NOW, ZoneOffset.UTC));
        AuthenticatedUser actor = new AuthenticatedUser(UUID.randomUUID(), "qc@velan.local", List.of("QC"), false);

        // Trying to tag 2 pieces when rm_received_qty=3 and already lineTaggedQty=2 -> 4 > 3 -> ConflictException
        assertThrows(ConflictException.class,
                () -> service.inward(new InwardCommand(dcId, 2, List.of(UUID.randomUUID(), UUID.randomUUID())), actor));
    }
}
