# pipeline/stage-engine

## MODIFIED Requirements

### Requirement: Gnome-initiated decision escalation
An executor SHALL be able to return DecisionNeeded instead of completing; the round is recorded
with its metrics and no attempt is burned. With an arbiter configured and budget remaining, the
engine SHALL consult it at its single NeedsDecision transition, record a decided verdict as a
decision and continue with the next round. Otherwise — no arbiter, cannot-decide, cannot-consult,
cap exhausted — it SHALL escalate at once, with any consult history in the report.
**Implements**: FR6 of add-stage-engine; FR4, FR5, FR6 of add-decision-arbiter

#### Scenario: Undecidable choice
- **WHEN** the executor returns DecisionNeeded on a stage that configures no arbiter
- **THEN** the outcome is Escalated(DecisionNeeded) and `attemptsUsed` is unchanged

#### Scenario: Decided verdict continues the stage
- **WHEN** a decision round is followed by a decided consult
- **THEN** the decision is durable on the branch with the stage's attempt-counter reset in the
  same commit, as a human decision's is, and the next round's prompt carries the decision

#### Scenario: cannot-decide escalates with analysis
- **WHEN** the arbiter returns cannot-decide
- **THEN** the task escalates DecisionNeeded as today, and the report
  carries the arbiter's reason beside the gnome's question

### Requirement: Human decisions as pass-through context
`TaskContext.decisions` SHALL be a chronological list of decisions (optional stage/author/time)
passed verbatim to executor and judge requests, filtered to the records whose scope covers the
current work (task-scoped always; stage- or item-scoped only within their stage or item), with
superseded records excluded; the engine SHALL never interpret them. Resume adjustments (attempt
reset, position moves) are the caller's state manipulation.
**Implements**: FR7 of add-stage-engine; FR4 of harden-task-branch-contract; FR9 of add-decision-arbiter

#### Scenario: Decision-carrying resume
- **WHEN** a run starts with a decision appended and `attemptsUsed` reset by the caller
- **THEN** the executor request contains every decision in scope and execution proceeds from the recorded stage

#### Scenario: Decision and reset are inseparable
- **WHEN** a crash freezes state between a human decision being recorded and the next run starting
- **THEN** the recorded state carries the decision and the attempt-counter reset together, and the resumed run sees both or neither

#### Scenario: Out-of-scope decision not injected
- **WHEN** a stage-scoped decision from an earlier stage exists
- **THEN** later stages' prompts do not carry it

#### Scenario: Superseded decision excluded
- **WHEN** a decision record is referenced by a later record's supersedes
  field
- **THEN** only the superseding record is injected

### Requirement: One failure-class mapping
The mapping from a result's status to attempt accounting and escalation SHALL be made in one
engine component: `quality` burns an attempt; `infrastructure` burns none and escalates
`CannotExecute`, the engine issuing no request again; `limit` burns none and escalates
`BudgetExhausted` naming the bound; `pending` for a role the engine cannot poll is
`infrastructure`. Adapters SHALL NOT decide a class.
**Implements**: FR7, G4, M2 of define-executor-contract; FR12 of add-decision-arbiter

#### Scenario: Executor outcome table verified
- **WHEN** each status and class is produced by a fake executor
- **THEN** the engine's accounting matches the table (data-driven spec, one row per case)

#### Scenario: Budget exhausted is its own escalation
- **WHEN** a round returns `failed/limit` naming the token bound
- **THEN** the outcome is `Escalated(BudgetExhausted)` carrying the bound, `attemptsUsed` is
  unchanged and the round is recorded with its usage

### Requirement: Verify chain runs through the executor contract
The engine SHALL run every `builtin`, `command` and `external` check through the executor
contract in role `verdict`: the same registry, result shape and outcome classifier as stage
rounds. `EnginePorts` SHALL expose no `BuiltinCheckRunner`, `CommandCheckRunner` or
`ExternalCheckClient`; `JudgeVoter` remains until the agent dialect migrates.
**Implements**: FR1, FR2, G1 of migrate-verify-to-executor-contract; FR12 of add-decision-arbiter

#### Scenario: Ordered fail-fast is preserved
- **WHEN** a stage declares three checks and the second fails
- **THEN** the third is not started and the round records the first two results in order

#### Scenario: Check infrastructure failure burns no attempt
- **WHEN** a verdict executor returns `failed/infrastructure`
- **THEN** the check is cannot-verify, the attempt counter is unchanged and the task escalates;
  the request was issued again only as the `executor/infrastructure-retry` capability states
