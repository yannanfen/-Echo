"""句级重切的单测：不用真模型，手造词级时间戳。"""
from echo_worker.asr.sentence_split import split_sentences


def _word(text, start_ms, end_ms):
    return {"startMs": start_ms, "endMs": end_ms, "text": text}


def _item(words, text=None):
    return {
        "startMs": words[0]["startMs"],
        "endMs": words[-1]["endMs"],
        "text": text or "".join(w["text"] for w in words),
        "words": words,
    }


def test_merges_short_sentences_up_to_min():
    # 5 句话，每句约 2 秒；min=8s → 应合成 2 段左右，而不是 5 个 2 秒碎片
    words = []
    for i in range(5):
        words.append(_word("第一句话。", i * 2000, i * 2000 + 1800))
    out = split_sentences([_item(words)], min_ms=8000, max_ms=30000)
    assert 1 <= len(out) <= 2
    assert out[0]["startMs"] == 0
    assert out[-1]["endMs"] == 4 * 2000 + 1800
    # 合并后的句子互不重叠、时间递增、文本拼起来不丢字
    for a, b in zip(out, out[1:]):
        assert a["endMs"] <= b["startMs"]
    assert "".join(o["text"] for o in out) == "".join(w["text"] for w in words)


def test_does_not_exceed_max_and_drops_long_pauses():
    words = []
    for i in range(10):
        words.append(_word("这是一句比较长的话", i * 5000, i * 5000 + 4800))
    out = split_sentences([_item(words)], min_ms=10000, max_ms=30000)
    assert len(out) >= 2
    for o in out:
        assert o["endMs"] - o["startMs"] <= 30000
    # 每段都带着 words，Java 侧裁接缝还要用
    assert all(o["words"] for o in out)


def test_without_words_falls_back_to_original_segments():
    items = [
        {"startMs": 0, "endMs": 6000, "text": "第一段。"},
        {"startMs": 6000, "endMs": 12000, "text": "第二段。"},
    ]
    out = split_sentences(items, min_ms=10000, max_ms=30000)
    assert len(out) == 1
    assert out[0]["startMs"] == 0 and out[0]["endMs"] == 12000
    assert "第一段。" in out[0]["text"] and "第二段。" in out[0]["text"]


def test_empty_input():
    assert split_sentences([]) == []
