package com.finflow.common.config;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Immutable, validated binding for properties prefixed with {@code finflow.app}.
 * Using a validated record ensures the app fails fast at startup if required config is missing.
 */
@Validated
@ConfigurationProperties(prefix = "finflow.app")
public record AppProperties(
        @NotBlank String name,
        @NotBlank String version,
        @NotBlank String environment
) {
}
