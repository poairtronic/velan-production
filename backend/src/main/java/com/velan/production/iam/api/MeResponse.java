package com.velan.production.iam.api;

import com.velan.production.shared.security.SectionScope;
import java.util.List;
import java.util.Map;

public record MeResponse(
        AuthTokenResponse.UserSummary user,
        List<String> permissions,
        SectionScope sectionScope,
        Map<String, String> pageAccess) {

    public MeResponse(
            AuthTokenResponse.UserSummary user,
            List<String> permissions,
            SectionScope sectionScope) {
        this(user, permissions, sectionScope, Map.of());
    }
}
