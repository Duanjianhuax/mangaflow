package com.mangaflow.controller;

import com.mangaflow.common.ApiResponse;
import com.mangaflow.dto.Dtos;
import com.mangaflow.security.UserContext;
import com.mangaflow.service.AuthService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "认证")
@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    @Operation(summary = "登录，返回 JWT")
    @PostMapping("/login")
    public ApiResponse<Dtos.LoginResp> login(@Valid @RequestBody Dtos.LoginReq req) {
        return ApiResponse.ok(authService.login(req));
    }

    @Operation(summary = "注册（默认制作人角色）")
    @PostMapping("/register")
    public ApiResponse<Dtos.UserVO> register(@Valid @RequestBody Dtos.RegisterReq req) {
        return ApiResponse.ok(authService.register(req));
    }

    @Operation(summary = "当前登录用户")
    @GetMapping("/me")
    public ApiResponse<Dtos.UserVO> me() {
        return ApiResponse.ok(authService.me(UserContext.require()));
    }
}
