package com.mangaflow.controller;

import com.mangaflow.common.ApiResponse;
import com.mangaflow.dto.Dtos;
import com.mangaflow.service.ScriptService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;

@Tag(name = "剧本创作")
@RestController
@RequestMapping("/api/v1/dramas/{dramaId}/scripts")
@RequiredArgsConstructor
public class ScriptController {

    private final ScriptService scriptService;

    /** 注意：SSE 接口不能用浏览器原生 EventSource 携带 Authorization 头，前端统一用 fetch + ReadableStream */
    @Operation(summary = "AI 流式生成分镜剧本（SSE）；必带 X-Idem-Key 幂等键")
    @PostMapping(value = "/generate", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter generate(@PathVariable Long dramaId,
                               @RequestHeader(value = "X-Idem-Key", required = false) String idemKey,
                               @RequestBody(required = false) Dtos.ScriptGenReq req) {
        return scriptService.generate(dramaId, req, idemKey);
    }

    @Operation(summary = "历史版本（保留提示词，可复现、可回滚）")
    @GetMapping
    public ApiResponse<List<Dtos.ScriptVersionVO>> versions(@PathVariable Long dramaId) {
        return ApiResponse.ok(scriptService.versions(dramaId));
    }
}
