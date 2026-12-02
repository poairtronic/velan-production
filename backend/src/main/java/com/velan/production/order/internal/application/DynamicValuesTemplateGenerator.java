package com.velan.production.order.internal.application;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;

/**
 * Generates the canonical .xlsx template for Dynamic Interval Values upload (Phase 17.3).
 */
@Component
public class DynamicValuesTemplateGenerator {

    public byte[] generateTemplate() {
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet dataSheet = workbook.createSheet("DynamicValues");
            XSSFCellStyle headerStyle = workbook.createCellStyle();
            Font bold = workbook.createFont();
            bold.setBold(true);
            headerStyle.setFont(bold);

            Row header = dataSheet.createRow(0);
            List<String> headers = DynamicValuesExcelTemplate.CANONICAL_HEADERS;
            for (int i = 0; i < headers.size(); i++) {
                Cell cell = header.createCell(i);
                cell.setCellValue(headers.get(i));
                cell.setCellStyle(headerStyle);
                dataSheet.setColumnWidth(i, i < 3 ? 28 * 256 : 16 * 256);
            }

            Sheet notes = workbook.createSheet("Instructions");
            String[] lines = {
                    "Velan Production — Dynamic Interval Values Import Template",
                    "1. Upload inside a chosen Size Card or Purchase Order in the app (do NOT add PO, SC, or Quantity columns).",
                    "2. Required columns: Product Code, Operation Code, Parameters Name, Target. Optional: Min, Max (target-only rows allowed).",
                    "3. Set products: enter '<RM name> hm' and '<RM name> lm' on separate rows.",
                    "4. Numeric rule: Min <= Target <= Max (up to 4 decimal places). Formulas and hidden rows are rejected.",
                    "5. Static parameters and extension-type products must not be included.",
                    "6. Limits: .xlsx only, max 2 MB, max 1,000 data rows."
            };
            for (int i = 0; i < lines.length; i++) {
                notes.createRow(i).createCell(0).setCellValue(lines[i]);
            }
            notes.setColumnWidth(0, 110 * 256);

            workbook.write(out);
            return out.toByteArray();
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to generate Dynamic Values Excel template", ex);
        }
    }
}
