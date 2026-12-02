package com.velan.production.order.api;

import com.velan.production.order.api.domain.DynamicValuesScopeType;
import com.velan.production.order.internal.application.DynamicValuesExcelTemplate;
import com.velan.production.order.internal.application.DynamicValuesImportCommitService;
import com.velan.production.order.internal.application.DynamicValuesImportPreviewService;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/dynamic-values/import")
public class DynamicValuesImportController {

    private final DynamicValuesImportPreviewService previewService;
    private final DynamicValuesImportCommitService commitService;

    public DynamicValuesImportController(
            DynamicValuesImportPreviewService previewService,
            DynamicValuesImportCommitService commitService) {
        this.previewService = previewService;
        this.commitService = commitService;
    }

    @GetMapping("/template")
    @PreAuthorize("@permissions.has('DRAWING_UPLOAD')")
    public ResponseEntity<byte[]> downloadTemplate() {
        byte[] bytes = previewService.generateTemplate();
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(DynamicValuesExcelTemplate.XLSX_CONTENT_TYPE));
        headers.setContentDisposition(ContentDisposition.attachment()
                .filename("dynamic-values-template.xlsx")
                .build());
        return ResponseEntity.ok().headers(headers).body(bytes);
    }

    @PostMapping(value = "/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("@permissions.has('DRAWING_UPLOAD')")
    public DynamicValuesPreviewResponse preview(
            @RequestParam DynamicValuesScopeType scopeType,
            @RequestParam UUID scopeId,
            @RequestPart("file") MultipartFile file) {
        return previewService.preview(scopeType, scopeId, file);
    }

    @PostMapping("/commit")
    @PreAuthorize("@permissions.has('DRAWING_UPLOAD')")
    public DynamicValuesCommitResponse commit(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody DynamicValuesCommitRequest request) {
        return commitService.commit(request, idempotencyKey);
    }
}
