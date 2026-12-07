package com.velan.production.engineering.api;

import com.velan.production.engineering.internal.application.StorageCleanupAdminService;
import com.velan.production.engineering.internal.application.StorageCleanupProperties;
import com.velan.production.engineering.internal.application.StorageDeleteDispatcher;
import com.velan.production.integration.api.StorageDeleteOutboxPort.StorageDeleteOutboxEvent;
import com.velan.production.integration.internal.infrastructure.JdbcStorageDeleteOutboxStore;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.storage.FileStoragePort;
import com.velan.production.shared.storage.InMemoryFileStorage;
import com.velan.production.shared.storage.StorageProperties;
import java.io.ByteArrayInputStream;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

class StorageCleanupIntegrationTests {

    @Test
    void claimBatchOrderingAndConcurrentDispatchersProcessEachKeyOnce() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_cleanup_concurrent", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            JdbcStorageDeleteOutboxStore store = new JdbcStorageDeleteOutboxStore(providerOf(jdbc), new ObjectMapper());

            Instant t1 = Instant.now().minusSeconds(60);
            Instant t2 = Instant.now().minusSeconds(30);
            UUID firstId = insertOutbox(jdbc, "sc/11111111-1111-1111-1111-111111111111/drawings/1.pdf", t1);
            UUID secondId = insertOutbox(jdbc, "sc/11111111-1111-1111-1111-111111111111/drawings/2.pdf", t2);

            List<StorageDeleteOutboxEvent> claimed = store.claimBatch(1, Instant.now());
            assertEquals(1, claimed.size());
            assertEquals(firstId, claimed.getFirst().id());

            store.releaseUnprocessed(List.of(firstId), Instant.now());

            List<String> deletedKeys = Collections.synchronizedList(new ArrayList<>());
            FileStoragePort trackingStorage = new InMemoryFileStorage() {
                @Override
                public void delete(String key) {
                    deletedKeys.add(key);
                    super.delete(key);
                }
            };
            trackingStorage.put("sc/11111111-1111-1111-1111-111111111111/drawings/1.pdf",
                    new ByteArrayInputStream(new byte[]{1}), 1, "application/pdf");
            trackingStorage.put("sc/11111111-1111-1111-1111-111111111111/drawings/2.pdf",
                    new ByteArrayInputStream(new byte[]{2}), 1, "application/pdf");

            StorageDeleteDispatcher d1 = dispatcher(ds, store, trackingStorage);
            StorageDeleteDispatcher d2 = dispatcher(ds, store, trackingStorage);

            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch go = new CountDownLatch(1);
            try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
                Future<Integer> f1 = pool.submit((Callable<Integer>) () -> {
                    ready.countDown();
                    go.await();
                    return d1.runOnce();
                });
                Future<Integer> f2 = pool.submit((Callable<Integer>) () -> {
                    ready.countDown();
                    go.await();
                    return d2.runOnce();
                });
                ready.await();
                go.countDown();
                assertEquals(2, f1.get() + f2.get());
            }

            assertEquals(2, deletedKeys.size());
            assertFalse(trackingStorage.exists("sc/11111111-1111-1111-1111-111111111111/drawings/1.pdf"));
            assertFalse(trackingStorage.exists("sc/11111111-1111-1111-1111-111111111111/drawings/2.pdf"));
            assertEquals("PUBLISHED", jdbc.queryForObject("SELECT status FROM outbox_events WHERE id = ?", String.class, firstId));
            assertEquals("PUBLISHED", jdbc.queryForObject("SELECT status FROM outbox_events WHERE id = ?", String.class, secondId));
        });
    }

    @Test
    void retryStateTransitionsStatusCountsAndDeadLetterRetryWork() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_cleanup_retry", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            JdbcStorageDeleteOutboxStore store = new JdbcStorageDeleteOutboxStore(providerOf(jdbc), new ObjectMapper());

            FileStoragePort failing = mock(FileStoragePort.class);
            doThrow(new IllegalStateException("R2 down")).when(failing).delete(anyString());
            StorageDeleteDispatcher dispatcher = dispatcher(ds, store, failing);

            UUID id = insertOutbox(jdbc, "sc/22222222-2222-2222-2222-222222222222/drawings/fail.pdf", Instant.now().minusSeconds(10));
            for (int i = 0; i < 5; i++) {
                jdbc.update("UPDATE outbox_events SET next_retry_at = NOW() - INTERVAL '1 second' WHERE id = ?", id);
                dispatcher.runOnce();
            }

            assertEquals("DEAD_LETTER", jdbc.queryForObject("SELECT status FROM outbox_events WHERE id = ?", String.class, id));

            StorageCleanupAdminService adminService = new StorageCleanupAdminService(
                    store,
                    StorageCleanupProperties.defaults(),
                    storageProps(),
                    AuditService.forJdbc(jdbc, new ObjectMapper()),
                    providerOf(Clock.systemUTC()));

            StorageCleanupStatusResponse status = adminService.getStatus();
            assertEquals(1L, status.countsByStatus().get("DEAD_LETTER"));

            StorageCleanupDeadLetterResponse retried = adminService.retryDeadLetter(id, "Manual retry after R2 recovery");
            assertEquals("PENDING", retried.status());
            assertEquals(0, retried.attempts());
            assertNotNull(adminService.getStatus().oldestPendingAgeSeconds());
        });
    }

    @Test
    void twoDispatchersOn200RowsDeliverEachKeyExactlyOnce() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_cleanup_200", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            JdbcStorageDeleteOutboxStore store = new JdbcStorageDeleteOutboxStore(providerOf(jdbc), new ObjectMapper());

            List<String> deletedKeys = Collections.synchronizedList(new ArrayList<>());
            FileStoragePort trackingStorage = new InMemoryFileStorage() {
                @Override public void delete(String key) {
                    deletedKeys.add(key);
                    super.delete(key);
                }
            };
            for (int i = 0; i < 200; i++) {
                String key = "sc/33333333-3333-3333-3333-333333333333/drawings/k-" + i + ".pdf";
                trackingStorage.put(key, new ByteArrayInputStream(new byte[]{1}), 1, "application/pdf");
                insertOutbox(jdbc, key, Instant.now().minusSeconds(10));
            }

            StorageDeleteDispatcher d1 = dispatcher(ds, store, trackingStorage);
            StorageDeleteDispatcher d2 = dispatcher(ds, store, trackingStorage);

            try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
                CountDownLatch ready = new CountDownLatch(2);
                CountDownLatch go = new CountDownLatch(1);
                Future<Integer> f1 = pool.submit(() -> drainAll(d1, ready, go));
                Future<Integer> f2 = pool.submit(() -> drainAll(d2, ready, go));
                ready.await();
                go.countDown();
                assertEquals(200, f1.get() + f2.get());
            }

            assertEquals(200, deletedKeys.size());
            assertEquals(200, deletedKeys.stream().distinct().count());
            assertEquals(200L, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM outbox_events WHERE event_type = 'STORAGE_DELETE' AND status = 'PUBLISHED'", Long.class));
        });
    }

    @Test
    void retryScheduledRowsClaimedOnlyWhenDueAndStaleInFlightRecovered() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_cleanup_due_stale", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            JdbcStorageDeleteOutboxStore store = new JdbcStorageDeleteOutboxStore(providerOf(jdbc), new ObjectMapper());
            InMemoryFileStorage storage = new InMemoryFileStorage();
            StorageDeleteDispatcher dispatcher = dispatcher(ds, store, storage);

            UUID futureId = insertOutbox(jdbc, "sc/44444444-4444-4444-4444-444444444444/drawings/future.pdf",
                    Instant.now().plusSeconds(300));
            jdbc.update("UPDATE outbox_events SET status = 'RETRY_SCHEDULED' WHERE id = ?", futureId);

            UUID staleId = insertOutbox(jdbc, "sc/44444444-4444-4444-4444-444444444444/drawings/stale.pdf",
                    Instant.now().minusSeconds(10));
            jdbc.update("UPDATE outbox_events SET status = 'IN_FLIGHT', attempt_started_at = NOW() - INTERVAL '10 minutes' WHERE id = ?", staleId);

            int firstRun = dispatcher.runOnce();
            assertEquals(1, firstRun);
            assertEquals("PUBLISHED", jdbc.queryForObject("SELECT status FROM outbox_events WHERE id = ?", String.class, staleId));
            assertEquals("RETRY_SCHEDULED", jdbc.queryForObject("SELECT status FROM outbox_events WHERE id = ?", String.class, futureId));

            jdbc.update("UPDATE outbox_events SET next_retry_at = NOW() - INTERVAL '1 second' WHERE id = ?", futureId);
            int secondRun = dispatcher.runOnce();
            assertEquals(1, secondRun);
            assertEquals("PUBLISHED", jdbc.queryForObject("SELECT status FROM outbox_events WHERE id = ?", String.class, futureId));
        });
    }

    @Test
    void purgeScFollowedByDispatcherRemovesObjectsFromLocalStorage(@org.junit.jupiter.api.io.TempDir java.nio.file.Path tempDir) throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_cleanup_purge", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            com.velan.production.shared.storage.LocalDiskFileStorage local =
                    new com.velan.production.shared.storage.LocalDiskFileStorage(tempDir);
            JdbcStorageDeleteOutboxStore store = new JdbcStorageDeleteOutboxStore(providerOf(jdbc), new ObjectMapper());
            StorageDeleteDispatcher dispatcher = dispatcher(ds, store, local);

            UUID deptId = UUID.randomUUID();
            UUID userId = UUID.randomUUID();
            UUID poId = UUID.randomUUID();
            UUID scId = UUID.randomUUID();
            jdbc.update("INSERT INTO departments (id, code, name) VALUES (?, 'DP', 'Dept P')", deptId);
            jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) VALUES (?, 'Admin', 'adminp', 'h', 'EMP-P', ?)",
                    userId, deptId);
            jdbc.update("INSERT INTO purchase_orders (id, po_number, source, status, created_by) VALUES (?, 'PO-P', 'MANUAL', 'ACTIVE', ?)", poId, userId);
            jdbc.update("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) VALUES (?, 'SC-P', ?, 'MANUAL', 'ARCHIVED', ?)",
                    scId, poId, userId);
            UUID archiveFileId = UUID.randomUUID();
            jdbc.update("INSERT INTO files (id, sc_id, storage_key, file_name, content_type, size_bytes, checksum_sha256, uploaded_by) "
                    + "VALUES (?, NULL, ?, 'archive.pdf', 'application/pdf', 3, ?, ?)",
                    archiveFileId, "common/archive/" + archiveFileId + ".pdf", "0".repeat(64), userId);
            jdbc.update("INSERT INTO sc_archive_summary (id, sc_id, sc_number, status, excel_file_id, pdf_file_id, archived_at, approved_by, approved_at) "
                    + "VALUES (?, ?, 'SC-P', 'PURGE_APPROVED', ?, ?, NOW(), ?, NOW())",
                    UUID.randomUUID(), scId, archiveFileId, archiveFileId, userId);

            List<String> keys = List.of(
                    "sc/" + scId + "/drawings/1.pdf",
                    "sc/" + scId + "/drawings/2.pdf",
                    "sc/" + scId + "/drawings/3.pdf");
            for (String key : keys) {
                local.put(key, new ByteArrayInputStream(new byte[]{1, 2, 3}), 3, "application/pdf");
                jdbc.update("INSERT INTO files (id, sc_id, storage_key, file_name, content_type, size_bytes, checksum_sha256, uploaded_by) "
                        + "VALUES (?, ?, ?, 'f.pdf', 'application/pdf', 3, ?, ?)",
                        UUID.randomUUID(), scId, key, "0".repeat(64), userId);
            }

            jdbc.query("SELECT table_name, deleted_count FROM purge_sc(?)", rs -> { }, scId);
            for (String key : keys) {
                assertFalse(!local.exists(key));
            }

            int processed = dispatcher.runOnce();
            assertEquals(3, processed);
            for (String key : keys) {
                assertFalse(local.exists(key));
            }
        });
    }

    @Test
    void keyOutsideScPrefixGoesToDeadLetterWithoutStorageCall() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_cleanup_prefix", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            JdbcStorageDeleteOutboxStore store = new JdbcStorageDeleteOutboxStore(providerOf(jdbc), new ObjectMapper());
            FileStoragePort storage = mock(FileStoragePort.class);
            StorageDeleteDispatcher dispatcher = dispatcher(ds, store, storage);

            UUID badId = insertOutbox(jdbc, "products/999/bad.pdf", Instant.now().minusSeconds(10));
            assertEquals(1, dispatcher.runOnce());
            assertEquals("DEAD_LETTER", jdbc.queryForObject("SELECT status FROM outbox_events WHERE id = ?", String.class, badId));
            org.mockito.Mockito.verifyNoInteractions(storage);
        });
    }

    private static int drainAll(StorageDeleteDispatcher d, CountDownLatch ready, CountDownLatch go) throws Exception {
        ready.countDown();
        go.await();
        int total = 0;
        while (true) {
            int n = d.runOnce();
            if (n == 0) {
                break;
            }
            total += n;
        }
        return total;
    }

    private static UUID insertOutbox(JdbcTemplate jdbc, String storageKey, Instant nextRetryAt) {
        UUID id = UUID.randomUUID();
        UUID fileId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO outbox_events (id, aggregate_type, aggregate_id, event_type, payload, status, attempts, next_retry_at, sc_id)
                VALUES (?, 'FILE', ?, 'STORAGE_DELETE', ?::jsonb, 'PENDING', 0, ?, ?)
                """,
                id,
                fileId.toString(),
                "{\"file_id\":\"" + fileId + "\",\"storage_key\":\"" + storageKey + "\"}",
                Timestamp.from(nextRetryAt),
                scId);
        return id;
    }

    private static StorageDeleteDispatcher dispatcher(DataSource ds, JdbcStorageDeleteOutboxStore store, FileStoragePort storage) {
        return new StorageDeleteDispatcher(
                store,
                storage,
                storageProps(),
                StorageCleanupProperties.defaults(),
                new ObjectMapper(),
                providerOf(new DataSourceTransactionManager(ds)),
                providerOf(Clock.systemUTC()));
    }

    private static StorageProperties storageProps() {
        return new StorageProperties(
                "r2",
                StorageProperties.DEFAULT_MAX_FILE_SIZE_BYTES,
                Duration.ofMinutes(5),
                20,
                new StorageProperties.LocalConfig("./.data/files"),
                new StorageProperties.R2Config("https://example.r2.cloudflarestorage.com", "bucket", "auto", "ak", "sk"));
    }

    private static <T> ObjectProvider<T> providerOf(T instance) {
        return new ObjectProvider<>() {
            @Override public T getObject() { return instance; }
            @Override public T getIfAvailable() { return instance; }
            @Override public T getIfUnique() { return instance; }
        };
    }
}
