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
