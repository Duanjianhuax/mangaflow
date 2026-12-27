package com.mangaflow.ai.rag;

import com.mangaflow.ai.LlmClient;
import com.mangaflow.ai.PromptTemplates;
import com.mangaflow.entity.KbDoc;
import com.mangaflow.mapper.KbDocMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 轻量 RAG：切分 → 向量化 → 余弦召回 → 拼上下文 → 大模型作答。
 * 检索索引放内存，启动时由 DataInitializer 灌入演示语料。
 * 生产演进：索引落 pgvector（vector(1024) + HNSW），检索加 BM25 混合召回 + rerank。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KbService {

    private static final int CHUNK_SIZE = 300;
    private static final int OVERLAP = 60;

    public record Chunk(long docId, String title, String text, float[] vec) {
    }

    public record Retrieved(long docId, String title, String snippet, double score) {
    }

    public record AskResult(String answer, List<Retrieved> references, String model) {
    }

    private final KbDocMapper kbDocMapper;
    private final EmbeddingService embeddingService;
    private final LlmClient llmClient;
    private final List<Chunk> index = new CopyOnWriteArrayList<>();

    public synchronized int ingest(String title, String content, String source) {
        KbDoc doc = new KbDoc();
        doc.setTitle(title);
        doc.setContent(content);
        doc.setSource(source);
        doc.setCreatedAt(LocalDateTime.now());
        List<String> pieces = split(content);
        doc.setChunks(pieces.size());
        kbDocMapper.insert(doc);
        for (String piece : pieces) {
            index.add(new Chunk(doc.getId(), title, piece, embeddingService.embed(title + " " + piece)));
        }
        log.info("kb ingest doc={} chunks={}", doc.getId(), pieces.size());
        return pieces.size();
    }

    /**
     * 启动时从数据库重建内存索引。
     * 索引是进程内数据结构（CopyOnWriteArrayList），重启即丢；库里已有文档时必须重建，
     * 否则检索恒为空 → AI 助手永远回答“知识库里没有相关材料”。
     * 演进方向：索引落 pgvector，就不需要启动重建这一步。
     */
    public synchronized int reindexFromDb() {
        index.clear();
        List<KbDoc> docs = kbDocMapper.selectList(null);
        for (KbDoc doc : docs) {
            for (String piece : split(doc.getContent())) {
                index.add(new Chunk(doc.getId(), doc.getTitle(), piece,
                        embeddingService.embed(doc.getTitle() + " " + piece)));
            }
        }
        log.info("kb index rebuilt from db: docs={} chunks={}", docs.size(), index.size());
        return index.size();
    }

    public List<Retrieved> search(String query, int topK) {
        float[] q = embeddingService.embed(query);
        return index.stream()
                .map(c -> new Retrieved(c.docId(), c.title(), c.text(), cosine(q, c.vec())))
                .sorted(Comparator.comparingDouble(Retrieved::score).reversed())
                .limit(topK)
                .toList();
    }

    public AskResult ask(String question) {
        List<Retrieved> hits = search(question, 4).stream().filter(r -> r.score() > 0.05).toList();
        if (hits.isEmpty()) {
            return new AskResult("知识库里没有相关材料。建议先补充该主题的运营 SOP 或投放数据说明再提问。", List.of(),
                    llmClient.providerName());
        }
        StringBuilder ctx = new StringBuilder();
        for (int i = 0; i < hits.size(); i++) {
            ctx.append("[资料").append(i + 1).append("] ").append(hits.get(i).title()).append("\n")
                    .append(hits.get(i).snippet()).append("\n\n");
        }
        String answer = llmClient.chat(PromptTemplates.RAG_SYSTEM, PromptTemplates.ragUser(ctx.toString(), question));
        return new AskResult(answer, hits, llmClient.providerName());
    }

    public List<KbDoc> listDocs() {
        return kbDocMapper.selectList(null);
    }

    private List<String> split(String content) {
        List<String> out = new ArrayList<>();
        if (content == null || content.isBlank()) {
            return out;
        }
        String text = content.replace("\r", "");
        int start = 0;
        while (start < text.length()) {
            int end = Math.min(text.length(), start + CHUNK_SIZE);
            out.add(text.substring(start, end));
            if (end == text.length()) {
                break;
            }
            start = end - OVERLAP;
        }
        return out;
    }

    private double cosine(float[] a, float[] b) {
        double dot = 0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
        }
        return dot;
    }
}
