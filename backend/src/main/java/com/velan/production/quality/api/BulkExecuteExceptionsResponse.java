package com.velan.production.quality.api;

import com.velan.production.quality.api.domain.ExecutionType;
import java.util.List;

public record BulkExecuteExceptionsResponse(
        int executedCount,
        ExecutionType executionType,
        List<ExceptionExecutionResult> results) {
}
