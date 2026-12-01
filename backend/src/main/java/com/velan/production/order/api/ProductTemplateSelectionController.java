package com.velan.production.order.api;

import com.velan.production.engineering.api.TemplateSelectionService;
import com.velan.production.order.internal.application.ProductTemplateSelectionService;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/size-cards/{scId}/products/{scProductId}")
public class ProductTemplateSelectionController {

    private final ProductTemplateSelectionService service;

    public ProductTemplateSelectionController(ProductTemplateSelectionService service) {
        this.service = service;
    }

    @GetMapping("/selectable-templates")
    @PreAuthorize("@permissions.has('FLOW_SELECT')")
    public List<TemplateSelectionService.SelectableTemplateSummary> listSelectableTemplates(
            @PathVariable UUID scId,
            @PathVariable UUID scProductId) {
        return service.listSelectableTemplates(scId, scProductId);
    }

    @PutMapping("/template")
    @PreAuthorize("@permissions.has('FLOW_SELECT')")
    public ProductTemplateSelectionResponse selectTemplate(
            @PathVariable UUID scId,
            @PathVariable UUID scProductId,
            @Valid @RequestBody SelectProductTemplateRequest request) {
        return service.selectTemplate(scId, scProductId, request);
    }
}
