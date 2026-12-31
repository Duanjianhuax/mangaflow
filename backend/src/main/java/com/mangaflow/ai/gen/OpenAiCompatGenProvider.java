package com.mangaflow.ai.gen;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.util.Map;

/**
 * 直连 OpenAI 兼容图像端点（豆包方舟 / 即梦 / 任何 /v1/images/generations 兼容网关）。
 *
 * 为什么直连而不是经 relaymeter：mangaflow 的文本链路走 relaymeter 的 /v1/chat/completions，
 * 但 relaymeter 尚未实现 /v1/images/generations（见 README 已知边界），图像请求打到它会 404。
 * 因此图像链路独立配置 AI_IMAGE_BASE_URL / AI_IMAGE_API_KEY，直连真实上游。
 *
 * 只用 JDK HttpClient（不引 WebFlux / Feign）。失败一律抛 GenException，错误码由 AiErrorMapper 归一。
 */
@Slf4j
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.ai.provider", havingValue = "openai")
public class OpenAiCompatGenProvider implements GenProvider {

    private final AppProperties props;
    private final ObjectMapper objectMapper;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    @Override
    public String providerName() {
        return "openai-compat:" + props.getAi().getImageModel();
    }

    @Override
    public GenResult generate(GenRequest req) {
        String base = props.getAi().getImageBaseUrl();
        if (base == null || base.isBlank()) {
            throw new GenException(GenErrorCode.AI_AUTH, null,
                    "AI_IMAGE_BASE_URL 未配置，图像链路无法调用上游");
        }
        String json = body(req);
        HttpRequest httpReq = HttpRequest.newBuilder()
                .uri(URI.create(endpoint(base)))
                .timeout(Duration.ofSeconds(90))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + nullToEmpty(props.getAi().getImageApiKey()))
                .header("X-Request-Id", "mf-task-" + req.taskId())
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build();

        long start = System.currentTimeMillis();
        HttpResponse<String> resp;
        try {
            resp = http.send(httpReq, HttpResponse.BodyHandlers.ofString());
        } catch (java.net.http.HttpTimeoutException e) {
            throw new GenException(GenErrorCode.AI_TIMEOUT, null, truncate("read/connect timeout: " + e.getMessage()), e);
        } catch (java.io.IOException e) {
            // 连接被拒 / 网络不可达：没有 HTTP 状态，按超时/不可达归一到 AI_TIMEOUT（可重试）
            throw new GenException(GenErrorCode.AI_TIMEOUT, null, truncate("transport: " + e.getMessage()), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GenException(GenErrorCode.AI_TIMEOUT, null, "interrupted", e);
        }
        int latency = (int) (System.currentTimeMillis() - start);
        String requestId = requestId(resp);

        if (resp.statusCode() / 100 != 2) {
            GenErrorCode code = AiErrorMapper.map(resp.statusCode(), resp.body());
            throw new GenException(code == null ? GenErrorCode.AI_UPSTREAM_4XX : code,
                    resp.statusCode(), truncate(resp.body()));
        }

        String url = extractUrl(resp.body());
        if (url == null) {
            // 200 但没有可用图片地址，或命中审核拦截：归一到 AI_CONTENT_BLOCKED
            throw new GenException(GenErrorCode.AI_CONTENT_BLOCKED, resp.statusCode(), truncate(resp.body()));
        }
        return new GenResult(url, providerName(), requestId, resp.statusCode(), latency);
    }

    private String body(GenRequest req) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", props.getAi().getImageModel());
        body.put("prompt", req.prompt());
        body.put("n", 1);
        body.put("size", "1024x1024");
        try {
            return objectMapper.writeValueAsString(body);
        } catch (Exception e) {
            throw new GenException(GenErrorCode.AI_UPSTREAM_4XX, null, "构造请求体失败");
        }
    }

    /** base 可写成 http://host/v1 或完整 .../v1/images/generations，两种都兼容 */
    private static String endpoint(String base) {
        String b = base.replaceAll("/+$", "");
        if (b.endsWith("/images/generations")) {
            return b;
        }
        return b + "/images/generations";
    }

    private String requestId(HttpResponse<String> resp) {
        for (String h : new String[]{"x-oneapi-request-id", "x-request-id", "request-id", "x-ms-request-id"}) {
            var v = resp.headers().firstValue(h);
            if (v.isPresent() && !v.get().isBlank()) {
                return v.get();
            }
        }
        try {
            JsonNode node = objectMapper.readTree(resp.body());
            String id = node.path("id").asText("");
            return id.isBlank() ? null : id;
        } catch (Exception e) {
            return null;
        }
    }

    /** OpenAI images 响应：data[0].url（或被截断的 b64_json 我们直接忽略）。取不到返回 null。 */
    private String extractUrl(String body) {
        try {
            JsonNode node = objectMapper.readTree(body);
            JsonNode data = node.path("data");
            if (data.isArray() && data.size() > 0) {
                String url = data.get(0).path("url").asText("");
                if (!url.isBlank()) {
                    return url;
                }
            }
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    private static String truncate(String s) {
        if (s == null) {
            return null;
        }
        return s.length() <= 500 ? s : s.substring(0, 500);
    }
}
