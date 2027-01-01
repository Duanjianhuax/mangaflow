package com.mangaflow;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.mangaflow.ai.LlmClient;
import com.mangaflow.ai.LlmUsage;
import com.mangaflow.common.BizException;
import com.mangaflow.common.ResultCode;
import com.mangaflow.entity.CreditLedger;
import com.mangaflow.entity.ScriptVersion;
import com.mangaflow.mapper.CreditLedgerMapper;
import com.mangaflow.mapper.ScriptVersionMapper;
import com.mangaflow.service.CreditService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.ActiveProfiles;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 429（上游限流）→ 全额 REFUND、净额 0、不落版本（H2；用一个「已 HOLD 后抛 RATE_LIMIT」的替身 LLM 驱动）。
 * 对应 §10-9：限流不得扣费。这里把「网关 429 被归因到 RATE_LIMIT」在应用层验证到底。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class ScriptRateLimitRefundTest {

    /** 覆盖默认为 mock 的 LlmClient：流式调用直接抛 429，模拟打到上游就限流 */
    @TestConfiguration
    static class FailingLlm {
        @Bean
        @Primary
        LlmClient rateLimitedLlm() {
            return new LlmClient() {
                public String providerName() { return "failing-llm"; }
                public String chat(String s, String u) { throw new BizException(ResultCode.RATE_LIMIT, "演示额度已达上限"); }
                public LlmUsage streamChat(String s, String u, Consumer<String> d) {
                    throw new BizException(ResultCode.RATE_LIMIT, "演示额度已达上限（每分钟 20 次），请稍候再试");
                }
            };
        }
    }

    @LocalServerPort private int port;
    @Autowired private CreditLedgerMapper ledgerMapper;
    @Autowired private ScriptVersionMapper versionMapper;
    @Autowired private CreditService creditService;

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    private String base() { return "http://127.0.0.1:" + port + "/api/v1"; }

    private record U(String token, long id) {}

    private U freshUser() throws Exception {
        String username = "rl" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        client.send(HttpRequest.newBuilder(URI.create(base() + "/auth/register")).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"username\":\"" + username + "\",\"password\":\"123456\"}"))
                .build(), HttpResponse.BodyHandlers.ofString());
        HttpResponse<String> login = client.send(HttpRequest.newBuilder(URI.create(base() + "/auth/login"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"username\":\"" + username + "\",\"password\":\"123456\"}"))
                .build(), HttpResponse.BodyHandlers.ofString());
        var om = new com.fasterxml.jackson.databind.ObjectMapper();
        var data = om.readTree(login.body()).path("data");
        return new U(data.path("token").asText(), data.path("user").path("id").asLong());
    }

    private String readSse(HttpRequest.Builder b) throws Exception {
        HttpResponse<InputStream> raw = client.send(b.timeout(Duration.ofSeconds(60)).build(),
                HttpResponse.BodyHandlers.ofInputStream());
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        try (InputStream in = raw.body()) {
            byte[] c = new byte[4096]; int n;
            while ((n = in.read(c)) != -1) buf.write(c, 0, n);
        } catch (IOException eof) { /* 无终止块视为结束 */ }
        return new String(buf.toByteArray(), StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("429：写 HOLD(负)+REFUND(正)，净额 0，余额回到赠分，且无新版本")
    void rateLimitRefundsFully() throws Exception {
        U u = freshUser();
        int before = creditService.balance(u.id());
        assertThat(before).isEqualTo(1000);
        long versionsBefore = versionMapper.selectCount(Wrappers.<ScriptVersion>lambdaQuery());

        String body = readSse(HttpRequest.newBuilder(URI.create(base() + "/dramas/1/scripts/generate"))
                .header("Authorization", "Bearer " + u.token())
                .header("Accept", "text/event-stream")
                .header("Content-Type", "application/json")
                .header("X-Idem-Key", "rl-" + UUID.randomUUID())
                .POST(HttpRequest.BodyPublishers.ofString("{\"extraRequirement\":\"限流\"}")));

        assertThat(body).contains("event:error");
        // 账本：HOLD + REFUND，净额 0
        List<CreditLedger> rows = ledgerMapper.selectList(Wrappers.<CreditLedger>lambdaQuery()
                .eq(CreditLedger::getUserId, u.id()).eq(CreditLedger::getBizType, "SCRIPT"));
        long holds = rows.stream().filter(r -> "HOLD".equals(r.getKind())).count();
        long refunds = rows.stream().filter(r -> "REFUND".equals(r.getKind())).count();
        assertThat(holds).isEqualTo(1);
        assertThat(refunds).isEqualTo(1);
        assertThat(rows.stream().mapToInt(CreditLedger::getDelta).sum()).isZero();
        assertThat(creditService.balance(u.id())).isEqualTo(before);
        // 失败不落版本
        assertThat(versionMapper.selectCount(Wrappers.<ScriptVersion>lambdaQuery())).isEqualTo(versionsBefore);
    }
}
