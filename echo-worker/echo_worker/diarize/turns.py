"""说话人分离。

默认走"按静音切段 + 单说话人"的保守实现：不会瞎标 S2，宁可全标 S1。
装了 pyannote 且配了 ECHO_HF_TOKEN 时自动升级成真分离：ECHO_DIARIZE=pyannote。
"""

from __future__ import annotations

import os
import wave
from array import array
from typing import List

FRAME_MS = 20
SILENCE_RMS = float(os.environ.get("ECHO_DIARIZE_SILENCE", "0.004"))
MIN_TURN_MS = 800
MAX_GAP_MS = 700


def _read_pcm(path: str):
    with wave.open(path, "rb") as w:
        if w.getnchannels() != 1 or w.getsampwidth() != 2:
            raise ValueError("只接受 16bit 单声道 wav")
        rate = w.getframerate()
        raw = w.readframes(w.getnframes())
    samples = array("h")
    samples.frombytes(raw)
    return samples, rate


def turns_by_silence(path: str) -> List[dict]:
    samples, rate = _read_pcm(path)
    frame = max(1, rate * FRAME_MS // 1000)
    turns: List[dict] = []
    start_frame = None
    silent_frames = 0
    for i in range(0, len(samples), frame):
        chunk = samples[i:i + frame]
        rms = (sum(s * s for s in chunk) / max(1, len(chunk))) ** 0.5 / 32768.0
        if rms > SILENCE_RMS:
            if start_frame is None:
                start_frame = i
            silent_frames = 0
        else:
            if start_frame is not None:
                silent_frames += 1
                if silent_frames * FRAME_MS >= MAX_GAP_MS:
                    end = i - (silent_frames - 1) * frame
                    turns.append({"startMs": start_frame * 1000 // rate, "endMs": end * 1000 // rate})
                    start_frame = None
                    silent_frames = 0
    if start_frame is not None:
        turns.append({"startMs": start_frame * 1000 // rate, "endMs": len(samples) * 1000 // rate})
    turns = [t for t in turns if t["endMs"] - t["startMs"] >= MIN_TURN_MS]
    if not turns:
        turns = [{"startMs": 0, "endMs": len(samples) * 1000 // rate}]
    return [{"startMs": t["startMs"], "endMs": t["endMs"], "speaker": "S1"} for t in turns]


def turns_pyannote(path: str) -> List[dict]:
    from pyannote.audio import Pipeline

    token = os.environ["ECHO_HF_TOKEN"]
    pipeline = Pipeline.from_pretrained("pyannote/speaker-diarization-3.1", use_auth_token=token)
    diarization = pipeline(path)
    out = []
    for turn, _, speaker in diarization.itertracks(yield_label=True):
        out.append({
            "startMs": int(turn.start * 1000),
            "endMs": int(turn.end * 1000),
            "speaker": str(speaker),
        })
    return out or [{"startMs": 0, "endMs": 1000, "speaker": "S1"}]


def diarize(path: str) -> List[dict]:
    if os.environ.get("ECHO_DIARIZE", "").lower() == "pyannote":
        return turns_pyannote(path)
    return turns_by_silence(path)