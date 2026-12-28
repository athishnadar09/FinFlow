package com.finflow;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
class FinFlowApplicationTests {

    @Test
    void contextLoads() {
        // Verifies Spring Boot auto-configuration, component scanning, and AppProperties binding succeed.
    }
}
