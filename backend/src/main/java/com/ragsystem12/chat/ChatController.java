package com.ragsystem12.chat;

import com.ragsystem12.auth.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
@Validated
public class ChatController {
    private final ChatService chat;
    public ChatController(ChatService chat) {
        this.chat = chat;
    }

    @GetMapping("/conversations")
    public List<Map<String, Object>> conversations(@RequestParam(defaultValue = "") @Size(max = 200) String query) {
        return chat.conversations(CurrentUser.require(), query);
    }

    @PostMapping("/conversations")
    public Map<String, Object> create(@Valid @RequestBody ChatRequests.Conversation request) {
        return chat.create(CurrentUser.require(), request.title());
    }

    @PatchMapping("/conversations/{id}")
    public Map<String, Object> rename(@PathVariable long id, @Valid @RequestBody ChatRequests.Rename request) {
        return chat.rename(CurrentUser.require(), id, request.title());
    }

    @DeleteMapping("/conversations/{id}")
    public void delete(@PathVariable long id) {
        chat.delete(CurrentUser.require(), id);
    }

    @GetMapping("/conversations/{id}/messages")
    public List<Map<String, Object>> messages(@PathVariable long id) {
        return chat.messages(CurrentUser.require(), id);
    }

    @PostMapping("/conversations/{id}/messages")
    public Map<String, Object> ask(@PathVariable long id, @Valid @RequestBody ChatRequests.Ask request) {
        return chat.ask(CurrentUser.require(), id, request);
    }

    @PostMapping("/conversations/{id}/cancel")
    public void cancel(@PathVariable long id, @Valid @RequestBody ChatRequests.Cancel request) {
        chat.cancel(CurrentUser.require(), id, request.requestId());
    }

    @GetMapping("/favorites")
    public List<Map<String, Object>> favorites() {
        return chat.favorites(CurrentUser.require());
    }

    @PostMapping("/favorites/{messageId}")
    public void favorite(@PathVariable long messageId) {
        chat.favorite(CurrentUser.require(), messageId, true);
    }

    @DeleteMapping("/favorites/{messageId}")
    public void unfavorite(@PathVariable long messageId) {
        chat.favorite(CurrentUser.require(), messageId, false);
    }

    @GetMapping("/citations/{id}")
    public Map<String, Object> citation(@PathVariable long id) {
        return chat.citation(CurrentUser.require(), id);
    }
}
