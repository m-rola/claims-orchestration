-- A step run again as a new job (an operator moving the token back, a recreated instance) has a new job key,
-- so the job key alone does not stop a second booking. One booking and one reversal per payment attempt.
-- Rows written by Camunda 7 keep payment_attempt NULL (NULLs do not conflict).
ALTER TABLE ledger_entry ADD COLUMN payment_attempt integer;
ALTER TABLE ledger_entry ADD CONSTRAINT ledger_entry_one_per_attempt UNIQUE (payment_id, payment_attempt, kind);
