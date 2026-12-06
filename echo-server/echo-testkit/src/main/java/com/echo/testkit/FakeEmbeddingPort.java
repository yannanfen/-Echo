package com.echo.testkit;

import com.echo.port.EmbeddingPort;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

/** 确定性向量：同样的文本永远得到同样的向量，方便断言排序与检索。 */
public class FakeEmbeddingPort implements EmbeddingPort {

    private final int dim;

    public FakeEmbeddingPort(int dim) {
        this.dim = dim;
    }

    @Override
    public int dimension() {
        return dim;
    }

    @Override
    public List<float[]> embed(List<String> texts) {
        List<float[]> out = new ArrayList<>(texts.size());
        for (String text : texts) {
            out.add(vectorOf(text));
        }
        return out;
    }

    private float[] vectorOf(String text) {
        float[] v = new float[dim];
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(text.getBytes(StandardCharsets.UTF_8));
            for (int i = 0; i < dim; i++) {
                v[i] = ((digest[i % digest.length] & 0xFF) - 128) / 128f;
            }
        } catch (Exception e) {
            throw new IllegalStateException("向量化失败", e);
        }
        double norm = 0;
        for (float x : v) {
            norm += x * x;
        }
        norm = Math.sqrt(norm);
        for (int i = 0; i < dim; i++) {
            v[i] = (float) (v[i] / (norm + 1e-9));
        }
        return v;
    }
}