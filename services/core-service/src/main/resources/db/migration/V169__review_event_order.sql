-- Events written in one transaction (Tự làm then Nộp kết quả, a hand-in then its automatic pass) took the same now()
-- and came back in random order. Each event now takes the clock at its own insert, so the log reads in the order done.
ALTER TABLE work_task_review_events ALTER COLUMN created_at SET DEFAULT clock_timestamp();
