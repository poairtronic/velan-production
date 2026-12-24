package com.velan.production.order.internal.application;

import com.velan.production.order.internal.domain.DynamicValuesExcelColumn;
import com.velan.production.order.internal.domain.ProductNameNormalizer;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;

/**
 * Pure stateless Excel parser and validator for Dynamic Interval Values (.xlsx only, 2 MB, 1,000 rows).
 * Columns: Product Code, Operation Code, Parameters Name, Min (optional), Max (optional), Target.
 * Never evaluates formulas, never persists to DB, and enforces ZipSecureFile / OOXML security guards.
 */
@Component
public class DynamicValuesExcelParser {

    private static final Pattern CONTROL_CHARS = Pattern.compile("[\\x00-\\x1F\\x7F]");
    private static final int MAX_PRODUCT_NAME_LENGTH = 150;
    private static final int MAX_CODE_LENGTH = 64;
    private static final int MAX_PARAM_NAME_LENGTH = 150;
    private static final int NUMERIC_MAX_INTEGER_DIGITS = 10;
    private static final int NUMERIC_MAX_SCALE = 4;

    static {
        ZipSecureFile.setMinInflateRatio(DynamicValuesExcelTemplate.MIN_INFLATE_RATIO);
        ZipSecureFile.setMaxEntrySize(DynamicValuesExcelTemplate.MAX_ZIP_ENTRY_SIZE_BYTES);
        ZipSecureFile.setMaxTextSize(DynamicValuesExcelTemplate.MAX_TEXT_SIZE_BYTES);
    }

    public record CellError(int rowNumber, String column, String code, String message) {
    }

    public record ParsedRow(
            int rowNumber,
            String productCode,
            String operationCode,
            String parameterName,
            BigDecimal minValue,
            BigDecimal maxValue,
            BigDecimal targetValue,
            List<CellError> errors) {

        public boolean valid() {
            return errors == null || errors.isEmpty();
        }
    }

    public record ParseResult(
            boolean fileValid,
            String fileErrorCode,
            String fileErrorMessage,
            String sheetName,
            int totalDataRows,
            List<ParsedRow> rows,
            List<CellError> errors) {

        public static ParseResult fileError(String code, String message) {
            return new ParseResult(false, code, message, null, 0, List.of(), List.of());
        }
    }

    public ParseResult parse(byte[] bytes, String originalFilename) {
        if (bytes == null || bytes.length == 0) {
            return ParseResult.fileError("IMPORT_EMPTY_FILE", "Uploaded file is empty");
        }
        if (bytes.length > DynamicValuesExcelTemplate.MAX_FILE_SIZE_BYTES) {
            return ParseResult.fileError(
                    "IMPORT_FILE_TOO_LARGE",
                    "Uploaded file exceeds maximum allowed size of 2 MB");
        }
        if (originalFilename != null && !originalFilename.isBlank()) {
            String lowerName = originalFilename.trim().toLowerCase(Locale.ROOT);
            if (lowerName.endsWith(".xlsm")) {
                return ParseResult.fileError(
                        "IMPORT_MACRO_NOT_ALLOWED",
                        "Macro-enabled workbooks (.xlsm) are not allowed");
            }
            if (!lowerName.endsWith(DynamicValuesExcelTemplate.ALLOWED_EXTENSION)) {
                return ParseResult.fileError(
                        "IMPORT_INVALID_FILE_FORMAT",
                        "Only .xlsx Excel files are supported");
            }
        }
        if (!hasZipMagicBytes(bytes)) {
            return ParseResult.fileError(
                    "IMPORT_INVALID_FILE_FORMAT",
                    "File is not a valid .xlsx OOXML archive");
        }

        ParseResult zipCheck = inspectZipStructure(bytes);
        if (zipCheck != null) {
            return zipCheck;
        }

        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            Sheet sheet = findFirstVisibleSheet(workbook);
            if (sheet == null) {
                return ParseResult.fileError(
                        "IMPORT_NO_VISIBLE_SHEET",
                        "Workbook contains no visible sheets");
            }

            Row headerRow = sheet.getRow(0);
            if (headerRow == null) {
                return ParseResult.fileError(
                        "IMPORT_MISSING_HEADER",
                        "Header row (row 1) is missing");
            }

            Map<DynamicValuesExcelColumn, Integer> colIndex =
                    new EnumMap<>(DynamicValuesExcelColumn.class);
            short lastCell = headerRow.getLastCellNum();
            for (int c = 0; c < lastCell; c++) {
                Cell cell = headerRow.getCell(c);
                if (cell == null || cell.getCellType() == CellType.BLANK) {
                    continue;
                }
                if (cell.getCellType() == CellType.FORMULA) {
                    return ParseResult.fileError(
                            "IMPORT_FORMULA_IN_HEADER",
                            "Header row must not contain formulas");
                }
                String rawHeader = readCellAsTrimmedString(cell);
                if (rawHeader == null || rawHeader.isEmpty()) {
                    continue;
                }
                DynamicValuesExcelColumn matched = DynamicValuesExcelTemplate.matchHeader(rawHeader);
                if (matched == null) {
                    return ParseResult.fileError(
                            "IMPORT_UNKNOWN_COLUMN",
                            "Unknown column in header: " + rawHeader);
                }
                if (colIndex.containsKey(matched)) {
                    return ParseResult.fileError(
                            "IMPORT_DUPLICATE_COLUMN",
                            "Duplicate column in header: " + matched.header());
                }
                colIndex.put(matched, c);
            }

            for (DynamicValuesExcelColumn col : DynamicValuesExcelColumn.values()) {
                if (col != DynamicValuesExcelColumn.PARAMETERS_NAME
                        && col.required()
                        && !colIndex.containsKey(col)) {
                    return ParseResult.fileError(
                            "IMPORT_MISSING_COLUMN",
                            "Missing required column: " + col.header());
                }
            }

            Set<Integer> mappedColumns = new HashSet<>(colIndex.values());
            List<CellRangeAddress> mergedRegions = sheet.getMergedRegions();

            List<ParsedRow> parsedRows = new ArrayList<>();
            int lastRowNum = sheet.getLastRowNum();
            for (int r = 1; r <= lastRowNum; r++) {
                Row row = sheet.getRow(r);
                if (row == null || isRowBlank(row, mappedColumns)) {
                    continue;
                }
                if (parsedRows.size() >= DynamicValuesExcelTemplate.MAX_DATA_ROWS) {
                    return ParseResult.fileError(
                            "IMPORT_ROW_LIMIT_EXCEEDED",
                            "File exceeds maximum of " + DynamicValuesExcelTemplate.MAX_DATA_ROWS + " data rows");
                }
                parsedRows.add(parseDataRow(r + 1, row, colIndex, mergedRegions));
            }

            if (parsedRows.isEmpty()) {
                return ParseResult.fileError(
                        "IMPORT_NO_DATA_ROWS",
                        "Workbook contains no data rows");
            }

            detectDuplicateRows(parsedRows);

            List<CellError> allErrors = parsedRows.stream()
                    .flatMap(pr -> pr.errors().stream())
                    .toList();

            return new ParseResult(true, null, null, sheet.getSheetName(), parsedRows.size(), parsedRows, allErrors);
        } catch (Exception ex) {
            String msg = ex.getMessage() != null ? ex.getMessage() : "Corrupt or unreadable .xlsx file";
            if (msg.toLowerCase(Locale.ROOT).contains("zip bomb")) {
                return ParseResult.fileError("IMPORT_ZIP_BOMB_DETECTED", "File rejected by decompression ratio guard");
            }
            return ParseResult.fileError("IMPORT_CORRUPT_FILE", "Invalid or corrupted .xlsx file: " + msg);
        }
    }

    private ParsedRow parseDataRow(
            int oneBasedRowNum,
            Row row,
            Map<DynamicValuesExcelColumn, Integer> colIndex,
            List<CellRangeAddress> mergedRegions) {

        List<CellError> errors = new ArrayList<>();
        if (row.getZeroHeight()) {
            errors.add(new CellError(oneBasedRowNum, null, "DYNAMIC_HIDDEN_ROW", "Hidden rows are not allowed"));
        }

        int zeroBasedRow = oneBasedRowNum - 1;
        for (Map.Entry<DynamicValuesExcelColumn, Integer> entry : colIndex.entrySet()) {
            if (isCellMerged(zeroBasedRow, entry.getValue(), mergedRegions)) {
                errors.add(new CellError(
                        oneBasedRowNum,
                        entry.getKey().header(),
                        "DYNAMIC_MERGED_CELL",
                        "Merged cells are not allowed"));
            }
        }

        String productCode = readTextField(
                oneBasedRowNum, row, colIndex.get(DynamicValuesExcelColumn.PRODUCT_CODE),
                DynamicValuesExcelTemplate.COL_PRODUCT_CODE, MAX_PRODUCT_NAME_LENGTH, errors);
        String operationCode = readTextField(
                oneBasedRowNum, row, colIndex.get(DynamicValuesExcelColumn.OPERATION_CODE),
                DynamicValuesExcelTemplate.COL_OPERATION_CODE, MAX_CODE_LENGTH, errors);
        Integer paramCol = colIndex.get(DynamicValuesExcelColumn.PARAMETERS_NAME);
        String parameterName = paramCol != null
                ? readTextField(
                        oneBasedRowNum, row, paramCol,
                        DynamicValuesExcelTemplate.COL_PARAMETERS_NAME, MAX_PARAM_NAME_LENGTH, errors)
                : null;

        BigDecimal minVal = readDecimalField(
                oneBasedRowNum, row, colIndex.get(DynamicValuesExcelColumn.MIN),
                DynamicValuesExcelTemplate.COL_MIN, false, errors);
        BigDecimal maxVal = readDecimalField(
                oneBasedRowNum, row, colIndex.get(DynamicValuesExcelColumn.MAX),
                DynamicValuesExcelTemplate.COL_MAX, false, errors);
        BigDecimal targetVal = readDecimalField(
                oneBasedRowNum, row, colIndex.get(DynamicValuesExcelColumn.TARGET),
                DynamicValuesExcelTemplate.COL_TARGET, true, errors);

        if (minVal != null && maxVal != null && minVal.compareTo(maxVal) > 0) {
            errors.add(new CellError(
                    oneBasedRowNum,
                    DynamicValuesExcelTemplate.COL_MIN,
                    "DYNAMIC_MIN_GREATER_THAN_MAX",
                    "Min (" + minVal.toPlainString() + ") cannot exceed Max (" + maxVal.toPlainString() + ")"));
        }
        if (targetVal != null && minVal != null && targetVal.compareTo(minVal) < 0) {
            errors.add(new CellError(
                    oneBasedRowNum,
                    DynamicValuesExcelTemplate.COL_TARGET,
                    "DYNAMIC_TARGET_BELOW_MIN",
                    "Target (" + targetVal.toPlainString() + ") must be >= Min (" + minVal.toPlainString() + ")"));
        }
        if (targetVal != null && maxVal != null && targetVal.compareTo(maxVal) > 0) {
            errors.add(new CellError(
                    oneBasedRowNum,
                    DynamicValuesExcelTemplate.COL_TARGET,
                    "DYNAMIC_TARGET_ABOVE_MAX",
                    "Target (" + targetVal.toPlainString() + ") must be <= Max (" + maxVal.toPlainString() + ")"));
        }

        return new ParsedRow(
                oneBasedRowNum, productCode, operationCode, parameterName,
                minVal, maxVal, targetVal, List.copyOf(errors));
    }

    private void detectDuplicateRows(List<ParsedRow> parsedRows) {
        Map<String, Integer> seen = new HashMap<>();
        for (int i = 0; i < parsedRows.size(); i++) {
            ParsedRow row = parsedRows.get(i);
            if (row.productCode() == null || row.operationCode() == null) {
                continue;
            }
            String paramDescKey = row.parameterName() == null ? "" : ProductNameNormalizer.normalize(row.parameterName());
            String key = ProductNameNormalizer.normalize(row.productCode())
                    + "|" + ProductNameNormalizer.normalize(row.operationCode())
                    + "|" + paramDescKey;
            Integer firstIdx = seen.putIfAbsent(key, i);
            if (firstIdx != null) {
                addRowError(parsedRows, i, DynamicValuesExcelTemplate.COL_OPERATION_CODE,
                        "DYNAMIC_DUPLICATE_ROW",
                        "Duplicate (Product, Operation, Parameter Description) in file (first seen at row "
                                + parsedRows.get(firstIdx).rowNumber() + ")");
            }
        }
    }

    private static void addRowError(
            List<ParsedRow> parsedRows, int idx, String column, String code, String message) {
        ParsedRow existing = parsedRows.get(idx);
        List<CellError> updated = new ArrayList<>(existing.errors());
        updated.add(new CellError(existing.rowNumber(), column, code, message));
        parsedRows.set(idx, new ParsedRow(
                existing.rowNumber(),
                existing.productCode(),
                existing.operationCode(),
                existing.parameterName(),
                existing.minValue(),
                existing.maxValue(),
                existing.targetValue(),
                List.copyOf(updated)));
    }

    private static String readTextField(
            int rowNum,
            Row row,
            Integer colIdx,
            String colName,
            int maxLen,
            List<CellError> errors) {
        if (colIdx == null) {
            return null;
        }
        Cell cell = row.getCell(colIdx);
        if (cell == null || cell.getCellType() == CellType.BLANK) {
            errors.add(new CellError(rowNum, colName, "DYNAMIC_REQUIRED_FIELD", colName + " is required"));
            return null;
        }
        if (cell.getCellType() == CellType.FORMULA) {
            errors.add(new CellError(rowNum, colName, "DYNAMIC_FORMULA_NOT_ALLOWED",
                    "Formulas are not allowed in " + colName));
            return null;
        }
        String val = readCellAsTrimmedString(cell);
        if (val == null || val.isEmpty()) {
            errors.add(new CellError(rowNum, colName, "DYNAMIC_REQUIRED_FIELD", colName + " is required"));
            return null;
        }
        if (CONTROL_CHARS.matcher(val).find()) {
            errors.add(new CellError(rowNum, colName, "DYNAMIC_INVALID_CHARACTERS",
                    colName + " contains invalid control characters"));
            return null;
        }
        if (val.length() > maxLen) {
            errors.add(new CellError(rowNum, colName, "DYNAMIC_MAX_LENGTH_EXCEEDED",
                    colName + " must be at most " + maxLen + " characters"));
            return null;
        }
        return val;
    }

    private static BigDecimal readDecimalField(
            int rowNum,
            Row row,
            Integer colIdx,
            String colName,
            boolean required,
            List<CellError> errors) {
        if (colIdx == null) {
            return null;
        }
        Cell cell = row.getCell(colIdx);
        if (cell == null || cell.getCellType() == CellType.BLANK) {
            if (required) {
                errors.add(new CellError(rowNum, colName, "DYNAMIC_REQUIRED_FIELD", colName + " is required"));
            }
            return null;
        }
        if (cell.getCellType() == CellType.FORMULA) {
            errors.add(new CellError(rowNum, colName, "DYNAMIC_FORMULA_NOT_ALLOWED",
                    "Formulas are not allowed in " + colName));
            return null;
        }
        BigDecimal bd;
        try {
            if (cell.getCellType() == CellType.NUMERIC) {
                double d = cell.getNumericCellValue();
                if (!Double.isFinite(d)) {
                    errors.add(new CellError(rowNum, colName, "DYNAMIC_NUMBER_INVALID",
                            colName + " must be a valid decimal number"));
                    return null;
                }
                bd = BigDecimal.valueOf(d);
            } else if (cell.getCellType() == CellType.STRING) {
                String raw = cell.getStringCellValue() == null ? "" : cell.getStringCellValue().trim();
                if (raw.isEmpty()) {
                    if (required) {
                        errors.add(new CellError(rowNum, colName, "DYNAMIC_REQUIRED_FIELD", colName + " is required"));
                    }
                    return null;
                }
                bd = new BigDecimal(raw);
            } else {
                errors.add(new CellError(rowNum, colName, "DYNAMIC_NUMBER_INVALID",
                        colName + " must be a valid decimal number"));
                return null;
            }
        } catch (NumberFormatException ex) {
            errors.add(new CellError(rowNum, colName, "DYNAMIC_NUMBER_INVALID",
                    colName + " must be a valid decimal number"));
            return null;
        }

        BigDecimal stripped = bd.stripTrailingZeros();
        int scale = Math.max(0, stripped.scale());
        int intDigits = stripped.precision() - stripped.scale();
        if (scale > NUMERIC_MAX_SCALE || intDigits > NUMERIC_MAX_INTEGER_DIGITS) {
            errors.add(new CellError(rowNum, colName, "DYNAMIC_PRECISION_EXCEEDED",
                    colName + " exceeds NUMERIC(14,4) precision/scale limits"));
            return null;
        }
        return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
    }

    private static String readCellAsTrimmedString(Cell cell) {
        return switch (cell.getCellType()) {
            case STRING -> cell.getStringCellValue() == null ? null : cell.getStringCellValue().trim();
            case NUMERIC -> {
                BigDecimal bd = BigDecimal.valueOf(cell.getNumericCellValue()).stripTrailingZeros();
                yield bd.scale() <= 0 ? bd.toBigInteger().toString() : bd.toPlainString();
            }
            case BOOLEAN -> Boolean.toString(cell.getBooleanCellValue());
            case BLANK -> null;
            default -> null;
        };
    }

    private static boolean isRowBlank(Row row, Set<Integer> mappedColumns) {
        for (int colIdx : mappedColumns) {
            Cell cell = row.getCell(colIdx);
            if (cell == null || cell.getCellType() == CellType.BLANK) {
                continue;
            }
            if (cell.getCellType() == CellType.FORMULA) {
                return false;
            }
            String s = readCellAsTrimmedString(cell);
            if (s != null && !s.isEmpty()) {
                return false;
            }
        }
        return true;
    }

    private static boolean isCellMerged(int rowIdx, int colIdx, List<CellRangeAddress> mergedRegions) {
        for (CellRangeAddress range : mergedRegions) {
            if (range.isInRange(rowIdx, colIdx)) {
                return true;
            }
        }
        return false;
    }

    private static Sheet findFirstVisibleSheet(XSSFWorkbook workbook) {
        for (int i = 0; i < workbook.getNumberOfSheets(); i++) {
            if (!workbook.isSheetHidden(i) && !workbook.isSheetVeryHidden(i)) {
                return workbook.getSheetAt(i);
            }
        }
        return null;
    }

    private static boolean hasZipMagicBytes(byte[] bytes) {
        return bytes.length >= 4
                && bytes[0] == 0x50
                && bytes[1] == 0x4B
                && bytes[2] == 0x03
                && bytes[3] == 0x04;
    }

    private static ParseResult inspectZipStructure(byte[] bytes) {
        boolean hasContentTypes = false;
        boolean hasWorkbook = false;
        int entryCount = 0;

        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            byte[] buf = new byte[4096];
            while ((entry = zis.getNextEntry()) != null) {
                entryCount++;
                if (entryCount > DynamicValuesExcelTemplate.MAX_ZIP_ENTRY_COUNT) {
                    return ParseResult.fileError("IMPORT_ZIP_BOMB_DETECTED",
                            "Archive exceeds maximum allowed ZIP entry count");
                }
                String name = entry.getName().toLowerCase(Locale.ROOT);
                if (name.equals("xl/vbaproject.bin") || name.endsWith("/vbaproject.bin")) {
                    return ParseResult.fileError("IMPORT_MACRO_NOT_ALLOWED",
                            "Macros (vbaProject.bin) are not allowed");
                }
                if (name.startsWith("xl/externallinks/")) {
                    return ParseResult.fileError("IMPORT_EXTERNAL_LINKS_NOT_ALLOWED",
                            "External workbook links are not allowed");
                }
                if (name.equals("[content_types].xml")) {
                    hasContentTypes = true;
                } else if (name.equals("xl/workbook.xml")) {
                    hasWorkbook = true;
                }
                long entryBytes = 0;
                boolean isXmlPart = name.endsWith(".xml") || name.endsWith(".rels");
                String xmlTail = "";
                int read;
                while ((read = zis.read(buf)) > 0) {
                    entryBytes += read;
                    if (entryBytes > DynamicValuesExcelTemplate.MAX_ZIP_ENTRY_SIZE_BYTES) {
                        return ParseResult.fileError("IMPORT_ZIP_BOMB_DETECTED",
                                "Archive entry exceeds maximum uncompressed size limit");
                    }
                    if (isXmlPart) {
                        String combined = xmlTail + extractLowerAsciiSkippingNul(buf, read);
                        if (combined.contains("<!doctype") || combined.contains("<!entity")) {
                            return ParseResult.fileError("IMPORT_XXE_NOT_ALLOWED",
                                    "XML DOCTYPE and ENTITY declarations are not allowed");
                        }
                        xmlTail = combined.length() > 16 ? combined.substring(combined.length() - 16) : combined;
                    }
                }
            }
        } catch (IOException ex) {
            return ParseResult.fileError("IMPORT_CORRUPT_FILE", "Invalid ZIP/OOXML structure");
        }

        if (!hasContentTypes || !hasWorkbook) {
            return ParseResult.fileError("IMPORT_INVALID_FILE_FORMAT",
                    "File is not a valid .xlsx workbook");
        }
        return null;
    }

    private static String extractLowerAsciiSkippingNul(byte[] buf, int len) {
        StringBuilder sb = new StringBuilder(len);
        for (int i = 0; i < len; i++) {
            int b = buf[i] & 0xFF;
            if (b == 0) {
                continue;
            }
            if (b >= 'A' && b <= 'Z') {
                sb.append((char) (b + ('a' - 'A')));
            } else if (b < 128) {
                sb.append((char) b);
            }
        }
        return sb.toString();
    }
}
