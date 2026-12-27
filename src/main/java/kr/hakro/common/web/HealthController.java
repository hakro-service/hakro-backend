package kr.hakro.common.web;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class HealthController {

    private final String buildSha;

    HealthController(@Value("${hakro.build-sha}") String buildSha) {
        this.buildSha = buildSha;
    }

    @GetMapping("/health")
    HealthResponse health() {
        return new HealthResponse("UP", buildSha);
    }

    record HealthResponse(String status, String buildSha) {}
}
