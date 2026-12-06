"""上传四步冒烟：init → 逐片 PUT → complete → 再 init 验证秒传。

只用标准库，跑法：py -3.12 scripts/smoke/upload_smoke.py [base_url] [size_mb]
退出码 0 表示全流程通过。
"""

from __future__ import annotations

import hashlib
import json
import os
import sys
import tempfile
import urllib.request

BASE = sys.argv[1] if len(sys.argv) > 1 else "http://127.0.0.1:18080"
SIZE_MB = int(sys.argv[2]) if len(sys.argv) > 2 else 10


def call(method: str, path: str, body: bytes | None = None, headers: dict | None = None) -> dict:
    req = urllib.request.Request(BASE + path, data=body, method=method, headers=headers or {})
    with urllib.request.urlopen(req, timeout=120) as resp:
        payload = json.loads(resp.read().decode("utf-8"))
    if payload.get("code") != 0:
        raise SystemExit(f"接口返回错误: {payload}")
    return payload.get("data")


def main() -> int:
    size = SIZE_MB * 1024 * 1024
    tmpdir = tempfile.mkdtemp(prefix="echo-smoke-")
    path = os.path.join(tmpdir, "sample.bin")
    with open(path, "wb") as f:
        chunk = os.urandom(1024 * 1024)
        for _ in range(SIZE_MB):
            f.write(chunk)
    with open(path, "rb") as f:
        sha = hashlib.sha256(f.read()).hexdigest()

    init = call("POST", "/api/uploads",
                json.dumps({"filename": "sample.bin", "size": size, "sha256": sha}).encode(),
                {"Content-Type": "application/json"})
    print(f"init: status={init['status']} session={init['sessionId']} chunks={init['totalChunks']}")
    assert init["status"] == "NEW", init

    session, chunk_size, total = init["sessionId"], init["chunkSize"], init["totalChunks"]
    with open(path, "rb") as f:
        for i in range(total):
            piece = f.read(chunk_size)
            call("PUT", f"/api/uploads/{session}/chunks/{i}", piece,
                 {"Content-Type": "application/octet-stream"})
    print(f"uploaded {total} chunks")

    # 刷新后能查进度（此时应全部收到）
    resume = call("GET", f"/api/uploads/{session}")
    assert resume["missing"] == [], resume
    print(f"resume: received={len(resume['received'])} missing={len(resume['missing'])}")

    done = call("POST", f"/api/uploads/{session}/complete")
    print(f"complete: asset={done['assetId']} sha={done['sha256'][:12]}… dedup={done['dedup']}")
    assert done["sha256"] == sha and done["dedup"] is False

    again = call("POST", "/api/uploads",
                 json.dumps({"filename": "copy.bin", "size": size, "sha256": sha}).encode(),
                 {"Content-Type": "application/json"})
    print(f"re-init: status={again['status']} asset={again['assetId']}")
    assert again["status"] == "DEDUP" and again["assetId"] == done["assetId"], again

    os.remove(path)
    print("SMOKE OK")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
