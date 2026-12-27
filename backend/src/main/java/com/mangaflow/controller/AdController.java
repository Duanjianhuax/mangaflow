package com.mangaflow.controller;

import com.mangaflow.common.ApiResponse;
import com.mangaflow.dto.Dtos;
import com.mangaflow.entity.AdCampaign;
import com.mangaflow.service.AdService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Tag(name = "投流看板")
@RestController
@RequestMapping("/api/v1/ad")
@RequiredArgsConstructor
public class AdController {

    private final AdService adService;

    @Operation(summary = "ROI 看板（近 N 天，含 KPI、趋势、平台对比）")
    @GetMapping("/dashboard")
    public ApiResponse<Dtos.DashboardVO> dashboard(@RequestParam(defaultValue = "7") int days) {
        return ApiResponse.ok(adService.dashboard(days));
    }

    @Operation(summary = "投放计划列表")
    @GetMapping("/campaigns")
    public ApiResponse<List<AdCampaign>> campaigns() {
        return ApiResponse.ok(adService.campaigns());
    }
}
