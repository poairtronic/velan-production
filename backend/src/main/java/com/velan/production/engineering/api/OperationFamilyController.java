package com.velan.production.engineering.api;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/operation-families")
public class OperationFamilyController {

    private final JdbcTemplate jdbc;

    public OperationFamilyController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record OperationFamilyResponse(UUID id, String code, String name, boolean active) {}

    public record OperationFamilyCreateRequest(
            @NotBlank @Size(max = 64) String code,
            @NotBlank @Size(max = 150) String name) {}

    public record OperationFamilyUpdateRequest(@NotBlank @Size(max = 150) String name) {}

    @GetMapping
    @PreAuthorize("@permissions.has('MASTER_DATA_VIEW')")
    public List<OperationFamilyResponse> list(
            @RequestParam(required = false) Boolean active,
            @RequestParam(required = false) String q) {
        StringBuilder sql = new StringBuilder(
                "SELECT id, code, name, active FROM operation_families WHERE 1=1");
        if (active != null) {
            sql.append(" AND active = ").append(active);
        }
        if (q != null && !q.isBlank()) {
            String like = "%" + q.trim().toLowerCase().replace("'", "''") + "%";
            sql.append(" AND (LOWER(code) LIKE '").append(like).append("' OR LOWER(name) LIKE '")
                    .append(like).append("')");
        }
        sql.append(" ORDER BY name ASC");
        return jdbc.query(sql.toString(), (rs, rowNum) -> new OperationFamilyResponse(
                UUID.fromString(rs.getString("id")),
                rs.getString("code"),
                rs.getString("name"),
                rs.getBoolean("active")));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@permissions.has('MASTER_DATA_MANAGE')")
    public OperationFamilyResponse create(@Valid @RequestBody OperationFamilyCreateRequest req) {
        String code = req.code().trim();
        String name = req.name().trim();
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM operation_families WHERE LOWER(code) = LOWER(?)",
                Integer.class, code);
        if (count != null && count > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Operation family code already exists: " + code);
        }
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO operation_families (id, code, name, active, created_at, updated_at) VALUES (?, ?, ?, TRUE, NOW(), NOW())",
                id, code, name);
        return new OperationFamilyResponse(id, code, name, true);
    }

    @PutMapping("/{id}")
    @PreAuthorize("@permissions.has('MASTER_DATA_MANAGE')")
    public OperationFamilyResponse update(
            @PathVariable UUID id,
            @Valid @RequestBody OperationFamilyUpdateRequest req) {
        int updated = jdbc.update(
                "UPDATE operation_families SET name = ?, updated_at = NOW() WHERE id = ?",
                req.name().trim(), id);
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Operation family not found");
        }
        return jdbc.queryForObject(
                "SELECT id, code, name, active FROM operation_families WHERE id = ?",
                (rs, rowNum) -> new OperationFamilyResponse(
                        UUID.fromString(rs.getString("id")),
                        rs.getString("code"),
                        rs.getString("name"),
                        rs.getBoolean("active")),
                id);
    }

    @PatchMapping("/{id}/status")
    @PreAuthorize("@permissions.has('MASTER_DATA_MANAGE')")
    public OperationFamilyResponse updateStatus(
            @PathVariable UUID id,
            @Valid @RequestBody MasterDataStatusRequest req) {
        boolean active = Boolean.TRUE.equals(req.active());
        int updated = jdbc.update(
                "UPDATE operation_families SET active = ?, updated_at = NOW() WHERE id = ?",
                active, id);
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Operation family not found");
        }
        return jdbc.queryForObject(
                "SELECT id, code, name, active FROM operation_families WHERE id = ?",
                (rs, rowNum) -> new OperationFamilyResponse(
                        UUID.fromString(rs.getString("id")),
                        rs.getString("code"),
                        rs.getString("name"),
                        rs.getBoolean("active")),
                id);
    }
}
