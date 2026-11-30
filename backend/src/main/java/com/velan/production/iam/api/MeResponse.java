package com.velan.production.iam.api;

import com.velan.production.shared.security.SectionScope;
import java.util.List;

public record MeResponse(
        AuthTokenResponse.UserSummary user,
        List<String> permissions,
        SectionScope sectionScope) {
}
