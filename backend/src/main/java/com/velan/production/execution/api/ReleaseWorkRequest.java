package com.velan.production.execution.api;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record ReleaseWorkRequest(
        @NotNull LocalDate releaseDate,
        @NotEmpty @Valid List<ReleaseLine> lines) {

    public record ReleaseLine(
            @NotNull UUID entryId,
            @NotNull @Min(1) Integer quantity) {}
}
