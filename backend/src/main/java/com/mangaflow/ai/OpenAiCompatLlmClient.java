package com.mangaflow.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mangaflow.common.BizException;
import com.mangaflow.common.ResultCode;
import com.mangaflow.config.AppProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * OpenAI 兼容协议客户端：豆包(方舟) / DeepSeek / 通义 / GPT 均可，只改 base-url + model。
 * 用 JDK 自带 HttpClient 实现，避免为了一个流式接口引入 WebFlux。
 */
@Slf4j
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.ai.provider", havingValue = "openai")
public class OpenAiCompatLlmClient implements LlmClient {

    private final AppProperties props;
    private final ObjectMapper objectMapper;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    @Override
    public String providerName() {
        return "openai-compat:" + props.getAi().getModel();
    }

    @Override
    public String chat(String systemPrompt, String userPrompt) {
        HttpRequest req = buildRequest(body(systemPrompt, userPrompt, false));
        try {
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() / 100 != 2) {
                log.error("llm http {} body={}", resp.statusCode(), resp.body());
                if (resp.statusCode() == 429) {
                    throw new BizException(ResultCode.RATE_LIMIT, "演示额度已达上限（每分钟 20 次），请稍候再试");
                }
                throw new BizException(ResultCode.AI_ERROR, "大模型调用失败: HTTP " + resp.statusCode());
            }
            JsonNode node = objectMapper.readTree(resp.body());
            return node.path("choices").path(0).path("message").path("content").asText("");
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.error("llm call error", e);
            throw new BizException(ResultCode.AI_ERROR, "大模型调用异常: " + e.getMessage());
        }
    }

    @Override
    public LlmUsage streamChat(String systemPrompt, String userPrompt, Consumer<String> onDelta) {
        HttpRequest req = buildRequest(body(systemPrompt, userPrompt, true));
        try {
            HttpResponse<java.util.stream.Stream<String>> resp =
                    http.send(req, HttpResponse.BodyHandlers.ofLines());
            if (resp.statusCode() / 100 != 2) {
                if (resp.statusCode() == 429) {
                    throw new BizException(ResultCode.RATE_LIMIT, "演示额度已达上限（每分钟 20 次），请稍候再试");
                }
                throw new BizException(ResultCode.AI_ERROR, "大模型流式调用失败: HTTP " + resp.statusCode());
            }
            // 末尾可能带一块 usage（stream_options.include_usage 开启时），单独取出
            LlmUsage[] usage = {LlmUsage.unknown()};
            resp.body().forEach(line -> {
                if (!line.startsWith("data:")) {
                    return;
                }
                String payload = line.substring(5).trim();
                if (payload.isEmpty() || "[DONE]".equals(payload)) {
                    return;
                }
                try {
                    JsonNode node = objectMapper.readTree(payload);
                    JsonNode u = node.path("usage");
                    if (!u.isMissingNode() && !u.isNull()
                            && u.has("prompt_tokens") && u.has("completion_tokens")) {
                        usage[0] = new LlmUsage(u.path("prompt_tokens").asInt(),
                                u.path("completion_tokens").asInt());
                    }
                    String delta = node.path("choices").path(0).path("delta").path("content").asText("");
                    if (!delta.isEmpty()) {
                        onDelta.accept(delta);
                    }
                } catch (Exception ignored) {
                    // 单行解析失败不影响整体流
                }
            });
            return usage[0];
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.error("llm stream error", e);
            throw new BizException(ResultCode.AI_ERROR, "大模型流式调用异常: " + e.getMessage());
        }
    }

    private String body(String systemPrompt, String userPrompt, boolean stream) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", props.getAi().getModel());
        body.put("messages", List.of(
                Map.of("role", "system", "content", systemPrompt),
                Map.of("role", "user", "content", userPrompt)));
        body.put("temperature", props.getAi().getTemperature());
        body.put("stream", stream);
        if (stream) {
            // 要求上游在流末返回 usage（OpenAI 兼容协议；部分兼容层会丢，此时回退估算）
            body.put("stream_options", Map.of("include_usage", true));
        }
        try {
            return objectMapper.writeValueAsString(body);
        } catch (Exception e) {
            throw new BizException(ResultCode.AI_ERROR, "构造请求体失败");
        }
    }

    private HttpRequest buildRequest(String json) {
        String url = props.getAi().getBaseUrl().replaceAll("/$", "") + "/chat/completions";
        return HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofSeconds(90))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + props.getAi().getApiKey())
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build();
    }
}
