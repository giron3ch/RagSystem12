package com.ragsystem12.auth;

import com.ragsystem12.common.Db;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;

@Service
public class SessionService {
    private final Db db;
    private final SecureRandom random = new SecureRandom();
    public SessionService(Db db) { this.db = db; }

    public String create(long userId) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        db.insert("INSERT INTO auth_session(token_hash,user_id,expires_at) VALUES (?,?,?)", hash(token), userId,
                Timestamp.from(Instant.now().plus(8, ChronoUnit.HOURS)));
        db.update("DELETE FROM auth_session WHERE expires_at < CURRENT_TIMESTAMP");
        return token;
    }

    public Optional<Actor> authenticate(String token) {
        if (token == null || token.length() > 256) return Optional.empty();
        return db.optional("""
                SELECT u.id,u.username,u.display_name,u.role FROM auth_session s
                JOIN app_user u ON u.id=s.user_id
                WHERE s.token_hash=? AND s.expires_at>CURRENT_TIMESTAMP AND u.enabled=TRUE
                """, hash(token)).map(row -> new Actor(((Number) row.get("id")).longValue(),
                (String) row.get("username"), (String) row.get("displayName"), (String) row.get("role")));
    }

    public void revoke(String token) { db.update("DELETE FROM auth_session WHERE token_hash=?", hash(token)); }
    public void revokeAll(long userId) { db.update("DELETE FROM auth_session WHERE user_id=?", userId); }

    private String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException error) { throw new IllegalStateException(error); }
    }
}
