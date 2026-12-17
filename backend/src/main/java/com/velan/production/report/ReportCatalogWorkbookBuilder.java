package com.velan.production.report;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

public final class ReportCatalogWorkbookBuilder {

    private ReportCatalogWorkbookBuilder() {}

    public static byte[] buildWorkbook(String sheetName, List<String> headers, List<List<String>> rows) throws IOException {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet(sheetName);
            Row headerRow = sheet.createRow(0);
            for (int c = 0; c < headers.size(); c++) {
                headerRow.createCell(c).setCellValue(headers.get(c));
            }
            for (int r = 0; r < rows.size(); r++) {
                Row row = sheet.createRow(r + 1);
                List<String> values = rows.get(r);
                for (int c = 0; c < values.size(); c++) {
                    row.createCell(c).setCellValue(values.get(c) != null ? values.get(c) : "");
                }
            }
            wb.write(out);
            return out.toByteArray();
        }
    }

    public static List<String> headersFor(String reportKey) {
        return switch (reportKey) {
            case "SC_PROGRESS" -> List.of("SC No", "Customer", "PO No", "SC Start", "Status", "Completed Pieces", "Total Pieces", "Progress %", "Delayed", "Packed At");
            case "DELAYED_SCS" -> List.of("SC No", "Customer", "PO No", "Product", "Piece Serial", "Operation", "Operator", "Waiting Since", "Assigned At", "Completed At", "Target Days", "Days Over", "Status");
            case "WAITING_HALL" -> List.of("Stage", "SC No", "Product", "Piece Serial", "Operation", "Waiting Since", "Days Waiting");
            case "REJECTIONS_REWORK" -> List.of("SC No", "Product", "Piece Serial", "Operation", "Operator", "QC Inspector", "Decision", "Inspected At", "Remarks");
            case "VENDOR_DCS" -> List.of("DC No", "Vendor", "SC No", "Product", "Operation", "Qty Sent", "Qty Returned", "Status", "Created At", "Returned At", "Days Open", "Overdue");
            default -> List.of("Info");
        };
    }
}
