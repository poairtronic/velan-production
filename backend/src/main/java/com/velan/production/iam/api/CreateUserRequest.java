package com.velan.production.iam.api;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

public record CreateUserRequest(
        @NotBlank(message = "Name is required")
        @Size(max = 150, message = "Name must not exceed 150 characters")
        String name,
        @NotBlank(message = "Employee ID is required")
        @Size(max = 64, message = "Employee ID must not exceed 64 characters")
        String employeeId,
        @NotNull(message = "Department ID is required")
        UUID departmentId,
        @Size(max = 32, message = "Phone must not exceed 32 characters")
        String phone,
        @Email(message = "Email must be valid")
        @Size(max = 255, message = "Email must not exceed 255 characters")
        String email,
        @NotBlank(message = "Login is required")
        @Pattern(
                regexp = "^[A-Za-z0-9._-]{3,64}$",
                message = "Login must be 3-64 characters of letters, digits, '.', '_', or '-'")
        String login,
        @NotBlank(message = "Role is required")
        String role,
        List<UUID> sectionIds) {
}
