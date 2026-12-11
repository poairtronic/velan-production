package com.velan.production.vendor;

import com.velan.production.order.api.StepTolerancesReadPort;
import com.velan.production.order.api.ToleranceParameterResponse;
import com.velan.production.quality.api.VendorReturnQcPort;
import com.velan.production.quality.internal.application.QcExecutionService;
import com.velan.production.quality.internal.application.VendorReturnQcService;
import com.velan.production.quality.internal.infrastructure.JdbcQcExecutionRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.idempotency.IdempotencyProperties;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionRepository;
import com.velan.production.shared.security.PermissionService;
import com.velan.production.shared.security.SectionScope;
import com.velan.production.shared.security.SectionScopeResolver;
import com.velan.production.vendor.api.VendorDcController;
import com.velan.production.vendor.internal.application.VendorDcReadService;
import com.velan.production.vendor.internal.application.VendorDcService;
import com.velan.production.vendor.internal.application.VendorReturnTagService;
import com.velan.production.vendor.internal.infrastructure.JdbcVendorDcReadRepository;
import com.velan.production.vendor.internal.infrastructure.JdbcVendorDcRepository;
import java.sql.Connection;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.json.JsonMapper;

final class Phase34DbTestFixtures {

    static final UUID DEPT_ID = UUID.fromString("11111111-1111-4111-8111-111111111001");
    static final Instant NOW = Instant.parse("2026-12-11T12:00:00Z");
    static final Clock FIXED_CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private Phase34DbTestFixtures() {
    }

    static <T> ObjectProvider<T> providerOf(T instance) {
        return new ObjectProvider<>() {
            @Override public T getObject() { return instance; }
            @Override public T getObject(Object... args) { return instance; }
            @Override public T getIfAvailable() { return instance; }
            @Override public T getIfUnique() { return instance; }
        };
    }

    static PlatformTransactionManager txManager(DataSource ds) {
        return new DataSourceTransactionManager(ds);
    }

    static DataSource countingDataSource(DataSource delegate, java.util.concurrent.atomic.AtomicInteger sqlCount) {
        return (DataSource) java.lang.reflect.Proxy.newProxyInstance(
                DataSource.class.getClassLoader(),
                new Class<?>[] { DataSource.class },
                (proxy, method, args) -> {
                    Object res = method.invoke(delegate, args);
                    if ("getConnection".equals(method.getName()) && res instanceof Connection conn) {
                        return java.lang.reflect.Proxy.newProxyInstance(
                                Connection.class.getClassLoader(),
                                new Class<?>[] { Connection.class },
                                (cp, cm, ca) -> {
                                    if ("prepareStatement".equals(cm.getName())) {
                                        sqlCount.incrementAndGet();
                                    }
                                    try {
                                        return cm.invoke(conn, ca);
                                    } catch (java.lang.reflect.InvocationTargetException ite) {
                                        throw ite.getCause();
                                    }
                                });
                    }
                    return res;
                });
    }

    static PermissionService allowAllVendorPermissions() {
        return new PermissionService(new PermissionRepository() {
            @Override public boolean isUserActive(UUID userId) { return true; }
            @Override public Set<String> findRolePermissions(UUID userId) {
                return Set.of("VENDOR_DC_MANAGE", "VENDOR_RETURN_TAG", "VENDOR_TRACKING_VIEW");
            }
            @Override public Map<String, String> findUserOverrides(UUID userId) { return Map.of(); }
            @Override public Set<UUID> findUserSections(UUID userId) { return Set.of(); }
        });
    }

    static VendorDcService vendorDcService(JdbcTemplate jdbc, boolean vendorDcLive) {
        return new VendorDcService(
                new JdbcVendorDcRepository(jdbc),
                AuditService.forJdbc(jdbc, JsonMapper.builder().build()),
                allowAllVendorPermissions(),
                new IdempotencyService(jdbc, new IdempotencyProperties(Duration.ofHours(24))),
                JsonMapper.builder().build(),
                vendorDcLive,
                FIXED_CLOCK);
    }

    static VendorReturnQcPort vendorReturnQcPort(JdbcTemplate jdbc) {
        return new VendorReturnQcService(
                new JdbcQcExecutionRepository(providerOf(jdbc)),
                AuditService.forJdbc(jdbc, JsonMapper.builder().build()));
    }

    static VendorReturnTagService vendorReturnTagService(JdbcTemplate jdbc) {
        return new VendorReturnTagService(
                new JdbcVendorDcRepository(jdbc),
                vendorReturnQcPort(jdbc),
                AuditService.forJdbc(jdbc, JsonMapper.builder().build()),
                allowAllVendorPermissions(),
                new IdempotencyService(jdbc, new IdempotencyProperties(Duration.ofHours(24))),
                JsonMapper.builder().build(),
                FIXED_CLOCK);
    }

    static VendorDcReadService vendorDcReadService(JdbcTemplate jdbc) {
        return new VendorDcReadService(new JdbcVendorDcReadRepository(jdbc), allowAllVendorPermissions());
    }

    static VendorDcController vendorDcController(JdbcTemplate jdbc) {
        return new VendorDcController(
                vendorDcService(jdbc, false),
                vendorReturnTagService(jdbc),
                vendorDcReadService(jdbc));
    }

    static QcExecutionService qcExecutionService(JdbcTemplate jdbc, PlatformTransactionManager tx) {
        StepTolerancesReadPort tolPort = stepId -> List.<ToleranceParameterResponse>of();
        SectionScopeResolver scopeResolver = new SectionScopeResolver(null) {
            @Override
            public SectionScope resolve(UUID userId, java.util.Collection<String> roles) {
                return SectionScope.all();
            }
        };
        return new QcExecutionService(
                new JdbcQcExecutionRepository(providerOf(jdbc)),
                scopeResolver,
                providerOf(new IdempotencyService(jdbc, new IdempotencyProperties(Duration.ofHours(24)))),
                AuditService.forJdbc(jdbc, JsonMapper.builder().build()),
                providerOf(JsonMapper.builder().build()),
                providerOf(FIXED_CLOCK),
                providerOf(tolPort),
                providerOf(null),
                providerOf(null),
                providerOf(null),
                providerOf(tx),
                providerOf(null),
                providerOf(null),
                providerOf(null));
    }

    static AuthenticatedUser pmActor(UUID userId) {
        return new AuthenticatedUser(userId, "pm@velan.test", List.of("PM"), false);
    }

    static AuthenticatedUser qcActor(UUID userId) {
        return new AuthenticatedUser(userId, "qc@velan.test", List.of("QC"), false);
    }

    static UUID seedSection(JdbcTemplate jdbc, String suffix) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO sections (id, code, name, active, created_at, updated_at) VALUES (?, ?, ?, TRUE, ?, ?)",
                id, "SEC-" + suffix, "Section " + suffix, Timestamp.from(NOW), Timestamp.from(NOW));
        return id;
    }

    static UUID seedUser(JdbcTemplate jdbc, UUID sectionId, String suffix) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO users (id, name, login, password_hash, employee_id, department_id, email, active, created_at, updated_at)
                VALUES (?, ?, ?, 'hash', ?, ?, ?, TRUE, ?, ?)
                """,
                id, "User " + suffix, "u." + suffix, "EMP-" + suffix,
                DEPT_ID, suffix + "@velan.test", Timestamp.from(NOW), Timestamp.from(NOW));
        if (sectionId != null) {
            jdbc.update(
                    "INSERT INTO user_sections (id, user_id, section_id) VALUES (?, ?, ?)",
                    UUID.randomUUID(), id, sectionId);
        }
        return id;
    }

    static UUID seedVendor(JdbcTemplate jdbc, String code, String name, boolean active) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO vendors (id, code, name, active, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?)",
                id, code, name, active, Timestamp.from(NOW), Timestamp.from(NOW));
        return id;
    }

    static UUID seedOperation(JdbcTemplate jdbc, UUID sectionId, String code, String kind) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO operations (id, code, name, kind, section_id, active, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, TRUE, ?, ?)
                """,
                id, code, "Op " + code, kind, sectionId, Timestamp.from(NOW), Timestamp.from(NOW));
        return id;
    }

    static UUID seedSc(JdbcTemplate jdbc, UUID userId, String scNumber, String status) {
        UUID poId = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO purchase_orders (id, po_number, source, status, created_by, created_at, updated_at)
                VALUES (?, ?, 'MANUAL', 'ACTIVE', ?, ?, ?)
                """,
                poId, "PO-" + scNumber, userId, Timestamp.from(NOW), Timestamp.from(NOW));
        UUID scId = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by, created_at, updated_at)
                VALUES (?, ?, ?, 'MANUAL', ?, ?, ?, ?)
                """,
                scId, scNumber, poId, status, userId, Timestamp.from(NOW), Timestamp.from(NOW));
        return scId;
    }

    static UUID seedScProduct(JdbcTemplate jdbc, UUID scId, String name, int qty) {
        UUID prodId = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO products (id, name, created_at, updated_at)
                VALUES (?, ?, ?, ?)
                """,
                prodId, name, Timestamp.from(NOW), Timestamp.from(NOW));
        UUID id = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO sc_products (id, sc_id, product_id, quantity, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?)
                """,
                id, scId, prodId, qty, Timestamp.from(NOW), Timestamp.from(NOW));
        return id;
    }

    static UUID seedStep(JdbcTemplate jdbc, UUID scId, UUID prodId, int order, UUID opId, UUID scopedPieceId) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO sc_product_template_steps (
                    id, sc_id, sc_product_id, step_order, operation_id,
                    is_extra_process, scoped_piece_id, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, FALSE, ?, ?, ?)
                """,
                id, scId, prodId, order, opId, scopedPieceId, Timestamp.from(NOW), Timestamp.from(NOW));
        return id;
    }

    static UUID seedPiece(JdbcTemplate jdbc, UUID scId, UUID prodId, int serialNo, String status) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """,
                id, scId, prodId, serialNo, "SN-" + serialNo, status, Timestamp.from(NOW), Timestamp.from(NOW));
        return id;
    }

    static UUID seedPieceOp(JdbcTemplate jdbc, UUID scId, UUID pieceId, UUID stepId, int attemptNo, String status) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO piece_operations (
                    id, sc_id, piece_id, snapshot_step_id, attempt_no, status, version, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, 0, ?, ?)
                """,
                id, scId, pieceId, stepId, attemptNo, status, Timestamp.from(NOW), Timestamp.from(NOW));
        return id;
    }
}
