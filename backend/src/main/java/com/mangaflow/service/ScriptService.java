package com.mangaflow.service;

import com.mangaflow.ai.LlmClient;
import com.mangaflow.ai.LlmUsage;
import com.mangaflow.ai.PromptTemplates;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.mangaflow.cache.CacheService;
import com.mangaflow.common.BizException;
import com.mangaflow.common.ResultCode;
import com.mangaflow.dto.Dtos;
import com.mangaflow.entity.CharacterAsset;
import com.mangaflow.entity.Drama;
import com.mangaflow.entity.ScriptVersion;
import com.mangaflow.mapper.CharacterAssetMapper;
import com.mangaflow.mapper.ScriptVersionMapper;
import com.mangaflow.security.LoginUser;
import com.mangaflow.security.UserContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.util.DigestUtils;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 剧本生成：SSE 流式返回 + 积分扣费（B 期）。
 *
 * 关键设计：
 * 1) 请求线程只建流后立刻返回，模型调用丢进独立线程池；
 * 2) 顺序定死：校验幂等 → 写 RUNNING → HOLD 预扣（失败则 402 不外呼）→ 外呼流式 → SETTLE → done 帧带 credits/balance；
 * 3) token 只认上游 usage，拿不到才估算并打 estimated 标记（不再用 length()/2 冒充真实值）；
 * 4) 断开 = 部分成功：按已累计 delta 估算落版本 + SETTLE（不全额退，否则白嫖半篇）。
 */
@Slf4j
@Service
public class ScriptService {

    private static final DateTimeFormatter DTF = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final int MAX_PER_MINUTE = 5;

    private final DramaService dramaService;
    private final ScriptVersionMapper scriptVersionMapper;
    private final CharacterAssetMapper characterAssetMapper;
    private final LlmClient llmClient;
    private final CacheService cacheService;
    private final ThreadPoolTaskExecutor aiExecutor;
    private final CreditService creditService;
    private final GenIdempotencyService idempotencyService;

    public ScriptService(DramaService dramaService,
                         ScriptVersionMapper scriptVersionMapper,
                         CharacterAssetMapper characterAssetMapper,
                         LlmClient llmClient,
                         CacheService cacheService,
                         @Qualifier("aiExecutor") ThreadPoolTaskExecutor aiExecutor,
                         CreditService creditService,
                         GenIdempotencyService idempotencyService) {
        this.dramaService = dramaService;
        this.scriptVersionMapper = scriptVersionMapper;
        this.characterAssetMapper = characterAssetMapper;
        this.llmClient = llmClient;
        this.cacheService = cacheService;
        this.aiExecutor = aiExecutor;
        this.creditService = creditService;
        this.idempotencyService = idempotencyService;
    }

    public SseEmitter generate(Long dramaId, Dtos.ScriptGenReq req, String idemKey) {
        LoginUser user = UserContext.require();
        Drama drama = dramaService.require(dramaId);

        if (idemKey == null || idemKey.isBlank()) {
            throw new BizException(ResultCode.IDEM_KEY_REQUIRED, "缺少幂等键 X-Idem-Key");
        }

        long used = cacheService.incr("ai:gen:" + user.getId(), 1, Duration.ofMinutes(1));
        if (used > MAX_PER_MINUTE) {
            throw new BizException(ResultCode.RATE_LIMIT, "AI 生成太频繁，请 1 分钟后再试");
        }

        List<CharacterAsset> characters = characterAssetMapper.selectList(Wrappers.<CharacterAsset>lambdaQuery()
                .eq(CharacterAsset::getDramaId, dramaId));
        String charDesc = characters.stream()
                .map(c -> c.getName() + "：" + (c.getDescription() == null ? "" : c.getDescription()))
                .collect(Collectors.joining("；"));
        String userPrompt = PromptTemplates.scriptUser(drama.getTitle(), drama.getGenre(), drama.getStyle(),
                drama.getSynopsis(), charDesc, req == null ? null : req.extraRequirement());

        // 幂等键作用在「生成 + 扣费」这一层：请求体摘要取 userPrompt（含 extraRequirement）
        String reqSha = DigestUtils.md5DigestAsHex(
                (dramaId + "|" + (req == null ? "" : String.valueOf(req.extraRequirement())) + "|" + userPrompt)
                        .getBytes(StandardCharsets.UTF_8));

        SseEmitter emitter = new SseEmitter(180_000L);
        emitter.onTimeout(() -> log.warn("sse timeout, dramaId={}", dramaId));
        emitter.onError(e -> log.warn("sse error, dramaId={}, msg={}", dramaId, e.getMessage()));

        GenIdempotencyService.Claim claim = idempotencyService.claim(idemKey, reqSha);
        switch (claim.action()) {
            case "CONFLICT" -> throw GenIdempotencyService.conflict();
            case "RUNNING" -> throw GenIdempotencyService.inProgress();
            case "REPLAY_DONE" -> {
                // 首次已成功：不重跑模型，回放 done 帧（带首次 versionId / credits），余额已结算过
                aiExecutor.execute(() -> replayDone(emitter, claim, user));
                return emitter;
            }
            default -> {
                // NEW：正常走
            }
        }

        aiExecutor.execute(() -> doGenerate(emitter, drama, userPrompt, user, claim.bizNo(), idemKey));
        return emitter;
    }

    /** 幂等命中 DONE：不发流，直接回放 done 帧后 complete（不重复扣费、不重复落版本） */
    private void replayDone(SseEmitter emitter, GenIdempotencyService.Claim claim, LoginUser user) {
        try {
            ScriptVersion v = claim.versionId() == null ? null : scriptVersionMapper.selectById(claim.versionId());
            int credits = creditService.netSpent(user.getId(), claim.bizNo());
            int balance = creditService.balance(user.getId());
            if (v != null) {
                sendDone(emitter, v, credits, balance, v.getTokensEstimated() != null && v.getTokensEstimated() == 1);
            }
            emitter.complete();
        } catch (Exception e) {
            log.warn("replay done failed, bizNo={}", claim.bizNo(), e);
            emitter.completeWithError(e);
        }
    }

    private void doGenerate(SseEmitter emitter, Drama drama, String userPrompt, LoginUser user,
                            String bizNo, String idemKey) {
        StringBuilder sb = new StringBuilder();
        boolean[] broken = {false};
        int estIn = Math.max(1, userPrompt.length() / 4);
        int holdAmount = creditService.computeHold(estIn);

        // 先 HOLD 再外呼：预扣不成功绝不调用模型
        try {
            creditService.hold(user.getId(), bizNo, holdAmount);
        } catch (BizException e) {
            idempotencyService.markFailed(idemKey, ResultCode.CREDIT_INSUFFICIENT.getCode());
            sendError(emitter, "CREDIT_INSUFFICIENT", e.getMessage());
            emitter.complete();
            return;
        }

        try {
            LlmUsage usage = llmClient.streamChat(PromptTemplates.SCRIPT_SYSTEM, userPrompt, delta -> {
                if (broken[0]) {
                    return;
                }
                sb.append(delta);
                try {
                    emitter.send(SseEmitter.event().name("delta")
                            .data(Map.of("t", delta), MediaType.APPLICATION_JSON));
                } catch (IOException | IllegalStateException e) {
                    // 客户端断开：停止继续消耗模型 token，但已产出的按部分结算
                    broken[0] = true;
                    log.info("client closed sse, stop streaming, dramaId={}", drama.getId());
                }
            });

            boolean estimated = usage == null || !usage.present();

            if (broken[0]) {
                // 断开 = 部分成功：上游虽可能跑完全量，但我们只把已累计的 sb 交付给用户，
                // 所以 token 必须按已累计 delta 估算（estimated=1），不能用全额 usage，否则内容与 tokens 对不上。
                int dIn = estIn;
                int dOut = Math.max(1, sb.length() / 2);
                int dActual = creditService.computeActual(dIn, dOut);
                ScriptVersion saved = saveVersion(drama, sb.toString(), userPrompt, user.getId(),
                        dIn + dOut, true, "client_disconnected");
                creditService.settle(user.getId(), bizNo, holdAmount, dActual, dIn, dOut,
                        true, java.math.BigDecimal.ZERO, "client_disconnected");
                idempotencyService.markDone(idemKey, bizNo, saved.getId());
                emitter.complete();
                return;
            }

            int tokensIn = estimated ? Math.max(1, userPrompt.length() / 4) : usage.promptTokens();
            int tokensOut = estimated ? Math.max(1, sb.length() / 2) : usage.completionTokens();
            int actual = creditService.computeActual(tokensIn, tokensOut);

            // 成功：先落版本 + SETTLE，再发 done（结算必须在 done 之前）
            ScriptVersion saved = saveVersion(drama, sb.toString(), userPrompt, user.getId(),
                    tokensIn + tokensOut, estimated, null);
            creditService.settle(user.getId(), bizNo, holdAmount, actual, tokensIn, tokensOut,
                    estimated, java.math.BigDecimal.ZERO, null);
            idempotencyService.markDone(idemKey, bizNo, saved.getId());

            int balance = creditService.balance(user.getId());
            sendDone(emitter, saved, actual, balance, estimated);
            emitter.complete();
        } catch (Exception e) {
            log.error("generate script failed, dramaId={}, bizNo={}", drama.getId(), bizNo, e);
            // 失败：全额 REFUND（净额 0），落 idempotency=FAILED 允许重试
            creditService.refund(user.getId(), bizNo, holdAmount, "gen failed: " + truncate(e.getMessage()));
            idempotencyService.markFailed(idemKey, errorStatus(e));
            sendError(emitter, "GEN_FAILED", "生成失败：" + e.getMessage());
            emitter.completeWithError(e);
        }
    }

    private void sendDone(SseEmitter emitter, ScriptVersion saved, int credits, int balance, boolean estimated) {
        try {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("versionId", saved.getId());
            data.put("versionNo", saved.getVersionNo());
            data.put("model", saved.getModel());
            data.put("tokens", saved.getTokens());
            data.put("estimated", estimated);
            data.put("credits", credits);
            data.put("balance", balance);
            emitter.send(SseEmitter.event().name("done").data(data, MediaType.APPLICATION_JSON));
        } catch (Exception e) {
            log.warn("send done frame failed, versionId={}", saved.getId(), e);
        }
    }

    private void sendError(SseEmitter emitter, String code, String message) {
        try {
            emitter.send(SseEmitter.event().name("error")
                    .data(Map.of("code", code, "message", message), MediaType.APPLICATION_JSON));
        } catch (Exception ignored) {
            // 已断开则无需再通知
        }
    }

    private ScriptVersion saveVersion(Drama drama, String content, String prompt, Long userId,
                                      int tokens, boolean estimated, String note) {
        ScriptVersion last = scriptVersionMapper.selectOne(Wrappers.<ScriptVersion>lambdaQuery()
                .eq(ScriptVersion::getDramaId, drama.getId())
                .orderByDesc(ScriptVersion::getVersionNo)
                .last("limit 1"));
        ScriptVersion v = new ScriptVersion();
        v.setDramaId(drama.getId());
        v.setVersionNo(last == null ? 1 : last.getVersionNo() + 1);
        v.setContent(content);
        v.setPrompt(prompt);
        v.setModel(llmClient.providerName());
        v.setTokens(Math.max(1, tokens));
        v.setTokensEstimated(estimated ? 1 : 0);
        v.setCreatedBy(userId);
        v.setCreatedAt(LocalDateTime.now());
        scriptVersionMapper.insert(v);

        if ("DRAFT".equals(drama.getStatus())) {
            dramaService.updateStatus(drama.getId(), "WRITING");
        }
        return v;
    }

    private static int errorStatus(Exception e) {
        return e instanceof BizException be ? be.getResultCode().getCode() : 500;
    }

    private static String truncate(String s) {
        if (s == null) {
            return null;
        }
        return s.length() <= 200 ? s : s.substring(0, 200);
    }

    public List<Dtos.ScriptVersionVO> versions(Long dramaId) {
        dramaService.require(dramaId);
        return scriptVersionMapper.selectList(Wrappers.<ScriptVersion>lambdaQuery()
                        .eq(ScriptVersion::getDramaId, dramaId)
                        .orderByDesc(ScriptVersion::getVersionNo))
                .stream()
                .map(v -> new Dtos.ScriptVersionVO(v.getId(), v.getDramaId(), v.getVersionNo(), v.getContent(),
                        v.getPrompt(), v.getModel(), v.getTokens(),
                        v.getTokensEstimated() != null && v.getTokensEstimated() == 1,
                        v.getCreatedAt() == null ? null : v.getCreatedAt().format(DTF)))
                .toList();
    }
}
