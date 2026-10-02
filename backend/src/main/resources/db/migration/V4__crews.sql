-- Fixed crews: each team works on a task with a set number of people, in steps of ½, from start to finish.
ALTER TABLE task_demand RENAME COLUMN max_alloc_fte TO people_fte;
UPDATE resource_group SET capacity_fte = round(capacity_fte * 2) / 2 WHERE capacity_fte * 2 <> round(capacity_fte * 2);
UPDATE task_demand SET people_fte = greatest(0.5, round(people_fte * 2) / 2) WHERE people_fte * 2 <> round(people_fte * 2);
UPDATE task_demand d SET people_fte = g.capacity_fte
FROM resource_group g
WHERE d.group_id = g.id AND d.people_fte > g.capacity_fte AND g.capacity_fte >= 0.5;

-- How much of a task's work can be split between people, in percent: the scenario's default and a task override.
ALTER TABLE scenario ADD COLUMN parallel_pct smallint NOT NULL DEFAULT 80 CHECK (parallel_pct BETWEEN 0 AND 100);
ALTER TABLE task ADD COLUMN parallel_pct smallint CHECK (parallel_pct BETWEEN 0 AND 100);
