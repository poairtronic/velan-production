package com.velan.production.report;

import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.Set;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ReportCatalogTests {

    @Test
    void filterByPermissionAllowsOnlyPermittedOrAdmin() {
        List<ReportCatalogService.ReportCatalogItem> items = List.of(
                new ReportCatalogService.ReportCatalogItem("SC_PROGRESS", "SC Progress", "", "dashboard", "DASHBOARD_APP_VIEW", true, 1),
                new ReportCatalogService.ReportCatalogItem("VENDOR_DCS", "Vendor DCs", "", "vendor", "VENDOR_TRACKING_VIEW", true, 2)
        );
        assertEquals(1, ReportCatalogService.filterByPermission(items, Set.of("DASHBOARD_APP_VIEW"), false).size());
        assertEquals(2, ReportCatalogService.filterByPermission(items, Set.of(), true).size());
    }

    @Test
    @SuppressWarnings("unchecked")
    void assertCanRunThrows403WhenMissingPermission() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(jdbc.query(anyString(), any(org.springframework.jdbc.core.namedparam.SqlParameterSource.class), any(org.springframework.jdbc.core.RowMapper.class)))
                .thenReturn(List.of(new ReportCatalogService.ReportCatalogItem("VENDOR_DCS", "Vendor DCs", "", "vendor", "VENDOR_TRACKING_VIEW", true, 6)));
        ReportCatalogService service = new ReportCatalogService(jdbc);
        assertThrows(AccessDeniedException.class, () -> service.assertCanRun("VENDOR_DCS", Set.of("DASHBOARD_APP_VIEW"), false));
    }

    @Test
    void workbookBuilderProducesValidXlsxForAllCatalogReports() throws Exception {
        for (String key : List.of("SC_PROGRESS", "DELAYED_SCS", "WAITING_HALL", "REJECTIONS_REWORK", "VENDOR_DCS")) {
            List<String> headers = ReportCatalogWorkbookBuilder.headersFor(key);
            byte[] bytes = ReportCatalogWorkbookBuilder.buildWorkbook(key, headers, List.of());
            try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
                assertEquals(headers.size(), wb.getSheetAt(0).getRow(0).getPhysicalNumberOfCells());
            }
        }
    }

    @Test
    void workbookBuilderWritesInMemoryRows() throws Exception {
        List<String> headers = ReportCatalogWorkbookBuilder.headersFor("SC_PROGRESS");
        byte[] bytes = ReportCatalogWorkbookBuilder.buildWorkbook("SC_PROGRESS", headers,
                List.of(List.of("SEED-SC-001", "Customer A", "PO-1", "2026-12-01", "ACTIVE", "2", "5", "40", "No", "")));
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            assertEquals("SEED-SC-001", wb.getSheetAt(0).getRow(1).getCell(0).getStringCellValue());
        }
    }
}
