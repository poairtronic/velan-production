package com.velan.production.shared.storage;

import com.velan.production.shared.error.ValidationException;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Pure validator for drawing uploads: magic-byte inspection, size limit, filename sanitization,
 * and extension/content-type consistency (Q20-2, Q20-10).
 */
public final class FileContentValidator {

    public static final int MAX_FILENAME_LENGTH = 255;

    private static final Map<String, Set<String>> EXT_TO_CONTENT_TYPES = Map.of(
            "pdf", Set.of("application/pdf"),
            "png", Set.of("image/png"),
            "jpg", Set.of("image/jpeg"),
            "jpeg", Set.of("image/jpeg")
    );

    public record ValidatedFile(
            String sanitizedFilename,
            String extension,
            String normalizedContentType,
            long sizeBytes,
            String sha256Hex) {
    }

    private FileContentValidator() {
    }

    public static String sanitizeFilename(String rawFilename) {
        if (rawFilename == null || rawFilename.isBlank()) {
            throw new ValidationException("Filename must not be blank");
        }
        if (rawFilename.indexOf('\0') >= 0) {
            throw new ValidationException("Filename contains null byte");
        }
        String cleaned = rawFilename.replace('\\', '/');
        int lastSlash = cleaned.lastIndexOf('/');
        if (lastSlash >= 0) {
            cleaned = cleaned.substring(lastSlash + 1);
        }
        cleaned = cleaned.replaceAll("[\\p{Cntrl}]", "").trim();
        if (cleaned.isEmpty() || ".".equals(cleaned) || "..".equals(cleaned)) {
            throw new ValidationException("Filename is invalid");
        }
        if (cleaned.length() > MAX_FILENAME_LENGTH) {
            int dot = cleaned.lastIndexOf('.');
            if (dot > 0 && dot < cleaned.length() - 1) {
                String ext = cleaned.substring(dot);
                int maxBase = MAX_FILENAME_LENGTH - ext.length();
                if (maxBase < 1) {
                    throw new ValidationException("Filename exceeds " + MAX_FILENAME_LENGTH + " characters");
                }
                cleaned = cleaned.substring(0, maxBase) + ext;
            } else {
                cleaned = cleaned.substring(0, MAX_FILENAME_LENGTH);
            }
        }
        return cleaned;
    }

    public static String extractExtension(String sanitizedFilename) {
        int dot = sanitizedFilename.lastIndexOf('.');
        if (dot <= 0 || dot == sanitizedFilename.length() - 1) {
            throw new ValidationException("File must have a valid extension");
        }
        return sanitizedFilename.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    public static ValidatedFile validate(
            String rawFilename,
            String contentType,
            long maxBytes,
            InputStream input) throws IOException {
        if (maxBytes <= 0) {
            throw new IllegalArgumentException("maxBytes must be > 0");
        }
        if (input == null) {
            throw new ValidationException("File content must not be null");
        }

        String sanitized = sanitizeFilename(rawFilename);
        String ext = extractExtension(sanitized);
        Set<String> allowedTypes = EXT_TO_CONTENT_TYPES.get(ext);
        if (allowedTypes == null) {
            throw new ValidationException("Unsupported file extension: ." + ext + " (allowed: pdf, png, jpg, jpeg)");
        }
        String normalizedCt = contentType == null ? "" : contentType.trim().toLowerCase(Locale.ROOT);
        if (!allowedTypes.contains(normalizedCt)) {
            throw new ValidationException("Content-Type '" + contentType + "' does not match extension ." + ext);
        }

        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }

        byte[] header = new byte[8];
        int headerRead = 0;
        long total = 0;
        byte[] buf = new byte[8192];
        int n;
        while ((n = input.read(buf)) != -1) {
            total += n;
            if (total > maxBytes) {
                throw new ValidationException("File exceeds maximum allowed size of " + maxBytes + " bytes");
            }
            if (headerRead < header.length) {
                int toCopy = Math.min(n, header.length - headerRead);
                System.arraycopy(buf, 0, header, headerRead, toCopy);
                headerRead += toCopy;
            }
            digest.update(buf, 0, n);
        }

        if (total == 0) {
            throw new ValidationException("File must not be empty (0 bytes)");
        }
        if (!matchesMagicBytes(ext, header, headerRead)) {
            throw new ValidationException("File content signature does not match ." + ext);
        }

        return new ValidatedFile(
                sanitized,
                ext,
                normalizedCt,
                total,
                HexFormat.of().formatHex(digest.digest()));
    }

    public static boolean matchesMagicBytes(String ext, byte[] h, int len) {
        if (ext == null || h == null) {
            return false;
        }
        return switch (ext.toLowerCase(Locale.ROOT)) {
            case "pdf" -> len >= 5 && h[0] == '%' && h[1] == 'P' && h[2] == 'D' && h[3] == 'F' && h[4] == '-';
            case "png" -> len >= 4 && (h[0] & 0xFF) == 0x89 && h[1] == 0x50 && h[2] == 0x4E && h[3] == 0x47;
            case "jpg", "jpeg" -> len >= 3 && (h[0] & 0xFF) == 0xFF && (h[1] & 0xFF) == 0xD8 && (h[2] & 0xFF) == 0xFF;
            default -> false;
        };
    }
}
