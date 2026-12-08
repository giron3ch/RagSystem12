package com.ragsystem12.integration;

import com.ragsystem12.auth.Actor;
import com.ragsystem12.common.ApiException;
import com.ragsystem12.common.Db;
import com.ragsystem12.knowledge.IndexTaskProcessor;
import com.ragsystem12.knowledge.KnowledgeRequests;
import com.ragsystem12.knowledge.KnowledgeService;
import com.ragsystem12.rag.SearchIndexService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** A private H2 database and a real Lucene directory exercise the complete knowledge lifecycle. */
@SpringBootTest(properties = {
        "rag.seed=false", "rag.index-poll-ms=3600000",
        "rag.ai.chat-api-key=", "rag.ai.embedding-api-key=",
        "rag.ai.chat-base-url=", "rag.ai.embedding-base-url="
})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class KnowledgeWorkflowIntegrationTest {
    private static final String DATABASE = "knowledge_" + UUID.randomUUID().toString().replace("-", "");
    private static final Path STORAGE = temporaryStorage();
    private static final AtomicInteger USER_SEQUENCE = new AtomicInteger();

    @DynamicPropertySource
    static void isolatedResources(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> "jdbc:h2:mem:" + DATABASE
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        registry.add("spring.datasource.username", () -> "sa");
        registry.add("spring.datasource.password", () -> "");
        registry.add("spring.datasource.driver-class-name", () -> "org.h2.Driver");
        registry.add("rag.data-dir", STORAGE::toString);
    }

    @Autowired
    private Db db;
    @Autowired
    private KnowledgeService knowledge;
    @Autowired
    private IndexTaskProcessor worker;
    @Autowired
    private SearchIndexService search;
    @Autowired
    private MockMvc mvc;

    private Actor owner;
    private Actor otherAdmin;
    private Actor user;
    private Actor superAdmin;
    private long baseId;

    @BeforeEach
    void createIndependentActorsAndBase() {
        owner = actor("ADMIN");
        otherAdmin = actor("ADMIN");
        user = actor("USER");
        superAdmin = actor("SUPER_ADMIN");
        baseId = number(knowledge.createBase(new KnowledgeRequests.KnowledgeBase(
                "图书馆制度" + owner.id(), "借阅知识", true), owner).get("id"));
    }

    @Test
    void serverRejectsUserWritesAndScopesAdminsToOwnedOrAssignedBases() throws Exception {
        mvc.perform(post("/api/knowledge-bases/" + baseId + "/documents/text")
                        .with(authentication(token(user)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"规则\",\"content\":\"用户不能提交知识正文\",\"tags\":[]}"))
                .andExpect(status().isForbidden());
        assertStatus(() -> knowledge.createBase(new KnowledgeRequests.KnowledgeBase("越权", "", true), user), 403);
        assertStatus(() -> createText(baseId, otherAdmin, "越权写入"), 403);
        assertStatus(() -> knowledge.updateBase(baseId,
                new KnowledgeRequests.KnowledgeBase("越权修改", "", true), otherAdmin), 403);

        db.update("INSERT INTO knowledge_member(knowledge_base_id,user_id) VALUES(?,?)", baseId, otherAdmin.id());
        assertThat(knowledge.requireManagedBase(baseId, otherAdmin).get("id")).isEqualTo(baseId);
        assertThat(createText(baseId, otherAdmin, "成员可维护知识正文").get("taskId")).isNotNull();
        assertThat(knowledge.requireManagedBase(baseId, superAdmin).get("id")).isEqualTo(baseId);
        processAllPending();

        knowledge.updateBase(baseId, new KnowledgeRequests.KnowledgeBase("暂停开放", "", false), owner);
        assertStatus(() -> knowledge.requireReadableBase(baseId, user), 403);
        assertThat(knowledge.requireReadableBase(baseId, owner).get("enabled")).isEqualTo(false);
    }

    @Test
    void draftsStayPrivateAndCannotBePublishedBeforeIndexing() throws Exception {
        Map<String, Object> created = createText(baseId, owner, "借阅期限为三十天，最多借阅十本图书。");
        long documentId = number(created.get("id"));
        long versionId = number(created.get("versionId"));

        assertStatus(() -> knowledge.document(documentId, user), 403);
        assertStatus(() -> knowledge.version(versionId, user), 403);
        assertStatus(() -> knowledge.publish(versionId, owner), 409);
        assertThat(knowledge.documents(baseId, null, null, null, user)).isEmpty();
        assertThat(search.search("借阅期限", List.of(baseId), 5)).isEmpty();

        processAllPending();
        assertThat(knowledge.version(versionId, owner).get("status")).isEqualTo("READY");
        assertThat(knowledge.version(versionId, owner).get("indexMode")).isEqualTo("KEYWORD");
        assertStatus(() -> knowledge.document(documentId, user), 403);
        knowledge.publish(versionId, owner);

        assertThat(knowledge.version(versionId, user).get("content")).isEqualTo("借阅期限为三十天，最多借阅十本图书。");
        assertThat(knowledge.documents(baseId, null, null, null, user)).hasSize(1);
        assertThat(search.search("借阅期限", List.of(baseId), 5)).isNotEmpty();
        mvc.perform(get("/api/versions/" + versionId).with(authentication(token(user))))
                .andExpect(status().isOk());
    }

    @Test
    void revisionPublicationRollbackDisableAndDeletionPreserveLifecycleRules() {
        Map<String, Object> created = createText(baseId, owner, "旧版借阅期限为三十天。");
        long documentId = number(created.get("id"));
        long firstVersion = number(created.get("versionId"));
        processAllPending();
        knowledge.publish(firstVersion, owner);
        assertStatus(() -> knowledge.reindex(firstVersion, owner), 409);

        long secondVersion = number(knowledge.revise(documentId,
                new KnowledgeRequests.Revision("新版借阅期限为六十天。", "调整借阅期限"), owner).get("id"));
        assertThat(knowledge.document(documentId, user).get("currentVersionId")).isEqualTo(firstVersion);
        assertStatus(() -> knowledge.version(secondVersion, user), 403);
        processAllPending();
        knowledge.publish(secondVersion, owner);
        assertThat(knowledge.document(documentId, user).get("currentVersionId")).isEqualTo(secondVersion);
        assertThat(knowledge.version(firstVersion, owner).get("status")).isEqualTo("ARCHIVED");
        assertStatus(() -> knowledge.reindex(firstVersion, owner), 409);

        knowledge.restore(documentId, firstVersion, owner);
        assertThat(knowledge.document(documentId, user).get("currentVersionId")).isEqualTo(firstVersion);
        assertThat(knowledge.version(firstVersion, user).get("content")).isEqualTo("旧版借阅期限为三十天。");
        knowledge.disable(documentId, false, owner);
        assertStatus(() -> knowledge.document(documentId, user), 403);
        assertThat(search.search("借阅期限", List.of(baseId), 5)).isEmpty();
        knowledge.restore(documentId, firstVersion, owner);
        assertThat(knowledge.document(documentId, user).get("status")).isEqualTo("ACTIVE");
        knowledge.disable(documentId, true, owner);
        assertStatus(() -> knowledge.document(documentId, owner), 404);
        assertStatus(() -> knowledge.version(firstVersion, user), 404);
        assertThat(search.search("借阅期限", List.of(baseId), 5)).isEmpty();
        assertThat(db.count("SELECT COUNT(*) FROM document_version WHERE document_id=?", documentId)).isEqualTo(2);
    }

    @Test
    void taxonomyRejectsCyclesAndCrossBaseAssignmentsAndMigratesExistingDocuments() {
        long parent = category(baseId, "制度", null);
        long child = category(baseId, "借阅", parent);
        long target = category(baseId, "新分类", null);
        assertStatus(() -> knowledge.saveCategory(baseId, parent,
                new KnowledgeRequests.Category("制度", child, ""), owner), 400);
        assertStatus(() -> category(baseId, "借阅", parent), 409);

        long foreignBase = number(knowledge.createBase(new KnowledgeRequests.KnowledgeBase("另一个库", "", true), owner).get("id"));
        long foreignCategory = category(foreignBase, "其他", null);
        assertStatus(() -> knowledge.saveCategory(baseId, null,
                new KnowledgeRequests.Category("跨库", foreignCategory, ""), owner), 404);
        assertStatus(() -> knowledge.createText(baseId,
                new KnowledgeRequests.TextDocument("错误分类", "跨库分类不允许", foreignCategory, List.of()), owner), 404);

        long tagId = number(knowledge.saveTag(baseId, null, new KnowledgeRequests.Tag("校内"), owner).get("id"));
        long documentId = number(knowledge.createText(baseId,
                new KnowledgeRequests.TextDocument("借阅细则", "学生每次可借十册。", child, List.of("校内")), owner).get("id"));
        knowledge.saveTag(baseId, tagId, new KnowledgeRequests.Tag("学生"), owner);
        assertThat(knowledge.document(documentId, owner).get("tags")).isEqualTo(List.of("学生"));
        assertThat(knowledge.documents(baseId, null, parent, "学生", owner)).hasSize(1);
        assertStatus(() -> knowledge.deleteCategory(child, null, owner), 409);
        knowledge.deleteCategory(child, target, owner);
        assertThat(knowledge.document(documentId, owner).get("categoryId")).isEqualTo(target);
        knowledge.deleteTag(tagId, owner);
        assertThat(knowledge.document(documentId, owner).get("tags")).isEqualTo(List.of());
        processAllPending();
    }

    @Test
    void realUploadTracksFilesAcrossVersionsAndRejectsDuplicatesAndUnauthorizedDownloads() throws Exception {
        byte[] firstBytes = "借阅指南：每次最多借阅十册图书。".getBytes(StandardCharsets.UTF_8);
        Map<String, Object> created = knowledge.upload(baseId,
                new MockMultipartFile("file", "指南.txt", "text/plain", firstBytes), "借阅指南", null, List.of(), owner);
        long documentId = number(created.get("id"));
        long firstVersion = number(created.get("versionId"));
        assertStatus(() -> knowledge.upload(baseId,
                new MockMultipartFile("file", "重命名.txt", "text/plain", firstBytes), null, null, List.of(), owner), 409);
        assertStatus(() -> knowledge.originalFile(firstVersion, user), 403);
        assertThat(knowledge.version(firstVersion, owner)).doesNotContainKeys("storagePath", "contentHash");
        processAllPending();
        knowledge.publish(firstVersion, owner);
        mvc.perform(get("/api/versions/" + firstVersion + "/file").with(authentication(token(user))))
                .andExpect(status().isOk()).andExpect(content().bytes(firstBytes));

        byte[] secondBytes = "第二版指南：每次最多借阅二十册图书。".getBytes(StandardCharsets.UTF_8);
        long secondVersion = number(knowledge.uploadRevision(documentId,
                new MockMultipartFile("file", "指南第二版.txt", "text/plain", secondBytes), "增加借阅额度", owner).get("id"));
        assertThat(knowledge.version(secondVersion, owner).get("fileSize")).isEqualTo((long) secondBytes.length);
        assertThat(Files.readAllBytes(knowledge.originalFile(firstVersion, owner).path())).isEqualTo(firstBytes);
        assertStatus(() -> knowledge.uploadRevision(documentId,
                new MockMultipartFile("file", "再次上传.txt", "text/plain", firstBytes), "重复上传旧文件", owner), 409);
        processAllPending();
        knowledge.publish(secondVersion, owner);
        assertThat(knowledge.version(secondVersion, user).get("content")).isEqualTo(new String(secondBytes, StandardCharsets.UTF_8));
        assertStatus(() -> knowledge.originalFile(firstVersion, user), 403);
    }

    @Test
    void parseFailureIsPersistedAndCanBeReplacedWithoutPublishingInvalidContent() {
        Map<String, Object> created = knowledge.upload(baseId,
                new MockMultipartFile("file", "损坏.pdf", "application/pdf", "not a pdf".getBytes(StandardCharsets.UTF_8)),
                "测试失败任务", null, List.of(), owner);
        long documentId = number(created.get("id"));
        long failedVersion = number(created.get("versionId"));
        processAllPending();
        assertThat(knowledge.version(failedVersion, owner).get("status")).isEqualTo("FAILED");
        assertThat(db.one("SELECT status,error_message FROM index_task WHERE version_id=?", failedVersion).get("status")).isEqualTo("FAILED");
        assertThat(db.one("SELECT error_message FROM index_task WHERE version_id=?", failedVersion).get("errorMessage").toString()).isNotBlank();
        assertStatus(() -> knowledge.publish(failedVersion, owner), 409);
        knowledge.reindex(failedVersion, owner);
        processAllPending();
        assertThat(db.count("SELECT COUNT(*) FROM index_task WHERE version_id=? AND status='FAILED'", failedVersion)).isEqualTo(2);

        long fixedVersion = number(knowledge.uploadRevision(documentId,
                new MockMultipartFile("file", "修复.txt", "text/plain", "修复正文：图书馆周一至周日开放。".getBytes(StandardCharsets.UTF_8)),
                "替换损坏文件", owner).get("id"));
        processAllPending();
        knowledge.publish(fixedVersion, owner);
        assertThat(knowledge.document(documentId, user).get("currentVersionId")).isEqualTo(fixedVersion);
        assertThat(knowledge.version(failedVersion, owner).get("status")).isEqualTo("FAILED");
    }

    @Test
    void concurrentRevisionsGetDistinctMonotonicVersionNumbers() throws Exception {
        long documentId = number(createText(baseId, owner, "原始借阅规定").get("id"));
        processAllPending();
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> {
                start.await();
                return knowledge.revise(documentId, new KnowledgeRequests.Revision("第一位维护者修订", "并发修订一"), owner);
            });
            var second = executor.submit(() -> {
                start.await();
                return knowledge.revise(documentId, new KnowledgeRequests.Revision("第二位维护者修订", "并发修订二"), owner);
            });
            start.countDown();
            assertThat(number(first.get(15, TimeUnit.SECONDS).get("id")))
                    .isNotEqualTo(number(second.get(15, TimeUnit.SECONDS).get("id")));
        }
        assertThat(db.list("SELECT version_no FROM document_version WHERE document_id=? ORDER BY version_no", documentId)
                .stream().map(row -> ((Number) row.get("versionNo")).intValue()).toList()).containsExactly(1, 2, 3);
        processAllPending();
    }

    @Test
    void batchMetadataValidatesAllDocumentsBeforeChangingAnyOfThem() {
        long category = category(baseId, "借阅", null);
        knowledge.saveTag(baseId, null, new KnowledgeRequests.Tag("常用"), owner);
        long first = number(createText(baseId, owner, "本库正文").get("id"));
        long foreignBase = number(knowledge.createBase(new KnowledgeRequests.KnowledgeBase("独立知识库", "", true), otherAdmin).get("id"));
        long foreignDocument = number(createText(foreignBase, otherAdmin, "其他知识库正文").get("id"));

        assertStatus(() -> knowledge.batchMetadata(baseId,
                new KnowledgeRequests.BatchMetadata(List.of(first, foreignDocument), category, List.of("常用")), owner), 404);
        assertThat(knowledge.document(first, owner).get("categoryId")).isNull();
        assertThat(knowledge.document(first, owner).get("tags")).isEqualTo(List.of());
        knowledge.batchMetadata(baseId,
                new KnowledgeRequests.BatchMetadata(List.of(first), category, List.of("常用")), owner);
        assertThat(knowledge.document(first, owner).get("categoryId")).isEqualTo(category);
        assertThat(knowledge.document(first, owner).get("tags")).isEqualTo(List.of("常用"));
        processAllPending();
    }

    @Test
    void unpublishedDraftCanBeEditedInPlaceAndOnlyPublishedAfterItsNewIndexIsReady() throws Exception {
        Map<String, Object> created = createText(baseId, owner, "初稿借阅期限为三十天。");
        long documentId = number(created.get("id"));
        long versionId = number(created.get("versionId"));
        processAllPending();
        mvc.perform(put("/api/versions/" + versionId)
                        .with(authentication(token(user)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"越权编辑\",\"changeNote\":\"越权\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(put("/api/versions/" + versionId)
                        .with(authentication(token(owner)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"修订后的借阅期限为六十天。\",\"changeNote\":\"修正初稿\"}"))
                .andExpect(status().isOk());

        assertThat(knowledge.version(versionId, owner).get("status")).isEqualTo("PROCESSING");
        assertThat(db.count("SELECT COUNT(*) FROM document_version WHERE document_id=?", documentId)).isEqualTo(1);
        assertThat(db.count("SELECT COUNT(*) FROM index_task WHERE version_id=?", versionId)).isEqualTo(2);
        assertStatus(() -> knowledge.publish(versionId, owner), 409);
        assertStatus(() -> knowledge.editDraft(versionId,
                new KnowledgeRequests.Revision("处理中不能覆盖", "重复编辑"), owner), 409);
        processAllPending();
        knowledge.publish(versionId, owner);
        assertThat(knowledge.version(versionId, user).get("content")).isEqualTo("修订后的借阅期限为六十天。");
        assertThat(search.search("借阅期限", List.of(baseId), 5))
                .isNotEmpty()
                .allSatisfy(hit -> assertThat(hit.content()).doesNotContain("三十天"));
        assertStatus(() -> knowledge.editDraft(versionId,
                new KnowledgeRequests.Revision("发布内容不能覆盖", "错误修改"), owner), 409);
    }

    @Test
    void discardedRevisionIsRetainedForAuditWhilePublishedVersionRemainsAvailable() throws Exception {
        Map<String, Object> created = createText(baseId, owner, "发布的借阅规则。");
        long documentId = number(created.get("id"));
        long firstVersion = number(created.get("versionId"));
        processAllPending();
        knowledge.publish(firstVersion, owner);
        long discarded = number(knowledge.revise(documentId,
                new KnowledgeRequests.Revision("尚未发布的拟调整内容。", "拟修订"), owner).get("id"));
        assertStatus(() -> knowledge.discardDraft(discarded, owner), 409);
        processAllPending();
        mvc.perform(delete("/api/versions/" + discarded).with(authentication(token(user))))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/api/versions/" + discarded).with(authentication(token(owner))))
                .andExpect(status().isNoContent());

        assertThat(knowledge.version(discarded, owner).get("status")).isEqualTo("DISCARDED");
        assertThat(knowledge.document(documentId, owner).get("latestVersionId")).isEqualTo(firstVersion);
        assertThat(((List<?>) knowledge.document(documentId, owner).get("versions"))).hasSize(1);
        assertThat(knowledge.documents(baseId, null, null, null, owner).getFirst().get("latestVersionId")).isEqualTo(firstVersion);
        assertThat(knowledge.document(documentId, user).get("currentVersionId")).isEqualTo(firstVersion);
        assertStatus(() -> knowledge.reindex(discarded, owner), 409);
        assertStatus(() -> knowledge.publish(discarded, owner), 409);
        assertStatus(() -> knowledge.editDraft(discarded,
                new KnowledgeRequests.Revision("不能复活的放弃修订", "复活"), owner), 409);
        assertThat(db.count("SELECT COUNT(*) FROM operation_log WHERE action='DISCARD_DOCUMENT_DRAFT' AND target=?", "version:" + discarded)).isEqualTo(1);

        Map<String, Object> next = knowledge.revise(documentId,
                new KnowledgeRequests.Revision("另一个新修订。", "重新修订"), owner);
        assertThat(((Number) next.get("versionNo")).intValue()).isEqualTo(3);
        processAllPending();
    }

    @Test
    void failedDraftCanBeCorrectedAndArchivedPublishedContentCannotBeDiscarded() {
        Map<String, Object> created = knowledge.upload(baseId,
                new MockMultipartFile("file", "错误.pdf", "application/pdf", "invalid pdf".getBytes(StandardCharsets.UTF_8)),
                "待校正文件", null, List.of(), owner);
        long documentId = number(created.get("id"));
        long firstVersion = number(created.get("versionId"));
        processAllPending();
        assertThat(knowledge.version(firstVersion, owner).get("status")).isEqualTo("FAILED");
        knowledge.editDraft(firstVersion,
                new KnowledgeRequests.Revision("人工核对后的借阅规定：最多借阅十册。", "补充可读取的正文"), owner);
        processAllPending();
        knowledge.publish(firstVersion, owner);
        long secondVersion = number(knowledge.revise(documentId,
                new KnowledgeRequests.Revision("新发布规定：最多借阅二十册。", "调整额度"), owner).get("id"));
        processAllPending();
        knowledge.publish(secondVersion, owner);
        assertThat(knowledge.version(firstVersion, owner).get("status")).isEqualTo("ARCHIVED");
        assertStatus(() -> knowledge.discardDraft(firstVersion, owner), 409);
        assertStatus(() -> knowledge.discardDraft(secondVersion, owner), 409);
        assertStatus(() -> knowledge.editDraft(firstVersion,
                new KnowledgeRequests.Revision("历史正文覆盖", "修改历史"), owner), 409);
        assertThat(knowledge.version(firstVersion, owner).get("content")).isEqualTo("人工核对后的借阅规定：最多借阅十册。");
    }

    private Actor actor(String role) {
        String name = "knowledge_test_" + USER_SEQUENCE.incrementAndGet();
        long id = db.insert("INSERT INTO app_user(username,password_hash,display_name,role) VALUES(?,?,?,?)", name, "unused", name, role);
        return new Actor(id, name, name, role);
    }

    private Map<String, Object> createText(long knowledgeBase, Actor actor, String text) {
        return knowledge.createText(knowledgeBase,
                new KnowledgeRequests.TextDocument("借阅规则", text, null, List.of()), actor);
    }

    private long category(long knowledgeBase, String name, Long parent) {
        return number(knowledge.saveCategory(knowledgeBase, null,
                new KnowledgeRequests.Category(name, parent, "分类说明"), owner).get("id"));
    }

    private void processAllPending() {
        for (int attempt = 0; attempt < 50 && db.count("SELECT COUNT(*) FROM index_task WHERE status='PENDING'") > 0; attempt++) {
            worker.processPending();
        }
        assertThat(db.count("SELECT COUNT(*) FROM index_task WHERE status IN ('PENDING','RUNNING')")).isZero();
    }

    private UsernamePasswordAuthenticationToken token(Actor actor) {
        return new UsernamePasswordAuthenticationToken(actor, null,
                List.of(new SimpleGrantedAuthority("ROLE_" + actor.role())));
    }

    private void assertStatus(Runnable operation, int expected) {
        assertThatThrownBy(operation::run).isInstanceOfSatisfying(ApiException.class,
                exception -> assertThat(exception.status()).isEqualTo(expected));
    }

    private static long number(Object value) {
        return ((Number) value).longValue();
    }

    private static Path temporaryStorage() {
        try {
            return Files.createTempDirectory("RagSystem12-knowledge-test-");
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }
}
