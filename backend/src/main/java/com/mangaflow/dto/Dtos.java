package com.mangaflow.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.List;

/**
 * 全部出入参集中在一个文件：轻量项目用 record 做 DTO，天然不可变、少样板代码。
 * 真实项目里可按聚合拆成多个 *Req/*VO 文件。
 */
public final class Dtos {

    private Dtos() {
    }

    // ---------- 认证 ----------
    public record LoginReq(@NotBlank(message = "用户名不能为空") String username,
                           @NotBlank(message = "密码不能为空") String password) {
    }

    public record RegisterReq(@NotBlank @Size(min = 3, max = 32) String username,
                              @NotBlank @Size(min = 6, max = 32) String password,
                              String nickname) {
    }

    public record UserVO(Long id, String username, String nickname, String role, Long workspaceId) {
    }

    public record LoginResp(String token, long expiresInSeconds, UserVO user) {
    }

    // ---------- 漫剧 ----------
    public record DramaCreateReq(@NotBlank(message = "剧名不能为空") @Size(max = 60) String title,
                                 String genre,
                                 String style,
                                 String synopsis) {
    }

    public record DramaVO(Long id, String title, String genre, String style, String status, String synopsis,
                          String coverUrl, Integer episodeCount, Long scriptCount, Long taskCount,
                          String createdAt, String updatedAt) {
    }

    public record StatusReq(@NotBlank String status) {
    }

    // ---------- 角色 ----------
    public record CharacterReq(@NotBlank(message = "角色名不能为空") String name,
                               String description,
                               String prompt,
                               Integer seed) {
    }

    // ---------- 剧本 ----------
    public record ScriptGenReq(String extraRequirement) {
    }

    public record ScriptVersionVO(Long id, Long dramaId, Integer versionNo, String content, String prompt,
                                  String model, Integer tokens, boolean tokensEstimated, String createdAt) {
    }

    // ---------- 生成任务 ----------
    public record TaskCreateReq(@NotNull(message = "dramaId 不能为空") Long dramaId,
                                @NotBlank(message = "type 不能为空") String type,
                                @NotBlank(message = "prompt 不能为空") String prompt,
                                Integer episodeNo,
                                String paramsJson,
                                Integer count) {
    }

    public record TaskVO(Long id, Long dramaId, Integer episodeNo, String type, String status, String prompt,
                         String resultUrl, String provider, String errorMsg, Integer creditCost,
                         Integer retryCount, String createdAt, String finishedAt) {
    }

    /** 一次生成尝试的对外视图（时间线用） */
    public record AttemptVO(Integer attemptNo, String provider, String requestId, String status,
                            String errorCode, Integer httpStatus, Integer latencyMs,
                            String startedAt, String finishedAt) {
    }

    /** 失败诊断：无失败时 errorCode/hint 为 null、retryable=false */
    public record DiagnosisVO(Long taskId, String status, String errorCode, String hint,
                              boolean retryable, Integer lastAttemptNo) {
    }

    // ---------- 投流看板 ----------
    public record Kpi(BigDecimal spend, BigDecimal revenue, BigDecimal roi, long conversions,
                      BigDecimal cpa, BigDecimal ctr, BigDecimal cpm) {
    }

    public record DayPoint(String date, BigDecimal spend, BigDecimal revenue, BigDecimal roi, long conversions) {
    }

    public record PlatformStat(String platform, BigDecimal spend, BigDecimal revenue, BigDecimal roi,
                               long impressions, long clicks, long conversions, BigDecimal ctr, BigDecimal cvr) {
    }

    public record DashboardVO(Kpi kpi, List<DayPoint> trend, List<PlatformStat> platforms) {
    }

    // ---------- 知识库 / AI 助手 ----------
    public record KbDocReq(@NotBlank(message = "标题不能为空") String title,
                           @NotBlank(message = "内容不能为空") String content,
                           String source) {
    }

    public record KbDocVO(Long id, String title, String source, Integer chunks, String createdAt) {
    }

    public record ChatReq(@NotBlank(message = "问题不能为空") String question) {
    }

    public record ChatResp(String answer, List<Ref> references, String model) {
    }

    public record Ref(String title, String snippet, double score) {
    }

    // ---------- 积分（B 期） ----------
    public record CreditBalanceVO(int balance, int todaySpent, int todayCalls) {
    }

    public record CreditLedgerVO(Long id, String kind, String bizType, String bizNo, Integer delta,
                                 Integer tokensIn, Integer tokensOut, boolean estimated,
                                 BigDecimal usdCost, String note, String createdAt) {
    }
}
