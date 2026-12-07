# Migrating from Camunda 7 to 8. What happens to payouts already in flight?

*What I learned by actually doing it, on a realistic system · [Polski](camunda-7-to-8-in-practice.pl.md)*

Camunda 7 Community Edition received its last release in October 2025. Enterprise customers are supported until
April 2030. So almost every team running Camunda 7 is now asking the same questions. Where do we go? And what
happens to the processes that are running right now, like a claim that has been waiting two weeks for an expert,
or a payment waiting for someone's approval?

Slides don't answer that, so I built the situation and went through it.

## The setup, in one paragraph

I built a small but realistic insurance claims system. Claims are handled on **Camunda 8**. The final step, paying
the customer, runs in a separate, older application on **Camunda 7**, written the way many Camunda 7 applications
in banks and insurers are written. That is a common real-world state: two engines side by side. They talk only
through Kafka messages. The claim sends "settled, please pay". The payment application answers "paid" or
"cancelled", and the claim closes.

Then I moved the payment process to Camunda 8 **while seven payments were in progress**. Some were waiting for a
treasury officer to approve a large amount. Others were waiting for a customer's corrected bank account. One of
them had already had a transfer rejected by the bank.

**Result:** all seven continued in Camunda 8 at exactly the step where they had stopped, with all their data. The
officer finished them in the new task list, the customers were paid and the claims closed. Nothing was lost,
nothing was paid twice and nobody had to redo work.

Here is what it took.

## 1. Decide where you are going before you plan how

There are three realistic destinations, plus staying where you are:

- **Camunda 8.** A new engine running as a separate cluster, not inside your application. You get scalability, a
  modern operations and task UI, and Camunda's roadmap, AI agents included. You rewrite the code around your
  processes. Self-managed production use requires an Enterprise license.
- **A Camunda 7 fork: Operaton (community) or CIB seven (backed by CIB software).** Both are Apache-licensed,
  already on Java 25 and Spring Boot 4, and run Camunda 7 code with little change. They are the cheapest way to
  keep getting security patches. Check who supports you and for how long: Operaton supports each release for
  about six months, and CIB seven's paid editions for 18.
- **Stay on Camunda 7 Enterprise until 2030.** Reasonable if the system is stable and will be replaced anyway.

A fork buys time. Camunda 8 is a change of architecture, and the rest of this article is about what that change
really means.

## 2. The official converter gives you a to-do list, not a migration

Camunda ships a Diagram Converter that rewrites Camunda 7 process models into Camunda 8 format. On my payment
process it produced 18 findings. Three were informational, ten said "converted, please review" and five said
"you have to do this yourself". It handled the mechanical work well: formats, simple conditions, retry settings.

What it left was everything where Camunda 7 called Java code directly from the model: a condition that asked a
Spring bean "does this amount need approval?", forms generated from the model, and an error message stored in a
variable. Two different calls ended up as the same task type, so the difference between them was silently lost.

**Takeaway:** run the converter on all your models early and treat its report as your backlog. It does not see
the code around the models, and that is where most of the work is.

## 3. The biggest change is invisible in the diagrams: you lose the shared transaction

In Camunda 7 the engine usually lives inside your application and shares its database transaction. When my
payment process booked a payout, the ledger entry, the outgoing message and the process state were saved
together or not at all. A lot of correctness came for free, and nobody noticed.

In Camunda 8 the engine is a separate server. It hands a step to your code, your code does the work and reports
back. If the report gets lost, the step is handed out again. So every step that changes something outside the
engine has to recognise a repeat, or you get a double booking, a duplicate message or a second bank transfer.

I made each step idempotent: every write is tied to the identity of the step, so a repeat finds its earlier
result, and the bank transfer carries a reference the bank recognises. One gap is harder to close, receiving the
"please pay" message and starting the payment exactly once, and I documented it rather than pretending it is
solved.

**Takeaway:** before anything else, list every process step that writes to a database or calls another system,
and ask "what happens if this runs twice?" That list is your real migration effort.

## 4. Running processes: what moves, what restarts, what does not move

Camunda's Data Migrator reads the Camunda 7 database and recreates each running process in Camunda 8, at the
same step and with the same data. For that to work, the steps in the new model must keep the same IDs as in the
old one. Inside those limits it worked exactly as advertised. Three things deserve attention:

- **Timers start again.** The "remind treasury after 48 hours" timer counted from the moment of migration. That
  is harmless for a reminder and wrong for a legal deadline; those need the remaining time carried over.
- **Settings that running processes depend on must move into the model.** The approval threshold was an
  application setting. Moved into a variable set at start, it would simply be missing in processes started by
  Camunda 7. It became part of the model.
- **"Undo" bookkeeping does not move.** This one would have caused a real error. Between "book the payout" and
  "make the transfer", Camunda 7 remembers that the booking can be reversed if the bank rejects the transfer.
  That memory is not migrated. A payment moved at that moment would, after a rejection, leave money booked that
  was never paid. The fix is simple once you know it: migrate only when no payment is in that window.

**Takeaway:** read the migrator's limitations against your models, then add your own preconditions to the
cutover. The tool can't know which states are dangerous for your business.

## 5. Run both engines side by side first, then the switch is boring

Because the two engines only ever exchanged messages, the claims side did not change at all when payments moved.
The switch itself became a short script:

1. Stop the old payment application. New "please pay" messages wait in Kafka.
2. Check the preconditions: nothing in a dangerous window, no unresolved errors.
3. Start the new application. It continues reading Kafka from exactly where the old one stopped.
4. Run the Data Migrator. The waiting payments appear in Camunda 8.

A payment reported after the switch went through the new application with no delay. The ledger of the payment
whose transfer had been rejected now tells one continuous story: booked and reversed by Camunda 7, booked again
by Camunda 8.

**Takeaway:** if your Camunda 7 processes share variables or call each other directly, replace that with a clear
contract (messages, events) *before* you migrate. Then you can move one process at a time.

## What this example does not cover

This is one process with a handful of running payments. That is enough to show the mechanics, but not the
hard parts of a large Camunda 7 estate:

- Hundreds of process versions, and many processes calling each other.
- Java delegates, Groovy or JavaScript scripts and custom engine plugins spread across the models.
- Years of history. Here only the running instances moved (the Data Migrator's runtime mode). The Camunda 7
  history stayed in the old database, which an auditor in a regulated company will ask about.
- Volume: how long the migration takes for tens of thousands of instances, and what fails along the way.
- Incidents and failed jobs at the moment of the cutover.

Most of the effort goes there. The method stays the same: the converter report as a backlog, side effects that
are safe to run twice, preconditions for the cutover, and a rehearsal on a copy of production data. The plan and
the estimate, though, have to come from your own inventory.

## A short checklist

- Choose the destination (Camunda 8, a fork, or staying) with license and support costs on the table.
- Put contracts between processes before moving any of them.
- Run the converter on everything; use the report as a backlog.
- Make every step with side effects safe to run twice.
- Find settings and states that running processes depend on; add preconditions to the cutover.
- Script the cutover and rehearse it on a copy of production data.

The whole system runs locally with one command: both engines side by side, then the migration. A short video
shows the switch end to end. If you are planning a Camunda 7 migration and want to compare notes, get in touch.

*Michal Rola*
