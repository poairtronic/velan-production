package com.velan.production.report;

import com.velan.production.dashboard.DashboardSummaryResponse;
import com.velan.production.dashboard.QualityDashboardDtos.QualityDashboardResponse;
import com.velan.production.dashboard.ScProgressDashboardDtos.ScProgressDashboardResponse;
import com.velan.production.dashboard.ShopFloorDtos.ShopFloorResponse;
import com.velan.production.dashboard.VendorDashboardDtos.VendorDashboardResponse;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xddf.usermodel.chart.AxisPosition;
import org.apache.poi.xddf.usermodel.chart.BarDirection;
import org.apache.poi.xddf.usermodel.chart.ChartTypes;
import org.apache.poi.xddf.usermodel.chart.LegendPosition;
import org.apache.poi.xddf.usermodel.chart.XDDFBarChartData;
import org.apache.poi.xddf.usermodel.chart.XDDFCategoryAxis;
import org.apache.poi.xddf.usermodel.chart.XDDFCategoryDataSource;
import org.apache.poi.xddf.usermodel.chart.XDDFChartData;
import org.apache.poi.xddf.usermodel.chart.XDDFDataSourcesFactory;
import org.apache.poi.xddf.usermodel.chart.XDDFNumericalDataSource;
import org.apache.poi.xddf.usermodel.chart.XDDFPieChartData;
import org.apache.poi.xddf.usermodel.chart.XDDFValueAxis;
import org.apache.poi.xssf.usermodel.XSSFChart;
import org.apache.poi.xssf.usermodel.XSSFClientAnchor;
import org.apache.poi.xssf.usermodel.XSSFDrawing;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;

/**
 * Builds the 5-sheet Excel (.xlsx) workbook with embedded charts from Phase 39 dashboard totals.
 */
@Component
public class DailyReportWorkbookBuilder {

    public static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter IST_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss 'IST'").withZone(IST);
    private static final String NO_ACTIVITY_MSG = "No activity recorded for period";

    public byte[] build(
            DashboardSummaryResponse summary,
            LocalDate eventFromIst,
            LocalDate eventToIst,
            Instant snapshotAt) {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            CellStyle headerStyle = createHeaderStyle(wb);

            XSSFSheet summarySheet = wb.createSheet("Summary");
            XSSFSheet shopFloorSheet = wb.createSheet("Shop Floor");
            XSSFSheet vendorSheet = wb.createSheet("Vendor");
            XSSFSheet qualitySheet = wb.createSheet("Quality");
            XSSFSheet scProgressSheet = wb.createSheet("SC Progress");

            populateSummary(summarySheet, summary, eventFromIst, eventToIst, snapshotAt, headerStyle);
            populateShopFloor(shopFloorSheet, summary.shopFloor(), headerStyle);
            populateVendor(vendorSheet, summary.vendor(), headerStyle);
            populateQuality(qualitySheet, summary.quality(), headerStyle);
            populateScProgress(scProgressSheet, summary.scProgress(), headerStyle);

            wb.write(out);
            return out.toByteArray();
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to build Excel workbook", ex);
        }
    }

    private void populateSummary(
            XSSFSheet sheet,
            DashboardSummaryResponse summary,
            LocalDate eventFromIst,
            LocalDate eventToIst,
            Instant snapshotAt,
            CellStyle headerStyle) {
        int r = 0;
        writeRow(sheet, r++, headerStyle, "Velan Production — Daily Report");
        writeRow(sheet, r++, null, "Event Period (IST)", eventFromIst + " to " + eventToIst);
        writeRow(sheet, r++, null, "Snapshot Time", snapshotAt != null ? IST_FMT.format(snapshotAt) : "N/A");

        long activePieces = summary.shopFloor() != null ? summary.shopFloor().totalActivePieces() : 0L;
        long openDcQty = summary.vendor() != null ? summary.vendor().totalAtVendor() : 0L;
        long ootCount = summary.quality() != null ? summary.quality().outOfToleranceCount() : 0L;
        long openQcExceptions = summary.quality() != null ? summary.quality().decisionsWaitingCount() : 0L;
        long rejections = summary.quality() != null ? summary.quality().rejectionCount() : 0L;
        long rework = summary.quality() != null ? summary.quality().reworkAndExtraCount() : 0L;
        long activeScs = summary.scProgress() != null ? summary.scProgress().totalActiveScs() : 0L;
        long completedScs = summary.scProgress() != null ? summary.scProgress().deliveredScCount() : 0L;

        if (activePieces == 0 && openDcQty == 0 && ootCount == 0 && openQcExceptions == 0
                && rejections == 0 && rework == 0 && activeScs == 0 && completedScs == 0) {
            writeRow(sheet, r++, null, "Notice", NO_ACTIVITY_MSG);
        }

        r++;
        int kpiHeaderRow = r++;
        writeRow(sheet, kpiHeaderRow, headerStyle, "Metric", "Value");
        int kpiStart = r;
        writeNumericRow(sheet, r++, "Active Pieces (Shop Floor)", activePieces);
        writeNumericRow(sheet, r++, "Open Vendor DC Quantity", openDcQty);
        writeNumericRow(sheet, r++, "Out-of-Tolerance Values", ootCount);
        writeNumericRow(sheet, r++, "Open QC Exceptions", openQcExceptions);
        writeNumericRow(sheet, r++, "Rejections", rejections);
        writeNumericRow(sheet, r++, "Rework", rework);
        writeNumericRow(sheet, r++, "Active SCs", activeScs);
        int kpiEnd = r;
        writeNumericRow(sheet, r++, "Completed / Delivered SCs", completedScs);

        addBarChart(sheet, kpiStart, kpiEnd - 2);
        addPieChart(sheet, kpiEnd - 1, kpiEnd);
    }

    private void addBarChart(XSSFSheet sheet, int firstRow, int lastRow) {
        XSSFDrawing drawing = sheet.createDrawingPatriarch();
        XSSFClientAnchor anchor = drawing.createAnchor(0, 0, 0, 0, 3, 1, 10, 14);
        XSSFChart chart = drawing.createChart(anchor);
        chart.setTitleText("Shop Floor & Quality KPIs");
        chart.setTitleOverlay(false);
        chart.getOrAddLegend().setPosition(LegendPosition.BOTTOM);

        XDDFCategoryAxis bottomAxis = chart.createCategoryAxis(AxisPosition.BOTTOM);
        XDDFValueAxis leftAxis = chart.createValueAxis(AxisPosition.LEFT);
        XDDFCategoryDataSource categories = XDDFDataSourcesFactory.fromStringCellRange(
                sheet, new CellRangeAddress(firstRow, lastRow, 0, 0));
        XDDFNumericalDataSource<Double> values = XDDFDataSourcesFactory.fromNumericCellRange(
                sheet, new CellRangeAddress(firstRow, lastRow, 1, 1));

        XDDFBarChartData data = (XDDFBarChartData) chart.createData(ChartTypes.BAR, bottomAxis, leftAxis);
        data.setBarDirection(BarDirection.COL);
        XDDFChartData.Series series = data.addSeries(categories, values);
        series.setTitle("Count", null);
        chart.plot(data);
    }

    private void addPieChart(XSSFSheet sheet, int firstRow, int lastRow) {
        XSSFDrawing drawing = sheet.createDrawingPatriarch();
        XSSFClientAnchor anchor = drawing.createAnchor(0, 0, 0, 0, 3, 15, 10, 27);
        XSSFChart chart = drawing.createChart(anchor);
        chart.setTitleText("SC Progress (Active vs Completed)");
        chart.setTitleOverlay(false);
        chart.getOrAddLegend().setPosition(LegendPosition.RIGHT);

        XDDFCategoryDataSource categories = XDDFDataSourcesFactory.fromStringCellRange(
                sheet, new CellRangeAddress(firstRow, lastRow, 0, 0));
        XDDFNumericalDataSource<Double> values = XDDFDataSourcesFactory.fromNumericCellRange(
                sheet, new CellRangeAddress(firstRow, lastRow, 1, 1));

        XDDFPieChartData data = (XDDFPieChartData) chart.createData(ChartTypes.PIE, null, null);
        data.addSeries(categories, values);
        chart.plot(data);
    }

    private void populateShopFloor(Sheet sheet, ShopFloorResponse sf, CellStyle headerStyle) {
        int r = 0;
        writeRow(sheet, r++, headerStyle, "Shop Floor Status");
        if (sf == null) {
            writeRow(sheet, r, null, "Not permitted for caller role");
            return;
        }
        writeNumericRow(sheet, r++, "Total Active Pieces", sf.totalActivePieces());
        writeNumericRow(sheet, r++, "Not Started", sf.notStartedCount());
        writeNumericRow(sheet, r++, "Operation Buckets", sf.operationBuckets() != null ? sf.operationBuckets().size() : 0L);
        writeNumericRow(sheet, r++, "Machines", sf.machineLoads() != null ? sf.machineLoads().size() : 0L);
        writeNumericRow(sheet, r++, "Operators", sf.operatorLoads() != null ? sf.operatorLoads().size() : 0L);
    }

    private void populateVendor(Sheet sheet, VendorDashboardResponse vendor, CellStyle headerStyle) {
        int r = 0;
        writeRow(sheet, r++, headerStyle, "Vendor Status");
        if (vendor == null) {
            writeRow(sheet, r, null, "Not permitted for caller role");
            return;
        }
        writeNumericRow(sheet, r++, "Total At Vendor", vendor.totalAtVendor());
        writeNumericRow(sheet, r++, "Partial Returns", vendor.totalPartialReturns());
        writeNumericRow(sheet, r++, "Returns Awaiting QC", vendor.totalReturnsAwaitingQc());
        writeNumericRow(sheet, r++, "Attention Items", vendor.totalAttentionItems());
    }

    private void populateQuality(Sheet sheet, QualityDashboardResponse quality, CellStyle headerStyle) {
        int r = 0;
        writeRow(sheet, r++, headerStyle, "Quality Status");
        if (quality == null) {
            writeRow(sheet, r, null, "Not permitted for caller role");
            return;
        }
        writeNumericRow(sheet, r++, "Out-of-Tolerance Values", quality.outOfToleranceCount());
        writeNumericRow(sheet, r++, "Decisions Waiting", quality.decisionsWaitingCount());
        writeNumericRow(sheet, r++, "Rejections", quality.rejectionCount());
        writeNumericRow(sheet, r++, "Rework & Extra Processes", quality.reworkAndExtraCount());
    }

    private void populateScProgress(Sheet sheet, ScProgressDashboardResponse sc, CellStyle headerStyle) {
        int r = 0;
        writeRow(sheet, r++, headerStyle, "SC Progress");
        if (sc == null) {
            writeRow(sheet, r, null, "Not permitted for caller role");
            return;
        }
        writeNumericRow(sheet, r++, "Active SCs", sc.totalActiveScs());
        writeNumericRow(sheet, r++, "Near-Complete SCs", sc.nearCompleteScCount());
        writeNumericRow(sheet, r++, "Packed Products", sc.packedProductCount());
        writeNumericRow(sheet, r++, "Delivered SCs", sc.deliveredScCount());
    }

    private static CellStyle createHeaderStyle(XSSFWorkbook wb) {
        CellStyle style = wb.createCellStyle();
        Font font = wb.createFont();
        font.setBold(true);
        style.setFont(font);
        return style;
    }

    private static void writeRow(Sheet sheet, int rowIdx, CellStyle style, String... values) {
        Row row = sheet.createRow(rowIdx);
        for (int i = 0; i < values.length; i++) {
            Cell cell = row.createCell(i);
            cell.setCellValue(values[i] != null ? values[i] : "");
            if (style != null) {
                cell.setCellStyle(style);
            }
        }
    }

    private static void writeNumericRow(Sheet sheet, int rowIdx, String label, long value) {
        Row row = sheet.createRow(rowIdx);
        row.createCell(0).setCellValue(label);
        row.createCell(1).setCellValue(value);
    }
}
