-- Optional deadline per task; missing it counts like a missed project deadline.
ALTER TABLE task ADD COLUMN deadline date;
