package com.ragsystem12.common;

import com.ragsystem12.rag.SearchIndexService;
import com.ragsystem12.knowledge.TextChunker;
import com.ragsystem12.settings.ModelSettingsService;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/** Install the starter material once and extend existing teaching databases in place. */
@Component
@ConditionalOnProperty(name = "rag.seed", havingValue = "true")
public class DemoDataInitializer implements ApplicationRunner {
    private static final String SUPPLEMENT = "demo.knowledge.supplement.1";
    private record Lesson(String filename, String title, String topic) {}
    private record Course(String originalOpening, List<Lesson> lessons) {}
    private static final List<Course> COURSES = List.of(
            new Course("# ArrayList 与 LinkedList", List.of(
                    new Lesson("java-collections.txt", "Java 集合选型与顺序去重", "集合选型"),
                    new Lesson("java-executors.txt", "Java 线程池与任务取消", "并发编程"))),
            new Course("# 事务的 ACID 特性", List.of(
                    new Lesson("mysql-indexes.txt", "MySQL 联合索引与执行计划", "索引优化"),
                    new Lesson("mysql-transactions.txt", "MySQL 库存扣减与事务重试", "并发事务"))),
            new Course("# RAG 是什么", List.of(
                    new Lesson("rag-chunking.txt", "RAG 文档切分与证据边界", "文档切分"),
                    new Lesson("rag-evaluation.txt", "RAG 检索评测与引用核验", "检索评测"))));

    private final Db db;
    private final PasswordEncoder passwords;
    private final SearchIndexService index;
    private final TextChunker chunker;
    private final ModelSettingsService settings;

    public DemoDataInitializer(Db db, PasswordEncoder passwords, SearchIndexService index,
                               TextChunker chunker, ModelSettingsService settings) {
        this.db = db;
        this.passwords = passwords;
        this.index = index;
        this.chunker = chunker;
        this.settings = settings;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (db.count("SELECT COUNT(*) FROM system_setting WHERE setting_key=?", SUPPLEMENT) != 0) return;
        if (db.count("SELECT COUNT(*) FROM app_user") == 0) createStarterData();
        installSupplement();
        db.update("INSERT INTO system_setting(setting_key,setting_value) VALUES (?,'installed')", SUPPLEMENT);
    }

    private void createStarterData() {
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

    private void installSupplement() {
        for (Course course : COURSES) {
            // Identify legacy seed data even after an administrator renames the base or document.
            var base = db.optional("""
                    SELECT k.id,k.owner_id FROM knowledge_base k
                    JOIN document d ON d.knowledge_base_id=k.id
                    JOIN document_version v ON v.document_id=d.id
                    JOIN app_user u ON v.created_by=u.id
                    WHERE u.username='admin' AND v.version_no=1 AND v.change_note='初始教学资料'
                      AND v.content LIKE ? ORDER BY d.id LIMIT 1
                    """, course.originalOpening() + "%");
            if (base.isEmpty()) continue;
            long baseId = ((Number) base.get().get("id")).longValue();
            long owner = ((Number) base.get().get("ownerId")).longValue();
            for (Lesson lesson : course.lessons()) {
                if (db.count("SELECT COUNT(*) FROM document WHERE knowledge_base_id=? AND title=?",
                        baseId, lesson.title()) > 0) continue;
                var resource = new ClassPathResource("demo/knowledge/" + lesson.filename());
                try {
                    document(baseId, owner, lesson.title(), lesson.topic(), resource.getContentAsString(StandardCharsets.UTF_8));
                } catch (IOException exception) {
                    throw new UncheckedIOException("读取教学资料失败：" + lesson.filename(), exception);
                }
            }
        }
    }

    private long user(String username, String password, String displayName, String role) {
        return db.insert("INSERT INTO app_user(username,password_hash,display_name,role) VALUES (?,?,?,?)",
                username, passwords.encode(password), displayName, role);
    }

    private long base(String name, String description, long owner) {
        return db.insert("INSERT INTO knowledge_base(name,description,owner_id) VALUES (?,?,?)", name, description, owner);
    }

    private void document(long baseId, long owner, String title, String tag, String content) {
        long category = db.optional("SELECT id FROM category WHERE knowledge_base_id=? AND name=? AND parent_id IS NULL ORDER BY id LIMIT 1", baseId, tag)
                .map(row -> ((Number) row.get("id")).longValue())
                .orElseGet(() -> db.insert("INSERT INTO category(knowledge_base_id,name) VALUES (?,?)", baseId, tag));
        if (db.count("SELECT COUNT(*) FROM tag WHERE knowledge_base_id=? AND name=?", baseId, tag) == 0) {
            db.insert("INSERT INTO tag(knowledge_base_id,name) VALUES (?,?)", baseId, tag);
        }
        long document = db.insert("INSERT INTO document(knowledge_base_id,title,category_id,tags,created_by) VALUES (?,?,?,?,?)",
                baseId, title, category, "[\"" + tag + "\"]", owner);
        long version = db.insert("INSERT INTO document_version(document_id,version_no,content,change_note,created_by) VALUES (?,1,?,'初始教学资料',?)",
                document, content, owner);
        Map<String, Object> configuration = settings.current();
        var pieces = chunker.split(content, (int) configuration.get("chunkSize"), (int) configuration.get("chunkOverlap"));
        for (var piece : pieces) {
            db.insert("INSERT INTO chunk(version_id,ordinal_no,heading,content,position_label) VALUES (?,?,?,?,?)",
                    version, piece.ordinal(), piece.heading(), piece.content(), piece.positionLabel());
        }
        String mode = index.indexKeywordVersion(version);
        db.update("UPDATE document_version SET status='PUBLISHED',index_mode=?,published_at=CURRENT_TIMESTAMP WHERE id=?", mode, version);
        db.update("UPDATE document SET current_version_id=? WHERE id=?", version, document);
        db.insert("INSERT INTO index_task(version_id,status,chunk_count,started_at,completed_at) VALUES (?,'SUCCESS',?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", version, pieces.size());
    }
}
