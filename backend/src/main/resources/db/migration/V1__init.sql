CREATE TABLE scenario (
    id          uuid PRIMARY KEY,
    name        text        NOT NULL,
    start_date  date        NOT NULL,
    parent_id   uuid        REFERENCES scenario (id) ON DELETE SET NULL,
    version     integer     NOT NULL DEFAULT 0,
    created_at  timestamptz NOT NULL DEFAULT now(),
    updated_at  timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE resource_group (
    id           uuid PRIMARY KEY,
    scenario_id  uuid          NOT NULL REFERENCES scenario (id) ON DELETE CASCADE,
    key          uuid          NOT NULL,
    name         text          NOT NULL,
    capacity_fte numeric(6, 2) NOT NULL CHECK (capacity_fte >= 0),
    sort_index   integer       NOT NULL DEFAULT 0
);
CREATE INDEX ON resource_group (scenario_id);

CREATE TABLE project (
    id             uuid PRIMARY KEY,
    scenario_id    uuid     NOT NULL REFERENCES scenario (id) ON DELETE CASCADE,
    key            uuid     NOT NULL,
    name           text     NOT NULL,
    priority       smallint NOT NULL CHECK (priority BETWEEN 1 AND 5),
    deadline       date,
    earliest_start date,
    color          text,
    sort_index     integer  NOT NULL DEFAULT 0
);
CREATE INDEX ON project (scenario_id);

CREATE TABLE task (
    id          uuid PRIMARY KEY,
    scenario_id uuid    NOT NULL REFERENCES scenario (id) ON DELETE CASCADE,
    project_id  uuid    NOT NULL REFERENCES project (id) ON DELETE CASCADE,
    key         uuid    NOT NULL,
    name        text    NOT NULL,
    sort_index  integer NOT NULL DEFAULT 0
);
CREATE INDEX ON task (scenario_id);
CREATE INDEX ON task (project_id);

CREATE TABLE task_demand (
    task_id       uuid          NOT NULL REFERENCES task (id) ON DELETE CASCADE,
    group_id      uuid          NOT NULL REFERENCES resource_group (id) ON DELETE CASCADE,
    effort_md     numeric(8, 2) NOT NULL CHECK (effort_md >= 0),
    max_alloc_fte numeric(6, 2) NOT NULL CHECK (max_alloc_fte > 0),
    PRIMARY KEY (task_id, group_id)
);

CREATE TABLE task_dependency (
    task_id       uuid NOT NULL REFERENCES task (id) ON DELETE CASCADE,
    depends_on_id uuid NOT NULL REFERENCES task (id) ON DELETE CASCADE,
    PRIMARY KEY (task_id, depends_on_id),
    CHECK (task_id <> depends_on_id)
);

CREATE TABLE solve_run (
    id             uuid PRIMARY KEY,
    scenario_id    uuid        NOT NULL REFERENCES scenario (id) ON DELETE CASCADE,
    batch_id       uuid,
    label          text,
    status         text        NOT NULL,
    overrides      jsonb,
    input_snapshot jsonb       NOT NULL,
    task_order     jsonb,
    score          text,
    result         jsonb,
    error          text,
    started_at     timestamptz NOT NULL DEFAULT now(),
    finished_at    timestamptz
);
CREATE INDEX ON solve_run (scenario_id, started_at DESC);
CREATE INDEX ON solve_run (batch_id);
