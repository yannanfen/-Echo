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
from echo_worker.asr.sentence_split import split_sentences

# 初始提示词默认留空。whisper 会把 initial_prompt 当成"上一段已经说过的话"，遇到安静或
# 嘈杂的片段就原样照抄出来：实测 medium + 指令式 prompt 时，57 分钟的课里有 7 段出现了
# "请使用简体中文，并加上标点符号。""并加上标点符号。"这类根本没人说过的句子。
# 实测 medium 不带 prompt 也会自带标点、也输出简体（繁体会被 normalize_output 转简），
# 所以默认不再给 prompt。确实想用（比如给专有名词）可以设 ECHO_ASR_PROMPT，
# 但词表一样会被照抄，见 _strip_echo 的兜底。
DEFAULT_PROMPT = ""
DEFAULT_MODEL = "medium"

# whisper 在安静段/复读时的两类幻觉：照抄提示词、把同一个词复读很多遍。
_ECHO_FRAGMENTS = (
    "以下是普通话会议录音",
    "请使用简体中文",
    "并加上标点符号",
    "加上标点符号",
)
_re_mark = None


def _strip_echo(text: str) -> str:
    """去掉照抄提示词或整句复读的幻觉片段；返回空串表示整段丢弃。

    按句切开只丢幻觉句，保留同一段里真实说出来的部分；正常内容原样返回。
    """
    global _re_mark
    if not text:
        return text
    if any(f in text for f in _ECHO_FRAGMENTS):
        if _re_mark is None:
            import re

            _re_mark = re.compile(r"(?<=[。！？!?])")
        parts = _re_mark.split(text)
        text = "".join(p for p in parts if p and not any(f in p for f in _ECHO_FRAGMENTS)).strip()
        if not text:
            return ""
    # 复读机：去掉标点空白后是同一个 1–6 字短词的重复（"订阅订阅订阅订阅"）
    bare = "".join(ch for ch in text if "\u4e00" <= ch <= "\u9fff" or ch.isalnum())
    if len(bare) >= 4:
        for k in range(1, min(6, len(bare) // 4) + 1):
            unit = bare[:k]
            if unit * (len(bare) // k) == bare and len(bare) // k >= 4:
                return ""
    return text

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
        beam_size=int(os.environ.get("ECHO_ASR_BEAM", "5")),
        vad_filter=vad,
        condition_on_previous_text=False,
        word_timestamps=want_words,
    )
    prompt = os.environ.get("ECHO_ASR_PROMPT", DEFAULT_PROMPT)
    if prompt:
        kwargs["initial_prompt"] = prompt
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
    # 句级重切：whisper 的原始段只当中间结果，真正对外的是 10–30 秒一句话的段落
    if _env_flag("ECHO_ASR_SENTENCE_SPLIT", True):
        raw_count = len(out)
        out = split_sentences(out)
        print(f"[asr] 句级重切：{raw_count} 段 whisper → {len(out)} 个语义段", flush=True)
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
        text = _strip_echo((seg.text or "").strip())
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
