-- One-off events that happened on this database, such as 'sample-seeded' (the first-start sample plan was added).
CREATE TABLE app_flag (
    name   text PRIMARY KEY,
    set_at timestamptz NOT NULL DEFAULT now()
);
