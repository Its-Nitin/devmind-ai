-- M5 step 12: impact evaluation runs record themselves like retrieval and Q&A runs (ADR-0011). Widens V9's mode
-- check; the impact review summary mode writes no row. config then holds the dataset's target and commits, the chat
-- model and the pricing; metrics the impact summary. Impact datasets have no split, so their runs record ALL.
ALTER TABLE evaluation_run DROP CONSTRAINT evaluation_run_mode_check;
ALTER TABLE evaluation_run ADD CONSTRAINT evaluation_run_mode_check CHECK (mode IN ('RETRIEVAL', 'QA', 'IMPACT'));
