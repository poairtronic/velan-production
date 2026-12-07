package com.velan.production.engineering.internal.application;

import java.io.InputStream;

public record DrawingContent(
        String fileName,
        String contentType,
        long sizeBytes,
        InputStream stream) {
}
