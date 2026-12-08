package com.ragsystem12.common;

import com.ragsystem12.rag.SearchIndexService;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** First-run teaching dataset. Never overwrites an existing database. */
@Component
@ConditionalOnProperty(name = "rag.seed", havingValue = "true")
public class DemoDataInitializer implements ApplicationRunner {
    private final Db db;
    private final PasswordEncoder passwords;
    private final SearchIndexService index;

    public DemoDataInitializer(Db db, PasswordEncoder passwords, SearchIndexService index) {
        this.db = db;
        this.passwords = passwords;
        this.index = index;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (db.count("SELECT COUNT(*) FROM app_user") != 0) return;
        user("student", "Student@123", "同学", "USER");
        long admin = user("admin", "Admin@123", "知识管理员", "ADMIN");
        user("root", "Root@123", "超级管理员", "SUPER_ADMIN");
        long javaBase = base("Java 开发", "Java 语言、集合与后端开发", admin);
        long databaseBase = base("数据库", "关系型数据库、SQL 与事务", admin);
        long ragBase = base("RAG 技术", "检索增强生成与知识库建设", admin);
        document(javaBase, admin, "Java 集合与线程安全", "集合框架", """
                # ArrayList 与 LinkedList
                ArrayList 使用可调整大小的数组保存元素，通过下标读取元素的时间复杂度为 O(1)。
                LinkedList 使用双向链表，按下标访问时需要遍历节点。选择集合时，应结合访问模式和实际测量判断。
                ArrayList 与 LinkedList 都不提供通用的并发修改安全保证。

                # HashMap 与 ConcurrentHashMap
                HashMap 用于保存键值映射，允许一个 null 键和多个 null 值，本身不是线程安全的。
                多线程共享并修改映射时，可以使用 ConcurrentHashMap。ConcurrentHashMap 不允许 null 键和值。
                对于检查后更新的组合操作，应使用 computeIfAbsent、compute、merge 等相应原子操作。
                """);
        document(databaseBase, admin, "MySQL 事务基础", "事务", """
                # 事务的 ACID 特性
                事务的四个基本特性是原子性、一致性、隔离性和持久性。
                原子性表示一组操作全部完成或全部回滚；一致性表示事务前后满足约束。
                隔离性控制并发事务之间的影响；持久性表示成功提交的数据按数据库的持久化配置保存。

                # 事务隔离级别
                常见的隔离级别有读未提交、读已提交、可重复读和串行化。
                MySQL InnoDB 默认隔离级别为可重复读。普通一致性读通过 MVCC 读取快照。
                事务应尽量短小，避免在持有数据库锁时执行耗时的外部模型请求。
                """);
        document(ragBase, admin, "RAG 工作流程", "检索增强生成", """
                # RAG 是什么
                RAG 是检索增强生成。系统先从知识库检索与问题相关的资料，再把资料和问题交给大语言模型生成回答。
                RAG 使用外部知识作为上下文，不需要因为文档更新就重新训练大模型。

                # 文档处理与发布
                管理员上传文档后，系统提取文本、切分片段并建立检索索引。完成处理的版本通过发布成为当前有效知识。
                新版本发布之前，原来已经发布的版本继续提供问答服务。引用记录保留回答当时使用的文档版本与片段。

                # 混合检索
                关键词检索适合精确术语匹配，语义检索通过嵌入向量找出含义接近的片段。
                RRF 通过各检索通道中的排名合并候选，避免直接比较不同算法的原始得分。
                最终把排名靠前的片段交给大模型，回答展示资料来源。资料不足时应说明知识库没有足够依据。
                """);
    }

    private long user(String username, String password, String displayName, String role) {
        return db.insert("INSERT INTO app_user(username,password_hash,display_name,role) VALUES (?,?,?,?)",
                username, passwords.encode(password), displayName, role);
    }

    private long base(String name, String description, long owner) {
        return db.insert("INSERT INTO knowledge_base(name,description,owner_id) VALUES (?,?,?)", name, description, owner);
    }

    private void document(long baseId, long owner, String title, String tag, String content) {
        long category = db.insert("INSERT INTO category(knowledge_base_id,name) VALUES (?,?)", baseId, tag);
        db.insert("INSERT INTO tag(knowledge_base_id,name) VALUES (?,?)", baseId, tag);
        long document = db.insert("INSERT INTO document(knowledge_base_id,title,category_id,tags,created_by) VALUES (?,?,?,?,?)",
                baseId, title, category, "[\"" + tag + "\"]", owner);
        long version = db.insert("INSERT INTO document_version(document_id,version_no,content,change_note,created_by) VALUES (?,1,?,'初始教学资料',?)",
                document, content, owner);
        String[] sections = content.strip().split("\\n\\s*\\n");
        for (int i = 0; i < sections.length; i++) {
            String heading = sections[i].split("\\n", 2)[0].replaceFirst("^#+\\s*", "");
            db.insert("INSERT INTO chunk(version_id,ordinal_no,heading,content,position_label) VALUES (?,?,?,?,?)",
                    version, i + 1, heading, sections[i].strip(), "片段 " + (i + 1) + " · " + heading);
        }
        String mode = index.indexVersion(version);
        db.update("UPDATE document_version SET status='PUBLISHED',index_mode=?,published_at=CURRENT_TIMESTAMP WHERE id=?", mode, version);
        db.update("UPDATE document SET current_version_id=? WHERE id=?", version, document);
        db.insert("INSERT INTO index_task(version_id,status,chunk_count,started_at,completed_at) VALUES (?,'SUCCESS',?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", version, sections.length);
    }
}
