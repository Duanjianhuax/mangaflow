package com.mangaflow.controller;

import com.mangaflow.common.ApiResponse;
import com.mangaflow.config.AppProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 运行时链路元信息：让前端如实表达「文本真、图像 mock」这类混合态，
 * 而不是靠构建期 VITE_IMAGE_DEMO 猜（接了真上游却忘重建前端就会挂假横幅）。
 */
@RestController
@RequestMapping("/api/v1/meta")
@RequiredArgsConstructor
public class MetaController {

    private final AppProperties props;

    public record MetaVO(String textProvider, String textModel, String imageProvider) {
    }

    @GetMapping
    public ApiResponse<MetaVO> meta() {
        AppProperties.Ai ai = props.getAi();
        return ApiResponse.ok(new MetaVO(ai.getProvider(), ai.getModel(), ai.effectiveImageProvider()));
    }
}
