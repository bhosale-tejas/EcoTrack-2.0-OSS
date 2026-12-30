package org.ecotrack.ecomate;

import java.net.URI;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;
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
    @Transactional
    void vectorCandidatesMustMatchThePublishedLocaleAndRevision(@Autowired Knowledge kb) {
        var original = kb.find("PAPER", "en").orElseThrow();
        assertEquals(1, original.revision());
        var adapter = new VectorRetrieval(text -> new double[]{1}, (vector, limit) -> List.of(original.knowledgeId()), kb);
        assertEquals(original, adapter.find("PAPER", "en").orElseThrow());
        assertTrue(adapter.find("PAPER", "hi").isEmpty());
        assertTrue(adapter.find("BATTERY", "en").isEmpty());
        assertThrows(org.springframework.web.server.ResponseStatusException.class,
            () -> kb.publish(Knowledge.SOURCE, "Unsupported advice"));
        var published = kb.publish(Knowledge.SOURCE, Knowledge.editions.get(1));
        assertEquals(published, kb.find("PAPER", "en").orElseThrow().knowledgeId());
        assertTrue(adapter.find("PAPER", "en").isEmpty());
        for (var locale : Inference.languages) {
            assertTrue(kb.find("BATTERY", locale).isEmpty());
        }
    }
}
