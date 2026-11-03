-- A team's size can change over time: [{"from": "2027-01-04", "size": 3}] means 3 people from 4 Jan 2027 on.
ALTER TABLE resource_group ADD COLUMN size_changes jsonb NOT NULL DEFAULT '[]';
