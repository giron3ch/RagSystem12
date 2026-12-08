package com.ragsystem12.common;

import org.springframework.stereotype.Service;

@Service
public class AuditService {
    private final Db db;
    public AuditService(Db db) { this.db = db; }
    public void record(long actorId, String action, String target, String detail) {
        db.insert("INSERT INTO operation_log(actor_id,action,target,detail) VALUES (?,?,?,?)",
                actorId, action, target, detail == null ? "" : detail);
    }
}
