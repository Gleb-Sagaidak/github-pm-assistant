-- Audit log: what happened, in which workspace, by whom (FR10, NFR9).
--
-- Stage 1.5 writes onboarding events here; the proposal and execution events of stage 4 use the same table
-- (that stage also makes it append-only with a trigger). workspace_id is null only for events that belong to
-- no workspace. type is not constrained: new event types must not need a migration.

CREATE TABLE audit_event (
    id           bigserial PRIMARY KEY,
    occurred_at  timestamptz  NOT NULL DEFAULT now(),
    workspace_id uuid REFERENCES workspace (id),
    type         varchar(60)  NOT NULL,
    actor        varchar(100) NOT NULL,
    run_id       uuid,
    proposal_id  uuid,
    issue_number integer,
    payload      jsonb
);

CREATE INDEX audit_event_workspace_idx ON audit_event (workspace_id, id);
