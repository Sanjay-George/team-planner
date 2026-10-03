-- B can leave projects and tasks out, to see what fits without them. A plan never sets these.
ALTER TABLE project ADD COLUMN excluded boolean NOT NULL DEFAULT false;
ALTER TABLE task ADD COLUMN excluded boolean NOT NULL DEFAULT false;
