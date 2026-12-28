package com.finflow.common.health;

import java.time.Instant;

/**
 * Response DTO returned by {@code GET /api/v1/health}.
 */
public record HealthResponse(
        String status,
        String service,
        String version,
        String environment,
        Instant timestamp
) {
}
