package com.finflow.common.error;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.List;

/**
 * Standardized JSON error payload returned by {@link GlobalExceptionHandler}.
 * Never exposes stack traces, SQL messages, or internal class names.
 */
@JsonInclude(JsonInclude.Include.NON_EMPTY)
public record ApiErrorResponse(
        Instant timestamp,
        int status,
        String errorCode,
        String message,
        String path,
        String traceId,
        List<FieldErrorDetail> fieldErrors
) {
    /**
     * Represents a single field-level validation failure.
     */
    public record FieldErrorDetail(String field, String message) {
    }
}
