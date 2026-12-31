# MangaFlow · AI 漫剧生产与短剧投流一体化平台

**简体中文** ｜ [English](./README.md)

[![CI](https://github.com/Duanjianhuax/mangaflow/actions/workflows/ci.yml/badge.svg)](https://github.com/Duanjianhuax/mangaflow/actions/workflows/ci.yml)
![Java](https://img.shields.io/badge/Java-17-blue)
![Spring Boot](https://img.shields.io/badge/Spring_Boot-3.2.5-6DB33F)
![React](https://img.shields.io/badge/React-18-61DAFB)
![License](https://img.shields.io/badge/License-MIT-yellow)

**在线演示：<https://mf.t8g.duanjianhua666.xyz/>** 　·　 账号 `admin` / 密码 `123456`

`spring-boot` · `react` · `typescript` · `sse` · `rag` · `mcp` · `ai-agent`

面向 AIGC 短剧/漫剧团队的全栈演示项目：**AI 漫剧工业化制作 + 短剧全平台投流变现**一体化平台。
后端 Spring Boot 3 + React 18，自带零依赖启动模式，**不装 MySQL/Redis 也能一条命令跑起来**。

![投流看板](https://ghproxy.net/https://raw.githubusercontent.com/Duanjianhuax/mangaflow/main/docs/screenshots/01-dashboard.png)

| 剧本工作台（SSE 流式分镜） | AI 运营助手（RAG 带引用） |
| --- | --- |
| ![工作台](https://ghproxy.net/https://raw.githubusercontent.com/Duanjianhuax/mangaflow/main/docs/screenshots/02-workbench.png) | ![AI 助手](https://ghproxy.net/https://raw.githubusercontent.com/Duanjianhuax/mangaflow/main/docs/screenshots/03-assistant.png) |

| 生产任务中心（状态机） |
| --- |
| ![任务中心](https://ghproxy.net/https://raw.githubusercontent.com/Duanjianhuax/mangaflow/main/docs/screenshots/04-tasks.png) |

## 技术栈

| 层 | 选型 |
| --- | --- |
| 后端 | Java 17、Spring Boot 3.2.5、Spring Security + JWT、MyBatis-Plus 3.5.7、MySQL 8 / H2、Redis / 本地缓存、SpringDoc |
| 前端 | React 18、TypeScript、Vite 5、Ant Design 5、TanStack Query 5、Zustand、ECharts 5 |
| AI | LlmClient 网关（mock / OpenAI 兼容：豆包·DeepSeek·GPT）、SSE 流式、轻量 RAG（切分→向量→余弦召回）、MCP Server |
| 部署 | Docker Compose（MySQL + Redis + 后端 + Nginx 前端）、健康检查、traceId 日志 |

## 快速开始

### 方式零：直接看线上版（最快）

<https://mf.t8g.duanjianhua666.xyz/> — 已部署版本，`admin / 123456` 登录，无需任何环境。

### 方式一：本地零依赖（推荐用来本地调试）

```bash
# 1. 后端（H2 内存库，启动即有演示数据）
cd backend
JAVA_HOME=/Library/Java/JavaVirtualMachines/jdk-17.jdk/Contents/Home mvn spring-boot:run
# 端口 8081，Swagger: http://localhost:8081/swagger-ui.html

# 2. 前端
cd frontend
npm install
npm run dev
# http://localhost:5173
```

默认账号：`admin / 123456`（管理员）、`producer / 123456`（制作人）、`buyer / 123456`（投手）。

### 方式二：Docker 一键起（MySQL + Redis + relaymeter + Nginx）

```bash
docker compose up -d --build     # 前端 http://localhost:8390（后端仅内网，由前端反代 /api）
```

> 前置：`relaymeter` 服务的二进制不入库（12MB 编译产物），需先按 **`deploy/relaymeter/README.md`** 把 `relaymeter` 二进制放到 `deploy/relaymeter/`，并自备 `data/relaymeter/bootstrap.yaml`（含上游 key），否则构建会在 `COPY relaymeter` 失败。完整上线步骤见 **`deploy/DEPLOY.md`**。

### 接入真实大模型

```bash
AI_PROVIDER=openai \
AI_BASE_URL=https://ark.cn-beijing.volces.com/api/v3 \
AI_MODEL=doubao-pro-32k \
AI_API_KEY=sk-xxx \
mvn spring-boot:run
```

> 默认 `AI_PROVIDER=mock`：内置模拟模型按同样的分镜 JSON 结构流式输出，没 Key 也能完整演示链路。

## 功能地图

> **生成链路是双链（如实说明）**：文本（剧本 / 分镜）统一经网关 `POST /v1/chat/completions`，已是打通验证过的链路。
> 图像生成直连真实上游图像 provider（`AI_IMAGE_BASE_URL`），**不经网关**——网关当前只代理 chat completions，未实现 `/v1/images/generations`，因此图像生成直连上游 provider；文本链路统一经网关，待网关补齐图像端点后切换。
> 每次生成尝试都落 `gen_task_attempt`（一次尝试一行，只 INSERT，`finished_at` 允许回填一次），失败统一归到 8 个错误码 `GenErrorCode`（每码带 HTTP 归类 / 是否可重试 / 用户提示），`GET /api/tasks/{id}/attempts` 与 `GET /api/tasks/{id}/diagnosis` 把时间线和诊断暴露给前端。
> **图像 provider 独立于文本**：`AI_IMAGE_PROVIDER` 为空则沿用 `AI_PROVIDER`；显式设 `mock` 才是「文本真、图像 mock」的混合态。判定写死、不静默回落：`AI_IMAGE_PROVIDER=openai` 却没配 `AI_IMAGE_BASE_URL` 会在**启动时 fail-fast**。前端顶部的「演示模式」横幅读后端 `GET /api/v1/meta`（返回 `textProvider/textModel/imageProvider`）来决定显隐，不再用构建期开关——否则接了真上游却忘重建前端会挂一条假横幅。
> 默认 `AI_IMAGE_PROVIDER=mock` 时，图像链返回**本地占位图**（`/placeholders/{id}.svg`）——**零外部依赖、仍可完整演示**。这只是兜底，不是目标：业务层只依赖 `GenProvider` 抽象。
> **`script_version.model` 是网关别名**（如 `chat-text`），不是真实上游模型名；真实上游模型由网关映射（如 `claude-3-haiku`），可在网关的 `admin/requests`、`admin/traces` 里看到对应的 `upstream_model`。

| 模块 | 能力 | 关键技术点 |
| --- | --- | --- |
| 投流看板 | 消耗/回收/ROI/CPA/CTR 趋势、平台对比 | SQL 聚合下推、读多写少缓存 5 分钟 |
| 漫剧项目 | 项目 CRUD、状态机、角色资产库 | 多租户隔离、逻辑删除、角色一致性（prompt+seed+参考图） |
| 剧本工作台 | AI 流式生成 8 分镜、自动落库版本、分镜表实时渲染 | SSE + 独立线程池 + 客户端断开即停 + 每分钟限流 |
| 生产任务 | 批量建任务、状态机、失败重试/取消 | 定时扫描 + CAS 抢占 + 缓存分布式锁 |
| AI 运营助手 | 知识库 RAG 问答，回答带引用编号 | 切分/向量化/余弦召回/引用拼装 |
| MCP Server | 把平台能力暴露给 Cursor / Claude Code | MCP 协议 + 工具描述工程 |

## 目录结构

```
mangaflow/
├── backend/                  # Spring Boot 3
│   ├── src/main/java/com/mangaflow/
│   │   ├── ai/               # LlmClient 网关、Prompt 模板、RAG
│   │   ├── cache/            # 缓存抽象：local / redis 双实现
│   │   ├── common/           # 统一响应、业务异常、全局异常处理
│   │   ├── config/           # 安全链、跨域、分页、线程池、traceId
│   │   ├── controller/ service/ mapper/ entity/ dto/
│   │   └── security/         # JWT、登录上下文
│   ├── src/main/resources/db/schema.sql
│   └── Dockerfile
├── frontend/                 # React 18 + TS
│   ├── src/api|components|pages|store|hooks
│   ├── nginx.conf            # SSE 关闭缓冲的坑就写在这里
│   └── Dockerfile
├── mcp-server/               # Node MCP Server（给 AI 编码工具用）
├── docs/screenshots/
├── docker-compose.yml
├── CLAUDE.md                 # AI Coding 项目宪法
└── .cursor/rules/mangaflow.mdc
```

## 自动化测试

两层测试，分别守住「代码契约」和「线上可用」：

| 层 | 位置 | 怎么跑 | 覆盖 |
| --- | --- | --- | --- |
| 接口集成测试 | `backend/src/test/java/` | `cd backend && mvn test` | 15 个用例：认证 4 / 漫剧 CRUD + 状态机 + 入参校验 4 / 角色资产 1 / 投流看板 1 / 任务中心 1 / RAG 3 / SSE 端到端 1 |
| 线上回归 | `scripts/smoke_test.py` | `BASE=https://你的域名/api/v1 python3 scripts/smoke_test.py` | 25 项：打真实环境，连 nginx、MySQL、大模型 Key 一起验 |

测试设计上的三个取舍：

- **不依赖外部服务**：`application-test.yml` 用 H2 内存库 + 内置 `MockLlmClient`，`mvn test` 离线可跑，不需要 MySQL/Redis/API Key；
- **SSE 必须用真实端口**：MockMvc 只能拿到「异步已启动」，拿不到真实分帧顺序，所以 `ScriptSseIntegrationTest` 用 `RANDOM_PORT` 起真 Tomcat 跑 HTTP 流；
- **线上事故写成用例**：`KbIndexRebuildTest` 固化了一次真实事故——RAG 索引在进程内存、重启即丢，而初始化逻辑在「库中已有数据」时直接 return 跳过建索引，导致线上 AI 助手永远回答「知识库里没有相关材料」。用例做法是清空内存索引（等价重启）→ 再跑一次初始化 → 断言检索与引用恢复。

## 已实测通过的关键行为

- 登录 → JWT → 受保护接口 401/200 正确
- SSE 生成：150+ 个 delta 事件流式到达，`done` 后自动落库为新版本（JSON 合法、8 分镜）
- 客户端中途断开：服务端停止消耗模型 token，且不产生半截版本
- 任务：`PENDING → RUNNING → SUCCESS/FAILED`，8% 失败率可重试，取消/重试均生效
- 看板：7/14/30 天聚合正确，缓存命中后第二次查询走缓存
- RAG：3 段召回 + 引用编号，召回为空时明确说"知识库没有相关信息"

详细设计说明见 `CLAUDE.md`（项目约定与 AI Coding 工作流）与源码注释。

## License

MIT © Duanjianhuax
