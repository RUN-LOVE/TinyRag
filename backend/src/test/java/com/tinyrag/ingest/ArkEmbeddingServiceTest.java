package com.tinyrag.ingest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import com.tinyrag.ingest.DocumentParser.SourceChunk;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.*;

class ArkEmbeddingServiceTest {
    private static final String PATH = "/api/v3/embeddings/multimodal";
    private final ObjectMapper json = new ObjectMapper();
    private final List<JsonNode> requests = new CopyOnWriteArrayList<>();
    private HttpServer server;
    private DocumentVectorizer vectorizer;
    private volatile int httpStatus = 200;
    private volatile String reply;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(PATH, exchange -> {
            try (exchange) {
                requests.add(json.readTree(exchange.getRequestBody()));
                float[] vector = new float[1024];
                vector[0] = requests.size();
                var data = json.createObjectNode();
                data.putObject("data").putPOJO("embedding", vector);
                byte[] bytes = reply == null ? json.writeValueAsBytes(data)
                        : reply.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(httpStatus, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        var service = new ArkEmbeddingService(RestClient.builder(), "test-only",
                "http://127.0.0.1:" + server.getAddress().getPort(), PATH, "doubao-embedding-vision-251215", 1024);
        vectorizer = new DocumentVectorizer(service, 16, 1024);
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void oneVectorPerChunkAndSeparateQueryInstruction() {
        var document = vectorizer.vectorizeChunks(List.of(
                new SourceChunk("缓存策略", "第 1 页"), new SourceChunk("归档期限", "第 2 页")));
        var query = vectorizer.vectorizeQuery("归档多久？");
        assertEquals("ark:doubao-embedding-vision-251215", document.modelId());
        assertEquals(document.modelId(), query.modelId());
        assertEquals(3, requests.size());
        assertTrue(document.chunks().getFirst().vector().startsWith("[1.0,"));
        assertTrue(document.chunks().getLast().vector().startsWith("[2.0,"));
        assertEquals("第 2 页", document.chunks().getLast().location());
        assertEquals(List.of("缓存策略", "归档期限", "归档多久？"),
                requests.stream().map(body -> body.at("/input/0/text").asText()).toList());
        for (JsonNode body : requests) {
            assertEquals(1, body.path("input").size());
            assertEquals("text", body.at("/input/0/type").asText());
            assertEquals("float", body.path("encoding_format").asText());
            assertEquals(1024, body.path("dimensions").asInt());
        }
        assertEquals(requests.getFirst().get("instructions"), requests.get(1).get("instructions"));
        assertNotEquals(requests.getFirst().get("instructions"), requests.getLast().get("instructions"));
    }

    @Test
    void notOpenIsSafeAndNotRetried() {
        httpStatus = 404;
        reply = "{\"error\":{\"code\":\"ModelNotOpen\",\"message\":\"sensitive upstream data\"}}";
        var error = assertThrows(InvalidEmbeddingException.class, () -> vectorizer.vectorizeQuery("查询"));
        assertTrue(error.getMessage().contains("开通"));
        assertFalse(error.getMessage().contains("sensitive"));
        assertFalse(IngestConsumer.isRetryable(error));
    }

    @Test
    void rejectsMalformedResponsesAndRetriesOutages() {
        reply = "{\"data\":{\"embedding\":[0.2]}}";
        assertThrows(InvalidEmbeddingException.class, () -> vectorizer.vectorizeQuery("查询"));
        httpStatus = 503;
        var outage = assertThrows(RestClientResponseException.class, () -> vectorizer.vectorizeQuery("查询"));
        assertTrue(IngestConsumer.isRetryable(outage));
    }
}
