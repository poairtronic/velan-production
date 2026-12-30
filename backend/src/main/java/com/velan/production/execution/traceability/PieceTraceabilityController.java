package com.velan.production.execution.traceability;

import com.velan.production.execution.traceability.TraceabilityDtos.ExportBundle;
import com.velan.production.execution.traceability.TraceabilityDtos.PieceTraceDetail;
import com.velan.production.execution.traceability.TraceabilityDtos.PieceTraceSummary;
import com.velan.production.execution.traceability.TraceabilityDtos.ScTraceDetail;
import com.velan.production.execution.traceability.TraceabilityDtos.ScTraceSummaryPage;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.storage.FileService;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Read-only REST controller for Piece Traceability drill-down, exports (XLSX/CSV/PDF), and parameter attachments.
 */
@RestController
@RequestMapping("/api/v1/traceability")
@PreAuthorize("hasAnyRole('ADMIN','PM','MANAGEMENT','QC','DESIGNER')")
public class PieceTraceabilityController {

    private static final MediaType XLSX_MEDIA_TYPE =
            MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
    private static final MediaType CSV_MEDIA_TYPE = MediaType.parseMediaType("text/csv; charset=UTF-8");

    private final PieceTraceabilityService service;
    private final PieceTraceabilityExportService exportService;
    private final FileService fileService;

    public PieceTraceabilityController(
            PieceTraceabilityService service,
            PieceTraceabilityExportService exportService,
            FileService fileService) {
        this.service = service;
        this.exportService = exportService;
        this.fileService = fileService;
    }

    @GetMapping("/scs")
    public ScTraceSummaryPage listSizeCards(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String source,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "30") int size) {
        return service.listSizeCards(q, status, source, page, size);
    }

    @GetMapping("/scs/{scId}")
    public ScTraceDetail getScDetail(@PathVariable UUID scId) {
        return service.getScDetail(scId);
    }

    @GetMapping("/sc-products/{scProductId}/pieces")
    public List<PieceTraceSummary> listPieces(
            @PathVariable UUID scProductId,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Boolean issuesOnly) {
        return service.listPieces(scProductId, q, status, issuesOnly);
    }

    @GetMapping("/pieces/{pieceId}")
    public PieceTraceDetail getPieceTrace(@PathVariable UUID pieceId) {
        return service.getPieceTrace(pieceId);
    }

    @GetMapping("/pieces/{pieceId}/export")
    public ResponseEntity<byte[]> exportPiece(
            @PathVariable UUID pieceId,
            @RequestParam(defaultValue = "xlsx") String format) {
        return renderExport(service.buildPieceExport(pieceId), format);
    }

    @GetMapping("/sc-products/{scProductId}/export")
    public ResponseEntity<byte[]> exportProduct(
            @PathVariable UUID scProductId,
            @RequestParam(defaultValue = "xlsx") String format) {
        return renderExport(service.buildProductExport(scProductId), format);
    }

    @GetMapping("/scs/{scId}/export")
    public ResponseEntity<byte[]> exportSc(
            @PathVariable UUID scId,
            @RequestParam(defaultValue = "xlsx") String format) {
        return renderExport(service.buildScExport(scId), format);
    }

    @GetMapping("/files/{fileId}")
    public ResponseEntity<byte[]> downloadTraceFile(@PathVariable UUID fileId) {
        if (!service.isTraceableFile(fileId)) {
            throw new NotFoundException("Traceability file not found");
        }
        FileService.DownloadResult result = fileService.download(fileId);
        try (InputStream in = result.stream()) {
            byte[] bytes = in.readAllBytes();
            String contentType = result.metadata().contentType() != null
                    ? result.metadata().contentType()
                    : MediaType.APPLICATION_OCTET_STREAM_VALUE;
            String filename = result.metadata().fileName() != null
                    ? result.metadata().fileName()
                    : fileId.toString();
            return ResponseEntity.ok()
                    .contentType(MediaType.parseMediaType(contentType))
                    .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                            .filename(filename, StandardCharsets.UTF_8).build().toString())
                    .body(bytes);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to read attachment file", ex);
        }
    }

    private ResponseEntity<byte[]> renderExport(ExportBundle bundle, String format) {
        String normalized = format == null ? "xlsx" : format.trim().toLowerCase(Locale.ROOT);
        byte[] bytes;
        MediaType mediaType;
        String ext;
        switch (normalized) {
            case "xlsx", "excel" -> {
                bytes = exportService.exportExcel(bundle);
                mediaType = XLSX_MEDIA_TYPE;
                ext = "xlsx";
            }
            case "csv" -> {
                bytes = exportService.exportCsv(bundle);
                mediaType = CSV_MEDIA_TYPE;
                ext = "csv";
            }
            case "pdf" -> {
                bytes = exportService.exportPdf(bundle);
                mediaType = MediaType.APPLICATION_PDF;
                ext = "pdf";
            }
            default -> throw new ValidationException("Unsupported export format: " + format + ". Allowed: xlsx, csv, pdf.");
        }
        String fileName = bundle.fileBaseName() + "." + ext;
        return ResponseEntity.ok()
                .contentType(mediaType)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(fileName, StandardCharsets.UTF_8).build().toString())
                .body(bytes);
    }
}
