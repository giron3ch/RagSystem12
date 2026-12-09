package com.ragsystem12.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragsystem12.common.Db;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.Date;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"rag.seed=false", "rag.index-poll-ms=3600000"})
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AccountSecurityIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired Db db;
    @Autowired PasswordEncoder passwords;
    String userToken;
    String adminToken;
    String superToken;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) throws IOException {
        String data = Files.createTempDirectory("rag-auth-test-").toString();
        String url = "jdbc:h2:mem:auth_" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.username", () -> "sa");
        registry.add("spring.datasource.password", () -> "");
        registry.add("rag.data-dir", () -> data);
        registry.add("rag.ai.chat-api-key", () -> "");
        registry.add("rag.ai.embedding-api-key", () -> "");
    }

    @BeforeAll
    void fixtures() throws Exception {
        account("reader", "USER");
        account("manager", "ADMIN");
        account("owner", "SUPER_ADMIN");
        userToken = login("reader", "Password@123");
        adminToken = login("manager", "Password@123");
        superToken = login("owner", "Password@123");
    }

    @Test
    void healthIsPublicAndBusinessEndpointsRequireSession() throws Exception {
        mvc.perform(get("/api/health")).andExpect(status().isOk()).andExpect(jsonPath("$.application").value("智能问答管理系统"));
        mvc.perform(get("/api/knowledge-bases")).andExpect(status().isUnauthorized());
    }

    @Test
    void clientCannotRegisterAnAdministratorOrReuseAUsername() throws Exception {
        var body = Map.of("username", "newreader", "password", "Password@123", "displayName", "新用户", "role", "SUPER_ADMIN");
        mvc.perform(body(post("/api/auth/register"), body)).andExpect(status().isOk());
        String token = login("newreader", "Password@123");
        mvc.perform(auth(get("/api/auth/me"), token)).andExpect(jsonPath("$.role").value("USER"));
        mvc.perform(body(post("/api/auth/register"), body)).andExpect(status().isConflict());
    }

    @Test
    void serverEnforcesRoleBoundariesEvenWhenCallingUrlsDirectly() throws Exception {
        mvc.perform(auth(get("/api/admin/users"), userToken)).andExpect(status().isForbidden());
        mvc.perform(auth(get("/api/admin/settings"), adminToken)).andExpect(status().isForbidden());
        mvc.perform(auth(get("/api/admin/logs"), adminToken)).andExpect(status().isForbidden());
        mvc.perform(auth(body(post("/api/admin/users"), Map.of("username", "illegaladmin", "displayName", "测试", "password", "Password@123", "role", "ADMIN")), adminToken))
                .andExpect(status().isForbidden());
        mvc.perform(auth(get("/api/admin/settings"), superToken)).andExpect(status().isOk())
                .andExpect(jsonPath("$.chatKey").doesNotExist()).andExpect(jsonPath("$.embeddingKey").doesNotExist());
    }

    @Test
    void sharedAccountDirectoryReturnsOnlyRolesVisibleToEachAdministrator() throws Exception {
        mvc.perform(auth(get("/api/admin/users").param("query", "reader"), adminToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$[?(@.username == 'reader')]").isNotEmpty());
        mvc.perform(auth(get("/api/admin/users").param("query", "manager"), adminToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty());
        mvc.perform(auth(get("/api/admin/users").param("query", "manager"), superToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$[?(@.username == 'manager' && @.role == 'ADMIN')]").isNotEmpty());
        mvc.perform(auth(get("/api/admin/users").param("query", "owner"), superToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$[?(@.username == 'owner' && @.role == 'SUPER_ADMIN')]").isNotEmpty());
    }

    @Test
    void logoutRevokesServerSideSession() throws Exception {
        String token = login("reader", "Password@123");
        mvc.perform(auth(post("/api/auth/logout"), token)).andExpect(status().isOk());
        mvc.perform(auth(get("/api/auth/me"), token)).andExpect(status().isUnauthorized());
        mvc.perform(auth(get("/api/auth/me"), userToken)).andExpect(status().isOk());
    }

    @Test
    void disablingAccountRevokesExistingTokensAndRequiresAReason() throws Exception {
        long id = account("disabled_case", "USER");
        String token = login("disabled_case", "Password@123");
        mvc.perform(auth(body(patch("/api/admin/users/" + id), Map.of("enabled", false)), adminToken))
                .andExpect(status().isBadRequest());
        mvc.perform(auth(body(patch("/api/admin/users/" + id), Map.of("enabled", false, "disabledReason", "测试停用")), adminToken))
                .andExpect(status().isOk());
        mvc.perform(auth(get("/api/auth/me"), token)).andExpect(status().isUnauthorized());
        mvc.perform(body(post("/api/auth/login"), Map.of("username", "disabled_case", "password", "Password@123")))
                .andExpect(status().isForbidden());
        mvc.perform(auth(body(patch("/api/admin/users/" + id), Map.of("enabled", true)), adminToken))
                .andExpect(status().isOk());
        assertThat(login("disabled_case", "Password@123")).isNotBlank();
    }

    @Test
    void passwordChangeRevokesAllSessionsAndOldPasswordStopsWorking() throws Exception {
        account("password_case", "USER");
        String first = login("password_case", "Password@123");
        String second = login("password_case", "Password@123");
        mvc.perform(auth(body(post("/api/auth/password"), Map.of("oldPassword", "Password@123", "newPassword", "Changed@123")), first))
                .andExpect(status().isOk());
        mvc.perform(auth(get("/api/auth/me"), first)).andExpect(status().isUnauthorized());
        mvc.perform(auth(get("/api/auth/me"), second)).andExpect(status().isUnauthorized());
        mvc.perform(body(post("/api/auth/login"), Map.of("username", "password_case", "password", "Password@123")))
                .andExpect(status().isUnauthorized());
        assertThat(login("password_case", "Changed@123")).isNotBlank();
    }

    @Test
    void adminCannotAlterAnotherAdministratorOrAssignKnowledgeScope() throws Exception {
        long other = account("second_manager", "ADMIN");
        mvc.perform(auth(body(patch("/api/admin/users/" + other), Map.of("enabled", false, "disabledReason", "test")), adminToken))
                .andExpect(status().isForbidden());
        long ordinary = account("scope_case", "USER");
        mvc.perform(auth(body(patch("/api/admin/users/" + ordinary), Map.of("knowledgeBaseIds", java.util.List.of())), adminToken))
                .andExpect(status().isForbidden());
    }

    @Test
    void invalidModelParametersReturn400AndDoNotPartiallySave() throws Exception {
        mvc.perform(auth(body(put("/api/admin/settings"), Map.of("chunkSize", 150, "chunkOverlap", 100)), superToken))
                .andExpect(status().isBadRequest());
        mvc.perform(auth(body(put("/api/admin/settings"), Map.of("embeddingDimensions", 1536)), superToken))
                .andExpect(status().isBadRequest());
        mvc.perform(auth(get("/api/admin/settings"), superToken)).andExpect(jsonPath("$.chunkSize").value(650));
        mvc.perform(auth(get("/api/admin/stats").param("days", "0"), adminToken)).andExpect(status().isBadRequest());
    }

    @Test
    void statisticsDistinguishSourceOnlyAndGeneratedAnswers() throws Exception {
        long user = ((Number)db.one("SELECT id FROM app_user WHERE username='reader'").get("id")).longValue();
        long conversation = db.insert("INSERT INTO conversation(user_id,title) VALUES (?,'统计测试')", user);
        db.insert("INSERT INTO chat_message(conversation_id,role,content,status,elapsed_ms) VALUES (?,'ASSISTANT','参考片段','SOURCE_ONLY',20)", conversation);
        db.insert("INSERT INTO chat_message(conversation_id,role,content,status,elapsed_ms) VALUES (?,'ASSISTANT','生成回答','SUCCESS',120)", conversation);
        db.insert("INSERT INTO chat_message(conversation_id,role,content,status,elapsed_ms) VALUES (?,'ASSISTANT','未找到依据','INSUFFICIENT',10)", conversation);
        mvc.perform(auth(get("/api/admin/stats"), superToken)).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalQuestions").value(3)).andExpect(jsonPath("$.sourceOnlyCount").value(1))
                .andExpect(jsonPath("$.successCount").value(1)).andExpect(jsonPath("$.insufficientCount").value(1))
                .andExpect(jsonPath("$.performance.p95Ms").value(120));
    }

    @Test
    @Transactional
    void knowledgeUsageReportsCurrentChunksAndHistoricalCitationsWithinManagedBases() throws Exception {
        long admin = db.count("SELECT id FROM app_user WHERE username='manager'");
        long root = db.count("SELECT id FROM app_user WHERE username='owner'");
        long base = db.insert("INSERT INTO knowledge_base(name,owner_id) VALUES ('用例资料',?)", admin);
        long other = db.insert("INSERT INTO knowledge_base(name,owner_id) VALUES ('其他资料',?)", root);
        long document = db.insert("INSERT INTO document(knowledge_base_id,title,created_by) VALUES (?,'讲义',?)", base, admin);
        long previous = db.insert("INSERT INTO document_version(document_id,version_no,content,status,created_by) VALUES (?,1,'初稿','ARCHIVED',?)", document, admin);
        long current = db.insert("INSERT INTO document_version(document_id,version_no,content,status,created_by) VALUES (?,2,'定稿','PUBLISHED',?)", document, admin);
        long oldChunk = db.insert("INSERT INTO chunk(version_id,ordinal_no,content) VALUES (?,1,'初稿')", previous);
        db.update("INSERT INTO chunk(version_id,ordinal_no,content) VALUES (?,1,'甲'), (?,2,'乙')", current, current);
        db.update("UPDATE document SET current_version_id=? WHERE id=?", current, document);
        long conversation = db.insert("INSERT INTO conversation(user_id,title) VALUES (?,'核对依据')", admin);
        LocalDate today = LocalDate.now();
        for (LocalDate date : List.of(today, today.minusDays(10))) {
            long answer = db.insert("INSERT INTO chat_message(conversation_id,role,content,status,knowledge_base_ids,created_at) VALUES (?,'ASSISTANT','引用初稿','SOURCE_ONLY',?,?)",
                    conversation, "[" + base + "]", Date.valueOf(date));
            db.insert("INSERT INTO citation(message_id,chunk_id,document_id,version_id,label,title,version_no,content,score) VALUES (?,?,?,?,1,'讲义',1,'初稿',1)",
                    answer, oldChunk, document, previous);
        }
        String response = mvc.perform(auth(get("/api/admin/stats").param("days","7"), adminToken)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        var rows = json.readTree(response).get("knowledgeUsage");
        var row = rows.findParents("id").stream().filter(item -> item.get("id").asLong() == base).findFirst().orElseThrow();
        assertThat(row.get("documentCount").asLong()).isEqualTo(1);
        assertThat(row.get("chunkCount").asLong()).isEqualTo(2);
        assertThat(row.get("total").asLong()).isEqualTo(1);
        assertThat(row.get("citationCount").asLong()).isEqualTo(1);
        assertThat(rows.findValues("id")).noneMatch(id -> id.asLong() == other);

        db.update("UPDATE knowledge_base SET enabled=FALSE WHERE id=?", base);
        String rootResponse = mvc.perform(auth(get("/api/admin/stats").param("days","30"), superToken))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        var rootRows = json.readTree(rootResponse).get("knowledgeUsage");
        assertThat(rootRows.findValues("id")).anyMatch(id -> id.asLong() == other);
        var disabled = rootRows.findParents("id").stream().filter(item -> item.get("id").asLong() == base).findFirst().orElseThrow();
        assertThat(disabled.get("chunkCount").asLong()).isZero();
        assertThat(disabled.get("citationCount").asLong()).isEqualTo(2);
    }

    private long account(String username, String role) {
        return db.insert("INSERT INTO app_user(username,password_hash,display_name,role) VALUES (?,?,?,?)",
                username, passwords.encode("Password@123"), username, role);
    }

    private String login(String username, String password) throws Exception {
        String response = mvc.perform(body(post("/api/auth/login"), Map.of("username", username, "password", password)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode result = json.readTree(response);
        return result.path("token").asText();
    }

    private MockHttpServletRequestBuilder body(MockHttpServletRequestBuilder request, Object body) throws Exception {
        return request.contentType("application/json").content(json.writeValueAsBytes(body));
    }

    private MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder request, String token) {
        return request.header("Authorization", "Bearer " + token);
    }
}
