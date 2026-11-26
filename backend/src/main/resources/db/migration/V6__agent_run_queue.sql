-- A run is QUEUED from the moment the API accepts it until a worker starts the agent loop, so the caller can ask
-- for it by id straight away. issue_number is the issue a triage run is about; with it the service finds the
-- run that is already in progress for the same issue instead of starting a second one.

ALTER TABLE agent_run DROP CONSTRAINT agent_run_status_valid;
ALTER TABLE agent_run ADD CONSTRAINT agent_run_status_valid
    CHECK (status IN ('QUEUED', 'RUNNING', 'COMPLETED', 'FAILED'));

ALTER TABLE agent_run ADD COLUMN issue_number integer;

CREATE INDEX agent_run_issue_idx ON agent_run (workspace_id, github_repo_id, issue_number, started_at DESC)
    WHERE issue_number IS NOT NULL;
