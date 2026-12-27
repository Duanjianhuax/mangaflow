# CLAUDE.md — MangaFlow 项目约定（AI Coding 工作流的核心资产）

> 这份文件是给 AI 编码工具（Claude Code / Cursor / Codex）读的「项目宪法」。
> 核心思路：**给 AI 明确约束 + 可执行的验收标准 + 人工 review 清单**，而不是一句「帮我写个接口」。
> AI 写得快，但它不知道你的业务红线；红线先写成机器可读的规则，人只需要做判断题。

## 1. 项目坐标

- 业务定位：AI 漫剧工业化制作 + 短剧全平台投流变现的一体化平台。
- 后端：Java 17 / Spring Boot 3.2 / MyBatis-Plus / MySQL / Redis，H2 用于本地零依赖启动。
- 前端：React 18 / TypeScript / Vite / Ant Design 5 / TanStack Query / Zustand / ECharts。
- 分层：`controller → service → mapper`，禁止 controller 里写业务、禁止 service 直接拼 SQL 字符串。

## 2. 硬性约束（AI 生成代码必须满足，reviewer 逐条核对）

1. **多租户隔离**：任何涉及 `drama` 及其子资源的查询，必须先经 `DramaService.require(id)` 做 workspace 校验。禁止 `selectById` 直接返回给前端。
2. **统一响应**：controller 只返回 `ApiResponse<T>`，异常一律抛 `BizException`，由 `GlobalExceptionHandler` 兜底。禁止 `try/catch` 后返回 `null`。
3. **DTO 不可变**：出入参用 `record`，禁止把 entity 直接暴露为出参（防字段泄漏与耦合）。
4. **异步边界**：`UserContext` 是 ThreadLocal，进入线程池前必须取出快照；线程池用 `aiExecutor`，禁止 `new Thread()`。
5. **缓存一致性**：写操作后必须 evict 对应 key（`ad:dashboard:*`），禁止只写不删。
6. **SQL**：单表用 MyBatis-Plus，聚合/多表用 `@Select` 注解 SQL；禁止 `SELECT *`，必须显式列名。
7. **分页**：统一 `Page<T>`，`size` 上限由 `PaginationInnerInterceptor.maxLimit=200` 兜底。
8. **敏感信息**：API Key、JWT secret 一律走环境变量，代码里禁止硬编码；日志禁止打印 token / 密码。
9. **错误信息**：对外的 message 可读，不要把堆栈/SQL 抛给前端；详情只进日志。
10. **时间字段**：统一 `LocalDateTime` + 全局 `yyyy-MM-dd HH:mm:ss` 序列化，禁止各自 `SimpleDateFormat`。

## 3. 允许 AI 自由发挥的边界

- 可以：补单测、抽工具类、写 Swagger 注释、优化日志、重命名局部变量、生成 mock 数据。
- 不可以：改表结构、改接口路径/出入参、动 Security 配置、换中间件、引新依赖 —— 这些必须人工确认后由人改。

## 4. 提交前自检（AI 产出代码的验收闸门）

```bash
# 后端：编译 + 单测
cd backend && mvn -q -B test
# 前端：类型检查 + 构建
cd frontend && npm run build
# 关键链路 Smoke（起服务后）
curl -s -X POST localhost:8081/api/v1/auth/login -H 'Content-Type: application/json' \
  -d '{"username":"admin","password":"123456"}' | grep -q '"code":0'
```

四项全绿才算「AI 交付完成」，否则把失败输出贴回给 AI 让它自己修，不允许人肉兜底改。

## 5. 人工 review 清单（每次 PR 必过）

- [ ] 有没有把「示例数据/硬编码 ID」留在业务分支里？
- [ ] 异常路径有没有覆盖（超时、下游 5xx、空列表）？
- [ ] 新增查询走没走租户校验？
- [ ] 日志里有没有 traceId（`MDC`）能串起来？
- [ ] 复杂度：单个方法是否超过 60 行、参数是否超过 4 个？超了就拆。
- [ ] AI 有没有偷偷改我上面「不可以动」的 5 类文件？（`git diff --stat` 先看范围）

## 6. 提示词模板（团队共用，避免每次从零描述）

```
背景：MangaFlow，Spring Boot 3 + MyBatis-Plus，分层 controller/service/mapper。
任务：<一句话说清要加什么能力>
约束：遵守 CLAUDE.md 第 2 节全部条目；不要改表结构和接口签名。
产出：只给需要改动的文件完整内容 + 变更理由（3 行内）。
验收：给出可执行的 curl 或单测，证明新逻辑生效。
```
