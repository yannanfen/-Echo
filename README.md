# 回声 Echo

> 本地优先的会议记录与知识管家：录音进、带时间戳的纪要出；说一句话，能翻回三个月前那场会的那一秒。

**状态**：开发中（按 `two/tasks/` 的 114 个任务推进中，见 [进度](../two/tasks/progress.md)）。

## 三分钟跑起来

```powershell
# 1. 起服务（SQLite 单机，无需装数据库）
.\scripts\dev-up.ps1 -Profile sqlite

# 2. 打开 http://127.0.0.1:8080
```

## 它解决什么

- 会议录音散在手机、微信、飞书里，找不回来 → 统一入库，自动转写、摘要、归档
- 通用助手不知道你上周三跟谁聊了什么 → 检索只搜你自己的会议
- 云端转写要上传录音 → 默认全程本地，断网可用

## 架构

```
Vue 3 前端 ──HTTP/SSE──> Spring Boot（M1 上传 / M2 任务 / M4 笔记 / M5 归档 / M6 检索 / M7 路由 / M8 审计）
                                │  端口接口（9 个）
                                ├─> Python Worker（ASR / 说话人分离 / Embedding）
                                └─> SQLite（或 MySQL） + 本地文件（内容寻址）
```

详见 [项目方案](../two/回声Echo-项目方案.md) 与 [详细设计](../two/详细设计-回声Echo.md)。

## 评测数字

| 指标 | 目标 | 实测 |
|---|---|---|
| 中文转写 WER | ≤ 8% | 未测 |
| 检索 Top-5 命中率 | ≥ 85% | 未测 |
| 待办抽取 F1 | ≥ 0.8 | 未测 |
| 1 小时音频处理耗时 | ≤ 8 min | 未测 |
| 单场会议成本 | ≤ ¥0.3 | 未测 |

## 目录

```
echo-server/   Java 21 + Spring Boot（echo-port / echo-common / echo-app / echo-web / echo-testkit）
echo-worker/   Python（ASR / 说话人分离 / Embedding）
echo-web-ui/   Vue 3 + Vite
scripts/       dev-up、压测、评测
docs/          dev-log、ADR、评测报告
```

## 许可

个人学习项目。
