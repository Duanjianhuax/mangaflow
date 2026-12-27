package com.mangaflow.controller;

import com.mangaflow.common.ApiResponse;
import com.mangaflow.common.PageResult;
import com.mangaflow.dto.Dtos;
import com.mangaflow.entity.CharacterAsset;
import com.mangaflow.service.DramaService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Tag(name = "漫剧项目")
@RestController
@RequestMapping("/api/v1/dramas")
@RequiredArgsConstructor
public class DramaController {

    private final DramaService dramaService;

    @Operation(summary = "分页查询漫剧（自动按工作空间隔离）")
    @GetMapping
    public ApiResponse<PageResult<Dtos.DramaVO>> page(@RequestParam(defaultValue = "1") long page,
                                                      @RequestParam(defaultValue = "10") long size,
                                                      @RequestParam(required = false) String keyword,
                                                      @RequestParam(required = false) String status) {
        return ApiResponse.ok(dramaService.page(page, size, keyword, status));
    }

    @Operation(summary = "新建漫剧")
    @PostMapping
    public ApiResponse<Dtos.DramaVO> create(@Valid @RequestBody Dtos.DramaCreateReq req) {
        return ApiResponse.ok(dramaService.create(req));
    }

    @Operation(summary = "漫剧详情")
    @GetMapping("/{id}")
    public ApiResponse<Dtos.DramaVO> detail(@PathVariable Long id) {
        return ApiResponse.ok(dramaService.detail(id));
    }

    @Operation(summary = "流转状态")
    @PatchMapping("/{id}/status")
    public ApiResponse<Void> updateStatus(@PathVariable Long id, @Valid @RequestBody Dtos.StatusReq req) {
        dramaService.updateStatus(id, req.status());
        return ApiResponse.ok();
    }

    @Operation(summary = "逻辑删除")
    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable Long id) {
        dramaService.delete(id);
        return ApiResponse.ok();
    }

    @Operation(summary = "角色资产列表")
    @GetMapping("/{id}/characters")
    public ApiResponse<List<CharacterAsset>> characters(@PathVariable Long id) {
        return ApiResponse.ok(dramaService.characters(id));
    }

    @Operation(summary = "新增角色资产（角色一致性靠 prompt + seed 固化）")
    @PostMapping("/{id}/characters")
    public ApiResponse<CharacterAsset> addCharacter(@PathVariable Long id,
                                                     @Valid @RequestBody Dtos.CharacterReq req) {
        return ApiResponse.ok(dramaService.addCharacter(id, req));
    }
}
