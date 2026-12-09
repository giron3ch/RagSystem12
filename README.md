# 智能问答管理系统

这是软件工程课程的 Java + Vue 项目。管理员把资料整理成可检索的知识库，组员可以提问、核对引用原文，也可以接入大模型生成回答。设计依据和课堂串讲见[需求分析](requirements/需求分析.docx)与[项目说明](项目说明.md)。

## 组员只想看功能（Windows）

1. 安装 **JDK 21**，下载并完整解压[最新版课堂演示包 RagSystem12-demo.zip](https://github.com/giron3ch/RagSystem12/releases/latest/download/RagSystem12-demo.zip)。演示包已经把 Vue 页面和 Java 后端打包好了。
2. 打开能看到 `start.ps1` 和 `release` 的文件夹，在资源管理器地址栏输入 `powershell` 并回车。运行下面的命令，等首次启动完成，打开[本机演示页面](http://127.0.0.1:8088)。

   ```powershell
   powershell -ExecutionPolicy Bypass -File .\start.ps1 -Demo
   ```

3. 用 `student` / `Student@123` 登录。体验切分和检索，可直接看下方**路线 A**。想让模型生成回答，再按**路线 B** 配置。结束时按 `Ctrl+C`，下次在同一文件夹执行同一条启动命令。

## 如果下载的是 Code → Download ZIP 源码（Windows）

只想看功能的同学，做到“路线 A”即可。演示模式自带网页、H2 文件数据库和 Lucene 检索，从下载到提问都可以不填 API Key，也不用安装 MySQL 或 Docker。

1. 在仓库首页点 **Code → Download ZIP**，解压全部文件。打开能同时看见 `build.ps1`、`start.ps1`、`backend`、`frontend` 的那层目录。[直接下载源码 ZIP](https://github.com/giron3ch/RagSystem12/archive/refs/heads/main.zip)
2. 安装 **JDK 21、Maven 3.9.x、Node.js 22.12 或更高版本**（npm 随 Node.js 安装）。在上述目录的资源管理器地址栏输入 `powershell`，按回车。依次执行下列命令，确认都能显示版本，且 Maven 使用 Java 21。

   ```powershell
   java -version
   mvn -v
   node -v
   npm.cmd -v
   ```

3. **构建一次**。保持联网，等待脚本下载依赖、编译网页和后端并完成测试。看到 `Build completed: release/RagSystem12.jar` 后继续。

   ```powershell
   powershell -ExecutionPolicy Bypass -File .\build.ps1
   ```

4. **启动演示**。在同一目录运行下面的命令。终端出现 `Started RagSystem12Application` 后，再等几秒让首次教学资料初始化完成，打开[本机演示页面](http://127.0.0.1:8088)。

   ```powershell
   powershell -ExecutionPolicy Bypass -File .\start.ps1 -Demo
   ```

演示时保持启动窗口开着，结束后按 `Ctrl+C`。**下次只需执行第 4 步**，同一项目目录下的文档和会话会保留在 `.data/demo`。如果拿到的是已含 `release/RagSystem12.jar` 和启动脚本的交付目录，安装 JDK 21 后即可从第 4 步开始。

| 想体验的功能 | 演示账号 | 密码 |
| --- | --- | --- |
| 提问、看引用、收藏和反馈 | `student` | `Student@123` |
| 上传文档、查看切分结果、发布版本和处理反馈 | `admin` | `Admin@123` |
| 管理管理员、查看模型配置和操作日志 | `root` | `Root@123` |

### 用三个账号看两个工作区

`student` 登录后进入问答前台，可以选库提问、查看引用、管理自己的会话和提交纠错。`admin` 和 `root` 登录后进入同一个[管理员后台](http://127.0.0.1:8088/admin)。两人看到的菜单和数据范围由登录账号决定。

| 演示场景 | 普通管理员 `admin` | 超级管理员 `root` |
| --- | --- | --- |
| 知识维护、索引任务、纠错和统计 | 管理自己负责的知识库 | 管理全部知识库 |
| 账号管理 | 查看普通用户、调整账号状态 | 同时可管理管理员账号和知识库授权 |
| 模型配置、操作日志 | 由超级管理员维护 | 查看和维护模型配置、审计后台操作 |

课堂演示时，可以先用 `admin` 打开统计页，对照每个库的当前文档数、有效片段数，以及近 7 天或 30 天的选用次数和引用次数。再退出登录，换 `root` 进入同一后台，打开管理员账号和操作日志，展示两种管理权限的区别。

## 路线 A · 文档切分、关键词检索和引用（零密钥）

**先查现成的知识。** 用 `student` 登录“智能问答”，在“知识库范围”只勾选 **Java 开发**，问 **“HashMap 是线程安全的吗？”**。命中后回答标为“参考原文”。点击回答下面带编号的文档名，在“来源引用”可以核对版本、位置和原文。首次初始化的三个知识库为 Java 开发、数据库、RAG 技术，共含九篇已发布的教学文档。

下面六份新增资料各有八节。可以在知识管理里读全文，也可以在学生问答里直接提问。旧版演示库使用新版程序和原数据目录启动时会补入新增资料，保留已有文档、修订和会话。

| 选择知识库 | 打开哪份资料 | 可以直接提问 |
| --- | --- | --- |
| Java 开发 | [Java 集合选型与顺序去重](backend/src/main/resources/demo/knowledge/java-collections.txt) | 报名名单为什么用 LinkedHashSet 做顺序去重？ |
| Java 开发 | [Java 线程池与任务取消](backend/src/main/resources/demo/knowledge/java-executors.txt) | Future.cancel(true) 为什么不能保证任务立即停止？ |
| 数据库 | [MySQL 联合索引与执行计划](backend/src/main/resources/demo/knowledge/mysql-indexes.txt) | 用游标分页翻阅借阅记录时，为什么要保存借出时间和借阅编号？ |
| 数据库 | [MySQL 库存扣减与事务重试](backend/src/main/resources/demo/knowledge/mysql-transactions.txt) | 库存扣减遇到死锁后，应重试哪一部分？ |
| RAG 技术 | [RAG 文档切分与证据边界](backend/src/main/resources/demo/knowledge/rag-chunking.txt) | 报修时限和例外条件为什么要放在同一片段？ |
| RAG 技术 | [RAG 检索评测与引用核验](backend/src/main/resources/demo/knowledge/rag-evaluation.txt) | 两段必需证据只找回一段时，Recall@3 是多少？ |

**再试一次从录入到查到的全过程。** 下面这份两节资料能让你直接看到系统怎样把整篇文档拆成两个可独立检索的片段。

1. 换 `admin` 登录，在 **知识管理 → RAG 技术 → 上传文档 → 文本录入**，标题写“课堂演示资料交接”，把下面的正文原样粘贴，然后点 **保存并处理**。也可以从“上传文件”选择有文字层的 PDF、DOCX 或 UTF-8 TXT，单文件最大 50 MB。

   ```text
   # 蓝桥柜交接
   演示结束后，记录员须在周五 16:40 前将纸质签到表放入蓝桥柜第二层，并登记交接时间。

   # 投影设备归还
   演示设备由当天的主讲人清点，投影遥控器装回黑色收纳袋，再交给设备管理员。
   ```

2. 文档状态变为 **待发布** 后点击 **查看 → 知识片段**。上面两行以 `#` 开头的标题让系统分出了“蓝桥柜交接”和“投影设备归还”两段。检查正文和片段后点 **发布版本** 并确认。普通用户此时才能检索到新资料。
3. 换回 `student`，在“智能问答”只勾选 **RAG 技术**，新建会话并问 **“蓝桥柜交接时，签到表几点前放到哪一层？”**。点开“课堂演示资料交接”的引用，在“蓝桥柜交接”片段核对 **周五 16:40 前、第二层**。切分、关键词索引和来源查看都在本机完成。

## 路线 B · 让 AI 根据检索结果回答

**只想让 AI 组织回答，配一个对话模型就够了。** 它可以直接使用路线 A 已经建立的关键词索引。需要按语义检索时，再添加下方的嵌入模型。两者都能沿用 `-Demo` 启动方式。

### 第一步 · 接入对话模型

1. 先按 `Ctrl+C` 停止项目。在项目根目录打开 PowerShell，运行下面两行，用记事本打开本机的 `.env`。将服务商提供的 API 基础地址、模型 ID 和密钥填到对应的三行并保存。保留基础地址中的 `/v1` 等路径前缀，程序会自行追加接口路径。

   ```powershell
   if (!(Test-Path .env)) { Copy-Item .env.example .env }
   notepad .env
   ```

   ```dotenv
   RAG_CHAT_BASE_URL=https://你的服务域名/v1
   RAG_CHAT_MODEL=你的对话模型ID
   RAG_CHAT_API_KEY=你的对话服务密钥
   ```

2. 再次执行 `powershell -ExecutionPolicy Bypass -File .\start.ps1 -Demo`。用 `student` 登录，仍选 **Java 开发**，新建会话问 **“HashMap 是线程安全的吗？如果多个线程都要更新，应该用什么？”**。现在系统先在本机查资料，再把检索片段与问题交给模型。系统显示模型组织的回答。点击回答下方带编号的来源按钮，可核对原文依据。模型调用按所填密钥所属账户的服务规则计费。

### 可选 · 添加嵌入模型，体验关键词与语义混合检索

1. 停止项目，在同一份 `.env` 中再填下面四项，保存后仍用 `-Demo` 重新启动。嵌入模型把问题和片段转成数值向量，帮助召回意思接近、措辞不同的材料。

   ```dotenv
   RAG_EMBEDDING_BASE_URL=https://你的服务域名/v1
   RAG_EMBEDDING_MODEL=你的嵌入模型ID
   RAG_EMBEDDING_API_KEY=你的嵌入服务密钥
   RAG_EMBEDDING_DIMENSIONS=1024
   ```

2. **给要体验的资料建立向量索引。** 用 `admin` 在 **知识管理 → Java 开发** 打开“Java 集合与线程安全”，点 **新建修订**，保留正文，在修改说明里写“建立向量索引”，点 **保存并构建索引**。到“索引任务”查看结果。完成后回到文档，选择新版本，点 **发布版本**。内置教学资料初始使用关键词索引，旧版本存量片段不会因为填了 Key 自动补齐向量。以后的新上传文档会按当时的模型配置建索引。
3. 用 `student` 选 **Java 开发**，新建会话试问 **“好几个线程同时修改同一张键值表，该选哪种容器？”**。关键词和语义两路一起检索，系统合并排序后取靠前片段。点击引用，检查资料是否真正支持回答。改变嵌入模型或维度后，对需要参与语义检索的文档重复第 2 步。

**接口约定。** 对话服务使用 OpenAI 兼容的 `POST /chat/completions`，非流式返回，等待时可停止生成。嵌入服务使用 `POST /embeddings`，需接受 `input` 数组、`dimensions` 和 `encoding_format=float`，并返回带 `index` 的向量。维度取模型支持且在 1～1024 范围内的值。两个服务可以来自不同提供商。

**配置生效位置。** 启动脚本从项目根目录的 `.env` 读取密钥，只供后端调用。保留密钥在自己的电脑上，分享仓库和安装包时排除 `.env`。`root` 的“模型配置”可以修改地址、模型 ID、检索数量、相似度阈值与切分参数。如果该页面保存过设置，优先使用页面中的相应值；密钥仍从后端环境读取，修改 `.env` 后须重启。

## 开发时使用 MySQL 或分别启动前后端

演示模式使用 H2。开发时可选择 MySQL 8.0 或 8.4，Flyway 会在启动时建表并执行版本迁移。使用附带的 Compose 配置时，在项目根目录执行以下命令。

```powershell
if (!(Test-Path .env)) { Copy-Item .env.example .env }
docker compose up -d mysql
.\start.ps1
```

Compose 将 MySQL 映射到本机的 `3307` 端口，与 `.env.example` 一致。使用已有 MySQL 时，创建数据库 `ragsystem12` 和专用用户，在 `.env` 填写 `DB_URL`、`DB_USERNAME`、`DB_PASSWORD`。启动脚本为 H2、MySQL 使用独立的数据目录；若自己设置 `RAG_DATA_DIR`，请为每个数据库选用对应的文件与索引目录。

修改源码时，可将 `backend/pom.xml` 导入 IntelliJ IDEA，在项目根目录开两个 PowerShell 窗口，分别运行后端和前端。

```powershell
# 窗口一，使用 H2；使用 MySQL 时去掉 -Demo
.\dev-backend.ps1 -Demo
```

```powershell
# 窗口二，启动 Vite
.\dev-frontend.ps1
```

开发页面默认使用 [5173 端口](http://127.0.0.1:5173)，Vite 将 `/api` 转发到后端的 8088 端口。重新运行 `.\build.ps1` 会执行 npm 依赖安装、TypeScript 检查、Vite 构建与 Maven `clean verify`，再将网页打入 `release/RagSystem12.jar`。Maven 仓库配置见 [maven-settings.xml](scripts/maven-settings.xml)。

单独执行后端测试可在项目根目录运行下列命令。测试使用独立的 H2 数据库、临时索引目录和本地模型协议测试服务。

```powershell
cd backend
mvn -B -ntp -s ../scripts/maven-settings.xml -gs ../scripts/maven-settings.xml test
```

## 七个业务模块对应哪些代码

前端页面在 `frontend/src/views`，Java 包在 `backend/src/main/java/com/ragsystem12`。下表与设计目录 3.4、测试目录第 4 章的顺序一致。

| 业务模块 | Vue 页面 | Java 实现入口 |
| --- | --- | --- |
| 1. 用户与权限管理 | `LoginView.vue`，公共路由守卫在 `frontend/src/router.ts` | `auth/AuthController`、`SessionService`、`CurrentUser` |
| 2. 知识库管理 | `KnowledgeView.vue` | `knowledge/KnowledgeService` 管理文档与版本，`IndexTaskProcessor` 调度解析和建索引 |
| 3. RAG 智能问答 | `ChatView.vue` | `chat/ChatService` 组织提问与回答，`rag/SearchIndexService` 检索，`OpenAiCompatibleClient` 调用模型 |
| 4. 个人中心与会话管理 | `ProfileView.vue`、`ChatView.vue` 的会话列表、`FavoritesView.vue` | `auth/AuthController` 维护个人资料，`chat/ChatService` 维护会话和收藏 |
| 5. 答案反馈与知识纠错 | `FeedbackView.vue` | `feedback/FeedbackService` 校验归属、流转审核状态并保存处理记录 |
| 6. 数据统计与可视化分析 | `OverviewView.vue` | `admin/StatisticsController` 按管理员的可见范围汇总问答与知识库指标 |
| 7. 后台系统管理 | `UsersView.vue`、`TasksView.vue`、`SettingsView.vue`、`LogsView.vue` | `admin/AdminController` 管理账号、日志与异常，`settings/ModelSettingsService` 管理模型参数，`knowledge` 包提供索引任务接口 |

教学资料位于 `backend/src/main/resources/demo/knowledge`，数据库迁移位于 `backend/src/main/resources/db/migration`，单元和集成测试位于 `backend/src/test`。

后端采用分模块单体，服务层组织事务，Spring JDBC 执行参数化 SQL。后台工作器处理索引任务，Lucene 保存关键词与向量索引。文件和索引存放在 `RAG_DATA_DIR`，应与对应的关系数据库一起备份。

用户提问只检索所选开放知识库的当前有效版本。修订失败时原发布版继续服务，历史回答保留当时的引用快照。管理员可并排查看版本正文。账号停用和退出登录会使相应服务端会话失效，后台接口校验角色与知识库管理范围。
