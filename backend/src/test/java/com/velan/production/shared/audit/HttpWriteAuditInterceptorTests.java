package com.velan.production.shared.audit;

import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class HttpWriteAuditInterceptorTests {

    @Mock
    private AuditService auditService;

    private HttpWriteAuditInterceptor interceptor;

    @BeforeEach
    void setUp() {
        interceptor = new HttpWriteAuditInterceptor(
                auditService,
                new AuditProperties(List.of("password", "token", "secret")),
                new ObjectMapper());
    }

    @Test
    void skipsGetRequestsExplicitlyAuditedRequestsAndErrors() {
        MockHttpServletRequest getReq = new MockHttpServletRequest("GET", "/api/v1/users");
        MockHttpServletResponse ok = new MockHttpServletResponse();
        interceptor.afterCompletion(getReq, ok, new Object(), null);

        MockHttpServletRequest auditedReq = new MockHttpServletRequest("PUT", "/api/v1/users/123");
        auditedReq.setAttribute(AuditService.ATTR_EXPLICIT_AUDIT_RECORDED, Boolean.TRUE);
        interceptor.afterCompletion(auditedReq, ok, new Object(), null);

        MockHttpServletRequest failedReq = new MockHttpServletRequest("POST", "/api/v1/machines");
        MockHttpServletResponse bad = new MockHttpServletResponse();
        bad.setStatus(400);
        interceptor.afterCompletion(failedReq, bad, new Object(), null);

        verify(auditService, never()).recordIndependent(any());
    }

    @Test
    void autoCapturesUnauditedWriteRequests() {
        MockHttpServletRequest req = new MockHttpServletRequest(
                "PATCH", "/api/v1/machines/11111111-1111-1111-1111-111111111111/status");
        MockHttpServletResponse res = new MockHttpServletResponse();
        res.setStatus(200);

        interceptor.afterCompletion(req, res, new Object(), null);

        ArgumentCaptor<AuditEvent> captor = ArgumentCaptor.forClass(AuditEvent.class);
        verify(auditService).recordIndependent(captor.capture());
        AuditEvent ev = captor.getValue();
        assertEquals(AuditAction.STATUS_CHANGE, ev.action());
        assertEquals("MACHINES", ev.entityType());
        assertEquals("11111111-1111-1111-1111-111111111111", ev.entityId());
        assertFalse(ev.newValue().isEmpty());
    }
}
