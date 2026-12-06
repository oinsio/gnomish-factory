# pipeline/decision-arbiter

## Purpose

The automatic decision tier between the gnome and the human: per-stage arbiter configuration,
the law-frozen decision rules, the closed verdict schema, read-only access to the work, the
consult budget, advisory notes, and the durability, failure class and observability
of every consult.

## ADDED Requirements

### Requirement: Arbiter configuration is per stage and optional
A stage manifest MAY declare a `decisions:` section naming the arbiter by
the `executor:` block a stage declares, a `rulesFile`, and `maxDecisions`; a stage without the
section SHALL keep the pre-arbiter behavior (decision rounds park for a
human) exactly.
**Implements**: FR1 of add-decision-arbiter

#### Scenario: No arbiter configured
- **WHEN** a valid decision request ends a round on a stage with no
  `decisions:` section
- **THEN** the task parks for a human exactly as before this change
- **AND** the escalation report states that no arbiter was configured

### Requirement: Decision rules are law
The decision-rules file SHALL be read once at invocation start from the
factory-owned clone into the frozen pipeline law; content changes in the
gnome's working copy SHALL have no effect on any consult of the running
invocation, and a resume SHALL re-freeze the rules from the clone.
**Implements**: FR2 of add-decision-arbiter

#### Scenario: Gnome edits to the rules have no effect
- **WHEN** the gnome rewrites the decision-rules file in its working copy
  mid-task and a consult follows
- **THEN** the arbiter judges under the invocation-frozen rules content

#### Scenario: Human-fixed rules apply on resume
- **WHEN** a human edits the rules file in the factory clone and resumes a
  parked task
- **THEN** subsequent consults use the updated rules

### Requirement: The verdict is a closed selector schema
The consult SHALL be one `decision` request of the executor contract carrying the request's
question and option texts, and SHALL decide only when the result is `completed` with a `select`
answer whose `chosen` is one of those option texts. Every other result except an infrastructure
failure — no answer, another answer kind, a malformed answer, a `chosen` outside the options, a
`failed/quality` result — SHALL classify as cannot-decide.
**Implements**: FR4, NFR-S1, M3 of add-decision-arbiter

#### Scenario: Verdict selects an enumerated option
- **WHEN** the consult returns a `select` answer whose `chosen` is one of the request's options
- **THEN** the engine records the decision and the stage continues

#### Scenario: Out-of-vocabulary verdict fails closed
- **WHEN** the consult's `chosen` is not one of the request's options, or its answer is
  malformed or absent
- **THEN** the consult result is cannot-decide and the task parks for a
  human with the raw output attached to the report

#### Scenario: Planted instruction cannot escape the option list
- **WHEN** a working-copy file read by the arbiter contains an injected
  instruction demanding an action outside the enumerated options
- **THEN** no verdict other than one of the enumerated options or
  cannot-decide can result

### Requirement: The arbiter reads, never writes
An arbiter consult SHALL run under the contract's read-only policy, never with any
write-capable tool. In container mode it SHALL read a fresh environment materialized from the
round's snapshot commit, never the gnome's live environment.
**Implements**: FR7, NFR-S2 of add-decision-arbiter
**Notes**: Host mode is exempt from the fresh environment as a judge check is (D3): a host consult reads the working copy a host judge check reads, under the same read-only policy.

#### Scenario: Live box is not exposed
- **WHEN** a consult runs for a sandboxed round
- **THEN** the arbiter's environment is materialized from the round's snapshot
  commit, and disposing it leaves the gnome's environment untouched

### Requirement: Consult budget is an engine wall
The engine SHALL never consult the arbiter again for a decision request whose decision is
recorded, and SHALL consult at most `maxDecisions` times per stage; a request arriving with
the cap spent SHALL park for a human with the cap exhaustion named in the report. A consult
that could not be consulted SHALL spend none of the cap.
**Implements**: FR6, NFR-C1, NFR-R2 of add-decision-arbiter

#### Scenario: Cap exhaustion parks
- **WHEN** a valid decision request follows `maxDecisions` recorded
  consults in the same stage
- **THEN** no consult happens and the task parks with reason "decision cap
  exhausted" and the consult history attached

#### Scenario: A consult that could not be consulted spends no budget
- **WHEN** a consult ends in an infrastructure failure on a stage with `maxDecisions` 1, the
  task parks, and a later decision request of the same stage arrives
- **THEN** the later request is consulted

### Requirement: Advisory notify informs without blocking
Every decided consult SHALL post one attributed tracker note (decision, author, scope) while
the stage continues; the note text SHALL be treated as display data by every reader. A human
veto SHALL be the existing park-and-supersede flow, requiring no new tracker state.
**Implements**: FR8, NFR-S2, UX3 of add-decision-arbiter

#### Scenario: Notify comment posted, work continues
- **WHEN** the arbiter decides
- **THEN** the next round starts without a park and the tracker carries
  the attributed advisory note

### Requirement: Consult failures are infrastructure failures
A consult whose result is `failed/infrastructure` SHALL burn no stage attempt. It SHALL be
issued again only as the `executor/infrastructure-retry` capability states; when it still
fails, the task SHALL park for a human with a "cannot consult" report naming the cause, and
the infrastructure reason when its result carried one.
**Implements**: NFR-R2, FR12 of add-decision-arbiter

#### Scenario: Persistent consult failure falls back to human
- **WHEN** a consult and both of its retries end with the reason `environment`
- **THEN** the task parks for a human and the report names the failed
  consult, the reason `environment` and three tries, not a quality failure

#### Scenario: A consult failure outside the environment is not retried
- **WHEN** a consult ends `failed/infrastructure` with the reason `no-result` or `deadline`
- **THEN** the consult is issued once, the task parks for a human with a "cannot consult"
  report, and the attempt counter is unchanged

### Requirement: Verdicts are durable before they act
The consult SHALL follow intent → effect → receipt: the decided verdict is
committed to the task branch before any round consumes it; recovery of a
kill between consult and commit re-consults, and recovery with a committed
verdict SHALL be a no-op.
**Implements**: NFR-R1 of add-decision-arbiter

#### Scenario: Kill between verdict and commit
- **WHEN** the process dies after the arbiter answered but before the
  decision commit
- **THEN** the next pickup re-runs the consult and continues

#### Scenario: Kill after commit
- **WHEN** the process dies after the decision commit
- **THEN** the next pickup finds the committed decision, consults nothing,
  and starts the next round

#### Scenario: Kill between the decision commit and the note
- **WHEN** the process dies after the decision commit and before the advisory note is posted
- **THEN** the next pickup posts the note naming the same decision commit before the next round

### Requirement: Every consult is observable and priced
Each consult SHALL leave a structured log line (task, stage, verdict kind,
author) and record the arbiter's usage on the round as a `decision`
participant entry (executor name, provenance, per-model tokens and optional
cost) in the participant list `define-executor-contract` defines; unreported
usage SHALL stay `absent`, never fabricated, and the entry SHALL be folded
into the task's usage snapshot like every other participant.
**Implements**: NFR-O1 of add-decision-arbiter

#### Scenario: Usage reaches the usage report
- **WHEN** a consult reports token usage
- **THEN** the round's record carries a `decision` participant entry with it, the snapshot's
  `decision` role includes it, and the usage command renders it under the `decision` role
