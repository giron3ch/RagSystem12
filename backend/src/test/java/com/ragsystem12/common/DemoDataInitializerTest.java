package com.ragsystem12.common;

import com.ragsystem12.knowledge.TextChunker;
import com.ragsystem12.rag.ModelClient;
import com.ragsystem12.rag.SearchIndexService;
import com.ragsystem12.settings.ModelSettingsService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DemoDataInitializerTest {
    @TempDir Path directory;
    private Db db;
    private SearchIndexService search;
    private ModelClient model;
    private DemoDataInitializer initializer;
    private TransactionTemplate transaction;

    @BeforeEach
    void setUp() throws Exception {
        var source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V1__schema.sql")).execute(source);
        db = new Db(new JdbcTemplate(source));
        transaction = new TransactionTemplate(new DataSourceTransactionManager(source));
        var settings = new ModelSettingsService(db, new MockEnvironment());
        model = mock(ModelClient.class);
        when(model.embeddingConfigured()).thenReturn(true);
        search = new SearchIndexService(db, model, settings, directory.toString());
        initializer = new DemoDataInitializer(db, new BCryptPasswordEncoder(4), search, new TextChunker(), settings);
    }

    @AfterEach
    void close() throws Exception {
        search.close();
        db.jdbc().execute("SHUTDOWN");
    }

    @Test
    void freshInstallPublishesSearchablePassagesWithoutExternalCallsAndPreservesLaterChanges() {
        runInitializer();

        assertThat(db.count("SELECT COUNT(*) FROM app_user")).isEqualTo(3);
        assertThat(db.list("""
                SELECT k.name, COUNT(d.id) AS total FROM knowledge_base k
                LEFT JOIN document d ON d.knowledge_base_id=k.id GROUP BY k.id,k.name
                """)).hasSize(3).allSatisfy(base -> assertThat(base.get("total")).isEqualTo(3L));
        assertThat(db.count("""
                SELECT COUNT(*) FROM document d JOIN document_version v ON d.current_version_id=v.id
                JOIN index_task t ON t.version_id=v.id
                WHERE v.status='PUBLISHED' AND v.index_mode='KEYWORD' AND t.status='SUCCESS'
                  AND t.chunk_count>=2 AND t.chunk_count=(SELECT COUNT(*) FROM chunk c WHERE c.version_id=v.id)
                """)).isEqualTo(9);
        verify(model, never()).embed(any(), any());
        verify(model, never()).complete(any(), any());

        when(model.embeddingConfigured()).thenReturn(false);
        long javaBase = db.count("SELECT id FROM knowledge_base WHERE name='Java 开发'");
        assertThat(search.search("LinkedHashSet", List.of(javaBase), 5)).anySatisfy(hit -> {
            assertThat(hit.title()).isEqualTo("Java 集合选型与顺序去重");
            assertThat(hit.content()).contains("LinkedHashSet");
        });

        db.update("UPDATE document SET title='小组集合读书笔记' WHERE title='Java 集合选型与顺序去重'");
        db.update("UPDATE document SET status='DELETED' WHERE title='Java 线程池与任务取消'");
        runInitializer();

        assertThat(db.count("SELECT COUNT(*) FROM document")).isEqualTo(9);
        assertThat(db.count("SELECT COUNT(*) FROM index_task")).isEqualTo(9);
        assertThat(db.count("SELECT COUNT(*) FROM document WHERE title='小组集合读书笔记'")).isEqualTo(1);
        assertThat(db.count("SELECT COUNT(*) FROM document WHERE title='Java 线程池与任务取消' AND status='DELETED'")).isEqualTo(1);
    }

    @Test
    void upgradeAddsOnlyMissingMaterialInTheRecognizedLegacyBase() {
        long admin = db.insert("""
                INSERT INTO app_user(username,password_hash,display_name,role)
                VALUES ('admin','existing-hash','组内管理员','ADMIN')
                """);
        long teaching = db.insert("INSERT INTO knowledge_base(name,owner_id) VALUES ('二班编程资料',?)", admin);
        long other = db.insert("INSERT INTO knowledge_base(name,owner_id,enabled) VALUES ('Java 开发',?,FALSE)", admin);
        long original = db.insert("INSERT INTO document(knowledge_base_id,title,created_by) VALUES (?,'集合笔记（改名）',?)",
                teaching, admin);
        long version = db.insert("""
                INSERT INTO document_version(document_id,version_no,content,change_note,status,created_by)
                VALUES (?,1,?,'初始教学资料','PUBLISHED',?)
                """, original, "# ArrayList 与 LinkedList\nArrayList 使用可调整大小的数组保存元素。", admin);
        db.update("UPDATE document SET current_version_id=? WHERE id=?", version, original);
        long custom = db.insert("""
                INSERT INTO document(knowledge_base_id,title,description,created_by)
                VALUES (?,'Java 集合选型与顺序去重','组员已有的资料',?)
                """, teaching, admin);
        db.insert("INSERT INTO document(knowledge_base_id,title,created_by) VALUES (?,'未公开的实验记录',?)", other, admin);

        runInitializer();

        assertThat(db.count("SELECT COUNT(*) FROM app_user")).isEqualTo(1);
        assertThat(db.one("SELECT password_hash FROM app_user WHERE id=?", admin).get("passwordHash")).isEqualTo("existing-hash");
        assertThat(db.count("SELECT COUNT(*) FROM knowledge_base")).isEqualTo(2);
        assertThat(db.count("SELECT COUNT(*) FROM document WHERE knowledge_base_id=?", other)).isEqualTo(1);
        assertThat(db.count("SELECT COUNT(*) FROM document WHERE knowledge_base_id=?", teaching)).isEqualTo(3);
        assertThat(db.one("SELECT title,current_version_id FROM document WHERE id=?", original))
                .containsEntry("title", "集合笔记（改名）").containsEntry("currentVersionId", version);
        assertThat(db.one("SELECT description FROM document WHERE id=?", custom).get("description")).isEqualTo("组员已有的资料");
        assertThat(db.count("SELECT COUNT(*) FROM document_version WHERE document_id=?", custom)).isZero();
        assertThat(db.count("""
                SELECT COUNT(*) FROM document d JOIN document_version v ON v.id=d.current_version_id
                WHERE d.knowledge_base_id=? AND d.title='Java 线程池与任务取消' AND v.status='PUBLISHED'
                """, teaching)).isEqualTo(1);
    }

    private void runInitializer() {
        transaction.executeWithoutResult(status -> initializer.run(null));
    }
}
