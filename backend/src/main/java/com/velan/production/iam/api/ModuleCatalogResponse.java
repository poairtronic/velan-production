package com.velan.production.iam.api;

import java.util.List;

public record ModuleCatalogResponse(
        String module,
        String displayName,
        String description,
        List<PermissionItem> permissions) {

    public record PermissionItem(String code, String description) {
    }
}
