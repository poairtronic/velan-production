package com.velan.production.engineering.api;

import com.velan.production.engineering.internal.application.TemplateApplyService;
import com.velan.production.shared.persistence.PageQuery;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Engineering - Process Template Apply", description = "Preview and apply process template edits to in-progress Size Card products")
@RestController
@RequestMapping("/api/v1/process-templates/{id}")
public class ProcessTemplateApplyController {

    private final TemplateApplyService applyService;

    public ProcessTemplateApplyController(TemplateApplyService applyService) {
        this.applyService = applyService;
    }

    @Operation(summary = "Preview which in-progress products are APPLICABLE vs SKIPPED for a proposed template edit")
    @PostMapping("/apply-preview")
    @PreAuthorize("@permissions.has('TEMPLATE_MANAGE')")
    public TemplateApplyPreviewResponse preview(
            @PathVariable UUID id,
            @Valid @RequestBody TemplateApplyPreviewRequest request) {
        return applyService.preview(id, request);
    }

    @Operation(summary = "Save a template edit and optionally apply it to eligible in-progress products")
    @PostMapping("/apply")
    @PreAuthorize("@permissions.has('TEMPLATE_MANAGE')")
    public TemplateApplyReportResponse apply(
            @PathVariable UUID id,
            @Valid @RequestBody TemplateApplySaveRequest request) {
        return applyService.saveWithApply(id, request);
    }

    @Operation(summary = "List saved apply result reports for a process template (Admin and PM)")
    @GetMapping("/apply-reports")
    @PreAuthorize("@permissions.has('TEMPLATE_MANAGE')")
    public PageQuery.PageResult<TemplateApplyReportResponse> listReports(
            @PathVariable UUID id,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return applyService.listReports(id, page, size);
    }

    @Operation(summary = "Get a saved apply result report with per-product outcomes (Admin and PM)")
    @GetMapping("/apply-reports/{reportId}")
    @PreAuthorize("@permissions.has('TEMPLATE_MANAGE')")
    public TemplateApplyReportResponse getReport(
            @PathVariable UUID id,
            @PathVariable UUID reportId) {
        return applyService.getReport(id, reportId);
    }
}
