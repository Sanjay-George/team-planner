-- Teams and task crews in whole people. "people_fte" is now the most people a team puts on a task at once, so values
-- in between round up: a crew of 1½ becomes up to 2. Team sizes round up the same way, so no crew exceeds its team.
UPDATE resource_group SET capacity_fte = ceil(capacity_fte) WHERE capacity_fte <> ceil(capacity_fte);
UPDATE task_demand SET people_fte = ceil(people_fte) WHERE people_fte <> ceil(people_fte);
