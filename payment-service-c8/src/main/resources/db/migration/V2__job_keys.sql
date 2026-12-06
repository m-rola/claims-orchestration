-- Camunda 8 (M10): the engine is a remote cluster, so a step's database writes are no longer in the engine's
-- transaction. Jobs are delivered at least once; the job key makes a retried job write nothing twice.
-- Rows written by Camunda 7 keep job_key NULL (NULLs do not conflict).
ALTER TABLE ledger_entry ADD COLUMN job_key bigint UNIQUE;
ALTER TABLE payment_outbox ADD COLUMN job_key bigint UNIQUE;
