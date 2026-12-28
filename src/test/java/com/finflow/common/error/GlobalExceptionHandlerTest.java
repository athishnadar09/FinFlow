package com.finflow.common.error;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.finflow.common.config.TimeConfig;
import com.finflow.common.web.CorrelationIdFilter;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@WebMvcTest(controllers = GlobalExceptionHandlerTest.FailingTestController.class)
@Import({
        GlobalExceptionHandlerTest.FailingTestController.class,
        GlobalExceptionHandler.class,
        TimeConfig.class,
        CorrelationIdFilter.class
})
@ActiveProfiles("test")
class GlobalExceptionHandlerTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void returnsStructuredResponseForFinFlowException() throws Exception {
        mockMvc.perform(get("/test-errors/domain")
                        .header(CorrelationIdFilter.CORRELATION_ID_HEADER, "trace-domain-1"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.status").value(422))
                .andExpect(jsonPath("$.errorCode").value("BUSINESS_RULE_VIOLATION"))
                .andExpect(jsonPath("$.message").value("Sample business rule violated"))
                .andExpect(jsonPath("$.path").value("/test-errors/domain"))
                .andExpect(jsonPath("$.traceId").value("trace-domain-1"));
    }

    @Test
    void returnsFieldErrorsForInvalidRequestBody() throws Exception {
        mockMvc.perform(post("/test-errors/validate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("name"))
                .andExpect(jsonPath("$.fieldErrors[0].message").value("must not be blank"));
    }

    @Test
    void sanitizesUnexpectedInternalErrors() throws Exception {
        mockMvc.perform(get("/test-errors/boom")
                        .header(CorrelationIdFilter.CORRELATION_ID_HEADER, "trace-boom-9"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.traceId").value("trace-boom-9"))
                .andExpect(jsonPath("$.message").value(not(containsString("secret-db-password"))));
    }

    @Test
    void returns404JsonForUnknownEndpoint() throws Exception {
        mockMvc.perform(get("/test-errors/does-not-exist"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("RESOURCE_NOT_FOUND"));
    }

    @RestController
    @RequestMapping("/test-errors")
    static class FailingTestController {

        @GetMapping("/domain")
        void throwDomain() {
            throw new FinFlowException(ErrorCode.BUSINESS_RULE_VIOLATION, "Sample business rule violated");
        }

        @PostMapping("/validate")
        void validate(@Valid @RequestBody SampleRequest request) {
            // Valid request reaches here.
        }

        @GetMapping("/boom")
        void throwUnexpected() {
            throw new IllegalStateException("Connection failed with secret-db-password");
        }

        record SampleRequest(@NotBlank(message = "must not be blank") String name) {
        }
    }
}
