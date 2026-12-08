-- M4 step 8: Q&A evaluation runs record themselves like retrieval runs (ADR-0011). Widens V6's mode check; the
-- review summary mode writes no row. config then holds the retrieval config, the answer settings, the chat model and
-- the pricing; metrics the QA summary.
ALTER TABLE evaluation_run DROP CONSTRAINT evaluation_run_mode_check;
ALTER TABLE evaluation_run ADD CONSTRAINT evaluation_run_mode_check CHECK (mode IN ('RETRIEVAL', 'QA'));
