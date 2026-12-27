package com.mangaflow.controller;

import com.mangaflow.common.ApiResponse;
import com.mangaflow.common.PageResult;
import com.mangaflow.dto.Dtos;
import com.mangaflow.service.TaskService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Tag(name = "生产任务")
@RestController
@RequestMapping("/api/v1/tasks")
@RequiredArgsConstructor
public class TaskController {

    private final TaskService taskService;

    @Operation(summary = "批量创建生成任务")
    @PostMapping
    public ApiResponse<List<Dtos.TaskVO>> create(@Valid @RequestBody Dtos.TaskCreateReq req) {
        return ApiResponse.ok(taskService.create(req));
    }

    @Operation(summary = "任务分页（前端 2s 轮询做状态驱动）")
    @GetMapping
    public ApiResponse<PageResult<Dtos.TaskVO>> page(@RequestParam(defaultValue = "1") long page,
                                                     @RequestParam(defaultValue = "20") long size,
                                                     @RequestParam(required = false) Long dramaId,
                                                     @RequestParam(required = false) String status) {
        return ApiResponse.ok(taskService.page(page, size, dramaId, status));
    }

    @Operation(summary = "失败重试")
    @PostMapping("/{id}/retry")
    public ApiResponse<Void> retry(@PathVariable Long id) {
        taskService.retry(id);
        return ApiResponse.ok();
    }

    @Operation(summary = "取消任务")
    @PostMapping("/{id}/cancel")
    public ApiResponse<Void> cancel(@PathVariable Long id) {
        taskService.cancel(id);
        return ApiResponse.ok();
    }
}
