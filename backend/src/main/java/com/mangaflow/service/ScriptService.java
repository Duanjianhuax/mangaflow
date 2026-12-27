package com.mangaflow.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.mangaflow.ai.LlmClient;
import com.mangaflow.ai.PromptTemplates;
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
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 剧本生成：SSE 流式返回。
 *
 * 关键设计（值得写进技术文档）：
 * 1) 请求线程只负责建流后立刻返回，真正的模型调用丢进独立线程池，避免占用 Tomcat 线程；
 * 2) 用户身份在进入异步前取出快照，因为 ThreadLocal 在新线程里是空的；
 * 3) 落库发生在流结束后，保证「用户看到的 = 存下来的」，且失败不产生脏版本；
 * 4) 用缓存做每分钟次数限制，防止前端连环点导致的大模型费用失控。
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

    public ScriptService(DramaService dramaService,
                         ScriptVersionMapper scriptVersionMapper,
                         CharacterAssetMapper characterAssetMapper,
                         LlmClient llmClient,
                         CacheService cacheService,
                         @Qualifier("aiExecutor") ThreadPoolTaskExecutor aiExecutor) {
        this.dramaService = dramaService;
        this.scriptVersionMapper = scriptVersionMapper;
        this.characterAssetMapper = characterAssetMapper;
        this.llmClient = llmClient;
        this.cacheService = cacheService;
        this.aiExecutor = aiExecutor;
    }

    public SseEmitter generate(Long dramaId, Dtos.ScriptGenReq req) {
        LoginUser user = UserContext.require();
        Drama drama = dramaService.require(dramaId);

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

        SseEmitter emitter = new SseEmitter(180_000L);
        emitter.onTimeout(() -> log.warn("sse timeout, dramaId={}", dramaId));
        emitter.onError(e -> log.warn("sse error, dramaId={}, msg={}", dramaId, e.getMessage()));

        aiExecutor.execute(() -> doGenerate(emitter, drama, userPrompt, user));
        return emitter;
    }

    private void doGenerate(SseEmitter emitter, Drama drama, String userPrompt, LoginUser user) {
        StringBuilder sb = new StringBuilder();
        boolean[] broken = {false};
        try {
            llmClient.streamChat(PromptTemplates.SCRIPT_SYSTEM, userPrompt, delta -> {
                if (broken[0]) {
                    return;
                }
                sb.append(delta);
                try {
                    emitter.send(SseEmitter.event().name("delta")
                            .data(Map.of("t", delta), MediaType.APPLICATION_JSON));
                } catch (IOException | IllegalStateException e) {
                    // 客户端断开：停止继续消耗模型 token
                    broken[0] = true;
                    log.info("client closed sse, stop streaming, dramaId={}", drama.getId());
                }
            });
            if (broken[0]) {
                emitter.complete();
                return;
            }
            ScriptVersion saved = saveVersion(drama, sb.toString(), userPrompt, user.getId());
            emitter.send(SseEmitter.event().name("done").data(Map.of(
                    "versionId", saved.getId(),
                    "versionNo", saved.getVersionNo(),
                    "model", saved.getModel(),
                    "tokens", saved.getTokens()), MediaType.APPLICATION_JSON));
            emitter.complete();
        } catch (Exception e) {
            log.error("generate script failed, dramaId={}", drama.getId(), e);
            try {
                emitter.send(SseEmitter.event().name("error")
                        .data(Map.of("message", "生成失败：" + e.getMessage()), MediaType.APPLICATION_JSON));
            } catch (Exception ignored) {
                // 已断开则无需再通知
            }
            emitter.completeWithError(e);
        }
    }

    private ScriptVersion saveVersion(Drama drama, String content, String prompt, Long userId) {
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
        v.setTokens(Math.max(1, content.length() / 2));
        v.setCreatedBy(userId);
        v.setCreatedAt(LocalDateTime.now());
        scriptVersionMapper.insert(v);

        // 首次生成后推进状态，形成「可讲的产品闭环」
        if ("DRAFT".equals(drama.getStatus())) {
            dramaService.updateStatus(drama.getId(), "WRITING");
        }
        return v;
    }

    public List<Dtos.ScriptVersionVO> versions(Long dramaId) {
        dramaService.require(dramaId);
        return scriptVersionMapper.selectList(Wrappers.<ScriptVersion>lambdaQuery()
                        .eq(ScriptVersion::getDramaId, dramaId)
                        .orderByDesc(ScriptVersion::getVersionNo))
                .stream()
                .map(v -> new Dtos.ScriptVersionVO(v.getId(), v.getDramaId(), v.getVersionNo(), v.getContent(),
                        v.getPrompt(), v.getModel(), v.getTokens(),
                        v.getCreatedAt() == null ? null : v.getCreatedAt().format(DTF)))
                .toList();
    }
}
