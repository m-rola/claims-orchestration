-- One PostgreSQL instance, three databases:
--   camunda - Camunda 8 secondary storage (read by Operate and Tasklist)
--   claims  - the claims service's own data (claims, outbox)
CREATE USER camunda WITH PASSWORD 'camunda';
CREATE DATABASE camunda OWNER camunda;

CREATE USER claims WITH PASSWORD 'claims';
CREATE DATABASE claims OWNER claims;

-- payments - Camunda 7 engine tables, ledger and outbox of the payment service (one transaction for all)
CREATE USER payments WITH PASSWORD 'payments';
CREATE DATABASE payments OWNER payments;
