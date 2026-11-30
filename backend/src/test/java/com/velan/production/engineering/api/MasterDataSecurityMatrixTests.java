package com.velan.production.engineering.api;

import com.velan.production.engineering.internal.application.ChecklistParameterService;
import com.velan.production.engineering.internal.application.ChecklistService;
import com.velan.production.engineering.internal.application.OperationLinkService;
import com.velan.production.engineering.internal.application.OperationService;
import com.velan.production.engineering.internal.application.ParameterOptionService;
import com.velan.production.engineering.internal.application.ParameterService;
import com.velan.production.engineering.internal.application.UnitService;
import com.velan.production.engineering.internal.domain.OperationKind;
import com.velan.production.engineering.internal.domain.ParameterDataType;
import com.velan.production.engineering.internal.domain.ParameterKind;
import com.velan.production.execution.api.MachineController;
import com.velan.production.execution.api.MachineResponse;
import com.velan.production.execution.internal.application.MachineService;
import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.shared.security.JwtService;
import com.velan.production.shared.security.PermissionCatalog;
import com.velan.production.shared.security.PermissionRepository;
import com.velan.production.shared.security.domain.AppModule;
import com.velan.production.vendor.api.VendorController;
import com.velan.production.vendor.api.VendorResponse;
import com.velan.production.vendor.internal.application.VendorService;
import java.lang.reflect.Method;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.context.WebApplicationContext;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("test")
class MasterDataSecurityMatrixTests {

    private static final UUID ID = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaa1");
    private static final UUID ID2 = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaa2");

    private record EndpointSpec(
            HttpMethod method,
            String template,
            String resolvedPath,
            String body,
            String requiredPermission,
            int expectedSuccessStatus) {
    }

    private static final List<EndpointSpec> ENDPOINTS = List.of(
            // Units (5)
            new EndpointSpec(HttpMethod.GET, "/api/v1/units", "/api/v1/units", null, "MASTER_DATA_VIEW", 200),
            new EndpointSpec(HttpMethod.GET, "/api/v1/units/{id}", "/api/v1/units/" + ID, null, "MASTER_DATA_VIEW", 200),
            new EndpointSpec(HttpMethod.POST, "/api/v1/units", "/api/v1/units", "{\"code\":\"mm\",\"name\":\"Millimeter\"}", "MASTER_DATA_MANAGE", 201),
            new EndpointSpec(HttpMethod.PUT, "/api/v1/units/{id}", "/api/v1/units/" + ID, "{\"name\":\"Millimeter\"}", "MASTER_DATA_MANAGE", 200),
            new EndpointSpec(HttpMethod.PATCH, "/api/v1/units/{id}/status", "/api/v1/units/" + ID + "/status", "{\"active\":false}", "MASTER_DATA_MANAGE", 200),
            // Parameters (5)
            new EndpointSpec(HttpMethod.GET, "/api/v1/parameters", "/api/v1/parameters", null, "MASTER_DATA_VIEW", 200),
            new EndpointSpec(HttpMethod.GET, "/api/v1/parameters/{id}", "/api/v1/parameters/" + ID, null, "MASTER_DATA_VIEW", 200),
            new EndpointSpec(HttpMethod.POST, "/api/v1/parameters", "/api/v1/parameters", "{\"code\":\"P1\",\"name\":\"Param\",\"kind\":\"DYNAMIC\",\"dataType\":\"NUMERIC\"}", "MASTER_DATA_MANAGE", 201),
            new EndpointSpec(HttpMethod.PUT, "/api/v1/parameters/{id}", "/api/v1/parameters/" + ID, "{\"name\":\"Param\",\"kind\":\"DYNAMIC\",\"dataType\":\"NUMERIC\"}", "MASTER_DATA_MANAGE", 200),
            new EndpointSpec(HttpMethod.PATCH, "/api/v1/parameters/{id}/status", "/api/v1/parameters/" + ID + "/status", "{\"active\":false}", "MASTER_DATA_MANAGE", 200),
            // Parameter Options (5)
            new EndpointSpec(HttpMethod.GET, "/api/v1/parameters/{parameterId}/options", "/api/v1/parameters/" + ID + "/options", null, "MASTER_DATA_VIEW", 200),
            new EndpointSpec(HttpMethod.POST, "/api/v1/parameters/{parameterId}/options", "/api/v1/parameters/" + ID + "/options", "{\"code\":\"A\",\"label\":\"A\"}", "MASTER_DATA_MANAGE", 201),
            new EndpointSpec(HttpMethod.PUT, "/api/v1/parameters/{parameterId}/options/{optionId}", "/api/v1/parameters/" + ID + "/options/" + ID2, "{\"label\":\"B\"}", "MASTER_DATA_MANAGE", 200),
            new EndpointSpec(HttpMethod.PATCH, "/api/v1/parameters/{parameterId}/options/{optionId}/status", "/api/v1/parameters/" + ID + "/options/" + ID2 + "/status", "{\"active\":false}", "MASTER_DATA_MANAGE", 200),
            new EndpointSpec(HttpMethod.PUT, "/api/v1/parameters/{parameterId}/options/reorder", "/api/v1/parameters/" + ID + "/options/reorder", "{\"optionIds\":[\"" + ID2 + "\"]}", "MASTER_DATA_MANAGE", 200),
            // Checklists (5)
            new EndpointSpec(HttpMethod.GET, "/api/v1/checklists", "/api/v1/checklists", null, "MASTER_DATA_VIEW", 200),
            new EndpointSpec(HttpMethod.GET, "/api/v1/checklists/{id}", "/api/v1/checklists/" + ID, null, "MASTER_DATA_VIEW", 200),
            new EndpointSpec(HttpMethod.POST, "/api/v1/checklists", "/api/v1/checklists", "{\"code\":\"CL1\",\"name\":\"Checklist\"}", "MASTER_DATA_MANAGE", 201),
            new EndpointSpec(HttpMethod.PUT, "/api/v1/checklists/{id}", "/api/v1/checklists/" + ID, "{\"name\":\"Checklist\"}", "MASTER_DATA_MANAGE", 200),
            new EndpointSpec(HttpMethod.PATCH, "/api/v1/checklists/{id}/status", "/api/v1/checklists/" + ID + "/status", "{\"active\":false}", "MASTER_DATA_MANAGE", 200),
            // Checklist Parameters (4)
            new EndpointSpec(HttpMethod.GET, "/api/v1/checklists/{checklistId}/parameters", "/api/v1/checklists/" + ID + "/parameters", null, "MASTER_DATA_VIEW", 200),
            new EndpointSpec(HttpMethod.POST, "/api/v1/checklists/{checklistId}/parameters", "/api/v1/checklists/" + ID + "/parameters", "{\"parameterId\":\"" + ID2 + "\"}", "MASTER_DATA_MANAGE", 201),
            new EndpointSpec(HttpMethod.DELETE, "/api/v1/checklists/{checklistId}/parameters/{parameterId}", "/api/v1/checklists/" + ID + "/parameters/" + ID2, null, "MASTER_DATA_MANAGE", 204),
            new EndpointSpec(HttpMethod.PUT, "/api/v1/checklists/{checklistId}/parameters/reorder", "/api/v1/checklists/" + ID + "/parameters/reorder", "{\"parameterIds\":[\"" + ID2 + "\"]}", "MASTER_DATA_MANAGE", 200),
            // Machines (5)
            new EndpointSpec(HttpMethod.GET, "/api/v1/machines", "/api/v1/machines", null, "MASTER_DATA_VIEW", 200),
            new EndpointSpec(HttpMethod.GET, "/api/v1/machines/{id}", "/api/v1/machines/" + ID, null, "MASTER_DATA_VIEW", 200),
            new EndpointSpec(HttpMethod.POST, "/api/v1/machines", "/api/v1/machines", "{\"code\":\"M1\",\"name\":\"Machine\",\"sectionId\":\"" + ID2 + "\"}", "MASTER_DATA_MANAGE", 201),
            new EndpointSpec(HttpMethod.PUT, "/api/v1/machines/{id}", "/api/v1/machines/" + ID, "{\"name\":\"Machine\",\"sectionId\":\"" + ID2 + "\"}", "MASTER_DATA_MANAGE", 200),
            new EndpointSpec(HttpMethod.PATCH, "/api/v1/machines/{id}/status", "/api/v1/machines/" + ID + "/status", "{\"active\":false}", "MASTER_DATA_MANAGE", 200),
            // Vendors (5)
            new EndpointSpec(HttpMethod.GET, "/api/v1/vendors", "/api/v1/vendors", null, "MASTER_DATA_VIEW", 200),
            new EndpointSpec(HttpMethod.GET, "/api/v1/vendors/{id}", "/api/v1/vendors/" + ID, null, "MASTER_DATA_VIEW", 200),
            new EndpointSpec(HttpMethod.POST, "/api/v1/vendors", "/api/v1/vendors", "{\"code\":\"V1\",\"name\":\"Vendor\"}", "MASTER_DATA_MANAGE", 201),
            new EndpointSpec(HttpMethod.PUT, "/api/v1/vendors/{id}", "/api/v1/vendors/" + ID, "{\"name\":\"Vendor\"}", "MASTER_DATA_MANAGE", 200),
            new EndpointSpec(HttpMethod.PATCH, "/api/v1/vendors/{id}/status", "/api/v1/vendors/" + ID + "/status", "{\"active\":false}", "MASTER_DATA_MANAGE", 200),
            // Operations (5)
            new EndpointSpec(HttpMethod.GET, "/api/v1/operations", "/api/v1/operations", null, "MASTER_DATA_VIEW", 200),
            new EndpointSpec(HttpMethod.GET, "/api/v1/operations/{id}", "/api/v1/operations/" + ID, null, "MASTER_DATA_VIEW", 200),
            new EndpointSpec(HttpMethod.POST, "/api/v1/operations", "/api/v1/operations", "{\"code\":\"OP10\",\"name\":\"Turn\",\"sectionId\":\"" + ID2 + "\",\"kind\":\"IN_HOUSE\"}", "MASTER_DATA_MANAGE", 201),
            new EndpointSpec(HttpMethod.PUT, "/api/v1/operations/{id}", "/api/v1/operations/" + ID, "{\"name\":\"Turn\",\"sectionId\":\"" + ID2 + "\",\"kind\":\"IN_HOUSE\"}", "MASTER_DATA_MANAGE", 200),
            new EndpointSpec(HttpMethod.PATCH, "/api/v1/operations/{id}/status", "/api/v1/operations/" + ID + "/status", "{\"active\":false}", "MASTER_DATA_MANAGE", 200),
            // Operation Links (11)
            new EndpointSpec(HttpMethod.GET, "/api/v1/operations/{operationId}/checklists", "/api/v1/operations/" + ID + "/checklists", null, "MASTER_DATA_VIEW", 200),
            new EndpointSpec(HttpMethod.POST, "/api/v1/operations/{operationId}/checklists", "/api/v1/operations/" + ID + "/checklists", "{\"checklistId\":\"" + ID2 + "\"}", "MASTER_DATA_MANAGE", 201),
            new EndpointSpec(HttpMethod.DELETE, "/api/v1/operations/{operationId}/checklists/{checklistId}", "/api/v1/operations/" + ID + "/checklists/" + ID2, null, "MASTER_DATA_MANAGE", 204),
            new EndpointSpec(HttpMethod.PUT, "/api/v1/operations/{operationId}/checklists/reorder", "/api/v1/operations/" + ID + "/checklists/reorder", "{\"checklistIds\":[\"" + ID2 + "\"]}", "MASTER_DATA_MANAGE", 200),
            new EndpointSpec(HttpMethod.GET, "/api/v1/operations/{operationId}/parameters", "/api/v1/operations/" + ID + "/parameters", null, "MASTER_DATA_VIEW", 200),
            new EndpointSpec(HttpMethod.POST, "/api/v1/operations/{operationId}/parameters", "/api/v1/operations/" + ID + "/parameters", "{\"parameterId\":\"" + ID2 + "\"}", "MASTER_DATA_MANAGE", 201),
            new EndpointSpec(HttpMethod.DELETE, "/api/v1/operations/{operationId}/parameters/{parameterId}", "/api/v1/operations/" + ID + "/parameters/" + ID2, null, "MASTER_DATA_MANAGE", 204),
            new EndpointSpec(HttpMethod.PUT, "/api/v1/operations/{operationId}/parameters/reorder", "/api/v1/operations/" + ID + "/parameters/reorder", "{\"parameterIds\":[\"" + ID2 + "\"]}", "MASTER_DATA_MANAGE", 200),
            new EndpointSpec(HttpMethod.GET, "/api/v1/operations/{operationId}/machines", "/api/v1/operations/" + ID + "/machines", null, "MASTER_DATA_VIEW", 200),
            new EndpointSpec(HttpMethod.POST, "/api/v1/operations/{operationId}/machines", "/api/v1/operations/" + ID + "/machines", "{\"machineId\":\"" + ID2 + "\"}", "MASTER_DATA_MANAGE", 201),
            new EndpointSpec(HttpMethod.DELETE, "/api/v1/operations/{operationId}/machines/{machineId}", "/api/v1/operations/" + ID + "/machines/" + ID2, null, "MASTER_DATA_MANAGE", 204)
    );

    @Autowired private WebApplicationContext wac;
    @Autowired private FilterChainProxy springSecurityFilterChain;
    @Autowired private JwtService jwtService;

    @MockitoBean private PermissionRepository permissionRepository;
    @MockitoBean private UnitService unitService;
    @MockitoBean private ParameterService parameterService;
    @MockitoBean private ParameterOptionService optionService;
    @MockitoBean private ChecklistService checklistService;
    @MockitoBean private ChecklistParameterService checklistParameterService;
    @MockitoBean private MachineService machineService;
    @MockitoBean private VendorService vendorService;
    @MockitoBean private OperationService operationService;
    @MockitoBean private OperationLinkService operationLinkService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(wac)
                .addFilters(springSecurityFilterChain)
                .build();
        stubServices();
    }

    @Test
    void endpointCatalogMatchesAllMasterDataControllerMappings() {
        List<Class<?>> controllers = List.of(
                UnitController.class, ParameterController.class, ParameterOptionController.class,
                ChecklistController.class, ChecklistParameterController.class,
                MachineController.class, VendorController.class,
                OperationController.class, OperationLinkController.class);
        Set<String> discovered = new HashSet<>();
        for (Class<?> ctrl : controllers) {
            String base = ctrl.getAnnotation(RequestMapping.class).value()[0];
            for (Method m : ctrl.getDeclaredMethods()) {
                String methodAndPath = resolveMethodAndPath(base, m);
                if (methodAndPath != null) {
                    PreAuthorize auth = m.getAnnotation(PreAuthorize.class);
                    assertNotNull(auth, "Missing @PreAuthorize on " + ctrl.getSimpleName() + "." + m.getName());
                    discovered.add(methodAndPath);
                }
            }
        }
        Set<String> tested = new HashSet<>();
        for (EndpointSpec spec : ENDPOINTS) {
            tested.add(spec.method().name() + " " + spec.template());
        }
        assertEquals(discovered, tested, "Security matrix must cover every master-data controller endpoint 1:1");
    }

    @Test
    void all50EndpointsEnforce401AndRoleMatrixAcrossAllSixRolesAndDelete405() throws Exception {
        for (EndpointSpec spec : ENDPOINTS) {
            mockMvc.perform(buildReq(spec, null)).andExpect(status().isUnauthorized());
        }

        for (String role : List.of("ADMIN", "PM", "DESIGNER", "OPERATOR", "QC", "MANAGEMENT")) {
            Set<String> perms = "ADMIN".equals(role)
                    ? Set.of("MASTER_DATA_VIEW", "MASTER_DATA_MANAGE")
                    : Set.of("MASTER_DATA_VIEW");
            String token = mockUser(UUID.randomUUID(), role, perms, Map.of());
            for (EndpointSpec spec : ENDPOINTS) {
                int expected = perms.contains(spec.requiredPermission()) ? spec.expectedSuccessStatus() : 403;
                mockMvc.perform(buildReq(spec, token)).andExpect(status().is(expected));
            }
        }

        String adminToken = mockUser(UUID.randomUUID(), "ADMIN", Set.of("MASTER_DATA_VIEW", "MASTER_DATA_MANAGE"), Map.of());
        for (String base : List.of("units", "parameters", "checklists", "machines", "vendors", "operations")) {
            mockMvc.perform(delete("/api/v1/" + base + "/" + ID).header("Authorization", "Bearer " + adminToken))
                    .andExpect(status().isMethodNotAllowed());
        }
    }

    @Test
    void perUserEngineeringMasterModuleOverridesDenyAndAllowWork() throws Exception {
        Map<String, String> denyAll = new HashMap<>();
        PermissionCatalog.permissionsForModule(AppModule.ENGINEERING_MASTER)
                .forEach(p -> denyAll.put(p.code(), "DENY"));
        String deniedAdmin = mockUser(UUID.randomUUID(), "ADMIN", Set.of("MASTER_DATA_VIEW", "MASTER_DATA_MANAGE"), denyAll);
        for (EndpointSpec spec : ENDPOINTS) {
            mockMvc.perform(buildReq(spec, deniedAdmin)).andExpect(status().isForbidden());
        }

        Map<String, String> allowAll = new HashMap<>();
        PermissionCatalog.permissionsForModule(AppModule.ENGINEERING_MASTER)
                .forEach(p -> allowAll.put(p.code(), "ALLOW"));
        String allowedOperator = mockUser(UUID.randomUUID(), "OPERATOR", Set.of("MASTER_DATA_VIEW"), allowAll);
        for (EndpointSpec spec : ENDPOINTS) {
            mockMvc.perform(buildReq(spec, allowedOperator)).andExpect(status().is(spec.expectedSuccessStatus()));
        }
    }

    private MockHttpServletRequestBuilder buildReq(EndpointSpec spec, String token) {
        MockHttpServletRequestBuilder req = request(spec.method(), spec.resolvedPath());
        if (token != null) {
            req.header("Authorization", "Bearer " + token);
        }
        if (spec.body() != null) {
            req.contentType(MediaType.APPLICATION_JSON).content(spec.body());
        }
        return req;
    }

    private String mockUser(UUID userId, String role, Set<String> rolePerms, Map<String, String> overrides) {
        when(permissionRepository.isUserActive(userId)).thenReturn(true);
        when(permissionRepository.mustChangePassword(userId)).thenReturn(false);
        when(permissionRepository.passwordChangedAt(userId)).thenReturn(Optional.empty());
        when(permissionRepository.findRolePermissions(userId)).thenReturn(rolePerms);
        when(permissionRepository.findUserOverrides(userId)).thenReturn(overrides);
        return jwtService.issueAccessToken(userId, "EMP-" + role, List.of(role));
    }

    private static String resolveMethodAndPath(String base, Method m) {
        if (m.isAnnotationPresent(GetMapping.class)) {
            return "GET " + join(base, m.getAnnotation(GetMapping.class).value());
        }
        if (m.isAnnotationPresent(PostMapping.class)) {
            return "POST " + join(base, m.getAnnotation(PostMapping.class).value());
        }
        if (m.isAnnotationPresent(PutMapping.class)) {
            return "PUT " + join(base, m.getAnnotation(PutMapping.class).value());
        }
        if (m.isAnnotationPresent(PatchMapping.class)) {
            return "PATCH " + join(base, m.getAnnotation(PatchMapping.class).value());
        }
        if (m.isAnnotationPresent(DeleteMapping.class)) {
            return "DELETE " + join(base, m.getAnnotation(DeleteMapping.class).value());
        }
        return null;
    }

    private static String join(String base, String[] sub) {
        String s = sub.length == 0 ? "" : sub[0];
        return base + s;
    }

    private void stubServices() {
        Instant now = Instant.now();
        UnitResponse u = new UnitResponse(ID, "mm", "Millimeter", true, 0L, now, now);
        when(unitService.list(any(), any(), any(), any(), any())).thenReturn(new PageQuery.PageResult<>(List.of(), 0, 20, 0L, 0));
        when(unitService.getById(any())).thenReturn(u);
        when(unitService.create(anyString(), anyString())).thenReturn(u);
        when(unitService.updateName(any(), anyString())).thenReturn(u);
        when(unitService.updateStatus(any(), anyBoolean(), any())).thenReturn(u);

        ParameterResponse p = new ParameterResponse(ID, "P1", "Param", ParameterKind.DYNAMIC, ParameterDataType.NUMERIC, "mm", null, null, null, true, 0L, now, now);
        when(parameterService.list(any(), any(), any(), any(), any(), any(), any())).thenReturn(new PageQuery.PageResult<>(List.of(), 0, 20, 0L, 0));
        when(parameterService.getById(any())).thenReturn(p);
        when(parameterService.create(any())).thenReturn(p);
        when(parameterService.update(any(), any())).thenReturn(p);
        when(parameterService.updateStatus(any(), anyBoolean(), any())).thenReturn(p);

        ParameterOptionResponse opt = new ParameterOptionResponse(ID2, ID, "A", "A", 1, true);
        when(optionService.list(any())).thenReturn(List.of());
        when(optionService.create(any(), anyString(), anyString())).thenReturn(opt);
        when(optionService.updateLabel(any(), any(), anyString())).thenReturn(opt);
        when(optionService.updateStatus(any(), any(), anyBoolean(), any())).thenReturn(opt);
        when(optionService.reorder(any(), any())).thenReturn(List.of());

        ChecklistResponse cl = new ChecklistResponse(ID, "CL1", "CL", null, true, 0L, 0L, now, now);
        when(checklistService.list(any(), any(), any(), any(), any())).thenReturn(new PageQuery.PageResult<>(List.of(), 0, 20, 0L, 0));
        when(checklistService.getById(any())).thenReturn(new ChecklistDetailResponse(ID, "CL1", "CL", null, true, 0L, 0L, List.of(), now, now));
        when(checklistService.create(any())).thenReturn(cl);
        when(checklistService.update(any(), any())).thenReturn(cl);
        when(checklistService.updateStatus(any(), anyBoolean(), any())).thenReturn(cl);
        when(checklistParameterService.list(any())).thenReturn(List.of());
        when(checklistParameterService.addParameter(any(), any())).thenReturn(new ChecklistParameterResponse(ID2, "P1", "P", ParameterKind.DYNAMIC, ParameterDataType.NUMERIC, "mm", 1, true));
        when(checklistParameterService.reorder(any(), any())).thenReturn(List.of());

        MachineResponse m = new MachineResponse(ID, "M1", "Machine", ID2, "Sec", true, 0L, now, now);
        when(machineService.list(any(), any(), any(), any(), any(), any())).thenReturn(new PageQuery.PageResult<>(List.of(), 0, 20, 0L, 0));
        when(machineService.getById(any())).thenReturn(m);
        when(machineService.create(any())).thenReturn(m);
        when(machineService.update(any(), any())).thenReturn(m);
        when(machineService.updateStatus(any(), anyBoolean(), any())).thenReturn(m);

        VendorResponse v = new VendorResponse(ID, "V1", "Vendor", true, 0L, now, now);
        when(vendorService.list(any(), any(), any(), any(), any())).thenReturn(new PageQuery.PageResult<>(List.of(), 0, 20, 0L, 0));
        when(vendorService.getById(any())).thenReturn(v);
        when(vendorService.create(any())).thenReturn(v);
        when(vendorService.updateName(any(), any())).thenReturn(v);
        when(vendorService.updateStatus(any(), anyBoolean(), any())).thenReturn(v);

        OperationResponse op = new OperationResponse(ID, "OP10", "Turn", ID2, "Sec", OperationKind.IN_HOUSE, true, 0L, 0L, 0L, 0L, 0L, now, now);
        when(operationService.list(any(), any(), any(), any(), any(), any(), any())).thenReturn(new PageQuery.PageResult<>(List.of(), 0, 20, 0L, 0));
        when(operationService.getById(any())).thenReturn(new OperationDetailResponse(ID, "OP10", "Turn", ID2, "Sec", OperationKind.IN_HOUSE, true, 0L, 0L, 0L, 0L, 0L, List.of(), List.of(), List.of(), List.of(), List.of(), now, now));
        when(operationService.create(any())).thenReturn(op);
        when(operationService.update(any(), any())).thenReturn(op);
        when(operationService.updateStatus(any(), anyBoolean(), any())).thenReturn(op);
        when(operationLinkService.listChecklists(any())).thenReturn(List.of());
        when(operationLinkService.addChecklist(any(), any())).thenReturn(new OperationChecklistResponse(ID2, "CL1", "CL", 1, 1L, true));
        when(operationLinkService.reorderChecklists(any(), any())).thenReturn(List.of());
        when(operationLinkService.listParameters(any())).thenReturn(List.of());
        when(operationLinkService.addParameter(any(), any())).thenReturn(new OperationParameterResponse(ID2, "P1", "P", ParameterKind.DYNAMIC, ParameterDataType.NUMERIC, "mm", 1, true));
        when(operationLinkService.reorderParameters(any(), any())).thenReturn(List.of());
        when(operationLinkService.listMachines(any())).thenReturn(List.of());
        when(operationLinkService.addMachine(any(), any())).thenReturn(new OperationMachineResponse(ID2, "M1", "Machine", ID2, "Sec", true));
    }
}
