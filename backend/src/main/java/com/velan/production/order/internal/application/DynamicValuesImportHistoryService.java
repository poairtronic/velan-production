package com.velan.production.order.internal.application;

import com.velan.production.order.api.DynamicValuesCommitResponse;
import com.velan.production.order.api.DynamicValuesImportDetailResponse;
import com.velan.production.order.api.DynamicValuesImportSummaryResponse;
import com.velan.production.order.api.DynamicValuesPreviewResponse;
import com.velan.production.order.api.domain.DynamicValuesScopeType;
import com.velan.production.order.api.domain.ImportBatchStatus;
import com.velan.production.shared.error.MasterDataErrors;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.persistence.MasterDataQuerySupport;
import com.velan.production.shared.persistence.PageQuery;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Read-only query and error-report export service for Phase 17.5 dynamic values import history.
 */
@Service
public class DynamicValuesImportHistoryService {

    private static final Set<String> ALLOWED_SORT_FIELDS = Set.of(
            "createdAt",
            "committedAt",
            "fileName",
            "status",
            "totalRows",
            "totalProducts",
            "succeededProducts",
            "failedProducts");

    private static final Comparator<DynamicValuesPreviewResponse.RowError> ERROR_ORDER = Comparator
            .comparingInt((DynamicValuesPreviewResponse.RowError e) -> e.rowNumber())
            .thenComparing(e -> e.productCode() == null ? "" : e.productCode())
            .thenComparing(e -> e.column() == null ? "" : e.column())
            .thenComparing(e -> e.code() == null ? "" : e.code());

    private final ImportBatchRepository repository;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired
    public DynamicValuesImportHistoryService(
            ImportBatchRepository repository,
            ObjectMapper objectMapper,
            ObjectProvider<Clock> clockProvider) {
        this(repository, objectMapper, clockProvider.getIfAvailable(Clock::systemUTC));
    }

    public DynamicValuesImportHistoryService(
            ImportBatchRepository repository,
            ObjectMapper objectMapper,
            Clock clock) {
        this.repository = repository;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public PageQuery.PageResult<DynamicValuesImportSummaryResponse> list(
            Integer page,
            Integer size,
            String sort,
            ImportBatchStatus status,
            DynamicValuesScopeType scopeType,
            UUID scopeId,
            UUID createdBy,
            String q,
            Instant from,
            Instant to) {
        if (from != null && to != null && from.isAfter(to)) {
            throw new ValidationException("'from' must not be after 'to'");
        }
        PageQuery pageQuery = MasterDataQuerySupport.buildPageQuery(page, size, sort, ALLOWED_SORT_FIELDS);
        ImportBatchRepository.ImportBatchHistoryFilter filter = new ImportBatchRepository.ImportBatchHistoryFilter(
                status, scopeType, scopeId, createdBy, q, from, to);

        Instant now = Instant.now(clock);
        PageQuery.PageResult<ImportBatchRepository.ImportBatchSummaryRow> rows =
                repository.listImportBatches(pageQuery, filter);

        List<DynamicValuesImportSummaryResponse> items = rows.items().stream()
                .map(row -> toSummaryResponse(row, now))
                .toList();
        return new PageQuery.PageResult<>(items, rows.page(), rows.size(), rows.totalElements(), rows.totalPages());
    }

    @Transactional(readOnly = true)
    public DynamicValuesImportDetailResponse getDetail(UUID importBatchId) {
        ImportBatchRepository.ImportBatchDetailRow detail = repository.findImportBatchDetail(importBatchId)
                .orElseThrow(() -> MasterDataErrors.notFound("ImportBatch", importBatchId));
        List<ImportBatchRepository.LinkedImportRecordRow> linkedRecords =
                repository.findImportRecordsByBatchId(importBatchId);

        Instant now = Instant.now(clock);
        ParsedBatchContent parsed = parseBatchContent(detail);
        ImportBatchRepository.ImportBatchSummaryRow h = detail.header();

        List<DynamicValuesImportDetailResponse.LinkedImportRecord> recordDtos = linkedRecords.stream()
                .map(r -> new DynamicValuesImportDetailResponse.LinkedImportRecord(
                        r.id(), r.scId(), r.scNumber(), r.source(), r.importedAt()))
                .toList();

        return new DynamicValuesImportDetailResponse(
                h.id(),
                h.source(),
                h.scopeType(),
                h.scopeId(),
                h.scopeLabel(),
                h.fileName(),
                h.fileSha256(),
                h.fileSizeBytes(),
                false,
                h.status(),
                isPreviewExpired(h, now),
                h.previewExpiresAt(),
                actorSummary(h.createdBy(), h.createdByEmployeeId(), h.createdByName()),
                h.createdAt(),
                actorSummary(h.committedBy(), h.committedByEmployeeId(), h.committedByName()),
                h.committedAt(),
                parsed.summary(),
                parsed.products(),
                parsed.errors(),
                recordDtos);
    }

    @Transactional(readOnly = true)
    public byte[] exportErrorsCsv(UUID importBatchId) {
        ImportBatchRepository.ImportBatchDetailRow detail = repository.findImportBatchDetail(importBatchId)
                .orElseThrow(() -> MasterDataErrors.notFound("ImportBatch", importBatchId));
        ParsedBatchContent parsed = parseBatchContent(detail);

        StringBuilder csv = new StringBuilder();
        csv.append(CsvFormulaSanitizer.formatRow(
                List.of("Row Number", "Product Code", "Column", "Error Code", "Message")));
        for (DynamicValuesPreviewResponse.RowError err : parsed.errors()) {
            csv.append(CsvFormulaSanitizer.formatRow(List.of(
                    String.valueOf(err.rowNumber()),
                    err.productCode() == null ? "" : err.productCode(),
                    err.column() == null ? "" : err.column(),
                    err.code() == null ? "" : err.code(),
                    err.message() == null ? "" : err.message())));
        }
        return csv.toString().getBytes(StandardCharsets.UTF_8);
    }

    private ParsedBatchContent parseBatchContent(ImportBatchRepository.ImportBatchDetailRow detail) {
        String status = detail.header().status();
        List<DynamicValuesImportDetailResponse.ProductResult> products = new ArrayList<>();
        List<DynamicValuesPreviewResponse.RowError> errors = new ArrayList<>();
        DynamicValuesImportDetailResponse.Summary summary;

        if ("COMMITTED".equals(status)) {
            DynamicValuesCommitResponse.Summary commitSummary =
                    fromJson(detail.summaryJson(), DynamicValuesCommitResponse.Summary.class);
            List<DynamicValuesCommitResponse.ProductCommitResult> commitProducts =
                    fromJson(detail.rowResultsJson(), new TypeReference<>() {
                    });
            summary = new DynamicValuesImportDetailResponse.Summary(
                    commitSummary.totalRows(),
                    commitSummary.totalProducts(),
                    commitSummary.succeededProducts(),
                    commitSummary.failedProducts(),
                    commitSummary.committedBindings(),
                    commitSummary.completedDesignNodes());
            for (DynamicValuesCommitResponse.ProductCommitResult p : commitProducts) {
                List<DynamicValuesPreviewResponse.RowError> prodErrs = p.errors() == null ? List.of() : p.errors();
                errors.addAll(prodErrs);
                products.add(new DynamicValuesImportDetailResponse.ProductResult(
                        p.productCode(),
                        p.status(),
                        p.targets() == null ? List.of() : p.targets(),
                        p.committedValuesCount(),
                        p.designNodeCompleted(),
                        List.of(),
                        prodErrs));
            }
        } else {
            DynamicValuesPreviewResponse.Summary previewSummary =
                    fromJson(detail.summaryJson(), DynamicValuesPreviewResponse.Summary.class);
            List<DynamicValuesPreviewResponse.ProductPreview> previewProducts =
                    fromJson(detail.rowResultsJson(), new TypeReference<>() {
                    });
            summary = new DynamicValuesImportDetailResponse.Summary(
                    previewSummary.totalRows(),
                    previewSummary.totalProducts(),
                    previewSummary.validProducts(),
                    previewSummary.failedProducts(),
                    previewSummary.totalTargetBindings(),
                    0);
            for (DynamicValuesPreviewResponse.ProductPreview p : previewProducts) {
                List<DynamicValuesPreviewResponse.PreviewValueRow> vals = p.values() == null ? List.of() : p.values();
                List<DynamicValuesPreviewResponse.RowError> prodErrs = p.errors() == null ? List.of() : p.errors();
                errors.addAll(prodErrs);
                products.add(new DynamicValuesImportDetailResponse.ProductResult(
                        p.productCode(),
                        p.status(),
                        p.targets() == null ? List.of() : p.targets(),
                        vals.size(),
                        null,
                        vals,
                        prodErrs));
            }
        }

        errors.sort(ERROR_ORDER);
        return new ParsedBatchContent(summary, products, errors);
    }

    private static DynamicValuesImportSummaryResponse toSummaryResponse(
            ImportBatchRepository.ImportBatchSummaryRow row, Instant now) {
        return new DynamicValuesImportSummaryResponse(
                row.id(),
                row.source(),
                row.scopeType(),
                row.scopeId(),
                row.scopeLabel(),
                row.fileName(),
                row.fileSha256(),
                row.fileSizeBytes(),
                false,
                row.status(),
                isPreviewExpired(row, now),
                row.totalRows(),
                row.totalProducts(),
                row.succeededProducts(),
                row.failedProducts(),
                row.previewExpiresAt(),
                actorSummary(row.createdBy(), row.createdByEmployeeId(), row.createdByName()),
                row.createdAt(),
                actorSummary(row.committedBy(), row.committedByEmployeeId(), row.committedByName()),
                row.committedAt());
    }

    private static boolean isPreviewExpired(ImportBatchRepository.ImportBatchSummaryRow row, Instant now) {
        return "PREVIEWED".equals(row.status()) && now.isAfter(row.previewExpiresAt());
    }

    private static DynamicValuesImportSummaryResponse.ActorSummary actorSummary(
            UUID userId, String employeeId, String name) {
        if (userId == null) {
            return null;
        }
        return new DynamicValuesImportSummaryResponse.ActorSummary(userId, employeeId, name);
    }

    private <T> T fromJson(String json, Class<T> type) {
        try {
            return objectMapper.readValue(json, type);
        } catch (JacksonException ex) {
            throw new IllegalStateException("Failed to deserialize import batch history JSON", ex);
        }
    }

    private <T> T fromJson(String json, TypeReference<T> type) {
        try {
            return objectMapper.readValue(json, type);
        } catch (JacksonException ex) {
            throw new IllegalStateException("Failed to deserialize import batch history JSON", ex);
        }
    }

    private record ParsedBatchContent(
            DynamicValuesImportDetailResponse.Summary summary,
            List<DynamicValuesImportDetailResponse.ProductResult> products,
            List<DynamicValuesPreviewResponse.RowError> errors) {
    }
}
