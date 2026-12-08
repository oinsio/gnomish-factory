# Design: add-subscription-limit-gate

## Context

Driven by FR1–FR16 and the NFRs of this change's proposal; see its "Why" for the two wrong ends a
limit-shaped stream has today. What shapes the approach, each read in code on 2026-12-06:

- The CLI's typed signal exists and is dropped: `StreamJsonLine` binds no `is_error` and no
  `rate_limit_event`, `StreamJsonEventMapper.toEvent` skips an unknown line type, and
  `ClaudeDialect.status` returns `Completed` for any subtype that does not start with `error_`.
- The engine has one road for "this round failed, and it is not the task's fault and not a
  verdict": `FailedRoundGate` raises `RuntimeDiskRefusedException` after a failed round and
  before it is recorded; six sites pass it by type today — four `catch` clauses
  (`RoundExecution`, `VerifyOrchestrator`, `AgentCheckBinding`, `ProgramCheckBinding`), the
  `instanceof` arm of `SandboxCheckEnvironmentSource` and the multi-catch of
  `TakeDispositionResume`; `ClaimedRunFailureDispatch` turns it into
  `TakeResult.OperatorPreconditionUnmet` with a plain release. The catch-alls
  `ProgramStageExecutor.inRound` and `DecisionTransition.consult` catch every `RuntimeException`
  and have no such rethrow; they gain it in task 4.1.
- On the `add-decision-arbiter` branch the infrastructure reason is a field of the contract's
  result only; the engine's `ExecutionResult.Failed` carries class, reason text and details.
- `DaemonConditions` is the daemon's only condition holder: in memory, per process, opened by a
  typed operator-precondition refusal, closed only by a passing probe (`serve/factory-serve`,
  "An open condition is probed by its own check").
- The tracker port has sixteen operations and writes comments and labels only: no code creates,
  edits or closes an issue. `listOpen` lists every open issue wearing the needs-human label.
- `describe` runs inside a claimed run, in the task's environment; the Claude entry's answer is
  assembled from constants. No code can name the provider account a CLI runs under.
- A ready task is skipped by a recorded fact in one place, `FeedPolicy.selectClaimCandidates`
  (abort backoff), mirrored by the board's `EligibilityPolicy`; returned tasks go first.

The external facts (what the CLI writes, what other agent CLIs write) are from the 2026-12-06
research: the event is `{"type":"rate_limit_event","rate_limit_info":{"status":"rejected",
"resetsAt":<epoch seconds>,"rateLimitType":"five_hour"|"seven_day"|"seven_day_<family>"}}`,
declared in the vendor's SDK types since CLI 2.1.45; the result line is `subtype: "success"`,
`is_error: true`, exit code 0 in two pasted transcripts. Only this CLI and one other give a
machine-readable reset time, so the time is optional everywhere below.

## Goals / Non-Goals

**Goals:** the proposal's G1–G5, by rules a reader can hold in their head: a hold is a fact of an
account; it is written once, in the tracker; who it concerns waits, who it does not concern
works.

**Non-Goals:** the proposal's NG1–NG14. At design level also: no new task state, no change to
the daemon conditions of ADR 0019, no in-memory gate that outlives a feed cycle.

## Decisions

**D1 — The limit is read from the typed event, never from text.** (FR1, FR2, NFR-S1)
`StreamJsonLine` binds `is_error`, the top-level `error` category and `rate_limit_info`; the
dialect keeps the last rate-limit event whose status is `rejected`. `ClaudeDialect.status` gains
one variant of `RoundStatus`, a provider hold carrying reason, optional reset instant and model
scope, and returns `Broken` for a result line with `is_error: true` that no hold explains. The
scope is derived from `rateLimitType`: `seven_day_<family>` covers `<family>`; every other type,
and an absent one, covers all models. The billing category of the top-level `error` maps to
`credit`. *Rationale:* the wording changed at least five times and prints a local wall-clock
time; the event is a declared type with an epoch. *Alternative zero:* no recognition, and let the
round time out — the round is not slow, it is rejected in under a second, so nothing bounds the
attempts it burns. *Alternative rejected:* parsing "resets 3pm" as a fallback — a wrong time is
worse than no time, which D6 already handles.

*Measured (task 1.2, 2026-12-08, Claude Code 2.1.337).* No API key with an exhausted balance
could be exhausted for the measurement, so the billing mapping is taken from the vendor's declared
error list: the Agent SDK's `SDKAssistantMessageError`
(https://code.claude.com/docs/en/agent-sdk/typescript) names `'billing_error'` as the assistant
message's `error` value, beside `'rate_limit'` ("a 429 against your quota") and `'server_error'`;
the API's own list (https://docs.claude.com/en/api/errors) gives `billing_error` as the 402 type.
The `credit-billing` scenario and the mapping of task 3.2 stand as written. The same reference
declares `SDKRateLimitEvent.rate_limit_info` with `status`, `resetsAt` and `errorCode`
(`credits_required` on a subscription whose included usage is exhausted) but not `rateLimitType`;
the recorded transcripts under `adapters/agent/src/test/resources/stream-json-reference/` carry
`rateLimitType` (`five_hour`) on every event, so the field is real but undeclared, and its absence
reads as a scope covering all models, as above.

**D2 — The contract names the hold; an executor may report it.** (FR3) `InfrastructureReason`
(introduced by `add-decision-arbiter`, D13) gains `QUOTA("quota")` and `CREDIT("credit")`.
`ExecutorResult` gains two optional components read only beside those reasons: the reset instant
(epoch seconds on the wire) and the model scope (a list of model-family words; empty or absent
means every model). Unlike `environment`, both reasons are accepted from an executor's own
result file: the executor is the only component that can see its provider's answer. A scope
entry covers a configured model id that equals it or contains it as a `-`-delimited segment
(`opus` covers `claude-opus-5-5`); the match has one owner in `:domain`. *Rationale:* the
vocabulary was made closed and extensible for exactly this consumer (D13 there rejected a
boolean for it). *Alternative rejected:* a fifth status or a fourth failure class — the status
taxonomy is a sync pair across `:domain` and the contract, and a hold changes nothing a reader
of the status needs: the request failed and may not be issued again here.

**D3 — A hold leaves the round as a typed refusal, through one road.** (FR4, NFR-R3) A provider
hold ends the run the way the runtime-disk condition does: a typed exception raised before the
round is recorded, passed through every catch-all by type, classified once in
`ClaimedRunFailureDispatch`. It is raised by one owner, at the single mapping of a contract
result into an engine result, when the result's reason is `quota` or `credit`. The pass-through
sites task 4.1 lists, `ProgramStageExecutor.inRound` and `DecisionTransition.consult` among them, pass one common supertype of the two refusals, in
`:domain`, instead of one concrete type each: this is the second refusal of the kind, and the
rule of two extracts it. *Rationale:* the road exists, is specified and has kill-point specs
(`FailedRoundDiskResumeSpec`); a failed round that is not recorded resumes under the same
attempt number. *Alternative rejected:* a new `TaskOutcome` returned by the engine — every
reader of the outcome (the persistence pair, the terminal render, the four resume twins) would
gain an arm for a state that is by definition not the task's. *Alternative rejected:* carrying
the reason into `ExecutionResult.Failed` — it would make `:domain` the reader of a vocabulary D13
of `add-decision-arbiter` kept out of it, for one consumer that needs to leave the engine anyway.

**D4 — The run's result is its own variant, with exit 17.** (FR14, UX4)
`TakeResult.ProviderHeld(reason, condition)` joins the sealed set; the five exhaustive switches
(`TakeExitCodeMapper`, `TakeResultDescription`, `TaskSummaryAssembler`, `SlotOutcomeLog`,
`RunSummaryAccumulator`) gain an arm, and it writes no ledger outcome line, as the two released-claim variants do not.
`take` and `run` exit 17. *Alternative rejected:* `OperatorPreconditionUnmet` with a new
`DaemonConditionKind` — `DaemonConditions.report` would open an in-memory condition that only a
passing probe closes, and D6 has no probe. *Alternative rejected:* exit 8 — its meaning is "the
operator fixes it, a retry will not"; a hold usually ends by itself.

**D5 — The hold is recorded once, as a condition task in the tracker.** (FR5, FR10, FR12, G3,
G5) A condition task is a tracker item the factory writes: its record names the executor, the
account, the reason, the model scope, the reset instant, the strike count, the instance that
wrote it and when. Its key is the pair (executor name, account name). The account is
`factory.provider-accounts.<executor name>` when the operator set it and `default` otherwise;
no value derived from a credential is ever written. The tracker is the factory's coordination
medium, so a record there is durable across restarts, shared by instances and editable by a
human with the tool they already use. *Alternative zero:* no record — each instance learns the
hold from its own rejected round and forgets it on restart; cost per instance per restart is one
claimed and released task per slot, and a human has no way to end the hold. *Alternative
rejected, steelmanned:* a waiting state on each stopped task, with the reason and time written
on the task. It makes the wait visible on the task and needs no account name. It breaks on the
fact's owner: N tasks carry N copies of one account's state, a manual reset makes all of them
stale at once, and the instance still needs to know "my account is held" to keep from
re-claiming — so the per-task record adds copies without removing the account-level question.
What is borrowed from it: the note on the task (NFR-O2) and the held fact of D7.
*Alternative rejected:* an in-memory daemon condition (the placeholder's direction) — it cannot
be ended from the tracker, is lost on restart, and is unknown to the second instance of the same
account.

**D6 — In force by time or by a human; no probe.** (FR6, FR10, FR11, NFR-C1, NFR-R4) A condition
is in force for a factory when it is open, its executor is one the factory's own pipeline
declares, its account equals the factory's account for that executor, and one of: its reset
instant plus a fixed margin of 60 s is in the future; it has no reset instant; it has called a
human. Once the time has come the condition stays open and stops holding; the first round it
covers decides: a completed round closes it (at any time — before its time only an explicit
`take <ref>` can start one, D8), a hold updates it with the new time and adds a strike. A
strike is added only when the time being replaced has come, so several slots reporting the same
rejection count once. At three strikes the condition calls a human — the tracker's needs-human
state on the condition task — and is in force until a human closes it. Closing by a human at any
time ends it. *Rationale:* the operator's constraint is that no request is made to learn whether
a hold has ended; the only trial is real work at a moment a record justifies. *Alternative
rejected:* periodic trial claims before the time — the operator rejected interval requests as a
risk to the account. *Alternative rejected:* closing the condition at its time — the weekly
limit often stands behind the five-hour one, and a closed record would be re-created with the
strike count lost.

**D7 — Two holds, one rule each.** (FR7, FR8, FR9, NFR-C1) A condition covering every model, in
force, holds every autonomous claim: `serve` and bare `take` claim nothing. Any condition in
force is consulted before a round starts — a stage round, an executor check, a consult: when it
covers the round's executor, account and configured model, the round is not started, the run
ends as D3 states, and the task is marked as held by that condition. A ready task held by a
condition in force for this factory is skipped; for any other factory it is an ordinary returned
task, taken first. A round whose model is not configured is covered only by an all-model
condition. *Rationale:* the claim hold keeps a fresh task from being claimed, materialized and
released for nothing; the round hold is what lets a stage on another model, or on another
provider, run on. *Alternative rejected:* the claim hold alone, for any open condition — the
operator rejected it: a weekly limit on one model would idle stages that use another.
*Alternative rejected:* the round hold alone — every fresh task would be claimed and released
once per condition, each release costing a claim TTL.

**D8 — Explicit `take <ref>` consults nothing.** (FR13) The operator named the task; that is
their statement that the hold is over. The run starts its rounds without the gate of D7, and a
hold a round meets is recorded as any other, and a covered round that completes closes the
condition for every task it held: one success is the proof for all. *Alternative rejected:* refusing with the
condition's text — the operator would have to close the condition task first, a second action
for one intent.

**D9 — A condition task is never a task.** (FR15) Every task reading of every adapter excludes
condition tasks: the ready and open listings, the single-task fetch, the claim. On GitHub the
needs-human label on a condition task is the same label a parked task wears — the operator's
existing filter shows it — and the open listing drops it by the condition label, so it counts
against no WIP limit and reaches no reaper. *Alternative rejected:* a separate label for a called
human — two labels with one meaning for the person who must act.

**D10 — Recording is constructive first, and needs no winner.** (NFR-R1, NFR-R2) Sequence of the
instance that meets a hold: (1) record the condition — create it, or update the open one of the
same key; (2) mark the task as held, with the note; (3) release the claim. The tracker offers no
compare-and-swap on "the one open condition of a key", so two instances may each create one.
That is not a race to win: every reader folds the open conditions of one key into one (the latest reset instant, the highest strike count, a called human if any called, the union
of the model scopes), and every close
closes all of them. The kill windows and the writers' table are below. *Alternative rejected:* a
stable-key idempotent create (the shape `add-tracker-task-hierarchy` specifies for subtasks) —
GitHub has no unique key on issues; the search-then-create it would be built from has the same
window, and the fold makes the window harmless.

**D11 — One read per feed cycle; a run reads before a round.** (NFR-P1, NFR-O1) The feed lists
the open conditions once per cycle and keeps the folded view for that cycle; a claimed run reads
them before each round through the same owner. An instance writes one WARN when a condition
first holds it and one INFO when none does any longer, through the repeat suppressor.
*Alternative rejected:* reading only when a round was rejected — the second instance of the
account would learn the hold by its own rejected round, which is the request D6 exists to avoid.

**D12 — Usage of the cut round is logged, not recorded.** (FR4) A round that is not recorded
writes no participant entry on the branch; its usage reaches the round's log and ledger line, as
it does for a round the runtime-disk gate refuses. *Rationale:* recording the round is what
would burn the attempt or write a stop. *Alternative rejected:* a recorded round with a new stop
kind — it is a new branch shape with its own recovery owner, for a number that is already
logged.

### Flow

```mermaid
sequenceDiagram
    participant S as Slot (account A)
    participant T as Tracker
    participant F as Feed of another instance (account A)
    participant G as Feed of an instance (account B)
    S->>S: round answers quota, until 15:00
    S->>T: record condition (executor, A, until 15:00)
    S->>T: mark task as held, note
    S->>T: release claim
    F->>T: list conditions
    F->>F: in force for A: claim nothing
    G->>T: list conditions
    G->>G: not its account: claim the returned task
```

### Condition lifecycle

```mermaid
stateDiagram-v2
    [*] --> Holding: a round met a hold
    Holding --> Due: its time has come
    Holding --> [*]: a human closes it
    Due --> [*]: a covered round succeeds
    Due --> Holding: a covered round meets a hold (strike +1)
    Due --> CalledHuman: third strike
    CalledHuman --> [*]: a human closes it
```

A condition with no reset instant is `Holding` until a human closes it; it never becomes `Due`
and counts no strike.

### Kill windows (crash-consistency.md, items 1–3)

| Killed after | Frozen state | Shape | Recovery |
|---|---|---|---|
| the round's rejection, before step 1 | task `Working`, claim beating stops, no condition | a stale claim — the `claim-heartbeat` capability's | the reaper returns the task; the next round meets the hold and records it |
| step 1, before step 2 | condition open, task `Working`, unmarked | the same stale claim | the reaper returns it; a same-account factory is held by the claim hold or the round hold of D7, which marks it |
| step 2, before step 3 | condition open, task marked, `Working` | the same stale claim | the reaper returns it; it is skipped while the condition is in force |
| a close of several folded conditions, part-way | some conditions of the key still open | an open condition whose time has come | the next successful covered round closes what is open; a human's close is repeated by the factory for the rest of the key |

No window freezes a branch shape of its own: the round is not recorded (D3), so the branch is at
the shape the round's start left, which the `task-branch-contract` capability already names.

### Writers from different processes (lock-scope.md)

| Step | Lock it takes | What decides |
|---|---|---|
| create a condition | none | nothing: duplicates are equal records, folded by every reader |
| update a condition's record | none (last write wins) | the fold takes the latest time and the highest strike count across the key, so a lost update is repaired by the next report |
| close a condition | none (idempotent) | closing a closed one is a no-op |
| mark a task as held | the task's claim: only its holder writes | the claim |

No step has a compare-and-swap behind it and none needs one. Race spec:
`ConditionRecordRaceSpec`, two recorders of one key on real threads against the in-memory
adapter and the GitHub stand-in, asserting one folded view and that one close ends both.

## Single-owner mechanisms (mandatory)

| Owner | Value (type) | Requires | Consumers | Old way removed | Enforced by |
|---|---|---|---|---|---|
| The dialect's hold reading (D1) | `RoundStatus.ProviderHold` | the round's parsed events | `AgentRound` through `RoundJudgement` | the subtype-only status: a `success` line with `is_error: true` read as `Completed` | the sealed `RoundStatus` (an unhandled variant fails compilation); `ClaudeHoldReadingSpec` over the reference stream |
| The contract-to-engine result mapping (D3) | `ProviderHoldRefusal` (exception, a `RunEndingRefusal`) | a contract `ExecutorResult` | `ProgramResultMapping.failed` is the one raise; its callers `ProgramStageExecutor.java:128-144`, `CheckRound.java:197`, `ResumeVerificationStageExecutor.java:113`, `ConsultResultMapping.java:64,122` take the refusal from it | none exists; the sweep greps every site that reads `ExecutorResult.failureClass()` and shows each goes through the mapping | `ProviderHoldOwnerSpec` in `:bootstrap`: `InfrastructureReason.QUOTA` and `.CREDIT` are spelled only in the dialect, the result reading, the mapping and the wire spec; scan asserted reached |
| The run-ending refusal pass-through (D3) | `RunEndingRefusal` (abstract, `:domain`) | — | the eight pass-through sites task 4.1 lists, four of them `catch` clauses, `ProgramStageExecutor.inRound` and `DecisionTransition.consult` among them | the concrete type at those sites, replaced by the supertype (the classifier `OperatorPreconditionRefusals` keeps it) | `RunEndingRefusalPassThroughSpec` in `:bootstrap`: every `catch (RuntimeException` in the engine, the bindings and the stage executors is preceded by the supertype's rethrow, or is listed with its reason |
| The folded view of conditions (D5, D6, D10) | `ProviderConditions` (the in-force question and the fold) | a tracker; the factory's accounts; a clock | the feed's selection, the round gate, the recorder, the closer | none exists | the port returns raw condition tasks only; `ProviderConditionOwnerSpec`: the port's condition operations are called from the owner's files only |
| The model-scope match (D2) | `ModelScope.covers(String modelId)` | — | the round gate, the closer | none exists | the type: the gate takes a `ModelScope`, never a list of strings |
| The round gate (D7) | a `RunEndingRefusal`, or nothing | the folded view; the round's executor block | `StageAttemptLoop` before a round, `CheckRounds` before an executor check, the consult round of `add-decision-arbiter` | none exists | `RoundGateFlowSpec` (identity spec): under a condition covering the stage's model the fake agent's launch log stays empty, and under one covering another model the round runs |
| The skip of a held task (D7) | the held fact of `ReadyTask` | a ready listing; the folded view | `FeedPolicy.selectClaimCandidates` (`FeedSelection`, `BareTakeClaimWalk`), the board's `EligibilityPolicy` | none exists | the claim filter and the board share one predicate, as they share `BackoffPolicy.isBackedOff`; `HeldTaskEligibilitySpec` drives both over one table |
| The feed's hold question | "may this cycle claim" | `DaemonConditions`; the folded view | `FeedCycle.held`, `FeedCycle.claimOrAbandon` | the direct read of `DaemonConditions.anyOpen` in the feed | one method composing both; `FeedHoldOwnerSpec`: `anyOpen` is called from that method only |

## Sync surfaces (mandatory)

- **Touched pair — the status taxonomy** (`ExecutionResult` ↔ the contract's `Status` and
  `FailureClass`): unchanged. D2 adds no status and no class, and the two reasons stay on the
  contract side; the registry row needs no edit.
- **Touched pair — `KitCase` ↔ `executor-run.sh`**: the conformance kit gains a case for a
  result carrying `quota` with a reset instant and a scope; both ends change in one task.
- **Touched pair — `TakeEngineExecution` ↔ `TakeContainerEngineExecution`, and the resume
  twins**: no mirrored edit. The hold leaves both media as an exception before either builds an
  outcome (D3), and the one classification is `ClaimedRunFailureDispatch`'s.
- **Touched pair — `TaskSummaryAssembler` ↔ `SummaryAccumulatorListener`**: `ProviderHeld` has
  no summary, as the two released-claim variants have none; both ends return nothing for it.
- **Touched pair — the ledger and snapshot mappers**: not touched (NG10: no ledger line, no
  snapshot section).
- **New parallel implementation — the two tracker adapters**: the condition operations are
  written twice, in the GitHub adapter and the in-memory one. They share no classpath by design
  (`:adapters` and `:adapters:github`), and their binding is the port contract suite, which
  gains one link, `TrackerConditionContract`. No `Kept in sync with` marker is owed: the suite
  is the shared abstraction of a port's adapters.
- **New second medium for a hold on the feed**: daemon conditions (memory, probe-closed) and
  provider conditions (tracker, time- or human-closed) both answer "may the feed claim". They
  are two rules, not one rule twice: different truth owners (the daemon's setup, an account),
  different closing rules. The shared part — the feed's one question — has one owner (the last
  row above).
- **Third skip-by-fact filter**: abort backoff, the WIP limit, and now the held fact, each in
  the claim filter and the board. The held predicate is written once and called by both, as the
  backoff predicate is.

## Risks / Trade-offs

- A factory that left the account at `default` while sharing a tracker with a factory of another
  account is held by the other's condition → the condition task's text names the setting; the
  cost is idle time, never wrong work.
- A condition task can be created or closed by anyone who may edit issues and labels → the same
  trust as the ready label; a forged one only holds (NFR-S1), a wrongly closed one costs one
  rejected round and a strike.
- A rejected event may be wrong (the vendor fixed one such report) or the limit may be lifted
  early → a human closes the condition; nothing probes.
- The usage of a cut round is not on the branch (D12) → it is in the log and the ledger line.
- A hold on a subagent's model, or on a round with no configured model, is met reactively: one
  rejected round, then the condition holds the rest (NG11).
- Mixed versions: an instance older than this change does not read conditions and ignores the
  held marker → it claims the task and escalates as today; upgrade the instances of one tracker
  together.
- A held task waits one claim TTL before another account's factory can take it (NG13).
- The plugin API changes a record (`ReadyTask`) → a pre-1.0 MINOR bump with the baseline
  regenerated and the break named in the module's build script, as fifteen earlier moves were.
- The size of the change. Cut line if it overruns: the model scope (the round gate for a
  model-scoped condition, the held fact and its skip) can follow as its own change; without it
  every condition is treated as covering all models, which the claim hold alone serves.

## Migration Plan

Additive on every wire: an older reader ignores the two result fields and reads the new reason
tokens as no reason (the contract's rule). The GitHub adapter provisions one more label at
startup, as it does the four. No stored state is migrated. Rollback is the previous build:
open condition tasks are then ordinary issues nobody reads, and may be closed by hand.
