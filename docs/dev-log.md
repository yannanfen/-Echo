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
