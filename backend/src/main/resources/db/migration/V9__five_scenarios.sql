-- A plan can have up to five scenarios, numbered 1 to 5.
ALTER TABLE scenario DROP CONSTRAINT scenario_slot_check;
ALTER TABLE scenario ADD CONSTRAINT scenario_slot_check
    CHECK ((what_if_of IS NULL) = (slot IS NULL) AND (slot IS NULL OR slot BETWEEN 1 AND 5));
