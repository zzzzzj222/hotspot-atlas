-- This migration runs only on a dedicated tenant database.
CREATE TABLE IF NOT EXISTS hot_subscription (
  id CHAR(36) PRIMARY KEY,
  owner_id VARCHAR(64) NOT NULL,
  keyword_text VARCHAR(60) NOT NULL,
  exclude_text VARCHAR(60) NOT NULL,
  feed_id VARCHAR(48) NOT NULL,
  rule_type VARCHAR(12) NOT NULL,
  quiet_start VARCHAR(5) NOT NULL,
  quiet_end VARCHAR(5) NOT NULL,
  enabled BOOLEAN NOT NULL,
  changed_at BIGINT NOT NULL,
  INDEX ix_owner (owner_id,changed_at)
);
CREATE TABLE IF NOT EXISTS hot_alert (
  id CHAR(36) PRIMARY KEY,
  owner_id VARCHAR(64) NOT NULL,
  story_id CHAR(64) NOT NULL,
  event_at BIGINT NOT NULL,
  feed_id VARCHAR(48) NOT NULL,
  title VARCHAR(400) NOT NULL,
  body VARCHAR(500) NOT NULL,
  created_at BIGINT NOT NULL,
  read_at BIGINT,
  UNIQUE (owner_id,story_id,event_at),
  INDEX ix_owner_time (owner_id,created_at)
);
CREATE TABLE IF NOT EXISTS hot_delivery (
  feed_id VARCHAR(48) PRIMARY KEY,
  cursor_at BIGINT NOT NULL
);

CREATE TABLE IF NOT EXISTS hot_scope (slot INT PRIMARY KEY, scope_name VARCHAR(140) NOT NULL);
