# MangaFlow · AI Comic-Drama Production & Short-Drama Ad Platform

[English](README.md) ｜ [简体中文](./README.zh-CN.md)

[![CI](https://github.com/Duanjianhuax/mangaflow/actions/workflows/ci.yml/badge.svg)](https://github.com/Duanjianhuax/mangaflow/actions/workflows/ci.yml)
![Java](https://img.shields.io/badge/Java-17-blue)
![Spring Boot](https://img.shields.io/badge/Spring_Boot-3.2.5-6DB33F)
![React](https://img.shields.io/badge/React-18-61DAFB)
![License](https://img.shields.io/badge/License-MIT-yellow)

**Live demo: <https://mf.t8g.duanjianhua666.xyz/>** · Login `admin` / `123456`

`spring-boot` · `react` · `typescript` · `sse` · `rag` · `mcp` · `ai-agent`

A full-stack demo for AIGC short-drama / comic-drama teams: an all-in-one platform for **AI-driven comic-drama production** and **multi-platform ad buying & monetization**.
Backend Spring Boot 3 + React 18, with a zero-dependency start mode — **runs with a single command without MySQL/Redis**.

![Ad dashboard](https://ghproxy.net/https://raw.githubusercontent.com/Duanjianhuax/mangaflow/main/docs/screenshots/01-dashboard.png)

| Script workbench (SSE streaming storyboard) | AI assistant (RAG with citations) |
| --- | --- |
| ![Workbench](https://ghproxy.net/https://raw.githubusercontent.com/Duanjianhuax/mangaflow/main/docs/screenshots/02-workbench.png) | ![AI assistant](https://ghproxy.net/https://raw.githubusercontent.com/Duanjianhuax/mangaflow/main/docs/screenshots/03-assistant.png) |

| Production task center (state machine) |
| --- |
| ![Task center](https://ghproxy.net/https://raw.githubusercontent.com/Duanjianhuax/mangaflow/main/docs/screenshots/04-tasks.png) |

## Tech stack

| Layer | Choices |
| --- | --- |
| Backend | Java 17, Spring Boot 3.2.5, Spring Security + JWT, MyBatis-Plus 3.5.7, MySQL 8 / H2, Redis / local cache, SpringDoc |
| Frontend | React 18, TypeScript, Vite 5, Ant Design 5, TanStack Query 5, Zustand, ECharts 5 |
| AI | LlmClient gateway (mock / OpenAI-compatible: Doubao·DeepSeek·GPT), SSE streaming, lightweight RAG (chunk → embed → cosine recall), MCP Server |
| Deploy | Docker Compose (MySQL + Redis + backend + Nginx frontend), health checks, traceId logging |

## Quick start

### Option 0: view the live site (fastest)

<https://mf.t8g.duanjianhua666.xyz/> — deployed version, log in with `admin / 123456`, no setup required.

### Option 1: local zero-dependency (recommended for local dev)

```bash
# 1. Backend (H2 in-memory DB, demo data on startup)
cd backend
JAVA_HOME=/Library/Java/JavaVirtualMachines/jdk-17.jdk/Contents/Home mvn spring-boot:run
# port 8081, Swagger: http://localhost:8081/swagger-ui.html

# 2. Frontend
cd frontend
npm install
npm run dev
# http://localhost:5173
```

Default accounts: `admin / 123456` (admin), `producer / 123456` (producer), `buyer / 123456` (ad buyer).

### Option 2: Docker one-liner (MySQL + Redis + relaymeter + Nginx)

```bash
docker compose up -d --build     # frontend http://localhost:8390 (backend is internal-only, /api proxied by frontend)
```

> Prerequisite: the `relaymeter` binary is not committed (12MB build artifact). Follow **`deploy/relaymeter/README.md`** to build & drop it into `deploy/relaymeter/`, and provide `data/relaymeter/bootstrap.yaml` (contains the upstream key). Otherwise the build fails at `COPY relaymeter`. Full steps in **`deploy/DEPLOY.md`**.

### Connect a real LLM

```bash
AI_PROVIDER=openai \
AI_BASE_URL=https://ark.cn-beijing.volces.com/api/v3 \
AI_MODEL=doubao-pro-32k \
AI_API_KEY=sk-xxx \
mvn spring-boot:run
```

> Defaults to `AI_PROVIDER=mock`: a built-in mock model streams the same storyboard JSON shape, so the whole flow works without any key.

## Feature map

> **Dual-chain generation (stated honestly)**: text (script / storyboard) goes through the gateway (`POST /v1/chat/completions`) and is a proven end-to-end path. Image generation is wired to a real upstream image provider (`AI_IMAGE_BASE_URL`) **directly, not through the gateway** — because the gateway currently only proxies chat completions and does not implement `/v1/images/generations`. Once the gateway ships that endpoint, the image chain switches over to it.
> Every generation attempt is recorded one-row-per-attempt in `gen_task_attempt` (INSERT-only, `finished_at` backfilled once), and failures are normalized into an 8-code dictionary (`GenErrorCode`) with an HTTP class / retryable flag / hint per code. `GET /api/tasks/{id}/attempts` and `GET /api/tasks/{id}/diagnosis` expose the timeline and the diagnosis to the frontend.
> **The image provider is independent of the text provider**: `AI_IMAGE_PROVIDER` empty means "inherit `AI_PROVIDER`"; explicitly `mock` is the honest "text real, image mock" mixed state. The decision is hard-coded, no silent fallback: `AI_IMAGE_PROVIDER=openai` with no `AI_IMAGE_BASE_URL` **fails fast at startup**. The UI "demo mode" banner reads `GET /api/v1/meta` (`textProvider/textModel/imageProvider`) instead of a build-time flag — otherwise wiring a real upstream without rebuilding the frontend would show a fake banner.
> With `AI_IMAGE_PROVIDER=mock` the image chain returns **local placeholder SVGs** (`/placeholders/{id}.svg`) — zero external dependency, still fully demonstrable. This is the fallback, not the target: the provider abstraction (`GenProvider`) is the only thing the business layer depends on.
> **`script_version.model` is the gateway alias** (e.g. `chat-text`), not the real upstream model name; the upstream model is mapped by the gateway (e.g. `claude-3-haiku`) and can be seen as `upstream_model` in the gateway's `admin/requests` / `admin/traces`.

| Module | Capability | Key techniques |
| --- | --- | --- |
| Ad dashboard | Spend / revenue / ROI / CPA / CTR trends, platform comparison | SQL aggregation pushdown, read-heavy 5-min cache |
| Comic-drama projects | Project CRUD, state machine, character asset library | Multi-tenant isolation, logical delete, character consistency (prompt + seed + reference image) |
| Script workbench | AI streams 8 storyboards, auto-saves versions, live storyboard table | SSE + dedicated thread pool + stop on client disconnect + per-minute rate limit |
| Production tasks | Batch task creation, state machine, retry/cancel on failure | Scheduled scan + CAS preemption + cache-based distributed lock |
| AI assistant | Knowledge-base RAG Q&A, answers with citation numbers | Chunk / embed / cosine recall / citation assembly |
| MCP Server | Exposes platform capabilities to Cursor / Claude Code | MCP protocol + tool-description engineering |

## Project layout

```
mangaflow/
├── backend/                  # Spring Boot 3
│   ├── src/main/java/com/mangaflow/
│   │   ├── ai/               # LlmClient gateway, prompt templates, RAG
│   │   ├── cache/            # cache abstraction: local / redis
│   │   ├── common/           # unified response, business exceptions, global handler
│   │   ├── config/           # security chain, CORS, pagination, thread pool, traceId
│   │   ├── controller/ service/ mapper/ entity/ dto/
│   │   └── security/         # JWT, login context
│   ├── src/main/resources/db/schema.sql
│   └── Dockerfile
├── frontend/                 # React 18 + TS
│   ├── src/api|components|pages|store|hooks
│   ├── nginx.conf            # the SSE buffering pitfall lives here
│   └── Dockerfile
├── mcp-server/               # Node MCP Server (for AI coding tools)
├── docs/screenshots/
├── docker-compose.yml
├── CLAUDE.md                 # AI coding project constitution
└── .cursor/rules/mangaflow.mdc
```

## Automated tests

Two layers, guarding "code contract" and "production availability" respectively:

| Layer | Location | How to run | Coverage |
| --- | --- | --- | --- |
| Integration tests | `backend/src/test/java/` | `cd backend && mvn test` | 15 cases: auth 4 / drama CRUD + state machine + validation 4 / character assets 1 / ad dashboard 1 / task center 1 / RAG 3 / SSE end-to-end 1 |
| Live regression | `scripts/smoke_test.py` | `BASE=https://your-domain/api/v1 python3 scripts/smoke_test.py` | 25 items: hits the real environment, validating nginx, MySQL and the LLM key together |

Three design trade-offs in the tests:

- **No external services**: `application-test.yml` uses an H2 in-memory DB + built-in `MockLlmClient`, so `mvn test` runs offline — no MySQL/Redis/API key needed;
- **SSE needs a real port**: MockMvc only reports "async started", not the real frame ordering, so `ScriptSseIntegrationTest` spins up a real Tomcat with `RANDOM_PORT` and runs the HTTP stream;
- **Production incidents become test cases**: `KbIndexRebuildTest` pins down a real incident — the RAG index lived in process memory and was lost on restart, while the init logic returned early when "data already exists in DB", skipping index rebuild, so the live AI assistant always answered "no relevant material in the knowledge base". The test empties the in-memory index (equivalent to a restart) → runs init again → asserts retrieval and citations recover.

## Verified key behaviors

- Login → JWT → protected endpoints return 401/200 correctly
- SSE generation: 150+ delta events stream in; after `done` it auto-saves as a new version (valid JSON, 8 storyboards)
- Client disconnect mid-stream: server stops consuming model tokens and produces no half-baked version
- Tasks: `PENDING → RUNNING → SUCCESS/FAILED`, 8% failure rate is retryable, cancel/retry both work
- Dashboard: 7/14/30-day aggregation correct; second query hits the cache
- RAG: 3-segment recall + citation numbers; when recall is empty it clearly says "no relevant info in the knowledge base"

For detailed design, see `CLAUDE.md` (project conventions & AI coding workflow) and source comments.

## License

MIT © Duanjianhuax
