# 0002 — AI reads the estimate and recommends; replay by default

Status: accepted · 2026-12-05

## Context

An AI model can read a repair estimate faster than an adjuster, but a claims decision must stay
explainable, repeatable and cheap to test. A demo and CI cannot depend on a paid API key.

## Decision

- The model **extracts facts** (workshop, items, total) and gives exactly two judgments: does the damage
  match the description, does the document look altered. It never calculates.
- **Code turns the extraction into signals** (`EstimateSignals`): total vs declared amount (5% or 50 PLN),
  items vs total, currency, plus the two judgments.
- **The routing DMN decides**: any signal sends the claim to an adjuster. The AI can stop a fast track,
  never approve one.
- A model failure is a signal (`AI_UNAVAILABLE`), not an incident: the claim continues to a person.
- A gap in the answer is a signal too (`INCOMPLETE_READING`: a judgment, the currency, the items or an item's
  amount is missing), and so is an amount no repair estimate could show (`AMOUNT_IMPLAUSIBLE`: a total of zero or
  less, any amount beyond 10 million PLN). Silence is not a "no": without a signal the claim would be fast tracked.
- Only covered claims reach the AI step, so rule-based declines cost nothing.
- **Replay mode is the default**: answers recorded per document (SHA-256) in `ai-replay/`. Live mode
  (`CLAIMS_AI_MODE=live`) calls a vision model through Spring AI and can save new recordings
  (`CLAIMS_AI_RECORD_DIRECTORY`).

## Consequences

- Tests and the demo are deterministic, offline and free.
- The sample recordings shipped with the repository are hand-written fixtures, labelled as such in their
  `model` field, until they are re-recorded against a real model.
