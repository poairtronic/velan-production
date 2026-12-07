package com.velan.production.shared.storage;

import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.error.ValidationException;
import java.io.InputStream;
import java.net.URI;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.core.checksums.ResponseChecksumValidation;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;

/**
 * Cloudflare R2 adapter backed by AWS SDK v2 S3Client and S3Presigner.
 */
public class R2FileStoragePort implements FileStoragePort, AutoCloseable {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(30);

    private final S3Client s3Client;
    private final S3Presigner s3Presigner;
    private final String bucket;
    private final Duration defaultPresignTtl;

    public R2FileStoragePort(
            S3Client s3Client,
            S3Presigner s3Presigner,
            String bucket,
            Duration defaultPresignTtl) {
        this.s3Client = Objects.requireNonNull(s3Client, "s3Client must not be null");
        this.s3Presigner = Objects.requireNonNull(s3Presigner, "s3Presigner must not be null");
        if (bucket == null || bucket.isBlank()) {
            throw new IllegalArgumentException("R2 bucket must not be blank");
        }
        this.bucket = bucket.trim();
        this.defaultPresignTtl = (defaultPresignTtl == null || defaultPresignTtl.isNegative() || defaultPresignTtl.isZero())
                ? StorageProperties.DEFAULT_PRESIGN_TTL
                : defaultPresignTtl;
    }

    public static R2FileStoragePort create(StorageProperties properties) {
        Objects.requireNonNull(properties, "properties must not be null");
        StorageProperties.R2Config r2 = properties.r2();
        if (r2 == null
                || r2.endpoint().isBlank()
                || r2.bucket().isBlank()
                || r2.accessKey().isBlank()
                || r2.secretKey().isBlank()) {
            throw new IllegalStateException(
                    "R2 storage configuration (endpoint, bucket, accessKey, secretKey) is required when app.storage.type=r2");
        }

        URI endpoint = URI.create(r2.endpoint());
        Region region = Region.of(r2.region());
        StaticCredentialsProvider credentials = StaticCredentialsProvider.create(
                AwsBasicCredentials.create(r2.accessKey(), r2.secretKey()));
        S3Configuration s3Config = S3Configuration.builder()
                .pathStyleAccessEnabled(true)
                .build();

        S3Client client = S3Client.builder()
                .endpointOverride(endpoint)
                .region(region)
                .credentialsProvider(credentials)
                .serviceConfiguration(s3Config)
                .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
                .responseChecksumValidation(ResponseChecksumValidation.WHEN_REQUIRED)
                .httpClientBuilder(UrlConnectionHttpClient.builder()
                        .connectionTimeout(CONNECT_TIMEOUT)
                        .socketTimeout(READ_TIMEOUT))
                .build();

        S3Presigner presigner = S3Presigner.builder()
                .endpointOverride(endpoint)
                .region(region)
                .credentialsProvider(credentials)
                .serviceConfiguration(s3Config)
                .build();

        return new R2FileStoragePort(client, presigner, r2.bucket(), properties.presignTtl());
    }

    @Override
    public void put(String key, InputStream data, long contentLength, String contentType) {
        String validKey = requireKey(key);
        if (data == null) {
            throw new ValidationException("File content stream must not be null");
        }
        if (contentLength < 0) {
            throw new ValidationException("Content length must not be negative");
        }
        PutObjectRequest.Builder request = PutObjectRequest.builder()
                .bucket(bucket)
                .key(validKey)
                .contentLength(contentLength);
        if (contentType != null && !contentType.isBlank()) {
            request.contentType(contentType.trim());
        }
        try {
            s3Client.putObject(request.build(), RequestBody.fromInputStream(data, contentLength));
        } catch (SdkException ex) {
            throw new IllegalStateException("Failed to upload object to R2 storage for key: " + validKey, ex);
        }
    }

    @Override
    public InputStream get(String key) {
        String validKey = requireKey(key);
        try {
            return s3Client.getObject(GetObjectRequest.builder()
                    .bucket(bucket)
                    .key(validKey)
                    .build());
        } catch (NoSuchKeyException ex) {
            throw new NotFoundException("File not found");
        } catch (S3Exception ex) {
            if (ex.statusCode() == 404) {
                throw new NotFoundException("File not found");
            }
            throw new IllegalStateException("Failed to read object from R2 storage for key: " + validKey, ex);
        } catch (SdkException ex) {
            throw new IllegalStateException("Failed to read object from R2 storage for key: " + validKey, ex);
        }
    }

    @Override
    public void delete(String key) {
        String validKey = requireKey(key);
        try {
            s3Client.deleteObject(DeleteObjectRequest.builder()
                    .bucket(bucket)
                    .key(validKey)
                    .build());
        } catch (NoSuchKeyException ignored) {
            // Idempotent delete: missing key counts as success.
        } catch (S3Exception ex) {
            if (ex.statusCode() == 404) {
                return;
            }
            throw new IllegalStateException("Failed to delete object from R2 storage for key: " + validKey, ex);
        } catch (SdkException ex) {
            throw new IllegalStateException("Failed to delete object from R2 storage for key: " + validKey, ex);
        }
    }

    @Override
    public boolean exists(String key) {
        String validKey = requireKey(key);
        try {
            s3Client.headObject(HeadObjectRequest.builder()
                    .bucket(bucket)
                    .key(validKey)
                    .build());
            return true;
        } catch (NoSuchKeyException ignored) {
            return false;
        } catch (S3Exception ex) {
            if (ex.statusCode() == 404) {
                return false;
            }
            throw new IllegalStateException("Failed to check object existence in R2 storage for key: " + validKey, ex);
        } catch (SdkException ex) {
            throw new IllegalStateException("Failed to check object existence in R2 storage for key: " + validKey, ex);
        }
    }

    @Override
    public Optional<URI> presignedGetUrl(String key, Duration ttl, String fileName, String contentType) {
        String validKey = requireKey(key);
        Duration effectiveTtl = (ttl == null || ttl.isNegative() || ttl.isZero()) ? defaultPresignTtl : ttl;
        GetObjectRequest.Builder getRequest = GetObjectRequest.builder()
                .bucket(bucket)
                .key(validKey);
        if (fileName != null && !fileName.isBlank()) {
            getRequest.responseContentDisposition(buildContentDisposition(fileName));
        }
        if (contentType != null && !contentType.isBlank()) {
            getRequest.responseContentType(contentType.trim());
        }
        try {
            PresignedGetObjectRequest presigned = s3Presigner.presignGetObject(GetObjectPresignRequest.builder()
                    .signatureDuration(effectiveTtl)
                    .getObjectRequest(getRequest.build())
                    .build());
            return Optional.of(URI.create(presigned.url().toExternalForm()));
        } catch (SdkException ex) {
            throw new IllegalStateException("Failed to generate presigned GET URL for key: " + validKey, ex);
        }
    }

    @Override
    public void close() {
        try {
            s3Presigner.close();
        } finally {
            s3Client.close();
        }
    }

    private static String requireKey(String key) {
        if (key == null || key.isBlank()) {
            throw new ValidationException("Storage key must not be blank");
        }
        return key;
    }

    private static String buildContentDisposition(String fileName) {
        String sanitized = FileContentValidator.sanitizeFilename(fileName)
                .replace("\"", "_")
                .replace("\\", "_")
                .replace(";", "_");
        return "attachment; filename=\"" + sanitized + "\"";
    }
}
