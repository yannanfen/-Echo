#!/usr/bin/env python3
"""真实录音端到端：上传（分片）→ 等转写/笔记/索引 → 打印结果摘要。

只用标准库。跑法：.venv\\Scripts\\python.exe scripts\\smoke\\e2e_real.py <音频文件> [base_url] [timeout_s]
退出码 0 表示会议走到了 DONE / PARTIAL_DONE 之类可结束状态。
"""
from __future__ import annotations

import hashlib
import json
import os
import sys
import time
import urllib.request

BASE = sys.argv[2] if len(sys.argv) > 2 else "http://127.0.0.1:8080"
TIMEOUT_S = int(sys.argv[3]) if len(sys.argv) > 3 else 3600


def call(method: str, path: str, body: bytes | None = None, headers: dict | None = None, timeout: int = 120):
    req = urllib.request.Request(BASE + path, data=body, method=method, headers=headers or {})
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        payload = json.loads(resp.read().decode("utf-8"))
    if payload.get("code") != 0:
        raise SystemExit(f"接口返回错误 {method} {path}: {payload}")
    return payload.get("data")


def main() -> int:
    path = sys.argv[1]
    name = os.path.basename(path)
    size = os.path.getsize(path)
    sha = hashlib.sha256()
    with open(path, "rb") as f:
        for piece in iter(lambda: f.read(1 << 20), b""):
            sha.update(piece)
    digest = sha.hexdigest()
    print(f"file={name} size={size} sha={digest[:16]}…", flush=True)

    init = call("POST", "/api/uploads",
                json.dumps({"filename": name, "size": size, "sha256": digest}).encode(),
                {"Content-Type": "application/json"})
    print(f"init: status={init['status']} session={init.get('sessionId')} chunks={init['totalChunks']}", flush=True)
    if init["status"] in ("NEW", "RESUMABLE"):
        session, chunk_size, total = init["sessionId"], init["chunkSize"], init["totalChunks"]
        done_set = set(init.get("received") or [])
        with open(path, "rb") as f:
            for i in range(total):
                piece = f.read(chunk_size)
                if i in done_set:
                    continue
                call("PUT", f"/api/uploads/{session}/chunks/{i}", piece,
                     {"Content-Type": "application/octet-stream"})
        done = call("POST", f"/api/uploads/{session}/complete")
    else:
        done = {"assetId": init["assetId"], "sha256": digest, "size": size, "dedup": True}
    asset_id = done["assetId"]
    print(f"complete: asset={asset_id} dedup={done.get('dedup')}", flush=True)

    # 找到这次上传对应的会议（新会议标题取自文件名，无扩展名）
    title = os.path.splitext(name)[0]
    meeting_id = None
    deadline = time.time() + TIMEOUT_S
    transcript = None
    while time.time() < deadline:
        meetings = [item["meeting"] for item in call("GET", "/api/meetings?limit=50")]
        mine = [m for m in meetings if m.get("title") == title or m.get("assetId") == asset_id]
        if mine:
            meeting_id = mine[0]["id"]
            t = call("GET", f"/api/meetings/{meeting_id}/transcript")
            # /transcript 只返回 meetingId + segments，状态以会议列表为准
            status = mine[0].get("status") or t.get("meeting", {}).get("status")
            print(f"  [{time.strftime('%H:%M:%S')}] meeting={meeting_id} status={status} segments={len(t.get('segments') or [])}", flush=True)
            if status in ("DONE", "PARTIAL_DONE", "FAILED"):
                transcript = t
                break
        time.sleep(10)

    if transcript is None:
        print("TIMEOUT 等待转写完成", flush=True)
        return 2

    segs = transcript.get("segments") or []
    print(f"MEETING {meeting_id} status={status} segments={len(segs)}", flush=True)
    for s in segs[:6]:
        print(f"  {s.get('startMs')}–{s.get('endMs')} [{s.get('speaker')}] {s.get('text','')[:70]}", flush=True)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
