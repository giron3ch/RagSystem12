package com.ragsystem12.feedback;

import com.ragsystem12.auth.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.*;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/feedback")
public class FeedbackController {
    private final FeedbackService service;
    public FeedbackController(FeedbackService service) { this.service = service; }

    public record NewFeedback(@Positive long messageId, @NotBlank @Size(max=40) String category,
                              @NotBlank @Size(max=2000) String description) {}
    public record Review(@NotBlank String status, @Size(max=2000) String adminNote, Long documentId, Long targetVersionId) {}

    @GetMapping
    public List<Map<String, Object>> list() { return service.list(CurrentUser.require()); }
    @GetMapping("/{id}")
    public Map<String, Object> detail(@PathVariable long id) { return service.detail(id, CurrentUser.require()); }
    @PostMapping
    public Map<String, Object> submit(@Valid @RequestBody NewFeedback request) {
        return service.submit(CurrentUser.require(), request.messageId(), request.category(), request.description());
    }
    @PatchMapping("/{id}")
    public Map<String, Object> review(@PathVariable long id, @Valid @RequestBody Review request) {
        return service.advance(id, CurrentUser.requireAdmin(), request.status(), request.adminNote(), request.documentId(), request.targetVersionId());
    }
}
