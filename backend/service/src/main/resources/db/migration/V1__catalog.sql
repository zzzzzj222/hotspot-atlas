-- One catalog per deployment. Timestamps use UTC milliseconds.
CREATE TABLE IF NOT EXISTS hot_source (
  feed_id VARCHAR(48) PRIMARY KEY,
  checked_at BIGINT,
  observed_at BIGINT,
  failed BOOLEAN NOT NULL DEFAULT FALSE
);
CREATE TABLE IF NOT EXISTS hot_batch (
  feed_id VARCHAR(48) NOT NULL,
  observed_at BIGINT NOT NULL,
  accepted_at BIGINT NOT NULL,
  notify BOOLEAN NOT NULL,
  PRIMARY KEY (feed_id, observed_at),
  INDEX ix_batch_time (accepted_at)
);
CREATE TABLE IF NOT EXISTS hot_story (
  id CHAR(64) PRIMARY KEY,
  feed_id VARCHAR(48) NOT NULL,
  title VARCHAR(400) NOT NULL,
  link VARCHAR(2048) NOT NULL,
  link_key CHAR(64) NOT NULL,
  publisher VARCHAR(128) NOT NULL,
  category VARCHAR(40) NOT NULL,
  first_at BIGINT NOT NULL,
  observed_at BIGINT NOT NULL,
  amount BIGINT NOT NULL,
  delta BIGINT,
  INDEX ix_story_time (observed_at),
  INDEX ix_story_link (feed_id,link_key),
  INDEX ix_story_source (feed_id,observed_at)
);
CREATE TABLE IF NOT EXISTS hot_point (
  story_id CHAR(64) NOT NULL,
  observed_at BIGINT NOT NULL,
  amount BIGINT NOT NULL,
  delta BIGINT,
  PRIMARY KEY (story_id,observed_at),
  INDEX ix_point_time (observed_at)
);
CREATE TABLE IF NOT EXISTS hot_mention (
  story_id CHAR(64) NOT NULL,
  observed_at BIGINT NOT NULL,
  publisher VARCHAR(128) NOT NULL,
  PRIMARY KEY (story_id,observed_at,publisher),
  INDEX ix_mention_time (observed_at)
);
CREATE TABLE IF NOT EXISTS hot_tenant (tenant_id VARCHAR(64) PRIMARY KEY);
CREATE TABLE IF NOT EXISTS hot_nonce (
  nonce_id VARCHAR(64) PRIMARY KEY,
  expires_at BIGINT NOT NULL,
  INDEX ix_nonce_expiry (expires_at)
);

CREATE TABLE IF NOT EXISTS hot_scope (slot INT PRIMARY KEY, scope_name VARCHAR(140) NOT NULL);
