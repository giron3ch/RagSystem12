package com.ragsystem12.auth;

import com.ragsystem12.common.ApiException;
import com.ragsystem12.common.AuditService;
import com.ragsystem12.common.Db;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    private final Db db;
    private final SessionService sessions;
    private final PasswordEncoder encoder;
    private final AuditService audit;

    public AuthController(Db db, SessionService sessions, PasswordEncoder encoder, AuditService audit) {
        this.db = db;
        this.sessions = sessions;
        this.encoder = encoder;
        this.audit = audit;
    }

    public record LoginRequest(@NotBlank @Size(max=40) String username, @NotBlank @Size(max=72) String password) {}
    public record RegisterRequest(@Pattern(regexp="[A-Za-z0-9_]{3,40}") @NotBlank String username,
                                  @NotBlank @Size(min=8,max=72) String password,
                                  @NotBlank @Size(max=60) String displayName) {}
    public record ProfileRequest(@NotBlank @Size(max=60) String displayName) {}
    public record PasswordRequest(@NotBlank String oldPassword, @NotBlank @Size(min=8,max=72) String newPassword) {}

    @PostMapping("/login")
    public Map<String, Object> login(@Valid @RequestBody LoginRequest request) {
        var row = db.optional("SELECT * FROM app_user WHERE username=?", request.username())
                .orElseThrow(() -> new ApiException(401, "账号或密码不正确"));
        if (!encoder.matches(request.password(), (String) row.get("passwordHash"))) {
            throw new ApiException(401, "账号或密码不正确");
        }
        if (!Boolean.TRUE.equals(row.get("enabled"))) throw new ApiException(403, "账号已停用");
        long id = ((Number) row.get("id")).longValue();
        var actor = new Actor(id, (String)row.get("username"), (String)row.get("displayName"), (String)row.get("role"));
        audit.record(id, "LOGIN", "account", "账号登录");
        return Map.of("token", sessions.create(id), "user", actor);
    }

    @PostMapping("/register")
    @Transactional
    public Map<String, Object> register(@Valid @RequestBody RegisterRequest request) {
        long id = db.insert("INSERT INTO app_user(username,password_hash,display_name,role) VALUES (?,?,?,'USER')",
                request.username(), encoder.encode(request.password()), request.displayName().trim());
        return Map.of("id", id);
    }

    @GetMapping("/me")
    public Actor me() { return CurrentUser.require(); }

    @PostMapping("/logout")
    public Map<String, Object> logout(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) sessions.revoke(header.substring(7));
        return Map.of("success", true);
    }

    @PatchMapping("/profile")
    public Actor profile(@Valid @RequestBody ProfileRequest request) {
        var actor = CurrentUser.require();
        db.update("UPDATE app_user SET display_name=? WHERE id=?", request.displayName().trim(), actor.id());
        return new Actor(actor.id(), actor.username(), request.displayName().trim(), actor.role());
    }

    @PostMapping("/password")
    @Transactional
    public Map<String, Object> password(@Valid @RequestBody PasswordRequest request) {
        var actor = CurrentUser.require();
        String oldHash = (String) db.one("SELECT password_hash FROM app_user WHERE id=?", actor.id()).get("passwordHash");
        if (!encoder.matches(request.oldPassword(), oldHash)) throw ApiException.badRequest("原密码不正确");
        db.update("UPDATE app_user SET password_hash=? WHERE id=?", encoder.encode(request.newPassword()), actor.id());
        sessions.revokeAll(actor.id());
        audit.record(actor.id(), "PASSWORD_CHANGE", "account", "修改密码，登录状态已失效");
        return Map.of("success", true);
    }
}
