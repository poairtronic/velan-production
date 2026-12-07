package com.velan.production.shared.storage;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.util.Locale;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "app.storage")
public record StorageProperties(
        @NotBlank String type,
        @Min(1) long maxFileSizeBytes,
        @NotNull Duration presignTtl,
        @Min(1) int maxFilesPerProduct,
        @NotNull @Valid LocalConfig local,
        @NotNull @Valid R2Config r2) {

    public static final long DEFAULT_MAX_FILE_SIZE_BYTES = 20L * 1024 * 1024;
    public static final Duration DEFAULT_PRESIGN_TTL = Duration.ofMinutes(5);
    public static final int DEFAULT_MAX_FILES_PER_PRODUCT = 20;
    private static final Set<String> VALID_TYPES = Set.of("disabled", "local", "memory", "r2");

    @ConstructorBinding
    public StorageProperties {
        if (type == null || type.isBlank()) {
            type = "disabled";
        }
        if (maxFileSizeBytes <= 0) {
            maxFileSizeBytes = DEFAULT_MAX_FILE_SIZE_BYTES;
        }
        if (presignTtl == null) {
            presignTtl = DEFAULT_PRESIGN_TTL;
        }
        if (maxFilesPerProduct <= 0) {
            maxFilesPerProduct = DEFAULT_MAX_FILES_PER_PRODUCT;
        }
        if (local == null) {
            local = new LocalConfig("./.data/files");
        }
        if (r2 == null) {
            r2 = new R2Config("", "", "auto", "", "");
        }
    }

    public StorageProperties(String type, LocalConfig local) {
        this(type, DEFAULT_MAX_FILE_SIZE_BYTES, DEFAULT_PRESIGN_TTL, DEFAULT_MAX_FILES_PER_PRODUCT, local, null);
    }

    @AssertTrue(message = "app.storage.type must be one of: disabled, local, memory, r2")
    public boolean isValidType() {
        return VALID_TYPES.contains(type.trim().toLowerCase(Locale.ROOT));
    }

    @AssertTrue(message = "app.storage.presign-ttl must be positive")
    public boolean isPositivePresignTtl() {
        return presignTtl != null && !presignTtl.isNegative() && !presignTtl.isZero();
    }

    @AssertTrue(message = "R2 storage configuration (endpoint, bucket, accessKey, secretKey) is required when app.storage.type=r2")
    public boolean isR2ConfigValidWhenEnabled() {
        if (!"r2".equalsIgnoreCase(type.trim())) {
            return true;
        }
        return r2 != null
                && !r2.endpoint().isBlank()
                && !r2.bucket().isBlank()
                && !r2.accessKey().isBlank()
                && !r2.secretKey().isBlank();
    }

    public record LocalConfig(@NotBlank String root) {
        public LocalConfig {
            if (root == null || root.isBlank()) {
                root = "./.data/files";
            }
        }
    }

    public record R2Config(
            String endpoint,
            String bucket,
            String region,
            String accessKey,
            String secretKey) {
        public R2Config {
            endpoint = endpoint == null ? "" : endpoint.trim();
            bucket = bucket == null ? "" : bucket.trim();
            region = (region == null || region.isBlank()) ? "auto" : region.trim();
            accessKey = accessKey == null ? "" : accessKey.trim();
            secretKey = secretKey == null ? "" : secretKey.trim();
        }

        @Override
        public String toString() {
            return "R2Config["
                    + "endpoint=" + endpoint
                    + ", bucket=" + bucket
                    + ", region=" + region
                    + ", accessKey=" + maskSecret(accessKey)
                    + ", secretKey=" + maskSecret(secretKey)
                    + "]";
        }

        private static String maskSecret(String value) {
            return (value == null || value.isBlank()) ? "" : "****";
        }
    }
}
