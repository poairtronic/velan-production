package com.velan.production.engineering.api;

import com.velan.production.engineering.internal.application.DrawingContent;
import com.velan.production.engineering.internal.application.DrawingService;
import com.velan.production.engineering.internal.infrastructure.JdbcDrawingRepository;
import com.velan.production.integration.internal.infrastructure.JdbcStorageDeleteOutboxStore;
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
            int threads = 21;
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

            jdbc.update("UPDATE sc_headers SET status = 'CANCELLED', cancel_reason = 'Test cancel reason', cancelled_by = created_by, cancelled_at = NOW() WHERE id = ?", ids.scId());
            assertThrows(BusinessRuleException.class, () -> service.upload(ids.scId(), null, pdf));
            assertThrows(BusinessRuleException.class, () -> service.delete(uploaded.drawingId(), "Reason longer than ten"));
        });
    }

    @Test
    void concurrentReplacesOneSucceedsOtherReturns409() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_drawing_replace_race", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            DrawingService service = buildService(ds, jdbc, new InMemoryFileStorage());

            SeedIds ids = seedSizeCardAndProduct(jdbc, "DRAFT_INTAKE");
            DrawingResponse v1 = service.upload(ids.scId(), ids.scProductId(),
                    new MockMultipartFile("file", "v1.pdf", "application/pdf", PDF_BYTES));

            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch go = new CountDownLatch(1);
            List<Callable<String>> tasks = List.of(
                    () -> {
                        ready.countDown();
                        go.await();
                        try {
                            service.replace(v1.drawingId(), new MockMultipartFile("file", "v2a.png", "image/png", PNG_BYTES));
                            return "OK";
                        } catch (ConflictException ex) {
                            return "409";
                        }
                    },
                    () -> {
                        ready.countDown();
                        go.await();
                        try {
                            service.replace(v1.drawingId(), new MockMultipartFile("file", "v2b.png", "image/png", PNG_BYTES));
                            return "OK";
                        } catch (ConflictException ex) {
                            return "409";
                        }
                    });

            try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
                Future<String> f1 = pool.submit(tasks.get(0));
                Future<String> f2 = pool.submit(tasks.get(1));
                ready.await();
                go.countDown();
                List<String> outcomes = List.of(f1.get(), f2.get());
                assertEquals(1, outcomes.stream().filter("OK"::equals).count());
                assertEquals(1, outcomes.stream().filter("409"::equals).count());
            }
        });
    }

    @Test
    void deleteVsReplaceRaceEndsConsistentWithout500() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_drawing_del_rep_race", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            DrawingService service = buildService(ds, jdbc, new InMemoryFileStorage());

            SeedIds ids = seedSizeCardAndProduct(jdbc, "DRAFT_INTAKE");
            DrawingResponse v1 = service.upload(ids.scId(), ids.scProductId(),
                    new MockMultipartFile("file", "v1.pdf", "application/pdf", PDF_BYTES));

            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch go = new CountDownLatch(1);
            try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
                Future<String> del = pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    service.delete(v1.drawingId(), "Admin deleting during replace race");
                    return "DELETED";
                });
                Future<String> rep = pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    try {
                        service.replace(v1.drawingId(), new MockMultipartFile("file", "v2.png", "image/png", PNG_BYTES));
                        return "REPLACED";
                    } catch (com.velan.production.shared.error.NotFoundException | ConflictException ex) {
                        return "BLOCKED";
                    }
                });
                ready.await();
                go.countDown();
                assertEquals("DELETED", del.get());
                String repOutcome = rep.get();
                assertTrue("REPLACED".equals(repOutcome) || "BLOCKED".equals(repOutcome));
            }
        });
    }

    @Test
    void deleteThreeVersionChainEnqueuesThreeOutboxRowsAndDeletesAllRows() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_drawing_3chain", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            DrawingService service = buildService(ds, jdbc, new InMemoryFileStorage());

            SeedIds ids = seedSizeCardAndProduct(jdbc, "DRAFT_INTAKE");
            DrawingResponse v1 = service.upload(ids.scId(), ids.scProductId(),
                    new MockMultipartFile("file", "v1.pdf", "application/pdf", PDF_BYTES));
            DrawingResponse v2 = service.replace(v1.drawingId(),
                    new MockMultipartFile("file", "v2.png", "image/png", PNG_BYTES));
            DrawingResponse v3 = service.replace(v2.drawingId(),
                    new MockMultipartFile("file", "v3.pdf", "application/pdf", PDF_BYTES));

            service.delete(v3.drawingId(), "Deleting 3-version chain");

            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM drawing_documents WHERE sc_id = ?", Integer.class, ids.scId()));
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM files WHERE sc_id = ?", Integer.class, ids.scId()));
            List<String> payloads = jdbc.queryForList(
                    "SELECT payload::text FROM outbox_events WHERE sc_id = ? AND event_type = 'STORAGE_DELETE'",
                    String.class, ids.scId());
            assertEquals(3, payloads.size());
            for (String p : payloads) {
                assertTrue(p.contains("storage_key"));
            }
        });
    }

    @Test
    void rejectsProductFromAnotherSizeCardAndCompensatesOnDbFailure() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_drawing_cross_sc", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            InMemoryFileStorage storage = new InMemoryFileStorage();
            List<String> putKeys = new ArrayList<>();
            FileStoragePort trackingStorage = new FileStoragePort() {
                @Override public void put(String key, java.io.InputStream data, long contentLength, String contentType) {
                    putKeys.add(key);
                    storage.put(key, data, contentLength, contentType);
                }
                @Override public java.io.InputStream get(String key) { return storage.get(key); }
                @Override public void delete(String key) { storage.delete(key); }
                @Override public boolean exists(String key) { return storage.exists(key); }
            };
            DrawingService service = buildService(ds, jdbc, trackingStorage);

            SeedIds scA = seedSizeCardAndProduct(jdbc, "DRAFT_INTAKE");
            SeedIds scB = seedSizeCardAndProduct(jdbc, "DRAFT_INTAKE");
            MockMultipartFile pdf = new MockMultipartFile("file", "cross.pdf", "application/pdf", PDF_BYTES);

            assertThrows(com.velan.production.shared.error.NotFoundException.class,
                    () -> service.upload(scA.scId(), scB.scProductId(), pdf));
            assertEquals(1, putKeys.size());
            assertFalse(storage.exists(putKeys.getFirst()));

            assertThrows(com.velan.production.shared.error.NotFoundException.class,
                    () -> service.upload(UUID.randomUUID(), null, pdf));
            assertEquals(2, putKeys.size());
            assertFalse(storage.exists(putKeys.get(1)));
        });
    }

    @Test
    void localStorageEndToEnd20MbAccepted20MbPlus1RejectedAndContentVerified(@TempDir Path tempDir) throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_drawing_local_20mb", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            LocalDiskFileStorage local = new LocalDiskFileStorage(tempDir);
            DrawingService service = buildService(ds, jdbc, local);
            DrawingController controller = new DrawingController(service);

            SeedIds ids = seedSizeCardAndProduct(jdbc, "DRAFT_INTAKE");
            int twentyMb = 20 * 1024 * 1024;
            byte[] exact20Mb = new byte[twentyMb];
            System.arraycopy(PDF_BYTES, 0, exact20Mb, 0, PDF_BYTES.length);
            byte[] over20Mb = new byte[twentyMb + 1];
            System.arraycopy(PDF_BYTES, 0, over20Mb, 0, PDF_BYTES.length);

            DrawingResponse uploaded = service.upload(ids.scId(), ids.scProductId(),
                    new MockMultipartFile("file", "exact20.pdf", "application/pdf", exact20Mb));
            assertEquals(twentyMb, uploaded.sizeBytes());

            com.velan.production.shared.error.ApiException tooLarge = assertThrows(
                    com.velan.production.shared.error.ApiException.class,
                    () -> service.upload(ids.scId(), ids.scProductId(),
                            new MockMultipartFile("file", "over20.pdf", "application/pdf", over20Mb)));
            assertEquals(413, tooLarge.getStatus().value());

            assertThrows(ConflictException.class, () -> service.getDownloadLink(uploaded.drawingId()));

            var responseEntity = controller.getContent(uploaded.drawingId());
            assertEquals("application/pdf", responseEntity.getHeaders().getContentType().toString());
            assertEquals("inline; filename=\"exact20.pdf\"", responseEntity.getHeaders().getContentDisposition().toString());
            assertEquals("no-store", responseEntity.getHeaders().getCacheControl());
            assertEquals("nosniff", responseEntity.getHeaders().getFirst("X-Content-Type-Options"));

            byte[] streamed = responseEntity.getBody().getInputStream().readAllBytes();
            var md = java.security.MessageDigest.getInstance("SHA-256");
            assertArrayEquals(md.digest(exact20Mb), md.digest(streamed));
        });
    }

    private static DrawingService buildService(DataSource ds, JdbcTemplate jdbc, FileStoragePort storage) {
        ObjectMapper mapper = new ObjectMapper();
        ObjectProvider<JdbcTemplate> jdbcProvider = new ObjectProvider<>() {
            @Override public JdbcTemplate getObject() { return jdbc; }
            @Override public JdbcTemplate getIfAvailable() { return jdbc; }
            @Override public JdbcTemplate getIfUnique() { return jdbc; }
        };
        JdbcDrawingRepository repo = new JdbcDrawingRepository(
                jdbcProvider, new JdbcStorageDeleteOutboxStore(jdbcProvider, mapper));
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
        UUID deptId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID poId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();
        UUID scProductId = UUID.randomUUID();
        String suffix = poId.toString().substring(0, 8);
        jdbc.update("INSERT INTO departments (id, code, name) VALUES (?, ?, ?)", deptId, "D-" + suffix, "Dept " + suffix);
        jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) VALUES (?, 'Test', ?, 'h', ?, ?)",
                userId, "u_" + suffix, "EMP-" + suffix, deptId);
        jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                        + "VALUES (?, 'System', 'system_uploader', 'h', 'EMP-SYS', ?) ON CONFLICT (id) DO NOTHING",
                FileService.SYSTEM_UPLOADER_ID, deptId);
        jdbc.update("INSERT INTO purchase_orders (id, po_number, source, status, created_by) VALUES (?, ?, 'MANUAL', 'ACTIVE', ?)",
                poId, "PO-" + suffix, userId);
        jdbc.update("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) VALUES (?, ?, ?, 'MANUAL', ?, ?)",
                scId, "SC-" + suffix, poId, scStatus, userId);
        jdbc.update("INSERT INTO products (id, name, active, is_extension) VALUES (?, ?, TRUE, FALSE)",
                productId, "Prod-" + suffix);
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
