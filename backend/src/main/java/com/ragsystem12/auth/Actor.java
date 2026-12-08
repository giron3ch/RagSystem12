package com.ragsystem12.auth;

public record Actor(long id, String username, String displayName, String role) {
    public boolean isAdmin() { return "ADMIN".equals(role) || isSuperAdmin(); }
    public boolean isSuperAdmin() { return "SUPER_ADMIN".equals(role); }
}
