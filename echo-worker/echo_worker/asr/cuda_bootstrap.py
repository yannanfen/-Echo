"""让 Windows 上的 ctranslate2 找到 CUDA 运行库（cuBLAS 12 / cuDNN 9）。

背景：ctranslate2 的 pip wheel 只带 CUDA 版本的 kernel，不打包 cuBLAS/cuDNN。
在 Linux 上这两个库由系统装；Windows 上常见的是它们躺在别的 Python 环境里
（比如 PyTorch 的 torch\\lib，或 pip 的 nvidia-* 包）。这里按顺序找，找到就加进
DLL 搜索路径，找不到就让调用方回落到 CPU —— 不要因为缺 DLL 直接崩。

搜索顺序：
1. ECHO_CUDA_LIB_DIR（显式指定，优先）
2. 当前 venv 里 pip 装的 nvidia-cublas-cu12 / nvidia-cudnn-cu12
3. 常见 Python 环境的 site-packages\\torch\\lib（装了 torch 就会有一整套）
4. PATH 里已有的目录（交给 Windows 自己找）

只做"把目录加到 PATH 和 add_dll_directory"，不复制 DLL、不改注册表。
"""

from __future__ import annotations

import os
import site
import sys
from pathlib import Path

_REQUIRED = ("cublas64_12.dll", "cudnn64_9.dll")


def _candidate_dirs() -> list[Path]:
    dirs: list[Path] = []

    explicit = os.environ.get("ECHO_CUDA_LIB_DIR")
    if explicit:
        dirs.append(Path(explicit))

    # pip 的 nvidia-* 包（nvidia/cublas/bin、nvidia/cudnn/bin）
    for base in _site_packages():
        nvidia = base / "nvidia"
        if not nvidia.is_dir():
            continue
        for sub in ("cublas", "cudnn", "cudnn_cu12"):
            for leaf in ("bin", "lib"):
                candidate = nvidia / sub / leaf
                if candidate.is_dir():
                    dirs.append(candidate)
        # 新版轮子把 dll 直接放 nvidia/<name>/lib
        candidate = nvidia / "cudnn" / "lib"
        if candidate.is_dir():
            dirs.append(candidate)

    # torch 自带的 CUDA 运行库：Windows 上是一整套 dll
    for base in _site_packages():
        torch_lib = base / "torch" / "lib"
        if torch_lib.is_dir():
            dirs.append(torch_lib)

    # 其它常见环境（用户可能只给某个解释器装了 torch）
    for env_dir in (
        Path(r"S:\MSST\MSST_WebUI_1.7.0_v2_cu128\workenv\Lib\site-packages\torch\lib"),
        Path.home() / "AppData" / "Local" / "Programs" / "Python",
    ):
        if env_dir.is_dir():
            dirs.append(env_dir)

    return dirs


def _site_packages() -> list[Path]:
    bases: list[Path] = []
    try:
        bases.extend(Path(p) for p in site.getsitepackages())
    except Exception:  # noqa: BLE001
        pass
    try:
        bases.append(Path(site.getusersitepackages()))
    except Exception:  # noqa: BLE001
        pass
    for p in sys.path:
        if p and p.endswith("site-packages"):
            bases.append(Path(p))
    seen, out = set(), []
    for b in bases:
        key = str(b).lower()
        if key not in seen and b.is_dir():
            seen.add(key)
            out.append(b)
    return out


def ensure_cuda_dlls() -> bool:
    """找到 cublas/cudnn 就注册到进程里，返回是否齐全。"""
    if os.name != "nt":
        return True

    added: list[str] = []
    for directory in _candidate_dirs():
        try:
            if hasattr(os, "add_dll_directory"):
                os.add_dll_directory(str(directory))
        except OSError:
            continue
        current = os.environ.get("PATH", "")
        if str(directory) not in current:
            os.environ["PATH"] = str(directory) + os.pathsep + current
            added.append(str(directory))

    if added:
        print(f"[cuda] 已加入 DLL 搜索路径 {len(added)} 个目录", flush=True)
    return find_missing() == []


def find_missing() -> list[str]:
    """在已注册的目录里找还缺哪个 DLL（只做文件名匹配，不加载）。"""
    present = set()
    for directory in _candidate_dirs():
        try:
            for entry in directory.iterdir():
                present.add(entry.name.lower())
        except OSError:
            continue
    return [dll for dll in _REQUIRED if dll.lower() not in present]
