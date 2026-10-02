-- A scenario can have one what-if: a full copy that is edited and planned on its own.
ALTER TABLE scenario ADD COLUMN what_if_of uuid REFERENCES scenario (id) ON DELETE CASCADE;
CREATE UNIQUE INDEX scenario_what_if_of_key ON scenario (what_if_of);

-- The "+1 person per team" batches are replaced by the what-if; their runs carried capacity overrides.
DELETE FROM solve_run WHERE overrides IS NOT NULL OR batch_id IS NOT NULL;
ALTER TABLE solve_run DROP COLUMN overrides, DROP COLUMN batch_id, DROP COLUMN label;
