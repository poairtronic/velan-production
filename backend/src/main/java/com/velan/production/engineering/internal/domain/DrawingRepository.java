package com.velan.production.engineering.internal.domain;

import com.velan.production.engineering.api.DrawingResponse;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DrawingRepository {

    record ScProductRow(UUID scProductId, UUID scId, UUID productId) {
    }

    record SizeCardRow(UUID scId, String status) {
    }

    record DrawingRow(
            UUID drawingId,
            UUID scId,
            UUID productId,
            UUID scProductId,
            String kind,
            UUID fileId,
            int versionNo,
            boolean isCurrent) {
    }

    record DrawingFileRow(
            UUID drawingId,
            UUID scId,
            UUID fileId,
            String storageKey,
            String fileName,
            String contentType,
            long sizeBytes) {
    }

    record ChainEntry(UUID drawingId, UUID fileId, String storageKey) {
    }

    Optional<ScProductRow> lockScProductForUpdate(UUID scId, UUID scProductId);

    Optional<SizeCardRow> lockSizeCardForUpdate(UUID scId);

    int countCurrentDrawings(UUID scId, UUID scProductId);

    void insertDrawing(
            UUID drawingId,
            UUID scId,
            UUID productId,
            UUID scProductId,
            String kind,
            UUID fileId,
            UUID createdBy,
            Instant createdAt,
            int versionNo);

    boolean sizeCardExists(UUID scId);

    List<DrawingResponse> listDrawings(UUID scId, UUID scProductId, boolean includeSuperseded);

    Optional<DrawingRow> findDrawingScope(UUID drawingId);

    Optional<DrawingRow> lockDrawingForUpdate(UUID drawingId);

    void markSuperseded(UUID oldDrawingId, Instant supersededAt, UUID supersededBy, UUID newDrawingId);

    List<ChainEntry> findVersionChain(UUID drawingId);

    void deleteChainAndEnqueueOutbox(UUID scId, List<ChainEntry> chain);

    Optional<DrawingFileRow> findDrawingFile(UUID drawingId);
}
