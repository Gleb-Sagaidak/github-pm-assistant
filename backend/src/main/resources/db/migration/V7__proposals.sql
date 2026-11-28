-- Proposals, decisions and results (FR9, NFR1, NFR6) and the append-only audit log (NFR9).
--
-- A proposal is what a finished run asks for; nothing reaches GitHub until a person has decided. The unique
-- constraints are the database's part of that guarantee: one proposal per run, one decision per proposal, one
-- result per action, so a double click or a repeated execution cannot succeed twice.

CREATE TABLE proposal (
    id             uuid PRIMARY KEY,
    workspace_id   uuid         NOT NULL REFERENCES workspace (id),
    github_repo_id bigint       NOT NULL,
    run_id         uuid         NOT NULL UNIQUE REFERENCES agent_run (id),
    agent          varchar(100) NOT NULL,
    issue_number   integer      NOT NULL,
    status         varchar(20)  NOT NULL,
    snapshot       jsonb        NOT NULL,
    snapshot_hash  varchar(64)  NOT NULL,
    justification  jsonb,
    report         jsonb,
    created_at     timestamptz  NOT NULL,
    decided_at     timestamptz,
    applied_at     timestamptz,
    CONSTRAINT proposal_status_valid CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'APPLIED', 'FAILED'))
);

CREATE INDEX proposal_workspace_status_idx ON proposal (workspace_id, status, created_at DESC);

CREATE TABLE proposed_action (
    id            uuid PRIMARY KEY,
    proposal_id   uuid        NOT NULL REFERENCES proposal (id),
    seq           integer     NOT NULL,
    type          varchar(30) NOT NULL,
    target_issue  integer     NOT NULL,
    params        jsonb       NOT NULL,
    justification text,
    CONSTRAINT proposed_action_seq_unique UNIQUE (proposal_id, seq)
);

CREATE TABLE decision (
    id          uuid PRIMARY KEY,
    proposal_id uuid         NOT NULL UNIQUE REFERENCES proposal (id),
    outcome     varchar(20)  NOT NULL,
    decided_by  varchar(100) NOT NULL,
    decided_at  timestamptz  NOT NULL,
    comment     text,
    CONSTRAINT decision_outcome_valid CHECK (outcome IN ('APPROVED', 'REJECTED'))
);

CREATE TABLE action_result (
    id                uuid PRIMARY KEY,
    action_id         uuid         NOT NULL UNIQUE REFERENCES proposed_action (id),
    status            varchar(20)  NOT NULL,
    detail            text,
    github_request_id varchar(100),
    executed_at       timestamptz  NOT NULL,
    CONSTRAINT action_result_status_valid CHECK (status IN ('APPLIED', 'SKIPPED', 'FAILED', 'REVERTED'))
);

-- The audit log can only grow: a row can be neither changed nor removed, whoever asks. The application has no
-- code that does either; this is the second layer, for a bug or a person with database access. TRUNCATE is not
-- a row operation and is left to the database owner (the tests empty the table that way).
CREATE FUNCTION audit_event_immutable() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION 'audit_event is append-only';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER audit_event_no_update BEFORE UPDATE OR DELETE ON audit_event
    FOR EACH ROW EXECUTE FUNCTION audit_event_immutable();
