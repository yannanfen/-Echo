"""Worker 进程入口：uvicorn 起 HTTP 服务，dev-up.ps1 拉起的就是它。"""

import os
import sys

import uvicorn


def main() -> int:
    host = os.environ.get("ECHO_WORKER_HOST", "127.0.0.1")
    port = int(os.environ.get("ECHO_WORKER_PORT", "8100"))
    uvicorn.run("echo_worker.service:app", host=host, port=port, log_level="info")
    return 0


if __name__ == "__main__":
    sys.exit(main())