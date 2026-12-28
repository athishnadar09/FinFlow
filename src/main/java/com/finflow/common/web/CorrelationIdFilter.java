package com.finflow.common.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Attaches a correlation/trace ID to every HTTP request for end-to-end log tracing and error responses.
 * Extends {@link OncePerRequestFilter} so it runs exactly once per request even on internal dispatches.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CorrelationIdFilter extends OncePerRequestFilter {

    public static final String CORRELATION_ID_HEADER = "X-Correlation-Id";
    public static final String TRACE_ID_MDC_KEY = "traceId";

    // Restrict client-supplied IDs to safe characters/length to prevent log injection.
    private static final Pattern SAFE_ID_PATTERN = Pattern.compile("^[a-zA-Z0-9._-]{1,64}$");

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String traceId = resolveTraceId(request.getHeader(CORRELATION_ID_HEADER));
        MDC.put(TRACE_ID_MDC_KEY, traceId);
        response.setHeader(CORRELATION_ID_HEADER, traceId);
        try {
            filterChain.doFilter(request, response);
        } finally {
            // Always clear MDC because servlet container threads are reused across requests.
            MDC.remove(TRACE_ID_MDC_KEY);
        }
    }

    private String resolveTraceId(String incomingHeader) {
        if (incomingHeader != null && SAFE_ID_PATTERN.matcher(incomingHeader.trim()).matches()) {
            return incomingHeader.trim();
        }
        return UUID.randomUUID().toString();
    }
}
