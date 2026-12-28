package com.finflow;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * Entry point for the FinFlow modular monolith application.
 *
 * <ul>
 *   <li>{@code @SpringBootApplication} enables component scanning, auto-configuration, and Java config.</li>
 *   <li>{@code @ConfigurationPropertiesScan} automatically discovers type-safe {@code @ConfigurationProperties}
 *       records/classes such as {@code AppProperties}.</li>
 * </ul>
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class FinFlowApplication {

    public static void main(String[] args) {
        SpringApplication.run(FinFlowApplication.class, args);
    }
}
