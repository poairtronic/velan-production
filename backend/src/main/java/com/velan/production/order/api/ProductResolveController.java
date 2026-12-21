package com.velan.production.order.api;

import com.velan.production.order.internal.application.SizeCardProductService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/products")
public class ProductResolveController {

    private final SizeCardProductService service;

    public ProductResolveController(SizeCardProductService service) {
        this.service = service;
    }

    @GetMapping("/resolve")
    @PreAuthorize("@permissions.has('SC_MANUAL_EXCEL_INTAKE') or @permissions.has('SC_STATUS_VIEW')")
    public ProductResolveResponse resolve(@RequestParam String name) {
        return service.resolveProduct(name);
    }
}
