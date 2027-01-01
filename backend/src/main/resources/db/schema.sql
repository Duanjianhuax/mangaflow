-- MangaFlow 核心表结构（H2 MySQL 模式 / MySQL 8 双兼容写法）
-- 说明：字段一律使用 BIGINT 主键 + 逻辑删除 + 时间戳，便于后续分库/审计扩展。

CREATE TABLE IF NOT EXISTS sys_user (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    username    VARCHAR(64)  NOT NULL,
    password    VARCHAR(100) NOT NULL,
    nickname    VARCHAR(64),
    role        VARCHAR(32)  NOT NULL,
    workspace_id BIGINT,
    created_at  DATETIME     NOT NULL
);

CREATE TABLE IF NOT EXISTS drama (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    workspace_id BIGINT       NOT NULL,
    title        VARCHAR(128) NOT NULL,
    genre        VARCHAR(32),
    style        VARCHAR(64),
    status       VARCHAR(32)  NOT NULL,
    synopsis     TEXT,
    cover_url    VARCHAR(512),
    episode_count INT DEFAULT 0,
    created_by   BIGINT,
    created_at   DATETIME     NOT NULL,
    updated_at   DATETIME     NOT NULL,
    deleted      TINYINT DEFAULT 0
);

CREATE TABLE IF NOT EXISTS script_version (
    id               BIGINT AUTO_INCREMENT PRIMARY KEY,
    drama_id         BIGINT      NOT NULL,
    version_no       INT         NOT NULL,
    content          TEXT,
    prompt           TEXT,
    model            VARCHAR(64),
    tokens           INT DEFAULT 0,
    -- B 期：1 = tokens 为估算值（上游未回 usage），0 = 真实 usage
    tokens_estimated TINYINT DEFAULT 0,
    created_by       BIGINT,
    created_at       DATETIME    NOT NULL
);

CREATE TABLE IF NOT EXISTS character_asset (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    drama_id     BIGINT       NOT NULL,
    name         VARCHAR(64)  NOT NULL,
    description  TEXT,
    prompt       TEXT,
    ref_image_url VARCHAR(512),
    seed         INT DEFAULT 0,
    created_at   DATETIME     NOT NULL
);

CREATE TABLE IF NOT EXISTS gen_task (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    drama_id    BIGINT      NOT NULL,
    episode_no  INT DEFAULT 1,
    type        VARCHAR(16) NOT NULL,
    status      VARCHAR(16) NOT NULL,
    prompt      TEXT,
    params_json TEXT,
    result_url  VARCHAR(512),
    provider    VARCHAR(32),
    error_msg   VARCHAR(512),
    credit_cost INT DEFAULT 0,
    retry_count INT DEFAULT 0,
    created_by  BIGINT,
    created_at  DATETIME    NOT NULL,
    started_at  DATETIME,
    finished_at DATETIME
);

-- 每次生成尝试一行，只 INSERT；finished_at 允许回填一次。失败结构化留痕，
-- error_msg 仍保留「最近一次失败原因」以兼容既有接口与前端。
CREATE TABLE IF NOT EXISTS gen_task_attempt (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    task_id      BIGINT       NOT NULL,
    attempt_no   INT          NOT NULL,
    provider     VARCHAR(48)  NOT NULL,
    request_id   VARCHAR(64),
    status       VARCHAR(16)  NOT NULL,
    error_code   VARCHAR(32),
    http_status  INT,
    latency_ms   INT,
    error_detail VARCHAR(512),
    started_at   DATETIME     NOT NULL,
    finished_at  DATETIME,
    UNIQUE KEY uk_attempt (task_id, attempt_no),
    KEY idx_attempt_code (error_code, started_at)
);

CREATE TABLE IF NOT EXISTS ad_campaign (
    id         BIGINT AUTO_INCREMENT PRIMARY KEY,
    drama_id   BIGINT,
    name       VARCHAR(128) NOT NULL,
    platform   VARCHAR(32)  NOT NULL,
    budget     DECIMAL(12,2) DEFAULT 0,
    status     VARCHAR(16)  NOT NULL,
    created_at DATETIME     NOT NULL
);

CREATE TABLE IF NOT EXISTS ad_daily_stat (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    campaign_id BIGINT,
    drama_id    BIGINT,
    stat_date   DATE         NOT NULL,
    platform    VARCHAR(32)  NOT NULL,
    spend       DECIMAL(12,2) DEFAULT 0,
    revenue     DECIMAL(12,2) DEFAULT 0,
    impressions BIGINT DEFAULT 0,
    clicks      BIGINT DEFAULT 0,
    conversions BIGINT DEFAULT 0,
    complete_rate DECIMAL(5,2) DEFAULT 0
);

CREATE TABLE IF NOT EXISTS kb_doc (
    id         BIGINT AUTO_INCREMENT PRIMARY KEY,
    title      VARCHAR(128) NOT NULL,
    content    TEXT,
    source     VARCHAR(64),
    chunks     INT DEFAULT 0,
    created_at DATETIME NOT NULL
);

-- 索引建议（生产环境执行，H2 内存库数据量小可省略）：
--   CREATE INDEX idx_script_drama ON script_version (drama_id, version_no DESC);
--   CREATE INDEX idx_task_status  ON gen_task (status, id);
--   CREATE INDEX idx_stat_date    ON ad_daily_stat (stat_date, platform);
--   CREATE UNIQUE INDEX uk_user_name ON sys_user (username);

-- ============================================================
-- B 期：积分账本 / 幂等 / 日对账
-- 与 db/migrate-b2.sql 逐字一致（prod 手工执行那份，dev H2 每次启动重建）。
-- 余额 = SUM(delta)，不设可变余额字段。
-- ============================================================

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
