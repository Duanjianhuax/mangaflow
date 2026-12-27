package com.mangaflow.controller;

import com.mangaflow.ai.rag.KbService;
import com.mangaflow.common.ApiResponse;
import com.mangaflow.dto.Dtos;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Tag(name = "知识库 / AI 助手")
@RestController
@RequestMapping("/api/v1/kb")
@RequiredArgsConstructor
public class KbController {

    private final KbService kbService;

    @Operation(summary = "文档列表")
    @GetMapping("/docs")
    public ApiResponse<List<Dtos.KbDocVO>> docs() {
        List<Dtos.KbDocVO> list = kbService.listDocs().stream()
                .map(d -> new Dtos.KbDocVO(d.getId(), d.getTitle(), d.getSource(), d.getChunks(),
                        d.getCreatedAt() == null ? null : d.getCreatedAt().toString()))
                .toList();
        return ApiResponse.ok(list);
    }

    @Operation(summary = "入库文档（自动切分 + 向量化）")
    @PostMapping("/docs")
    public ApiResponse<Integer> ingest(@Valid @RequestBody Dtos.KbDocReq req) {
        return ApiResponse.ok(kbService.ingest(req.title(), req.content(), req.source()));
    }

    @Operation(summary = "仅检索，不调用大模型（调试召回效果用）")
    @GetMapping("/search")
    public ApiResponse<List<Dtos.Ref>> search(@RequestParam String q,
                                              @RequestParam(defaultValue = "5") int topK) {
        return ApiResponse.ok(kbService.search(q, topK).stream()
                .map(r -> new Dtos.Ref(r.title(), r.snippet(), r.score()))
                .toList());
    }

    @Operation(summary = "RAG 问答：检索 + 大模型作答，返回引用")
    @PostMapping("/chat")
    public ApiResponse<Dtos.ChatResp> chat(@Valid @RequestBody Dtos.ChatReq req) {
        KbService.AskResult result = kbService.ask(req.question());
        return ApiResponse.ok(new Dtos.ChatResp(result.answer(),
                result.references().stream()
                        .map(r -> new Dtos.Ref(r.title(), r.snippet(), r.score()))
                        .toList(),
                result.model()));
    }
}
