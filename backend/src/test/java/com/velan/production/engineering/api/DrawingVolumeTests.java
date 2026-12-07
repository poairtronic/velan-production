package com.velan.production.engineering.api;

import com.velan.production.engineering.internal.application.DrawingService;
import com.velan.production.engineering.internal.application.StorageCleanupProperties;
import com.velan.production.engineering.internal.application.StorageDeleteDispatcher;
import com.velan.production.engineering.internal.infrastructure.JdbcDrawingRepository;
import com.velan.production.integration.internal.infrastructure.JdbcStorageDeleteOutboxStore;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.storage.FileService;
import com.velan.production.shared.storage.InMemoryFileStorage;
import com.velan.production.shared.storage.StorageProperties;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DrawingVolumeTests {

    private static final byte[] PDF_BYTES = "%PDF-1.7\nvolume".getBytes(StandardCharsets.US_ASCII);

    @Test
    void worstCaseDrawingListDeletePurgeDrainAnd20MbUploadDbTimings() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_drawing_vol", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            InMemoryFileStorage storage = new InMemoryFileStorage();
            ObjectMapper mapper = new ObjectMapper();
            ObjectProvider<JdbcTemplate> jdbcProvider = providerOf(jdbc);
            DataSourceTransactionManager txManager = new DataSourceTransactionManager(ds);
            ObjectProvider<PlatformTransactionManager> txProvider = providerOf(txManager);

            DrawingService drawingService = new DrawingService(
                    new JdbcDrawingRepository(jdbcProvider, new JdbcStorageDeleteOutboxStore(jdbcProvider, mapper)),
                    storage,
                    FileService.forJdbc(storage, jdbcProvider),
                    storageProps(),
                    AuditService.forJdbc(jdbc, mapper),
                    txProvider);

            StorageDeleteDispatcher dispatcher = new StorageDeleteDispatcher(
                    new JdbcStorageDeleteOutboxStore(jdbcProvider, mapper),
                    storage,
                    storageProps(),
                    StorageCleanupProperties.defaults(),
                    mapper,
                    txProvider,
                    providerOf(Clock.systemUTC()));

            UUID deptId = UUID.randomUUID();
            UUID userId = UUID.randomUUID();
            UUID poId = UUID.randomUUID();
            UUID scId = UUID.randomUUID();
            jdbc.update("INSERT INTO departments (id, code, name) VALUES (?, 'DV', 'Dept Vol')", deptId);
            jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) VALUES (?, 'Vol', 'vol', 'h', 'EMP-V', ?)",
                    userId, deptId);
            jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                            + "VALUES (?, 'System', 'system_vol', 'h', 'EMP-SYSV', ?) ON CONFLICT (id) DO NOTHING",
                    FileService.SYSTEM_UPLOADER_ID, deptId);
            jdbc.update("INSERT INTO purchase_orders (id, po_number, source, status, created_by) VALUES (?, 'PO-VOL', 'MANUAL', 'ACTIVE', ?)", poId, userId);
            jdbc.update("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) VALUES (?, 'SC-VOL', ?, 'MANUAL', 'ACTIVE', ?)", scId, poId, userId);

            List<UUID> productIds = new ArrayList<>();
            List<UUID> scProductIds = new ArrayList<>();
            for (int p = 0; p < 16; p++) {
                UUID prodId = UUID.randomUUID();
                UUID scProdId = UUID.randomUUID();
                productIds.add(prodId);
                scProductIds.add(scProdId);
                jdbc.update("INSERT INTO products (id, name, active, is_extension) VALUES (?, ?, TRUE, FALSE)", prodId, "ProdVol-" + p);
                jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 10)", scProdId, scId, prodId);
            }

            // Bulk seed 16 x 20 product drawings + 20 SC drawings, each with 1 superseded version (680 drawings + 680 files)
            UUID sampleDrawingToDelete = null;
            for (int p = 0; p < 16; p++) {
                for (int d = 0; d < 20; d++) {
                    UUID curId = seedDrawingPair(jdbc, storage, scId, productIds.get(p), scProductIds.get(p), "PRODUCT_DRAWING", userId);
                    if (sampleDrawingToDelete == null) {
                        sampleDrawingToDelete = curId;
                    }
                }
            }
            for (int d = 0; d < 20; d++) {
                seedDrawingPair(jdbc, storage, scId, null, null, "SC_DRAWING", userId);
            }

            long t0 = System.nanoTime();
            List<DrawingResponse> currentOnly = drawingService.list(scId, null, false);
            long listCurrentMs = (System.nanoTime() - t0) / 1_000_000;
            assertEquals(340, currentOnly.size());
            assertTrue(listCurrentMs <= 300, "list(currentOnly) took " + listCurrentMs + " ms (> 300 ms)");

            long t1 = System.nanoTime();
            List<DrawingResponse> allVersions = drawingService.list(scId, null, true);
            long listAllMs = (System.nanoTime() - t1) / 1_000_000;
            assertEquals(680, allVersions.size());
            assertTrue(listAllMs <= 300, "list(includeSuperseded) took " + listAllMs + " ms (> 300 ms)");

            long t2 = System.nanoTime();
            drawingService.delete(sampleDrawingToDelete, "Volume test chain delete");
            long deleteChainMs = (System.nanoTime() - t2) / 1_000_000;

            // Purge SC and drain all outbox rows
            jdbc.update("UPDATE sc_headers SET status = 'ARCHIVED' WHERE id = ?", scId);
            UUID archiveFileId = UUID.randomUUID();
            jdbc.update("INSERT INTO files (id, sc_id, storage_key, file_name, content_type, size_bytes, checksum_sha256, uploaded_by) "
                    + "VALUES (?, NULL, ?, 'archive.pdf', 'application/pdf', 3, ?, ?)",
                    archiveFileId, "common/archive/" + archiveFileId + ".pdf", "0".repeat(64), userId);
            jdbc.update("INSERT INTO sc_archive_summary (id, sc_id, sc_number, status, excel_file_id, pdf_file_id, archived_at, approved_by, approved_at) "
                    + "VALUES (?, ?, 'SC-VOL', 'PURGE_APPROVED', ?, ?, NOW(), ?, NOW())",
                    UUID.randomUUID(), scId, archiveFileId, archiveFileId, userId);

            long t3 = System.nanoTime();
            jdbc.query("SELECT table_name, deleted_count FROM purge_sc(?)", rs -> { }, scId);
            long purgeMs = (System.nanoTime() - t3) / 1_000_000;

            long t4 = System.nanoTime();
            int drained = 0;
            while (true) {
                int n = dispatcher.runOnce();
                if (n == 0) {
                    break;
                }
                drained += n;
            }
            long drainMs = (System.nanoTime() - t4) / 1_000_000;
            assertEquals(680, drained);
            assertTrue(drainMs <= 60_000, "purge drain took " + drainMs + " ms (> 60,000 ms)");

            // 20 MB upload DB time excluding transfer (3 runs on a fresh ACTIVE SC)
            UUID sc20Id = UUID.randomUUID();
            jdbc.update("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) VALUES (?, 'SC-20MB', ?, 'MANUAL', 'ACTIVE', ?)", sc20Id, poId, userId);
            int twentyMb = 20 * 1024 * 1024;
            byte[] exact20Mb = new byte[twentyMb];
            System.arraycopy(PDF_BYTES, 0, exact20Mb, 0, PDF_BYTES.length);

            List<Long> uploadDbMs = new ArrayList<>();
            for (int r = 0; r < 3; r++) {
                MockMultipartFile file = new MockMultipartFile("file", "vol20-" + r + ".pdf", "application/pdf", exact20Mb);
                long start = System.nanoTime();
                drawingService.upload(sc20Id, null, file);
                uploadDbMs.add((System.nanoTime() - start) / 1_000_000);
            }
            Collections.sort(uploadDbMs);
            System.out.printf(
                    "VOLUME_RESULTS listCurrentMs=%d listAllMs=%d deleteChainMs=%d purgeMs=%d drainMs=%d upload20MbRuns=%s p50=%d max=%d%n",
                    listCurrentMs, listAllMs, deleteChainMs, purgeMs, drainMs, uploadDbMs, uploadDbMs.get(1), uploadDbMs.get(2));
        });
    }

    private static UUID seedDrawingPair(
            JdbcTemplate jdbc,
            InMemoryFileStorage storage,
            UUID scId,
            UUID productId,
            UUID scProductId,
            String kind,
            UUID userId) {
        UUID f1 = UUID.randomUUID();
        UUID f2 = UUID.randomUUID();
        UUID d1 = UUID.randomUUID();
        UUID d2 = UUID.randomUUID();
        String k1 = "sc/" + scId + "/drawings/" + f1 + ".pdf";
        String k2 = "sc/" + scId + "/drawings/" + f2 + ".pdf";
        storage.put(k1, new ByteArrayInputStream(PDF_BYTES), PDF_BYTES.length, "application/pdf");
        storage.put(k2, new ByteArrayInputStream(PDF_BYTES), PDF_BYTES.length, "application/pdf");

        jdbc.update("INSERT INTO files (id, sc_id, storage_key, file_name, content_type, size_bytes, checksum_sha256, uploaded_by) "
                + "VALUES (?, ?, ?, 'v1.pdf', 'application/pdf', ?, ?, ?)", f1, scId, k1, PDF_BYTES.length, "0".repeat(64), userId);
        jdbc.update("INSERT INTO files (id, sc_id, storage_key, file_name, content_type, size_bytes, checksum_sha256, uploaded_by) "
                + "VALUES (?, ?, ?, 'v2.pdf', 'application/pdf', ?, ?, ?)", f2, scId, k2, PDF_BYTES.length, "0".repeat(64), userId);

        jdbc.update("INSERT INTO drawing_documents (id, sc_id, product_id, sc_product_id, kind, file_id, created_by, is_current, version_no) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, TRUE, 2)", d2, scId, productId, scProductId, kind, f2, userId);
        jdbc.update("INSERT INTO drawing_documents (id, sc_id, product_id, sc_product_id, kind, file_id, created_by, is_current, version_no, superseded_at, superseded_by, superseded_by_drawing_id) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, FALSE, 1, NOW(), ?, ?)", d1, scId, productId, scProductId, kind, f1, userId, userId, d2);
        return d2;
    }

    private static StorageProperties storageProps() {
        return new StorageProperties(
                "memory",
                StorageProperties.DEFAULT_MAX_FILE_SIZE_BYTES,
                Duration.ofMinutes(5),
                20,
                new StorageProperties.LocalConfig("./.data/files"),
                null);
    }

    private static <T> ObjectProvider<T> providerOf(T instance) {
        return new ObjectProvider<>() {
            @Override public T getObject() { return instance; }
            @Override public T getIfAvailable() { return instance; }
            @Override public T getIfUnique() { return instance; }
        };
    }
}
