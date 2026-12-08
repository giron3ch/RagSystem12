package com.ragsystem12.rag;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragsystem12.settings.ModelSettingsService;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Component
public class OpenAiCompatibleClient implements ModelClient {
    private final ModelSettingsService settings;
    private final ObjectMapper mapper;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(8))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    public OpenAiCompatibleClient(ModelSettingsService settings, ObjectMapper mapper) {
        this.settings = settings;
        this.mapper = mapper;
    }

    @Override
    public boolean chatConfigured() {
        return Boolean.TRUE.equals(settings.current().get("chatConfigured"));
    }

    @Override
    public boolean embeddingConfigured() {
        return Boolean.TRUE.equals(settings.current().get("embeddingConfigured"));
    }

    @Override
    public String embeddingModel() {
        return String.valueOf(settings.current().get("embeddingModel"));
    }

    @Override
    public int embeddingDimensions() {
        return Integer.parseInt(settings.current().get("embeddingDimensions").toString());
    }

    @Override
    public List<float[]> embed(List<String> texts, RequestCancellation cancellation) {
        if (!embeddingConfigured()) {
            throw new ModelServiceException("向量模型尚未配置");
        }
        var configuration = settings.current();
        int dimensions = Integer.parseInt(configuration.get("embeddingDimensions").toString());
        if (dimensions < 1 || dimensions > 1024) {
            throw new ModelServiceException("向量维度应为 1 至 1024");
        }
        List<float[]> vectors = new ArrayList<>();
        for (int offset = 0; offset < texts.size(); offset += 10) {
            cancellation.check();
            List<String> batch = texts.subList(offset, Math.min(texts.size(), offset + 10));
            var payload = Map.of("model", configuration.get("embeddingModel"), "input", batch,
                    "dimensions", dimensions, "encoding_format", "float");
            JsonNode result = post(configuration.get("embeddingBaseUrl").toString(), "/embeddings",
                    settings.embeddingKey(), payload, cancellation);
            JsonNode data = result.path("data");
            if (!data.isArray() || data.size() != batch.size()) {
                throw new ModelServiceException("向量服务返回的片段数量不匹配");
            }
            float[][] ordered = new float[batch.size()][];
            for (JsonNode item : data) {
                int index = item.path("index").asInt(-1);
                JsonNode embedding = item.path("embedding");
                if (index < 0 || index >= ordered.length || ordered[index] != null
                        || !embedding.isArray() || embedding.size() != dimensions) {
                    throw new ModelServiceException("向量服务返回了无效的维度或序号");
                }
                float[] vector = new float[dimensions];
                double norm = 0;
                for (int i = 0; i < dimensions; i++) {
                    if (!embedding.get(i).isNumber()) {
                        throw new ModelServiceException("向量服务返回了无效数值");
                    }
                    vector[i] = (float) embedding.get(i).asDouble();
                    if (!Float.isFinite(vector[i])) {
                        throw new ModelServiceException("向量服务返回了无效数值");
                    }
                    norm += (double) vector[i] * vector[i];
                }
                if (norm == 0) {
                    throw new ModelServiceException("向量服务返回了空向量");
                }
                ordered[index] = vector;
            }
            vectors.addAll(List.of(ordered));
        }
        return vectors;
    }

    @Override
    public String complete(List<ModelMessage> messages, RequestCancellation cancellation) {
        if (!chatConfigured()) {
            throw new ModelServiceException("对话模型尚未配置");
        }
        var configuration = settings.current();
        var payload = Map.of("model", configuration.get("chatModel"), "messages", messages,
                "temperature", configuration.get("temperature"), "max_tokens", configuration.get("maxTokens"),
                "stream", false);
        JsonNode result = post(configuration.get("chatBaseUrl").toString(), "/chat/completions",
                settings.chatKey(), payload, cancellation);
        String answer = result.path("choices").path(0).path("message").path("content").asText("").trim();
        if (answer.isEmpty()) {
            throw new ModelServiceException("对话模型返回了空内容");
        }
        return answer;
    }

    private JsonNode post(String baseUrl, String path, String key, Object payload,
                          RequestCancellation cancellation) {
        cancellation.check();
        try {
            URI endpoint = URI.create(baseUrl.replaceAll("/+$", "") + path);
            if (!List.of("http", "https").contains(endpoint.getScheme()) || endpoint.getHost() == null
                    || endpoint.getUserInfo() != null) {
                throw new ModelServiceException("模型服务地址格式不正确");
            }
            HttpRequest request = HttpRequest.newBuilder(endpoint)
                    .timeout(Duration.ofSeconds(45))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + key)
                    .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(payload)))
                    .build();
            var future = http.sendAsync(request, HttpResponse.BodyHandlers.ofString());
            cancellation.track(future);
            var response = future.get(48, TimeUnit.SECONDS);
            cancellation.check();
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new ModelServiceException("模型服务调用失败（HTTP " + response.statusCode() + "）");
            }
            return mapper.readTree(response.body());
        } catch (CancellationException exception) {
            throw exception;
        } catch (TimeoutException exception) {
            cancellation.cancel();
            throw new ModelServiceException("模型服务响应超时，请稍后重试");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new CancellationException("请求已中断");
        } catch (ModelServiceException exception) {
            throw exception;
        } catch (ExecutionException exception) {
            cancellation.check();
            if (exception.getCause() instanceof HttpTimeoutException) {
                throw new ModelServiceException("模型服务响应超时，请稍后重试");
            }
            throw new ModelServiceException("无法连接模型服务，请检查服务地址与网络");
        } catch (Exception exception) {
            throw new ModelServiceException("模型响应格式异常，请检查服务配置");
        }
    }
}
