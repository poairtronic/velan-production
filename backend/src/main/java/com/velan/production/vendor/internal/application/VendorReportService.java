package com.velan.production.vendor.internal.application;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class VendorReportService {

    private final NamedParameterJdbcTemplate jdbc;

    public VendorReportService(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public List<PieceHistoryRow> getPieceHistory(String scNumber, UUID vendorId, String search) {
        MapSqlParameterSource params = new MapSqlParameterSource();
        StringBuilder where = new StringBuilder(" WHERE 1=1 ");
        if (scNumber != null && !scNumber.isBlank()) {
            where.append(" AND LOWER(sh.sc_number) = LOWER(:scNumber) ");
            params.addValue("scNumber", scNumber.trim());
        }
        if (vendorId != null) {
            where.append(" AND vm.vendor_id = :vendorId ");
            params.addValue("vendorId", vendorId);
        }
        if (search != null && !search.isBlank()) {
            where.append("""
                     AND (
                         LOWER(p.serial_number) LIKE LOWER(:search)
                         OR LOWER(pr.name) LIKE LOWER(:search)
                         OR LOWER(o.name) LIKE LOWER(:search)
                         OR LOWER(COALESCE(vqv.dc_item_id, vm.dc_number, '')) LIKE LOWER(:search)
                     )
                    """);
            params.addValue("search", "%" + search.trim() + "%");
        }
        return jdbc.query("""
                SELECT p.serial_number,
                       sh.sc_number,
                       COALESCE(pur.po_number, '') AS po_number,
                       pr.name AS product_name,
                       o.name AS operation_name,
                       v.name AS vendor_name,
                       COALESCE(vrdl.dc_number, vm.dc_number, '') AS dc_number,
                       COALESCE(vqv.dc_item_id, '') AS dc_item_id,
                       COALESCE(vqv.verification_mode, vm.verification_mode, '') AS qc_mode,
                       COALESCE(vqv.verdict, '') AS verdict,
                       COALESCE(vqv.rm_verdict_action, '') AS rm_verdict_action,
                       COALESCE(vqv.pm_disposition, '') AS pm_disposition,
                       vqv.submitted_at,
                       po.status AS piece_op_status,
                       p.status AS piece_status,
                       COALESCE(vqv.remark, '') AS remark,
                       COALESCE((
                           SELECT COUNT(*)
                           FROM vendor_rework_cycle_pieces vrcp
                           WHERE vrcp.piece_operation_id = po.id
                       ), 0) AS rework_cycle_count,
                       COALESCE((
                           SELECT STRING_AGG(vrc.status, ', ' ORDER BY vrc.cycle_no ASC)
                           FROM vendor_rework_cycle_pieces vrcp
                           JOIN vendor_rework_cycles vrc ON vrc.id = vrcp.rework_cycle_id
                           WHERE vrcp.piece_operation_id = po.id
                       ), '') AS rework_statuses
                FROM piece_operations po
                JOIN vendor_marks vm ON vm.id = po.vendor_mark_id
                JOIN pieces p ON p.id = po.piece_id
                JOIN sc_headers sh ON sh.id = po.sc_id
                LEFT JOIN purchase_orders pur ON pur.id = sh.po_id
                JOIN sc_products sp ON sp.id = vm.sc_product_id
                JOIN products pr ON pr.id = sp.product_id
                JOIN operations o ON o.id = vm.operation_id
                JOIN vendors v ON v.id = vm.vendor_id
                LEFT JOIN vendor_qc_verdicts vqv ON vqv.piece_operation_id = po.id
                LEFT JOIN vendor_request_dc_lines vrdl
                  ON vrdl.request_id = vm.request_id AND vrdl.dc_item_id = vqv.dc_item_id
                """ + where + """
                ORDER BY sh.sc_number ASC, p.serial_no ASC, vqv.submitted_at ASC NULLS LAST
                LIMIT 500
                """, params, (rs, i) -> {
            Timestamp ts = rs.getTimestamp("submitted_at");
            return new PieceHistoryRow(
                    rs.getString("serial_number"),
                    rs.getString("sc_number"),
                    rs.getString("po_number"),
                    rs.getString("product_name"),
                    rs.getString("operation_name"),
                    rs.getString("vendor_name"),
                    rs.getString("dc_number"),
                    rs.getString("dc_item_id"),
                    rs.getString("qc_mode"),
                    rs.getString("verdict"),
                    rs.getString("rm_verdict_action"),
                    rs.getString("pm_disposition"),
                    ts != null ? ts.toInstant().toString() : null,
                    rs.getInt("rework_cycle_count"),
                    rs.getString("rework_statuses"),
                    rs.getString("piece_op_status"),
                    rs.getString("piece_status"),
                    rs.getString("remark"));
        });
    }

    @Transactional(readOnly = true)
    public List<VendorRejectionRow> getVendorRejections(UUID vendorId, LocalDate fromDate, LocalDate toDate) {
        MapSqlParameterSource params = new MapSqlParameterSource();
        StringBuilder where = new StringBuilder(" WHERE vm.status <> 'CANCELLED' ");
        if (vendorId != null) {
            where.append(" AND vm.vendor_id = :vendorId ");
            params.addValue("vendorId", vendorId);
        }
        if (fromDate != null) {
            where.append(" AND vm.created_at >= :fromTs ");
            params.addValue("fromTs", Timestamp.from(fromDate.atStartOfDay(ZoneOffset.UTC).toInstant()));
        }
        if (toDate != null) {
            where.append(" AND vm.created_at < :toTs ");
            params.addValue("toTs", Timestamp.from(toDate.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant()));
        }
        return jdbc.query("""
                SELECT vm.vendor_id,
                       v.name AS vendor_name,
                       o.name AS operation_name,
                       SUM(GREATEST(0, vm.quantity - vm.cancelled_quantity)) AS total_sent,
                       SUM(vm.returned_quantity) AS total_returned,
                       SUM(CASE
                           WHEN vm.verification_mode IN ('RM', 'SINGLE') THEN vm.settled_rm_passed_qty
                           ELSE vm.settled_prod_passed_qty
                       END) AS passed_qty,
                       SUM(CASE
                           WHEN vm.verification_mode IN ('RM', 'SINGLE') THEN vm.settled_rm_rejected_qty
                           ELSE vm.settled_prod_rejected_qty
                       END) AS rejected_qty,
                       COALESCE(SUM(rw.cycle_cnt), 0) AS rework_cycle_count,
                       COALESCE(SUM(rw.closed_no_rw_cnt), 0) AS closed_no_rework_count
                FROM vendor_marks vm
                JOIN vendors v ON v.id = vm.vendor_id
                JOIN operations o ON o.id = vm.operation_id
                LEFT JOIN (
                    SELECT vendor_mark_id,
                           COUNT(*) AS cycle_cnt,
                           COUNT(*) FILTER (WHERE status = 'CLOSED_NO_REWORK') AS closed_no_rw_cnt
                    FROM vendor_rework_cycles
                    GROUP BY vendor_mark_id
                ) rw ON rw.vendor_mark_id = vm.id
                """ + where + """
                GROUP BY vm.vendor_id, v.name, o.name
                ORDER BY v.name ASC, o.name ASC
                """, params, (rs, i) -> {
            int passed = rs.getInt("passed_qty");
            int rejected = rs.getInt("rejected_qty");
            int judged = passed + rejected;
            BigDecimal pct = judged > 0
                    ? BigDecimal.valueOf(rejected * 100.0 / judged).setScale(2, RoundingMode.HALF_UP)
                    : BigDecimal.ZERO;
            return new VendorRejectionRow(
                    rs.getObject("vendor_id", UUID.class),
                    rs.getString("vendor_name"),
                    rs.getString("operation_name"),
                    rs.getInt("total_sent"),
                    rs.getInt("total_returned"),
                    passed,
                    rejected,
                    pct,
                    rs.getInt("rework_cycle_count"),
                    rs.getInt("closed_no_rework_count"));
        });
    }

    @Transactional(readOnly = true)
    public List<PendingWithVendorRow> getPendingWithVendor(UUID vendorId, String scNumber, Integer minDays) {
        MapSqlParameterSource params = new MapSqlParameterSource();
        StringBuilder where = new StringBuilder("""
                 WHERE vm.status <> 'CANCELLED'
                   AND COALESCE(vm.rm_dc_line_closed, FALSE) = FALSE
                """);
        if (vendorId != null) {
            where.append(" AND vm.vendor_id = :vendorId ");
            params.addValue("vendorId", vendorId);
        }
        if (scNumber != null && !scNumber.isBlank()) {
            where.append(" AND LOWER(sh.sc_number) = LOWER(:scNumber) ");
            params.addValue("scNumber", scNumber.trim());
        }
        Instant now = Instant.now();
        List<PendingWithVendorRow> rows = jdbc.query("""
                SELECT vm.id AS vendor_mark_id,
                       sh.sc_number,
                       COALESCE(pur.po_number, '') AS po_number,
                       pr.name AS product_name,
                       o.name AS operation_name,
                       v.name AS vendor_name,
                       COALESCE((
                           SELECT STRING_AGG(DISTINCT vrdl.dc_number, ', ')
                           FROM vendor_request_dc_lines vrdl
                           WHERE vrdl.vendor_mark_id = vm.id
                       ), vm.dc_number, '') AS dc_numbers,
                       COALESCE(vm.dc_raised_at, vm.created_at) AS sent_at,
                       vm.quantity,
                       vm.cancelled_quantity,
                       vm.dc_linked_quantity,
                       vm.returned_quantity,
                       vm.pending_qty,
                       vm.status,
                       (
                           SELECT COUNT(*)
                           FROM vendor_rework_cycles vrc
                           WHERE vrc.vendor_mark_id = vm.id
                             AND vrc.status NOT IN ('PASSED', 'MARKED_OKAY', 'CLOSED_NO_REWORK', 'CLOSED')
                             AND NOT (
                                 vrc.status = 'FAILED_REWORK'
                                 AND EXISTS (
                                     SELECT 1 FROM vendor_rework_cycles child
                                     WHERE child.parent_rework_id = vrc.id
                                 )
                             )
                       ) AS rework_open_count
                FROM vendor_marks vm
                JOIN sc_headers sh ON sh.id = vm.sc_id
                LEFT JOIN purchase_orders pur ON pur.id = sh.po_id
                JOIN sc_products sp ON sp.id = vm.sc_product_id
                JOIN products pr ON pr.id = sp.product_id
                JOIN operations o ON o.id = vm.operation_id
                JOIN vendors v ON v.id = vm.vendor_id
                """ + where + """
                ORDER BY COALESCE(vm.dc_raised_at, vm.created_at) ASC
                LIMIT 500
                """, params, (rs, i) -> {
            int qty = rs.getInt("quantity");
            int cancelled = rs.getInt("cancelled_quantity");
            int dcLinked = rs.getInt("dc_linked_quantity");
            int returned = rs.getInt("returned_quantity");
            Integer pendObj = (Integer) rs.getObject("pending_qty");
            int waitingForDc = pendObj != null ? pendObj : Math.max(0, qty - dcLinked - cancelled);
            int atVendor = Math.max(0, dcLinked - returned);
            int reworkOpen = rs.getInt("rework_open_count");
            Timestamp sentTs = rs.getTimestamp("sent_at");
            Instant sentAt = sentTs != null ? sentTs.toInstant() : now;
            long daysPending = Math.max(0, ChronoUnit.DAYS.between(sentAt, now));
            return new PendingWithVendorRow(
                    rs.getObject("vendor_mark_id", UUID.class),
                    rs.getString("sc_number"),
                    rs.getString("po_number"),
                    rs.getString("product_name"),
                    rs.getString("operation_name"),
                    rs.getString("vendor_name"),
                    rs.getString("dc_numbers"),
                    sentAt.toString(),
                    daysPending,
                    qty,
                    waitingForDc,
                    atVendor,
                    returned,
                    reworkOpen,
                    rs.getString("status"));
        });
        int threshold = minDays != null ? Math.max(0, minDays) : 0;
        return rows.stream()
                .filter(r -> (r.waitingForDcQty() > 0 || r.atVendorQty() > 0 || r.reworkOpenCount() > 0)
                        && r.daysPending() >= threshold)
                .toList();
    }

    public byte[] buildPieceHistoryWorkbook(List<PieceHistoryRow> rows) {
        String[] headers = {
            "Serial", "SC", "PO", "Product", "Operation", "Vendor", "DC Number", "DC Item ID",
            "QC Mode", "Verdict", "RM Action", "PM Disposition", "Submitted At",
            "Rework Cycles", "Rework Statuses", "Op Status", "Piece Status", "Remark"
        };
        return buildWorkbook("Piece History", headers, rows, (row, r) -> {
            set(row, 0, r.serialNumber());
            set(row, 1, r.scNumber());
            set(row, 2, r.poNumber());
            set(row, 3, r.productName());
            set(row, 4, r.operationName());
            set(row, 5, r.vendorName());
            set(row, 6, r.dcNumber());
            set(row, 7, r.dcItemId());
            set(row, 8, r.qcMode());
            set(row, 9, r.verdict());
            set(row, 10, r.rmVerdictAction());
            set(row, 11, r.pmDisposition());
            set(row, 12, r.submittedAt());
            row.createCell(13).setCellValue(r.reworkCycleCount());
            set(row, 14, r.reworkStatuses());
            set(row, 15, r.pieceOpStatus());
            set(row, 16, r.pieceStatus());
            set(row, 17, r.remark());
        });
    }

    public byte[] buildVendorRejectionWorkbook(List<VendorRejectionRow> rows) {
        String[] headers = {
            "Vendor", "Operation", "Total Sent", "Total Returned", "Passed", "Rejected",
            "Rejection %", "Rework Cycles", "Closed No Rework"
        };
        return buildWorkbook("Vendor Rejections", headers, rows, (row, r) -> {
            set(row, 0, r.vendorName());
            set(row, 1, r.operationName());
            row.createCell(2).setCellValue(r.totalSent());
            row.createCell(3).setCellValue(r.totalReturned());
            row.createCell(4).setCellValue(r.passedQty());
            row.createCell(5).setCellValue(r.rejectedQty());
            row.createCell(6).setCellValue(r.rejectionPct() != null ? r.rejectionPct().doubleValue() : 0.0);
            row.createCell(7).setCellValue(r.reworkCycleCount());
            row.createCell(8).setCellValue(r.closedNoReworkCount());
        });
    }

    public byte[] buildPendingWithVendorWorkbook(List<PendingWithVendorRow> rows) {
        String[] headers = {
            "SC", "PO", "Product", "Operation", "Vendor", "DC Number(s)", "Sent At",
            "Days Pending", "Total Qty", "Waiting DC", "At Vendor", "Returned", "Open Rework", "Status"
        };
        return buildWorkbook("Pending With Vendor", headers, rows, (row, r) -> {
            set(row, 0, r.scNumber());
            set(row, 1, r.poNumber());
            set(row, 2, r.productName());
            set(row, 3, r.operationName());
            set(row, 4, r.vendorName());
            set(row, 5, r.dcNumbers());
            set(row, 6, r.sentAt());
            row.createCell(7).setCellValue(r.daysPending());
            row.createCell(8).setCellValue(r.totalQty());
            row.createCell(9).setCellValue(r.waitingForDcQty());
            row.createCell(10).setCellValue(r.atVendorQty());
            row.createCell(11).setCellValue(r.returnedQty());
            row.createCell(12).setCellValue(r.reworkOpenCount());
            set(row, 13, r.status());
        });
    }

    private <T> byte[] buildWorkbook(
            String sheetName,
            String[] headers,
            List<T> rows,
            java.util.function.BiConsumer<Row, T> writer) {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet(sheetName);
            CellStyle headerStyle = wb.createCellStyle();
            Font font = wb.createFont();
            font.setBold(true);
            headerStyle.setFont(font);
            Row headerRow = sheet.createRow(0);
            for (int c = 0; c < headers.length; c++) {
                Cell cell = headerRow.createCell(c);
                cell.setCellValue(headers[c]);
                cell.setCellStyle(headerStyle);
            }
            int rowIdx = 1;
            for (T item : rows) {
                writer.accept(sheet.createRow(rowIdx++), item);
            }
            for (int c = 0; c < headers.length; c++) {
                sheet.autoSizeColumn(c);
            }
            wb.write(out);
            return out.toByteArray();
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to build Excel workbook for " + sheetName, ex);
        }
    }

    private static void set(Row row, int col, String value) {
        row.createCell(col).setCellValue(value != null ? value : "");
    }

    public record PieceHistoryRow(
            String serialNumber,
            String scNumber,
            String poNumber,
            String productName,
            String operationName,
            String vendorName,
            String dcNumber,
            String dcItemId,
            String qcMode,
            String verdict,
            String rmVerdictAction,
            String pmDisposition,
            String submittedAt,
            int reworkCycleCount,
            String reworkStatuses,
            String pieceOpStatus,
            String pieceStatus,
            String remark) {
    }

    public record VendorRejectionRow(
            UUID vendorId,
            String vendorName,
            String operationName,
            int totalSent,
            int totalReturned,
            int passedQty,
            int rejectedQty,
            BigDecimal rejectionPct,
            int reworkCycleCount,
            int closedNoReworkCount) {
    }

    public record PendingWithVendorRow(
            UUID vendorMarkId,
            String scNumber,
            String poNumber,
            String productName,
            String operationName,
            String vendorName,
            String dcNumbers,
            String sentAt,
            long daysPending,
            int totalQty,
            int waitingForDcQty,
            int atVendorQty,
            int returnedQty,
            int reworkOpenCount,
            String status) {
    }
}
