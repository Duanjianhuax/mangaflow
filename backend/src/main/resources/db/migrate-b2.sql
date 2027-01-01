-- MangaFlow B 期生产迁移（手动执行一次）：mysql -h ... mangaflow < migrate-b2.sql
-- 说明：生产库已存在旧表，schema.sql 只在 dev 的 H2 上跑；
-- 三张新表与 db/schema.sql 中 B 期段落逐字一致；外加唯一允许的 ALTER：script_version.tokens_estimated。
-- 幂等：三张表用 IF NOT EXISTS；ALTER 为一次性手工执行（MySQL 8 无 ADD COLUMN IF NOT EXISTS），重复跑会报列已存在，属正常。

-- 新增列：script_version.tokens_estimated（1=估算，0=真实 usage）
ALTER TABLE script_version
    ADD COLUMN tokens_estimated TINYINT DEFAULT 0;

-- B 期：积分账本。余额由 SUM(delta) 推导，不设可变余额字段。
CREATE TABLE IF NOT EXISTS credit_ledger (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id     BIGINT       NOT NULL,
    kind        VARCHAR(16)  NOT NULL,          -- GRANT / HOLD / SETTLE / REFUND
    biz_type    VARCHAR(16)  NOT NULL,          -- SCRIPT / IMAGE（本期只有 SCRIPT 会产生账）
    biz_no      VARCHAR(64)  NOT NULL,          -- 脚本生成请求号（一次生成一个 biz_no）
    delta       INT          NOT NULL,          -- HOLD 负、SETTLE 差额(可正可负)、REFUND 正、GRANT 正
    tokens_in   INT          NOT NULL DEFAULT 0,
    tokens_out  INT          NOT NULL DEFAULT 0,
    estimated   TINYINT      NOT NULL DEFAULT 0, -- 1=token 为估算值
    usd_cost    DECIMAL(12,6) NOT NULL DEFAULT 0,
    note        VARCHAR(255),
    created_at  DATETIME     NOT NULL,
    UNIQUE KEY uk_credit_step (user_id, biz_no, kind),
    KEY idx_credit_user_time (user_id, created_at)
);

-- B 期：幂等键。作用范围 = 一次「生成 + 扣费」的完整动作。
CREATE TABLE IF NOT EXISTS gen_idempotency (
    idem_key     VARCHAR(128) PRIMARY KEY,
    scope        VARCHAR(32)  NOT NULL,          -- SCRIPT_GENERATE
    req_sha256   CHAR(64)     NOT NULL,
    state        VARCHAR(16)  NOT NULL,          -- RUNNING / DONE / FAILED
    biz_no       VARCHAR(64),
    version_id   BIGINT,
    http_status  INT,
    created_at   DATETIME     NOT NULL,
    updated_at   DATETIME     NOT NULL
);

-- B 期：日终对账。app 侧与网关侧各查一次，差异落这里。
CREATE TABLE IF NOT EXISTS recon_daily (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    stat_date      DATE          NOT NULL,        -- 按 Asia/Shanghai 的日
    app_calls      INT           NOT NULL,
    app_tokens_in  BIGINT        NOT NULL,
    app_tokens_out BIGINT        NOT NULL,
    app_credits    INT           NOT NULL,
    gw_calls       INT           NOT NULL,
    gw_tokens_in   BIGINT        NOT NULL,
    gw_tokens_out  BIGINT        NOT NULL,
    gw_usd         DECIMAL(12,6) NOT NULL,
    call_diff      INT           NOT NULL,
    token_diff     BIGINT        NOT NULL,
    status         VARCHAR(16)   NOT NULL,        -- OK / DIFF
    note           VARCHAR(512),
    created_at     DATETIME      NOT NULL,
    UNIQUE KEY uk_recon_day (stat_date)
);
