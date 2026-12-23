"""Worker 进程入口：uvicorn 起 HTTP 服务，dev-up.ps1 拉起的就是它。

设置 ECHO_ASR_WARMUP=1 时会在后台线程里先把模型加载好（GPU 冷启动要 20 秒左右），
这样第一场会议不用等模型；加载失败只打印日志，不影响服务启动。
"""

import os
import sys
import threading

import uvicorn


def _warmup() -> None:
    import time

    from echo_worker.asr.whisper_engine import DEFAULT_MODEL, _load, device_info

    model = os.environ.get("ECHO_ASR_MODEL", DEFAULT_MODEL)
    started = time.time()
    try:
        _load(model)
        print(f"[warmup] 模型 {model} 就绪，用时 {time.time() - started:.1f}s {device_info(model)}", flush=True)
    except Exception as e:  # noqa: BLE001
        print(f"[warmup] 预热失败（不影响服务启动）：{type(e).__name__}: {e}", flush=True)


def main() -> int:
    host = os.environ.get("ECHO_WORKER_HOST", "127.0.0.1")
    port = int(os.environ.get("ECHO_WORKER_PORT", "8100"))
    if os.environ.get("ECHO_ASR_WARMUP", "0").strip().lower() in ("1", "true", "yes", "on"):
        threading.Thread(target=_warmup, name="asr-warmup", daemon=True).start()
    uvicorn.run("echo_worker.service:app", host=host, port=port, log_level="info")
    return 0


if __name__ == "__main__":
    sys.exit(main())
