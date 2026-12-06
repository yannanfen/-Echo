"""faster-whisper 封装：模型只加载一次，多请求共用。

设备选择（按优先级）：
  1. ECHO_ASR_DEVICE=cuda / cpu  —— 显式指定
  2. 默认 auto：能加载 CUDA 库（cuBLAS 12 + cuDNN 9）且 ctranslate2 看得到 GPU 就用 GPU，
     否则用 CPU。GPU 用 float16，CPU 用 int8。
  3. GPU 加载或首次推理失败 → 打印原因并降级 CPU，不让整个转写挂掉。

为什么要 VAD：整段音频里有大量静音和语气词，whisper 对静音段容易"编"出重复句子；
先按 VAD 裁掉静音既能提速，也能明显减少接缝处的幻觉重述。
"""

from __future__ import annotations

import os
import threading
import time
from typing import List, Optional, Tuple

from echo_worker.asr.cuda_bootstrap import ensure_cuda_dlls, find_missing

_lock = threading.Lock()
_models: dict = {}
_device_info: dict = {}


def _env_flag(name: str, default: bool) -> bool:
    raw = os.environ.get(name)
    if raw is None:
        return default
    return raw.strip().lower() in ("1", "true", "yes", "on")


def _pick_device() -> Tuple[str, str, str]:
    """返回 (device, compute_type, 说明)。"""
    device = (os.environ.get("ECHO_ASR_DEVICE") or "auto").strip().lower()
    compute = (os.environ.get("ECHO_ASR_COMPUTE") or "auto").strip().lower()

    if device in ("cpu",):
        return "cpu", ("int8" if compute == "auto" else compute), "显式指定 CPU"

    cuda_ok = False
    reason = ""
    try:
        import ctranslate2

        cuda_ok = ctranslate2.get_cuda_device_count() > 0
        if cuda_ok:
            # 关键：即使找到 DLL 也必须先把目录注册进进程，否则加载模型时才报
            # "Library cublas64_12.dll is not found or cannot be loaded"
            ensure_cuda_dlls()
            reason = "GPU 可用"
        else:
            reason = "ctranslate2 没看到 CUDA 设备"
    except Exception as e:  # noqa: BLE001
        reason = f"探测 CUDA 失败：{type(e).__name__}: {e}"

    if device == "cuda" and not cuda_ok:
        # 用户明确要 GPU 但环境不满足：说清楚，然后降级，不要静默
        print(f"[asr] 指定 CUDA 但不可用（{reason}），降级 CPU", flush=True)
        return "cpu", ("int8" if compute == "auto" else compute), f"CUDA 不可用降级（{reason}）"

    if cuda_ok:
        return "cuda", ("float16" if compute == "auto" else compute), reason

    return "cpu", ("int8" if compute == "auto" else compute), reason


def _build(model_name: str, device: str, compute: str):
    from faster_whisper import WhisperModel

    return WhisperModel(model_name, device=device, compute_type=compute)


def _load(model_name: str):
    with _lock:
        if model_name in _models:
            return _models[model_name]

        device, compute, reason = _pick_device()
        print(f"[asr] 加载模型 {model_name} device={device} compute={compute}（{reason}）", flush=True)
        started = time.time()
        try:
            model = _build(model_name, device, compute)
        except Exception as e:  # noqa: BLE001
            if device != "cpu":
                print(f"[asr] GPU 加载失败（{type(e).__name__}: {e}），降级 CPU/int8", flush=True)
                device, compute = "cpu", "int8"
                model = _build(model_name, device, compute)
            else:
                raise
        _models[model_name] = model
        _device_info[model_name] = {
            "device": device,
            "computeType": compute,
            "reason": reason,
            "loadSec": round(time.time() - started, 1),
        }
        return model


def device_info(model_name: Optional[str] = None) -> dict:
    """给 /health 用：当前用的是 CPU 还是 GPU。"""
    if model_name and model_name in _device_info:
        return _device_info[model_name]
    return _device_info.get(next(iter(_device_info), ""), {})


def transcribe(path: str, model_name: str, language: Optional[str] = "zh") -> Tuple[List[dict], str, float]:
    """返回 (句子列表, 语言, 音频时长秒)。

    每句 startMs/endMs 相对传入的音频；同时给出 words（词级时间），
    Java 侧用它把相邻切片的 400ms 重叠区裁干净，避免接缝处重复。
    """
    started = time.time()
    model = _load(model_name)
    want_words = _env_flag("ECHO_ASR_WORDS", True)
    vad = _env_flag("ECHO_ASR_VAD", True)

    kwargs = dict(
        language=language,
        beam_size=int(os.environ.get("ECHO_ASR_BEAM", "1")),
        vad_filter=vad,
        condition_on_previous_text=False,
        word_timestamps=want_words,
    )
    if vad:
        kwargs["vad_parameters"] = dict(min_silence_duration_ms=300)

    try:
        segments, info = model.transcribe(path, **kwargs)
        # 生成器是惰性的，真正的推理发生在遍历时
        out = _collect(segments, want_words)
    except Exception as e:  # noqa: BLE001
        if _device_info.get(model_name, {}).get("device") == "cuda":
            print(f"[asr] GPU 推理失败（{type(e).__name__}: {e}），本次改用 CPU 重跑", flush=True)
            _models.pop(model_name, None)
            _device_info.pop(model_name, None)
            os.environ["ECHO_ASR_DEVICE"] = "cpu"
            model = _load(model_name)
            segments, info = model.transcribe(path, **kwargs)
            out = _collect(segments, want_words)
        else:
            raise

    duration = float(getattr(info, "duration", 0.0) or 0.0)
    lang = getattr(info, "language", language or "zh")
    out = normalize_output(out, lang)
    real = time.time() - started
    print(
        f"[asr] {path} -> {len(out)} segs, {duration:.1f}s, {real:.1f}s wall"
        f"（{duration / real:.1f}x 实时）{_device_info.get(model_name, {}).get('device')}",
        flush=True,
    )
    return out, getattr(info, "language", language or "zh"), duration


def _collect(segments, want_words: bool) -> List[dict]:
    out: List[dict] = []
    for seg in segments:
        text = (seg.text or "").strip()
        if not text:
            continue
        item = {
            "startMs": int(seg.start * 1000),
            "endMs": int(seg.end * 1000),
            "text": text,
        }
        if want_words:
            item["words"] = [
                {
                    "startMs": int(w.start * 1000),
                    "endMs": int(w.end * 1000),
                    "text": (w.word or "").strip(),
                }
                for w in (getattr(seg, "words", None) or [])
                if (w.word or "").strip()
            ]
        out.append(item)
    return out


# ---- 繁转简 -------------------------------------------------------------
# whisper 的 small 模型在中文上会随机漂到繁体（同一个词一半简一半繁），肉眼很难接受。
# opencc 是纯 Python 的 t2s 转换，几百毫秒就能转完一场会议，装上就用，没装就跳过。
_converter = None
_converter_failed = False


def _t2s(text: str) -> str:
    global _converter, _converter_failed
    if _converter_failed or not text:
        return text
    if _converter is None:
        try:
            import opencc

            _converter = opencc.OpenCC("t2s")
        except Exception as e:  # noqa: BLE001
            _converter_failed = True
            print(f"[asr] 没装 opencc（{type(e).__name__}），跳过繁转简", flush=True)
            return text
    try:
        return _converter.convert(text)
    except Exception:  # noqa: BLE001
        return text


def normalize_output(segments: List[dict], language: str) -> List[dict]:
    """中文结果统一转简体（ECHO_ASR_T2S=0 可关）。"""
    if not language or not language.lower().startswith("zh"):
        return segments
    if not _env_flag("ECHO_ASR_T2S", True):
        return segments
    for seg in segments:
        seg["text"] = _t2s(seg["text"])
        for w in seg.get("words", []):
            w["text"] = _t2s(w["text"])
    return segments
