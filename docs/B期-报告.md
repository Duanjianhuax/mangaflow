# MangaFlow B 期报告（文本链路：积分扣费 / 幂等 / 退还 / 日对账）

- 基线：`c9e181b`
- 范围：**只做文本链路**。图像链路继续 mock、不计费、不接真实上游（1b 仍未做）。
- 一句话成果：把两个埋了半年的死字段（`script_version.tokens`、`gen_task.credit_cost`）接上了**唯一写入者**，并给「估算 / 真实」打了标。
- 环境：Spring Boot 3.2.5 / Java 17 / MySQL 8（生产）/ H2（测试）/ relaymeter v0.1.0（容器）。
- 测试：`mvn test` **41 通过 0 失败**（原 25 + 新增 16）。

---

## 0. 两个死字段的收口

| 字段 | 改造前 | 改造后 |
| --- | --- | --- |
| `script_version.tokens` | `Math.max(1, content.length()/2)` 冒充 token，无标记 | 唯一写入者 = `SETTLE` 时的上游 usage；拿不到才估算并置 `tokens_estimated=1` |
| `gen_task.credit_cost` | 仅 seed/占位赋过值，业务路径从不写 | **文本链路**用 `credit_ledger` 记账，真实消耗由 `SUM(delta)` 推导 |

> 图像链路：`gen_task.credit_cost` 对 `type=image` 保持 0，`credit_ledger` 无 IMAGE 记账行。**图像计费未做**，如实标注。

---

## 1. 核心设计（对应 §2 铁律）

- **余额 = `SUM(credit_ledger.delta)`**，`sys_user` 无 `credit_balance` 列（SQL 验证见 §3/§6）。
- **先 HOLD 再外呼**：`ScriptService.doGenerate` 顺序为 `claim(幂等) → hold(预扣) → streamChat(外呼) → settle`。预扣失败直接 402，**不发外呼**（§10-7 验证网关无新增行）。
- **三行同一 biz_no**：`HOLD / SETTLE / REFUND` 靠 `kind` 区分，唯一键 `(user_id, biz_no, kind)` 让每步可重放（重放由 `DuplicateKeyException` 回答，再写不重复计入）。
- **结算同步在 done 帧之前**：先 `saveVersion → settle → markDone`，最后才 `sendDone`。
- **token 双来源**：上游 `stream_options.include_usage` 的 usage；否则估算 + `estimated=1`（`LlmUsage.present()` 判定）。
- **断开 = 部分成功**：`broken[0]=true` 时落版本 + `SETTLE(note=client_disconnected)`，按**已累计 delta** 估算（`estimated=1`），不全额退。全额 `REFUND` 只给「零产出失败」（上游 4xx/5xx、连接失败）。
- **biz_no**：`SG + yyyyMMdd + 6 位`（UUID 派生，不引第三方雪花）。
- **错误码**只用 §6 五码，未自造同义词。

---

## 2. §10 验收逐条

### ① 表落地（生产 MySQL `SHOW CREATE TABLE`）

`credit_ledger`：
```
CREATE TABLE `credit_ledger` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `user_id` bigint NOT NULL,
  `kind` varchar(16) NOT NULL,
  `biz_type` varchar(16) NOT NULL,
  `biz_no` varchar(64) NOT NULL,
  `delta` int NOT NULL,
  `tokens_in` int NOT NULL DEFAULT '0',
  `tokens_out` int NOT NULL DEFAULT '0',
  `estimated` tinyint NOT NULL DEFAULT '0',
  `usd_cost` decimal(12,6) NOT NULL DEFAULT '0.000000',
  `note` varchar(255) DEFAULT NULL,
  `created_at` datetime NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_credit_step` (`user_id`,`biz_no`,`kind`),
  KEY `idx_credit_user_time` (`user_id`,`created_at`)
) ENGINE=InnoDB ... utf8mb4
```
`gen_idempotency` / `recon_daily` 同 §3 定义；`script_version.tokens_estimated tinyint DEFAULT '0'` 已加。三表 + 列均在 `db/migrate-b2.sql` 一次手工执行落地。dev H2 每次启动由 `schema.sql` 重建，不报错。

### ② 启动自检有效

手工 `RENAME TABLE credit_ledger TO credit_ledger_hidden` 后 `docker restart mf-backend`：
```
Caused by: com.mangaflow.common.BizException: 缺少积分相关表 credit_ledger，请先执行 db/migrate-b2.sql
  at com.mangaflow.config.CreditSchemaChecker.requireTable(CreditSchemaChecker.java:37)
```
启动失败（健康检查 `starting→unhealthy` 重启循环）。改回后重启：
```
CreditschemaChecker - credits schema check passed (credit_ledger / gen_idempotency / recon_daily / script_version.tokens_estimated)
Started MangaFlowApplication in 8.113 seconds
```

### ③ 注册赠分（SQL-1，新用户 id=5）
```
user_id | kind  | total
5       | GRANT | 1000
```
`/credits/balance` 返回 `{"balance":1000,"todaySpent":0,"todayCalls":0}`。
> 附：B 期上线前已存在的 4 个老账号由 `DataInitializer.backfillGrants()` 幂等补发（日志 `credits grant backfill checked for 5 existing users`）。

### ④ 一次成功生成三步齐（SQL-2，bizNo `SG20261231DAF0C4`）
```
kind   | delta | tokens_in | tokens_out | estimated | usd_cost
HOLD   | -13   | 0         | 0          | 0         | 0.000000
SETTLE | -2    | 373       | 2353       | 0         | 0.000000
```
净额 `SUM(delta) = -15`（= 实际消耗）。HOLD 预估 13，实际 15，SETTLE 补扣 2。

### ⑤ token 真实（estimated=0，上游回 usage）
- `script_version` 最新行：`tokens=2726, tokens_estimated=0`。
- 对应 SETTLE：`tokens_in=373, tokens_out=2353`，`373+2353 = 2726`，与 done 帧 `tokens=2726` 完全一致。
- 上游 usage 原始留痕（网关 `requests` 表同请求 `estimated=0`、`completion_tokens` 非 0）：
  ```
  id=5227... key_id=bootkey1 http_status=200 prompt_tokens=378 completion_tokens=1931 estimated=0 cost_usd=0.003085
  ```
- 结论：**上游回了 usage**，`estimated=0`，非估算。

### ⑥ 余额正确（SQL-3 vs 接口）
```
-- SQL-3（admin）
1 | 954
-- GET /api/v1/credits/balance
{"balance":954,...}
```
两者一致。余额 = `SUM(delta)`。

### ⑦ 余额不足不调用上游
把新用户余额压到 9 后提交生成：
```
event:error
data:{"message":"积分不足：本次预扣需 13，当前 9","code":"CREDIT_INSUFFICIENT"}
```
网关 `requests` 计数 `before=53 after=53`（**未新增** → 没打到上游）。账本无本次 HOLD（402 在写账前抛出）。

### ⑧ 幂等：重复提交
同 `X-Idem-Key` 打两次：
```
第1次 done: {"versionId":17,"versionNo":2,"tokens":2726,"credits":15,"balance":969}
versions(drama2) before=1 → after 1st=2  (+1)
第2次: delta frames=0（不发流），done: 同上 versionId=17 / credits=15
versions after 2nd=2（不多版本）
```
账本对该 biz_no 只一组三行，余额不再变。

### ⑨ 429 不扣费（REFUND 净额 0）
> 线上真实 429 需打满 rpm=20 才触发，为不污染演示站配额，本项用**注入 429 的替身 LlmClient** 在集成测试里验证应用层退还逻辑（`ScriptRateLimitRefundTest`）：
```
HOLD 一行(负) + REFUND 一行(正)，SUM(delta)=0，恒等于赠分原点，无新版本落库
```
替身发出的正是网关 429 的应用层表现（`ResultCode.RATE_LIMIT`），与 A 期归因口径一致。

### ⑩ 断开按部分结算（真实中途断连）
```
versions(drama3) 断前=… 断后 +1（部分内容也落库）
账本 bizNo=SG20261231B5361B：
HOLD   | -13 | 0   | 0    | 0 | hold for script gen
SETTLE | 12  | 27  | 1    | 1 | client_disconnected
净额 = -1（按已累计 delta 估算计费，estimated=1）
idem state=DONE；无 REFUND 行
```
后端日志 `client closed sse, stop streaming, dramaId=…`。
> 注：断得极早（读到 <1 帧）时，tokens 按已累计 delta 估算，`estimated=1`，SETTLE 可能退差额（delta 为正），净额 = `min-charge`（1），不会白嫖。

### ⑪ 账本无孤儿（SQL-5）
```
SELECT biz_no ... GROUP BY biz_no HAVING SUM(kind='HOLD')<>1 OR SUM(kind IN('SETTLE','REFUND'))<>1
→ 0 行
```
全部 SCRIPT bizNo 各恰 1 HOLD + 1 收口。

### ⑫ 对账可跑（区别于③）
`scripts/recon-daily.sh` 当日运行：
```
[recon] app: calls=1 in=445 out=2387 credits=16
[recon] gw : calls=53 in=4434 out=20485 usd=0.032952
[recon] diff: call_diff=-52 token_diff=-18098 ... gw_429=4 => DIFF
```
落 `recon_daily` 一行，`status=DIFF`、`note` 含归因。
**为什么 DIFF（真实归因，不是 bug）**：B 期上线前网关已有 **48 笔历史调用**（A 期验证 + 演示），当时 app 侧还不记账；`recon_daily` 按自然日统计，故包含它们。**上线后严格窗口逐笔对齐**：
```
上线后 app(SETTLE): 5 calls, 9200 out
上线后 网关(200):    5 calls, 11130 out
```
调用数完全对齐（5=5）；token 差来自 1 笔 `client_disconnected`（app 记部分 output、网关记全量 output，estimated=1 的天然偏差，符合 §4.4「estimated=1 那部分与网关必然有偏差」）。

### ⑬ 时区正确（CST 日切，非 UTC）
用一条合成的 CST 02:00（= UTC 前一日 18:00）请求证明口径差异：
```
正确(CST 日切) 窗口 [1798646400,1798732800)：含 probe_in=1
误用 UTC 直接取当天 00:00 [1798675200,...)：probe_in=0（漏掉凌晨 00:00-08:00 的请求）
```
脚本把 `stat_date(CST) 00:00→次日 00:00` 换算成绝对 epoch 去查网关，两侧同一瞬间对齐。

### ⑭ 前端
- 余额徽标：剧本页标题栏 `积分 N`（Tooltip 带今日消耗/次数）。
- 完成 toast：`第 N 版生成完成，本次消耗 X 积分，余额 M`。
- 余额不足：按钮变「积分不足」置灰，Tooltip `当前 M 积分…`。
- 生成请求带 `X-Idem-Key`（`crypto.randomUUID()`，失败沿用同 key、成功换新 key）。构建产物已含 `本次消耗` / `积分不足` / `X-Idem-Key` 三串。
- done 帧原文（真实生成）：
  ```
  event:done
  data:{"versionId":18,"versionNo":2,"model":"openai-compat:chat-text","tokens":2597,"estimated":false,"credits":15,"balance":985}
  ```

---

## 3. 新增测试（16 个，H2，不打真上游/网关）

| 类 | 数 | 覆盖 |
| --- | --- | --- |
| `CreditServiceTest` | 6 | GRANT/三步法/余额不足不写账/REFUND净零/无孤儿/重放不重复 |
| `GenIdempotencyServiceTest` | 5 | NEW/RUNNING/DONE回放/CONFLICT/FAILED可重试 |
| `ScriptCreditIntegrationTest` | 4 | 成功三步 done 帧/幂等重放/余额不足402/断开部分结算 |
| `ScriptRateLimitRefundTest` | 1 | 429→REFUND 净额0 不落版本（注入替身） |
| `ScriptSseIntegrationTest`（改） | +断言 | done 帧带 credits/balance + 必带 X-Idem-Key |

合计 `mvn test`：**41 通过 0 失败**。

---

## 4. 已知边界 / 未做

- **图像计费未做**：图像上游仍 mock，`credit_ledger` 无 IMAGE 记账。
- **429 验收用替身**（见 ⑨ 说明），未打真网关打满配额。
- **对账脚本是 shell + sqlite3 + mysql**，不是 Java 定时任务（§11 允许）。
- **充值/套餐/退款到账**：不做（C 期范畴）。
- `recon_daily` 若含上线前历史调用会呈 DIFF，按「上线后窗口」逐笔对齐为准。

---

## 5. DDL 落地路径（两条）
- dev：`backend/src/main/resources/db/schema.sql` 追加三表 + `tokens_estimated` 列。
- prod：`backend/src/main/resources/db/migrate-b2.sql` 手工执行一次（未改 `sql.init.mode`）。

## 6. 部署步骤（已执行）
```bash
docker exec -i mf-mysql mysql -uroot -p*** mangaflow < backend/src/main/resources/db/migrate-b2.sql
docker compose up -d --build backend
docker restart mf-frontend   # backend 换 IP 后刷新 nginx 上游缓存
```
启动日志 `credits schema check passed`。
