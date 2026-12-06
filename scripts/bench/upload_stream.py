"""流式上传大文件：每次只读一片进内存，用于验证服务端合并 2GB 不爆堆。

用法：py -3.12 scripts/bench/upload_stream.py <base_url> <file_path>
"""

from __future__ import annotations

import hashlib
import json
import os
import sys
import time
import urllib.request

BASE = sys.argv[1]
PATH = sys.argv[2]


def call(method: str, path: str, body: bytes | None = None, headers: dict | None = None) -> dict:
    req = urllib.request.Request(BASE + path, data=body, method=method, headers=headers or {})
    with urllib.request.urlopen(req, timeout=3600) as resp:
        payload = json.loads(resp.read().decode("utf-8"))
    if payload.get("code") != 0:
        raise SystemExit(f"接口返回错误: {payload}")
    return payload.get("data")


def main() -> int:
    size = os.path.getsize(PATH)
    sha = hashlib.sha256()
    with open(PATH, "rb") as f:
        while True:
            block = f.read(8 * 1024 * 1024)
            if not block:
                break
            sha.update(block)
    digest = sha.hexdigest()

    init = call("POST", "/api/uploads",
                json.dumps({"filename": os.path.basename(PATH), "size": size,
                            "sha256": digest}).encode(),
                {"Content-Type": "application/json"})
    print(f"init: {init['status']} chunks={init['totalChunks']} size={size}")

    chunk_size = init["chunkSize"]
    session = init["sessionId"]
    started = time.time()
    with open(PATH, "rb") as f:
        for i in range(init["totalChunks"]):
            piece = f.read(chunk_size)
            call("PUT", f"/api/uploads/{session}/chunks/{i}", piece,
                 {"Content-Type": "application/octet-stream"})
            if (i + 1) % 50 == 0:
                print(f"  uploaded {i + 1}/{init['totalChunks']} chunks")
    upload_secs = time.time() - started

    complete = call("POST", f"/api/uploads/{session}/complete")
    total_secs = time.time() - started
    print(f"complete: asset={complete['assetId']} dedup={complete['dedup']}")
    print(f"RESULT upload={upload_secs:.1f}s total={total_secs:.1f}s "
          f"throughput={size / 1024 / 1024 / upload_secs:.1f}MB/s")
    return 0 if complete["sha256"] == digest else 2


if __name__ == "__main__":
    raise SystemExit(main())
