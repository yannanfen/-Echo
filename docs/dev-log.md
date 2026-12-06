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