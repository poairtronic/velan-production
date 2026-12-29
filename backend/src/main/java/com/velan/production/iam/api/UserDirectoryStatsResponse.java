package com.velan.production.iam.api;

public record UserDirectoryStatsResponse(
        long total,
        long active,
        long inactive,
        long locked) {
}
