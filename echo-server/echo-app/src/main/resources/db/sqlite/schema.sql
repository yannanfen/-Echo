-- 回声 Echo 初始表结构（SQLite）
-- 约定：主键一律 32 位雪花字符串；所有时间用 BIGINT 毫秒；布尔用 INTEGER 0/1。
-- 全部 IF NOT EXISTS，可重复执行；启动时由 spring.sql.init 执行。
-- 表归属见《详细设计》0.1 节：每张表只有一个模块可写。

CREATE TABLE IF NOT EXISTS media_asset (
    id          TEXT PRIMARY KEY,
    sha256      TEXT NOT NULL UNIQUE,
    filename    TEXT NOT NULL,
    size        BIGINT NOT NULL,
    duration_ms BIGINT NOT NULL DEFAULT 0,
    path        TEXT NOT NULL,
    status      TEXT NOT NULL,
    created_at  BIGINT NOT NULL
);

CREATE TABLE IF NOT EXISTS upload_session (
    id            TEXT PRIMARY KEY,
    filename      TEXT NOT NULL,
    size          BIGINT NOT NULL,
    sha256        TEXT,
    chunk_size    INTEGER NOT NULL,
    total_chunks  INTEGER NOT NULL,
    received_mask BLOB NOT NULL,
    created_at    BIGINT NOT NULL,
    updated_at    BIGINT NOT NULL
);

CREATE TABLE IF NOT EXISTS job (
    id              TEXT PRIMARY KEY,
    type            TEXT NOT NULL,
    payload         TEXT NOT NULL,
    status          TEXT NOT NULL,
    attempts        INTEGER NOT NULL DEFAULT 0,
    max_attempts    INTEGER NOT NULL DEFAULT 6,
    next_run_at     BIGINT NOT NULL,
    heartbeat_at    BIGINT NOT NULL DEFAULT 0,
    worker          TEXT,
    idempotency_key TEXT,
    last_error      TEXT,
    created_at      BIGINT NOT NULL,
    updated_at      BIGINT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_job_claim ON job (status, next_run_at);
CREATE UNIQUE INDEX IF NOT EXISTS ux_job_idem ON job (idempotency_key) WHERE idempotency_key IS NOT NULL;

CREATE TABLE IF NOT EXISTS dead_letter (
    id         TEXT PRIMARY KEY,
    job_id     TEXT NOT NULL,
    type       TEXT NOT NULL,
    payload    TEXT NOT NULL,
    error      TEXT,
    attempts   INTEGER NOT NULL,
    created_at BIGINT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_dead_letter_created ON dead_letter (created_at);

CREATE TABLE IF NOT EXISTS meeting (
    id           TEXT PRIMARY KEY,
    asset_id     TEXT NOT NULL,
    title        TEXT NOT NULL,
    status       TEXT NOT NULL,
    started_at   BIGINT NOT NULL,
    duration_ms  BIGINT NOT NULL DEFAULT 0,
    participants INTEGER NOT NULL DEFAULT 0,
    created_at   BIGINT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_meeting_started ON meeting (started_at DESC);

CREATE TABLE IF NOT EXISTS transcript_segment (
    id         TEXT PRIMARY KEY,
    meeting_id TEXT NOT NULL,
    seq        INTEGER NOT NULL,
    start_ms   BIGINT NOT NULL,
    end_ms     BIGINT NOT NULL,
    text       TEXT NOT NULL,
    speaker    TEXT,
    confidence REAL NOT NULL DEFAULT 1.0
);
CREATE UNIQUE INDEX IF NOT EXISTS ux_segment_seq ON transcript_segment (meeting_id, seq);
CREATE INDEX IF NOT EXISTS idx_segment_time ON transcript_segment (meeting_id, start_ms);

CREATE TABLE IF NOT EXISTS speaker (
    id           TEXT PRIMARY KEY,
    meeting_id   TEXT NOT NULL,
    label        TEXT NOT NULL,
    display_name TEXT,
    color        TEXT
);
CREATE UNIQUE INDEX IF NOT EXISTS ux_speaker_label ON speaker (meeting_id, label);

CREATE TABLE IF NOT EXISTS summary (
    meeting_id     TEXT PRIMARY KEY,
    status         TEXT NOT NULL,
    summary_text   TEXT NOT NULL DEFAULT '',
    key_points     TEXT NOT NULL DEFAULT '[]',
    prompt_version TEXT,
    model          TEXT,
    degraded       INTEGER NOT NULL DEFAULT 0,
    version        INTEGER NOT NULL DEFAULT 1,
    created_at     BIGINT NOT NULL,
    updated_at     BIGINT NOT NULL
);

CREATE TABLE IF NOT EXISTS action_item (
    id         TEXT PRIMARY KEY,
    meeting_id TEXT NOT NULL,
    text       TEXT NOT NULL,
    owner      TEXT,
    due_date   TEXT,
    segment_id TEXT,
    start_ms   BIGINT,
    created_at BIGINT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_action_meeting ON action_item (meeting_id);

CREATE TABLE IF NOT EXISTS note_chunk (
    id         TEXT PRIMARY KEY,
    meeting_id TEXT NOT NULL,
    idx        INTEGER NOT NULL,
    start_ms   BIGINT NOT NULL,
    end_ms     BIGINT NOT NULL,
    text       TEXT NOT NULL,
    seg_ids    TEXT NOT NULL DEFAULT '[]'
);
CREATE UNIQUE INDEX IF NOT EXISTS ux_chunk_idx ON note_chunk (meeting_id, idx);
CREATE INDEX IF NOT EXISTS idx_chunk_meeting ON note_chunk (meeting_id);

CREATE TABLE IF NOT EXISTS archive_rule (
    id            TEXT PRIMARY KEY,
    name          TEXT NOT NULL,
    priority      INTEGER NOT NULL DEFAULT 100,
    match_kind    TEXT NOT NULL,
    match_value   TEXT NOT NULL,
    dir_template  TEXT NOT NULL,
    enabled       INTEGER NOT NULL DEFAULT 1,
    created_at    BIGINT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_rule_priority ON archive_rule (enabled, priority);

CREATE TABLE IF NOT EXISTS tag (
    id         TEXT PRIMARY KEY,
    name       TEXT NOT NULL UNIQUE,
    color      TEXT,
    created_at BIGINT NOT NULL
);

CREATE TABLE IF NOT EXISTS meeting_tag (
    meeting_id TEXT NOT NULL,
    tag_id     TEXT NOT NULL,
    PRIMARY KEY (meeting_id, tag_id)
);

CREATE TABLE IF NOT EXISTS archive_record (
    id         TEXT PRIMARY KEY,
    meeting_id TEXT NOT NULL,
    path       TEXT NOT NULL,
    layout     TEXT NOT NULL,
    created_at BIGINT NOT NULL
);
CREATE UNIQUE INDEX IF NOT EXISTS ux_archive_meeting ON archive_record (meeting_id);

CREATE TABLE IF NOT EXISTS recycle_bin (
    id          TEXT PRIMARY KEY,
    meeting_id  TEXT NOT NULL,
    origin_path TEXT NOT NULL,
    deleted_at  BIGINT NOT NULL,
    purge_at    BIGINT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_recycle_purge ON recycle_bin (purge_at);

CREATE TABLE IF NOT EXISTS search_doc (
    chunk_id  TEXT PRIMARY KEY,
    meeting_id TEXT NOT NULL,
    seg_start INTEGER NOT NULL,
    seg_end   INTEGER NOT NULL,
    text      TEXT NOT NULL,
    ts_start  BIGINT NOT NULL,
    ts_end    BIGINT NOT NULL,
    hidden    INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS idx_search_doc_meeting ON search_doc (meeting_id);

CREATE TABLE IF NOT EXISTS embedding (
    chunk_id TEXT PRIMARY KEY,
    dim      INTEGER NOT NULL,
    vector   BLOB NOT NULL
);

CREATE TABLE IF NOT EXISTS provider_config (
    name        TEXT PRIMARY KEY,
    kind        TEXT NOT NULL,
    base_url    TEXT,
    api_key_ref TEXT,
    model       TEXT NOT NULL,
    priority    INTEGER NOT NULL DEFAULT 100,
    cost_in     REAL NOT NULL DEFAULT 0,
    cost_out    REAL NOT NULL DEFAULT 0,
    enabled     INTEGER NOT NULL DEFAULT 1
);

CREATE TABLE IF NOT EXISTS audit_log (
    id         TEXT PRIMARY KEY,
    action     TEXT NOT NULL,
    target_id  TEXT,
    provider   TEXT,
    model      TEXT,
    in_tokens  INTEGER NOT NULL DEFAULT 0,
    out_tokens INTEGER NOT NULL DEFAULT 0,
    cost       REAL NOT NULL DEFAULT 0,
    latency_ms INTEGER NOT NULL DEFAULT 0,
    ok         INTEGER NOT NULL DEFAULT 1,
    error      TEXT,
    trace_id   TEXT,
    created_at BIGINT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_audit_created ON audit_log (created_at DESC);
CREATE INDEX IF NOT EXISTS idx_audit_action ON audit_log (action, created_at DESC);

CREATE TABLE IF NOT EXISTS cost_daily (
    day   TEXT NOT NULL,
    kind  TEXT NOT NULL,
    cost  REAL NOT NULL DEFAULT 0,
    calls INTEGER NOT NULL DEFAULT 0,
    PRIMARY KEY (day, kind)
);

-- M6 检索：自建倒排表。没有用 FTS5 的原因：unicode61 不切中文，
-- 想切词就得带 jieba 依赖；自建 postings 表在 SQLite/MySQL 上行为一致，可测。
CREATE TABLE IF NOT EXISTS search_token (
    token    TEXT NOT NULL,
    chunk_id TEXT NOT NULL,
    tf       INTEGER NOT NULL,
    PRIMARY KEY (token, chunk_id)
);
CREATE INDEX IF NOT EXISTS idx_search_token_chunk ON search_token (chunk_id);