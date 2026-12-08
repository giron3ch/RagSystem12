package com.ragsystem12.knowledge;

import com.ragsystem12.common.ApiException;
import com.ragsystem12.common.Db;
import com.ragsystem12.rag.SearchIndexService;
import com.ragsystem12.settings.ModelSettingsService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** Single-instance durable worker. Claims and state changes survive process restarts. */
@Component
public class IndexTaskProcessor {
    private static final Logger log = LoggerFactory.getLogger(IndexTaskProcessor.class);
    private final Db db;
    private final DocumentTextParser parser;
    private final TextChunker chunker;
    private final SearchIndexService index;
    private final ModelSettingsService settings;
    private final TransactionTemplate transactions;
    private volatile boolean ready;

    public IndexTaskProcessor(Db db, DocumentTextParser parser, TextChunker chunker, SearchIndexService index,
                              ModelSettingsService settings, TransactionTemplate transactions) {
        this.db = db;
        this.parser = parser;
        this.chunker = chunker;
        this.index = index;
        this.settings = settings;
        this.transactions = transactions;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void recoverInterruptedTasks() {
        transactions.executeWithoutResult(status -> {
            for (Map<String, Object> task : db.list("SELECT id,version_id FROM index_task WHERE status='RUNNING'")) {
                db.update("UPDATE index_task SET status='FAILED',error_message=?,completed_at=CURRENT_TIMESTAMP WHERE id=?", "上次处理被中断，请重试", task.get("id"));
                db.update("UPDATE document_version SET status='FAILED' WHERE id=? AND status='PROCESSING'", task.get("versionId"));
            }
        });
        ready = true;
    }

    @Scheduled(fixedDelayString = "${rag.index-poll-ms:1500}")
    public void processPending() {
        if (!ready) {
            return;
        }
        for (Map<String, Object> task : db.list("SELECT id,version_id FROM index_task WHERE status='PENDING' ORDER BY id LIMIT 2")) {
            long taskId = KnowledgeService.number(task.get("id"));
            if (db.update("UPDATE index_task SET status='RUNNING',started_at=CURRENT_TIMESTAMP WHERE id=? AND status='PENDING'", taskId) == 1) {
                process(taskId, KnowledgeService.number(task.get("versionId")));
            }
        }
    }

    private void process(long taskId, long versionId) {
        try {
            Map<String, Object> version = db.one("SELECT v.*,d.status AS document_status FROM document_version v JOIN document d ON d.id=v.document_id WHERE v.id=?", versionId);
            if ("DELETED".equals(version.get("documentStatus"))) {
                throw ApiException.badRequest("文档已删除");
            }
            String content = String.valueOf(version.get("content"));
            if (content.isBlank()) {
                content = parser.parse(Path.of(String.valueOf(version.get("storagePath"))), String.valueOf(version.get("filename")));
            }
            Map<String, Object> configuration = settings.current();
            int chunkSize = ((Number) configuration.get("chunkSize")).intValue();
            int overlap = ((Number) configuration.get("chunkOverlap")).intValue();
            List<TextChunker.Piece> pieces = chunker.split(content, chunkSize, overlap);
            if (pieces.isEmpty()) {
                throw ApiException.badRequest("文档正文为空");
            }
            String parsedContent = content;
            transactions.executeWithoutResult(status -> {
                db.update("UPDATE document_version SET content=? WHERE id=?", parsedContent, versionId);
                db.update("DELETE FROM chunk WHERE version_id=?", versionId);
                for (TextChunker.Piece piece : pieces) {
                    db.insert("INSERT INTO chunk(version_id,ordinal_no,heading,content,position_label) VALUES(?,?,?,?,?)", versionId, piece.ordinal(), piece.heading(), piece.content(), piece.positionLabel());
                }
            });
            // Commit chunks before Lucene reads them. Search uses only current published versions.
            String mode = index.indexVersion(versionId);
            transactions.executeWithoutResult(status -> {
                db.update("UPDATE document_version SET status='READY',index_mode=? WHERE id=? AND status='PROCESSING'", mode, versionId);
                db.update("UPDATE index_task SET status='SUCCESS',error_message='',chunk_count=?,completed_at=CURRENT_TIMESTAMP WHERE id=?", pieces.size(), taskId);
            });
        } catch (Exception exception) {
            String message = exception instanceof ApiException ? exception.getMessage() : "索引构建失败，请检查模型配置或文档内容后重试";
            log.warn("Index task {} for version {} failed ({})", taskId, versionId, exception.getClass().getSimpleName());
            transactions.executeWithoutResult(status -> {
                db.update("UPDATE document_version SET status='FAILED' WHERE id=? AND status='PROCESSING'", versionId);
                db.update("UPDATE index_task SET status='FAILED',error_message=?,completed_at=CURRENT_TIMESTAMP WHERE id=?", message, taskId);
                db.insert("INSERT INTO system_error(category,message,request_id,resolved) VALUES(?,?,?,?)", "INDEX", message, "index-" + taskId, false);
            });
        }
    }
}
