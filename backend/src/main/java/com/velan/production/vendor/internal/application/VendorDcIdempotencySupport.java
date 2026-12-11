package com.velan.production.vendor.internal.application;

import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.vendor.internal.domain.VendorDcTracker;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

final class VendorDcIdempotencySupport {

    private VendorDcIdempotencySupport() {
    }

    static VendorDcTracker executeIdempotent(
            IdempotencyService idempotencyService,
            ObjectMapper objectMapper,
            UUID actorId,
            String operationTag,
            String idempotencyKey,
            Object requestPayload,
            Supplier<VendorDcTracker> action) {
        String trimmedKey = idempotencyKey == null ? "" : idempotencyKey.trim();
        if (trimmedKey.isEmpty()) {
            throw new ValidationException("Idempotency-Key header is required");
        }
        String scopedKey = sha256Hex(actorId + ":" + operationTag + ":" + trimmedKey);
        String requestHash = sha256Hex(serializePayload(objectMapper, requestPayload));

        if (idempotencyService != null) {
            Optional<String> replay = idempotencyService.begin(scopedKey, requestHash);
            if (replay.isPresent()) {
                return deserializeResult(objectMapper, replay.get());
            }
        }

        VendorDcTracker result = action.get();

        if (idempotencyService != null) {
            idempotencyService.complete(scopedKey, serializePayload(objectMapper, result));
        }
        return result;
    }

    private static String serializePayload(ObjectMapper mapper, Object value) {
        if (mapper == null) {
            return String.valueOf(value);
        }
        try {
            return mapper.writeValueAsString(value);
        } catch (JacksonException e) {
            throw new IllegalStateException("Failed to serialize idempotency payload", e);
        }
    }

    private static VendorDcTracker deserializeResult(ObjectMapper mapper, String json) {
        try {
            return mapper.readValue(json, VendorDcTracker.class);
        } catch (JacksonException e) {
            throw new IllegalStateException("Failed to deserialize VendorDcTracker", e);
        }
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
