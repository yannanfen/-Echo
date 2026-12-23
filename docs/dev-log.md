# 开发日志（dev-log）

> 规则：主 Agent 每次自行决策、每次阻塞、每次环境异常，都在这里追加一条。倒序不必，按时间追加即可。

## 环境基线（T0.1 开工时探测，2026-12-06）

| 工具 | 状态 | 版本 / 路径 |
|---|---|---|
| JDK | ✅ | 21.0.7（`S:\Minecraft\jdk-21.0.7`） |
| Maven | ✅ | 3.9.16（`S:\maven\apache-maven-3.9.16`） |
| Node | ✅ | v24.20.0（`S:\Nodejs`） |
| pnpm | ⚠️ | 未装，用 `corepack pnpm`（corepack 12.26.0 可用） |
| Python | ⚠️ | PATH 上的 `python` 报 3.7.0；`py -0p` 显示 3.9-64 与 3.12-64（`D:\VScode\Anaconda\python.exe`） |
| uv | ❌ | 未安装，Python 侧暂用 `python -m pytest` |
| ffmpeg | ❌ | 未安装（M3 需要，届时降级或记录未实测） |
| git | ✅ | `S:\Git\Git\cmd\git.exe` |
| MySQL | ✅ | 便携栈在 `S:\dsh_workplace\jianli\localmind`，端口 3307，账号 localmind/localmind（复用为 mysql profile） |

## 决策记录

| 编号 | 任务 | 决策 | 理由 | 影响 / 回退 |
|---|---|---|---|---|
| D-001 | T0.1 | Spring Boot 版本取 **3.5.0** | 与详细设计一致；若中央仓库拉取失败降级到 3.3.5 | 只改 parent 版本号 |
| D-002 | T0.1 | 模块顺序 port → common → testkit → app → web | port 无依赖，common/testkit 只依赖 port，app 依赖前三者，web 最外层 | 循环依赖会被 Maven 拒绝，顺序错了直接失败 |

## 2026-12-06 决策补充

- **D-003 补一张 `archive_record` 表**：方案与详细设计的表归属清单里没有它，但 M5 需要"会议 → 归档路径"的映射，
  且 R1 规定只有 M5 能写自己的表，所以新增 `archive_record`（id, meeting_id, path, layout, created_at），归属 M5。
- **D-004 建表用 `spring.sql.init` 而不是 Flyway**：Flyway 11 的 `flyway-database-sqlite` 在阿里云镜像不可得，
  改为 `db/sqlite/schema.sql`（全部 `IF NOT EXISTS`，可重复执行），启动时自动跑；切 MySQL 时新增 `db/mysql/schema.sql`。
- **D-005 前端构建用 pnpm 12 的 `allowBuilds` 白名单**：`echo-web-ui/pnpm-workspace.yaml` 只放行 esbuild 的安装脚本，
  避免 `ERR_PNPM_IGNORED_BUILDS`，同时不给其他依赖执行 postinstall 的权限。
- **M0 完成（T0.1–T0.13）**：`mvn test` 14 个用例全绿；`java -jar` 起服务后 `GET /api/ping` 返回 `{code:0,data:"pong"}`；
  冒烟库 `data/smoke.db` 已建 20 张表。

## 2026-12-06 M1 上传模块（T1.1–T1.11）

- **契约落地**：`UploadApi` 拆成 init / putChunk / complete / resume 四个动作，`InitResult.status` 用
  `NEW | RESUMABLE | DEDUP` 三态表达「新建 / 续传 / 秒传」，前端据此决定走哪条分支。
- **分片 PUT 用原始字节流**（`application/octet-stream`），不用 multipart：少一层解析、浏览器少一次拷贝，
  2GB 文件的服务端内存只跟缓冲大小有关。
- **临时目录布局**：`data/upload/<sessionId>/chunk/<index>.part`，先写 `.part.tmp` 再 `ATOMIC_MOVE`，
  进程被杀只会留下「未完成」，不会留下「看似完整」的半截分片。
- **并发丢位 bug（已修）**：位图是读-改-写，两片并发上传时后写会盖掉先写，导致 `complete` 报
  `分片未收齐，缺: [2]`。修法是在 `UploadServiceImpl` 里按 sessionId 取锁把读改写串行化，
  并补了回归用例 `concurrentChunkUploadsKeepEveryBit`。这是真实浏览器端到端跑出来的问题，
  纯单测（串行上传）发现不了。
- **cleanup 目录残留（已修）**：`discard` 原来只删 `<sessionId>/chunk`，留下空壳父目录；
  改成整目录递归删除，单测 `assertThat(uploadRoot.resolve(id)).doesNotExist()` 守住。
- **M2 未就位时的过渡**：`InMemoryJobQueue` 先顶上 `JobQueue` 端口，`@ConditionalOnMissingBean` 让 M2 的
  `JdbcJobQueue` 后到即替换，M1 代码不用改。
- **上传页**：拖拽/点选 → 客户端算 SHA-256（≤64MB，WebCrypto 不支持流式）→ init → 2 并发分片
  → 3 次指数退避重试 → complete；`localStorage` 记住 sessionId，刷新后可续传。
- **验证**：
  - `mvn test` 22 例全绿（`UploadServiceImplTest` 8 例，不启 Spring 上下文）。
  - HTTP 冒烟 `scripts/smoke/upload_smoke.py`（10MB：NEW → 2 片 → complete → 再 init 得 DEDUP）。
  - 真实 Chrome 走 CDP 跑完上传页（`scripts/smoke/ui_drop.mjs`，12MB 拖拽 → 点按钮 → 成功提示）。
  - 2GB 压测 `scripts/bench/upload-big.ps1`：`-Xmx300m` 下 upload 14.1s、complete 完成，`jcmd GC.heap_info`
    堆使用 **44MB / 300MB**，吞吐 145.8MB/s。
- **PowerShell 5.1 坑**：脚本里有中文就必须存成 **UTF-8 with BOM**，否则按 GBK 解析报
  `Missing closing '}'`；仓库内 `.ps1` 已统一加 BOM。

## M2 任务队列（2026-12-06）

- **为什么自己写队列**：单机、要能"杀进程后自己续跑"，Kafka/Redis 在这个规模是负资产；
  `job` 表 + `FOR UPDATE SKIP LOCKED`（MySQL）/ CAS UPDATE（SQLite）就能满足，也方便演示。
- **实现**：`JdbcJobDao`（方言由 `DatabaseMetaData` 探测）、`JobQueueImpl`（幂等入队、退避、死信）、
  `JobReclaimer`（`@Scheduled` 30s 回收租约）、`WorkerLoop`（N 线程 + 单线程心跳 + 假死自愈）。
- **两个语义决定**：
  - `heartbeat_at` 存的是"租约到期时刻"（now + leaseMs），不是"上次心跳时刻"。这样 `stillOwner`
    和 `Job.lockedUntilMs` 直接可用，回收条件统一成 `heartbeat_at < now`。
  - SQLite 下没有 `BEGIN IMMEDIATE`（Hikari 默认事务是 DEFERRED，升级写锁时可能 SQLITE_BUSY），
    改成"先 SELECT 候选，再 `UPDATE ... WHERE id=? AND status='PENDING'` 抢锁"，命中才算领到。
    与设计文档的差异记在这里：效果等价，且不需要改事务模式。
- **MySQL 双库验证**：用 `localmind` 仓库的便携栈起 3307（不碰系统 3306），root 建 `echo_it` 库并授权。
  `JobDaoMySqlIT` 3 例通过（SKIP LOCKED 50 任务零重复、退避 10s→20s 与死信、租约过期回收）。
  默认不进 `mvn test`（类名以 IT 结尾），跑法写在类注释里。
- **验证**：
  - `mvn test` echo-app 38 例全绿（新增 `SqlitePathConfigTest` 2 例）。
  - `JobQueueConcurrencyTest`：8 线程 × 1000 任务，每个任务恰好执行一次，11.8s。
  - 打包后 `java -jar` 起服务，`GET /api/jobs/stats` 返回全 0 计数、`/api/jobs/dead`、`/api/jobs` 均 200。
- **踩坑**：
  - MySQL 是持久库，用例间必须清表，否则 `FakeIdGen` 的 `id-1` 撞主键。
  - 上一轮 2GB 压测留下的 JVM 还占着 jar，`repackage` 报 "Unable to rename ... .jar.original"——先杀进程再打包。
  - 默认 `data/echo.db` 的相对目录不存在时 SQLite 直接拒绝打开；加 `SqlitePathConfig`，
    并在 `JobConfig.jobDao()` 里显式 `ensureFromUrl`（`@PostConstruct` 晚于 DAO 工厂，光有组件不够）。
## M3 转写编排（2026-12-06）

- **切段策略**：ffmpeg 解码成 16k 单声道 wav → 20ms 帧 RMS → 噪声底取 10 分位，阈值 `max(底×2.5, 0.006)`；
  目标 45s、最短 30s、最长 120s、段间重叠 400ms。找不到静音点就在目标长度硬切。
- **一段 = 一个 Segment**：seq 就是段序号，断点续传只需跳过已存在的 seq。
  代价是句子级时间戳丢失（段内只有起止），换取"重跑不重复计算"的简单性——真实产品该用词级时间戳。
- **接缝重述（已知缺陷）**：whisper small 对"从句子中间开始"的切片会自己把上文脑补一遍，
  400ms 重叠 + 最长公共前后缀只能去掉完全相同的文字，去不掉重述。1 小时冒烟里能看到每段开头重复前段内容。
  改进方向：worker 返回 `word_timestamps`，Java 按绝对时间裁掉落在重叠区的词。
- **两处真实 bug**：
  - 切段把 45–120 秒音频整体当一段（`if (total - cursor <= maxMs) return`），86 秒音频只切出 1 段。
    改成"剩余 ≤ 最短段长才并段"，并加 104 秒回归用例。
  - Java `HttpClient` 默认发 `Upgrade: h2c`，uvicorn/h11 不认这个升级头，body 直接丢。
    裸 socket 抓包确认后强制 HTTP/1.1。
- **worker**：faster-whisper small + int8 + CPU，模型缓存按名字复用；说话人分离默认用静音轮次（S1/S2…），
  要真分离设 `ECHO_DIARIZE=pyannote` + `ECHO_HF_TOKEN`。pip 在 `pwsh` 工具里会挂住，必须走 `cmd /c`。
- **验证**：17s 音频 4 句、86s 音频 3 段端到端；**61 分钟音频 81 段，异步 44 分钟跑完**（CPU small，RTF≈0.7）。

## M4 笔记（2026-12-06）

- **引用校验用 LCS 覆盖率**（0.75 阈值）而不是编辑距离：要点往往只有十几个字、原文是一两百字的段，
  用原文长度做分母会把正常摘录判成编造；用"要点自身长度"做分母，才符合"这句原文里确实存在"的直觉。
- **降级链**：模型不可用/JSON 解析失败/引用全被过滤 → 重试一次 → 仍失败就用原文前 600 字做摘要并标记 `degraded`。
  笔记页顶部一条黄条说明"这是原文摘录，不是摘要"，页面永远不白屏。
- **长会议 map-reduce**：> 6000 字先按 3 段窗/4 段步长 map，再 reduce；两个阶段复用同一套 prompt 版本号。
- **verification**：无真实 API Key，因此真实模型路径未跑；引用校验、降级、版本递增、分块由
  `NoteGeneratorTest`(7) + `NotePipelineSqliteTest`(4，真 SQLite 真 DAO) 覆盖。
- **环境坑**：Mockito 5 的 inline mock-maker 在沙箱 JVM 里无法 self-attach，`ApplicationContextTest` 全红；
  改为在 surefire 里 `-javaagent:mockito-core.jar` 预装（根 pom 的 `mockito.agent` 属性）。

<!-- probe -->

## M5 · 归档与回收站（12/06）

### 做了什么
- 规则匹配 `ArchiveRuleMatcher`：TAG=0 / PROJECT=1 / DURATION=2 / ALL=3，先按 specificity 再按 priority 取最小；没有命中就返回 empty，由调用方决定兜底（目前兜底到 `未归档/{yyyy-MM}`）。
- 文件名 `FileNamer`：`yyyy-MM-dd_标题_N人`，`safe()` 把 `\ / : * ? " < > |` 与换行替换成 `_`，去掉结尾点/空格（Windows 会静默截断），再按码点截断到 80。标题全是符号时退化成"未命名会议"——这是测试逼出来的：`///???` 清完只剩空串，文件名变成 `2023-11-15______3人`，人类看不懂。
- 原子写 `AtomicWriter`：先写同目录 `.tmp`，`Files.size` 校验后 `ATOMIC_MOVE`。测试里用"父路径是个文件"制造失败，断言目标不存在、目录里没残留 `.tmp`。
- 归档 `ArchiveService`：规则 → 目录 → 文件名 → `uniquePath` → 渲染 Markdown → 写盘 → upsert `archive_record`。同一会议重复归档会得到新文件名（不覆盖旧文件），`uniquePath` 会先剥掉已有的 ` (n)` 再加，避免 `x (2) (2)`。
- 回收站：`softDelete` 把文件移到 `<root>/.recycle/<ts>-<name>` 并写 `recycle_bin`（保留 30 天）；`restore` 搬回原路径，原路径被占时自动换名，绝不覆盖别人的文件。
- 目录监听 `WatchFolder`（P2）：`WatchService` + 2 秒去抖 + "大小连续两次不变"才导入，启动时先 `scanNow()` 一遍（重启不漏文件）。导入走 `FolderImporter`，复用 M1 的 sha256/BlobStore 语义，同 sha 自动秒传。
- 接口：`POST /api/meetings/{id}/archive`、`GET /api/archives`、`GET /api/archives/{id}/export`（可 `?download=1`）、`DELETE /api/archives/{id}`、`POST /api/archives/{id}/restore`、`GET /api/recycle-bin`、`GET|POST /api/archive-rules`。
- 前端 `ArchiveView.vue`：按目录分组、Markdown 预览（自己写的 40 行渲染器，只覆盖归档文件会出现的语法）、回收站恢复、规则编辑。

### 验证
- 单测：`FileNamerTest` 7、`ArchiveRuleMatcherTest` 5、`ArchiveWriterTest` 4、`RecycleBinTest` 4、`WatchFolderTest` 3，`mvn -B -o test` echo-app 100 例全绿。
- 压测：`ArchiveBatchTest` 100 场会议归档 **276ms**、100 个不同路径、文件全部落盘（`scripts/bench/archive-100.ps1` 包装它）。
- 真实接口（jar 起服务）：归档 `meeting-1h` → 生成 `data/archive/回声笔记/2026-12/2026-12-06_meeting-1h_1人.md`；export 返回 `text/markdown` 且含 摘要/原文/时间/说话人；DELETE 后原路径消失、回收站可见；restore 后文件回原路径。

### 踩坑
- `StandardWatchEventKinds.ENTRY_CLOSE_WRITE` 在 JDK 里不存在（那是 netty/JNA 的说法），编译期就报错，只能监听 CREATE + MODIFY。
- 归档目录默认 `data/archive`，但 `FileNamer.renderDir` 里我自己写的兜底是 `未归档/{yyyy-MM}`，而 seed 的默认规则是 `回声笔记/{yyyy-MM}`——两处文案不一致，seed 生效时以 seed 为准，兜底只在规则表被清空时出现。
- `two/tasks/*.md` 在仓库外，DSH 的 pwsh 写入被拒（Access denied），只能用 `edit` 工具改；仓库内文件 pwsh 可以写。
## M6 检索（T6.1–T6.14）

**做了什么**：note_chunk → search_doc → 倒排 search_token 的索引任务；查询归一化（时间词 → 时间窗）；
关键词 tf-idf 召回 + 哈希向量余弦 + RRF 融合 + 重排（同会议降权、包含原文加权、时间窗加权）；
问答接口强制 `[n]` 引用，模型不可用时只返回片段列表。

**关键取舍**
- **不用 FTS5 与 sqlite-vec**：FTS5 的 unicode61 不切中文，要切就得引 jieba 依赖（离线仓库没有）；
  sqlite-vec 是原生扩展，Windows 上要额外编译。改成自建 `search_token` 倒排表：SQLite/MySQL 同一套 SQL，
  可以纯单测验证，代价是丢掉了 FTS 的 BM25 排序——所以自己用 `tf*idf` 打分（idf 走 `COUNT(*)` 精确计数）。
- **汉字二元组**：不引入分词库也有基本效果（"报销流程" → 报销/销流/流程），英文数字按词切。
  分词效果好于字级、差于 jieba，后续接 jieba 只需换 `Tokenizer` 一个类。
- **RRF k=60**：片段分数来自两个不同量纲，排名倒数融合不需要归一化；60 是文献常用值，不是拍脑袋。
- **向量只对关键词候选算**（`VECTOR_LIMIT=200`）：10 万级单机全量余弦不现实，先关键词粗召回再语义精排。

**评测（`echo/docs/eval/report.md`，可复跑）**：50 场 × 12 切片、50 条查询 →
纯关键词 Top-5 **96%** / MRR 0.960；混合同为 96%（**没有真实 embedding 模型，哈希向量是噪声**，
所以验收标准是"混合不显著低于关键词"而不是"更高"）；10 万切片 169 万倒排项，P95 **213ms**（目标 <300ms）。

**踩过的坑**
- 评测脚本第一版把 10 万条灌库包在 Spring 事务里 → 卡在 1MB 左右的 WAL 上不动；改裸 JDBC 单连接 + batch，7.5s 灌完。
- 倒排插入没去重 → `SQLITE_CONSTRAINT_PRIMARYKEY (token, chunk_id)`；先聚成 `Map<token,tf>` 再插。
- `postings(tokens, 200_000)` 一次拉 20 万行导致 P95 1s+；改 `POSTINGS_LIMIT=5000` + 精确 df。
- `QueryNormalizer` 的 `上周` 先于 `上周三` 匹配，把"上周三"吃成"上周"+"三"；正则顺序要长的在前。
- 旧评测报告读出来是乱码：文件是 UTF-8，PowerShell 默认按 GBK 读；读取一律显式 `[System.Text.Encoding]::UTF8`。

## M7 模型路由（T7.1–T7.11）

**做了什么**：`provider_config` 表 + `ProviderRegistry` 内存缓存（改配置 = 改表 + reload）；
`ModelRouter` 作为唯一 `LlmPort` 实现，按 隐私 → 预算 → 熔断 → 成本 → 优先级 选提供方；
每次调用发 `ModelCallEvent`（M8 落库）；`LocalModelProbe` 每 30s 探一次本地提供方；
`SettingsController` + `SettingsView.vue` 支持看顺序、改配置、单点测试、重置熔断。

**关键取舍**
- **隐私等级不建表，由 `baseUrl` 主机推导**：localhost/127.0.0.1/::1 视为 LOCAL，否则 CLOUD。
  理由是"数据出不出机器"由地址决定，避免"标了本地但地址是公网"的自相矛盾。
- **连续失败而不是失败率**：单机单用户请求稀疏，失败率永远到不了阈值。
- **重试只对 `LLM_UNAVAILABLE`/`LLM_TIMEOUT`**，且同提供方最多 1 次（150–300ms 抖动）：
  重试是给瞬时故障的，配置错误重试只会更慢。
- **预算用"预估 + 记账"**：调用前看当天已花费，超了就只剩本地；调用后按 token 记账。
  日预算配 0 表示"完全禁止云端"（演示隐私模式用）。

**验证**：`ModelRouterTest` 6 例（云端挂→本地、超时重试、熔断开闸、预算耗尽、零预算报 BUDGET_EXCEEDED、成功记账）+
`CircuitBreakerTest` 4 例；`mvn -B -o test` echo-app **144 例**、echo-web 1 例全绿。
真机验证：`GET /api/settings/models` 返回 provider 列表、调用顺序、预算；`POST /api/settings/models/deepseek/test`
在本机未配 Key 时返回 503 + 3005「没有配置模型 API Key」，是预期行为。

**没验证的**：物理断网 → 回落本地（本机没有本地模型可回）；接 Ollama 后应补一次演练。
## M8 审计（T8.1–T8.10）

**做了什么**：`audit_log` 落库（provider/model/token/成本/延迟/ok/error/traceId）+ `AuditWriter` 异步写队列；
`AuditAspect` 环绕所有 `JobHandler.handle`，按 `JOB.<type>` 记一条；`ModelRouter` 每次调用发事件，由
`AuditSink` 记 `LLM`；`AuditController` 提供按日查询、按模型汇总、CSV 导出（UTF-8 BOM）；`AuditView.vue`
是一页成本看板；`AuditCleaner` 每天 03:00 删 90 天前的记录。

**关键取舍**
- **异步 + 有界队列**：业务线程只做一次 `offer`，队列 10000、满了就丢弃并计数（`dropped`），
  审计宁可丢也不能让转写卡住——面试里这条"审计是旁路，不能成为主链路的故障点"是可以展开讲的。
- **错误文本脱敏**：先 Bearer 再 sk-（顺序反了会把 `Bearer sk-xxx` 变成 `Bearer sk-****` 后 Bearer 规则再匹配不上）；
  api_key 只存环境变量名，库里存 `fp:长度` 指纹，日志里只留前 4 位。
- **老库自愈**：`audit_log` 加了 `ok`/`error` 两列，老开发库缺列会让启动后第一个查询 500；
  `AuditConfig.upgradeAuditLog` 启动时 `ALTER TABLE ADD COLUMN` 并吞掉"已存在"异常（没有 Flyway，见 D-004）。

**验证**
- `AuditModuleTest` 7 例 + `AuditStressReportTest`（10,000 条：入队 8.24ms、落库 1.97s、0 丢弃，
  报告 `docs/eval/audit-bench.md`）。
- 真机：一次上传→转写→笔记→索引后 `GET /api/audit` 能看到 `JOB.TRANSCRIBE`/`JOB.SUMMARIZE`/`LLM`/`JOB.INDEX` 四类行，
  `/api/audit/summary` 给出 `calls=1, failures=1, byModel`，CSV 带 BOM 且表头为中文。
- `mvn -B -o test` echo-app **155 例**、echo-web 1 例全绿。

**没验证的**：真实 API Key 下的 token 记账（本机无 Key，`cost` 全 0）；90 天清理的定时触发（单测覆盖了 SQL）。
## 2026-12-06 端到端联调（浏览器点一遍，修掉 4 个界面/数据 bug）

真实 Chrome 走完 上传 → 会议详情 → 笔记 → 检索 → 归档 → 成本与审计 → 设置 七页（脚本 `scripts/smoke/ui_shots.mjs`，
截图落 `.run/m8/shots`）。暴露并修复：

1. **检索结果显示 `499041:59:54`**：`HitAssembler` 把绝对时间戳 `tsStartMs` 塞进了给前端的 `startMs`；
   改成相对音频偏移 `segStart/segEnd`（绝对时间只用于时间范围过滤）。回归断言写进 `HybridSearchTest`。
2. **`search_doc.seg_start/seg_end` 一直是 0**：`IndexJobHandler` 建索引时把 `chunk.idx()` 当成时间传了；
   改成 `chunk.startMs()/endMs()`。这是"接口字段同名就以为同义"的典型错误，靠界面上看到 `0:00–0:00` 才发现。
3. **"重建索引"点了没反应**：手动接口复用了 `index:<meetingId>` 幂等键，第一次成功后再点就是命中旧键静默返回；
   新增 `IndexJobHandler.enqueueFresh`（键带毫秒时间戳）给手动重建用，自动投递仍走幂等键。
4. **会议详情页标题/时间显示 `Invalid Date`、段数空白**：`GET /api/meetings/{id}` 返回的是 `{meeting, segmentCount}`，
   前端把整个包装对象当会议用；改为取 `.meeting`，段数用 `segments.length`。
5. **归档页目录显示绝对路径 `S:\dsh_workplace\...`**：相对化正则只认 `archives` 不认 `archive`，修正后显示 `回声笔记\2026-12`。

另：老库 `audit_log` 缺 `ok`/`error` 列会让第一个查询 500，`AuditConfig.upgradeAuditLog` 启动时幂等补列（已实测生效）。

**验收状态**：`mvn -B -o test` echo-app 156 例（2 跳过：MySQL IT 未连库、评测报告需 -Decho.eval） + echo-web 1 例全绿；
前端 `vue-tsc --noEmit` 0 错；七页截图均为真实数据（未配 LLM Key，笔记与问答走降级链，界面有明确提示）。


## 2026-12-06 GPU 加速、接缝去重与繁转简（响应"太慢、别用 CPU"）

**结论先行**：1 小时音频从 **44 分钟（CPU int8）** 降到 **110 秒（RTX 4060 / float16），端到端含上传 142 秒**，约 26× 实时，8 分钟目标从"未达标"变成达标。

### 为什么之前一直在用 CPU

不是机器没显卡（实际是 RTX 4060 Laptop 8GB），而是没去探测：`faster_whisper` 的默认就是 `cpu/int8`，而我一开始把 `ECHO_ASR_DEVICE` 写死成 cpu。三件事要一起满足才能真正用上 GPU：

1. `ctranslate2` 的 wheel 能看到 GPU（`get_cuda_device_count() == 1`）；
2. 进程里能加载 `cublas64_12.dll` + `cudnn64_9.dll`——ctranslate2 不带这两个库；
3. 模型用 `float16` 而不是 `int8`，否则 GPU 上跑的是"CPU 优化过的量化"版本，快不了多少。

### 做法：不问用户要环境，自己找 DLL

新增 `echo-worker/echo_worker/asr/cuda_bootstrap.py`：按 `ECHO_CUDA_LIB_DIR` → venv 里的 `nvidia-*` 包 → 各环境的 `site-packages/torch/lib` 顺序找，找到就 `os.add_dll_directory` + 前置 `PATH`。本机这两个 DLL 恰好在 `S:\MSST\...\workenv\Lib\site-packages\torch\lib`（PyTorch 自带一整套 CUDA 运行库），所以**不用装 CUDA Toolkit、不用下 700MB 的 nvidia-cudnn 轮子**。

**踩的坑**：第一版只在"文件缺失"时才调用 `ensure_cuda_dlls()`，导致"文件在但没注册进进程"，到加载模型时才抛 `Library cublas64_12.dll is not found or cannot be loaded`，于是被误判为"没有 GPU"、静默降级 CPU。改成只要 `get_cuda_device_count() > 0` 就先注册。设备判定本身也做成三级：显式指定 → 自动探测 → 失败降级，降级时打印原因，不再是哑的。

### 顺带修掉的三件事

1. **VAD 默认开**（`vad_filter=True`、`min_silence_duration_ms=300`）：先裁静音再跑，既提速又减少"静音段编词"的幻觉；`condition_on_previous_text=False` 避免重复上文的循环。
2. **接缝去重换成词级时间**：worker 现在返回 `words[{startMs,endMs,text}]`；Java 侧 `TranscribeJobHandler.dropRepeatedHead()` 判断"第一个结束时间晚于上一段结束的词"才是新内容，它之前的整段丢掉。之前只比文本（最长公共前后缀），遇到"改了标点/换了错字"的重复就砍不掉。新增 `SeamDedupTest` 3 例。
3. **繁转简**：whisper small 的中文会随机漂到繁体（同一句里半简半繁），用 `opencc` 的 t2s 在 worker 里统一转简体（`ECHO_ASR_T2S=0` 可关；没装 opencc 就跳过，不影响主流程）。

### 实测（同一台机器）

| 音频 | CPU int8 | GPU float16 |
|---|---|---|
| 17.3s | 约 48s（含模型加载） | 冷启 23.7s / 热 0.8s（22.8×） |
| 86.4s | 约 2 分钟 | 2.0s（42.2×） |
| 103.7s | 约 3 分钟 | 2.4s（43.1×） |
| 61 分钟（81 段） | 44 分钟 | **110 秒** |

冷启动含模型转换 + DLL 装载约 22s，因此加了 `ECHO_ASR_WARMUP=1`：worker 启动时后台线程先加载模型，第一场会议不用等；`/health` 现在会返回 `device:{device,computeType,reason,loadSec}`，一眼能看出跑在 CPU 还是 GPU。

### 另一处 bug：冒烟脚本"假超时"

`scripts/smoke/m3_transcribe.ps1` 只等 `TRANSCRIBED`，而转写结束后 `SUMMARIZE` 会把状态推进到 `DONE`，于是脚本一直轮询到超时（1 小时用例因此上报 1543 秒，而任务实际 110 秒就完了）。改成 `TRANSCRIBED`/`DONE` 都算成功。

**验收**：`mvn -B -o test` echo-app 159 例（新增 3 例）全绿；1 小时音频端到端 141.9 秒、81 段、状态 DONE；`/health` 返回 `cuda/float16`；简体输出无繁体残留。

---

## 2026-12-23 真实录音复盘：把"能跑"修成"能用"

合成音频 + 假模型只能证明链路通。这一轮拿一段 **57.8 分钟的真实课堂录音**（`20261222_183536.m4a`，56.5MB，sha256 `d65183fa65d07512…`）和**真实的 DeepSeek API Key** 从头跑完整条链路，暴露出来的问题几乎都是"看起来能跑"的细节。

### 1. 笔记一直是降级结果：三个问题叠在一起

- **deepseek-flash 是推理模型**：默认会把 token 先花在思考上（实测 completion 226 token 里 220 是 reasoning），`max_tokens` 1024/2048 被思考耗尽，正文 JSON 被截断，解析失败 → 降级成原文摘录。`OpenAiLlmPort` 对 api.deepseek.com 的请求加 `"thinking": {"type": "disabled"}`；种子模型改为 `deepseek-flash`。
- **引用校验阈值太严**：真实 ASR 有同音错字，模型顺手改写后的句子与原文的字符覆盖率常掉到 0.4–0.6，0.75 的阈值把所有要点都否决。`CitationValidator.MIN_COVERAGE` 改为 0.45，并补了一例"ASR 原文有错字但要点应保留"的测试。
- **提示词 v2**（`NotePrompts.VERSION = v2-2026-12`）：新增第 4 条「要点尽量沿用原文措辞，只修明显同音错别字，不扩写」。
- **长录音改为单次调用**：`NoteGenerator.SINGLE_CALL_CHARS` 6000 → 20000。1 小时会议约 1.2 万字，一次调用比 map-reduce 准（map 小结再写待办，引用经常对不上）；同时修掉重试 prompt 被截断的问题——旧代码重试时只给前 6000 字，会悄悄只总结前 22 分钟。
- **重新生成入口**：`POST /api/meetings/{id}/note/regenerate`（重新入队 SUMMARIZE）+ 笔记页「重新生成」按钮；模型恢复后不用重新转写也能覆盖旧笔记。

### 2. ASR：先换 medium 提准确度，再发现 prompt 回声

- 默认模型 small → **medium**，beam_size=5；新增 `echo_worker/asr/sentence_split.py`：把 whisper 的碎段按标点和停顿重切成 **10–30 秒的语义段**，逐句落库。`TranscribeJobHandler` 的 seq 改为 `跨度序号 * 1000 + 跨度内句号`，断点续传按跨度粒度识别（老数据 seq < 1000 不会误判成已完成）。worker 单测 6 例（4 例切句 + 2 例导入冒烟）全绿。
- **quiet 段照抄 prompt**：whisper 会把 `initial_prompt` 当成"上一段已经说过的话"，在安静/嘈杂处原样输出。带指令式 prompt 时，184 段里有 **7 段**是"请使用简体中文，并加上标点符号。""并加上标点符号。""订阅,订阅,订阅,订阅。"这类没人说过的幻觉。修法：`DEFAULT_PROMPT = ""`（实测不带 prompt 也自带标点、也输出简体），只保留 `ECHO_ASR_PROMPT` 覆盖口子；`_strip_echo` 兜底——按句剥掉 prompt 回声（保留同段真实内容）、丢弃整句复读。
- 还有一个小坑：第一版只在"文件缺失"时才调用 `ensure_cuda_dlls()`，文件在但没注册进进程，加载时抛 `Library cublas64_12.dll is not found or cannot be loaded`，被误判为"没有 GPU"静默降级 CPU。改成只要 `get_cuda_device_count() > 0` 就先注册；GPU 失败时打印原因再降级。

### 3. 并发与审计

- **SQLITE_BUSY**：SQLite 默认 DELETE 日志模式读写互斥，转写写库时前端轮询会撞上 "database is locked"。新增 `SqliteWalConfig`：启动时对 SQLite 执行 `PRAGMA journal_mode=WAL` + `synchronous=NORMAL`（MySQL 数据源自动跳过）。
- **审计每次转写记两条**：`TranscribeConfig` 里同时注册了 `transcribeJobHandler` 和别名 `transcribeHandler` 两个 `JobHandler` Bean，审计切面给同一个 handler 套了两层。删掉别名 Bean 后每次转写只有一条 `JOB.TRANSCRIBE`。
- **INDEX 耗时**：`IndexJobHandler.handle` 加 `@Transactional`，把整场会议的分词/倒排/向量写入合成一个事务。实测 184 段：原 1000+ ms → **163 ms**。
- **检索相关度显示**：RRF 融合分是 1/61 这种量级，界面显示 0.02 像坏了。`HybridSearcher` 对外归一化为相对分（第一名 = 1.00），排序仍按原始融合分；顺手修了"向量路命中的切片关键词路没命中时被丢掉（只有整体为空才补回）"的问题。

### 最终一次真实录音端到端（全新数据库，默认配置）

| 环节 | 结果 |
|---|---|
| 上传 | 56.5MB m4a，11 片，秒传/续传走通 |
| 转写（medium / GPU cuda float16） | **318.6 秒**，164 个语义段（平均 19.1 秒/段，3.5–31.0 秒），**0 段 prompt 回声**（上一版 7 段） |
| 笔记（deepseek-flash，prompt v2-2026-12） | 单次调用 **10096 in / 656 out tokens，3.4 秒，¥0.0254**；degraded=false，4 条要点 + 6 条待办，全部带可回跳的原文证据 |
| INDEX | 163 ms |
| 审计 | 4 条：JOB.TRANSCRIBE ×1、LLM ×1、JOB.SUMMARIZE ×1、JOB.INDEX ×1，全部成功；`journal_mode=wal` |

**老实说**：真实课堂录音的转写仍有同音错字和个别漏字（没有标注集，WER 仍未测），但已经是一份能读、能检索、能生成可追溯笔记的稿子；CPU 模式仍然可用，只是慢约 10 倍以上。`mvn -B -o test` echo-app 160 例 + echo-web 1 例全绿；`pytest` worker 6 例全绿。
