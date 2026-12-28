package com.finflow.common.health;

import com.finflow.common.config.AppProperties;
import java.time.Clock;
import java.time.Instant;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Lightweight liveness endpoint to verify Milestone 1 wiring before Actuator is added in Milestone 8.
 */
@RestController
@RequestMapping("/api/v1/health")
public class HealthController {

    private final AppProperties appProperties;
    private final Clock clock;

    public HealthController(AppProperties appProperties, Clock clock) {
        this.appProperties = appProperties;
        this.clock = clock;
    }

    @GetMapping
    public ResponseEntity<HealthResponse> checkHealth() {
        HealthResponse response = new HealthResponse(
                "UP",
                appProperties.name(),
                appProperties.version(),
                appProperties.environment(),
                Instant.now(clock)
        );
        return ResponseEntity.ok(response);
    }
}
