package com.ragsystem12.rag;

import com.ragsystem12.common.Db;
import com.ragsystem12.settings.ModelSettingsService;
import jakarta.annotation.PreDestroy;
import org.apache.lucene.analysis.TokenStream;
import org.apache.lucene.analysis.cn.smart.SmartChineseAnalyzer;
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.KnnFloatVectorField;
import org.apache.lucene.document.StringField;
import org.apache.lucene.document.TextField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.index.Term;
import org.apache.lucene.index.VectorSimilarityFunction;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.KnnFloatVectorQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.search.TermInSetQuery;
import org.apache.lucene.search.similarities.BM25Similarity;
import org.apache.lucene.store.Directory;
import org.apache.lucene.store.FSDirectory;
import org.apache.lucene.util.BytesRef;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class SearchIndexService {
    private static final int CANDIDATES_PER_CHANNEL = 30;
    private static final int RRF_CONSTANT = 60;
    private static final Set<String> QUESTION_STOP_WORDS = Set.of("什么", "如何", "怎么", "请问", "是否", "这个", "那个", "我们", "一个", "的", "了", "是", "吗", "呢");
    private final Db db;
    private final ModelClient model;
    private final ModelSettingsService settings;
    private final SmartChineseAnalyzer analyzer = new SmartChineseAnalyzer();
    private final Directory directory;
    private final IndexWriter writer;
    private final Object commitLock = new Object();

    public SearchIndexService(Db db, ModelClient model, ModelSettingsService settings,
                              @Value("${rag.data-dir:./data}") String dataDirectory) throws IOException {
        this.db = db;
        this.model = model;
        this.settings = settings;
        Path indexPath = Path.of(dataDirectory).resolve("index");
        Files.createDirectories(indexPath);
        directory = FSDirectory.open(indexPath);
        writer = new IndexWriter(directory, new IndexWriterConfig(analyzer).setSimilarity(new BM25Similarity()));
        writer.commit();
    }

    /** Build all passages before replacing the old version, preserving the index on failure. */
    public String indexVersion(long versionId) {
        return indexVersion(versionId, model.embeddingConfigured());
    }

    /** Bundled teaching material should be available at startup without calling a model provider. */
    public String indexKeywordVersion(long versionId) {
        return indexVersion(versionId, false);
    }

    private String indexVersion(long versionId, boolean useVectors) {
        List<Map<String, Object>> chunks = db.list("""
                SELECT c.id, c.content, c.heading, v.document_id, d.knowledge_base_id
                FROM chunk c JOIN document_version v ON v.id = c.version_id
                JOIN document d ON d.id = v.document_id WHERE v.id = ? ORDER BY c.ordinal_no
                """, versionId);
        if (chunks.isEmpty()) {
            throw new ModelServiceException("文档没有可索引的文本片段");
        }
        String embeddingModel = useVectors ? model.embeddingModel() : "";
        int dimensions = useVectors ? model.embeddingDimensions() : 0;
        List<String> texts = chunks.stream().map(row -> row.get("content").toString()).toList();
        List<float[]> vectors = useVectors ? model.embed(texts, new RequestCancellation()) : List.of();
        List<Document> documents = new ArrayList<>();
        for (int i = 0; i < chunks.size(); i++) {
            var row = chunks.get(i);
            Document document = new Document();
            document.add(new StringField("chunk_id", row.get("id").toString(), Field.Store.YES));
            document.add(new StringField("version_id", Long.toString(versionId), Field.Store.NO));
            document.add(new TextField("content", texts.get(i), Field.Store.NO));
            if (useVectors) {
                document.add(new KnnFloatVectorField(vectorField(embeddingModel, dimensions), vectors.get(i),
                        VectorSimilarityFunction.COSINE));
            }
            documents.add(document);
        }
        try {
            // Lucene manages the writer's own monitor; use an application-owned lock for this batch.
            synchronized (commitLock) {
                writer.updateDocuments(new Term("version_id", Long.toString(versionId)), documents);
                writer.commit();
            }
            db.update("UPDATE document_version SET embedding_model = ? WHERE id = ?", embeddingModel, versionId);
            return useVectors ? "HYBRID" : "KEYWORD";
        } catch (IOException exception) {
            throw new ModelServiceException("检索索引写入失败，请重试任务");
        }
    }

    public List<SearchHit> search(String query, List<Long> knowledgeBaseIds, int topK) {
        return search(query, knowledgeBaseIds, topK, new RequestCancellation());
    }

    public List<SearchHit> search(String query, List<Long> knowledgeBaseIds, int topK,
                                  RequestCancellation cancellation) {
        if (knowledgeBaseIds.isEmpty()) {
            return List.of();
        }
        String marks = String.join(",", java.util.Collections.nCopies(knowledgeBaseIds.size(), "?"));
        // SQL is the authoritative publication snapshot. Filtering happens inside each search channel.
        List<Map<String, Object>> currentVersions = db.list("""
                SELECT d.current_version_id AS id FROM document d
                JOIN knowledge_base k ON k.id = d.knowledge_base_id
                JOIN document_version v ON v.id = d.current_version_id
                WHERE d.status = 'ACTIVE' AND k.enabled = TRUE AND v.status = 'PUBLISHED'
                AND d.knowledge_base_id IN (
                """ + marks + ")", knowledgeBaseIds.toArray());
        if (currentVersions.isEmpty()) {
            return List.of();
        }
        Query filter = new TermInSetQuery("version_id", currentVersions.stream()
                .map(row -> new BytesRef(row.get("id").toString())).toList());
        cancellation.check();
        float[] queryVector = null;
        String field = null;
        if (model.embeddingConfigured()) {
            field = vectorField(model.embeddingModel(), model.embeddingDimensions());
            queryVector = model.embed(List.of(query), cancellation).getFirst();
        }
        try (DirectoryReader reader = DirectoryReader.open(writer)) {
            IndexSearcher searcher = new IndexSearcher(reader);
            searcher.setSimilarity(new BM25Similarity());
            Map<Long, Double> scores = new HashMap<>();
            Query keywordQuery = keywordQuery(query, filter);
            if (keywordQuery != null) {
                var keywordResults = searcher.search(keywordQuery, CANDIDATES_PER_CHANNEL);
                for (int i = 0; i < keywordResults.scoreDocs.length; i++) {
                    long id = storedId(searcher, keywordResults.scoreDocs[i].doc);
                    scores.merge(id, 1.0 / (RRF_CONSTANT + i + 1), Double::sum);
                }
            }
            if (queryVector != null) {
                double threshold = Double.parseDouble(settings.current().get("similarityThreshold").toString());
                var semanticResults = searcher.search(
                        new KnnFloatVectorQuery(field, queryVector, CANDIDATES_PER_CHANNEL, filter),
                        CANDIDATES_PER_CHANNEL);
                for (int i = 0; i < semanticResults.scoreDocs.length; i++) {
                    var match = semanticResults.scoreDocs[i];
                    // Lucene COSINE maps raw cosine [-1,1] to a positive score [0,1].
                    double cosine = 2.0 * match.score - 1.0;
                    if (cosine >= threshold) {
                        scores.merge(storedId(searcher, match.doc), 1.0 / (RRF_CONSTANT + i + 1), Double::sum);
                    }
                }
            }
            cancellation.check();
            List<SearchHit> result = new ArrayList<>();
            for (var candidate : scores.entrySet().stream()
                    .sorted(Map.Entry.<Long, Double>comparingByValue().reversed()
                            .thenComparing(Map.Entry.comparingByKey())).toList()) {
                // Recheck current publication after search, including a publication that changed mid-request.
                var row = db.optional("""
                        SELECT c.id, c.content, c.position_label, v.id AS version_id, v.version_no,
                               d.id AS document_id, d.title, d.knowledge_base_id
                        FROM chunk c JOIN document_version v ON c.version_id = v.id
                        JOIN document d ON v.document_id = d.id
                        JOIN knowledge_base k ON d.knowledge_base_id = k.id
                        WHERE c.id = ? AND d.current_version_id = v.id AND d.status = 'ACTIVE'
                          AND k.enabled = TRUE AND v.status = 'PUBLISHED'
                        """, candidate.getKey());
                if (row.isPresent()) {
                    result.add(hit(row.get(), candidate.getValue()));
                    if (result.size() >= Math.max(1, Math.min(topK, 12))) {
                        break;
                    }
                }
            }
            return result;
        } catch (IOException exception) {
            throw new ModelServiceException("检索索引读取失败，请联系管理员重建索引");
        }
    }

    private Query keywordQuery(String text, Query filter) throws IOException {
        LinkedHashSet<String> tokens = new LinkedHashSet<>();
        try (TokenStream stream = analyzer.tokenStream("content", text)) {
            CharTermAttribute term = stream.addAttribute(CharTermAttribute.class);
            stream.reset();
            while (stream.incrementToken() && tokens.size() < 64) {
                String token = term.toString();
                if (!QUESTION_STOP_WORDS.contains(token)) tokens.add(token);
            }
            stream.end();
        }
        if (tokens.isEmpty()) {
            return null;
        }
        BooleanQuery.Builder words = new BooleanQuery.Builder();
        for (String token : tokens) {
            words.add(new TermQuery(new Term("content", token)), BooleanClause.Occur.SHOULD);
        }
        words.setMinimumNumberShouldMatch(1);
        return new BooleanQuery.Builder().add(filter, BooleanClause.Occur.FILTER)
                .add(words.build(), BooleanClause.Occur.MUST).build();
    }

    private long storedId(IndexSearcher searcher, int documentId) throws IOException {
        return Long.parseLong(searcher.storedFields().document(documentId).get("chunk_id"));
    }

    private SearchHit hit(Map<String, Object> row, double score) {
        return new SearchHit(number(row, "id"), number(row, "documentId"), number(row, "versionId"),
                number(row, "knowledgeBaseId"), (int) number(row, "versionNo"), row.get("title").toString(),
                String.valueOf(row.getOrDefault("positionLabel", "")), row.get("content").toString(), score);
    }

    private long number(Map<String, Object> row, String key) {
        return ((Number) row.get(key)).longValue();
    }

    private String vectorField(String modelName, int dimensions) {
        try {
            byte[] fingerprint = MessageDigest.getInstance("SHA-256")
                    .digest((modelName + ":" + dimensions).getBytes(StandardCharsets.UTF_8));
            return "embedding_" + HexFormat.of().formatHex(fingerprint, 0, 8);
        } catch (java.security.NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    @PreDestroy
    public void close() throws IOException {
        writer.close();
        directory.close();
        analyzer.close();
    }
}
