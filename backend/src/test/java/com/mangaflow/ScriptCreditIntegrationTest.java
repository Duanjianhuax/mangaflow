package com.mangaflow;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mangaflow.entity.CreditLedger;
import com.mangaflow.entity.ScriptVersion;
import com.mangaflow.mapper.CreditLedgerMapper;
import com.mangaflow.mapper.ScriptVersionMapper;
import com.mangaflow.service.CreditService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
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
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 文本生成扣费的端到端（H2，不打真上游/网关）：
 * 成功三步齐 + done 帧带 credits/balance；幂等重放不重复扣；余额不足 402 帧不调用/净值不变；断开按部分结算。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class ScriptCreditIntegrationTest {

    @LocalServerPort private int port;
    @Autowired private ObjectMapper om;
    @Autowired private CreditLedgerMapper ledgerMapper;
    @Autowired private ScriptVersionMapper versionMapper;
    @Autowired private CreditService creditService;

    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10)).build();

    private String base() {
        return "http://127.0.0.1:" + port + "/api/v1";
    }

    /** 注册一个新用户并登录，返回 token + userId，隔离账本 */
    private record User(String token, long id) {}

    private User freshUser() throws Exception {
        String username = "u" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String reg = "{\"username\":\"" + username + "\",\"password\":\"123456\",\"nickname\":\"扣费测试\"}";
        HttpClient c = client;
        c.send(HttpRequest.newBuilder(URI.create(base() + "/auth/register"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(reg)).build(), HttpResponse.BodyHandlers.ofString());
        HttpResponse<String> login = c.send(HttpRequest.newBuilder(URI.create(base() + "/auth/login"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(
                        "{\"username\":\"" + username + "\",\"password\":\"123456\"}")).build(),
                HttpResponse.BodyHandlers.ofString());
        JsonNode data = om.readTree(login.body()).path("data");
        return new User(data.path("token").asText(), data.path("user").path("id").asLong());
    }

    private long firstDramaId(String token) throws Exception {
        HttpResponse<String> r = client.send(HttpRequest.newBuilder(URI.create(base() + "/dramas?page=1&size=1"))
                .header("Authorization", "Bearer " + token).GET().build(), HttpResponse.BodyHandlers.ofString());
        return om.readTree(r.body()).path("data").path("records").get(0).path("id").asLong();
    }

    private record FullResponse(int status, byte[] body, String contentType) {
        String text() {
            return new String(body, StandardCharsets.UTF_8);
        }
    }

    private FullResponse readAll(HttpRequest.Builder b) throws Exception {
        HttpResponse<InputStream> raw = client.send(b.timeout(Duration.ofSeconds(120)).build(),
                HttpResponse.BodyHandlers.ofInputStream());
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        try (InputStream in = raw.body()) {
            byte[] chunk = new byte[4096];
            int n;
            while ((n = in.read(chunk)) != -1) buf.write(chunk, 0, n);
        } catch (IOException eof) {
            // 无终止块视为正常结束，已读内容有效
        }
        return new FullResponse(raw.statusCode(), buf.toByteArray(),
                raw.headers().firstValue("Content-Type").orElse(""));
    }

    /** 从 SSE 正文里取最后一帧 done 的 JSON data */
    private JsonNode donePayload(String body) throws Exception {
        String data = null;
        for (String frame : body.split("\n\n")) {
            if (frame.contains("event:done")) {
                for (String line : frame.split("\n")) {
                    if (line.startsWith("data:")) data = line.substring(5).trim();
                }
            }
        }
        assertThat(data).as("done frame present").isNotNull();
        return om.readTree(data);
    }

    private List<CreditLedger> ledgerOf(long uid) {
        return ledgerMapper.selectList(Wrappers.<CreditLedger>lambdaQuery()
                .eq(CreditLedger::getUserId, uid).orderByAsc(CreditLedger::getId));
    }

    @Test
    @DisplayName("成功生成：HOLD+SETTLE 各一行，净额=-credits，done 帧带 credits/balance 且 balance 与 SUM 一致")
    void successThreeStep() throws Exception {
        User u = freshUser();
        long dramaId = firstDramaId(u.token());
        int before = creditService.balance(u.id());

        FullResponse sse = readAll(HttpRequest.newBuilder(
                        URI.create(base() + "/dramas/" + dramaId + "/scripts/generate"))
                .header("Authorization", "Bearer " + u.token())
                .header("Accept", "text/event-stream")
                .header("Content-Type", "application/json")
                .header("X-Idem-Key", "ok-" + UUID.randomUUID())
                .POST(HttpRequest.BodyPublishers.ofString("{\"extraRequirement\":\"快节奏\"}")));

        assertThat(sse.contentType()).contains("text/event-stream");
        assertThat(sse.text()).doesNotContain("event:error");
        JsonNode done = donePayload(sse.text());
        int credits = done.path("credits").asInt();
        int balance = done.path("balance").asInt();
        assertThat(credits).isPositive();
        assertThat(balance).isEqualTo(before - credits);

        List<CreditLedger> rows = ledgerOf(u.id()).stream()
                .filter(r -> "SCRIPT".equals(r.getBizType())).toList();
        long holds = rows.stream().filter(r -> "HOLD".equals(r.getKind())).count();
        long settles = rows.stream().filter(r -> "SETTLE".equals(r.getKind())).count();
        assertThat(holds).isEqualTo(1);
        assertThat(settles).isEqualTo(1);
        int net = rows.stream().mapToInt(CreditLedger::getDelta).sum();
        assertThat(net).isEqualTo(-credits);
        // 余额 = SUM(delta)
        assertThat(creditService.balance(u.id())).isEqualTo(before - credits);
        // done 帧 tokens 与落库一致
        ScriptVersion latest = versionMapper.selectList(Wrappers.<ScriptVersion>lambdaQuery()
                .eq(ScriptVersion::getDramaId, dramaId).orderByDesc(ScriptVersion::getId).last("limit 1")).get(0);
        assertThat(latest.getTokens()).isEqualTo(done.path("tokens").asInt());
    }

    @Test
    @DisplayName("幂等重放：同 key 第二次不发流 delta、不新增版本、账本无新增（净额不变）")
    void replaySameKeyNoDoubleCharge() throws Exception {
        User u = freshUser();
        long dramaId = firstDramaId(u.token());
        String key = "dup-" + UUID.randomUUID();

        FullResponse first = readAll(HttpRequest.newBuilder(
                        URI.create(base() + "/dramas/" + dramaId + "/scripts/generate"))
                .header("Authorization", "Bearer " + u.token())
                .header("Accept", "text/event-stream")
                .header("Content-Type", "application/json")
                .header("X-Idem-Key", key)
                .POST(HttpRequest.BodyPublishers.ofString("{\"extraRequirement\":\"同一次\"}")));
        int credits1 = donePayload(first.text()).path("credits").asInt();
        int bal1 = creditService.balance(u.id());

        long versionsAfterFirst = versionMapper.selectCount(Wrappers.<ScriptVersion>lambdaQuery()
                .eq(ScriptVersion::getDramaId, dramaId));
        int ledgerRowsAfterFirst = ledgerOf(u.id()).size();

        FullResponse second = readAll(HttpRequest.newBuilder(
                        URI.create(base() + "/dramas/" + dramaId + "/scripts/generate"))
                .header("Authorization", "Bearer " + u.token())
                .header("Accept", "text/event-stream")
                .header("Content-Type", "application/json")
                .header("X-Idem-Key", key)
                .POST(HttpRequest.BodyPublishers.ofString("{\"extraRequirement\":\"同一次\"}")));

        // 回放：无 delta，只有 done；带首次 credits
        assertThat(second.text()).doesNotContain("event:delta");
        JsonNode replay = donePayload(second.text());
        assertThat(replay.path("credits").asInt()).isEqualTo(credits1);
        // 版本没多、账本没多、余额没变
        assertThat(versionMapper.selectCount(Wrappers.<ScriptVersion>lambdaQuery()
                .eq(ScriptVersion::getDramaId, dramaId))).isEqualTo(versionsAfterFirst);
        assertThat(ledgerOf(u.id())).hasSize(ledgerRowsAfterFirst);
        assertThat(creditService.balance(u.id())).isEqualTo(bal1);
    }

    @Test
    @DisplayName("余额不足：402 错误帧 CREDIT_INSUFFICIENT，不写 HOLD/SETTLE，净值不变（不调用模型）")
    void insufficientEmitsFrameNoLedger() throws Exception {
        User u = freshUser();
        long dramaId = firstDramaId(u.token());
        // 把余额压到极低：直接插入一条大额负 delta（模拟历史消耗），余额剩 1
        CreditLedger drain = new CreditLedger();
        drain.setUserId(u.id());
        drain.setKind("HOLD");
        drain.setBizType("SCRIPT");
        drain.setBizNo("DRAIN-" + UUID.randomUUID());
        drain.setDelta(-(creditService.balance(u.id()) - 1));
        drain.setTokensIn(0); drain.setTokensOut(0); drain.setEstimated(0);
        drain.setUsdCost(java.math.BigDecimal.ZERO);
        drain.setCreatedAt(java.time.LocalDateTime.now());
        ledgerMapper.insert(drain);
        int drainedBal = creditService.balance(u.id());
        assertThat(drainedBal).isEqualTo(1);

        FullResponse sse = readAll(HttpRequest.newBuilder(
                        URI.create(base() + "/dramas/" + dramaId + "/scripts/generate"))
                .header("Authorization", "Bearer " + u.token())
                .header("Accept", "text/event-stream")
                .header("Content-Type", "application/json")
                .header("X-Idem-Key", "poor-" + UUID.randomUUID())
                .POST(HttpRequest.BodyPublishers.ofString("{\"extraRequirement\":\"穷\"}")));

        String body = sse.text();
        assertThat(body).contains("event:error");
        assertThat(body).contains("CREDIT_INSUFFICIENT");
        // 没有写入本次生成的 HOLD/SETTLE（除压额那条 DRAIN 外无 SCRIPT 记账行）
        long scriptRows = ledgerOf(u.id()).stream()
                .filter(r -> "SCRIPT".equals(r.getBizType()) && !r.getBizNo().startsWith("DRAIN-")).count();
        assertThat(scriptRows).isZero();
        assertThat(creditService.balance(u.id())).isEqualTo(drainedBal);
    }

    @Test
    @DisplayName("断开按部分结算：读到首个 delta 即断连 → 落版本 + SETTLE(note=client_disconnected)，无 REFUND")
    void disconnectPartialSettle() throws Exception {
        User u = freshUser();
        long dramaId = firstDramaId(u.token());
        String key = "disc-" + UUID.randomUUID();

        HttpResponse<InputStream> raw = client.send(HttpRequest.newBuilder(
                        URI.create(base() + "/dramas/" + dramaId + "/scripts/generate"))
                .header("Authorization", "Bearer " + u.token())
                .header("Accept", "text/event-stream")
                .header("Content-Type", "application/json")
                .header("X-Idem-Key", key)
                .POST(HttpRequest.BodyPublishers.ofString("{\"extraRequirement\":\"断一半\"}"))
                .timeout(Duration.ofSeconds(120)).build(), HttpResponse.BodyHandlers.ofInputStream());

        // 读到若干 delta 后主动关闭连接（客户端断开）
        try (InputStream in = raw.body()) {
            byte[] buf = new byte[512];
            in.read(buf);   // 至少读到首帧
        } catch (IOException ignored) {
            // 关闭时的异常忽略
        }

        // 等后台线程走完「broken → 落版本 + SETTLE」
        AtomicLong settleSeen = new AtomicLong(0);
        String settleNote = null;
        for (int i = 0; i < 120 && settleSeen.get() == 0; i++) {
            Thread.sleep(100);
            List<CreditLedger> rows = ledgerOf(u.id());
            for (CreditLedger r : rows) {
                if ("SCRIPT".equals(r.getBizType()) && "SETTLE".equals(r.getKind())) {
                    settleSeen.incrementAndGet();
                    settleNote = r.getNote();
                }
            }
        }
        assertThat(settleSeen.get()).as("SETTLE after disconnect").isEqualTo(1);
        assertThat(settleNote).isEqualTo("client_disconnected");
        // 断开场景不应有 REFUND（那是「零产出失败」才全额退）
        long refunds = ledgerOf(u.id()).stream()
                .filter(r -> "SCRIPT".equals(r.getBizType()) && "REFUND".equals(r.getKind())).count();
        assertThat(refunds).isZero();
        // 落了一条版本（部分内容）
        assertThat(versionMapper.selectCount(Wrappers.<ScriptVersion>lambdaQuery()
                .eq(ScriptVersion::getDramaId, dramaId))).isPositive();
    }
}
