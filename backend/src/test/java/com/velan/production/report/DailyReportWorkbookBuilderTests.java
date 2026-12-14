package com.velan.production.report;

import static org.assertj.core.api.Assertions.assertThat;

import com.velan.production.dashboard.DashboardSummaryResponse;
import com.velan.production.dashboard.QualityDashboardDtos.QualityDashboardResponse;
import com.velan.production.dashboard.ScProgressDashboardDtos.ScProgressDashboardResponse;
import com.velan.production.dashboard.ShopFloorDtos.ShopFloorResponse;
import com.velan.production.dashboard.VendorDashboardDtos.VendorDashboardResponse;
import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

class DailyReportWorkbookBuilderTests {

    private final DailyReportWorkbookBuilder builder = new DailyReportWorkbookBuilder();

    @Test
    void buildsFiveSheetsWithChartsAndMatchingTotals() throws Exception {
        DashboardSummaryResponse summary = new DashboardSummaryResponse(
                new ShopFloorResponse(12, java.util.Map.of(), 2, List.of(), List.of(), List.of(), null),
                new VendorDashboardResponse(25, 1, 0, 2, List.of(), List.of(), List.of(), List.of()),
                new QualityDashboardResponse(7, 2, 1, 3, List.of(), List.of(), List.of(), List.of()),
                new ScProgressDashboardResponse(6, 1, 3, 2, List.of(), List.of(), List.of(), null));

        byte[] bytes = builder.build(summary, LocalDate.of(2026, 12, 13), LocalDate.of(2026, 12, 13),
                Instant.parse("2026-12-14T03:30:00Z"));

        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            assertThat(wb.getNumberOfSheets()).isEqualTo(5);
            assertThat(wb.getSheetName(0)).isEqualTo("Summary");
            assertThat(wb.getSheetName(1)).isEqualTo("Shop Floor");
            assertThat(wb.getSheetName(2)).isEqualTo("Vendor");
            assertThat(wb.getSheetName(3)).isEqualTo("Quality");
            assertThat(wb.getSheetName(4)).isEqualTo("SC Progress");

            XSSFSheet summarySheet = wb.getSheet("Summary");
            assertThat(summarySheet.createDrawingPatriarch().getCharts()).hasSize(2);
            assertThat(summarySheet.getRow(5).getCell(1).getNumericCellValue()).isEqualTo(12.0);
            assertThat(summarySheet.getRow(6).getCell(1).getNumericCellValue()).isEqualTo(25.0);
            assertThat(summarySheet.getRow(7).getCell(1).getNumericCellValue()).isEqualTo(7.0);
            assertThat(summarySheet.getRow(11).getCell(1).getNumericCellValue()).isEqualTo(6.0);
        }
    }

    @Test
    void zeroDataStillGeneratesWithNotice() throws Exception {
        DashboardSummaryResponse empty = new DashboardSummaryResponse(
                new ShopFloorResponse(0, java.util.Map.of(), 0, List.of(), List.of(), List.of(), null),
                new VendorDashboardResponse(0, 0, 0, 0, List.of(), List.of(), List.of(), List.of()),
                new QualityDashboardResponse(0, 0, 0, 0, List.of(), List.of(), List.of(), List.of()),
                new ScProgressDashboardResponse(0, 0, 0, 0, List.of(), List.of(), List.of(), null));

        byte[] bytes = builder.build(empty, LocalDate.of(2026, 12, 13), LocalDate.of(2026, 12, 13),
                Instant.parse("2026-12-14T03:30:00Z"));

        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            XSSFSheet summarySheet = wb.getSheet("Summary");
            assertThat(summarySheet.getRow(3).getCell(1).getStringCellValue())
                    .isEqualTo("No activity recorded for period");
        }
    }

    @Test
    void roleScopedNullSectionsShowNotPermitted() throws Exception {
        DashboardSummaryResponse operatorScoped = new DashboardSummaryResponse(
                new ShopFloorResponse(2, java.util.Map.of(), 1, List.of(), List.of(), List.of(), null),
                null,
                null,
                null);

        byte[] bytes = builder.build(operatorScoped, LocalDate.of(2026, 12, 13), LocalDate.of(2026, 12, 13),
                Instant.parse("2026-12-14T03:30:00Z"));

        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            assertThat(wb.getSheet("Vendor").getRow(1).getCell(0).getStringCellValue())
                    .isEqualTo("Not permitted for caller role");
            assertThat(wb.getSheet("Quality").getRow(1).getCell(0).getStringCellValue())
                    .isEqualTo("Not permitted for caller role");
            assertThat(wb.getSheet("SC Progress").getRow(1).getCell(0).getStringCellValue())
                    .isEqualTo("Not permitted for caller role");
        }
    }
}
