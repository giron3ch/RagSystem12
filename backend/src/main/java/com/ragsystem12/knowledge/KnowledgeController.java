package com.ragsystem12.knowledge;

import com.ragsystem12.auth.CurrentUser;
import jakarta.validation.Valid;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class KnowledgeController {
    private final KnowledgeService knowledge;

    public KnowledgeController(KnowledgeService knowledge) {
        this.knowledge = knowledge;
    }

    @GetMapping("/knowledge-bases")
    public List<Map<String, Object>> bases() {
        return knowledge.bases(CurrentUser.require());
    }

    @PostMapping("/knowledge-bases")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> createBase(@Valid @RequestBody KnowledgeRequests.KnowledgeBase request) {
        return knowledge.createBase(request, CurrentUser.requireAdmin());
    }

    @PutMapping("/knowledge-bases/{id}")
    public Map<String, Object> updateBase(@PathVariable long id, @Valid @RequestBody KnowledgeRequests.KnowledgeBase request) {
        return knowledge.updateBase(id, request, CurrentUser.requireAdmin());
    }

    @DeleteMapping("/knowledge-bases/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteBase(@PathVariable long id) {
        knowledge.deleteBase(id, CurrentUser.requireAdmin());
    }

    @GetMapping("/knowledge-bases/{id}/categories")
    public List<Map<String, Object>> categories(@PathVariable long id) {
        return knowledge.categories(id, CurrentUser.require());
    }

    @PostMapping("/knowledge-bases/{id}/categories")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> createCategory(@PathVariable long id, @Valid @RequestBody KnowledgeRequests.Category request) {
        return knowledge.saveCategory(id, null, request, CurrentUser.requireAdmin());
    }

    @PutMapping("/categories/{id}")
    public Map<String, Object> updateCategory(@PathVariable long id, @Valid @RequestBody KnowledgeRequests.Category request) {
        return knowledge.saveCategory(knowledge.categoryBase(id), id, request, CurrentUser.requireAdmin());
    }

    @DeleteMapping("/categories/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteCategory(@PathVariable long id, @RequestParam(required = false) Long replacementId) {
        knowledge.deleteCategory(id, replacementId, CurrentUser.requireAdmin());
    }

    @GetMapping("/knowledge-bases/{id}/tags")
    public List<Map<String, Object>> tags(@PathVariable long id) {
        return knowledge.tags(id, CurrentUser.require());
    }

    @PostMapping("/knowledge-bases/{id}/tags")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> createTag(@PathVariable long id, @Valid @RequestBody KnowledgeRequests.Tag request) {
        return knowledge.saveTag(id, null, request, CurrentUser.requireAdmin());
    }

    @PutMapping("/tags/{id}")
    public Map<String, Object> updateTag(@PathVariable long id, @Valid @RequestBody KnowledgeRequests.Tag request) {
        return knowledge.saveTag(knowledge.tagBase(id), id, request, CurrentUser.requireAdmin());
    }

    @DeleteMapping("/tags/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteTag(@PathVariable long id) {
        knowledge.deleteTag(id, CurrentUser.requireAdmin());
    }

    @GetMapping("/knowledge-bases/{id}/documents")
    public List<Map<String, Object>> documents(@PathVariable long id,
                                             @RequestParam(required = false) String query,
                                             @RequestParam(required = false) Long categoryId,
                                             @RequestParam(required = false) String tag) {
        return knowledge.documents(id, query, categoryId, tag, CurrentUser.require());
    }

    @PostMapping(value = "/knowledge-bases/{id}/documents", consumes = "multipart/form-data")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> upload(@PathVariable long id, @RequestParam MultipartFile file,
                                      @RequestParam(required = false) String title,
                                      @RequestParam(required = false) Long categoryId,
                                      @RequestParam(defaultValue = "[]") String tags) {
        return knowledge.upload(id, file, title, categoryId, knowledge.readTags(tags), CurrentUser.requireAdmin());
    }

    @PostMapping("/knowledge-bases/{id}/documents/text")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> createText(@PathVariable long id, @Valid @RequestBody KnowledgeRequests.TextDocument request) {
        return knowledge.createText(id, request, CurrentUser.requireAdmin());
    }

    @GetMapping("/documents/{id}")
    public Map<String, Object> document(@PathVariable long id) {
        return knowledge.document(id, CurrentUser.require());
    }

    @GetMapping("/versions/{id}")
    public Map<String, Object> version(@PathVariable long id) {
        return knowledge.version(id, CurrentUser.require());
    }

    @GetMapping("/versions/{id}/file")
    public ResponseEntity<Resource> originalFile(@PathVariable long id) {
        KnowledgeService.OriginalFile original = knowledge.originalFile(id, CurrentUser.require());
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .contentLength(original.size())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(original.filename(), StandardCharsets.UTF_8).build().toString())
                .body(new FileSystemResource(original.path()));
    }

    @PostMapping("/documents/{id}/versions")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> revise(@PathVariable long id, @Valid @RequestBody KnowledgeRequests.Revision request) {
        return knowledge.revise(id, request, CurrentUser.requireAdmin());
    }

    @PutMapping("/versions/{id}")
    public Map<String, Object> editDraft(@PathVariable long id, @Valid @RequestBody KnowledgeRequests.Revision request) {
        return knowledge.editDraft(id, request, CurrentUser.requireAdmin());
    }

    @DeleteMapping("/versions/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void discardDraft(@PathVariable long id) {
        knowledge.discardDraft(id, CurrentUser.requireAdmin());
    }

    @PostMapping(value = "/documents/{id}/versions/upload", consumes = "multipart/form-data")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> uploadRevision(@PathVariable long id, @RequestParam MultipartFile file,
                                             @RequestParam String changeNote) {
        return knowledge.uploadRevision(id, file, changeNote, CurrentUser.requireAdmin());
    }

    @PostMapping("/versions/{id}/index")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, Object> reindex(@PathVariable long id) {
        return knowledge.reindex(id, CurrentUser.requireAdmin());
    }

    @PostMapping("/versions/{id}/publish")
    public Map<String, Object> publish(@PathVariable long id) {
        return knowledge.publish(id, CurrentUser.requireAdmin());
    }

    @PostMapping("/documents/{id}/restore/{versionId}")
    public Map<String, Object> restore(@PathVariable long id, @PathVariable long versionId) {
        return knowledge.restore(id, versionId, CurrentUser.requireAdmin());
    }

    @PutMapping("/documents/{id}")
    public Map<String, Object> metadata(@PathVariable long id, @Valid @RequestBody KnowledgeRequests.DocumentMetadata request) {
        return knowledge.metadata(id, request, CurrentUser.requireAdmin());
    }

    @PutMapping("/knowledge-bases/{id}/documents/metadata")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void batchMetadata(@PathVariable long id, @Valid @RequestBody KnowledgeRequests.BatchMetadata request) {
        knowledge.batchMetadata(id, request, CurrentUser.requireAdmin());
    }

    @PostMapping("/documents/{id}/disable")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void disable(@PathVariable long id) {
        knowledge.disable(id, false, CurrentUser.requireAdmin());
    }

    @DeleteMapping("/documents/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteDocument(@PathVariable long id) {
        knowledge.disable(id, true, CurrentUser.requireAdmin());
    }

    @GetMapping("/index-tasks")
    public List<Map<String, Object>> tasks() {
        return knowledge.tasks(CurrentUser.requireAdmin());
    }
}
