package com.velan.production.integration.internal.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.velan.production.integration.api.EcrOutboxEnqueuePort;
import com.velan.production.integration.api.EcrOutboxEnqueuePort.EnqueueResult;
import com.velan.production.integration.api.domain.EcrConnectorMode;
import com.velan.production.integration.api.domain.RmConnectorMode;
import com.velan.production.integration.internal.infrastructure.IntegrationProperties.EcrProperties;
import com.velan.production.integration.internal.infrastructure.IntegrationProperties.RmProperties;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;

class EcrExceptionEnqueueSweepJobTests {

    @Test
    @SuppressWarnings("unchecked")
    void sweepQueryExcludesMissingPoAndAlreadyLinkedRowsAndRespectsBatchSize() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        ObjectProvider<JdbcTemplate> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(jdbc);

        EcrOutboxEnqueuePort port = mock(EcrOutboxEnqueuePort.class);
        UUID id1 = UUID.randomUUID();
        when(jdbc.queryForList(anyString(), eq(UUID.class), eq(150))).thenReturn(List.of(id1));
        when(port.enqueue(List.of(id1))).thenReturn(new EnqueueResult(1, 0, 0, 0));

        IntegrationProperties props = new IntegrationProperties(
                RmProperties.disabledDefaults(), EcrProperties.disabledDefaults());
        EcrExceptionEnqueueSweepJob job = new EcrExceptionEnqueueSweepJob(provider, port, props);

        int count = job.runOnce();
        assertEquals(1, count);
        verify(port).enqueue(List.of(id1));

        String src = Files.readString(Path.of(
                "src/main/java/com/velan/production/integration/internal/infrastructure/EcrExceptionEnqueueSweepJob.java"));
        assertTrue(src.contains("qe.ecr_outbox_event_id IS NULL"));
        assertTrue(src.contains("sh.status <> 'CANCELLED'"));
        assertTrue(src.contains("pord.po_number IS NOT NULL"));
        assertTrue(src.contains("btrim(pord.po_number) <> ''"));
        assertTrue(src.contains("LIMIT ?"));
    }

    @Test
    void sweepQueryExcludesCancelledSizeCards() throws Exception {
        String src = Files.readString(Path.of(
                "src/main/java/com/velan/production/integration/internal/infrastructure/EcrExceptionEnqueueSweepJob.java"));
        assertTrue(src.contains("AND sh.status <> 'CANCELLED'"));
        assertTrue(src.contains("COALESCE(latest_disp.disposition, '') <> 'CONTINUE'"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void sweepDisabledReturnsZeroWithoutQuerying() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        ObjectProvider<JdbcTemplate> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(jdbc);
        EcrOutboxEnqueuePort port = mock(EcrOutboxEnqueuePort.class);

        EcrProperties ecrProps = new EcrProperties(
                false, EcrConnectorMode.DISABLED, null, null,
                EcrProperties.DEFAULT_CONNECT_TIMEOUT, EcrProperties.DEFAULT_READ_TIMEOUT,
                EcrProperties.DEFAULT_POLL_INTERVAL, EcrProperties.DEFAULT_RETRY_DELAYS,
                EcrProperties.DEFAULT_BATCH_SIZE, EcrProperties.DEFAULT_STALE_IN_FLIGHT_AFTER,
                Duration.ofMinutes(5), false, 150);
        IntegrationProperties props = new IntegrationProperties(
                new RmProperties(false, RmConnectorMode.DISABLED, null, null, null,
                        RmProperties.DEFAULT_POLL_INTERVAL, RmProperties.DEFAULT_CONNECT_TIMEOUT,
                        RmProperties.DEFAULT_READ_TIMEOUT, 0, RmProperties.DEFAULT_RETRY_BACKOFF, 1),
                ecrProps);

        EcrExceptionEnqueueSweepJob job = new EcrExceptionEnqueueSweepJob(provider, port, props);
        assertEquals(0, job.runOnce());
        verify(jdbc, never()).queryForList(anyString(), eq(UUID.class), eq(150));
    }

    @Test
    void ecrPropertiesRejectsSweepBatchSizeOutsideOneTo150() {
        EcrProperties valid = EcrProperties.disabledDefaults();
        assertTrue(valid.isEnqueueSweepBatchSizeValid());

        EcrProperties tooLarge = new EcrProperties(
                false, EcrConnectorMode.DISABLED, null, null,
                EcrProperties.DEFAULT_CONNECT_TIMEOUT, EcrProperties.DEFAULT_READ_TIMEOUT,
                EcrProperties.DEFAULT_POLL_INTERVAL, EcrProperties.DEFAULT_RETRY_DELAYS,
                EcrProperties.DEFAULT_BATCH_SIZE, EcrProperties.DEFAULT_STALE_IN_FLIGHT_AFTER,
                Duration.ofMinutes(5), true, 151);
        assertFalse(tooLarge.isEnqueueSweepBatchSizeValid());

        EcrProperties negative = new EcrProperties(
                false, EcrConnectorMode.DISABLED, null, null,
                EcrProperties.DEFAULT_CONNECT_TIMEOUT, EcrProperties.DEFAULT_READ_TIMEOUT,
                EcrProperties.DEFAULT_POLL_INTERVAL, EcrProperties.DEFAULT_RETRY_DELAYS,
                EcrProperties.DEFAULT_BATCH_SIZE, EcrProperties.DEFAULT_STALE_IN_FLIGHT_AFTER,
                Duration.ofMinutes(5), true, -1);
        assertFalse(negative.isEnqueueSweepBatchSizeValid());
    }
}
