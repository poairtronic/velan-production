package com.velan.production.order.api;

import com.velan.production.order.internal.application.SizeCardProductService;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/size-cards/{scId}/products")
public class SizeCardProductController {

    private final SizeCardProductService service;

    public SizeCardProductController(SizeCardProductService service) {
        this.service = service;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@permissions.has('SC_EDIT')")
    public SizeCardProductResponse add(
            @PathVariable UUID scId,
            @Valid @RequestBody AddSizeCardProductRequest request) {
        return service.addProduct(scId, request);
    }

    @PutMapping("/{scProductId}")
    @PreAuthorize("@permissions.has('SC_EDIT')")
    public SizeCardProductResponse update(
            @PathVariable UUID scId,
            @PathVariable UUID scProductId,
            @Valid @RequestBody UpdateSizeCardProductRequest request) {
        return service.updateProduct(scId, scProductId, request);
    }

    @DeleteMapping("/{scProductId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("@permissions.has('SC_EDIT')")
    public void delete(
            @PathVariable UUID scId,
            @PathVariable UUID scProductId,
            @RequestParam long version,
            @RequestParam(required = false, defaultValue = "false") boolean confirmOverwriteDynamicValues) {
        service.deleteProduct(scId, scProductId, version, confirmOverwriteDynamicValues);
    }

    @PostMapping("/{scProductId}/convert-to-set")
    @PreAuthorize("@permissions.has('SC_EDIT')")
    public SizeCardProductResponse convertToSet(
            @PathVariable UUID scId,
            @PathVariable UUID scProductId,
            @Valid @RequestBody ConvertSizeCardProductToSetRequest request) {
        return service.convertToSet(scId, scProductId, request);
    }

    @PostMapping("/{scProductId}/confirm")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("@permissions.has('FLOW_SELECT')")
    public void confirmDesign(
            @PathVariable UUID scId,
            @PathVariable UUID scProductId) {
        service.confirmDesign(scId, scProductId);
    }

    @DeleteMapping("/{scProductId}/confirm")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("@permissions.has('RECORD_CANCEL_DELETE')")
    public void reopenDesign(
            @PathVariable UUID scId,
            @PathVariable UUID scProductId) {
        service.reopenDesign(scId, scProductId);
    }

    @PostMapping("/{scProductId}/save-draft")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("@permissions.has('FLOW_SELECT')")
    public void saveDraft(
            @PathVariable UUID scId,
            @PathVariable UUID scProductId) {
        service.reopenDesign(scId, scProductId);
    }

    @PostMapping("/confirm")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("@permissions.has('FLOW_SELECT')")
    public void confirmAll(@PathVariable UUID scId) {
        service.confirmAllDesigns(scId);
    }

    @PostMapping("/save-draft")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("@permissions.has('FLOW_SELECT')")
    public void saveAllDraft(@PathVariable UUID scId) {
        service.saveDesignDraft(scId);
    }

    @org.springframework.web.bind.annotation.PatchMapping("/{scProductId}/stock")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("@permissions.has('FLOW_SELECT')")
    public void setStock(
            @PathVariable UUID scId,
            @PathVariable UUID scProductId,
            @RequestBody java.util.Map<String, Boolean> body) {
        boolean isStock = body != null && Boolean.TRUE.equals(body.get("isStock"));
        service.setProductStock(scId, scProductId, isStock);
    }
}
