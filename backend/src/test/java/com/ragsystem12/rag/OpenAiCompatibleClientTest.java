package com.ragsystem12.rag;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragsystem12.settings.ModelSettingsService;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OpenAiCompatibleClientTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private HttpServer server;
    private OpenAiCompatibleClient client;
    private final AtomicReference<JsonNode> received = new AtomicReference<>();

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.start();
        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("chatConfigured", true);
        config.put("embeddingConfigured", true);
        config.put("chatBaseUrl", baseUrl);
        config.put("embeddingBaseUrl", baseUrl);
        config.put("chatModel", "fixture-chat");
        config.put("embeddingModel", "fixture-embedding");
        config.put("embeddingDimensions", 3);
        config.put("temperature", 0.2);
        config.put("maxTokens", 500);
        var settings = mock(ModelSettingsService.class);
        when(settings.current()).thenReturn(config);
        when(settings.chatKey()).thenReturn("private-test-key");
        when(settings.embeddingKey()).thenReturn("private-test-key");
        client = new OpenAiCompatibleClient(settings, mapper);
    }

    @AfterEach
    void close() {
        server.stop(0);
    }

    @Test
    void sendsChatMessagesAndReturnsActualProviderContent() {
        respond("/v1/chat/completions", 200, "{\"choices\":[{\"message\":{\"content\":\"借阅期限为三十天。[1]\"}}]}");

        String answer = client.complete(List.of(new ModelMessage("user", "借阅多久？")), new RequestCancellation());

        assertThat(answer).isEqualTo("借阅期限为三十天。[1]");
        assertThat(received.get().path("model").asText()).isEqualTo("fixture-chat");
        assertThat(received.get().path("messages").path(0).path("content").asText()).isEqualTo("借阅多久？");
        assertThat(received.get().path("stream").asBoolean()).isFalse();
    }

    @Test
    void reordersEmbeddingResponseByInputIndex() {
        respond("/v1/embeddings", 200, "{\"data\":[{\"index\":1,\"embedding\":[0,1,0]},{\"index\":0,\"embedding\":[1,0,0]}]}");

        var vectors = client.embed(List.of("第一段", "第二段"), new RequestCancellation());

        assertThat(vectors).hasSize(2);
        assertThat(vectors.get(0)).containsExactly(1, 0, 0);
        assertThat(vectors.get(1)).containsExactly(0, 1, 0);
        assertThat(received.get().path("dimensions").asInt()).isEqualTo(3);
    }

    @Test
    void rejectsMalformedEmbeddingsAndNeverFabricatesVectors() {
        respond("/v1/embeddings", 200, "{\"data\":[{\"index\":0,\"embedding\":[1,0]}]}");
        assertThatThrownBy(() -> client.embed(List.of("文本"), new RequestCancellation()))
                .isInstanceOf(ModelServiceException.class).hasMessageContaining("维度");
    }

    @Test
    void errorDoesNotExposeProviderResponseOrApiKey() {
        respond("/v1/chat/completions", 401, "private-test-key provider-secret-details");
        assertThatThrownBy(() -> client.complete(List.of(new ModelMessage("user", "问题")), new RequestCancellation()))
                .isInstanceOf(ModelServiceException.class).hasMessageContaining("HTTP 401")
                .hasMessageNotContaining("private-test-key").hasMessageNotContaining("provider-secret-details");
    }

    @Test
    void cancellationStopsOnlyItsPendingHttpRequest() throws Exception {
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        server.createContext("/v1/chat/completions", exchange -> {
            started.countDown();
            try { release.await(3, TimeUnit.SECONDS); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
            exchange.close();
        });
        RequestCancellation cancellation = new RequestCancellation();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var answer = executor.submit(() -> client.complete(List.of(new ModelMessage("user", "问题")), cancellation));
            assertThat(started.await(2, TimeUnit.SECONDS)).isTrue();
            cancellation.cancel();
            assertThatThrownBy(() -> answer.get(2, TimeUnit.SECONDS)).hasCauseInstanceOf(CancellationException.class);
            new RequestCancellation().check();
        } finally {
            release.countDown();
        }
    }

    private void respond(String path, int status, String body) {
        server.createContext(path, exchange -> {
            received.set(mapper.readTree(exchange.getRequestBody()));
            byte[] response = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(status, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
    }
}
