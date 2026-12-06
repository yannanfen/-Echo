package com.echo.app.transcribe;

import com.echo.common.BusinessException;
import com.echo.common.ErrorCode;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 调 ffmpeg 把任意音频转成 16k 单声道 wav，用 ffprobe 读时长。
 * 两个进程都有超时，且必须把 stdout/stderr 读干净，否则管道写满会卡死。
 */
public class AudioDecoder {

    private final String ffmpeg;
    private final String ffprobe;
    private final long timeoutMs;

    public AudioDecoder(String ffmpeg, String ffprobe, long timeoutMs) {
        this.ffmpeg = ffmpeg;
        this.ffprobe = ffprobe;
        this.timeoutMs = timeoutMs;
    }

    public long probeDurationMs(Path input) {
        ProcessBuilder pb = new ProcessBuilder(ffprobe, "-v", "error", "-show_entries", "format=duration",
                "-of", "default=noprint_wrappers=1:nokey=1", input.toString());
        String out = run(pb, 30_000);
        try {
            double seconds = Double.parseDouble(out.trim());
            return Math.round(seconds * 1000);
        } catch (NumberFormatException e) {
            throw new BusinessException(ErrorCode.MEDIA_UNREADABLE, "读不出音频时长：" + input.getFileName());
        }
    }

    public void decodeTo16kMonoWav(Path input, Path outWav) {
        Path parent = outWav.toAbsolutePath().getParent();
        try {
            if (parent != null) {
                Files.createDirectories(parent);
            }
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.BLOB_WRITE_FAILED, "无法创建临时目录：" + e.getMessage());
        }
        ProcessBuilder pb = new ProcessBuilder(ffmpeg, "-y", "-v", "error", "-i", input.toString(),
                "-ac", "1", "-ar", "16000", "-f", "wav", outWav.toString());
        run(pb, timeoutMs);
        if (!Files.exists(outWav)) {
            throw new BusinessException(ErrorCode.MEDIA_UNREADABLE, "ffmpeg 没有产出文件：" + input.getFileName());
        }
    }

    private String run(ProcessBuilder pb, long limitMs) {
        pb.redirectErrorStream(true);
        Process process;
        try {
            process = pb.start();
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.MEDIA_UNREADABLE,
                    "找不到 ffmpeg/ffprobe（" + pb.command().get(0) + "），请配置 echo.asr.ffmpeg：" + e.getMessage());
        }
        StringBuilder out = new StringBuilder();
        try (InputStream in = process.getInputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.append(new String(buf, 0, n, StandardCharsets.UTF_8));
                if (out.length() > 64_000) {
                    out.delete(0, out.length() - 64_000);
                }
            }
        } catch (IOException ignored) {
            // 进程被杀时读流会抛，交给 finish 判断
        }
        try {
            if (!process.waitFor(limitMs, TimeUnit.MILLISECONDS)) {
                process.destroyForcibly();
                throw new BusinessException(ErrorCode.MEDIA_UNREADABLE, "音频处理超时（>" + limitMs + "ms）");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
            throw new BusinessException(ErrorCode.INTERNAL, "音频处理被中断");
        }
        if (process.exitValue() != 0) {
            String tail = out.toString().trim();
            if (tail.length() > 300) {
                tail = tail.substring(tail.length() - 300);
            }
            throw new BusinessException(ErrorCode.MEDIA_UNREADABLE, "音频无法解码：" + tail);
        }
        return out.toString();
    }

    /** 测试用：注入一个固定脚本即可。 */
    public static List<String> redactedCommand(String bin, String... args) {
        return java.util.stream.Stream.concat(java.util.stream.Stream.of(bin),
                java.util.Arrays.stream(args)).toList();
    }
}