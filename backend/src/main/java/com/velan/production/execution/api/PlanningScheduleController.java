package com.velan.production.execution.api;

import com.velan.production.execution.internal.application.PlanningScheduleService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;

@Tag(name = "Planning - Schedule, Forecast & Capacity", description = "Stage 8 read-only scheduling view, forecast, and capacity warnings")
@RestController
@RequestMapping("/api/v1/planning")
public class PlanningScheduleController {

    private final PlanningScheduleService service;
    private final int defaultMinutesPerOp;
    private final int defaultDailyCapacityPieces;

    public PlanningScheduleController(
            PlanningScheduleService service,
            @Value("${app.planning.default-minutes-per-op:30}") int defaultMinutesPerOp,
            @Value("${app.planning.daily-capacity-pieces:50}") int defaultDailyCapacityPieces) {
        this.service = service;
        this.defaultMinutesPerOp = defaultMinutesPerOp;
        this.defaultDailyCapacityPieces = defaultDailyCapacityPieces;
    }

    @Operation(summary = "Read-only schedule view per day (planned date)")
    @GetMapping("/schedule")
    @PreAuthorize("@permissions.has('PLANNING_VIEW')")
    public List<PlanningScheduleService.DailyScheduleSummary> schedule(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate) {
        return service.getDailyScheduleSummary(fromDate, toDate);
    }

    @Operation(summary = "Forecast completion date per active Size Card")
    @GetMapping("/forecast")
    @PreAuthorize("@permissions.has('PLANNING_VIEW')")
    public List<PlanningScheduleService.ScForecastItem> forecast(
            @RequestParam(required = false) Integer defaultMinutesPerOp,
            @RequestParam(required = false) Integer dailyCapacityPieces) {
        return service.getForecast(
                defaultMinutesPerOp != null ? defaultMinutesPerOp : this.defaultMinutesPerOp,
                dailyCapacityPieces != null ? dailyCapacityPieces : this.defaultDailyCapacityPieces);
    }

    @Operation(summary = "Capacity load vs daily limit (warn-only)")
    @GetMapping("/capacity")
    @PreAuthorize("@permissions.has('PLANNING_VIEW')")
    public List<PlanningScheduleService.CapacityLoadItem> capacity(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(required = false) Integer dailyCapacityPieces) {
        return service.getCapacity(
                date,
                dailyCapacityPieces != null ? dailyCapacityPieces : this.defaultDailyCapacityPieces);
    }
}
