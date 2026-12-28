package com.finflow.common.health;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.finflow.common.config.AppProperties;
import com.finflow.common.config.TimeConfig;
import com.finflow.common.web.CorrelationIdFilter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(HealthController.class)
@EnableConfigurationProperties(AppProperties.class)
@Import({TimeConfig.class, CorrelationIdFilter.class})
@ActiveProfiles("test")
class HealthControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void healthEndpointReturnsUpAndGeneratesCorrelationId() throws Exception {
        mockMvc.perform(get("/api/v1/health"))
                .andExpect(status().isOk())
                .andExpect(header().exists(CorrelationIdFilter.CORRELATION_ID_HEADER))
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.environment").value("test"))
                .andExpect(jsonPath("$.service").value("FinFlow Payment Processing System"))
                .andExpect(jsonPath("$.timestamp").exists());
    }

    @Test
    void healthEndpointEchoesValidIncomingCorrelationId() throws Exception {
        mockMvc.perform(get("/api/v1/health")
                        .header(CorrelationIdFilter.CORRELATION_ID_HEADER, "req-abc-123"))
                .andExpect(status().isOk())
                .andExpect(header().string(CorrelationIdFilter.CORRELATION_ID_HEADER, "req-abc-123"));
    }

    @Test
    void healthEndpointReplacesUnsafeIncomingCorrelationId() throws Exception {
        mockMvc.perform(get("/api/v1/health")
                        .header(CorrelationIdFilter.CORRELATION_ID_HEADER, "bad\nid injection!"))
                .andExpect(status().isOk())
                .andExpect(header().exists(CorrelationIdFilter.CORRELATION_ID_HEADER))
                .andExpect(result -> {
                    String echoed = result.getResponse().getHeader(CorrelationIdFilter.CORRELATION_ID_HEADER);
                    org.assertj.core.api.Assertions.assertThat(echoed)
                            .isNotEqualTo("bad\nid injection!")
                            .matches("^[0-9a-f-]{36}$");
                });
    }
}
