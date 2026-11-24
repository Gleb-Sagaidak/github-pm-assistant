-- Team leads, their GitHub installations and workspaces (stage 1.5).
--
-- A workspace belongs to the one user who created it. GitHub ids are stored as numbers: logins and repository
-- names can be renamed, so owner/name/login here are only a display cache.

CREATE TABLE app_user (
    id             uuid PRIMARY KEY,
    github_user_id bigint       NOT NULL UNIQUE,
    login          varchar(100) NOT NULL,
    name           varchar(255),
    avatar_url     varchar(500),
    created_at     timestamptz  NOT NULL,
    last_login_at  timestamptz  NOT NULL
);

CREATE TABLE github_installation (
    id                     uuid PRIMARY KEY,
    github_installation_id bigint       NOT NULL UNIQUE,
    account_github_id      bigint       NOT NULL,
    account_login          varchar(100) NOT NULL,
    account_type           varchar(20)  NOT NULL,
    repository_selection   varchar(20),
    suspended_at           timestamptz,
    removed_at             timestamptz,
    created_at             timestamptz  NOT NULL,
    updated_at             timestamptz  NOT NULL,
    CONSTRAINT github_installation_account_type_valid CHECK (account_type IN ('ORGANIZATION', 'USER'))
);

CREATE TABLE workspace (
    id              uuid PRIMARY KEY,
    name            varchar(200) NOT NULL,
    installation_id uuid         NOT NULL REFERENCES github_installation (id),
    project_node_id varchar(100),
    project_number  integer,
    owner_id        uuid         NOT NULL REFERENCES app_user (id),
    created_at      timestamptz  NOT NULL,
    archived_at     timestamptz,
    CONSTRAINT workspace_project_complete CHECK ((project_node_id IS NULL) = (project_number IS NULL))
);

CREATE INDEX workspace_owner_idx ON workspace (owner_id);

-- github_repo_id is unique: a repository is in at most one workspace, so a webhook event for it always
-- has exactly one workspace to run in.
CREATE TABLE workspace_repository (
    id                  uuid PRIMARY KEY,
    workspace_id        uuid         NOT NULL REFERENCES workspace (id),
    github_repo_id      bigint       NOT NULL UNIQUE,
    owner               varchar(100) NOT NULL,
    name                varchar(100) NOT NULL,
    added_at            timestamptz  NOT NULL,
    labels_synced_at    timestamptz,
    labels_confirmed_at timestamptz
);

CREATE INDEX workspace_repository_workspace_idx ON workspace_repository (workspace_id);

-- Runs now belong to a real workspace and a real user (the columns were plain until this migration).
ALTER TABLE agent_run ADD CONSTRAINT agent_run_workspace_fk FOREIGN KEY (workspace_id) REFERENCES workspace (id);
ALTER TABLE agent_run ADD CONSTRAINT agent_run_triggered_by_fk FOREIGN KEY (triggered_by) REFERENCES app_user (id);
