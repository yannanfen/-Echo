"""让 pytest 在任意工作目录下都能 import echo_worker（prepend import mode 会插入本目录）。"""

import sys
from pathlib import Path

ROOT = Path(__file__).parent
if str(ROOT) not in sys.path:
    sys.path.insert(0, str(ROOT))
