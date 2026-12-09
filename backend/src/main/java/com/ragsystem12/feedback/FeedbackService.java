package com.ragsystem12.feedback;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.ragsystem12.auth.Actor;
import com.ragsystem12.common.ApiException;
import com.ragsystem12.common.AuditService;
import com.ragsystem12.common.Db;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class FeedbackService {
    private final Db db;
    private final AuditService audit;
    private final ObjectReader scopes;
    private static final String UNCITED_SCOPE = """
            CASE WHEN NOT EXISTS (SELECT 1 FROM citation c WHERE c.message_id=f.message_id)
                 THEN m.knowledge_base_ids END AS uncited_scope
            """;
    private static final Map<String, Set<String>> TRANSITIONS = Map.of(
            "PENDING", Set.of("ACCEPTED", "REJECTED"),
            "ACCEPTED", Set.of("PROCESSING"),
            "PROCESSING", Set.of("VERIFYING"),
            "VERIFYING", Set.of("PROCESSING", "COMPLETED"));

    public FeedbackService(Db db, AuditService audit, ObjectMapper json) {
        this.db = db;
        this.audit = audit;
        this.scopes = json.readerForListOf(Long.class);
    }

    public List<Map<String, Object>> list(Actor actor) {
        var items = db.list("SELECT f.*,u.display_name,d.title AS document_title,m.content AS answer_content," + UNCITED_SCOPE + """
                FROM feedback f JOIN app_user u ON u.id=f.user_id
                JOIN chat_message m ON m.id=f.message_id LEFT JOIN document d ON d.id=f.document_id
                WHERE
                """ + visibility(actor) + " ORDER BY f.id DESC");
        filterUncited(items, actor);
        return items;
    }

    public Map<String, Object> detail(long id, Actor actor) {
        var item = findVisible(id, actor, false);
        return withDetails(item);
    }

    private Map<String, Object> withDetails(Map<String, Object> item) {
        item.put("events", db.list("""
                SELECT e.*,u.display_name FROM feedback_event e JOIN app_user u ON u.id=e.actor_id
                WHERE e.feedback_id=? ORDER BY e.id
                """, item.get("id")));
        var answer = db.one("SELECT id,conversation_id,content,status,request_id FROM chat_message WHERE id=?", item.get("messageId"));
        item.put("answer", answer);
        item.put("answerContent", answer.get("content"));
        item.put("question", db.optional("SELECT content FROM chat_message WHERE conversation_id=? AND role='USER' AND id<? ORDER BY id DESC LIMIT 1",
                answer.get("conversationId"), answer.get("id")).map(row -> row.get("content")).orElse(""));
        item.put("citations", db.list("SELECT * FROM citation WHERE message_id=?", item.get("messageId")));
        return item;
    }

    @Transactional
    public Map<String, Object> submit(Actor actor, long messageId, String category, String description) {
        db.one("""
                SELECT m.id FROM chat_message m JOIN conversation c ON c.id=m.conversation_id
                WHERE m.id=? AND c.user_id=? AND c.deleted=FALSE AND m.role='ASSISTANT'
                """, messageId, actor.id());
        Object documentId = db.optional("SELECT document_id FROM citation WHERE message_id=? ORDER BY label LIMIT 1", messageId)
                .map(row -> row.get("documentId")).orElse(null);
        long id = db.insert("INSERT INTO feedback(user_id,message_id,category,description,document_id) VALUES (?,?,?,?,?)",
                actor.id(), messageId, category, description, documentId);
        db.insert("INSERT INTO feedback_event(feedback_id,actor_id,action,note) VALUES (?,?,'PENDING',?)",
                id, actor.id(), description);
        // Submission is a personal action even when the author also manages other knowledge bases.
        return withDetails(db.one("SELECT * FROM feedback WHERE id=? AND user_id=?", id, actor.id()));
    }

    @Transactional
    public Map<String, Object> advance(long id, Actor actor, String status, String note, Long documentId, Long versionId) {
        if (!actor.isAdmin()) throw ApiException.forbidden();
        var feedback = findVisible(id, actor, true);
        String previous = feedback.get("status").toString();
        if (!TRANSITIONS.getOrDefault(previous, Set.of()).contains(status)) throw ApiException.conflict("当前状态不能执行此操作");
        if (Set.of("REJECTED", "VERIFYING", "COMPLETED").contains(status) && (note == null || note.isBlank())) {
            throw ApiException.badRequest("请填写处理或验证说明");
        }
        if (documentId == null && feedback.get("documentId") instanceof Number value) documentId = value.longValue();
        if (versionId == null && feedback.get("targetVersionId") instanceof Number value) versionId = value.longValue();
        if (documentId != null) {
            var document = db.one("SELECT d.* FROM document d WHERE d.id=? AND d.status<>'DELETED'", documentId);
            requireManaged(((Number)document.get("knowledgeBaseId")).longValue(), actor);
        }
        if (versionId != null) {
            var version = db.one("SELECT document_id FROM document_version WHERE id=?", versionId);
            if (documentId == null || ((Number)version.get("documentId")).longValue() != documentId) {
                throw ApiException.badRequest("修订版本与关联文档不一致");
            }
        }
        if ("COMPLETED".equals(status) && versionId != null) {
            long published = db.count("""
                    SELECT COUNT(*) FROM document d JOIN document_version v ON v.id=d.current_version_id
                    WHERE d.id=? AND v.id=? AND v.status='PUBLISHED' AND d.status='ACTIVE'
                    """, documentId, versionId);
            if (published == 0) throw ApiException.conflict("请先发布修订版本并验证回答");
        }
        db.update("""
                UPDATE feedback SET status=?,admin_note=?,assigned_to=?,document_id=?,target_version_id=?,
                updated_at=CURRENT_TIMESTAMP WHERE id=?
                """, status, note == null ? "" : note, actor.id(), documentId, versionId, id);
        db.insert("INSERT INTO feedback_event(feedback_id,actor_id,action,note) VALUES (?,?,?,?)",
                id, actor.id(), status, note == null ? "" : note);
        audit.record(actor.id(), "FEEDBACK_" + status, "feedback/" + id, note);
        return detail(id, actor);
    }

    private Map<String, Object> findVisible(long id, Actor actor, boolean forUpdate) {
        var items = db.list("SELECT f.*," + UNCITED_SCOPE
                + "FROM feedback f JOIN chat_message m ON m.id=f.message_id WHERE f.id=? AND "
                + visibility(actor) + (forUpdate ? " FOR UPDATE" : ""), id);
        filterUncited(items, actor);
        return items.stream().findFirst().orElseThrow(() -> ApiException.notFound("记录不存在"));
    }

    private void filterUncited(List<Map<String, Object>> items, Actor actor) {
        boolean checkScopes = actor.isAdmin() && !actor.isSuperAdmin()
                && items.stream().anyMatch(item -> item.get("uncitedScope") != null);
        Set<Long> managed = checkScopes ? db.list("""
                SELECT k.id FROM knowledge_base k WHERE k.owner_id=? OR EXISTS (
                    SELECT 1 FROM knowledge_member m WHERE m.knowledge_base_id=k.id AND m.user_id=?)
                """, actor.id(), actor.id()).stream().map(row -> ((Number) row.get("id")).longValue())
                .collect(Collectors.toSet()) : Set.of();
        items.removeIf(item -> {
            Object scope = item.remove("uncitedScope");
            if (!checkScopes || scope == null) return false;
            try {
                List<Long> ids = scopes.readValue(scope.toString());
                return ids == null || ids.isEmpty() || !managed.containsAll(ids);
            } catch (JsonProcessingException invalidScope) {
                return true;
            }
        });
    }

    private String visibility(Actor actor) {
        if (actor.isSuperAdmin()) return "1=1";
        if (!actor.isAdmin()) return "f.user_id=" + actor.id();
        // Numeric IDs originate from the authenticated principal, never raw request text.
        return "(f.document_id IS NULL OR EXISTS (SELECT 1 FROM document fd JOIN knowledge_base k ON k.id=fd.knowledge_base_id "
                + "WHERE fd.id=f.document_id AND (k.owner_id=" + actor.id()
                + " OR EXISTS (SELECT 1 FROM knowledge_member km WHERE km.knowledge_base_id=k.id AND km.user_id=" + actor.id() + "))))"
                + " AND NOT EXISTS (SELECT 1 FROM citation fc JOIN document cd ON cd.id=fc.document_id "
                + "JOIN knowledge_base ck ON ck.id=cd.knowledge_base_id WHERE fc.message_id=f.message_id AND ck.owner_id<>" + actor.id()
                + " AND NOT EXISTS (SELECT 1 FROM knowledge_member cm WHERE cm.knowledge_base_id=ck.id AND cm.user_id=" + actor.id() + "))";
    }

    private void requireManaged(long baseId, Actor actor) {
        if (actor.isSuperAdmin()) return;
        long count = db.count("""
                SELECT COUNT(*) FROM knowledge_base k WHERE k.id=? AND
                (k.owner_id=? OR EXISTS (SELECT 1 FROM knowledge_member m WHERE m.knowledge_base_id=k.id AND m.user_id=?))
                """, baseId, actor.id(), actor.id());
        if (count == 0) throw ApiException.forbidden();
    }
}
