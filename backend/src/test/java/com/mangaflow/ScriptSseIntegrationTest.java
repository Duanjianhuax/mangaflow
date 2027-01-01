package com.mangaflow;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 剧本 SSE 的端到端测试：真起 Tomcat、真走 HTTP 流，验证
 * 「流式帧能持续推送 → 结束有 done → 结束后剧本已落库且 JSON 合法」。
 *
 * 为什么不用 MockMvc：SseEmitter 的写入发生在业务线程，MockMvc 只能拿到异步启动状态，
 * 拿不到真实的分帧顺序，这类异步流必须用真实端口才能验。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class ScriptSseIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper om;

    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    private String base() {
        return "http://127.0.0.1:" + port + "/api/v1";
    }

    private HttpResponse<String> send(HttpRequest.Builder builder) throws Exception {
        return client.send(builder.timeout(Duration.ofSeconds(90)).build(), HttpResponse.BodyHandlers.ofString());
    }

    /**
     * SSE 专属发送：curl 能正常收流，但 JDK HttpClient 对 chunked 结尾非常严格
     * （Tomcat 的 SseEmitter 在 complete 后不发 0-chunk 终止符，会抛 READING_LENGTH）。
     * 这里用 InputStream 读到 EOF 为止，把“缺少终止块”当成正常结束，其余错误照常抛出。
     */
    private SimpleResponse sendSse(HttpRequest.Builder builder) throws Exception {
        HttpResponse<InputStream> raw = client.send(builder.timeout(Duration.ofSeconds(90)).build(),
                HttpResponse.BodyHandlers.ofInputStream());
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        try (InputStream in = raw.body()) {
            byte[] chunk = new byte[4096];
            int n;
            while ((n = in.read(chunk)) != -1) {
                buf.write(chunk, 0, n);
            }
        } catch (IOException eof) {
            // 流被服务端直接关闭（无终止块），已读到的内容有效，继续断言
        }
        return new SimpleResponse(raw, buf.toByteArray());
    }

    private record SimpleResponse(HttpResponse<?> raw, byte[] body) {
        int statusCode() {
            return raw.statusCode();
        }

        String contentType() {
            return raw.headers().firstValue("Content-Type").orElse("");
        }

        String text() {
            return new String(body, StandardCharsets.UTF_8);
        }
    }

    @Test
    @DisplayName("SSE 生成剧本：delta 分帧 → done 收尾 → 版本落库且分镜 JSON 合法")
    void generateScriptBySse() throws Exception {
        HttpResponse<String> login = send(HttpRequest.newBuilder(URI.create(base() + "/auth/login"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"username\":\"admin\",\"password\":\"123456\"}")));
        String token = om.readTree(login.body()).path("data").path("token").asText();
        assertThat(token).isNotBlank();

        // 取一个种子项目（初始化保证至少有 3 个）
        HttpResponse<String> dramas = send(HttpRequest.newBuilder(URI.create(base() + "/dramas?page=1&size=1"))
                .header("Authorization", "Bearer " + token).GET());
        long dramaId = om.readTree(dramas.body()).path("data").path("records").get(0).path("id").asLong();
        assertThat(dramaId).isPositive();

        long start = System.currentTimeMillis();
        SimpleResponse sse = sendSse(HttpRequest.newBuilder(
                        URI.create(base() + "/dramas/" + dramaId + "/scripts/generate"))
                .header("Authorization", "Bearer " + token)
                .header("Accept", "text/event-stream")
                .header("Content-Type", "application/json")
                .header("X-Idem-Key", "sse-test-" + System.nanoTime())
                .POST(HttpRequest.BodyPublishers.ofString("{\"extraRequirement\":\"节奏再快一点\"}")));
        long cost = System.currentTimeMillis() - start;

        assertThat(sse.statusCode()).isEqualTo(200);
        assertThat(sse.contentType()).contains("text/event-stream");

        String body = sse.text();
        assertThat(body).contains("event:delta");
        assertThat(body).contains("event:done");
        assertThat(body).contains("\"credits\"");
        assertThat(body).contains("\"balance\"");
        assertThat(body).doesNotContain("event:error");

        // delta 帧数量：MockLlmClient 按 14 字符切片，剧本 JSON 至少十几帧
        int frames = body.split("event:delta", -1).length - 1;
        assertThat(frames).isGreaterThan(10);

        // 真正落库了：版本列表里能读到刚生成的内容，且分镜 JSON 合法
        HttpResponse<String> versions = send(HttpRequest.newBuilder(
                        URI.create(base() + "/dramas/" + dramaId + "/scripts"))
                .header("Authorization", "Bearer " + token).GET());
        JsonNode list = om.readTree(versions.body()).path("data");
        assertThat(list.size()).isGreaterThan(0);
        JsonNode latest = list.get(0);
        JsonNode script = om.readTree(latest.path("content").asText());
        assertThat(script.path("shots").size()).isEqualTo(8);
        assertThat(latest.path("prompt").asText()).isNotBlank();

        System.out.printf("[SSE] dramaId=%d frames=%d 耗时=%dms versionNo=%d%n",
                dramaId, frames, cost, latest.path("versionNo").asInt());
    }
}
