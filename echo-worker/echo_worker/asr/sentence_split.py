"""句级分段：把 Whisper 的原始片段（可能只有一句话、也可能连着好几段）重新切成
10–30 秒的"句子级"段落，供页面逐段展示、检索按段命中。

为什么要重切：
  - Whisper 在长静音/连续讲话时切点很随意：有时 1 秒一段，有时 45 秒一大坨；
  - 我们的音频解码层按 45 秒一"跨度"（span）切开再拼回，跨度的接缝恰好落在词中间，
    只靠 400ms 重叠区做文本比对来去重并不稳定（whisper 对同一小段在两种上下文里
    可能给出不同的字），所以这里让句子自己决定切点：
      1. 按词级时间戳把词拼成"原始子句"（遇到句末标点 / 语气停顿就断开）；
      2. 把相邻子句合并成 10–30 秒的句子，优先在句号处收尾；
  - 完全确定性、纯函数，方便单测。

输入/输出都是 worker 的段列表：[{startMs,endMs,text,words:[{startMs,endMs,text}]}]。
没有词级时间戳（老版本/关掉 word_timestamps）时退回"每段一条"的近似切分。
"""

from __future__ import annotations

import os
from typing import List

_SENTENCE_END = "。！？!?…\n"
_SOFT_END = "；;"
_CLOSERS = "”’」』）】》)]}\"'"
_PAUSE_BREAK_MS = 800      # 词与词之间超过这个静音，视为一口气说完，断开
_MIN_PIECE_MS = 1500       # 太短的碎片不单独成句（会被并入前一句）


def _env_ms(name: str, default: int) -> int:
    try:
        return int(os.environ.get(name, str(default)))
    except ValueError:
        return default


def _last_sig(text: str) -> str:
    t = text.rstrip()
    while t and t[-1] in _CLOSERS:
        t = t[:-1]
    return t[-1] if t else ""


def _is_end(text: str) -> bool:
    return _last_sig(text) in _SENTENCE_END or _last_sig(text) in _SOFT_END


def _is_ascii_word(ch: str) -> bool:
    return ch.isascii() and (ch.isalnum() or ch in "_'-")


def _join(tokens: List[dict]) -> str:
    """中文直接粘；英文单词之间补一个空格。"""
    out = ""
    for t in tokens:
        piece = (t.get("text") or "").strip()
        if not piece:
            continue
        if out and _is_ascii_word(out[-1]) and _is_ascii_word(piece[0]):
            out += " "
        out += piece
    return out


def _tokens(items: List[dict]) -> List[dict]:
    """把各段拍平成词列表；没有词级时间戳的段整段当成一个"词"。"""
    tokens: List[dict] = []
    for it in items or []:
        words = it.get("words") or []
        if words:
            for w in words:
                text = (w.get("text") or "").strip()
                if not text:
                    continue
                tokens.append({
                    "startMs": int(w.get("startMs", 0)),
                    "endMs": int(w.get("endMs", 0)),
                    "text": text,
                })
        else:
            text = (it.get("text") or "").strip()
            if text:
                tokens.append({
                    "startMs": int(it.get("startMs", 0)),
                    "endMs": int(it.get("endMs", 0)),
                    "text": text,
                })
    tokens.sort(key=lambda t: (t["startMs"], t["endMs"]))
    return tokens


def split_sentences(items: List[dict], min_ms: int = None, max_ms: int = None) -> List[dict]:
    """把词级输入重新组合成句级段。min_ms/max_ms 不传时读环境变量，默认 10000/30000。"""
    if min_ms is None:
        min_ms = _env_ms("ECHO_SEG_MIN_MS", 10000)
    if max_ms is None:
        max_ms = _env_ms("ECHO_SEG_MAX_MS", 30000)
    if max_ms < min_ms:
        max_ms = min_ms
    tokens = _tokens(items)
    if not tokens:
        return []

    # 1) 原始子句：句末标点、软停顿（；）、长静音、或者单个子句已经超过上限时断开
    clauses: List[List[dict]] = []
    cur: List[dict] = []
    for i, t in enumerate(tokens):
        # 长静音、或者再加这个词就超过 max_ms → 先断开；后面的合并步骤再做"凑够 min_ms"
        if cur and (t["startMs"] - cur[-1]["endMs"] > _PAUSE_BREAK_MS
                    or t["endMs"] - cur[0]["startMs"] > max_ms):
            clauses.append(cur)
            cur = []
        cur.append(t)
        if _is_end(t["text"]):
            clauses.append(cur)
            cur = []
    if cur:
        clauses.append(cur)

    # 2) 合并：攒够 min_ms 且刚好是句末 → 收工；再加会超 max_ms → 先收工
    sentences: List[List[dict]] = []
    cur = []
    for cl in clauses:
        c_start, c_end = cl[0]["startMs"], cl[-1]["endMs"]
        if cur and c_end - cur[0]["startMs"] > max_ms:
            sentences.append(cur)
            cur = []
        cur.extend(cl)
        dur = cur[-1]["endMs"] - cur[0]["startMs"]
        if dur >= min_ms and _is_end(cur[-1]["text"]):
            sentences.append(cur)
            cur = []
    if cur:
        sentences.append(cur)

    # 3) 末尾太短则并入上一句（避免最后剩个孤零零的 1 秒尾巴）
    if len(sentences) > 1:
        last = sentences[-1]
        if last[-1]["endMs"] - last[0]["startMs"] < _MIN_PIECE_MS:
            sentences[-2].extend(sentences.pop())

    out: List[dict] = []
    for sent in sentences:
        text = _join(sent)
        if not text:
            continue
        out.append({
            "startMs": sent[0]["startMs"],
            "endMs": sent[-1]["endMs"],
            "text": text,
            "words": [dict(t) for t in sent],
        })
    return out
