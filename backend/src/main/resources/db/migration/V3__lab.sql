-- Engineering Lab: bounded experiments against a throwaway event. Results outlive the event they were measured on.
CREATE TABLE lab_runs (
    id             uuid PRIMARY KEY,
    event_id       uuid,
    status         text        NOT NULL CHECK (status IN ('RUNNING', 'PASSED', 'FAILED', 'STOPPED', 'BROKEN')),
    stop_requested boolean     NOT NULL DEFAULT false,
    started_by     uuid        NOT NULL,
    config         jsonb       NOT NULL,
    environment    jsonb       NOT NULL,
    result         jsonb,
    note           text,
    started_at     timestamptz NOT NULL,
    heartbeat_at   timestamptz NOT NULL,
    finished_at    timestamptz
);
-- One experiment at a time across every instance.
CREATE UNIQUE INDEX lab_runs_one_running_ux ON lab_runs ((true)) WHERE status = 'RUNNING';
CREATE INDEX lab_runs_started_ix ON lab_runs (started_at DESC);

CREATE TABLE lab_samples (
    run_id uuid  NOT NULL REFERENCES lab_runs (id) ON DELETE CASCADE,
    n      int   NOT NULL,
    data   jsonb NOT NULL,
    PRIMARY KEY (run_id, n)
);
