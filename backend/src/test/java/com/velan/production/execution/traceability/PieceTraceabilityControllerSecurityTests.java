package com.velan.production.execution.traceability;

import com.velan.production.execution.traceability.TraceabilityDtos.ExportBundle;
import com.velan.production.execution.traceability.TraceabilityDtos.ScTraceSummaryPage;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.storage.FileService;
import jakarta.servlet.Filter;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = PieceTraceabilityControllerSecurityTests.TestApp.class)
class PieceTraceabilityControllerSecurityTests {

    @Autowired
    private WebApplicationContext wac;

    @Autowired
    private PieceTraceabilityService service;

    @Autowired
    @Qualifier("springSecurityFilterChain")
    private Filter springSecurityFilterChain;

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    private MockMvc mockMvc() {
        return MockMvcBuilders.webAppContextSetup(wac).addFilters(springSecurityFilterChain).build();
    }

    private static org.springframework.security.core.context.SecurityContext authContext(String role) {
        AuthenticatedUser principal = new AuthenticatedUser(UUID.randomUUID(), "EMP-" + role, List.of(role), false);
        var ctx = SecurityContextHolder.createEmptyContext();
        ctx.setAuthentication(new UsernamePasswordAuthenticationToken(
                principal, null, List.of(new SimpleGrantedAuthority("ROLE_" + role))));
        return ctx;
    }

    @Test
    void allowedRolesCanReadAndExportWhileOperatorIsDenied() throws Exception {
        when(service.listSizeCards(any(), any(), any(), anyInt(), anyInt()))
                .thenReturn(new ScTraceSummaryPage(List.of(), 0, 30, 0, 1));
        UUID pieceId = UUID.randomUUID();
        when(service.buildPieceExport(pieceId))
                .thenReturn(new ExportBundle("Title", "Sub", "trace_test", List.of()));

        for (String role : List.of("ADMIN", "PM", "MANAGEMENT", "QC", "DESIGNER")) {
            mockMvc().perform(get("/api/v1/traceability/scs")
                            .sessionAttr("SPRING_SECURITY_CONTEXT", authContext(role)))
                    .andExpect(status().isOk());

            mockMvc().perform(get("/api/v1/traceability/pieces/" + pieceId + "/export?format=csv")
                            .sessionAttr("SPRING_SECURITY_CONTEXT", authContext(role)))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.containsString("trace_test.csv")));
        }

        mockMvc().perform(get("/api/v1/traceability/scs")
                        .sessionAttr("SPRING_SECURITY_CONTEXT", authContext("OPERATOR")))
                .andExpect(status().isForbidden());

        mockMvc().perform(get("/api/v1/traceability/pieces/" + pieceId + "/export?format=pdf")
                        .sessionAttr("SPRING_SECURITY_CONTEXT", authContext("OPERATOR")))
                .andExpect(status().isForbidden());
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration(exclude = {
            org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration.class,
            org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration.class
    })
    @EnableMethodSecurity
    @Import({PieceTraceabilityController.class, PieceTraceabilityExportService.class})
    static class TestApp {

        @Bean
        PieceTraceabilityService pieceTraceabilityService() {
            return mock(PieceTraceabilityService.class);
        }

        @Bean
        FileService fileService() {
            return mock(FileService.class);
        }

        @Bean
        SecurityFilterChain testSecurityFilterChain(HttpSecurity http) throws Exception {
            http.csrf(c -> c.disable()).authorizeHttpRequests(a -> a.anyRequest().authenticated());
            return http.build();
        }
    }
}
