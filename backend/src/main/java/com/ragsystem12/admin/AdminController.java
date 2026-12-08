package com.ragsystem12.admin;

import com.ragsystem12.auth.CurrentUser;
import com.ragsystem12.auth.SessionService;
import com.ragsystem12.common.ApiException;
import com.ragsystem12.common.AuditService;
import com.ragsystem12.common.Db;
import com.ragsystem12.settings.ModelSettingsService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.Set;

@RestController
@RequestMapping("/api")
public class AdminController {
    private final Db db;
    private final PasswordEncoder passwords;
    private final SessionService sessions;
    private final AuditService audit;
    private final ModelSettingsService settings;

    public AdminController(Db db, PasswordEncoder passwords, SessionService sessions,
                           AuditService audit, ModelSettingsService settings) {
        this.db = db; this.passwords = passwords; this.sessions = sessions;
        this.audit = audit; this.settings = settings;
    }

    @GetMapping("/health")
    public Map<String, Object> health() { return Map.of("status", "UP", "application", "智能问答管理系统"); }

    @GetMapping("/system/status")
    public Map<String, Object> status() {
        CurrentUser.require();
        var current = settings.current();
        return Map.of("chatConfigured", current.get("chatConfigured"), "embeddingConfigured", current.get("embeddingConfigured"));
    }

    @GetMapping("/admin/settings")
    public Map<String, Object> settings() { CurrentUser.requireSuperAdmin(); return settings.current(); }

    @PutMapping("/admin/settings")
    public Map<String, Object> settings(@RequestBody Map<String, Object> request) {
        var actor = CurrentUser.requireSuperAdmin();
        var updated = settings.update(request);
        audit.record(actor.id(), "MODEL_SETTINGS", "models", "更新模型及检索参数");
        return updated;
    }

    @GetMapping("/admin/users")
    public List<Map<String, Object>> users(@RequestParam(defaultValue="") String query) {
        var actor = CurrentUser.requireAdmin();
        var users = db.list("SELECT id,username,display_name,role,enabled,disabled_reason,created_at FROM app_user "
                + "WHERE (username LIKE ? OR display_name LIKE ?) " + (actor.isSuperAdmin() ? "" : "AND role='USER' ")
                + "ORDER BY id DESC LIMIT 500", "%" + query + "%", "%" + query + "%");
        if (actor.isSuperAdmin()) {
            for (var user : users) {
                user.put("knowledgeBaseIds", db.list("SELECT knowledge_base_id FROM knowledge_member WHERE user_id=?", user.get("id"))
                        .stream().map(row -> row.get("knowledgeBaseId")).toList());
            }
        }
        return users;
    }

    public record NewUser(@NotBlank @Pattern(regexp="[A-Za-z0-9_]{3,40}") String username,
                          @NotBlank @Size(max=60) String displayName,
                          @NotBlank @Size(min=8,max=72) String password,
                          @NotBlank String role) {}

    @PostMapping("/admin/users")
    public Map<String, Object> addUser(@Valid @RequestBody NewUser request) {
        var actor = CurrentUser.requireSuperAdmin();
        if (!Set.of("USER", "ADMIN").contains(request.role())) throw ApiException.badRequest("请选择普通用户或管理员");
        long id = db.insert("INSERT INTO app_user(username,display_name,password_hash,role) VALUES (?,?,?,?)",
                request.username(), request.displayName(), passwords.encode(request.password()), request.role());
        audit.record(actor.id(), "USER_CREATE", "user/" + id, request.role());
        return Map.of("id", id);
    }

    public record UserChange(@Size(max=60) String displayName, Boolean enabled,
                             @Size(max=300) String disabledReason, List<Long> knowledgeBaseIds) {}

    @PatchMapping("/admin/users/{id}")
    @Transactional
    public Map<String, Object> updateUser(@PathVariable long id, @Valid @RequestBody UserChange request) {
        var actor = CurrentUser.requireAdmin();
        var user = db.one("SELECT id,role FROM app_user WHERE id=? FOR UPDATE", id);
        String role = user.get("role").toString();
        if ("SUPER_ADMIN".equals(role) || (!actor.isSuperAdmin() && !"USER".equals(role))) throw ApiException.forbidden();
        if (request.displayName() != null) {
            if (!actor.isSuperAdmin()) throw ApiException.forbidden();
            if (request.displayName().isBlank()) throw ApiException.badRequest("姓名不能为空");
            db.update("UPDATE app_user SET display_name=? WHERE id=?", request.displayName().trim(), id);
        }
        if (request.enabled() != null) {
            if (!request.enabled() && (request.disabledReason() == null || request.disabledReason().isBlank())) {
                throw ApiException.badRequest("请填写停用原因");
            }
            db.update("UPDATE app_user SET enabled=?,disabled_reason=? WHERE id=?", request.enabled(),
                    request.enabled() ? "" : request.disabledReason(), id);
            if (!request.enabled()) sessions.revokeAll(id);
        }
        if (request.knowledgeBaseIds() != null) {
            if (!actor.isSuperAdmin() || !"ADMIN".equals(role)) throw ApiException.forbidden();
            if (request.knowledgeBaseIds().size() > 100) throw ApiException.badRequest("知识库范围过多");
            db.update("DELETE FROM knowledge_member WHERE user_id=?", id);
            for (Long kbId : request.knowledgeBaseIds().stream().distinct().toList()) {
                db.one("SELECT id FROM knowledge_base WHERE id=?", kbId);
                db.update("INSERT INTO knowledge_member(knowledge_base_id,user_id) VALUES (?,?)", kbId, id);
            }
        }
        audit.record(actor.id(), "USER_UPDATE", "user/" + id, "更新账号状态或管理范围");
        return Map.of("success", true);
    }

    public record ResetPassword(@NotBlank @Size(min=8,max=72) String password) {}

    @PostMapping("/admin/users/{id}/password")
    @Transactional
    public Map<String, Object> resetPassword(@PathVariable long id, @Valid @RequestBody ResetPassword request) {
        var actor = CurrentUser.requireSuperAdmin();
        var target = db.one("SELECT role FROM app_user WHERE id=?", id);
        if (target.get("role").equals("SUPER_ADMIN")) throw ApiException.forbidden();
        db.update("UPDATE app_user SET password_hash=? WHERE id=?", passwords.encode(request.password()), id);
        sessions.revokeAll(id);
        audit.record(actor.id(), "PASSWORD_RESET", "user/" + id, "重置密码");
        return Map.of("success", true);
    }

    @GetMapping("/admin/logs")
    public List<Map<String, Object>> logs(@RequestParam(defaultValue="") String query) {
        CurrentUser.requireSuperAdmin();
        return db.list("""
                SELECT l.*,u.username,u.display_name FROM operation_log l LEFT JOIN app_user u ON u.id=l.actor_id
                WHERE l.action LIKE ? OR l.detail LIKE ? OR u.username LIKE ? ORDER BY l.id DESC LIMIT 500
                """, "%" + query + "%", "%" + query + "%", "%" + query + "%");
    }

    @GetMapping("/admin/errors")
    public List<Map<String, Object>> errors() {
        CurrentUser.requireAdmin();
        return db.list("SELECT * FROM system_error ORDER BY id DESC LIMIT 200");
    }

    @PatchMapping("/admin/errors/{id}")
    public Map<String, Object> resolve(@PathVariable long id, @RequestBody Map<String, Boolean> request) {
        var actor = CurrentUser.requireAdmin();
        db.one("SELECT id FROM system_error WHERE id=?", id);
        db.update("UPDATE system_error SET resolved=? WHERE id=?", Boolean.TRUE.equals(request.get("resolved")), id);
        audit.record(actor.id(), "ERROR_RESOLVE", "error/" + id, "更新异常处理状态");
        return Map.of("success", true);
    }
}
