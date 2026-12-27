package com.mangaflow.ai.rag;

/**
 * 向量化接口。当前提供零依赖的哈希向量实现，生产可替换为 text-embedding-3-small / bge-m3 + pgvector。
 */
public interface EmbeddingService {

    float[] embed(String text);

    int dimension();
}
