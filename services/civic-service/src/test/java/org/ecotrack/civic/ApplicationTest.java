package org.ecotrack.civic;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import static org.junit.jupiter.api.Assertions.*;

@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ApplicationTest {
    @Value("${local.server.port}") int port;
    @Value("${local.management.port}") int management;

    private HttpResponse<String> get(int target, String path) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + target + path)).build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void healthIsIsolated() throws Exception {
        assertEquals(404, get(port, "/actuator/health").statusCode());
        assertEquals(404, get(management, "/actuator/env").statusCode());
        assertTrue(get(management, "/actuator/health").body().contains("UP"));
    }

  @Test
  void anonymousMediaReadIsDenied() throws Exception {
    var response=get(port, "/api/v1/civic/complaints/00000000-0000-0000-0000-000000000001/evidence/00000000-0000-0000-0000-000000000001");
    assertTrue(response.statusCode()==401 || response.statusCode()==403, "status="+response.statusCode());
  }
}
