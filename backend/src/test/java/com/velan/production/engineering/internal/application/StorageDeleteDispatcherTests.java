package com.velan.production.engineering.internal.application;

import com.velan.production.engineering.internal.domain.StorageDeleteOutboxStore;
import com.velan.production.engineering.internal.domain.StorageDeleteOutboxStore.StorageDeleteOutboxEvent;
import com.velan.production.shared.storage.FileStoragePort;
import com.velan.production.shared.storage.InMemoryFileStorage;
import com.velan.production.shared.storage.StorageProperties;
import java.io.ByteArrayInputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class StorageDeleteDispatcherTests {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-07T06:00:00Z");

    private StorageDeleteOutboxStore store;
    private InMemoryFileStorage storage;
    private ObjectMapper objectMapper;
    private TransactionTemplate txTemplate;

    @BeforeEach
    void setUp() {
        store = mock(StorageDeleteOutboxStore.class);
        storage = spy(new InMemoryFileStorage());
        objectMapper = new ObjectMapper();
        txTemplate = new TransactionTemplate(new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                return new SimpleTransactionStatus();
            }

            @Override
            public void commit(TransactionStatus status) {
            }

            @Override
            public void rollback(TransactionStatus status) {
            }
        });
    }

    @Test
    void successAndIdempotentMissingKeyMarkPublishedAndRecoverStale() {
        StorageDeleteDispatcher dispatcher = dispatcher(
                StorageCleanupProperties.defaults(),
                storageProps("r2"),
                storage,
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC));

        UUID id1 = UUID.randomUUID();
        UUID id2 = UUID.randomUUID();
        String existingKey = "sc/11111111-1111-1111-1111-111111111111/drawings/a.pdf";
        String missingKey = "sc/11111111-1111-1111-1111-111111111111/drawings/missing.pdf";
        storage.put(existingKey, new ByteArrayInputStream(new byte[]{1, 2}), 2, "application/pdf");

        when(store.recoverStaleInFlight(any(), any(), anyString())).thenReturn(1);
        when(store.claimBatch(50, FIXED_NOW)).thenReturn(List.of(
                event(id1, existingKey, 0),
                event(id2, missingKey, 0)));

        int processed = dispatcher.runOnce();

        assertEquals(2, processed);
        assertFalse(storage.exists(existingKey));
        verify(store).recoverStaleInFlight(eq(FIXED_NOW.minus(Duration.ofMinutes(5))), eq(FIXED_NOW), anyString());
        verify(store).markPublished(id1, FIXED_NOW);
        verify(store).markPublished(id2, FIXED_NOW);
    }

    @Test
    void transientFailuresScheduleRetriesAndExhaustedAttemptMarksDeadLetter() {
        FileStoragePort failingStorage = mock(FileStoragePort.class);
        doThrow(new IllegalStateException("R2 timeout")).when(failingStorage).delete(anyString());
        StorageDeleteDispatcher dispatcher = dispatcher(
                StorageCleanupProperties.defaults(),
                storageProps("r2"),
                failingStorage,
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC));

        UUID e0 = UUID.randomUUID();
        UUID e1 = UUID.randomUUID();
        UUID e2 = UUID.randomUUID();
        UUID e3 = UUID.randomUUID();
        UUID e4 = UUID.randomUUID();
        String key = "sc/11111111-1111-1111-1111-111111111111/drawings/retry.pdf";

        when(store.claimBatch(50, FIXED_NOW)).thenReturn(List.of(
                event(e0, key, 0),
                event(e1, key, 1),
                event(e2, key, 2),
                event(e3, key, 3),
                event(e4, key, 4)));

        int processed = dispatcher.runOnce();

        assertEquals(5, processed);
        verify(store).scheduleRetry(eq(e0), eq(1), eq(FIXED_NOW.plusSeconds(10)), anyString());
        verify(store).scheduleRetry(eq(e1), eq(2), eq(FIXED_NOW.plusSeconds(30)), anyString());
        verify(store).scheduleRetry(eq(e2), eq(3), eq(FIXED_NOW.plus(Duration.ofMinutes(2))), anyString());
        verify(store).scheduleRetry(eq(e3), eq(4), eq(FIXED_NOW.plus(Duration.ofMinutes(5))), anyString());
        verify(store).markDeadLetter(eq(e4), eq(5), anyString());
    }

    @Test
    void invalidPrefixGoesStraightToDeadLetterWithoutStorageCall() {
        StorageDeleteDispatcher dispatcher = dispatcher(
                StorageCleanupProperties.defaults(),
                storageProps("r2"),
                storage,
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC));

        UUID badPrefix = UUID.randomUUID();
        UUID missingField = UUID.randomUUID();
        when(store.claimBatch(50, FIXED_NOW)).thenReturn(List.of(
                event(badPrefix, "products/123/bad.pdf", 0),
                new StorageDeleteOutboxEvent(
                        missingField, UUID.randomUUID().toString(), "{}", "IN_FLIGHT", 0,
                        FIXED_NOW, FIXED_NOW, FIXED_NOW, null, null, null)));

        int processed = dispatcher.runOnce();

        assertEquals(2, processed);
        verify(storage, never()).delete(anyString());
        verify(store).markDeadLetter(eq(badPrefix), eq(1), anyString());
        verify(store).markDeadLetter(eq(missingField), eq(1), anyString());
    }

    @Test
    void disabledCleanupOrDisabledStorageLeavesRowsUntouched() {
        StorageCleanupProperties disabledCleanup = new StorageCleanupProperties(
                false, 50, Duration.ofSeconds(5), Duration.ofSeconds(60),
                Duration.ofMinutes(5), Duration.ofMinutes(4), StorageCleanupProperties.DEFAULT_RETRY_DELAYS);

        assertEquals(0, dispatcher(disabledCleanup, storageProps("r2"), storage, Clock.fixed(FIXED_NOW, ZoneOffset.UTC)).runOnce());
        assertEquals(0, dispatcher(StorageCleanupProperties.defaults(), storageProps("disabled"), storage, Clock.fixed(FIXED_NOW, ZoneOffset.UTC)).runOnce());
        verifyNoInteractions(store);
    }

    @Test
    void batchTimeBudgetReleasesRemainingClaimedRowsBackToPending() {
        AtomicInteger tick = new AtomicInteger(0);
        Clock advancingClock = new Clock() {
            @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public Instant instant() {
                // tick 0: claim/recovery, tick 1: deadline (+60s), tick 2..4: item 0 succeeds, tick 5: item 1 hits deadline (+65s)
                int call = tick.getAndIncrement();
                return call >= 4 ? FIXED_NOW.plusSeconds(65) : FIXED_NOW;
            }
        };

        StorageDeleteDispatcher dispatcher = dispatcher(
                StorageCleanupProperties.defaults(),
                storageProps("r2"),
                storage,
                advancingClock);

        UUID id1 = UUID.randomUUID();
        UUID id2 = UUID.randomUUID();
        UUID id3 = UUID.randomUUID();
        String key1 = "sc/11111111-1111-1111-1111-111111111111/drawings/1.pdf";
        String key2 = "sc/11111111-1111-1111-1111-111111111111/drawings/2.pdf";
        String key3 = "sc/11111111-1111-1111-1111-111111111111/drawings/3.pdf";

        when(store.claimBatch(anyInt(), any())).thenReturn(List.of(
                event(id1, key1, 0),
                event(id2, key2, 0),
                event(id3, key3, 0)));

        int processed = dispatcher.runOnce();

        assertEquals(1, processed);
        verify(store).markPublished(eq(id1), any());
        verify(store).releaseUnprocessed(eq(List.of(id2, id3)), any());
        verify(storage).delete(key1);
        verify(storage, never()).delete(key2);
        verify(storage, never()).delete(key3);
    }

    private StorageDeleteDispatcher dispatcher(
            StorageCleanupProperties cleanupProps,
            StorageProperties storageProps,
            FileStoragePort port,
            Clock clock) {
        return new StorageDeleteDispatcher(store, port, storageProps, cleanupProps, objectMapper, txTemplate, clock);
    }

    private static StorageProperties storageProps(String type) {
        return new StorageProperties(
                type,
                StorageProperties.DEFAULT_MAX_FILE_SIZE_BYTES,
                Duration.ofMinutes(5),
                20,
                new StorageProperties.LocalConfig("./.data/files"),
                "r2".equals(type)
                        ? new StorageProperties.R2Config("https://example.r2.cloudflarestorage.com", "bucket", "auto", "ak", "sk")
                        : null);
    }

    private static StorageDeleteOutboxEvent event(UUID id, String key, int attempts) {
        return new StorageDeleteOutboxEvent(
                id,
                UUID.randomUUID().toString(),
                "{\"file_id\":\"" + UUID.randomUUID() + "\",\"storage_key\":\"" + key + "\"}",
                "IN_FLIGHT",
                attempts,
                FIXED_NOW,
                FIXED_NOW,
                FIXED_NOW,
                null,
                null,
                UUID.randomUUID());
    }
}
