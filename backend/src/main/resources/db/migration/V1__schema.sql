CREATE TABLE app_user (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 username VARCHAR(40) NOT NULL UNIQUE,
 password_hash VARCHAR(100) NOT NULL,
 display_name VARCHAR(60) NOT NULL,
 role VARCHAR(20) NOT NULL,
 enabled BOOLEAN NOT NULL DEFAULT TRUE,
 disabled_reason VARCHAR(300) NOT NULL DEFAULT '',
 created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE auth_session (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 token_hash VARCHAR(64) NOT NULL UNIQUE,
 user_id BIGINT NOT NULL,
 expires_at TIMESTAMP NOT NULL,
 FOREIGN KEY(user_id) REFERENCES app_user(id)
);
CREATE TABLE knowledge_base (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 name VARCHAR(100) NOT NULL,
 description VARCHAR(1000) NOT NULL DEFAULT '',
 enabled BOOLEAN NOT NULL DEFAULT TRUE,
 owner_id BIGINT NOT NULL,
 created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 FOREIGN KEY(owner_id) REFERENCES app_user(id)
);
CREATE TABLE knowledge_member (
 knowledge_base_id BIGINT NOT NULL,
 user_id BIGINT NOT NULL,
 PRIMARY KEY(knowledge_base_id,user_id),
 FOREIGN KEY(knowledge_base_id) REFERENCES knowledge_base(id),
 FOREIGN KEY(user_id) REFERENCES app_user(id)
);
CREATE TABLE category (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 knowledge_base_id BIGINT NOT NULL,
 parent_id BIGINT NULL,
 name VARCHAR(80) NOT NULL,
 description VARCHAR(1000) NOT NULL DEFAULT '',
 FOREIGN KEY(knowledge_base_id) REFERENCES knowledge_base(id),
 FOREIGN KEY(parent_id) REFERENCES category(id)
);
CREATE TABLE tag (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 knowledge_base_id BIGINT NOT NULL,
 name VARCHAR(40) NOT NULL,
 UNIQUE(knowledge_base_id,name),
 FOREIGN KEY(knowledge_base_id) REFERENCES knowledge_base(id)
);
CREATE TABLE document (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 knowledge_base_id BIGINT NOT NULL,
 title VARCHAR(200) NOT NULL,
 description VARCHAR(1000) NOT NULL DEFAULT '',
 category_id BIGINT NULL,
 tags VARCHAR(2000) NOT NULL DEFAULT '[]',
 filename VARCHAR(255) NOT NULL DEFAULT '',
 storage_path VARCHAR(1000) NOT NULL DEFAULT '',
 content_hash VARCHAR(64) NOT NULL DEFAULT '',
 status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
 current_version_id BIGINT NULL,
 created_by BIGINT NOT NULL,
 created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 FOREIGN KEY(knowledge_base_id) REFERENCES knowledge_base(id),
 FOREIGN KEY(category_id) REFERENCES category(id),
 FOREIGN KEY(created_by) REFERENCES app_user(id)
);
CREATE INDEX idx_document_base ON document(knowledge_base_id,status);
CREATE TABLE document_version (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 document_id BIGINT NOT NULL,
 version_no INT NOT NULL,
 content LONGTEXT NOT NULL,
 change_note VARCHAR(1000) NOT NULL DEFAULT '',
 status VARCHAR(20) NOT NULL DEFAULT 'DRAFT',
 index_mode VARCHAR(20) NOT NULL DEFAULT '',
 embedding_model VARCHAR(200) NOT NULL DEFAULT '',
 filename VARCHAR(255) NOT NULL DEFAULT '',
 storage_path VARCHAR(1000) NOT NULL DEFAULT '',
 file_size BIGINT NOT NULL DEFAULT 0,
 content_hash VARCHAR(64) NOT NULL DEFAULT '',
 created_by BIGINT NOT NULL,
 created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 published_at TIMESTAMP NULL,
 UNIQUE(document_id,version_no),
 FOREIGN KEY(document_id) REFERENCES document(id),
 FOREIGN KEY(created_by) REFERENCES app_user(id)
);
CREATE TABLE chunk (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 version_id BIGINT NOT NULL,
 ordinal_no INT NOT NULL,
 heading VARCHAR(300) NOT NULL DEFAULT '',
 content LONGTEXT NOT NULL,
 position_label VARCHAR(200) NOT NULL DEFAULT '',
 UNIQUE(version_id,ordinal_no),
 FOREIGN KEY(version_id) REFERENCES document_version(id)
);
CREATE TABLE index_task (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 version_id BIGINT NOT NULL,
 status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
 error_message VARCHAR(1000) NOT NULL DEFAULT '',
 chunk_count INT NOT NULL DEFAULT 0,
 started_at TIMESTAMP NULL,
 completed_at TIMESTAMP NULL,
 created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 FOREIGN KEY(version_id) REFERENCES document_version(id)
);
CREATE TABLE conversation (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 user_id BIGINT NOT NULL,
 title VARCHAR(120) NOT NULL,
 created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 deleted BOOLEAN NOT NULL DEFAULT FALSE,
 FOREIGN KEY(user_id) REFERENCES app_user(id)
);
CREATE TABLE chat_message (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 conversation_id BIGINT NOT NULL,
 role VARCHAR(20) NOT NULL,
 content LONGTEXT NOT NULL,
 status VARCHAR(30) NOT NULL,
 knowledge_base_ids VARCHAR(2000) NOT NULL DEFAULT '[]',
 request_id VARCHAR(64) NULL,
 elapsed_ms INT NOT NULL DEFAULT 0,
 created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 UNIQUE(conversation_id,role,request_id),
 FOREIGN KEY(conversation_id) REFERENCES conversation(id)
);
CREATE TABLE citation (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 message_id BIGINT NOT NULL,
 chunk_id BIGINT NOT NULL,
 document_id BIGINT NOT NULL,
 version_id BIGINT NOT NULL,
 label INT NOT NULL,
 title VARCHAR(200) NOT NULL,
 version_no INT NOT NULL,
 position_label VARCHAR(200) NOT NULL DEFAULT '',
 content LONGTEXT NOT NULL,
 score DOUBLE NOT NULL,
 UNIQUE(message_id,label),
 FOREIGN KEY(message_id) REFERENCES chat_message(id),
 FOREIGN KEY(document_id) REFERENCES document(id),
 FOREIGN KEY(version_id) REFERENCES document_version(id)
);
CREATE TABLE favorite (
 user_id BIGINT NOT NULL,
 message_id BIGINT NOT NULL,
 created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 PRIMARY KEY(user_id,message_id),
 FOREIGN KEY(user_id) REFERENCES app_user(id),
 FOREIGN KEY(message_id) REFERENCES chat_message(id)
);
CREATE TABLE feedback (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 user_id BIGINT NOT NULL,
 message_id BIGINT NOT NULL,
 category VARCHAR(40) NOT NULL,
 description VARCHAR(2000) NOT NULL,
 status VARCHAR(30) NOT NULL DEFAULT 'PENDING',
 admin_note VARCHAR(2000) NOT NULL DEFAULT '',
 assigned_to BIGINT NULL,
 document_id BIGINT NULL,
 target_version_id BIGINT NULL,
 created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 FOREIGN KEY(user_id) REFERENCES app_user(id),
 FOREIGN KEY(message_id) REFERENCES chat_message(id),
 FOREIGN KEY(document_id) REFERENCES document(id),
 FOREIGN KEY(target_version_id) REFERENCES document_version(id)
);
CREATE TABLE feedback_event (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 feedback_id BIGINT NOT NULL,
 actor_id BIGINT NOT NULL,
 action VARCHAR(40) NOT NULL,
 note VARCHAR(2000) NOT NULL,
 created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 FOREIGN KEY(feedback_id) REFERENCES feedback(id),
 FOREIGN KEY(actor_id) REFERENCES app_user(id)
);
CREATE TABLE operation_log (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 actor_id BIGINT NOT NULL,
 action VARCHAR(80) NOT NULL,
 target VARCHAR(150) NOT NULL,
 detail VARCHAR(2000) NOT NULL,
 created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE system_setting (
 setting_key VARCHAR(80) PRIMARY KEY,
 setting_value VARCHAR(2000) NOT NULL
);
CREATE TABLE system_error (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 category VARCHAR(80) NOT NULL,
 message VARCHAR(1000) NOT NULL,
 request_id VARCHAR(100) NOT NULL DEFAULT '',
 resolved BOOLEAN NOT NULL DEFAULT FALSE,
 created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
