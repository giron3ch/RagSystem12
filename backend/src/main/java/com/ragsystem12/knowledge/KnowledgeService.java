package com.ragsystem12.knowledge;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragsystem12.auth.Actor;
import com.ragsystem12.common.ApiException;
import com.ragsystem12.common.AuditService;
import com.ragsystem12.common.Db;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Service
public class KnowledgeService {
    private final Db db;
    private final AuditService audit;
    private final ObjectMapper json;
    private final DocumentTextParser parser;
    private final Path storage;

    public KnowledgeService(Db db, AuditService audit, ObjectMapper json, DocumentTextParser parser,
                            @Value("${rag.data-dir:./.data}/uploads") String storagePath) {
        this.db = db;
        this.audit = audit;
        this.json = json;
        this.parser = parser;
        this.storage = Path.of(storagePath).toAbsolutePath().normalize();
    }

    public Map<String, Object> requireReadableBase(long id, Actor actor) {
        Map<String, Object> base = db.one("SELECT * FROM knowledge_base WHERE id=?", id);
        if (!bool(base.get("enabled")) && !canManage(id, actor)) {
            throw ApiException.forbidden();
        }
        return base;
    }

    public Map<String, Object> requireManagedBase(long id, Actor actor) {
        Map<String, Object> base = db.one("SELECT * FROM knowledge_base WHERE id=?", id);
        if (!canManage(id, actor)) {
            throw ApiException.forbidden();
        }
        return base;
    }

    public boolean canManage(long id, Actor actor) {
        return actor.isSuperAdmin() || actor.isAdmin() && db.count("SELECT COUNT(*) FROM knowledge_base k WHERE k.id=? AND (k.owner_id=? OR EXISTS (SELECT 1 FROM knowledge_member m WHERE m.knowledge_base_id=k.id AND m.user_id=?))", id, actor.id(), actor.id()) > 0;
    }

    public List<Long> readableBaseIds(Actor actor) {
        return db.list("SELECT id FROM knowledge_base WHERE enabled=TRUE ORDER BY id").stream()
                .map(row -> number(row.get("id"))).toList();
    }

    public List<Map<String, Object>> bases(Actor actor) {
        String sql = "SELECT k.*,u.display_name AS owner_name,(SELECT COUNT(*) FROM document d WHERE d.knowledge_base_id=k.id AND d.status<>'DELETED') AS document_count,(SELECT COUNT(*) FROM document d WHERE d.knowledge_base_id=k.id AND d.status='ACTIVE' AND d.current_version_id IS NOT NULL) AS published_count FROM knowledge_base k LEFT JOIN app_user u ON u.id=k.owner_id";
        List<Map<String, Object>> rows;
        if (actor.isSuperAdmin()) {
            rows = db.list(sql + " ORDER BY k.id");
        } else if (actor.isAdmin()) {
            rows = db.list(sql + " WHERE k.enabled=TRUE OR k.owner_id=? OR EXISTS (SELECT 1 FROM knowledge_member m WHERE m.knowledge_base_id=k.id AND m.user_id=?) ORDER BY k.id", actor.id(), actor.id());
        } else {
            rows = db.list(sql + " WHERE k.enabled=TRUE ORDER BY k.id");
        }
        rows.forEach(row -> row.put("manageable", canManage(number(row.get("id")), actor)));
        return rows;
    }

    @Transactional
    public Map<String, Object> createBase(KnowledgeRequests.KnowledgeBase request, Actor actor) {
        requireAdmin(actor);
        long id = db.insert("INSERT INTO knowledge_base(name,description,enabled,owner_id) VALUES(?,?,?,?)", request.name().strip(), clean(request.description()), request.enabled(), actor.id());
        audit.record(actor.id(), "CREATE_KNOWLEDGE_BASE", "knowledgeBase:" + id, request.name());
        return requireManagedBase(id, actor);
    }

    @Transactional
    public Map<String, Object> updateBase(long id, KnowledgeRequests.KnowledgeBase request, Actor actor) {
        requireManagedBase(id, actor);
        db.update("UPDATE knowledge_base SET name=?,description=?,enabled=? WHERE id=?", request.name().strip(), clean(request.description()), request.enabled(), id);
        audit.record(actor.id(), "UPDATE_KNOWLEDGE_BASE", "knowledgeBase:" + id, request.name());
        return requireManagedBase(id, actor);
    }

    @Transactional
    public void deleteBase(long id, Actor actor) {
        requireManagedBase(id, actor);
        db.one("SELECT id FROM knowledge_base WHERE id=? FOR UPDATE", id);
        if (db.count("SELECT COUNT(*) FROM document WHERE knowledge_base_id=?", id) > 0) {
            throw ApiException.conflict("知识库已有文档，请停用知识库以保留历史引用");
        }
        db.update("UPDATE category SET parent_id=NULL WHERE knowledge_base_id=?", id);
        db.update("DELETE FROM category WHERE knowledge_base_id=?", id);
        db.update("DELETE FROM tag WHERE knowledge_base_id=?", id);
        db.update("DELETE FROM knowledge_member WHERE knowledge_base_id=?", id);
        db.update("DELETE FROM knowledge_base WHERE id=?", id);
        audit.record(actor.id(), "DELETE_KNOWLEDGE_BASE", "knowledgeBase:" + id, "删除空知识库");
    }

    public List<Map<String, Object>> categories(long baseId, Actor actor) {
        requireReadableBase(baseId, actor);
        return db.list("SELECT * FROM category WHERE knowledge_base_id=? ORDER BY name,id", baseId);
    }

    @Transactional
    public Map<String, Object> saveCategory(long baseId, Long categoryId, KnowledgeRequests.Category request, Actor actor) {
        requireManagedBase(baseId, actor);
        db.one("SELECT id FROM knowledge_base WHERE id=? FOR UPDATE", baseId);
        if (categoryId != null) {
            db.one("SELECT id FROM category WHERE id=? AND knowledge_base_id=?", categoryId, baseId);
        }
        Long parent = request.parentId();
        if (parent != null) {
            Long cursor = parent;
            int depth = 0;
            while (cursor != null) {
                if (Objects.equals(cursor, categoryId) || ++depth > 100) {
                    throw ApiException.badRequest("分类不能移动到自身或下级分类中");
                }
                Map<String, Object> row = db.one("SELECT parent_id FROM category WHERE id=? AND knowledge_base_id=?", cursor, baseId);
                cursor = row.get("parentId") == null ? null : number(row.get("parentId"));
            }
        }
        String name = request.name().strip();
        long matches = db.count("SELECT COUNT(*) FROM category WHERE knowledge_base_id=? AND name=? AND (parent_id=? OR (parent_id IS NULL AND ? IS NULL)) AND id<>?", baseId, name, parent, parent, categoryId == null ? 0L : categoryId);
        if (matches > 0) {
            throw ApiException.conflict("同级分类名称已存在");
        }
        long savedId;
        if (categoryId == null) {
            savedId = db.insert("INSERT INTO category(knowledge_base_id,parent_id,name,description) VALUES(?,?,?,?)", baseId, parent, name, clean(request.description()));
        } else {
            savedId = categoryId;
            db.update("UPDATE category SET name=?,parent_id=?,description=? WHERE id=?", name, parent, clean(request.description()), savedId);
        }
        audit.record(actor.id(), "SAVE_CATEGORY", "category:" + savedId, name);
        return db.one("SELECT * FROM category WHERE id=?", savedId);
    }

    public long categoryBase(long categoryId) {
        return number(db.one("SELECT knowledge_base_id FROM category WHERE id=?", categoryId).get("knowledgeBaseId"));
    }

    @Transactional
    public void deleteCategory(long id, Long replacementId, Actor actor) {
        long baseId = categoryBase(id);
        requireManagedBase(baseId, actor);
        db.one("SELECT id FROM knowledge_base WHERE id=? FOR UPDATE", baseId);
        if (db.count("SELECT COUNT(*) FROM category WHERE parent_id=?", id) > 0) {
            throw ApiException.conflict("请先移动下级分类，再删除此分类");
        }
        if (replacementId != null) {
            if (replacementId == id) {
                throw ApiException.badRequest("迁移目标不能是当前分类");
            }
            db.one("SELECT id FROM category WHERE id=? AND knowledge_base_id=?", replacementId, baseId);
            db.update("UPDATE document SET category_id=? WHERE category_id=?", replacementId, id);
        } else if (db.count("SELECT COUNT(*) FROM document WHERE category_id=?", id) > 0) {
            throw ApiException.conflict("请选择目标分类以迁移关联文档");
        }
        db.update("DELETE FROM category WHERE id=?", id);
        audit.record(actor.id(), "DELETE_CATEGORY", "category:" + id, "删除分类");
    }

    public List<Map<String, Object>> tags(long baseId, Actor actor) {
        requireReadableBase(baseId, actor);
        return db.list("SELECT * FROM tag WHERE knowledge_base_id=? ORDER BY name", baseId);
    }

    public long tagBase(long id) {
        return number(db.one("SELECT knowledge_base_id FROM tag WHERE id=?", id).get("knowledgeBaseId"));
    }

    @Transactional
    public Map<String, Object> saveTag(long baseId, Long id, KnowledgeRequests.Tag request, Actor actor) {
        requireManagedBase(baseId, actor);
        db.one("SELECT id FROM knowledge_base WHERE id=? FOR UPDATE", baseId);
        String name = request.name().strip();
        if (db.count("SELECT COUNT(*) FROM tag WHERE knowledge_base_id=? AND name=? AND id<>?", baseId, name, id == null ? 0L : id) > 0) {
            throw ApiException.conflict("该标签已存在");
        }
        long savedId;
        if (id == null) {
            savedId = db.insert("INSERT INTO tag(knowledge_base_id,name) VALUES(?,?)", baseId, name);
        } else {
            String oldName = String.valueOf(db.one("SELECT name FROM tag WHERE id=? AND knowledge_base_id=?", id, baseId).get("name"));
            db.update("UPDATE tag SET name=? WHERE id=?", name, id);
            updateDocumentTags(baseId, oldName, name);
            savedId = id;
        }
        audit.record(actor.id(), "SAVE_TAG", "tag:" + savedId, name);
        return db.one("SELECT * FROM tag WHERE id=?", savedId);
    }

    @Transactional
    public void deleteTag(long id, Actor actor) {
        long baseId = tagBase(id);
        requireManagedBase(baseId, actor);
        db.one("SELECT id FROM knowledge_base WHERE id=? FOR UPDATE", baseId);
        String name = String.valueOf(db.one("SELECT name FROM tag WHERE id=?", id).get("name"));
        updateDocumentTags(baseId, name, null);
        db.update("DELETE FROM tag WHERE id=?", id);
        audit.record(actor.id(), "DELETE_TAG", "tag:" + id, name);
    }

    private void updateDocumentTags(long baseId, String oldName, String newName) {
        for (Map<String, Object> document : db.list("SELECT id,tags FROM document WHERE knowledge_base_id=?", baseId)) {
            List<String> values = new ArrayList<>(readTags(document.get("tags")));
            if (values.remove(oldName)) {
                if (newName != null && !values.contains(newName)) {
                    values.add(newName);
                }
                db.update("UPDATE document SET tags=? WHERE id=?", writeTags(values), document.get("id"));
            }
        }
    }

    public List<Map<String, Object>> documents(long baseId, String query, Long categoryId, String tag, Actor actor) {
        requireReadableBase(baseId, actor);
        boolean manager = canManage(baseId, actor);
        String latest = manager ? "(SELECT MAX(v2.id) FROM document_version v2 WHERE v2.document_id=d.id AND v2.status<>'DISCARDED')" : "d.current_version_id";
        StringBuilder sql = new StringBuilder("SELECT d.id,d.knowledge_base_id,d.title,d.description,d.category_id,d.tags,v.filename,v.file_size,d.status,d.current_version_id,d.created_at,c.name AS category_name,v.id AS latest_version_id,v.version_no AS latest_version_no,v.status AS latest_version_status,v.index_mode,(SELECT COUNT(*) FROM chunk ck WHERE ck.version_id=v.id) AS chunk_count FROM document d LEFT JOIN category c ON c.id=d.category_id LEFT JOIN document_version v ON v.id=" + latest + " WHERE d.knowledge_base_id=? AND d.status<>'DELETED'");
        List<Object> params = new ArrayList<>();
        params.add(baseId);
        if (!manager) {
            sql.append(" AND d.status='ACTIVE' AND d.current_version_id IS NOT NULL");
        }
        if (query != null && !query.isBlank()) {
            sql.append(" AND (d.title LIKE ? OR d.description LIKE ?)");
            params.add("%" + query.strip() + "%");
            params.add("%" + query.strip() + "%");
        }
        if (categoryId != null) {
            List<Long> ids = descendantCategoryIds(baseId, categoryId);
            sql.append(" AND d.category_id IN (" + String.join(",", ids.stream().map(value -> "?").toList()) + ")");
            params.addAll(ids);
        }
        sql.append(" ORDER BY d.created_at DESC,d.id DESC");
        List<Map<String, Object>> rows = db.list(sql.toString(), params.toArray());
        rows.forEach(this::decorateDocument);
        if (tag != null && !tag.isBlank()) {
            rows = rows.stream().filter(row -> ((List<?>) row.get("tags")).contains(tag)).toList();
        }
        return rows;
    }

    private List<Long> descendantCategoryIds(long baseId, long categoryId) {
        db.one("SELECT id FROM category WHERE id=? AND knowledge_base_id=?", categoryId, baseId);
        List<Long> result = new ArrayList<>();
        result.add(categoryId);
        List<Map<String, Object>> all = db.list("SELECT id,parent_id FROM category WHERE knowledge_base_id=?", baseId);
        for (int i = 0; i < result.size(); i++) {
            long parent = result.get(i);
            for (Map<String, Object> row : all) {
                if (row.get("parentId") != null && number(row.get("parentId")) == parent && !result.contains(number(row.get("id")))) {
                    result.add(number(row.get("id")));
                }
            }
        }
        return result;
    }

    @Transactional
    public Map<String, Object> upload(long baseId, MultipartFile file, String title, Long categoryId, List<String> tags, Actor actor) {
        requireManagedBase(baseId, actor);
        String submittedName = file.getOriginalFilename() == null ? "document.txt" : file.getOriginalFilename().replace('\\', '/');
        String originalName = submittedName.substring(submittedName.lastIndexOf('/') + 1);
        if (originalName.length() > 240 || originalName.chars().anyMatch(Character::isISOControl)) {
            throw ApiException.badRequest("文件名称无效或超过 240 字");
        }
        String extension = parser.extension(originalName);
        if (file.isEmpty() || file.getSize() > 50L * 1024 * 1024) {
            throw ApiException.badRequest("文件大小须在 1 字节至 50 MB 之间");
        }
        db.one("SELECT id FROM knowledge_base WHERE id=? FOR UPDATE", baseId);
        validateMetadata(baseId, categoryId, tags);
        String documentTitle = title == null || title.isBlank() ? originalName : title.strip();
        if (documentTitle.length() > 200) {
            throw ApiException.badRequest("文档标题最多 200 字");
        }
        Path savedFile = storage.resolve(UUID.randomUUID() + "." + extension);
        try {
            Files.createDirectories(storage);
            byte[] data = file.getBytes();
            String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
            db.one("SELECT id FROM knowledge_base WHERE id=? FOR UPDATE", baseId);
            if (duplicateFileCount(baseId, hash) > 0) {
                throw ApiException.conflict("此文件已存在于当前知识库");
            }
            Files.write(savedFile, data);
            cleanupOnRollback(savedFile);
            return insertDocument(baseId, documentTitle, "", categoryId, tags, originalName, savedFile.toString(), data.length, hash, actor);
        } catch (ApiException exception) {
            cleanupFile(savedFile);
            throw exception;
        } catch (Exception exception) {
            cleanupFile(savedFile);
            throw ApiException.badRequest("文件保存失败，请重试");
        }
    }

    @Transactional
    public Map<String, Object> createText(long baseId, KnowledgeRequests.TextDocument request, Actor actor) {
        requireManagedBase(baseId, actor);
        db.one("SELECT id FROM knowledge_base WHERE id=? FOR UPDATE", baseId);
        validateMetadata(baseId, request.categoryId(), request.tags());
        return insertDocument(baseId, request.title().strip(), DocumentTextParser.normalize(request.content()), request.categoryId(), request.tags(), "", "", 0, "", actor);
    }

    private Map<String, Object> insertDocument(long baseId, String title, String content, Long categoryId, List<String> tags,
                                              String filename, String path, long fileSize, String hash, Actor actor) {
        long id = db.insert("INSERT INTO document(knowledge_base_id,title,description,category_id,tags,filename,storage_path,content_hash,status,created_by) VALUES(?,?,?,?,?,?,?,?,?,?)", baseId, title, "", categoryId, writeTags(tags), filename, path, hash, "ACTIVE", actor.id());
        long versionId = db.insert("INSERT INTO document_version(document_id,version_no,content,change_note,status,index_mode,embedding_model,filename,storage_path,file_size,content_hash,created_by) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)", id, 1, content, "首次录入", "PROCESSING", "", "", filename, path, fileSize, hash, actor.id());
        long taskId = db.insert("INSERT INTO index_task(version_id,status,error_message,chunk_count) VALUES(?,?,?,?)", versionId, "PENDING", "", 0);
        audit.record(actor.id(), "UPLOAD_DOCUMENT", "document:" + id, title);
        Map<String, Object> result = document(id, actor);
        result.put("taskId", taskId);
        result.put("versionId", versionId);
        return result;
    }

    public Map<String, Object> document(long id, Actor actor) {
        Map<String, Object> document = accessibleDocument(id, actor);
        boolean manager = canManage(number(document.get("knowledgeBaseId")), actor);
        String sql = "SELECT id,document_id,version_no,change_note,status,index_mode,embedding_model,filename,file_size,created_at,published_at FROM document_version WHERE document_id=?";
        List<Map<String, Object>> versions = manager ? db.list(sql + " AND status<>'DISCARDED' ORDER BY version_no DESC", id) : db.list(sql + " AND id=?", id, document.get("currentVersionId"));
        document.put("versions", versions);
        if (!versions.isEmpty()) {
            document.put("latestVersionId", versions.getFirst().get("id"));
            document.put("latestVersionStatus", versions.getFirst().get("status"));
            document.put("filename", versions.getFirst().get("filename"));
            document.put("fileSize", versions.getFirst().get("fileSize"));
        }
        decorateDocument(document);
        document.remove("storagePath");
        document.remove("contentHash");
        return document;
    }

    public Map<String, Object> version(long versionId, Actor actor) {
        Map<String, Object> row = db.one("SELECT * FROM document_version WHERE id=?", versionId);
        Map<String, Object> document = accessibleDocument(number(row.get("documentId")), actor);
        if (!canManage(number(document.get("knowledgeBaseId")), actor) && !Objects.equals(number(document.get("currentVersionId")), versionId)) {
            throw ApiException.forbidden();
        }
        row.put("chunks", db.list("SELECT * FROM chunk WHERE version_id=? ORDER BY ordinal_no", versionId));
        row.put("documentTitle", document.get("title"));
        row.put("knowledgeBaseId", document.get("knowledgeBaseId"));
        row.put("fileAvailable", row.get("storagePath") != null && !row.get("storagePath").toString().isBlank());
        row.remove("storagePath");
        row.remove("contentHash");
        return row;
    }

    public record OriginalFile(Path path, String filename, long size) { }

    public OriginalFile originalFile(long versionId, Actor actor) {
        Map<String, Object> version = db.one("SELECT * FROM document_version WHERE id=?", versionId);
        Map<String, Object> document = accessibleDocument(number(version.get("documentId")), actor);
        if (!canManage(number(document.get("knowledgeBaseId")), actor)
                && number(document.get("currentVersionId")) != versionId) {
            throw ApiException.forbidden();
        }
        String storedPath = String.valueOf(version.get("storagePath"));
        if (storedPath.isBlank()) {
            throw ApiException.notFound("此版本通过正文编辑创建，没有原始上传文件");
        }
        Path file = Path.of(storedPath).toAbsolutePath().normalize();
        if (!file.startsWith(storage) || !Files.isRegularFile(file)) {
            throw ApiException.notFound("原始文件不存在");
        }
        try {
            return new OriginalFile(file, String.valueOf(version.get("filename")), Files.size(file));
        } catch (IOException exception) {
            throw ApiException.notFound("原始文件无法读取");
        }
    }

    public Map<String, Object> accessibleDocument(long id, Actor actor) {
        Map<String, Object> document = db.one("SELECT * FROM document WHERE id=? AND status<>'DELETED'", id);
        long baseId = number(document.get("knowledgeBaseId"));
        requireReadableBase(baseId, actor);
        if (!canManage(baseId, actor) && (!"ACTIVE".equals(document.get("status")) || document.get("currentVersionId") == null)) {
            throw ApiException.forbidden();
        }
        return document;
    }

    @Transactional
    public Map<String, Object> revise(long id, KnowledgeRequests.Revision request, Actor actor) {
        Map<String, Object> document = db.one("SELECT * FROM document WHERE id=? AND status<>'DELETED' FOR UPDATE", id);
        requireManagedBase(number(document.get("knowledgeBaseId")), actor);
        int versionNo = (int) db.count("SELECT COALESCE(MAX(version_no),0) FROM document_version WHERE document_id=?", id) + 1;
        long versionId = db.insert("INSERT INTO document_version(document_id,version_no,content,change_note,status,index_mode,embedding_model,created_by) VALUES(?,?,?,?,?,?,?,?)", id, versionNo, DocumentTextParser.normalize(request.content()), request.changeNote().strip(), "PROCESSING", "", "", actor.id());
        long taskId = db.insert("INSERT INTO index_task(version_id,status,error_message,chunk_count) VALUES(?,?,?,?)", versionId, "PENDING", "", 0);
        audit.record(actor.id(), "REVISE_DOCUMENT", "document:" + id, request.changeNote());
        Map<String, Object> result = version(versionId, actor);
        result.put("taskId", taskId);
        return result;
    }

    @Transactional
    public Map<String, Object> editDraft(long versionId, KnowledgeRequests.Revision request, Actor actor) {
        Map<String, Object> version = lockedManagedVersion(versionId, actor);
        requireEditableDraft(version);
        db.update("UPDATE document_version SET content=?,change_note=?,status='PROCESSING',index_mode='',embedding_model='' WHERE id=?",
                DocumentTextParser.normalize(request.content()), request.changeNote().strip(), versionId);
        long taskId = db.insert("INSERT INTO index_task(version_id,status) VALUES(?,?)", versionId, "PENDING");
        audit.record(actor.id(), "EDIT_DOCUMENT_DRAFT", "version:" + versionId, request.changeNote());
        Map<String, Object> result = version(versionId, actor);
        result.put("taskId", taskId);
        return result;
    }

    @Transactional
    public void discardDraft(long versionId, Actor actor) {
        Map<String, Object> version = lockedManagedVersion(versionId, actor);
        if ("DISCARDED".equals(version.get("status"))) {
            return;
        }
        requireEditableDraft(version);
        db.update("UPDATE document_version SET status='DISCARDED' WHERE id=?", versionId);
        audit.record(actor.id(), "DISCARD_DOCUMENT_DRAFT", "version:" + versionId, "放弃未发布版本");
    }

    private Map<String, Object> lockedManagedVersion(long versionId, Actor actor) {
        long documentId = number(db.one("SELECT document_id FROM document_version WHERE id=?", versionId).get("documentId"));
        Map<String, Object> document = db.one("SELECT * FROM document WHERE id=? AND status<>'DELETED' FOR UPDATE", documentId);
        requireManagedBase(number(document.get("knowledgeBaseId")), actor);
        if (document.get("currentVersionId") != null && number(document.get("currentVersionId")) == versionId) {
            throw ApiException.conflict("当前发布版本不能原位修改或放弃，请创建修订版本");
        }
        return db.one("SELECT * FROM document_version WHERE id=? FOR UPDATE", versionId);
    }

    private void requireEditableDraft(Map<String, Object> version) {
        String status = String.valueOf(version.get("status"));
        if (!List.of("DRAFT", "FAILED", "READY").contains(status)) {
            throw ApiException.conflict("仅未发布且处理已结束的版本可以继续编辑或放弃");
        }
    }

    @Transactional
    public Map<String, Object> uploadRevision(long id, MultipartFile file, String changeNote, Actor actor) {
        Map<String, Object> document = db.one("SELECT * FROM document WHERE id=? AND status<>'DELETED'", id);
        long baseId = number(document.get("knowledgeBaseId"));
        requireManagedBase(baseId, actor);
        db.one("SELECT id FROM knowledge_base WHERE id=? FOR UPDATE", baseId);
        db.one("SELECT id FROM document WHERE id=? AND status<>'DELETED' FOR UPDATE", id);
        if (changeNote == null || changeNote.isBlank() || changeNote.length() > 1000) {
            throw ApiException.badRequest("请填写 1 至 1000 字的修改说明");
        }
        String submittedName = file.getOriginalFilename() == null ? "document.txt" : file.getOriginalFilename().replace('\\', '/');
        String filename = submittedName.substring(submittedName.lastIndexOf('/') + 1);
        if (filename.length() > 240 || filename.chars().anyMatch(Character::isISOControl)) {
            throw ApiException.badRequest("文件名称无效或超过 240 字");
        }
        String extension = parser.extension(filename);
        if (file.isEmpty() || file.getSize() > 50L * 1024 * 1024) {
            throw ApiException.badRequest("文件大小须在 1 字节至 50 MB 之间");
        }
        Path savedFile = storage.resolve(UUID.randomUUID() + "." + extension);
        try {
            byte[] data = file.getBytes();
            String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
            if (duplicateFileCount(baseId, hash) > 0) {
                throw ApiException.conflict("此文件已存在于当前知识库，请选择已有版本或上传不同文件");
            }
            Files.createDirectories(storage);
            Files.write(savedFile, data);
            cleanupOnRollback(savedFile);
            int versionNo = (int) db.count("SELECT COALESCE(MAX(version_no),0) FROM document_version WHERE document_id=?", id) + 1;
            long versionId = db.insert("INSERT INTO document_version(document_id,version_no,content,change_note,status,filename,storage_path,file_size,content_hash,created_by) VALUES(?,?,?,?,?,?,?,?,?,?)", id, versionNo, "", changeNote.strip(), "PROCESSING", filename, savedFile.toString(), data.length, hash, actor.id());
            long taskId = db.insert("INSERT INTO index_task(version_id,status) VALUES(?,?)", versionId, "PENDING");
            audit.record(actor.id(), "UPLOAD_DOCUMENT_REVISION", "document:" + id, changeNote);
            Map<String, Object> result = version(versionId, actor);
            result.put("taskId", taskId);
            return result;
        } catch (ApiException exception) {
            cleanupFile(savedFile);
            throw exception;
        } catch (Exception exception) {
            cleanupFile(savedFile);
            throw ApiException.badRequest("文件保存失败，请重试");
        }
    }

    @Transactional
    public Map<String, Object> reindex(long versionId, Actor actor) {
        long documentId = number(db.one("SELECT document_id FROM document_version WHERE id=?", versionId).get("documentId"));
        Map<String, Object> document = db.one("SELECT * FROM document WHERE id=? AND status<>'DELETED' FOR UPDATE", documentId);
        Map<String, Object> version = db.one("SELECT * FROM document_version WHERE id=? FOR UPDATE", versionId);
        requireManagedBase(number(document.get("knowledgeBaseId")), actor);
        String state = String.valueOf(version.get("status"));
        if (state.equals("PROCESSING")) {
            throw ApiException.conflict("该版本正在处理中");
        }
        if (state.equals("PUBLISHED") || state.equals("ARCHIVED")) {
            throw ApiException.conflict("请创建修订版本后重建索引，以保留历史引用");
        }
        if (state.equals("DISCARDED")) {
            throw ApiException.conflict("该修订已放弃，请创建新的修订版本");
        }
        db.update("UPDATE document_version SET status='PROCESSING' WHERE id=?", versionId);
        long taskId = db.insert("INSERT INTO index_task(version_id,status,error_message,chunk_count) VALUES(?,?,?,?)", versionId, "PENDING", "", 0);
        audit.record(actor.id(), "REINDEX_DOCUMENT", "version:" + versionId, "重建索引");
        return db.one("SELECT * FROM index_task WHERE id=?", taskId);
    }

    @Transactional
    public Map<String, Object> publish(long versionId, Actor actor) {
        Map<String, Object> version = db.one("SELECT * FROM document_version WHERE id=?", versionId);
        long documentId = number(version.get("documentId"));
        Map<String, Object> document = db.one("SELECT * FROM document WHERE id=? AND status<>'DELETED' FOR UPDATE", documentId);
        requireManagedBase(number(document.get("knowledgeBaseId")), actor);
        version = db.one("SELECT * FROM document_version WHERE id=? FOR UPDATE", versionId);
        if (Objects.equals(document.get("currentVersionId"), versionId) && "ACTIVE".equals(document.get("status"))) {
            return document(documentId, actor);
        }
        if (!"READY".equals(version.get("status")) && !"ARCHIVED".equals(version.get("status")) && !"PUBLISHED".equals(version.get("status"))) {
            throw ApiException.conflict("索引构建完成后才能发布");
        }
        if (db.count("SELECT COUNT(*) FROM index_task WHERE version_id=? AND status='SUCCESS'", versionId) == 0) {
            throw ApiException.conflict("该版本尚无可用索引");
        }
        db.update("UPDATE document_version SET status='ARCHIVED' WHERE document_id=? AND status='PUBLISHED'", documentId);
        db.update("UPDATE document_version SET status='PUBLISHED',published_at=CURRENT_TIMESTAMP WHERE id=?", versionId);
        db.update("UPDATE document SET current_version_id=?,status='ACTIVE' WHERE id=?", versionId, documentId);
        audit.record(actor.id(), "PUBLISH_DOCUMENT", "document:" + documentId, "发布版本 v" + version.get("versionNo"));
        return document(documentId, actor);
    }

    @Transactional
    public Map<String, Object> restore(long documentId, long versionId, Actor actor) {
        db.one("SELECT id FROM document_version WHERE id=? AND document_id=?", versionId, documentId);
        return publish(versionId, actor);
    }

    @Transactional
    public Map<String, Object> metadata(long documentId, KnowledgeRequests.DocumentMetadata request, Actor actor) {
        Map<String, Object> document = db.one("SELECT * FROM document WHERE id=? AND status<>'DELETED'", documentId);
        long baseId = number(document.get("knowledgeBaseId"));
        requireManagedBase(baseId, actor);
        db.one("SELECT id FROM knowledge_base WHERE id=? FOR UPDATE", baseId);
        db.one("SELECT id FROM document WHERE id=? AND status<>'DELETED' FOR UPDATE", documentId);
        validateMetadata(baseId, request.categoryId(), request.tags());
        db.update("UPDATE document SET title=?,description=?,category_id=?,tags=? WHERE id=?", request.title().strip(), clean(request.description()), request.categoryId(), writeTags(request.tags()), documentId);
        audit.record(actor.id(), "EDIT_DOCUMENT_METADATA", "document:" + documentId, request.title());
        return document(documentId, actor);
    }

    @Transactional
    public void batchMetadata(long baseId, KnowledgeRequests.BatchMetadata request, Actor actor) {
        requireManagedBase(baseId, actor);
        db.one("SELECT id FROM knowledge_base WHERE id=? FOR UPDATE", baseId);
        validateMetadata(baseId, request.categoryId(), request.tags());
        List<Long> ids = request.documentIds().stream().distinct().sorted().toList();
        for (long id : ids) {
            db.one("SELECT id FROM document WHERE id=? AND knowledge_base_id=? AND status<>'DELETED' FOR UPDATE", id, baseId);
        }
        for (long id : ids) {
            db.update("UPDATE document SET category_id=?,tags=? WHERE id=?", request.categoryId(), writeTags(request.tags()), id);
        }
        audit.record(actor.id(), "BATCH_EDIT_DOCUMENT_METADATA", "knowledgeBase:" + baseId, "文档：" + ids);
    }

    @Transactional
    public void disable(long documentId, boolean delete, Actor actor) {
        Map<String, Object> document = db.one("SELECT * FROM document WHERE id=? AND status<>'DELETED' FOR UPDATE", documentId);
        requireManagedBase(number(document.get("knowledgeBaseId")), actor);
        db.update("UPDATE document SET status=? WHERE id=?", delete ? "DELETED" : "DISABLED", documentId);
        audit.record(actor.id(), delete ? "DELETE_DOCUMENT" : "DISABLE_DOCUMENT", "document:" + documentId, String.valueOf(document.get("title")));
    }

    public List<Map<String, Object>> tasks(Actor actor) {
        requireAdmin(actor);
        String sql = "SELECT t.*,v.document_id,v.version_no,v.index_mode,d.title,d.knowledge_base_id FROM index_task t JOIN document_version v ON v.id=t.version_id JOIN document d ON d.id=v.document_id WHERE d.status<>'DELETED'";
        if (actor.isSuperAdmin()) {
            return db.list(sql + " ORDER BY t.id DESC LIMIT 200");
        }
        return db.list(sql + " AND EXISTS (SELECT 1 FROM knowledge_base k WHERE k.id=d.knowledge_base_id AND (k.owner_id=? OR EXISTS (SELECT 1 FROM knowledge_member m WHERE m.knowledge_base_id=k.id AND m.user_id=?))) ORDER BY t.id DESC LIMIT 200", actor.id(), actor.id());
    }

    private void validateMetadata(long baseId, Long categoryId, List<String> tags) {
        if (categoryId != null) {
            db.one("SELECT id FROM category WHERE id=? AND knowledge_base_id=?", categoryId, baseId);
        }
        if (tags != null) {
            if (tags.size() > 20 || tags.stream().anyMatch(tag -> tag == null || tag.isBlank() || tag.length() > 40)) {
                throw ApiException.badRequest("最多选择 20 个有效标签，每个标签最多 40 字");
            }
            for (String tag : tags) {
                if (db.count("SELECT COUNT(*) FROM tag WHERE knowledge_base_id=? AND name=?", baseId, tag) == 0) {
                    throw ApiException.badRequest("请先在当前知识库创建标签：" + tag);
                }
            }
        }
    }

    private void decorateDocument(Map<String, Object> document) {
        document.put("tags", readTags(document.get("tags")));
    }

    public List<String> readTags(Object value) {
        if (value == null || value.toString().isBlank()) {
            return List.of();
        }
        try {
            return json.readValue(value.toString(), new TypeReference<List<String>>() { });
        } catch (Exception exception) {
            throw ApiException.badRequest("标签格式应为 JSON 字符串数组");
        }
    }

    private String writeTags(List<String> tags) {
        try {
            return json.writeValueAsString(tags == null ? List.of() : tags.stream().distinct().toList());
        } catch (Exception exception) {
            throw ApiException.badRequest("标签内容无效");
        }
    }

    private long duplicateFileCount(long baseId, String hash) {
        return db.count("SELECT COUNT(*) FROM document_version v JOIN document d ON d.id=v.document_id WHERE d.knowledge_base_id=? AND v.content_hash=? AND d.status<>'DELETED'", baseId, hash);
    }

    private void cleanupFile(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException ignored) {
            // An orphaned upload is not published and can be cleaned by storage maintenance.
        }
    }

    private void cleanupOnRollback(Path file) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    if (status != STATUS_COMMITTED) {
                        cleanupFile(file);
                    }
                }
            });
        }
    }

    private static void requireAdmin(Actor actor) {
        if (!actor.isAdmin()) {
            throw ApiException.forbidden();
        }
    }

    private static String clean(String value) {
        return value == null ? "" : value.strip();
    }

    public static long number(Object value) {
        return ((Number) value).longValue();
    }

    private static boolean bool(Object value) {
        return Boolean.TRUE.equals(value) || value instanceof Number number && number.intValue() != 0;
    }
}
