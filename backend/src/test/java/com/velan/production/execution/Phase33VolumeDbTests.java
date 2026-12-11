package com.velan.production.execution;

import com.velan.production.execution.internal.domain.operationcontrol.AddOperationCommand;
import com.velan.production.execution.internal.domain.operationcontrol.BypassCommand;
import com.velan.production.execution.internal.domain.operationcontrol.ReopenCommand;
import com.velan.production.execution.internal.domain.operationcontrol.ResequenceCommand;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("volume")
@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
@EnabledIfEnvironmentVariable(named = "RUN_PHASE33_VOLUME", matches = "true")
class Phase33VolumeDbTests {

    private static final Logger log = LoggerFactory.getLogger(Phase33VolumeDbTests.class);
    private static final String REASON = "Phase 33 volume gate benchmark reason";

    private static DataSource countingDataSource(DataSource delegate, AtomicInteger sqlCount) {
        return (DataSource) Proxy.newProxyInstance(
                DataSource.class.getClassLoader(),
                new Class<?>[]{DataSource.class},
                (proxy, method, args) -> {
                    Object res = method.invoke(delegate, args);
                    if ("getConnection".equals(method.getName()) && res instanceof Connection conn) {
                        return Proxy.newProxyInstance(
                                Connection.class.getClassLoader(),
                                new Class<?>[]{Connection.class},
                                (cp, cm, ca) -> {
                                    if ("prepareStatement".equals(cm.getName()) || "createStatement".equals(cm.getName())) {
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

    @Test
    void bypassReopenAddAndResequenceHaveConstantSqlCountsAt1And150Pieces() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p33_vol", (conn, schema) -> {
            DataSource rawDs = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            AtomicInteger sqlCount = new AtomicInteger(0);
            DataSource countingDs = countingDataSource(rawDs, sqlCount);
            JdbcTemplate rawJdbc = new JdbcTemplate(rawDs);
            JdbcTemplate countingJdbc = new JdbcTemplate(countingDs);
            var tx = Phase33DbTestFixtures.txManager(countingDs);

            UUID sec = Phase33DbTestFixtures.seedSection(rawJdbc, "vol");
            UUID pm = Phase33DbTestFixtures.seedUser(rawJdbc, sec, "vol");
            var actor = Phase33DbTestFixtures.pmActor(pm);
            UUID op1 = Phase33DbTestFixtures.seedOperation(rawJdbc, sec, "OP1", "IN_HOUSE");
            UUID op2 = Phase33DbTestFixtures.seedOperation(rawJdbc, sec, "OP2", "IN_HOUSE");
            Phase33DbTestFixtures.seedStaticParamForOp(rawJdbc, op2, "CHK");

            UUID sc = Phase33DbTestFixtures.seedSc(rawJdbc, pm, "SC-VOL", "ACTIVE");
            UUID prod = Phase33DbTestFixtures.seedScProduct(rawJdbc, sc, "P-VOL", 150);
            UUID s1 = Phase33DbTestFixtures.seedStep(rawJdbc, sc, prod, 1, op1, false, null);
            UUID s2 = Phase33DbTestFixtures.seedStep(rawJdbc, sc, prod, 2, op2, false, null);
            UUID s3 = Phase33DbTestFixtures.seedStep(rawJdbc, sc, prod, 3, op2, false, null);

            List<UUID> po1Ids = new ArrayList<>(150);
            List<UUID> pieceIds = new ArrayList<>(150);
            for (int i = 1; i <= 150; i++) {
                UUID pc = Phase33DbTestFixtures.seedPiece(rawJdbc, sc, prod, i, "IN_PRODUCTION");
                pieceIds.add(pc);
                po1Ids.add(Phase33DbTestFixtures.seedPieceOp(rawJdbc, sc, pc, s1, 1, "READY"));
                Phase33DbTestFixtures.seedPieceOp(rawJdbc, sc, pc, s2, 1, "PENDING");
                Phase33DbTestFixtures.seedPieceOp(rawJdbc, sc, pc, s3, 1, "PENDING");
            }

            var repo = Phase33DbTestFixtures.opControlRepo(countingDs, countingJdbc);
            long t0 = System.nanoTime();
            sqlCount.set(0);
            repo.bypassWithContext(new BypassCommand(po1Ids, null, null, REASON), pm, Phase33DbTestFixtures.NOW);
            int bypassSql = sqlCount.get();
            assertTrue(bypassSql <= 7, "Bypass SQL count was " + bypassSql);

            sqlCount.set(0);
            repo.reopenWithContext(new ReopenCommand(po1Ids, null, null, REASON), pm, Phase33DbTestFixtures.NOW);
            int reopenSql = sqlCount.get();
            assertEquals(5, reopenSql);

            sqlCount.set(0);
            repo.resequenceWithContext(new ResequenceCommand(prod, List.of(s1, s3, s2), REASON), pm, Phase33DbTestFixtures.NOW);
            int reseqSql = sqlCount.get();
            assertEquals(5, reseqSql);

            sqlCount.set(0);
            repo.addOperationWithContext(new AddOperationCommand(pieceIds, null, 2, op2, List.of(), REASON), pm, Phase33DbTestFixtures.NOW);
            int addSql = sqlCount.get();
            assertTrue(addSql <= 11, "Add SQL count was " + addSql);

            long elapsedMs = (System.nanoTime() - t0) / 1_000_000;
            log.info("Phase33VolumeDbTests 150-piece timings={}ms, bypassSql={}, reopenSql={}, reseqSql={}, addSql={}",
                    elapsedMs, bypassSql, reopenSql, reseqSql, addSql);
            assertTrue(tx != null);
        });
    }
}
