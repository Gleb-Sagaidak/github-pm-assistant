-- What an agent asks for is called a suggestion everywhere. Only names change: no row is touched. The earlier
-- migrations keep the old words, because an applied migration must never be edited.

ALTER TABLE proposal RENAME TO suggestion;
ALTER TABLE proposed_action RENAME TO suggested_action;

ALTER TABLE suggested_action RENAME COLUMN proposal_id TO suggestion_id;
ALTER TABLE decision RENAME COLUMN proposal_id TO suggestion_id;
ALTER TABLE audit_event RENAME COLUMN proposal_id TO suggestion_id;

-- Renaming a primary key or a unique constraint renames its index too.
ALTER TABLE suggestion RENAME CONSTRAINT proposal_pkey TO suggestion_pkey;
ALTER TABLE suggestion RENAME CONSTRAINT proposal_run_id_key TO suggestion_run_id_key;
ALTER TABLE suggestion RENAME CONSTRAINT proposal_run_id_fkey TO suggestion_run_id_fkey;
ALTER TABLE suggestion RENAME CONSTRAINT proposal_workspace_id_fkey TO suggestion_workspace_id_fkey;
ALTER TABLE suggestion RENAME CONSTRAINT proposal_status_valid TO suggestion_status_valid;
ALTER INDEX proposal_workspace_status_idx RENAME TO suggestion_workspace_status_idx;

ALTER TABLE suggested_action RENAME CONSTRAINT proposed_action_pkey TO suggested_action_pkey;
ALTER TABLE suggested_action RENAME CONSTRAINT proposed_action_seq_unique TO suggested_action_seq_unique;
ALTER TABLE suggested_action RENAME CONSTRAINT proposed_action_proposal_id_fkey TO suggested_action_suggestion_id_fkey;

ALTER TABLE decision RENAME CONSTRAINT decision_proposal_id_key TO decision_suggestion_id_key;
ALTER TABLE decision RENAME CONSTRAINT decision_proposal_id_fkey TO decision_suggestion_id_fkey;
