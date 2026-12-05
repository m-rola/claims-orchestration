# 0001 — Money in process variables is a whole number of grosze

Status: accepted · 2026-12-05

## Context

Zeebe stores variables as MessagePack. A `BigDecimal` written by a job worker becomes a floating-point
number: 950.00 PLN comes back as `950.0`, and amounts that are not exactly representable in binary
floating point (e.g. 0.10) lose precision. Camunda 7 stored typed Java values, so this is a real
difference teams meet when they migrate.

## Decision

Every amount in a process variable, DMN table or form output mapping is a `long` number of grosze,
with a `Minor` suffix: `estimatedAmountMinor`, `deductibleMinor`, `approvedCostMinor`, `settlement.amountMinor`.

- The REST API takes PLN with two decimals and converts with `Money.toMinor` (exact, throws on fractions of a grosz).
- DMN thresholds are in grosze: `<= 500000` is 5,000 PLN.
- Forms ask for PLN; the user task output mapping converts: `round half up(approvedCostPln * 100, 0)`.

## Consequences

- No rounding drift between workers, decisions and Operate.
- DMN tables are slightly harder to read; each table states the unit in its input label and comment.
