package kr.hakro.common.web;

import static org.assertj.core.api.Assertions.assertThat;

import kr.hakro.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.client.RestClient;

@IntegrationTest
class HealthIntegrationTest {

    @Value("${local.server.port}")
    int port;

    RestClient client() {
        return RestClient.create("http://localhost:" + port);
    }

    @Test
    void healthReturnsUpAndBuildSha() {
        String body = client().get().uri("/api/v1/health").retrieve().body(String.class);

        assertThat(body).contains("\"status\":\"UP\"").contains("\"buildSha\":\"local\"");
    }

    @Test
    void openApiDocumentIsGenerated() {
        String body = client().get().uri("/v3/api-docs").retrieve().body(String.class);

        assertThat(body).contains("\"openapi\"").contains("/api/v1/health");
    }
}
