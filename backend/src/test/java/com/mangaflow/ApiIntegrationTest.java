package com.mangaflow;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 接口级集成测试（MockMvc）：覆盖认证、漫剧 CRUD、状态机、角色资产、投流看板、任务中心、知识库 RAG。
 *
 * 与 scripts/smoke_test.py 的分工：
 *   - 本文件随 `mvn test` 跑，是 CI 门禁，保证「提交不破坏接口契约」；
 *   - smoke_test.py 打真实部署环境，验证「线上那一份是否真的可用」（网络、nginx、数据库、Key 都在链路里）。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ApiIntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper om;

    private JsonNode call(MvcResult result) throws Exception {
        return om.readTree(result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
    }

    private String login(String username, String password) throws Exception {
        JsonNode body = call(mvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(java.util.Map.of("username", username, "password", password))))
                .andReturn());
        assertThat(body.path("code").asInt()).isZero();
        return body.path("data").path("token").asText();
    }

    // ---------------- 认证 ----------------

    @Test
    @DisplayName("登录成功：返回 token 与用户信息")
    void loginSuccess() throws Exception {
        JsonNode body = call(mvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(java.util.Map.of("username", "admin", "password", "123456"))))
                .andReturn());
        assertThat(body.path("code").asInt()).isZero();
        assertThat(body.path("data").path("token").asText()).hasSizeGreaterThan(20);
        assertThat(body.path("data").path("user").path("username").asText()).isEqualTo("admin");
        assertThat(body.path("data").path("user").path("role").asText()).isEqualTo("ADMIN");
    }

    @Test
    @DisplayName("密码错误：业务码 401，且不暴露账号是否存在")
    void loginWrongPassword() throws Exception {
        JsonNode body = call(mvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(java.util.Map.of("username", "admin", "password", "wrong"))))
                .andReturn());
        assertThat(body.path("code").asInt()).isEqualTo(401);
        assertThat(body.path("message").asText()).isEqualTo("用户名或密码错误");
    }

    @Test
    @DisplayName("未带 token 访问受保护接口：HTTP 401")
    void unauthorizedWithoutToken() throws Exception {
        MvcResult result = mvc.perform(get("/api/v1/auth/me")).andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(401);
        assertThat(call(result).path("code").asInt()).isEqualTo(401);
    }

    @Test
    @DisplayName("携带 token 读取当前用户")
    void meWithToken() throws Exception {
        JsonNode body = call(mvc.perform(get("/api/v1/auth/me")
                .header("Authorization", "Bearer " + login("admin", "123456"))).andReturn());
        assertThat(body.path("data").path("username").asText()).isEqualTo("admin");
    }

    // ---------------- 漫剧 ----------------

    @Test
    @DisplayName("演示数据已灌入：列表非空且带封面/状态")
    void dramaList() throws Exception {
        JsonNode body = call(mvc.perform(get("/api/v1/dramas")
                .header("Authorization", "Bearer " + login("admin", "123456"))).andReturn());
        assertThat(body.path("code").asInt()).isZero();
        assertThat(body.path("data").path("total").asLong()).isGreaterThanOrEqualTo(3);
        JsonNode first = body.path("data").path("records").get(0);
        assertThat(first.path("title").asText()).isNotBlank();
        assertThat(first.path("status").asText()).isNotBlank();
    }

    @Test
    @DisplayName("关键词搜索可用（不报错即可，命中规则由 SQL 决定）")
    void dramaSearch() throws Exception {
        JsonNode body = call(mvc.perform(get("/api/v1/dramas").param("keyword", "重生")
                .header("Authorization", "Bearer " + login("admin", "123456"))).andReturn());
        assertThat(body.path("code").asInt()).isZero();
    }

    @Test
    @DisplayName("新建 → 状态流转 → 非法状态 → 详情 → 逻辑删除")
    void dramaCrudAndStatusMachine() throws Exception {
        String token = login("admin", "123456");

        JsonNode created = call(mvc.perform(post("/api/v1/dramas")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(java.util.Map.of(
                        "title", "JUnit 验证剧", "genre", "都市", "style", "国漫赛璐璐",
                        "synopsis", "用于自动化测试的临时项目"))))
                .andReturn());
        long id = created.path("data").path("id").asLong();
        assertThat(id).isPositive();

        // 合法流转
        JsonNode patched = call(mvc.perform(patch("/api/v1/dramas/{id}/status", id)
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(java.util.Map.of("status", "PRODUCING"))))
                .andReturn());
        assertThat(patched.path("code").asInt()).isZero();

        // 非法状态被状态机拦截
        JsonNode illegal = call(mvc.perform(patch("/api/v1/dramas/{id}/status", id)
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(java.util.Map.of("status", "NOT_A_STATUS"))))
                .andReturn());
        assertThat(illegal.path("code").asInt()).isNotZero();

        JsonNode detail = call(mvc.perform(get("/api/v1/dramas/{id}", id)
                .header("Authorization", "Bearer " + token)).andReturn());
        assertThat(detail.path("data").path("status").asText()).isEqualTo("PRODUCING");

        // 入参校验（空标题）
        JsonNode invalid = call(mvc.perform(post("/api/v1/dramas")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(java.util.Map.of("title", "  "))))
                .andReturn());
        assertThat(invalid.path("code").asInt()).isEqualTo(400);

        // 逻辑删除后不可读
        JsonNode deleted = call(mvc.perform(delete("/api/v1/dramas/{id}", id)
                .header("Authorization", "Bearer " + token)).andReturn());
        assertThat(deleted.path("code").asInt()).isZero();
        JsonNode afterDelete = call(mvc.perform(get("/api/v1/dramas/{id}", id)
                .header("Authorization", "Bearer " + token)).andReturn());
        assertThat(afterDelete.path("code").asInt()).isEqualTo(404);
    }

    // ---------------- 角色资产 ----------------

    @Test
    @DisplayName("角色资产：种子角色可读，新增带 seed 的角色成功")
    void characterAssets() throws Exception {
        String token = login("admin", "123456");
        JsonNode list = call(mvc.perform(get("/api/v1/dramas/1/characters")
                .header("Authorization", "Bearer " + token)).andReturn());
        assertThat(list.path("data").size()).isGreaterThan(0);

        JsonNode added = call(mvc.perform(post("/api/v1/dramas/1/characters")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(java.util.Map.of(
                        "name", "测试角色", "description", "JUnit 新增", "prompt", "[国漫] 测试角色立绘", "seed", 12345))))
                .andReturn());
        assertThat(added.path("code").asInt()).isZero();
        assertThat(added.path("data").path("seed").asInt()).isEqualTo(12345);
    }

    // ---------------- 投流看板 ----------------

    @Test
    @DisplayName("投流看板：KPI、趋势、平台对比三段都有数据")
    void dashboard() throws Exception {
        String token = login("admin", "123456");
        JsonNode body = call(mvc.perform(get("/api/v1/ad/dashboard").param("days", "7")
                .header("Authorization", "Bearer " + token)).andReturn());
        assertThat(body.path("code").asInt()).isZero();
        JsonNode data = body.path("data");
        assertThat(data.path("kpi").path("spend").asDouble()).isGreaterThan(0);
        // 近 N 天按天聚合：至少 N-1 个点（首日可能无投放数据）
        assertThat(data.path("trend").size()).isBetween(6, 7);
        assertThat(data.path("platforms").size()).isEqualTo(4);
    }

    // ---------------- 任务中心 ----------------

    @Test
    @DisplayName("任务中心：创建任务后进入待执行/执行中，并能分页查询")
    void tasks() throws Exception {
        String token = login("admin", "123456");
        JsonNode created = call(mvc.perform(post("/api/v1/tasks")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(java.util.Map.of(
                        "dramaId", 1, "type", "IMAGE", "prompt", "JUnit 第1镜 雨夜霓虹特写", "count", 1))))
                .andReturn());
        assertThat(created.path("code").asInt()).isZero();
        assertThat(created.path("data").size()).isGreaterThanOrEqualTo(1);
        String status = created.path("data").get(0).path("status").asText();
        assertThat(status).isIn("PENDING", "RUNNING", "SUCCESS", "FAILED");

        JsonNode page = call(mvc.perform(get("/api/v1/tasks").param("page", "1").param("size", "5")
                .header("Authorization", "Bearer " + token)).andReturn());
        assertThat(page.path("data").path("total").asLong()).isGreaterThan(0);
    }

    // ---------------- 知识库 / RAG ----------------

    @Test
    @DisplayName("RAG：文档、语义检索命中、问答带引用编号")
    void ragSearchAndChat() throws Exception {
        String token = login("admin", "123456");

        JsonNode docs = call(mvc.perform(get("/api/v1/kb/docs")
                .header("Authorization", "Bearer " + token)).andReturn());
        assertThat(docs.path("data").size()).isGreaterThanOrEqualTo(3);

        JsonNode search = call(mvc.perform(get("/api/v1/kb/search").param("q", "抖音 起量").param("topK", "3")
                .header("Authorization", "Bearer " + token)).andReturn());
        JsonNode hits = search.path("data");
        assertThat(hits.size()).isGreaterThan(0);
        assertThat(hits.get(0).path("score").asDouble()).isGreaterThan(0);
        assertThat(hits.get(0).path("snippet").asText()).isNotBlank();

        JsonNode chat = call(mvc.perform(post("/api/v1/kb/chat")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(java.util.Map.of("question", "抖音投放怎么起量？"))))
                .andReturn());
        JsonNode data = chat.path("data");
        assertThat(data.path("references").size()).isGreaterThan(0);
        assertThat(data.path("answer").asText()).contains("[资料");
        assertThat(data.path("model").asText()).isEqualTo("mock-llm");
    }

    @Test
    @DisplayName("RAG：入库新文档后立即可检索（切分 + 向量化 + 入索引）")
    void ragIngest() throws Exception {
        String token = login("admin", "123456");
        String fact = "JUnit 专用语料：每千次播放的素材迭代优先级为 钩子 > 节奏 > 画质。";

        JsonNode ingest = call(mvc.perform(post("/api/v1/kb/docs")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(java.util.Map.of(
                        "title", "JUnit 投放笔记", "content", fact, "source", "测试"))))
                .andReturn());
        assertThat(ingest.path("code").asInt()).isZero();
        assertThat(ingest.path("data").asInt()).isGreaterThanOrEqualTo(1);

        JsonNode search = call(mvc.perform(get("/api/v1/kb/search").param("q", "素材迭代优先级")
                .header("Authorization", "Bearer " + token)).andReturn());
        List<String> titles = new ArrayList<>();
        search.path("data").forEach(n -> titles.add(n.path("title").asText()));
        assertThat(titles).contains("JUnit 投放笔记");
    }
}
