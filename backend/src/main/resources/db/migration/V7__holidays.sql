-- Days nobody works besides weekends, per plan: [{"from": "2026-12-21", "to": "2027-01-01", "name": "Christmas"}].
ALTER TABLE scenario ADD COLUMN holidays jsonb NOT NULL DEFAULT '[]';
