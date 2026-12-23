"""FastAPI 服务：Java 侧通过 HTTP 调它，进程内只加载一次模型。

接口与 Java 的 HttpAsrPort / HttpDiarizePort 一一对应：
  POST /transcribe?model=medium  body=wav  -> {"segments":[{"startMs","endMs","text","words"}], "language", "durationSec"}
  POST /diarize                  body=wav  -> {"turns":[{"startMs","endMs","speaker"}]}
  GET  /health                   -> {"status":"ok","model":"medium","device":{...}}
"""

from __future__ import annotations

import os
import tempfile
from typing import Optional

from fastapi import FastAPI, Query, Request
from fastapi.responses import JSONResponse

from echo_worker import __version__
from echo_worker.asr.whisper_engine import DEFAULT_MODEL, device_info, transcribe
from echo_worker.diarize.turns import diarize

app = FastAPI(title="echo-worker", version=__version__)


async def _save_body(request: Request) -> str:
    data = await request.body()
    if not data:
        raise ValueError("空请求体")
    fd, path = tempfile.mkstemp(suffix=".wav")
    with os.fdopen(fd, "wb") as f:
        f.write(data)
    return path


@app.get("/health")
def health() -> dict:
    model = os.environ.get("ECHO_ASR_MODEL", DEFAULT_MODEL)
    return {
        "status": "ok",
        "version": __version__,
        "model": model,
        # device 只在模型真正加载过之后才有内容，用来确认到底用的 CPU 还是 GPU
        "device": device_info(model),
    }


@app.post("/transcribe")
async def transcribe_endpoint(request: Request, model: Optional[str] = Query(default=None)) -> JSONResponse:
    path = await _save_body(request)
    try:
        segments, language, duration = transcribe(path, model or os.environ.get("ECHO_ASR_MODEL", DEFAULT_MODEL))
        return JSONResponse({"segments": segments, "language": language, "durationSec": duration})
    except Exception as e:  # noqa: BLE001 - 统一转成 500 让 Java 侧按 ASR_FAILED 处理
        return JSONResponse({"error": f"{type(e).__name__}: {e}"}, status_code=500)
    finally:
        try:
            os.unlink(path)
        except OSError:
            pass


@app.post("/diarize")
async def diarize_endpoint(request: Request) -> JSONResponse:
    path = await _save_body(request)
    try:
        return JSONResponse({"turns": diarize(path)})
    except Exception as e:  # noqa: BLE001
        return JSONResponse({"error": f"{type(e).__name__}: {e}"}, status_code=500)
    finally:
        try:
            os.unlink(path)
        except OSError:
            pass
