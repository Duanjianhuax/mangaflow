-- A 期增量 DDL：为生产库新增「每次生成尝试一行」的留痕表。
-- 一次性执行：mysql -u <user> -p <db> < docs/sql/2026-12-add-gen-task-attempt.sql
-- 与 backend/src/main/resources/db/schema.sql 中的同名建表语句保持一致（H2/MySQL 双兼容）。
-- gen_task 表不改：error_msg 保留为「最近一次失败原因」，历史明细落在本表。

CREATE TABLE IF NOT EXISTS gen_task_attempt (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    task_id      BIGINT       NOT NULL,
    attempt_no   INT          NOT NULL,              -- 从 1 开始，与 gen_task.retry_count 对齐
    provider     VARCHAR(48)  NOT NULL,              -- 实际调用的 provider 标识，如 openai-compat:doubao-pro-32k
    request_id   VARCHAR(64),                        -- 上游/网关 request id，透传即存
    status       VARCHAR(16)  NOT NULL,              -- RUNNING / SUCCEEDED / FAILED
    error_code   VARCHAR(32),                        -- 字典见 docs；成功为 NULL
    http_status  INT,                                -- 上游 HTTP 状态，超时无状态则为 NULL
    latency_ms   INT,
    error_detail VARCHAR(512),                       -- 截断后的原始报错，留一行速览，不堆整段堆栈
    started_at   DATETIME     NOT NULL,
    finished_at  DATETIME,                           -- 只回填一次
    UNIQUE KEY uk_attempt (task_id, attempt_no),
    KEY idx_attempt_code (error_code, started_at)
);
