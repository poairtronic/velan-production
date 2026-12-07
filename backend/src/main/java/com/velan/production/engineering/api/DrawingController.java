package com.velan.production.engineering.api;

import com.velan.production.engineering.internal.application.DrawingContent;
import com.velan.production.engineering.internal.application.DrawingService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Drawings", description = "Size Card and product drawing attachment management")
public class DrawingController {

    private final DrawingService service;

    public DrawingController(DrawingService service) {
        this.service = service;
    }

    @PostMapping(value = "/size-cards/{scId}/drawings", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@permissions.has('DRAWING_UPLOAD')")
    @Operation(summary = "Upload a Size Card or product drawing")
    public DrawingResponse uploadDrawing(
            @PathVariable UUID scId,
            @RequestParam(required = false) UUID scProductId,
            @RequestParam("file") MultipartFile file) {
        return service.upload(scId, scProductId, file);
    }

    @GetMapping("/size-cards/{scId}/drawings")
    @PreAuthorize("@permissions.has('DRAWING_VIEW')")
    @Operation(summary = "List drawings for a Size Card")
    public List<DrawingResponse> listDrawings(
            @PathVariable UUID scId,
            @RequestParam(required = false) UUID scProductId,
            @RequestParam(defaultValue = "false") boolean includeSuperseded) {
        return service.list(scId, scProductId, includeSuperseded);
    }

    @PostMapping(value = "/drawings/{drawingId}/replace", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("@permissions.has('DRAWING_UPLOAD')")
    @Operation(summary = "Replace a current drawing before production starts")
    public DrawingResponse replaceDrawing(
            @PathVariable UUID drawingId,
            @RequestParam("file") MultipartFile file) {
        return service.replace(drawingId, file);
    }

    @DeleteMapping("/drawings/{drawingId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("@permissions.has('RECORD_CANCEL_DELETE')")
    @Operation(summary = "Delete a drawing version chain (Admin only)")
    public void deleteDrawing(
            @PathVariable UUID drawingId,
            @Valid @RequestBody DeleteDrawingRequest request) {
        service.delete(drawingId, request.reason());
    }

    @GetMapping("/drawings/{drawingId}/download-link")
    @PreAuthorize("@permissions.has('DRAWING_VIEW')")
    @Operation(summary = "Get a short-lived presigned download link when R2 storage is active")
    public DrawingDownloadLinkResponse getDownloadLink(@PathVariable UUID drawingId) {
        return service.getDownloadLink(drawingId);
    }

    @GetMapping("/drawings/{drawingId}/content")
    @PreAuthorize("@permissions.has('DRAWING_VIEW')")
    @Operation(summary = "Stream drawing bytes inline")
    public ResponseEntity<InputStreamResource> getContent(@PathVariable UUID drawingId) {
        DrawingContent content = service.getContent(drawingId);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(content.contentType()));
        headers.setContentDisposition(ContentDisposition.inline().filename(content.fileName()).build());
        headers.setCacheControl(CacheControl.noStore());
        headers.add("X-Content-Type-Options", "nosniff");
        if (content.sizeBytes() >= 0) {
            headers.setContentLength(content.sizeBytes());
        }
        return ResponseEntity.ok()
                .headers(headers)
                .body(new InputStreamResource(content.stream()));
    }
}
