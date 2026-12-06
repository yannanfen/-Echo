package com.echo.app.upload;

import java.util.ArrayList;
import java.util.List;

/** 分片位图：每片 1 bit，2GB / 5MB ≈ 400 片，只要 50 字节。 */
public final class ChunkMask {

    private ChunkMask() {
    }

    public static byte[] create(int totalChunks) {
        return new byte[(totalChunks + 7) / 8];
    }

    public static boolean get(byte[] mask, int index) {
        return (mask[index >> 3] & (1 << (index & 7))) != 0;
    }

    public static void set(byte[] mask, int index) {
        mask[index >> 3] |= (byte) (1 << (index & 7));
    }

    public static int count(byte[] mask, int totalChunks) {
        int n = 0;
        for (int i = 0; i < totalChunks; i++) {
            if (get(mask, i)) {
                n++;
            }
        }
        return n;
    }

    public static List<Integer> indices(byte[] mask, int totalChunks) {
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i < totalChunks; i++) {
            if (get(mask, i)) {
                out.add(i);
            }
        }
        return out;
    }

    public static List<Integer> missingIndices(byte[] mask, int totalChunks) {
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i < totalChunks; i++) {
            if (!get(mask, i)) {
                out.add(i);
            }
        }
        return out;
    }
}