package com.velan.production.engineering.api;

import com.velan.production.VelanProductionApplication;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.security.JwtService;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class DrawingRbacIntegrationTests {

    private static final byte[] PDF_BYTES = "%PDF-1.7\nrbac".getBytes(StandardCharsets.US_ASCII);

    @Test
    void enforcesDrawingRbacMatrixAcrossAllSixRolesAgainstRealDatabase() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_drawing_rbac", (conn, schema) -> {
            String schemaUrl = cfg.jdbcUrl().contains("?")
                    ? cfg.jdbcUrl() + "&currentSchema=" + schema
                    : cfg.jdbcUrl() + "?currentSchema=" + schema;

            try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(VelanProductionApplication.class)
                    .properties("server.port=0")
                    .run(
                            "--spring.profiles.active=local",
                            "--spring.autoconfigure.exclude=org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration",
                            "--spring.jpa.hibernate.ddl-auto=none",
                            "--spring.datasource.url=" + cfg.jdbcUrl(),
                            "--spring.datasource.username=" + cfg.username(),
                            "--spring.datasource.password=" + cfg.password(),
                            "--spring.datasource.hikari.connection-init-sql=SET search_path TO " + schema,
                            "--spring.flyway.enabled=false",
                            "--app.scheduling.enabled=false",
                            "--app.storage.type=memory")) {

                JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
                JwtService jwtService = ctx.getBean(JwtService.class);
                FilterChainProxy securityChain = ctx.getBean(FilterChainProxy.class);
                MockMvc mockMvc = MockMvcBuilders.webAppContextSetup((WebApplicationContext) ctx)
                        .addFilters(securityChain)
                        .build();

                UUID deptId = UUID.randomUUID();
                String suffix = deptId.toString().substring(0, 6);
                jdbc.update("INSERT INTO departments (id, code, name) VALUES (?, ?, ?)", deptId, "DRBAC-" + suffix, "Dept RBAC " + suffix);

                UUID poId = UUID.randomUUID();
                UUID scId = UUID.randomUUID();
                String designerToken = createUserAndToken(jdbc, jwtService, deptId, "DESIGNER");
                String pmToken = createUserAndToken(jdbc, jwtService, deptId, "PM");
                String operatorToken = createUserAndToken(jdbc, jwtService, deptId, "OPERATOR");
                String qcToken = createUserAndToken(jdbc, jwtService, deptId, "QC");
                String managementToken = createUserAndToken(jdbc, jwtService, deptId, "MANAGEMENT");
                UUID adminId = createUser(jdbc, deptId, "ADMIN");
                String adminToken = jwtService.issueAccessToken(adminId, "EMP-ADMIN", List.of("ADMIN"));
                jdbc.update("INSERT INTO purchase_orders (id, po_number, source, status, created_by) VALUES (?, ?, 'MANUAL', 'ACTIVE', ?)",
                        poId, "PO-RBAC-" + suffix, adminId);
                jdbc.update("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) VALUES (?, ?, ?, 'MANUAL', 'DRAFT_INTAKE', ?)",
                        scId, "SC-RBAC-" + suffix, poId, adminId);

                MockMultipartFile pdf = new MockMultipartFile("file", "rbac.pdf", "application/pdf", PDF_BYTES);

                // Unauthenticated -> 401
                mockMvc.perform(get("/api/v1/size-cards/" + scId + "/drawings"))
                        .andExpect(status().isUnauthorized());

                // Designer upload -> 201, get drawingId
                String uploadBody = mockMvc.perform(multipart("/api/v1/size-cards/" + scId + "/drawings").file(pdf)
                                .header("Authorization", "Bearer " + designerToken))
                        .andExpect(status().isCreated())
                        .andReturn().getResponse().getContentAsString();
                String drawingId = tools.jackson.databind.json.JsonMapper.builder().build()
                        .readTree(uploadBody).get("drawingId").asString();

                // Designer replace -> 200
                mockMvc.perform(multipart("/api/v1/drawings/" + drawingId + "/replace").file(pdf)
                                .header("Authorization", "Bearer " + designerToken))
                        .andExpect(status().isOk());

                // PM upload/replace -> 403, view -> 200
                mockMvc.perform(multipart("/api/v1/size-cards/" + scId + "/drawings").file(pdf)
                                .header("Authorization", "Bearer " + pmToken))
                        .andExpect(status().isForbidden());
                mockMvc.perform(multipart("/api/v1/drawings/" + drawingId + "/replace").file(pdf)
                                .header("Authorization", "Bearer " + pmToken))
                        .andExpect(status().isForbidden());
                mockMvc.perform(get("/api/v1/size-cards/" + scId + "/drawings")
                                .header("Authorization", "Bearer " + pmToken))
                        .andExpect(status().isOk());

                // Operator, QC, Management: view -> 200, upload -> 403
                for (String tok : List.of(operatorToken, qcToken, managementToken)) {
                    mockMvc.perform(get("/api/v1/size-cards/" + scId + "/drawings")
                                    .header("Authorization", "Bearer " + tok))
                            .andExpect(status().isOk());
                    mockMvc.perform(multipart("/api/v1/size-cards/" + scId + "/drawings").file(pdf)
                                    .header("Authorization", "Bearer " + tok))
                            .andExpect(status().isForbidden());
                }

                // Admin without override: upload -> 403
                mockMvc.perform(multipart("/api/v1/size-cards/" + scId + "/drawings").file(pdf)
                                .header("Authorization", "Bearer " + adminToken))
                        .andExpect(status().isForbidden());

                // Admin with DRAWING_UPLOAD user override: upload -> 201
                jdbc.update("""
                        INSERT INTO user_permission_overrides (id, user_id, permission, effect, granted_by, reason)
                        VALUES (?, ?, 'DRAWING_UPLOAD', 'ALLOW', ?, 'Gate RBAC test override')
                        """, UUID.randomUUID(), adminId, adminId);
                mockMvc.perform(multipart("/api/v1/size-cards/" + scId + "/drawings").file(pdf)
                                .header("Authorization", "Bearer " + adminToken))
                        .andExpect(status().isCreated());

                // Designer delete -> 403; Admin delete -> 204
                mockMvc.perform(delete("/api/v1/drawings/" + drawingId)
                                .header("Authorization", "Bearer " + designerToken)
                                .contentType("application/json")
                                .content("{\"reason\":\"Designer cannot delete drawing\"}"))
                        .andExpect(status().isForbidden());

                mockMvc.perform(delete("/api/v1/drawings/" + drawingId)
                                .header("Authorization", "Bearer " + adminToken)
                                .contentType("application/json")
                                .content("{\"reason\":\"Admin deleting drawing in RBAC test\"}"))
                        .andExpect(status().isNoContent());
            }
        });
    }

    private static String createUserAndToken(JdbcTemplate jdbc, JwtService jwtService, UUID deptId, String roleName) {
        UUID userId = createUser(jdbc, deptId, roleName);
        return jwtService.issueAccessToken(userId, "EMP-" + roleName, List.of(roleName));
    }

    private static UUID createUser(JdbcTemplate jdbc, UUID deptId, String roleName) {
        UUID userId = UUID.randomUUID();
        String suffix = userId.toString().substring(0, 6);
        jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                        + "VALUES (?, ?, ?, 'hash', ?, ?)",
                userId, roleName + " User", "login_" + roleName.toLowerCase() + "_" + suffix, "EMP-" + roleName + "-" + suffix, deptId);
        UUID roleId = jdbc.queryForObject("SELECT id FROM roles WHERE name = ?", UUID.class, roleName);
        jdbc.update("INSERT INTO user_roles (id, user_id, role_id) VALUES (?, ?, ?)", UUID.randomUUID(), userId, roleId);
        return userId;
    }
}
