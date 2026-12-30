package com.velan.production.execution.traceability;

import com.velan.production.execution.traceability.TraceabilityDtos.ExportBundle;
import com.velan.production.execution.traceability.TraceabilityDtos.PieceTraceDetail;
import com.velan.production.execution.traceability.TraceabilityDtos.PieceTraceSummary;
import com.velan.production.execution.traceability.TraceabilityDtos.ScTraceDetail;
import com.velan.production.execution.traceability.TraceabilityDtos.ScTraceSummaryPage;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Read-only application service for Piece Traceability queries and export bundles.
 */
@Service
@Transactional(readOnly = true)
public class PieceTraceabilityService {

    private final JdbcPieceTraceabilityRepository repository;

    public PieceTraceabilityService(JdbcPieceTraceabilityRepository repository) {
        this.repository = repository;
    }

    public ScTraceSummaryPage listSizeCards(String q, String status, String source, int page, int size) {
        return repository.listSizeCards(q, status, source, page, size);
    }

    public ScTraceDetail getScDetail(UUID scId) {
        return repository.getScDetail(scId);
    }

    public List<PieceTraceSummary> listPieces(UUID scProductId, String q, String status, Boolean issuesOnly) {
        return repository.listPieces(scProductId, q, status, issuesOnly);
    }

    public PieceTraceDetail getPieceTrace(UUID pieceId) {
        return repository.getPieceTrace(pieceId);
    }

    public ExportBundle buildPieceExport(UUID pieceId) {
        PieceTraceDetail piece = repository.getPieceTrace(pieceId);
        String subtitle = "SC " + piece.scNumber()
                + (piece.poNumber() != null ? " • PO " + piece.poNumber() : "")
                + " • " + piece.productName()
                + " • Piece " + piece.serialNumber();
        return new ExportBundle(
                "Piece Traceability Report — " + piece.serialNumber(),
                subtitle,
                sanitizeFileName("trace_piece_" + piece.scNumber() + "_" + piece.serialNumber()),
                List.of(piece));
    }

    public ExportBundle buildProductExport(UUID scProductId) {
        Map<String, Object> header = repository.findProductExportHeader(scProductId);
        String scNumber = String.valueOf(header.get("sc_number"));
        Object poObj = header.get("po_number");
        String productName = String.valueOf(header.get("product_name"));
        List<PieceTraceDetail> pieces = repository.getProductTracesForExport(scProductId);
        String subtitle = "SC " + scNumber
                + (poObj != null ? " • PO " + poObj : "")
                + " • Product: " + productName
                + " • " + pieces.size() + " piece(s)";
        return new ExportBundle(
                "Product Traceability Report — " + productName,
                subtitle,
                sanitizeFileName("trace_product_" + scNumber + "_" + productName),
                pieces);
    }

    public ExportBundle buildScExport(UUID scId) {
        Map<String, Object> header = repository.findScExportHeader(scId);
        String scNumber = String.valueOf(header.get("sc_number"));
        Object poObj = header.get("po_number");
        List<PieceTraceDetail> pieces = repository.getScTracesForExport(scId);
        String subtitle = "SC " + scNumber
                + (poObj != null ? " • PO " + poObj : "")
                + " • Status: " + header.get("status")
                + " • " + pieces.size() + " piece(s)";
        return new ExportBundle(
                "Size Card Traceability Report — SC " + scNumber,
                subtitle,
                sanitizeFileName("trace_sc_" + scNumber),
                pieces);
    }

    public boolean isTraceableFile(UUID fileId) {
        return repository.isTraceableFile(fileId);
    }

    static String sanitizeFileName(String raw) {
        if (raw == null || raw.isBlank()) {
            return "piece_trace";
        }
        return raw.trim()
                .replaceAll("[^a-zA-Z0-9._-]+", "_")
                .replaceAll("_+", "_")
                .replaceAll("^_|_$", "");
    }
}
