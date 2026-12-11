CREATE EXTENSION IF NOT EXISTS citext;
CREATE TYPE user_status AS ENUM ('ACTIVE', 'DELETED');
CREATE TABLE app_user (
  id uuid PRIMARY KEY, email citext NULL, username text NOT NULL, password_hash text NULL,
  is_system_admin boolean NOT NULL DEFAULT false, status user_status NOT NULL DEFAULT 'ACTIVE',
  created_at timestamptz NOT NULL, deleted_at timestamptz NULL);
CREATE UNIQUE INDEX ux_user_email ON app_user (lower(email)) WHERE status = 'ACTIVE';
CREATE UNIQUE INDEX ux_user_username ON app_user (lower(username)) WHERE status = 'ACTIVE';
CREATE TABLE user_session (
  id uuid PRIMARY KEY, user_id uuid NOT NULL REFERENCES app_user(id), token_hash bytea NOT NULL,
  user_agent text NULL, ip inet NULL, persistent boolean NOT NULL,
  created_at timestamptz NOT NULL, last_seen_at timestamptz NOT NULL, expires_at timestamptz NOT NULL);
CREATE UNIQUE INDEX ux_session_token ON user_session (token_hash);
CREATE INDEX ix_session_user ON user_session (user_id);
CREATE INDEX ix_session_expiry ON user_session (expires_at);
CREATE TABLE password_reset_token (
  id uuid PRIMARY KEY, user_id uuid NOT NULL REFERENCES app_user(id), token_hash bytea NOT NULL,
  created_at timestamptz NOT NULL, expires_at timestamptz NOT NULL, used_at timestamptz NULL);
CREATE UNIQUE INDEX ux_reset_token ON password_reset_token (token_hash);
CREATE INDEX ix_reset_user ON password_reset_token (user_id);
