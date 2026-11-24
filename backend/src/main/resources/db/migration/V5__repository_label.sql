-- Labels are data of a repository, not configuration: every team has its own scheme, so the labels are loaded
-- from GitHub when a repository is connected and stored per repository (stage 1.5).
--
-- The numeric GitHub id of a label survives renaming; name, color and description are a cache that each
-- synchronization refreshes. role says how an agent may use the label and is null until the team lead (or,
-- later, a model suggestion that the team lead confirms) has classified it.

CREATE TABLE repository_label (
    id                      uuid PRIMARY KEY,
    workspace_repository_id uuid         NOT NULL REFERENCES workspace_repository (id),
    github_label_id         bigint       NOT NULL,
    name                    varchar(100) NOT NULL,
    color                   varchar(10),
    description             varchar(500),
    role                    varchar(20),
    role_source             varchar(20),
    definition              text,
    priority_rank           integer,
    synced_at               timestamptz  NOT NULL,
    removed_at              timestamptz,
    CONSTRAINT repository_label_unique UNIQUE (workspace_repository_id, github_label_id),
    CONSTRAINT repository_label_role_valid CHECK (role IS NULL OR role IN ('CATEGORY', 'PRIORITY', 'TOPIC', 'IGNORE')),
    CONSTRAINT repository_label_role_source_valid
        CHECK (role_source IS NULL OR role_source IN ('LLM', 'USER', 'DEV_SEED')),
    CONSTRAINT repository_label_role_has_source CHECK ((role IS NULL) = (role_source IS NULL)),
    CONSTRAINT repository_label_rank_positive CHECK (priority_rank IS NULL OR priority_rank > 0)
);
