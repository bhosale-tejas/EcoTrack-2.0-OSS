package org.ecotrack.identity;

import java.util.Map;
import org.slf4j.MDC;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class FoundationProbe {
    @GetMapping("/foundation/ping")
    Map<String, String> ping() {
        return Map.of("service", "identity-service", "correlationId", MDC.get("correlationId"));
    }
}
