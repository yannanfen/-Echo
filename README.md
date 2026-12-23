# 回声 Echo

> 本地优先的会议记录与知识管家：录音进、带时间戳的纪要出；说一句话，能翻回三个月前那场会的那一秒。

**状态**：114 个任务全部完成（`M0`–`M8`），156 个后端单测 + 前端类型检查 + 浏览器端到端跑通；见 [进度](../two/tasks/progress.md)。

## 三分钟跑起来

```powershell
# 1. 一次装依赖（只需一次）
cd echo-server; mvn -B -DskipTests package; cd ..          # 后端
cd echo-web-ui; pnpm install; cd ..                        # 前端
py -3.12 -m venv .venv; .\.venv\Scripts\python -m pip install -r echo-worker\requirements.txt   # Worker

# 2. 一键起三个进程（后端 8080 / 前端 5173 / Worker 8100）
powershell -ExecutionPolicy Bypass -File scripts\dev-up.ps1

# 3. 打开 http://127.0.0.1:5173，把一段 m4a/mp3 拖进去
```

`scripts\dev-down.ps1` 一键停。

**没有配 LLM Key 也能跑**：转写照常，笔记会明确降级成"原文摘录"并在界面上黄条提示；配了 `DEEPSEEK_API_KEY` 环境变量（或改 `provider_config` 表）之后重新生成即可覆盖。

**CPU / GPU 自适应**：默认 `ECHO_ASR_DEVICE=auto`——能加载 CUDA 库就用 GPU（float16），否则回落 CPU（int8），加载或推理失败也会自动降级，不会启动不了。`echo_worker/asr/cuda_bootstrap.py` 会去已有的 torch / nvidia-* 目录里找 `cublas64_12.dll`、`cudnn64_9.dll` 并注册给当前进程；也可以显式设 `ECHO_CUDA_LIB_DIR`。

## 它解决什么

- 会议录音散在手机、微信、飞书里，找不回来 → 统一入库，自动转写、摘要、归档
- 通用助手不知道你上周三跟谁聊了什么 → 检索只搜你自己的会议，答案必须带 `[n]` 引用
- 云端转写要上传录音 → 默认全程本地，断网可用，模型可路由、成本可审计

## 架构

```
Vue 3 前端 ──HTTP/SSE──> Spring Boot（M1 上传 / M2 任务 / M3 转写 / M4 笔记 / M5 归档 / M6 检索 / M7 路由 / M8 审计）
                                │  9 个端口接口（Clock/IdGen/BlobStore/JobQueue/ASR/Diarize/LLM/Embedding/MeetingQuery）
                                ├─> Python Worker（faster-whisper ASR / 说话人分离 / Embedding）
                                └─> SQLite（或 MySQL 3307） + 内容寻址本地文件
```

关键取舍都写在 [开发日志](docs/dev-log.md)：不用 Kafka（自研 DB 任务队列）、不用 ES/FTS5（自建倒排 + 二元分词）、不做微服务、不引 Flyway。

详见 [项目方案](../two/回声Echo-项目方案.md) 与 [详细设计](../two/详细设计-回声Echo.md)。

## 评测数字（都是本机实测，脚本可复现）

| 指标 | 目标 | 实测 | 复现 |
|---|---|---|---|
| 检索 Top-5 命中率 | ≥ 85% | **96%**（50 查询 / 600 切片，MRR 0.960） | `scripts\bench\search-eval.ps1` |
| 检索 P95 延迟 | ≤ 300ms | **213ms**（10 万切片、169 万倒排项） | 同上 |
| 1 小时音频出段落 | ≤ 8 min | **110 秒**（RTX 4060 / float16 / small，61 分钟合成音频 81 段；CPU int8 同一文件 44 分钟，约 24× 差距）；换 medium 后真实 57.8 分钟课堂录音 **319 秒（约 10.9×）**，164 段 | `scripts\smoke\m3_transcribe.ps1`、`docs/dev-log.md` |
| 真实录音笔记（deepseek-flash） | 不降级、可追溯 | **10096 in / 656 out tokens，3.4 秒，¥0.0254**；4 条要点 + 6 条待办，全部带原文证据 | `docs/dev-log.md`「2026-12-23 真实录音复盘」 |
| 上传 2GB 内存占用 | 不 OOM | **44MB / 300MB 堆上限**，29 秒 | `scripts\bench\upload-big.ps1` |
| 100 场批量归档 | 不卡 | **276ms** | `scripts\bench\archive-100.ps1` |
| 审计写入 1 万条 | 不阻塞业务 | 入队 **8.24ms**，落库 5,074 条/秒，0 丢弃 | `scripts\bench\audit-stress.ps1` |
| 中文转写 WER / 待办 F1 | ≤8% / ≥0.8 | 未做标注集，只有人工可读性检查（见 dev-log「接缝重述」） | — |

## 目录

```
echo/
  echo-server/    Java 21 + Spring Boot 3.5，6 个 Maven 模块（port/common/testkit/app/web）
  echo-worker/    Python 3.9+，FastAPI：/transcribe /diarize /health
  echo-web-ui/    Vue 3 + Vite + Element Plus
  scripts/        dev-up / dev-down / smoke / bench
  docs/           dev-log.md、eval/（评测报告）
```

## 已验证 / 未验证

- ✅ 上传→转写→笔记→归档→检索→问答→审计全链路（真实 Whisper 模型、真实 SQLite、真实浏览器）
- ✅ 断点续传、秒传、并发分片、2GB 大文件、崩溃后任务自动回收
- ✅ 双库（SQLite / MySQL 3307）跑同一套任务队列与建表脚本
- ✅ 真实 DeepSeek API（deepseek-flash）生成笔记并记账：token / 费用 / 延迟落审计表；未配 Key 时降级成原文摘录，不丢数据
- ✅ 真实课堂录音（57.8 分钟 m4a）全链路：164 个语义段 → 笔记 → 归档 → 检索 → 审计；SQLite 开 WAL 后并发轮询无 "database is locked"
- ⚠️ pyannote 说话人分离未实测（默认用静音分段的保守实现）
- ⚠️ 没有标注集，WER 与待办 F1 只有定性观察；真实录音仍有同音错字/个别漏字
- ⚠️ 1 小时合成音频的 110 秒是 small 模型的数；medium 在真实连续讲话上是 ~10.9× 实时，不是 26×
