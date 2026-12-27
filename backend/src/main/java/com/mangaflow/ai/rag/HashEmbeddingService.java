package com.mangaflow.ai.rag;

import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.Map;

/**
 * 零依赖的哈希向量（feature hashing）：把中文 bigram + 英文单词映射到固定维度并 L2 归一化。
 * 效果不如真实 embedding 模型，但足以让 RAG 链路（切分 → 向量化 → 余弦召回 → 拼上下文）跑通并演示。
 * 生产替换点：换成 bge-m3 / text-embedding-3，把 float[] 存进 pgvector 的 vector 列，用 <-> 做近似检索。
 */
@Service
public class HashEmbeddingService implements EmbeddingService {

    private static final int DIM = 256;

    @Override
    public int dimension() {
        return DIM;
    }

    @Override
    public float[] embed(String text) {
        float[] vec = new float[DIM];
        if (text == null || text.isBlank()) {
            return vec;
        }
        String normalized = text.toLowerCase().replaceAll("\\s+", "");
        Map<Integer, Float> acc = new HashMap<>();
        for (int i = 0; i < normalized.length(); i++) {
            String token;
            if (i + 1 < normalized.length()) {
                token = normalized.substring(i, i + 2);
            } else {
                token = normalized.substring(i);
            }
            int idx = Math.floorMod(token.hashCode(), DIM);
            acc.merge(idx, 1.0f, Float::sum);
        }
        double norm = 0;
        for (Map.Entry<Integer, Float> e : acc.entrySet()) {
            vec[e.getKey()] = e.getValue();
            norm += e.getValue() * e.getValue();
        }
        norm = Math.sqrt(norm);
        if (norm > 0) {
            for (int i = 0; i < DIM; i++) {
                vec[i] /= (float) norm;
            }
        }
        return vec;
    }
}
