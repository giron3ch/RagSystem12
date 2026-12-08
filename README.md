# 智能问答管理系统

基于 Java 和 Vue 的智能问答管理系统，项目目录为 `RagSystem12`。支持文档处理与发布、混合检索、来源引用、多轮问答、反馈纠错、账号权限和统计分析。

开发依据：[需求分析.docx](requirements/需求分析.docx)。

课堂讲稿、演示步骤和 RAG 源码入口见 [项目说明.md](项目说明.md)。

## 直接运行

安装 **JDK 21**，在项目根目录打开 PowerShell：

从 GitHub 克隆源码时，先按下方“开发与构建”安装 Maven 和 Node.js，并运行一次 `.\build.ps1` 生成演示包。已有 `release/RagSystem12.jar` 的本地交付目录可以直接启动。

```powershell
.\start.ps1 -Demo
```

访问 http://127.0.0.1:8088 。演示包包含 Vue 页面，`-Demo` 使用项目内的 H2 文件数据库，无需先安装 MySQL。关闭终端或按 `Ctrl+C` 停止。若本机限制 PowerShell 脚本执行，可使用 `powershell -ExecutionPolicy Bypass -File .\start.ps1 -Demo`。

首次启动创建三个账号和三份教学知识资料；后续启动保留已有数据。

| 角色 | 用户名 | 密码 |
| --- | --- | --- |
| 普通用户 | student | Student@123 |
| 管理员 | admin | Admin@123 |
| 超级管理员 | root | Root@123 |

可以先询问“HashMap 是线程安全的吗？”或“RAG 是什么？”。未配置模型时，系统执行真实关键词检索，显示“参考原文”和出处。填写模型配置后启用生成回答；配置嵌入服务并为文档建立新版本索引后，启用语义与关键词混合检索。

## 使用 MySQL

推荐开发数据库为 MySQL 8.0 或 8.4。数据库表由 Flyway 在启动时创建。

```powershell
Copy-Item .env.example .env
docker compose up -d mysql
.\start.ps1
```

上述 Compose 使用本机 `3307` 端口，与 `.env.example` 一致。已有 MySQL 时，创建 `ragsystem12` 数据库和专用用户，修改 `.env` 中的 `DB_URL`、`DB_USERNAME`、`DB_PASSWORD` 后启动即可。已有数据不会因启动被清空。MySQL 和 H2 使用各自数据库；切换数据库时应同时使用独立的 `RAG_DATA_DIR` 保存该数据库对应的文件与索引。

## 配置模型 API

复制 `.env.example` 为 `.env`，填写：

```dotenv
RAG_CHAT_BASE_URL=https://你的服务地址/v1
RAG_CHAT_MODEL=你的对话模型
RAG_CHAT_API_KEY=你的密钥
RAG_EMBEDDING_BASE_URL=https://你的服务地址/v1
RAG_EMBEDDING_MODEL=你的嵌入模型
RAG_EMBEDDING_API_KEY=你的密钥
RAG_EMBEDDING_DIMENSIONS=1024
```

后端分别调用 `POST {BASE_URL}/chat/completions` 和 `POST {BASE_URL}/embeddings`，接口使用 OpenAI 兼容 JSON 格式。两个服务可以使用不同提供商和密钥。嵌入接口需要接受 `input` 数组、`dimensions` 和 `encoding_format=float`，返回带 `index` 的浮点向量；所选模型必须支持配置的维度，范围为 1～1024。对话接口使用非流式返回，页面在等待期间显示生成状态并支持停止。

密钥仅保存在后端环境变量中，修改 `.env` 后重启后端。超级管理员的“模型配置”页面可调整地址、模型名称、检索数量、相似度阈值和分块参数；页面保存的设置优先于同名环境配置。设置地址应填写兼容接口的基础路径，包含提供商要求的 `/v1` 等前缀，不附加 `/chat/completions` 或 `/embeddings`。

向量模型或维度变更后，为文档创建修订版本，完成索引并发布。旧版本继续参与关键词检索；只有与当前嵌入配置一致的向量参与语义检索。模型未配置、知识不足、调用失败和用户停止分别记录为不同状态，不计为生成成功。

## 开发与构建

需要 JDK 21、Maven 3.9、Node.js 22.12+ 和 npm。将 `backend/pom.xml` 导入 IntelliJ IDEA，在两个终端分别执行：

```powershell
# 终端一：开发后端；去掉 -Demo 即使用 MySQL
.\dev-backend.ps1 -Demo

# 终端二：开发前端
.\dev-frontend.ps1
```

开发页面 http://127.0.0.1:5173 通过 Vite 转发 `/api` 到后端 `8088`。生产构建把 Vue 静态资源打入 Java 可执行包：

```powershell
.\build.ps1
```

构建依次执行依赖安装、TypeScript 检查、Vite 构建和 Maven `clean verify`，产物为 `release/RagSystem12.jar`。构建脚本使用项目内的 Maven Central 配置；如果网络需要其他仓库，可修改 `scripts/maven-settings.xml`。

仅执行后端测试：

```powershell
cd backend
mvn -B -ntp -s ../scripts/maven-settings.xml -gs ../scripts/maven-settings.xml test
```

测试使用独立 H2 和临时索引目录；模型协议测试使用本地 HTTP 测试服务，不调用付费模型。

## 代码位置

| 目录 | 内容 |
| --- | --- |
| `backend/src/main/java/com/ragsystem12/auth` | 登录会话、密码与角色权限 |
| `backend/src/main/java/com/ragsystem12/knowledge` | 上传、解析、分块、异步索引任务、版本发布 |
| `backend/src/main/java/com/ragsystem12/rag` | Lucene 中文关键词、向量检索、RRF 与模型接口 |
| `backend/src/main/java/com/ragsystem12/chat` | 会话、上下文、回答、来源与收藏 |
| `backend/src/main/java/com/ragsystem12/feedback` | 反馈审核与纠错状态流转 |
| `backend/src/main/java/com/ragsystem12/admin` | 账号、统计、日志与系统管理 |
| `backend/src/main/resources/db/migration` | 数据库版本迁移 |
| `backend/src/test` | 单元和集成测试源码 |
| `frontend/src` | Vue 页面、组件、路由和 API 调用 |

后端采用分模块单体，业务在服务层组织事务，通过 Spring JDBC 执行参数化 SQL；关键词与向量索引统一使用 Lucene。持久任务由单实例后台工作器处理。文件和索引存放在 `RAG_DATA_DIR`，应与关系数据库一起备份。支持 PDF、DOCX、TXT，PDF 需要包含可读取文字，TXT 使用 UTF-8 编码；单文件上限 50 MB。当前资料来源定位到章节/片段，文本版本比较采用并排查看。

上传处理成功后需管理员发布，普通用户只检索开放知识库的当前有效版本。修订失败保留旧版本；历史回答保留当时引用快照。账号停用和退出登录会使相应服务端会话失效，后台接口单独校验角色与知识库管理范围。
