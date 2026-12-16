package com.velan.production.shared.security;

import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.security.domain.AppModule;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PermissionCatalogTests {

    private static final Pattern PRE_AUTHORIZE_PERM = Pattern.compile("@permissions\\.has\\('([A-Z0-9_]+)'\\)");

    @Test
    void everyPermissionInCatalogHasUniqueCodeAndModule() {
        assertEquals(46, PermissionCatalog.ALL.size());
        assertEquals(14, AppModule.values().length);
        assertTrue(PermissionCatalog.findPermission("DASHBOARD_APP_VIEW").isPresent(),
                "DASHBOARD_APP_VIEW must be registered in PermissionCatalog");
        assertTrue(PermissionCatalog.findPermission("OPERATION_CONTROL").isPresent(),
                "OPERATION_CONTROL must be registered in PermissionCatalog");
        assertTrue(PermissionCatalog.findPermission("VENDOR_DC_MANAGE").isPresent(),
                "VENDOR_DC_MANAGE must be registered in PermissionCatalog");

        Set<String> seen = new HashSet<>();
        for (PermissionCatalog.PermissionDefinition def : PermissionCatalog.ALL) {
            assertNotNull(def.module(), "Null module for " + def.code());
            assertTrue(seen.add(def.code()), "Duplicate permission in catalog: " + def.code());
        }
    }

    @Test
    void everyPreAuthorizePermissionInSourceExistsInCatalog() throws IOException {
        Path root = Path.of("src/main/java/com/velan/production");
        Set<String> referenced = new HashSet<>();
        try (Stream<Path> walk = Files.walk(root)) {
            walk.filter(Files::isRegularFile)
                    .filter(p -> p.toString().endsWith(".java"))
                    .forEach(p -> {
                        try {
                            String content = Files.readString(p);
                            Matcher m = PRE_AUTHORIZE_PERM.matcher(content);
                            while (m.find()) {
                                referenced.add(m.group(1));
                            }
                        } catch (IOException e) {
                            throw new RuntimeException(e);
                        }
                    });
        }
        assertTrue(!referenced.isEmpty());
        for (String perm : referenced) {
            assertTrue(PermissionCatalog.findPermission(perm).isPresent(),
                    "Unmapped @PreAuthorize permission: " + perm);
        }
    }

    @Test
    void noControllerUsesHasAuthority() throws IOException {
        Path root = Path.of("src/main/java/com/velan/production");
        List<String> violations;
        try (Stream<Path> walk = Files.walk(root)) {
            violations = walk.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith("Controller.java"))
                    .filter(p -> {
                        try {
                            return Files.readString(p).contains("hasAuthority(");
                        } catch (IOException e) {
                            throw new RuntimeException(e);
                        }
                    })
                    .map(p -> p.toString())
                    .toList();
        }
        assertTrue(violations.isEmpty(), "Controllers must use @permissions.has(...), not hasAuthority(...): " + violations);
    }

    @Test
    void v039RevokesVendorReturnTagFromOperatorAndGrantsVendorDcManageToPm() throws IOException {
        String v039 = Files.readString(Path.of("src/main/resources/db/migration/V039__vendor_dc_manual_foundation.sql"));
        assertTrue(v039.contains("DELETE FROM role_permissions"),
                "V039 must revoke VENDOR_RETURN_TAG from OPERATOR (Q34-13)");
        assertTrue(v039.contains("name = 'OPERATOR'") && v039.contains("'VENDOR_RETURN_TAG'"),
                "V039 must target OPERATOR + VENDOR_RETURN_TAG");
        assertTrue(v039.contains("'PM'") && v039.contains("'VENDOR_DC_MANAGE'"),
                "V039 must grant VENDOR_DC_MANAGE to PM");
        assertTrue(v039.contains("'QC'") && v039.contains("'PM'") && v039.contains("'VENDOR_RETURN_TAG'"),
                "V039 must grant VENDOR_RETURN_TAG to QC and PM");
    }

    @Test
    void everySeededPermissionAcrossMigrationsMatchesCatalogExactly() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_perm_catalog", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            List<String> dbPerms = jdbc.queryForList(
                    "SELECT DISTINCT permission FROM role_permissions ORDER BY permission",
                    String.class);
            Set<String> dbSet = Set.copyOf(dbPerms);
            assertEquals(PermissionCatalog.allCodes(), dbSet,
                    "role_permissions in DB and PermissionCatalog must match 1:1");
        });
    }
}
