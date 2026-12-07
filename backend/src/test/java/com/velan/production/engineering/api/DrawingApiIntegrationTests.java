package com.velan.production.engineering.api;

import com.velan.production.engineering.internal.application.DrawingContent;
import com.velan.production.engineering.internal.application.DrawingService;
import com.velan.production.engineering.internal.infrastructure.JdbcDrawingRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.storage.FileService;
import com.velan.production.shared.storage.FileStoragePort;
import com.velan.production.shared.storage.InMemoryFileStorage;
import com.velan.production.shared.storage.LocalDiskFileStorage;
import com.velan.production.shared.storage.StorageProperties;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Connection;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.mock.web.MockMultipartFile;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DrawingApiIntegrationTests {

    private static final byte[] PDF_BYTES = "%PDF-1.7\nvelan-drawing".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] PNG_BYTES = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};

    @Test
    void uploadListReplaceDeleteAndOutboxWorkWithInMemoryStorage() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_drawing_flow", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            AtomicInteger queryCounter = new AtomicInteger();
            DataSource countingDs = countingDataSource(ds, queryCounter);
            JdbcTemplate jdbc = new JdbcTemplate(countingDs);
            InMemoryFileStorage storage = new InMemoryFileStorage();
            DrawingService service = buildService(countingDs, jdbc, storage);

            SeedIds ids = seedSizeCardAndProduct(jdbc, "DRAFT_INTAKE");
            MockMultipartFile pdf = new MockMultipartFile("file", "spec.pdf", "application/pdf", PDF_BYTES);
            MockMultipartFile png = new MockMultipartFile("file", "spec_v2.png", "image/png", PNG_BYTES);

            DrawingResponse v1 = service.upload(ids.scId(), ids.scProductId(), pdf);
            DrawingResponse v2 = service.replace(v1.drawingId(), png);
            assertEquals(2, v2.versionNo());
            assertTrue(v2.isCurrent());

            queryCounter.set(0);
            List<DrawingResponse> currentOnly = service.list(ids.scId(), ids.scProductId(), false);
            assertTrue(queryCounter.get() <= 2);
            assertEquals(1, currentOnly.size());
            assertEquals(v2.drawingId(), currentOnly.getFirst().drawingId());

            queryCounter.set(0);
            List<DrawingResponse> allVersions = service.list(ids.scId(), ids.scProductId(), true);
            assertTrue(queryCounter.get() <= 2);
            assertEquals(2, allVersions.size());
            assertFalse(allVersions.getFirst().isCurrent());

            service.delete(v2.drawingId(), "Admin deleting obsolete chain");

            Integer remainingDrawings = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM drawing_documents WHERE sc_id = ?", Integer.class, ids.scId());
            Integer outboxCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM outbox_events WHERE sc_id = ? AND event_type = 'STORAGE_DELETE' AND status = 'PENDING'",
                    Integer.class, ids.scId());
            assertEquals(0, remainingDrawings);
            assertEquals(2, outboxCount);
        });
    }

    @Test
    void enforcesCapOf20UnderConcurrency() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_drawing_cap", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            DrawingService service = buildService(ds, jdbc, new InMemoryFileStorage());

            SeedIds ids = seedSizeCardAndProduct(jdbc, "DRAFT_INTAKE");
            int threads = 25;
            CountDownLatch ready = new CountDownLatch(threads);
            CountDownLatch go = new CountDownLatch(1);
            List<Callable<Boolean>> tasks = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                int idx = i;
                tasks.add(() -> {
                    ready.countDown();
                    go.await();
                    try {
                        service.upload(ids.scId(), ids.scProductId(),
                                new MockMultipartFile("file", "d" + idx + ".pdf", "application/pdf", PDF_BYTES));
                        return true;
                    } catch (BusinessRuleException ex) {
                        return false;
                    }
                });
            }

            try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
                List<Future<Boolean>> futures = new ArrayList<>();
                for (Callable<Boolean> task : tasks) {
                    futures.add(pool.submit(task));
                }
                ready.await();
                go.countDown();
                int succeeded = 0;
                for (Future<Boolean> f : futures) {
                    if (Boolean.TRUE.equals(f.get())) {
                        succeeded++;
                    }
                }
                assertEquals(20, succeeded);
            }
        });
    }

    @Test
    void enforcesStateRulesAndLocalStorageDownloadVsContent(@TempDir Path tempDir) throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_drawing_state", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            LocalDiskFileStorage local = new LocalDiskFileStorage(tempDir);
            DrawingService service = buildService(ds, jdbc, local);

            SeedIds ids = seedSizeCardAndProduct(jdbc, "ACTIVE");
            MockMultipartFile pdf = new MockMultipartFile("file", "active.pdf", "application/pdf", PDF_BYTES);
            DrawingResponse uploaded = service.upload(ids.scId(), null, pdf);

            assertThrows(BusinessRuleException.class, () -> service.replace(uploaded.drawingId(), pdf));
            assertThrows(ConflictException.class, () -> service.getDownloadLink(uploaded.drawingId()));
            DrawingContent content = service.getContent(uploaded.drawingId());
            assertArrayEquals(PDF_BYTES, content.stream().readAllBytes());

            jdbc.update("UPDATE sc_headers SET status = 'CANCELLED' WHERE id = ?", ids.scId());
            assertThrows(BusinessRuleException.class, () -> service.upload(ids.scId(), null, pdf));
            assertThrows(BusinessRuleException.class, () -> service.delete(uploaded.drawingId(), "Reason longer than ten"));
        });
    }

    private static DrawingService buildService(DataSource ds, JdbcTemplate jdbc, FileStoragePort storage) {
        ObjectMapper mapper = new ObjectMapper();
        ObjectProvider<JdbcTemplate> jdbcProvider = new ObjectProvider<>() {
            @Override public JdbcTemplate getObject() { return jdbc; }
            @Override public JdbcTemplate getIfAvailable() { return jdbc; }
            @Override public JdbcTemplate getIfUnique() { return jdbc; }
        };
        JdbcDrawingRepository repo = new JdbcDrawingRepository(jdbcProvider, mapper);
        FileService fileService = FileService.forJdbc(storage, jdbcProvider);
        AuditService auditService = AuditService.forJdbc(jdbc, mapper);
        StorageProperties props = new StorageProperties(
                "memory",
                StorageProperties.DEFAULT_MAX_FILE_SIZE_BYTES,
                Duration.ofMinutes(5),
                20,
                new StorageProperties.LocalConfig("./.data/files"),
                null);
        DataSourceTransactionManager txManager = new DataSourceTransactionManager(ds);
        ObjectProvider<org.springframework.transaction.PlatformTransactionManager> txProvider = new ObjectProvider<>() {
            @Override public org.springframework.transaction.PlatformTransactionManager getObject() { return txManager; }
            @Override public org.springframework.transaction.PlatformTransactionManager getIfAvailable() { return txManager; }
            @Override public org.springframework.transaction.PlatformTransactionManager getIfUnique() { return txManager; }
        };
        return new DrawingService(repo, storage, fileService, props, auditService, txProvider);
    }

    private static SeedIds seedSizeCardAndProduct(JdbcTemplate jdbc, String scStatus) {
        UUID poId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();
        UUID scProductId = UUID.randomUUID();
        jdbc.update("INSERT INTO purchase_orders (id, po_number, source, status) VALUES (?, ?, 'MANUAL', 'ACTIVE')",
                poId, "PO-" + poId.toString().substring(0, 8));
        jdbc.update("INSERT INTO sc_headers (id, sc_number, po_id, source, status) VALUES (?, ?, ?, 'MANUAL', ?)",
                scId, "SC-" + scId.toString().substring(0, 8), poId, scStatus);
        jdbc.update("INSERT INTO products (id, name, active, is_extension) VALUES (?, ?, TRUE, FALSE)",
                productId, "Prod-" + productId.toString().substring(0, 8));
        jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 10)",
                scProductId, scId, productId);
        return new SeedIds(scId, scProductId);
    }

    private static DataSource countingDataSource(DataSource delegate, AtomicInteger counter) {
        return (DataSource) Proxy.newProxyInstance(
                DataSource.class.getClassLoader(),
                new Class[]{DataSource.class},
                (proxy, method, args) -> {
                    Object result = method.invoke(delegate, args);
                    if ("getConnection".equals(method.getName()) && result instanceof Connection conn) {
                        return Proxy.newProxyInstance(
                                Connection.class.getClassLoader(),
                                new Class[]{Connection.class},
                                (cProxy, cMethod, cArgs) -> {
                                    if ("prepareStatement".equals(cMethod.getName())
                                            || "createStatement".equals(cMethod.getName())) {
                                        counter.incrementAndGet();
                                    }
                                    return cMethod.invoke(conn, cArgs);
                                });
                    }
                    return result;
                });
    }

    private record SeedIds(UUID scId, UUID scProductId) {
    }
}
