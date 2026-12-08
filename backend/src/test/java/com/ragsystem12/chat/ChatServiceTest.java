package com.ragsystem12.chat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragsystem12.auth.Actor;
import com.ragsystem12.common.ApiException;
import com.ragsystem12.common.Db;
import com.ragsystem12.knowledge.KnowledgeService;
import com.ragsystem12.rag.ModelClient;
import com.ragsystem12.rag.ModelMessage;
import com.ragsystem12.rag.ModelServiceException;
import com.ragsystem12.rag.RequestCancellation;
import com.ragsystem12.rag.SearchHit;
import com.ragsystem12.rag.SearchIndexService;
import com.ragsystem12.settings.ModelSettingsService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ChatServiceTest {
    private Db db;
    private ChatService chat;
    private ModelClient model;
    private SearchIndexService search;
    private Actor alice;
    private Actor bob;
    private long baseId;
    private long documentId;
    private long conversationId;
    private SearchHit passage;

    @BeforeEach
    void setUp() {
        var source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V1__schema.sql")).execute(source);
        db = new Db(new JdbcTemplate(source));
        long aliceId = db.insert("INSERT INTO app_user(username,password_hash,display_name,role) VALUES ('alice','x','甲','USER')");
        long bobId = db.insert("INSERT INTO app_user(username,password_hash,display_name,role) VALUES ('bob','x','乙','USER')");
        alice = new Actor(aliceId, "alice", "甲", "USER");
        bob = new Actor(bobId, "bob", "乙", "USER");
        baseId = db.insert("INSERT INTO knowledge_base(name,owner_id) VALUES ('图书馆',?)", aliceId);
        documentId = db.insert("INSERT INTO document(knowledge_base_id,title,created_by) VALUES (?,'借阅规定',?)", baseId, aliceId);
        long versionId = db.insert("INSERT INTO document_version(document_id,version_no,content,status,created_by) VALUES (?,1,'图书借阅期限为三十天。','PUBLISHED',?)", documentId, aliceId);
        long chunkId = db.insert("INSERT INTO chunk(version_id,ordinal_no,content,position_label) VALUES (?,1,'图书借阅期限为三十天。','第1段')", versionId);
        db.update("UPDATE document SET current_version_id = ? WHERE id = ?", versionId, documentId);
        passage = new SearchHit(chunkId, documentId, versionId, baseId, 1, "借阅规定", "第1段", "图书借阅期限为三十天。", 0.02);
        model = mock(ModelClient.class);
        search = mock(SearchIndexService.class);
        when(search.search(anyString(), any(), anyInt(), any())).thenReturn(List.of(passage));
        var settings = mock(ModelSettingsService.class);
        when(settings.current()).thenReturn(Map.of("topK", 5));
        chat = new ChatService(db, mock(KnowledgeService.class), search, model, settings,
                new ObjectMapper(), new DataSourceTransactionManager(source));
        conversationId = id(chat.create(alice, null));
    }

    @Test
    void unconfiguredModelReturnsRealSourceAndRetryDoesNotDuplicateMessages() {
        var request = request("request-one");
        var first = chat.ask(alice, conversationId, request);
        var retry = chat.ask(alice, conversationId, request);

        assertThat(first.get("status")).isEqualTo("SOURCE_ONLY");
        assertThat(first.get("content")).isEqualTo("图书借阅期限为三十天。 [1]");
        assertThat(retry.get("id")).isEqualTo(first.get("id"));
        assertThat(chat.messages(alice, conversationId)).hasSize(2);
        assertThat(first.get("elapsedMs")).isInstanceOf(Number.class);
        verify(model, never()).complete(any(), any());
        chat.favorite(alice, id(first), true);
        chat.favorite(alice, id(first), true);
        assertThat(chat.favorites(alice)).hasSize(1);
        chat.favorite(alice, id(first), false);
        assertThat(chat.favorites(alice)).isEmpty();
    }

    @Test
    void otherUsersCannotReadWriteCancelOrFavoriteOwnedConversation() {
        var answer = chat.ask(alice, conversationId, request("owner-question"));
        var citation = citations(answer).getFirst();

        assertThatThrownBy(() -> chat.messages(bob, conversationId)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> chat.ask(bob, conversationId, request("other-question"))).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> chat.cancel(bob, conversationId, "owner-question")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> chat.favorite(bob, id(answer), true)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> chat.citation(bob, id(citation))).isInstanceOf(ApiException.class);
        assertThat(chat.conversations(bob, "")).isEmpty();
        assertThat(chat.favorites(bob)).isEmpty();
    }

    @Test
    void citationsKeepOriginalVersionSnapshotAndCheckCurrentDocumentAvailability() {
        var answer = chat.ask(alice, conversationId, request("snapshot"));
        long citationId = id(citations(answer).getFirst());
        db.update("UPDATE chunk SET content = '已修改内容' WHERE id = ?", passage.chunkId());

        assertThat(chat.citation(alice, citationId).get("content")).isEqualTo("图书借阅期限为三十天。");
        db.update("UPDATE document SET status = 'DISABLED' WHERE id = ?", documentId);
        assertThatThrownBy(() -> chat.citation(alice, citationId)).isInstanceOf(ApiException.class);
        assertThat(citations(chat.messages(alice, conversationId).getLast())).isEmpty();
    }

    @Test
    void lackOfEvidenceSkipsModelAndPersistsInsufficientOutcome() {
        when(model.chatConfigured()).thenReturn(true);
        when(search.search(anyString(), any(), anyInt(), any())).thenReturn(List.of());

        var answer = chat.ask(alice, conversationId, request("empty-search"));

        assertThat(answer.get("status")).isEqualTo("INSUFFICIENT");
        assertThat(citations(answer)).isEmpty();
        verify(model, never()).complete(any(), any());
    }

    @Test
    void failedModelOrInvalidCitationsPersistErrorRatherThanSuccessfulAnswer() {
        when(model.chatConfigured()).thenReturn(true);
        when(model.complete(any(), any())).thenReturn("借阅期限为九十天。[9]");

        var answer = chat.ask(alice, conversationId, request("invalid-citation"));

        assertThat(answer.get("status")).isEqualTo("ERROR");
        assertThat(citations(answer)).isEmpty();
        assertThat(db.count("SELECT COUNT(*) FROM system_error WHERE request_id = 'invalid-citation'")).isEqualTo(1);
        when(model.complete(any(), any())).thenThrow(new ModelServiceException("模型服务响应超时，请稍后重试"));
        var next = chat.ask(alice, conversationId, request("timeout"));
        assertThat(next.get("status")).isEqualTo("ERROR");
        assertThat(next.get("content")).asString().contains("超时");
    }

    @Test
    void concurrentSendIsRejectedAndCancellationHasDurableTerminalState() throws Exception {
        when(model.chatConfigured()).thenReturn(true);
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(model.complete(any(), any())).thenAnswer(invocation -> {
            RequestCancellation cancellation = invocation.getArgument(1);
            started.countDown();
            release.await(3, TimeUnit.SECONDS);
            cancellation.check();
            return "借阅期限为三十天。[1]";
        });
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var pending = executor.submit(() -> chat.ask(alice, conversationId, request("cancel-this")));
            assertThat(started.await(2, TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(() -> chat.ask(alice, conversationId, request("parallel")))
                    .isInstanceOf(ApiException.class).hasMessageContaining("正在生成");
            chat.cancel(alice, conversationId, "unrelated-id");
            chat.cancel(alice, conversationId, "cancel-this");
            release.countDown();
            var answer = pending.get(2, TimeUnit.SECONDS);
            assertThat(answer.get("status")).isEqualTo("CANCELLED");
            assertThat(chat.messages(alice, conversationId)).hasSize(2);
            assertThat(chat.ask(alice, conversationId, request("cancel-this")).get("id")).isEqualTo(answer.get("id"));
        } finally {
            release.countDown();
        }
    }

    @Test
    void validGeneratedAnswerPersistsOnlyReferencesActuallyCited() {
        when(model.chatConfigured()).thenReturn(true);
        when(model.complete(any(), any())).thenReturn("图书借阅期限为三十天。[1]");

        var answer = chat.ask(alice, conversationId, request("generated"));

        assertThat(answer.get("status")).isEqualTo("SUCCESS");
        assertThat(citations(answer)).hasSize(1);
        assertThat(citations(answer).getFirst().get("versionId")).isEqualTo(passage.versionId());
        assertThatThrownBy(() -> ChatService.validateCitations("没有引用的答案", List.of(passage)))
                .isInstanceOf(ModelServiceException.class).hasMessageContaining("缺少来源");
    }

    @Test
    void multiTurnRewritesRetrievalQueryAndPassesOnlyCurrentConversationsHistory() {
        long otherConversation = id(chat.create(bob, "其他会话"));
        db.insert("INSERT INTO chat_message(conversation_id,role,content,status) VALUES (?,'USER','其他用户的私有问题','SUCCESS')", otherConversation);
        when(model.chatConfigured()).thenReturn(true);
        when(model.complete(any(), any())).thenReturn("图书借阅期限为三十天。[1]",
                "图书续借可以延长多久？", "当前资料中记录的借阅期限为三十天。[1]");
        chat.ask(alice, conversationId, request("turn-one"));

        var followup = chat.ask(alice, conversationId,
                new ChatRequests.Ask("那续借呢？", List.of(baseId), "turn-two"));

        assertThat(followup.get("status")).isEqualTo("SUCCESS");
        ArgumentCaptor<String> queries = ArgumentCaptor.forClass(String.class);
        verify(search, times(2)).search(queries.capture(), any(), anyInt(), any());
        assertThat(queries.getAllValues()).containsExactly("图书可以借多久？", "图书续借可以延长多久？");
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<ModelMessage>> requests = ArgumentCaptor.forClass(List.class);
        verify(model, times(3)).complete(requests.capture(), any());
        var generation = requests.getAllValues().getLast();
        assertThat(generation).extracting(ModelMessage::role).containsExactly("system", "user", "assistant", "user");
        assertThat(generation.get(1).content()).isEqualTo("图书可以借多久？");
        assertThat(generation.get(2).content()).isEqualTo("图书借阅期限为三十天。[1]");
        assertThat(generation.getLast().content()).contains("参考原文开始", "借阅规定", "本轮问题\n那续借呢？");
        assertThat(requests.getAllValues().stream().flatMap(List::stream).map(ModelMessage::content))
                .noneMatch(text -> text.contains("其他用户的私有问题"));
    }

    private ChatRequests.Ask request(String requestId) {
        return new ChatRequests.Ask("图书可以借多久？", List.of(baseId), requestId);
    }

    private long id(Map<String, Object> map) {
        return ((Number) map.get("id")).longValue();
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> citations(Map<String, Object> map) {
        return (List<Map<String, Object>>) map.get("citations");
    }
}
