package com.ragsystem12.feedback;

import com.ragsystem12.auth.Actor;
import com.ragsystem12.common.ApiException;
import com.ragsystem12.common.AuditService;
import com.ragsystem12.common.Db;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class FeedbackService {
    private final Db db;
    private final AuditService audit;
    private static final Map<String, Set<String>> TRANSITIONS = Map.of(
            "PENDING", Set.of("ACCEPTED", "REJECTED"),
            "ACCEPTED", Set.of("PROCESSING"),
            "PROCESSING", Set.of("VERIFYING"),
            "VERIFYING", Set.of("PROCESSING", "COMPLETED"));

    public FeedbackService(Db db, AuditService audit) { this.db = db; this.audit = audit; }

    public List<Map<String, Object>> list(Actor actor) {
        String predicate = visibility(actor);
        return db.list("""
                SELECT f.*,u.display_name,d.title AS document_title,m.content AS answer_content
                FROM feedback f JOIN app_user u ON u.id=f.user_id
                JOIN chat_message m ON m.id=f.message_id LEFT JOIN document d ON d.id=f.document_id
                WHERE
                """ + predicate + " ORDER BY f.id DESC");
    }

    public Map<String, Object> detail(long id, Actor actor) {
        var item = db.one("SELECT f.* FROM feedback f WHERE f.id=? AND " + visibility(actor), id);
        item.put("events", db.list("""
                SELECT e.*,u.display_name FROM feedback_event e JOIN app_user u ON u.id=e.actor_id
                WHERE e.feedback_id=? ORDER BY e.id
                """, id));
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
        return detail(id, actor);
    }

    @Transactional
    public Map<String, Object> advance(long id, Actor actor, String status, String note, Long documentId, Long versionId) {
        if (!actor.isAdmin()) throw ApiException.forbidden();
        var feedback = db.one("SELECT f.* FROM feedback f WHERE f.id=? AND " + visibility(actor) + " FOR UPDATE", id);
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
