-- 会话持久化表结构（见 docs/会话持久化设计.md v1.3 §4 与 §14）
-- 幂等：可在每次启动时执行（spring.sql.init.mode=always）
-- 库：bytecoach（与 pgvector 的 dp 库分开）

CREATE EXTENSION IF NOT EXISTS pg_trgm;   -- 中文关键词搜索（trgm 子串匹配）

CREATE TABLE IF NOT EXISTS chat_session (
    id             bigserial   PRIMARY KEY,
    user_id        bigint      NOT NULL,
    session_id     bigint      NOT NULL,
    first_seen_at  timestamptz NOT NULL DEFAULT now(),
    last_active_at timestamptz NOT NULL DEFAULT now(),
    message_count  int         NOT NULL DEFAULT 0,
    summary        text,
    CONSTRAINT uk_chat_session_user UNIQUE (user_id, session_id)
);

CREATE TABLE IF NOT EXISTS chat_message (
    message_id  uuid        PRIMARY KEY,       -- 幂等键，应用侧生成
    user_id     bigint      NOT NULL,
    session_id  bigint      NOT NULL,
    seq         bigint      NOT NULL,          -- 排序键：epochMilli*1000 + 列表下标
    role        varchar(16) NOT NULL,          -- user / ai / tool
    content     text        NOT NULL,
    token_count int,
    created_at  timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_msg_session_seq  ON chat_message (session_id, seq DESC);
CREATE INDEX IF NOT EXISTS idx_msg_user_time    ON chat_message (user_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_msg_content_trgm ON chat_message USING gin (content gin_trgm_ops);

-- ============================================================
-- 短期记忆（openspec: add-short-term-memory）
-- 全部幂等：ADD COLUMN IF NOT EXISTS，可重复执行
-- ============================================================

-- 已完成轮数：只在成功轮结束时 +1，是窗口缓存的版本号
ALTER TABLE chat_session ADD COLUMN IF NOT EXISTS completed_turn int NOT NULL DEFAULT 0;
-- 下一个轮号：轮开始时原子分配（UPDATE ... RETURNING），替代原 Redis 锁 + 时间戳下标
ALTER TABLE chat_session ADD COLUMN IF NOT EXISTS next_turn_seq  int NOT NULL DEFAULT 1;
-- 会话元数据：随每轮提问更新，注入到本轮最后一条 user 消息末尾
ALTER TABLE chat_session ADD COLUMN IF NOT EXISTS timezone       varchar(64);
ALTER TABLE chat_session ADD COLUMN IF NOT EXISTS ui_lang        varchar(16);
ALTER TABLE chat_session ADD COLUMN IF NOT EXISTS client_env     jsonb;

-- 工具调用请求（id / name / arguments），只落库供审计与回放，不进窗口
ALTER TABLE chat_message ADD COLUMN IF NOT EXISTS tool_calls     jsonb;
-- 轮号：摘要的要点要能指回具体轮次，所以每条消息记录它属于第几轮
ALTER TABLE chat_message ADD COLUMN IF NOT EXISTS turn_no        int;

-- ============================================================
-- 长期记忆（openspec: add-long-term-memory）
-- 摘要复用已有的 chat_session.summary 列（存结构化 JSON）
-- ============================================================

ALTER TABLE chat_session ADD COLUMN IF NOT EXISTS summary_updated_turn int NOT NULL DEFAULT 0;
ALTER TABLE chat_session ADD COLUMN IF NOT EXISTS summary_status       varchar(16) NOT NULL DEFAULT 'PENDING';
ALTER TABLE chat_session ADD COLUMN IF NOT EXISTS summary_revision     int NOT NULL DEFAULT 0;
ALTER TABLE chat_session ADD COLUMN IF NOT EXISTS summary_updated_at   timestamptz;
ALTER TABLE chat_session ADD COLUMN IF NOT EXISTS summary_attempts     int NOT NULL DEFAULT 0;

-- 用户档案卡：一行一个 kind，(user_id, kind) 唯一，覆盖写时 revision + 1
CREATE TABLE IF NOT EXISTS user_profile (
    id                bigserial   PRIMARY KEY,
    user_id           bigint      NOT NULL,
    kind              varchar(32) NOT NULL,
    content           varchar(500) NOT NULL,
    revision          int         NOT NULL DEFAULT 1,
    source_message_id uuid,
    created_at        timestamptz NOT NULL DEFAULT now(),
    updated_at        timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uk_user_profile_kind UNIQUE (user_id, kind)
);
