package com.velan.production.engineering.api;

import com.velan.production.engineering.internal.application.DrawingContent;
import com.velan.production.engineering.internal.application.DrawingService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.security.JwtService;
import com.velan.production.shared.security.PermissionRepository;
import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("test")
class DrawingControllerSecurityTests {

    @Autowired
    private WebApplicationContext wac;

    @Autowired
    private FilterChainProxy springSecurityFilterChain;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private PermissionRepository permissionRepository;

    @MockitoBean
    private DrawingService drawingService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(wac)
                .addFilters(springSecurityFilterChain)
                .build();
    }

    @Test
    void unauthenticatedRequestsReturn401() throws Exception {
        UUID id = UUID.randomUUID();
        MockMultipartFile file = new MockMultipartFile("file", "d.pdf", "application/pdf", "%PDF-1.7".getBytes());

        mockMvc.perform(multipart("/api/v1/size-cards/" + id + "/drawings").file(file))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/size-cards/" + id + "/drawings"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(multipart("/api/v1/drawings/" + id + "/replace").file(file))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(delete("/api/v1/drawings/" + id)
                        .contentType("application/json")
                        .content("{\"reason\":\"Valid delete reason\"}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/drawings/" + id + "/download-link"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/drawings/" + id + "/content"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void enforcesDrawingUploadViewAndAdminDeletePermissions() throws Exception {
        UUID scId = UUID.randomUUID();
        UUID drawingId = UUID.randomUUID();
        Instant now = Instant.now();

        DrawingResponse sample = new DrawingResponse(
                drawingId, "SC_DRAWING", null, "d.pdf", "application/pdf", 10L, 1, true, UUID.randomUUID(), now, null);
        when(drawingService.upload(any(), any(), any())).thenReturn(sample);
        when(drawingService.list(any(), any(), anyBoolean())).thenReturn(List.of(sample));
        when(drawingService.replace(any(), any())).thenReturn(sample);
        when(drawingService.getDownloadLink(any()))
                .thenReturn(new DrawingDownloadLinkResponse("https://r2.example/d.pdf", now.plusSeconds(300), "d.pdf"));
        when(drawingService.getContent(any()))
                .thenReturn(new DrawingContent("d.pdf", "application/pdf", 8L, new ByteArrayInputStream("%PDF-1.7".getBytes())));

        String viewOnlyToken = token("MANAGEMENT", Set.of("DRAWING_VIEW"));
        String uploadToken = token("DESIGNER", Set.of("DRAWING_UPLOAD", "DRAWING_VIEW"));
        String adminDeleteToken = token("ADMIN", Set.of("RECORD_CANCEL_DELETE"));

        MockMultipartFile file = new MockMultipartFile("file", "d.pdf", "application/pdf", "%PDF-1.7".getBytes());

        mockMvc.perform(multipart("/api/v1/size-cards/" + scId + "/drawings").file(file)
                        .header("Authorization", "Bearer " + viewOnlyToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(multipart("/api/v1/size-cards/" + scId + "/drawings").file(file)
                        .header("Authorization", "Bearer " + uploadToken))
                .andExpect(status().isCreated());

        mockMvc.perform(multipart("/api/v1/drawings/" + drawingId + "/replace").file(file)
                        .header("Authorization", "Bearer " + uploadToken))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/size-cards/" + scId + "/drawings")
                        .header("Authorization", "Bearer " + viewOnlyToken))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/drawings/" + drawingId + "/download-link")
                        .header("Authorization", "Bearer " + viewOnlyToken))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/drawings/" + drawingId + "/content")
                        .header("Authorization", "Bearer " + viewOnlyToken))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"));

        mockMvc.perform(delete("/api/v1/drawings/" + drawingId)
                        .header("Authorization", "Bearer " + uploadToken)
                        .contentType("application/json")
                        .content("{\"reason\":\"Valid delete reason\"}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(delete("/api/v1/drawings/" + drawingId)
                        .header("Authorization", "Bearer " + adminDeleteToken)
                        .contentType("application/json")
                        .content("{\"reason\":\"Valid delete reason\"}"))
                .andExpect(status().isNoContent());
    }

    @Test
    void acceptsMultipartOver1MbAndMaps413And422ErrorEnvelopes() throws Exception {
        UUID scId = UUID.randomUUID();
        String uploadToken = token("DESIGNER", Set.of("DRAWING_UPLOAD"));
        Instant now = Instant.now();

        byte[] onePointFiveMb = new byte[1_500_000];
        byte[] header = "%PDF-1.7\n".getBytes();
        System.arraycopy(header, 0, onePointFiveMb, 0, header.length);
        MockMultipartFile largeValid = new MockMultipartFile("file", "large.pdf", "application/pdf", onePointFiveMb);

        when(drawingService.upload(any(), any(), any()))
                .thenReturn(new DrawingResponse(
                        UUID.randomUUID(), "SC_DRAWING", null, "large.pdf", "application/pdf",
                        onePointFiveMb.length, 1, true, UUID.randomUUID(), now, null));

        mockMvc.perform(multipart("/api/v1/size-cards/" + scId + "/drawings").file(largeValid)
                        .header("Authorization", "Bearer " + uploadToken))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.sizeBytes").value(onePointFiveMb.length));

        org.mockito.Mockito.doThrow(new MaxUploadSizeExceededException(20L * 1024 * 1024))
                .when(drawingService).upload(any(), any(), any());
        mockMvc.perform(multipart("/api/v1/size-cards/" + scId + "/drawings").file(largeValid)
                        .header("Authorization", "Bearer " + uploadToken))
                .andExpect(status().isContentTooLarge())
                .andExpect(jsonPath("$.status").value(413))
                .andExpect(jsonPath("$.code").value("ERR_VALIDATION"));

        org.mockito.Mockito.doThrow(new BusinessRuleException(ErrorCode.ERR_UNSUPPORTED, "Unsupported file extension: .exe"))
                .when(drawingService).upload(any(), any(), any());
        mockMvc.perform(multipart("/api/v1/size-cards/" + scId + "/drawings").file(largeValid)
                        .header("Authorization", "Bearer " + uploadToken))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.status").value(422))
                .andExpect(jsonPath("$.code").value("ERR_UNSUPPORTED"));
    }

    private String token(String role, Set<String> rolePerms) {
        UUID userId = UUID.randomUUID();
        when(permissionRepository.isUserActive(userId)).thenReturn(true);
        when(permissionRepository.mustChangePassword(userId)).thenReturn(false);
        when(permissionRepository.passwordChangedAt(userId)).thenReturn(Optional.empty());
        when(permissionRepository.findUserOverrides(userId)).thenReturn(Map.of());
        when(permissionRepository.findRolePermissions(userId)).thenReturn(rolePerms);
        return jwtService.issueAccessToken(userId, "EMP-" + role, List.of(role));
    }
}
