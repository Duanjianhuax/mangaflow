package com.mangaflow;

import com.mangaflow.ai.rag.KbService;
import com.mangaflow.service.DataInitializer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 线上事故的回归测试：RAG 索引在进程内存，重启即丢。
 *
 * 事故经过：上线后发现「知识库里明明有文档，AI 助手却永远回答『知识库里没有相关材料』」。
 * 根因是 DataInitializer 在库中已有数据时直接 return，跳过了索引构建；而线上用持久化 MySQL，
 * 第二次启动起索引永远是空的。本地用内存 H2 每次都从空库重建，所以复现不了。
 *
 * 本测试把这条路径固化成用例：清空内存索引（等价于进程重启）→ 再次执行初始化逻辑
 * → 断言检索恢复命中、问答带回引用。以后谁再动 DataInitializer，这条用例会先红。
 */
@SpringBootTest
@org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
@ActiveProfiles("test")
class KbIndexRebuildTest {

    @Autowired
    private KbService kbService;

    @Autowired
    private DataInitializer dataInitializer;

    @SuppressWarnings("unchecked")
    private List<Object> memoryIndex() {
        return (List<Object>) ReflectionTestUtils.getField(kbService, "index");
    }

    @Test
    @DisplayName("重启后（库中已有数据、内存索引为空）应自动从数据库重建索引")
    void rebuildIndexAfterRestart() {
        // 1. 模拟进程重启：内存索引清空，数据库里的文档还在
        List<Object> index = memoryIndex();
        assertThat(index).isNotEmpty();
        index.clear();
        assertThat(kbService.search("抖音 起量", 3)).isEmpty();

        // 2. 模拟再次启动：用户表已有数据，走 skip init 分支
        dataInitializer.run();

        // 3. 索引必须被重建，检索与问答恢复
        var hits = kbService.search("抖音 起量", 3);
        assertThat(hits).isNotEmpty();
        assertThat(hits.get(0).score()).isGreaterThan(0.05);

        var result = kbService.ask("抖音投放怎么起量？");
        assertThat(result.references()).isNotEmpty();
        assertThat(result.answer()).contains("[资料");
        assertThat(result.answer()).doesNotContain("知识库里没有相关材料");
    }

    @Test
    @DisplayName("索引重建是幂等的：重复执行不会产生重复索引项")
    void rebuildIsIdempotent() {
        int first = kbService.reindexFromDb();
        int second = kbService.reindexFromDb();
        assertThat(second).isEqualTo(first);
    }
}
