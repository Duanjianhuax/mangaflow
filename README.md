# MangaFlow · AI 漫剧生产与短剧投流一体化平台

**在线演示：<https://mf.t8g.duanjianhua666.xyz/>** 　·　 账号 `admin` / 密码 `123456`

`spring-boot` · `react` · `typescript` · `sse` · `rag` · `mcp` · `ai-agent`

🔗 **在线演示**：<https://mf.t8g.duanjianhua666.xyz> ｜ 账号 `admin / 123456`

面向 AIGC 短剧/漫剧团队的全栈演示项目：**AI 漫剧工业化制作 + 短剧全平台投流变现**一体化平台。
后端 Spring Boot 3 + React 18，自带零依赖启动模式，**不装 MySQL/Redis 也能一条命令跑起来**。

![投流看板](docs/screenshots/01-dashboard.png)

| 剧本工作台（SSE 流式分镜） | AI 运营助手（RAG 带引用） |
| --- | --- |
| ![工作台](docs/screenshots/02-workbench.png) | ![AI 助手](docs/screenshots/03-assistant.png) |

| 生产任务中心（状态机） |
| --- |
| ![任务中心](docs/screenshots/04-tasks.png) |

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

### 方式二：Docker 一键起（MySQL + Redis + Nginx）

```bash
docker compose up -d --build     # 前端 http://localhost:8088 ，后端 http://localhost:8081
```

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

## 已实测通过的关键行为

- 登录 → JWT → 受保护接口 401/200 正确
- SSE 生成：150+ 个 delta 事件流式到达，`done` 后自动落库为新版本（JSON 合法、8 分镜）
- 客户端中途断开：服务端停止消耗模型 token，且不产生半截版本
- 任务：`PENDING → RUNNING → SUCCESS/FAILED`，8% 失败率可重试，取消/重试均生效
- 看板：7/14/30 天聚合正确，缓存命中后第二次查询走缓存
- RAG：3 段召回 + 引用编号，召回为空时明确说"知识库没有相关信息"

详细设计说明见 `CLAUDE.md`（项目约定与 AI Coding 工作流）与源码注释。
