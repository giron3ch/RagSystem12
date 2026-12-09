package com.ragsystem12.admin;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragsystem12.auth.Actor;
import com.ragsystem12.auth.CurrentUser;
import com.ragsystem12.common.ApiException;
import com.ragsystem12.common.Db;
import com.ragsystem12.feedback.FeedbackService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@RestController
public class StatisticsController {
    private final Db db;
    private final ObjectMapper json;
    private final FeedbackService feedback;
    public StatisticsController(Db db, ObjectMapper json, FeedbackService feedback) { this.db = db; this.json = json; this.feedback = feedback; }

    @GetMapping("/api/admin/stats")
    public Map<String, Object> statistics(@RequestParam(defaultValue="7") int days) {
        Actor actor = CurrentUser.requireAdmin();
        if (days < 1 || days > 90) throw ApiException.badRequest("请选择 1 至 90 天");
        LocalDate start = LocalDate.now().minusDays(days - 1L);
        Timestamp since = Timestamp.valueOf(start.atStartOfDay());
        var bases = knowledgeMetrics(actor, since);
        Set<Long> baseIds = bases.stream().map(row -> ((Number)row.get("id")).longValue()).collect(Collectors.toSet());
        var messages = db.list("SELECT status,elapsed_ms,created_at,knowledge_base_ids FROM chat_message WHERE role='ASSISTANT' AND created_at>=?",
                since);
        Map<String, Long> statuses = new HashMap<>();
        Map<String, Integer> daily = new LinkedHashMap<>();
        for (int i = 0; i < days; i++) daily.put(start.plusDays(i).toString(), 0);
        Map<Long, Integer> usage = new HashMap<>();
        List<Integer> durations = new ArrayList<>();
        for (var message : messages) {
            List<Long> scope = parseScope(message.get("knowledgeBaseIds"));
            if (!actor.isSuperAdmin() && (scope.isEmpty() || !baseIds.containsAll(scope))) continue;
            statuses.merge(message.get("status").toString(), 1L, Long::sum);
            String date = message.get("createdAt").toString().substring(0, 10);
            daily.computeIfPresent(date, (key, count) -> count + 1);
            durations.add(((Number)message.get("elapsedMs")).intValue());
            scope.forEach(id -> usage.merge(id, 1, Integer::sum));
        }
        bases.forEach(base -> base.put("total", usage.getOrDefault(((Number) base.get("id")).longValue(), 0)));
        bases.sort(Comparator.<Map<String, Object>>comparingInt(row -> (int) row.get("total")).reversed()
                .thenComparingLong(row -> ((Number) row.get("id")).longValue()));
        var tasks = feedback.list(actor);
        Map<String, Long> feedbackCounts = tasks.stream().collect(Collectors.groupingBy(row -> row.get("status").toString(), Collectors.counting()));
        durations.sort(Integer::compareTo);
        int p95 = durations.isEmpty() ? 0 : durations.get(Math.max(0, (int)Math.ceil(durations.size() * 0.95) - 1));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("totalQuestions", statuses.values().stream().mapToLong(Long::longValue).sum());
        result.put("successCount", statuses.getOrDefault("SUCCESS", 0L));
        result.put("insufficientCount", statuses.getOrDefault("INSUFFICIENT", 0L));
        result.put("errorCount", statuses.getOrDefault("ERROR", 0L));
        result.put("sourceOnlyCount", statuses.getOrDefault("SOURCE_ONLY", 0L));
        result.put("cancelledCount", statuses.getOrDefault("CANCELLED", 0L));
        result.put("userCount", db.count("SELECT COUNT(*) FROM app_user WHERE role='USER'"));
        result.put("documentCount", bases.stream().mapToLong(row -> ((Number) row.get("documentCount")).longValue()).sum());
        result.put("publishedCount", bases.stream().mapToLong(row -> ((Number) row.get("publishedCount")).longValue()).sum());
        result.put("pendingFeedback", tasks.stream().filter(row -> !Set.of("COMPLETED", "REJECTED").contains(row.get("status").toString())).count());
        result.put("trend", daily.entrySet().stream().map(entry -> Map.of("date", entry.getKey(), "total", entry.getValue())).toList());
        result.put("knowledgeUsage", bases);
        result.put("feedbackCounts", feedbackCounts.entrySet().stream().map(entry -> Map.of("status", entry.getKey(), "total", entry.getValue())).toList());
        result.put("performance", Map.of("averageMs", Math.round(durations.stream().mapToInt(Integer::intValue).average().orElse(0)), "p95Ms", p95));
        return result;
    }

    private List<Map<String, Object>> knowledgeMetrics(Actor actor, Timestamp since) {
        // Inventory describes the current database. Citation records refer to the version used at answer time.
        String sql = """
                SELECT k.id,k.name,
                   (SELECT COUNT(*) FROM document d WHERE d.knowledge_base_id=k.id AND d.status<>'DELETED') AS document_count,
                   (SELECT COUNT(*) FROM document d WHERE d.knowledge_base_id=k.id
                        AND d.status='ACTIVE' AND d.current_version_id IS NOT NULL) AS published_count,
                   (SELECT COUNT(*) FROM document d JOIN document_version v ON v.id=d.current_version_id
                        JOIN chunk c ON c.version_id=v.id WHERE d.knowledge_base_id=k.id AND k.enabled=TRUE
                        AND d.status='ACTIVE' AND v.status='PUBLISHED') AS chunk_count,
                   (SELECT COUNT(*) FROM citation c JOIN document d ON d.id=c.document_id
                        JOIN chat_message m ON m.id=c.message_id
                        WHERE d.knowledge_base_id=k.id AND m.created_at>=?) AS citation_count
                FROM knowledge_base k
                """;
        if (actor.isSuperAdmin()) return db.list(sql, since);
        return db.list(sql + """
                WHERE k.owner_id=? OR EXISTS
                    (SELECT 1 FROM knowledge_member m WHERE m.knowledge_base_id=k.id AND m.user_id=?)
                """, since, actor.id(), actor.id());
    }

    private List<Long> parseScope(Object value) {
        try { return json.readValue(value.toString(), new TypeReference<List<Long>>() {}); }
        catch (Exception error) { return List.of(); }
    }
}
