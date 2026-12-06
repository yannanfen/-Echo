-- MySQL 方言。M2 阶段只建任务相关的两张表，其余表随各模块逐个补齐。
-- 与 SQLite 的差异：没有 partial index，idempotency_key 用普通唯一索引（NULL 不互斥）。

CREATE TABLE IF NOT EXISTS job (
    id              VARCHAR(64)  NOT NULL PRIMARY KEY,
    type            VARCHAR(32)  NOT NULL,
    payload         LONGTEXT     NOT NULL,
    status          VARCHAR(16)  NOT NULL,
    attempts        INT          NOT NULL DEFAULT 0,
    max_attempts    INT          NOT NULL DEFAULT 6,
    next_run_at     BIGINT       NOT NULL,
    heartbeat_at    BIGINT       NOT NULL DEFAULT 0,
    worker          VARCHAR(64)  NULL,
    idempotency_key VARCHAR(160) NULL,
    last_error      TEXT         NULL,
    created_at      BIGINT       NOT NULL,
    updated_at      BIGINT       NOT NULL,
    KEY idx_job_claim (status, next_run_at),
    UNIQUE KEY ux_job_idem (idempotency_key)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS dead_letter (
    id         VARCHAR(64) NOT NULL PRIMARY KEY,
    job_id     VARCHAR(64) NOT NULL,
    type       VARCHAR(32) NOT NULL,
    payload    LONGTEXT    NOT NULL,
    error      TEXT        NULL,
    attempts   INT         NOT NULL,
    created_at BIGINT      NOT NULL,
    KEY idx_dead_letter_created (created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;