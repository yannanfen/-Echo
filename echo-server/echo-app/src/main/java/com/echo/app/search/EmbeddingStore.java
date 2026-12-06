package com.echo.app.search;

import com.echo.port.EmbeddingPort;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;

/**
 * 向量存取。有真 embedding 模型就用，没有就退化成 HashEmbedding：
 * 把 token 的哈希摊到 256 维再归一化。它当然不如真模型，但保证了
 * "没配模型时整条链路也能跑通、也能测"，而不是整块功能不可用。
 */
public class EmbeddingStore {

    public static final int HASH_DIM = 256;

    private final EmbeddingPort port;
    private final SearchDao dao;

    public EmbeddingStore(EmbeddingPort port, SearchDao dao) {
        this.port = port;
        this.dao = dao;
    }

    /**
     * 有没有真正的 embedding 模型。
     * 没有模型时哈希向量只有"同词才相似"的能力，把它混进 RRF 只会稀释关键词路的名次，
     * 所以混合检索在没模型时应当整个跳过向量路（降级），而不是拿哈希向量凑数。
     */
    public boolean hasModel() {
        return port != null;
    }

    /** 入库：真模型优先，失败静默退回哈希（并记录在返回的维度里）。 */
    public float[] embedForChunk(String chunkId, String text) {
        float[] vec = tryPort(text);
        if (vec == null) {
            vec = hash(text);
        }
        dao.saveVector(chunkId, vec.length, toBytes(vec));
        return vec;
    }

    public float[] embedForQuery(String text) {
        float[] vec = tryPort(text);
        return vec == null ? hash(text) : vec;
    }

    public float[] vectorOf(String chunkId, String text) {
        return dao.loadVector(chunkId)
                .map(EmbeddingStore::fromBytes)
                .orElseGet(() -> hash(text));
    }

    private float[] tryPort(String text) {
        if (port == null) {
            return null;
        }
        try {
            List<float[]> vectors = port.embed(List.of(text));
            if (vectors == null || vectors.isEmpty() || vectors.get(0) == null) {
                return null;
            }
            return normalize(vectors.get(0));
        } catch (RuntimeException e) {
            // 模型不可用不该让检索整体失败：退化成哈希向量
            return null;
        }
    }

    static float[] hash(String text) {
        float[] vec = new float[HASH_DIM];
        for (String token : Tokenizer.tokenize(text)) {
            int h = token.hashCode();
            int idx = Math.floorMod(h, HASH_DIM);
            vec[idx] += 1f;
            // 第二个位置减少碰撞带来的偏差
            vec[Math.floorMod(h * 31 + 7, HASH_DIM)] += 0.5f;
        }
        return normalize(vec);
    }

    static float[] normalize(float[] vec) {
        double norm = 0;
        for (float v : vec) {
            norm += (double) v * v;
        }
        if (norm <= 1e-9) {
            return vec;
        }
        double scale = 1.0 / Math.sqrt(norm);
        float[] out = new float[vec.length];
        for (int i = 0; i < vec.length; i++) {
            out[i] = (float) (vec[i] * scale);
        }
        return out;
    }

    static double cosine(float[] a, float[] b) {
        int n = Math.min(a.length, b.length);
        double dot = 0;
        for (int i = 0; i < n; i++) {
            dot += (double) a[i] * b[i];
        }
        return dot;
    }

    static byte[] toBytes(float[] vec) {
        ByteBuffer buf = ByteBuffer.allocate(vec.length * Float.BYTES).order(ByteOrder.LITTLE_ENDIAN);
        for (float v : vec) {
            buf.putFloat(v);
        }
        return buf.array();
    }

    static float[] fromBytes(byte[] bytes) {
        ByteBuffer buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        float[] vec = new float[bytes.length / Float.BYTES];
        for (int i = 0; i < vec.length; i++) {
            vec[i] = buf.getFloat();
        }
        return vec;
    }
}
