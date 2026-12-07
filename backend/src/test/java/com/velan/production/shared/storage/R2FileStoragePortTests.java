package com.velan.production.shared.storage;

import com.velan.production.shared.error.NotFoundException;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.AbortableInputStream;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectResponse;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class R2FileStoragePortTests {

    private static final String BUCKET = "velan-drawings-test";
    private static final String ENDPOINT = "https://example-account.r2.cloudflarestorage.com";

    private static S3Presigner localPresigner() {
        return S3Presigner.builder()
                .endpointOverride(URI.create(ENDPOINT))
                .region(Region.of("auto"))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create("test-access-key", "test-secret-key")))
                .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
                .build();
    }

    @Test
    void putGetExistsAndIdempotentDeleteWorkAgainstMockedS3Client() throws Exception {
        S3Client s3 = mock(S3Client.class);
        try (S3Presigner presigner = localPresigner();
             R2FileStoragePort port = new R2FileStoragePort(s3, presigner, BUCKET, Duration.ofMinutes(5))) {

            String key = "sc/11111111-1111-1111-1111-111111111111/drawings/test.pdf";
            byte[] payload = new byte[]{'%', 'P', 'D', 'F', '-', '1', '.', '4'};

            when(s3.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
                    .thenReturn(PutObjectResponse.builder().build());

            port.put(key, new ByteArrayInputStream(payload), payload.length, "application/pdf");

            ArgumentCaptor<PutObjectRequest> putCaptor = ArgumentCaptor.forClass(PutObjectRequest.class);
            verify(s3).putObject(putCaptor.capture(), any(RequestBody.class));
            assertEquals(BUCKET, putCaptor.getValue().bucket());
            assertEquals(key, putCaptor.getValue().key());
            assertEquals(payload.length, putCaptor.getValue().contentLength());
            assertEquals("application/pdf", putCaptor.getValue().contentType());

            when(s3.headObject(any(HeadObjectRequest.class)))
                    .thenReturn(HeadObjectResponse.builder().build());
            assertTrue(port.exists(key));

            when(s3.headObject(any(HeadObjectRequest.class)))
                    .thenThrow(NoSuchKeyException.builder().message("missing").build());
            assertFalse(port.exists(key));

            ResponseInputStream<GetObjectResponse> responseStream = new ResponseInputStream<>(
                    GetObjectResponse.builder().build(),
                    AbortableInputStream.create(new ByteArrayInputStream(payload)));
            when(s3.getObject(any(GetObjectRequest.class))).thenReturn(responseStream);
            assertArrayEquals(payload, port.get(key).readAllBytes());

            when(s3.getObject(any(GetObjectRequest.class)))
                    .thenThrow(NoSuchKeyException.builder().message("missing").build());
            assertThrows(NotFoundException.class, () -> port.get(key));

            when(s3.deleteObject(any(DeleteObjectRequest.class)))
                    .thenReturn(DeleteObjectResponse.builder().build());
            assertDoesNotThrow(() -> port.delete(key));

            when(s3.deleteObject(any(DeleteObjectRequest.class)))
                    .thenThrow(NoSuchKeyException.builder().message("already gone").build());
            assertDoesNotThrow(() -> port.delete(key));

            when(s3.deleteObject(any(DeleteObjectRequest.class)))
                    .thenThrow(S3Exception.builder().statusCode(500).message("R2 error").build());
            IllegalStateException ex = assertThrows(IllegalStateException.class, () -> port.delete(key));
            assertTrue(ex.getMessage().contains(key));
        }
    }

    @Test
    void presignedGetUrlIncludesExpectedParametersWithAndWithoutOverrides() {
        S3Client s3 = mock(S3Client.class);
        try (S3Presigner presigner = localPresigner();
             R2FileStoragePort port = new R2FileStoragePort(s3, presigner, BUCKET, Duration.ofMinutes(5))) {

            String key = "sc/11111111-1111-1111-1111-111111111111/products/22222222-2222-2222-2222-222222222222/drawings/abc.pdf";

            Optional<URI> withOverrides = port.presignedGetUrl(key, Duration.ofMinutes(5), "part\"drawing.pdf", "application/pdf");
            assertTrue(withOverrides.isPresent());
            String urlWithOverrides = withOverrides.get().toString();
            assertTrue(urlWithOverrides.contains("/" + BUCKET + "/" + key));
            assertTrue(urlWithOverrides.contains("X-Amz-Expires=300"));
            String decoded = URLDecoder.decode(urlWithOverrides, StandardCharsets.UTF_8);
            assertTrue(decoded.contains("response-content-disposition=attachment; filename=\"part_drawing.pdf\""));
            assertTrue(decoded.contains("response-content-type=application/pdf"));

            Optional<URI> withoutOverrides = port.presignedGetUrl(key, Duration.ofMinutes(5));
            assertTrue(withoutOverrides.isPresent());
            String urlWithoutOverrides = withoutOverrides.get().toString();
            assertTrue(urlWithoutOverrides.contains("/" + BUCKET + "/" + key));
            assertTrue(urlWithoutOverrides.contains("X-Amz-Expires=300"));
            assertFalse(urlWithoutOverrides.contains("response-content-disposition"));
            assertFalse(urlWithoutOverrides.contains("response-content-type"));
        }
    }
}
