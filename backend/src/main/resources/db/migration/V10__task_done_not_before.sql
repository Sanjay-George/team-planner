-- A task can be done (no longer planned, in the plan and all its scenarios) and have its own "not before" date.
ALTER TABLE task ADD COLUMN done boolean NOT NULL DEFAULT false;
ALTER TABLE task ADD COLUMN earliest_start date;
