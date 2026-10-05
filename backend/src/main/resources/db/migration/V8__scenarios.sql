-- A plan can have up to three scenarios, numbered 1 to 3. The number gives a scenario its colour and never changes,
-- so deleting one doesn't renumber the others.
DROP INDEX scenario_what_if_of_key;
ALTER TABLE scenario ADD COLUMN slot smallint;
UPDATE scenario SET slot = 1 WHERE what_if_of IS NOT NULL;
UPDATE scenario SET name = 'Scenario 1' WHERE what_if_of IS NOT NULL AND name = 'Scenario';
CREATE UNIQUE INDEX scenario_what_if_of_slot_key ON scenario (what_if_of, slot);
ALTER TABLE scenario ADD CONSTRAINT scenario_slot_check
    CHECK ((what_if_of IS NULL) = (slot IS NULL) AND (slot IS NULL OR slot BETWEEN 1 AND 3));
