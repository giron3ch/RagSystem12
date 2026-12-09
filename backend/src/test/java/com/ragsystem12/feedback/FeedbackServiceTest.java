package com.ragsystem12.feedback;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragsystem12.auth.Actor;
import com.ragsystem12.common.ApiException;
import com.ragsystem12.common.AuditService;
import com.ragsystem12.common.Db;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FeedbackServiceTest {
    private Db db;
    private FeedbackService feedback;
    private Actor alice;
    private Actor bob;
    private Actor librarian;
    private Actor otherAdmin;
    private Actor superAdmin;
    private long library;
    private long otherBase;
    private long document;
    private long otherDocument;
    private long publishedVersion;
    private long conversation;
    private long question;
    private long answer;

    @BeforeEach
    void setUp() {
        var source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V1__schema.sql")).execute(source);
        db = new Db(new JdbcTemplate(source));
        feedback = new FeedbackService(db, new AuditService(db), new ObjectMapper());
        alice = user("alice", "USER");
        bob = user("bob", "USER");
        librarian = user("librarian", "ADMIN");
        otherAdmin = user("other_admin", "ADMIN");
        superAdmin = user("root_admin", "SUPER_ADMIN");
        library = db.insert("INSERT INTO knowledge_base(name,owner_id) VALUES ('图书馆',?)", librarian.id());
        otherBase = db.insert("INSERT INTO knowledge_base(name,owner_id) VALUES ('校园服务',?)", otherAdmin.id());
        document = document(library, librarian, "借阅规定");
        otherDocument = document(otherBase, otherAdmin, "校园服务指南");
        publishedVersion = version(document, librarian, 1, "PUBLISHED");
        db.update("UPDATE document SET current_version_id = ? WHERE id = ?", publishedVersion, document);
        conversation = db.insert("INSERT INTO conversation(user_id,title) VALUES (?,'借阅咨询')", alice.id());
        question = db.insert("INSERT INTO chat_message(conversation_id,role,content,status,request_id) VALUES (?,'USER','图书可以借多久？','SUCCESS','first-question')", conversation);
        answer = db.insert("INSERT INTO chat_message(conversation_id,role,content,status,request_id) VALUES (?,'ASSISTANT','图书借阅期限为三十天。[1]','SUCCESS','first-question')", conversation);
        cite(answer, document, publishedVersion, 1);
    }

    @Test
    void submissionMustReferToOwnedAssistantMessageInActiveConversation() {
        assertThatThrownBy(() -> feedback.submit(bob, answer, "内容错误", "期限不正确"))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> feedback.submit(alice, question, "内容错误", "不能反馈提问"))
                .isInstanceOf(ApiException.class);

        var submitted = submit();
        assertThat(submitted.get("userId")).isEqualTo(alice.id());
        assertThat(submitted.get("messageId")).isEqualTo(answer);
        assertThat(submitted.get("documentId")).isEqualTo(document);
        assertThat(submitted.get("status")).isEqualTo("PENDING");
        assertThat(events(submitted)).extracting(item -> item.get("action")).containsExactly("PENDING");

        db.update("UPDATE conversation SET deleted=TRUE WHERE id=?", conversation);
        assertThatThrownBy(() -> feedback.submit(alice, answer, "内容错误", "已删除会话"))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void userOwnershipAndAdministratorKnowledgeMembershipLimitVisibility() {
        long id = id(submit());

        assertThat(feedback.list(alice)).extracting(item -> item.get("id")).containsExactly(id);
        assertThat(feedback.list(bob)).isEmpty();
        assertThatThrownBy(() -> feedback.detail(id, bob)).isInstanceOf(ApiException.class);
        assertThat(feedback.list(librarian)).hasSize(1);
        assertThat(feedback.list(otherAdmin)).isEmpty();
        assertThatThrownBy(() -> feedback.detail(id, otherAdmin)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> feedback.advance(id, otherAdmin, "ACCEPTED", "受理", null, null))
                .isInstanceOf(ApiException.class);
        assertThat(feedback.list(superAdmin)).hasSize(1);

        db.update("INSERT INTO knowledge_member(knowledge_base_id,user_id) VALUES (?,?)", library, otherAdmin.id());
        assertThat(feedback.detail(id, otherAdmin).get("id")).isEqualTo(id);
        assertThat(feedback.advance(id, otherAdmin, "ACCEPTED", "受理", null, null).get("assignedTo"))
                .isEqualTo(otherAdmin.id());
    }

    @Test
    void multiBaseCitationsCannotLeakIntoAnUnrelatedAdministratorsDetail() {
        long secondVersion = version(otherDocument, otherAdmin, 1, "PUBLISHED");
        cite(answer, otherDocument, secondVersion, 2);
        long id = id(submit());

        assertThat(feedback.list(librarian)).isEmpty();
        assertThat(feedback.list(otherAdmin)).isEmpty();
        assertThatThrownBy(() -> feedback.detail(id, librarian)).isInstanceOf(ApiException.class);
        assertThat(((List<?>) feedback.detail(id, superAdmin).get("citations"))).hasSize(2);

        db.update("INSERT INTO knowledge_member(knowledge_base_id,user_id) VALUES (?,?)", otherBase, librarian.id());
        assertThat(feedback.detail(id, librarian).get("id")).isEqualTo(id);
    }

    @Test
    void uncitedFeedbackUsesTheAnswersSelectedKnowledgeBases() {
        long uncited = db.insert("""
                INSERT INTO chat_message(conversation_id,role,content,status,knowledge_base_ids)
                VALUES (?,'ASSISTANT','缺少依据','INSUFFICIENT',?)
                """, conversation, "[" + library + "," + otherBase + "]");
        long id = id(feedback.submit(alice, uncited, "知识缺失", "请补充借阅说明"));

        assertThat(feedback.detail(id, alice).get("status")).isEqualTo("PENDING");
        assertThat(feedback.list(librarian)).isEmpty();
        assertThatThrownBy(() -> feedback.detail(id, otherAdmin)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> feedback.advance(id, librarian, "ACCEPTED", "", null, null))
                .isInstanceOf(ApiException.class);
        assertThat(feedback.detail(id, superAdmin).get("status")).isEqualTo("PENDING");

        db.update("INSERT INTO knowledge_member(knowledge_base_id,user_id) VALUES (?,?)", otherBase, librarian.id());
        assertThat(feedback.list(librarian)).extracting(item -> item.get("id")).containsExactly(id);
        assertThat(feedback.advance(id, librarian, "ACCEPTED", "", null, null).get("assignedTo")).isEqualTo(librarian.id());

        // Older records without a recorded scope remain reviewable by the system-wide administrator.
        db.update("UPDATE chat_message SET knowledge_base_ids='[]' WHERE id=?", uncited);
        assertThat(feedback.list(librarian)).isEmpty();
        assertThat(feedback.advance(id, superAdmin, "PROCESSING", "", null, null).get("status")).isEqualTo("PROCESSING");
    }

    @Test
    void workflowRejectsSkippedTransitionsAndKeepsOrderedProcessingHistory() {
        long id = id(submit());
        assertThatThrownBy(() -> feedback.advance(id, librarian, "COMPLETED", "不能跳步", null, null))
                .isInstanceOf(ApiException.class).hasMessageContaining("状态");
        assertThatThrownBy(() -> feedback.advance(id, alice, "ACCEPTED", "普通用户不能处理", null, null))
                .isInstanceOf(ApiException.class);

        feedback.advance(id, librarian, "ACCEPTED", "审核通过", null, null);
        assertThatThrownBy(() -> feedback.advance(id, librarian, "VERIFYING", "不能跳步", null, null))
                .isInstanceOf(ApiException.class);
        feedback.advance(id, librarian, "PROCESSING", "调整检索范围", null, null);
        assertThatThrownBy(() -> feedback.advance(id, librarian, "VERIFYING", "", null, null))
                .isInstanceOf(ApiException.class).hasMessageContaining("说明");
        feedback.advance(id, librarian, "VERIFYING", "已使用原问题复测", null, null);
        var completed = feedback.advance(id, librarian, "COMPLETED", "检索参数调整后原问题回答正确", null, null);

        assertThat(completed.get("status")).isEqualTo("COMPLETED");
        assertThat(events(completed)).extracting(item -> item.get("action"))
                .containsExactly("PENDING", "ACCEPTED", "PROCESSING", "VERIFYING", "COMPLETED");
        assertThat(db.count("SELECT COUNT(*) FROM operation_log WHERE target=?", "feedback/" + id)).isEqualTo(4);
        assertThatThrownBy(() -> feedback.advance(id, librarian, "PROCESSING", "已结束", null, null))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void correctionCannotCompleteUntilItsTargetVersionIsActuallyPublished() {
        long revision = version(document, librarian, 2, "READY");
        long id = id(submit());
        feedback.advance(id, librarian, "ACCEPTED", "核实错误", null, null);
        feedback.advance(id, librarian, "PROCESSING", "建立修订版本", document, revision);
        feedback.advance(id, librarian, "VERIFYING", "检查修订内容", null, null);

        assertThatThrownBy(() -> feedback.advance(id, librarian, "COMPLETED", "准备完成", null, null))
                .isInstanceOf(ApiException.class).hasMessageContaining("发布修订版本");
        assertThat(feedback.detail(id, alice).get("status")).isEqualTo("VERIFYING");
        assertThat(events(feedback.detail(id, alice))).hasSize(4);

        // A status label by itself is insufficient: the document must point to this version.
        db.update("UPDATE document_version SET status='PUBLISHED' WHERE id=?", revision);
        assertThatThrownBy(() -> feedback.advance(id, librarian, "COMPLETED", "版本尚未切换", null, null))
                .isInstanceOf(ApiException.class);
        db.update("UPDATE document_version SET status='ARCHIVED' WHERE id=?", publishedVersion);
        db.update("UPDATE document SET current_version_id=? WHERE id=?", revision, document);
        var completed = feedback.advance(id, librarian, "COMPLETED", "已发布并通过原问题验证", null, null);

        assertThat(completed.get("status")).isEqualTo("COMPLETED");
        assertThat(completed.get("targetVersionId")).isEqualTo(revision);
        assertThat(events(completed)).hasSize(5);
    }

    @Test
    void administratorCannotAttachForeignDocumentsOrMismatchedVersions() {
        long foreignVersion = version(otherDocument, otherAdmin, 1, "READY");
        long id = id(submit());
        feedback.advance(id, librarian, "ACCEPTED", "审核通过", null, null);

        assertThatThrownBy(() -> feedback.advance(id, librarian, "PROCESSING", "越权关联", otherDocument, foreignVersion))
                .isInstanceOf(ApiException.class).hasMessageContaining("无权");
        assertThatThrownBy(() -> feedback.advance(id, superAdmin, "PROCESSING", "版本不匹配", document, foreignVersion))
                .isInstanceOf(ApiException.class).hasMessageContaining("不一致");
        assertThat(feedback.detail(id, alice).get("status")).isEqualTo("ACCEPTED");
        assertThat(events(feedback.detail(id, alice))).hasSize(2);
    }

    @Test
    void rejectionRequiresReasonAndIsTerminal() {
        long id = id(submit());
        assertThatThrownBy(() -> feedback.advance(id, librarian, "REJECTED", " ", null, null))
                .isInstanceOf(ApiException.class).hasMessageContaining("说明");
        var rejected = feedback.advance(id, librarian, "REJECTED", "核对原文，当前回答与有效规定一致", null, null);
        assertThat(rejected.get("status")).isEqualTo("REJECTED");
        assertThat(events(rejected)).hasSize(2);
        assertThatThrownBy(() -> feedback.advance(id, librarian, "ACCEPTED", "重复审核", null, null))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void detailExposesMatchingQuestionAnswerAndOriginalEventDescription() {
        db.insert("INSERT INTO chat_message(conversation_id,role,content,status,request_id) VALUES (?,'USER','后续问题不应替换原问题','SUCCESS','second-question')", conversation);
        var item = submit();
        var detail = feedback.detail(id(item), librarian);

        assertThat(detail.get("question")).isEqualTo("图书可以借多久？");
        assertThat(detail.get("answerContent")).isEqualTo("图书借阅期限为三十天。[1]");
        assertThat(((Map<?, ?>) detail.get("answer")).get("id")).isEqualTo(answer);
        assertThat(events(detail).getFirst().get("note")).isEqualTo("最新规定已经调整，请核对期限");
        assertThat(feedback.list(librarian).getFirst().get("answerContent")).isEqualTo(detail.get("answerContent"));
    }

    private Map<String, Object> submit() {
        return feedback.submit(alice, answer, "内容错误", "最新规定已经调整，请核对期限");
    }

    private Actor user(String name, String role) {
        long id = db.insert("INSERT INTO app_user(username,password_hash,display_name,role) VALUES (?,'x',?,?)", name, name, role);
        return new Actor(id, name, name, role);
    }

    private long document(long base, Actor owner, String title) {
        return db.insert("INSERT INTO document(knowledge_base_id,title,created_by) VALUES (?,?,?)", base, title, owner.id());
    }

    private long version(long documentId, Actor owner, int number, String status) {
        return db.insert("INSERT INTO document_version(document_id,version_no,content,status,created_by) VALUES (?,?,'规定正文',?,?)", documentId, number, status, owner.id());
    }

    private void cite(long message, long documentId, long version, int label) {
        long chunk = db.insert("INSERT INTO chunk(version_id,ordinal_no,content,position_label) VALUES (?,1,'规定正文','第1段')", version);
        db.insert("INSERT INTO citation(message_id,chunk_id,document_id,version_id,label,title,version_no,position_label,content,score) VALUES (?,?,?,?,?,'规定',1,'第1段','规定正文',0.02)",
                message, chunk, documentId, version, label);
    }

    private long id(Map<String, Object> item) {
        return ((Number) item.get("id")).longValue();
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> events(Map<String, Object> item) {
        return (List<Map<String, Object>>) item.get("events");
    }
}
