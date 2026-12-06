"""faster-whisper 封装：模型只加载一次，多请求共用。

显存/内存不够时把 ECHO_ASR_COMPUTE 设成 int8；默认 CPU + int8，一台普通笔记本就能跑 small。
"""

from __future__ import annotations

import os
import threading
import time
from typing import List, Optional, Tuple

_lock = threading.Lock()
_models: dict = {}


def _load(model_name: str):
    from faster_whisper import WhisperModel

    with _lock:
        if model_name not in _models:
            compute = os.environ.get("ECHO_ASR_COMPUTE", "int8")
            device = os.environ.get("ECHO_ASR_DEVICE", "cpu")
            _models[model_name] = WhisperModel(model_name, device=device, compute_type=compute)
        return _models[model_name]


def transcribe(path: str, model_name: str, language: Optional[str] = "zh") -> Tuple[List[dict], str, float]:
    """返回 (句子列表, 语言, 音频时长秒)。每句 startMs/endMs 是绝对毫秒。"""
    started = time.time()
    model = _load(model_name)
    segments, info = model.transcribe(
        path,
        language=language,
        beam_size=int(os.environ.get("ECHO_ASR_BEAM", "1")),
        vad_filter=False,
        condition_on_previous_text=False,
    )
    out: List[dict] = []
    for seg in segments:
        text = (seg.text or "").strip()
        if not text:
            continue
        out.append({
            "startMs": int(seg.start * 1000),
            "endMs": int(seg.end * 1000),
            "text": text,
        })
    duration = float(getattr(info, "duration", 0.0) or 0.0)
    print(f"[asr] {path} -> {len(out)} segs, {duration:.1f}s, {time.time() - started:.1f}s wall", flush=True)
    return out, getattr(info, "language", language or "zh"), duration