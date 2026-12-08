package com.ragsystem12.settings;

import com.ragsystem12.common.ApiException;
import com.ragsystem12.common.Db;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

@Service
public class ModelSettingsService {
    private final Db db;
    private final Environment environment;
    private static final Set<String> EDITABLE = Set.of("chatBaseUrl", "chatModel", "embeddingBaseUrl",
            "embeddingModel", "embeddingDimensions", "topK", "similarityThreshold", "temperature",
            "maxTokens", "chunkSize", "chunkOverlap");

    public ModelSettingsService(Db db, Environment environment) {
        this.db = db;
        this.environment = environment;
    }

    public Map<String, Object> current() {
        Map<String, Object> settings = new LinkedHashMap<>();
        settings.put("chatBaseUrl", environment.getProperty("rag.ai.chat-base-url", ""));
        settings.put("chatModel", environment.getProperty("rag.ai.chat-model", "qwen-plus"));
        settings.put("embeddingBaseUrl", environment.getProperty("rag.ai.embedding-base-url", ""));
        settings.put("embeddingModel", environment.getProperty("rag.ai.embedding-model", "text-embedding-v4"));
        settings.put("embeddingDimensions", environment.getProperty("rag.ai.embedding-dimensions", Integer.class, 1024));
        settings.put("topK", 5);
        settings.put("similarityThreshold", 0.45);
        settings.put("temperature", 0.2);
        settings.put("maxTokens", 1200);
        settings.put("chunkSize", 650);
        settings.put("chunkOverlap", 80);
        for (var row : db.list("SELECT setting_key,setting_value FROM system_setting")) {
            String key = (String)row.get("settingKey");
            if (!EDITABLE.contains(key)) continue;
            Object value = row.get("settingValue");
            if (settings.get(key) instanceof Integer) value = Integer.parseInt(value.toString());
            if (settings.get(key) instanceof Double) value = Double.parseDouble(value.toString());
            settings.put(key, value);
        }
        settings.put("chatConfigured", !chatKey().isBlank() && !settings.get("chatBaseUrl").toString().isBlank());
        settings.put("embeddingConfigured", !embeddingKey().isBlank() && !settings.get("embeddingBaseUrl").toString().isBlank());
        return settings;
    }

    public String chatKey() { return environment.getProperty("rag.ai.chat-api-key", ""); }
    public String embeddingKey() { return environment.getProperty("rag.ai.embedding-api-key", ""); }

    @Transactional
    public Map<String, Object> update(Map<String, Object> changes) {
        var next = current();
        changes.forEach((key, value) -> {
            if (EDITABLE.contains(key) && value != null) next.put(key, value);
        });
        validateUrl(next.get("chatBaseUrl").toString());
        validateUrl(next.get("embeddingBaseUrl").toString());
        validateNumber(next, "topK", 1, 12);
        validateNumber(next, "similarityThreshold", 0, 1);
        validateNumber(next, "temperature", 0, 2);
        validateNumber(next, "maxTokens", 128, 8192);
        validateNumber(next, "chunkSize", 150, 2000);
        validateNumber(next, "chunkOverlap", 0, 300);
        if (Integer.parseInt(next.get("chunkOverlap").toString()) > Integer.parseInt(next.get("chunkSize").toString()) / 4) {
            throw ApiException.badRequest("重叠长度不能超过片段长度的四分之一");
        }
        validateNumber(next, "embeddingDimensions", 1, 1024);
        for (String key : Set.of("chatModel", "embeddingModel")) {
            if (next.get(key).toString().isBlank() || next.get(key).toString().length() > 150) {
                throw ApiException.badRequest("请填写有效的模型名称");
            }
        }
        for (String key : EDITABLE) {
            String value = next.get(key).toString();
            if (db.update("UPDATE system_setting SET setting_value=? WHERE setting_key=?", value, key) == 0) {
                db.update("INSERT INTO system_setting(setting_key,setting_value) VALUES (?,?)", key, value);
            }
        }
        return current();
    }

    private void validateNumber(Map<String, Object> settings, String key, double min, double max) {
        double value = Double.parseDouble(settings.get(key).toString());
        if (!Double.isFinite(value) || value < min || value > max) throw ApiException.badRequest(key + " 超出允许范围");
        if (!Set.of("temperature", "similarityThreshold").contains(key) && value != Math.rint(value)) {
            throw ApiException.badRequest(key + " 必须为整数");
        }
    }

    private void validateUrl(String value) {
        if (value.isBlank()) return;
        URI uri = URI.create(value);
        boolean local = Set.of("localhost", "127.0.0.1", "::1").contains(uri.getHost() == null ? "" : uri.getHost());
        if (uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
                || !("https".equals(uri.getScheme()) || (local && "http".equals(uri.getScheme())))) {
            throw ApiException.badRequest("请输入 HTTPS 模型服务地址，本机调试支持 HTTP");
        }
    }
}
