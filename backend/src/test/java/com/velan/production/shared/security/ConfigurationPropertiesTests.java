package com.velan.production.shared.security;

import com.velan.production.VelanProductionApplication;
import com.velan.production.shared.config.AppProperties;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ConfigurationPropertiesTests {

    @Test
    void prodProfileFailsWithoutJwtSecret() {
        assertThrows(Exception.class, () -> {
            try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(VelanProductionApplication.class)
                    .properties("server.port=0")
                    .run("--spring.profiles.active=prod", "--app.security.jwt-secret=")) {
                assertNotNull(ctx);
            }
        });
    }

    @Test
    void localProfileStartsWithNoDatabaseVariables() {
        try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(VelanProductionApplication.class)
                .profiles("local")
                .properties("server.port=0")
                .run()) {
            assertNotNull(ctx.getBean(JwtProperties.class));
        }
    }

    @Test
    void localDbProfileBindsJwtServiceSecretFromJwtSecretProperty() {
        String validSecret = Base64.getEncoder().encodeToString("01234567890123456789012345678901".getBytes());
        try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(VelanProductionApplication.class)
                .profiles("local-db")
                .properties(
                        "server.port=0",
                        "JWT_SECRET=" + validSecret,
                        "spring.flyway.enabled=false",
                        "spring.autoconfigure.exclude=org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration,org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration,org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration,org.springframework.boot.data.jpa.autoconfigure.DataJpaRepositoriesAutoConfiguration")
                .run()) {
            JwtService jwtService = ctx.getBean(JwtService.class);
            String token = jwtService.issueAccessToken(java.util.UUID.randomUUID(), "EMP-1", java.util.List.of("ADMIN"));
            assertNotNull(jwtService.validateAccessToken(token));
        }
    }

    @Test
    void propertiesValidationRejectsShortJwtSecret() {
        String shortSecret = Base64.getEncoder().encodeToString("too-short".getBytes());
        assertThrows(Exception.class, () -> {
            try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(VelanProductionApplication.class)
                    .profiles("local")
                    .properties("server.port=0")
                    .run("--app.security.jwt-secret=" + shortSecret)) {
                assertNotNull(ctx);
            }
        });
    }

    @Test
    void prodProfileFailsWithoutCorsAllowedOrigins() {
        String validSecret = Base64.getEncoder().encodeToString("01234567890123456789012345678901".getBytes());
        assertThrows(Exception.class, () -> {
            try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(VelanProductionApplication.class)
                    .properties("server.port=0")
                    .run("--spring.profiles.active=prod", "--app.security.jwt-secret=" + validSecret, "--app.cors.allowed-origins=")) {
                assertNotNull(ctx);
            }
        });
    }

    @Test
    void prodProfileFailsWithWildcardCorsOrigin() {
        String validSecret = Base64.getEncoder().encodeToString("01234567890123456789012345678901".getBytes());
        assertThrows(Exception.class, () -> {
            try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(VelanProductionApplication.class)
                    .properties("server.port=0")
                    .run("--spring.profiles.active=prod", "--app.security.jwt-secret=" + validSecret, "--app.cors.allowed-origins=*")) {
                assertNotNull(ctx);
            }
        });
    }

    @Test
    void localProfileStartsWithoutCorsAllowedOrigins() {
        try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(VelanProductionApplication.class)
                .properties("server.port=0")
                .run("--spring.profiles.active=local")) {
            assertNotNull(ctx.getBean(AppProperties.class));
        }
    }

    @Test
    void testProfileStartsWithNoDatabaseVariables() {
        try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(VelanProductionApplication.class)
                .profiles("test")
                .properties("server.port=0")
                .run()) {
            assertNotNull(ctx.getBean(AppProperties.class));
        }
    }

    @Test
    void stagingProfileFailsWithoutRequiredProperties() {
        assertThrows(Exception.class, () -> {
            try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(VelanProductionApplication.class)
                    .properties("server.port=0")
                    .run("--spring.profiles.active=staging")) {
                assertNotNull(ctx);
            }
        });
    }

    @Test
    void prodProfileFailsWithoutDatabaseUrl() {
        String validSecret = Base64.getEncoder().encodeToString("01234567890123456789012345678901".getBytes());
        assertThrows(Exception.class, () -> {
            try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(VelanProductionApplication.class)
                    .properties("server.port=0")
                    .run(
                            "--spring.profiles.active=prod",
                            "--app.security.jwt-secret=" + validSecret,
                            "--app.cors.allowed-origins=https://app.example.com",
                            "--app.database.url=",
                            "--app.database.direct-url=jdbc:postgresql://host:5432/db",
                            "--app.database.username=user",
                            "--app.database.password=pass")) {
                assertNotNull(ctx);
            }
        });
    }

    @Test
    void prodProfileFailsWithoutDatabaseDirectUrl() {
        String validSecret = Base64.getEncoder().encodeToString("01234567890123456789012345678901".getBytes());
        assertThrows(Exception.class, () -> {
            try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(VelanProductionApplication.class)
                    .properties("server.port=0")
                    .run(
                            "--spring.profiles.active=prod",
                            "--app.security.jwt-secret=" + validSecret,
                            "--app.cors.allowed-origins=https://app.example.com",
                            "--app.database.url=jdbc:postgresql://host-pooler:5432/db",
                            "--app.database.direct-url=",
                            "--app.database.username=user",
                            "--app.database.password=pass")) {
                assertNotNull(ctx);
            }
        });
    }

    @Test
    void prodProfileFailsWithoutDbUser() {
        String validSecret = Base64.getEncoder().encodeToString("01234567890123456789012345678901".getBytes());
        assertThrows(Exception.class, () -> {
            try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(VelanProductionApplication.class)
                    .properties("server.port=0")
                    .run(
                            "--spring.profiles.active=prod",
                            "--app.security.jwt-secret=" + validSecret,
                            "--app.cors.allowed-origins=https://app.example.com",
                            "--app.database.url=jdbc:postgresql://host-pooler:5432/db",
                            "--app.database.direct-url=jdbc:postgresql://host:5432/db",
                            "--app.database.username=",
                            "--app.database.password=pass")) {
                assertNotNull(ctx);
            }
        });
    }

    @Test
    void prodProfileFailsWithoutDbPassword() {
        String validSecret = Base64.getEncoder().encodeToString("01234567890123456789012345678901".getBytes());
        assertThrows(Exception.class, () -> {
            try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(VelanProductionApplication.class)
                    .properties("server.port=0")
                    .run(
                            "--spring.profiles.active=prod",
                            "--app.security.jwt-secret=" + validSecret,
                            "--app.cors.allowed-origins=https://app.example.com",
                            "--app.database.url=jdbc:postgresql://host-pooler:5432/db",
                            "--app.database.direct-url=jdbc:postgresql://host:5432/db",
                            "--app.database.username=user",
                            "--app.database.password=")) {
                assertNotNull(ctx);
            }
        });
    }
}
