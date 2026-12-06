package com.echo.app.transcribe;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** 极简 WAV 读写：只认 16-bit PCM 单声道（ffmpeg 统一转成这个格式）。 */
public final class WavPcm {

    private static final int HEADER = 44;

    private final int sampleRate;
    private final short[] samples;

    private WavPcm(int sampleRate, short[] samples) {
        this.sampleRate = sampleRate;
        this.samples = samples;
    }

    public static WavPcm read(Path wav) throws IOException {
        byte[] all = Files.readAllBytes(wav);
        if (all.length < HEADER) {
            throw new IOException("wav 文件太短：" + all.length + " 字节");
        }
        int sampleRate = le32(all, 24);
        // 扫 chunk，找到 data；ffmpeg 输出通常就是 44 字节头，但别假设。
        int offset = 12;
        int dataStart = HEADER;
        int dataLen = all.length - HEADER;
        while (offset + 8 <= all.length) {
            String id = new String(all, offset, 4, java.nio.charset.StandardCharsets.US_ASCII);
            int size = le32(all, offset + 4);
            if ("data".equals(id)) {
                dataStart = offset + 8;
                dataLen = Math.min(size, all.length - dataStart);
                break;
            }
            offset += 8 + size + (size & 1);
        }
        short[] samples = new short[dataLen / 2];
        for (int i = 0; i < samples.length; i++) {
            int lo = all[dataStart + i * 2] & 0xFF;
            int hi = all[dataStart + i * 2 + 1];
            samples[i] = (short) ((hi << 8) | lo);
        }
        return new WavPcm(sampleRate, samples);
    }

    public static WavPcm of(int sampleRate, short[] samples) {
        return new WavPcm(sampleRate, samples);
    }

    private static int le32(byte[] b, int off) {
        return (b[off] & 0xFF) | ((b[off + 1] & 0xFF) << 8) | ((b[off + 2] & 0xFF) << 16) | ((b[off + 3] & 0xFF) << 24);
    }

    public int sampleRate() {
        return sampleRate;
    }

    public int sampleCount() {
        return samples.length;
    }

    public long durationMs() {
        return sampleRate == 0 ? 0 : (long) samples.length * 1000 / sampleRate;
    }

    public short sampleAt(int i) {
        return samples[i];
    }

    public WavPcm sliceMs(long startMs, long endMs) {
        int from = (int) Math.max(0, startMs * sampleRate / 1000);
        int to = (int) Math.min(samples.length, endMs * sampleRate / 1000);
        if (to <= from) {
            return new WavPcm(sampleRate, new short[0]);
        }
        short[] part = new short[to - from];
        System.arraycopy(samples, from, part, 0, to - from);
        return new WavPcm(sampleRate, part);
    }

    /** 每 frameMs 一帧的 RMS（0..1）。 */
    public double[] frameRms(int frameMs) {
        int frame = Math.max(1, sampleRate * frameMs / 1000);
        int n = (samples.length + frame - 1) / frame;
        double[] out = new double[n];
        for (int f = 0; f < n; f++) {
            long sum = 0;
            int from = f * frame;
            int to = Math.min(samples.length, from + frame);
            for (int i = from; i < to; i++) {
                sum += (long) samples[i] * samples[i];
            }
            int count = Math.max(1, to - from);
            out[f] = Math.sqrt((double) sum / count) / 32768.0;
        }
        return out;
    }

    public void writeWav(Path out) throws IOException {
        byte[] data = new byte[samples.length * 2];
        for (int i = 0; i < samples.length; i++) {
            data[i * 2] = (byte) (samples[i] & 0xFF);
            data[i * 2 + 1] = (byte) ((samples[i] >> 8) & 0xFF);
        }
        byte[] header = new byte[HEADER];
        ascii(header, 0, "RIFF");
        put32(header, 4, 36 + data.length);
        ascii(header, 8, "WAVE");
        ascii(header, 12, "fmt ");
        put32(header, 16, 16);
        put16(header, 20, 1);
        put16(header, 22, 1);
        put32(header, 24, sampleRate);
        put32(header, 28, sampleRate * 2);
        put16(header, 32, 2);
        put16(header, 34, 16);
        ascii(header, 36, "data");
        put32(header, 40, data.length);
        Path parent = out.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        try (var os = Files.newOutputStream(out)) {
            os.write(header);
            os.write(data);
        }
    }

    private static void ascii(byte[] b, int off, String s) {
        for (int i = 0; i < s.length(); i++) {
            b[off + i] = (byte) s.charAt(i);
        }
    }

    private static void put32(byte[] b, int off, int v) {
        b[off] = (byte) v;
        b[off + 1] = (byte) (v >> 8);
        b[off + 2] = (byte) (v >> 16);
        b[off + 3] = (byte) (v >> 24);
    }

    private static void put16(byte[] b, int off, int v) {
        b[off] = (byte) v;
        b[off + 1] = (byte) (v >> 8);
    }
}