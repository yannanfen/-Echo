"""回声 Echo Worker。

这个包只做三件事：把音频转成文字、分出谁在说话、把文本变成向量。
所有"重"依赖（faster-whisper、pyannote、sentence-transformers）都是可选的：
没装的时候用 `echo_worker.fakes` 里的确定性替身，保证主工程测试不依赖模型。
"""

__version__ = "0.1.0"

__all__ = ["__version__"]
