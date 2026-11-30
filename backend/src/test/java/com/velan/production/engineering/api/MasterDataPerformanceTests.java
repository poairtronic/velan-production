package com.velan.production.engineering.api;

import com.velan.production.engineering.internal.application.ChecklistService;
import com.velan.production.engineering.internal.application.OperationService;
import com.velan.production.engineering.internal.application.ParameterService;
import com.velan.production.engineering.internal.application.UnitService;
import com.velan.production.engineering.internal.application.UnitValidationService;
import com.velan.production.engineering.internal.infrastructure.JdbcChecklistParameterRepository;
import com.velan.production.engineering.internal.infrastructure.JdbcChecklistRepository;
import com.velan.production.engineering.internal.infrastructure.JdbcOperationLinkRepository;
import com.velan.production.engineering.internal.infrastructure.JdbcOperationRepository;
import com.velan.production.engineering.internal.infrastructure.JdbcParameterOptionRepository;
import com.velan.production.engineering.internal.infrastructure.JdbcParameterRepository;
import com.velan.production.engineering.internal.infrastructure.JdbcUnitRepository;
import com.velan.production.execution.internal.application.MachineService;
import com.velan.production.execution.internal.infrastructure.JdbcMachineRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.vendor.internal.application.VendorService;
import com.velan.production.vendor.internal.infrastructure.JdbcVendorRepository;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MasterDataPerformanceTests {

    private static final Instant NOW = Instant.parse("2026-11-30T15:30:00Z");

    @Test
    void allSixListEndpointsHaveFixedQueryCountAndSubSecondVolumeLatency() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withIsolatedSchema(cfg, "velan_md_perf", (conn, schema) -> {
            DatabaseTestSupport.migrateSchema(cfg, schema);
            HikariConfig hc = new HikariConfig();
            hc.setJdbcUrl(cfg.jdbcUrl());
            if (cfg.username() != null && !cfg.username().isBlank()) {
                hc.setUsername(cfg.username());
                hc.setPassword(cfg.password());
            }
            hc.setSchema(schema);
            hc.setConnectionInitSql("SET search_path TO " + schema);
            hc.setMaximumPoolSize(4);
            try (HikariDataSource rawDs = new HikariDataSource(hc)) {
            AtomicInteger queryCounter = new AtomicInteger();
            DataSource countingDs = countingDataSource(rawDs, queryCounter);
            JdbcTemplate setupJdbc = new JdbcTemplate(rawDs);
            JdbcTemplate jdbc = new JdbcTemplate(countingDs);

            ObjectProvider<JdbcTemplate> jdbcProvider = providerOf(jdbc);
            ObjectProvider<Clock> clockProvider = providerOf(Clock.fixed(NOW, ZoneOffset.UTC));
            AuditService auditService = mock(AuditService.class);

            JdbcUnitRepository unitRepo = new JdbcUnitRepository(jdbcProvider);
            UnitService unitService = new UnitService(unitRepo, auditService, clockProvider);
            JdbcParameterRepository paramRepo = new JdbcParameterRepository(jdbcProvider);
            ParameterService paramService = new ParameterService(
                    paramRepo, new JdbcParameterOptionRepository(jdbcProvider),
                    new UnitValidationService(unitRepo), auditService, clockProvider);
            JdbcChecklistRepository clRepo = new JdbcChecklistRepository(jdbcProvider);
            JdbcChecklistParameterRepository clParamRepo = new JdbcChecklistParameterRepository(jdbcProvider);
            ChecklistService clService = new ChecklistService(clRepo, clParamRepo, auditService, clockProvider);
            MachineService machineService = new MachineService(
                    new JdbcMachineRepository(jdbcProvider), auditService, clockProvider);
            VendorService vendorService = new VendorService(
                    new JdbcVendorRepository(jdbcProvider), auditService, clockProvider);
            OperationService opService = new OperationService(
                    new JdbcOperationRepository(jdbcProvider),
                    new JdbcOperationLinkRepository(jdbcProvider),
                    clParamRepo, auditService, clockProvider);

            UUID secId = UUID.randomUUID();
            setupJdbc.update("INSERT INTO sections (id, code, name, active) VALUES (?, 'PERF_SEC', 'Perf Section', TRUE)", secId);

            List<UUID> paramIds = new ArrayList<>(300);
            List<Object[]> paramRows = new ArrayList<>(300);
            for (int i = 0; i < 300; i++) {
                UUID id = UUID.randomUUID();
                paramIds.add(id);
                paramRows.add(new Object[]{id, "P_" + i, "Param " + i});
            }
            setupJdbc.batchUpdate(
                    "INSERT INTO parameters (id, code, name, kind, data_type, unit) VALUES (?, ?, ?, 'DYNAMIC', 'NUMERIC', 'mm')",
                    paramRows);

            List<UUID> clIds = new ArrayList<>(60);
            List<Object[]> clRows = new ArrayList<>(60);
            List<Object[]> clParamRows = new ArrayList<>();
            for (int i = 0; i < 60; i++) {
                UUID clId = UUID.randomUUID();
                clIds.add(clId);
                clRows.add(new Object[]{clId, "CL_" + i, "Checklist " + i});
                int count = 5 + (i % 16);
                for (int p = 0; p < count; p++) {
                    clParamRows.add(new Object[]{UUID.randomUUID(), clId, paramIds.get((i * 3 + p) % 300), p + 1});
                }
            }
            setupJdbc.batchUpdate("INSERT INTO checklists (id, code, name) VALUES (?, ?, ?)", clRows);
            setupJdbc.batchUpdate(
                    "INSERT INTO checklist_parameters (id, checklist_id, parameter_id, position) VALUES (?, ?, ?, ?)",
                    clParamRows);

            List<UUID> machineIds = new ArrayList<>(40);
            List<Object[]> machineRows = new ArrayList<>(40);
            for (int i = 0; i < 40; i++) {
                UUID mId = UUID.randomUUID();
                machineIds.add(mId);
                machineRows.add(new Object[]{mId, "M_" + i, "Machine " + i, secId});
            }
            setupJdbc.batchUpdate("INSERT INTO machines (id, code, name, section_id) VALUES (?, ?, ?, ?)", machineRows);

            List<Object[]> vendorRows = new ArrayList<>(20);
            for (int i = 0; i < 20; i++) {
                vendorRows.add(new Object[]{UUID.randomUUID(), "V_" + i, "Vendor " + i});
            }
            setupJdbc.batchUpdate("INSERT INTO vendors (id, code, name) VALUES (?, ?, ?)", vendorRows);

            List<UUID> opIds = new ArrayList<>(80);
            List<Object[]> opRows = new ArrayList<>(80);
            List<Object[]> opClRows = new ArrayList<>(80);
            List<Object[]> opMachRows = new ArrayList<>(80);
            for (int i = 0; i < 80; i++) {
                UUID opId = UUID.randomUUID();
                opIds.add(opId);
                opRows.add(new Object[]{opId, "OP_" + i, "Operation " + i, secId});
                opClRows.add(new Object[]{UUID.randomUUID(), opId, clIds.get(i % 60)});
                opMachRows.add(new Object[]{UUID.randomUUID(), opId, machineIds.get(i % 40)});
            }
            setupJdbc.batchUpdate(
                    "INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, ?, ?, ?, 'IN_HOUSE')", opRows);
            setupJdbc.batchUpdate(
                    "INSERT INTO operation_checklists (id, operation_id, checklist_id, position) VALUES (?, ?, ?, 1)", opClRows);
            setupJdbc.batchUpdate(
                    "INSERT INTO operation_machines (id, operation_id, machine_id) VALUES (?, ?, ?)", opMachRows);

            long tUnits = measure(queryCounter, 2, () -> assertEquals(6, unitService.list(0, 100, "code,asc", null, null).totalElements()));
            long tParams = measure(queryCounter, 2, () -> assertEquals(300, paramService.list(0, 100, "code,asc", null, null, null, null).totalElements()));
            long tChecklists = measure(queryCounter, 2, () -> assertEquals(60, clService.list(0, 100, "code,asc", null, null).totalElements()));
            long tMachines = measure(queryCounter, 2, () -> assertEquals(40, machineService.list(0, 100, "code,asc", null, null, null).totalElements()));
            long tVendors = measure(queryCounter, 2, () -> assertEquals(20, vendorService.list(0, 100, "code,asc", null, null).totalElements()));
            long tOps = measure(queryCounter, 2, () -> assertEquals(80, opService.list(0, 100, "code,asc", null, null, null, null).totalElements()));

            queryCounter.set(0);
            long t0 = System.nanoTime();
            OperationDetailResponse opDetail = opService.getById(opIds.getFirst());
            long tOpDetail = (System.nanoTime() - t0) / 1_000_000L;
            assertTrue(opDetail.effectiveParameterCount() >= 5);

            System.out.printf("PERF_METRICS units=%dms params=%dms checklists=%dms machines=%dms vendors=%dms ops=%dms opDetail=%dms%n",
                    tUnits, tParams, tChecklists, tMachines, tVendors, tOps, tOpDetail);

            assertTrue(tUnits < 1000, "units list took " + tUnits + "ms");
            assertTrue(tParams < 1000, "parameters list took " + tParams + "ms");
            assertTrue(tChecklists < 1000, "checklists list took " + tChecklists + "ms");
            assertTrue(tMachines < 1000, "machines list took " + tMachines + "ms");
            assertTrue(tVendors < 1000, "vendors list took " + tVendors + "ms");
            assertTrue(tOps < 1000, "operations list took " + tOps + "ms");
            assertTrue(tOpDetail < 1000, "operation detail took " + tOpDetail + "ms");
            }
        });
    }

    private static long measure(AtomicInteger counter, int expectedQueries, Runnable action) {
        counter.set(0);
        long start = System.nanoTime();
        action.run();
        long elapsedMs = (System.nanoTime() - start) / 1_000_000L;
        assertEquals(expectedQueries, counter.get(), "Expected fixed query count (zero N+1)");
        return elapsedMs;
    }

    private static DataSource countingDataSource(DataSource delegate, AtomicInteger counter) {
        return (DataSource) Proxy.newProxyInstance(
                MasterDataPerformanceTests.class.getClassLoader(),
                new Class<?>[]{DataSource.class},
                (proxy, method, args) -> {
                    Object result = method.invoke(delegate, args);
                    if ("getConnection".equals(method.getName()) && result instanceof Connection conn) {
                        return Proxy.newProxyInstance(
                                MasterDataPerformanceTests.class.getClassLoader(),
                                new Class<?>[]{Connection.class},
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

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> providerOf(T instance) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(instance);
        when(provider.getIfAvailable(any())).thenReturn(instance);
        return provider;
    }
}
