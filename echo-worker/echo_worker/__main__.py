"""Worker 进程入口：M3 之前只打印心跳，证明能被 dev-up.ps1 拉起。"""

import signal
import sys
import time

from echo_worker import __version__

_running = True


def _stop(signum, frame):  # noqa: ARG001
    global _running
    _running = False


def main() -> int:
    signal.signal(signal.SIGINT, _stop)
    signal.signal(signal.SIGTERM, _stop)
    print(f"[echo-worker {__version__}] started, waiting for jobs...", flush=True)
    while _running:
        time.sleep(1)
    print("[echo-worker] stopped", flush=True)
    return 0


if __name__ == "__main__":
    sys.exit(main())