package com.ragsystem12.rag;

import com.ragsystem12.common.Db;
import com.ragsystem12.settings.ModelSettingsService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SearchIndexServiceTest {
    @TempDir Path directory;
    private Db db;
    private ModelClient model;
    private SearchIndexService search;
    private long firstBase;
    private long secondBase;
    private long owner;

    @BeforeEach
    void setUp() throws Exception {
        var source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V1__schema.sql")).execute(source);
        db = new Db(new JdbcTemplate(source));
        model = mock(ModelClient.class);
        var settings = mock(ModelSettingsService.class);
        when(settings.current()).thenReturn(Map.of("similarityThreshold", 0.6));
        search = new SearchIndexService(db, model, settings, directory.toString());
        owner = db.insert("INSERT INTO app_user(username,password_hash,display_name,role) VALUES ('owner','x','管理员','ADMIN')");
        firstBase = db.insert("INSERT INTO knowledge_base(name,owner_id) VALUES ('课程资料',?)", owner);
        secondBase = db.insert("INSERT INTO knowledge_base(name,owner_id) VALUES ('其他资料',?)", owner);
    }

    @AfterEach
    void close() throws Exception {
        search.close();
    }

    @Test
    void filtersDraftsDisabledDocumentsAndUnselectedBasesBeforeSearch() {
        long published = addDocument(firstBase, "图书借阅", "图书借阅期限为三十天。", "PUBLISHED");
        addDocument(firstBase, "草稿资料", "图书借阅期限为九十天。", "READY");
        long disabled = addDocument(firstBase, "停用资料", "图书借阅期限为六十天。", "PUBLISHED");
        db.update("UPDATE document SET status = 'DISABLED' WHERE current_version_id = ?", disabled);
        addDocument(secondBase, "其他资料", "图书借阅期限为十五天。", "PUBLISHED");

        var hits = search.search("图书借阅期限", List.of(firstBase), 10);

        assertThat(hits).extracting(SearchHit::versionId).containsExactly(published);
        db.update("UPDATE knowledge_base SET enabled = FALSE WHERE id = ?", firstBase);
        assertThat(search.search("图书借阅", List.of(firstBase), 10)).isEmpty();
    }

    @Test
    void publicationChangeAndRollbackImmediatelyChangeSearchableVersion() {
        long oldVersion = addDocument(firstBase, "借阅规定", "图书借阅期限为三十天。", "PUBLISHED");
        long document = ((Number) db.one("SELECT document_id FROM document_version WHERE id = ?", oldVersion).get("documentId")).longValue();
        long latest = db.insert("INSERT INTO document_version(document_id,version_no,content,status,created_by) VALUES (?,2,?,'READY',?)",
                document, "图书借阅期限为四十五天。", owner);
        db.insert("INSERT INTO chunk(version_id,ordinal_no,content,position_label) VALUES (?,1,?,'第1段')", latest, "图书借阅期限为四十五天。");
        search.indexVersion(latest);
        publish(document, latest, oldVersion);

        assertThat(search.search("图书借阅期限", List.of(firstBase), 5)).extracting(SearchHit::versionId).containsExactly(latest);
        publish(document, oldVersion, latest);
        assertThat(search.search("图书借阅期限", List.of(firstBase), 5)).extracting(SearchHit::versionId).containsExactly(oldVersion);
    }

    @Test
    void hybridRetrievalFindsSemanticMatchAndDeduplicatesChannels() {
        when(model.embeddingConfigured()).thenReturn(true);
        when(model.embeddingModel()).thenReturn("fixture-embedding");
        when(model.embeddingDimensions()).thenReturn(3);
        when(model.embed(any(), any())).thenAnswer(call -> {
            List<String> texts = call.getArgument(0);
            return texts.stream().map(text -> text.contains("食堂")
                    ? new float[]{0, 1, 0} : new float[]{1, 0, 0}).toList();
        });
        long target = addDocument(firstBase, "借阅期限", "图书借阅期限为三十天。", "PUBLISHED");
        addDocument(firstBase, "食堂", "食堂周末正常营业。", "PUBLISHED");

        assertThat(search.search("书本多久归还", List.of(firstBase), 5)).extracting(SearchHit::versionId).containsExactly(target);
        assertThat(search.search("图书借阅期限", List.of(firstBase), 5)).extracting(SearchHit::versionId).containsExactly(target);
    }

    @Test
    void failedEmbeddingRebuildPreservesPreviouslyPublishedKeywordIndex() {
        long version = addDocument(firstBase, "借阅规定", "图书借阅期限为三十天。", "PUBLISHED");
        when(model.embeddingConfigured()).thenReturn(true);
        when(model.embeddingModel()).thenReturn("fixture-embedding");
        when(model.embeddingDimensions()).thenReturn(3);
        when(model.embed(any(), any())).thenThrow(new ModelServiceException("向量服务响应超时"));

        assertThatThrownBy(() -> search.indexVersion(version)).isInstanceOf(ModelServiceException.class);
        when(model.embeddingConfigured()).thenReturn(false);
        assertThat(search.search("图书借阅期限", List.of(firstBase), 5)).extracting(SearchHit::versionId).containsExactly(version);
    }

    private long addDocument(long baseId, String title, String text, String status) {
        long document = db.insert("INSERT INTO document(knowledge_base_id,title,created_by) VALUES (?,?,?)", baseId, title, owner);
        long version = db.insert("INSERT INTO document_version(document_id,version_no,content,status,created_by) VALUES (?,1,?,?,?)",
                document, text, status, owner);
        db.insert("INSERT INTO chunk(version_id,ordinal_no,content,position_label) VALUES (?,1,?,'第1段')", version, text);
        db.update("UPDATE document SET current_version_id = ? WHERE id = ?", version, document);
        search.indexVersion(version);
        return version;
    }

    private void publish(long documentId, long published, long archived) {
        db.update("UPDATE document_version SET status = 'ARCHIVED' WHERE id = ?", archived);
        db.update("UPDATE document_version SET status = 'PUBLISHED' WHERE id = ?", published);
        db.update("UPDATE document SET current_version_id = ? WHERE id = ?", published, documentId);
    }
}
