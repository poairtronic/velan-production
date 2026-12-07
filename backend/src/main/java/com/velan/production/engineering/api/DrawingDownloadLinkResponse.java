package com.velan.production.engineering.api;

import java.time.Instant;

public record DrawingDownloadLinkResponse(
        String url,
        Instant expiresAt,
        String fileName) {
}
