# Design: fix-untruthful-operator-reports

## Context

See `proposal.md`, "Why". The facts the decisions rest on, each read in the code on `main`
(`46d1f330`):

- `EngineEvent.AttemptFinished(key, newState, trace)` already carries the stage and attempt
  (`key`), the round's result (`newState.attempts().getLast()`) and the position after it.
  `LoggingEventListener.java:97` prints `newState.attemptsUsed()` instead (FR3).
- `TaskState.totals` is the usage snapshot of the whole task; `UsageFold.fold` advances its
  `rounds` by one per recorded round (`UsageFold.java:72`), in every mode, and no lifecycle
  rewrite resets it (`TaskState.rewrite`). `attemptsUsed` restarts at each stage visit.
- `TaskSummaryAssembler.java:74` and `SummaryAccumulatorListener.java:102` build the summary
  with the same two private methods, from `finalState.attemptsUsed()` and
  `UsageFold.byModel(finalState.totals())`. `TaskOutcomeLineAssembler.java:65` builds the ledger
  line from that summary, and `LedgerAggregator.java:142` adds the tokens of every line.
- `TaskLifecycleCommitWriter.build(taskId, draft, event, closing)` takes the commit's message
  inside `draft` and the event beside it; `GitTaskRepository.commitWith` takes a message and an
  event. `GitObjectsTerminalCommits.cleanUp` passes `ServiceCommitMessages.cleanup()` with
  `COMPLETED`, `clearPending` and `GitTaskRepository.confirmTerminalWrite` pass
  `trackerWriteConfirmed()` with `RESUMED`. `PushBestEffortTaskLifecycleStore.java:49,58` already
  names the two pushes by plain strings, a third spelling.
- `TrackerReport.render` builds the finish and the checkpoint report from
  `StatusTextRenderer.opening` and `closing`; `closing` calls `appendTotals`, which appends a
  `Map<String, TokenUsage>` to the text (`StatusTextRenderer.java:165`). `TakeFinishReport` holds
  the recorded rounds and the totals when it renders. `UsageMarkdownRenderer.render(rows, totals,
  now)` renders the tables from exactly those two values.
- `Tracker.finish(ref, summary)` posts the summary and marks the task delivered in one port
  operation (`GithubStateWrites.java:103`), driven with retry and reconciled on resume.
- A tracker comment that carries the factory's marker is never read as a human's reply
  (`GithubDecisions.collectDecisions`).

Driven by FR1 to FR14 and the NFRs of the proposal.

## Goals / Non-Goals

**Goals:** one owner for each value an operator reads on more than one plane, enforced by a
type or a build gate; no change to any transition, commit order or tracker write.

**Non-Goals:** a structured log format; a template mechanism; a new engine event.

## Decisions

**D1 — Three scopes, each with a glossary name; "pickup" is the middle one (FR4, FR14).**
A number an operator reads belongs to a stage visit (the **attempt** counter), a **pickup**
(one handling of a task by one factory process, from taking it — a claim under `take` and
`serve`, the start of `run` — to the terminal result), or the task. A field or a log key names
its scope: `stageAttempts`, `pickup…`, `task…`. *Rationale:* the glossary had no word for the
middle scope, and both defects of finding 2 are numbers shown without one.
*Alternative zero:* show only task-wide numbers and let the dashboard keep each task's last
line. Rejected (decision of 2026-12-13): a task started on one day and delivered on the next
books all its spend on the second day. *Alternative rejected:* "run" (the `run` command and the
ledger's drain run own it), "tenure" (defined by a claim, which `run` lacks), "visit" (the
glossary's word for a visit of a stage).

**D2 — A pickup's usage is a difference of two snapshots, taken by the fold (FR5, NFR-R2).**
`UsageFold.since(before, after)` returns the snapshot of what `after` holds beyond `before`:
tokens per role and model, rounds, and cost. `before` is the task's totals at the pickup's first
engine run start, which `RunStarted` now carries; a pickup with no run start has `before` equal
to `after`. *Rationale:* a difference of the recorded totals adds up to the task's totals by
construction, whatever path recorded a round; the fold is the one owner of usage arithmetic
(`UsageFoldOwnerBoundarySpec`). `since` refuses an `after` that does not extend `before` (fewer
rounds, or a smaller count): that is a broken record, not a pickup of negative cost.
*Alternative rejected:* fold the rounds a listener sees in `AttemptFinished`. A path that
records a round without the event (a consult's asking round, a recovery) would make the
pickups add up to less than the task with nothing red.

**D3 — The baseline is held per task between the run start and the terminal result (FR5).**
The summary of `take` and `serve` is assembled from a `TakeResult`, which has 17 construction
sites and carries the final state only. The baseline therefore travels beside it: a listener
of the engine's events records, per task id, the totals of the first `RunStarted` and the
escalation report of `TaskFinished` (D7); the pickup's start clears the task's entry, and the
readers do not consume it, since the log line and the ledger line of one `serve` result are
assembled separately. `HeartbeatProgress` is the in-repo model of such a holder.
*Alternative rejected:* a baseline component on the four summarised `TakeResult` variants —
17 call sites would pass a value only the engine's start knows. *Risk:* see Risks.

**D4 — One construction of the summary facts (FR4; sync surface).** `TaskSummary` gains a
factory from the outcome family, the park reason, the escalation kind, the final state, the
baseline and the wall time; it derives the stage, `stageAttempts`, the pickup's usage (D2) and
the task's usage. The baseline and the task's totals are both `UsageSnapshot`: the baseline
travels as its own value type, `PickupBaseline`, so the two cannot be transposed
(`process-invariants.md`, "Parameter count limit"). Both assemblers call the factory and their
duplicated `summary` and `stageOf` methods are deleted.

**D5 — The ledger line is renamed, not extended (FR6, FR7).** `stageAttempts`,
`pickupRounds`, `pickupTokensByModel`, `taskRounds`, `taskTokensByModel` replace `attemptsUsed`
and `tokensByModel`. The reader adds `pickupTokensByModel`; a line without it counts its
outcome and no tokens, and the history view carries the number of such lines, which the page
renders as one note. *Rationale:* a field that keeps its name and changes its meaning is the
defect this change removes; the factory has no other ledger reader (decision of 2026-12-13),
and the release notes name the fields. *Alternative rejected:* keep `tokensByModel` with the
new meaning — a reader of both formats could not tell them apart.

**D6 — Three lifecycle events, and the event is the only name a commit is given (FR1, FR2).**
`TaskLifecycleEvent` gains `CLEANUP`, `WRITE_CONFIRMED` and `INTERRUPTED_DENIALS`.
`ServiceCommitMessages` renders the subject of every event, the three fixed-message methods
folded into it with their text unchanged (`gnomish: cleanup`, `gnomish: task write-confirmed`,
`gnomish: task interrupted-denials`, byte for byte), and exposes the event's word. The denials
commit (`GitObjectsTerminalCommits.appendInterruptedDenials`, added by
`fix-egress-denial-channel`) exists on the container medium only; it borrowed `RESUMED` for its
anchor line, its failure and its reads, as the confirmation did. The salvage commit is not a
task-repository lifecycle write and goes through no anchor, so it gets no event. The writers take the event and derive the message:
`TaskLifecycleCommitWriter.metadata(String, String)` stops being reachable from outside the
class, `GitTaskRepository.commitWith` loses its message parameter, and the two push decorators
label a push by the event. The anchor line and `GitTaskRepositoryException` print the event's
word, lower case, as the subject has it. *Rationale:* the javadoc of
`GitObjectsTerminalCommits.clearPending` records why the confirmation had no constant — the
enum was "the closed set of writes `taskEvent` produces a message for" — and that reason goes
once every lifecycle subject is produced there. One reader compares a subject,
`GitShowTip.isCleanupCommit`, which decides the delivery fact from the registered commit's
subject; it compares with the subject `ServiceCommitMessages` renders for `CLEANUP`, so the fact
follows the one owner. None of the three events changes `LifecycleRange`'s abort arm or the
admission arm.
*Alternative zero:* delete the event from the anchor and print the subject. Rejected: the
event also labels the failure and the push, where no commit exists to read a subject from.
*Alternative rejected:* a second enum for "service commit kinds" beside the lifecycle events —
two vocabularies for one set of commits is the pair D6 removes.

**D7 — The escalation is named from the engine's own outcome (FR8, FR9).** The six kinds get
one owner of their words, used by the status document's mapper, the summary line and the run's
closing line. `LoggingEventListener` names the kind on `TaskFinished` and, for `decisionNeeded`,
logs the question through the log exit, capped as the arbiter's line is
(`REQUEST_EXCERPT_CHARS`). The summary takes the kind from the holder of D3. A park made
outside the engine has a park reason and no kind. *Alternative rejected:* a kind on
`TakeResult.AwaitingHuman` — twelve construction sites, most of which park outside the engine
and have none.

**D8 — The finish report takes its usage from the usage report's renderer (FR10–FR12,
NFR-R1).** The renderer of `gnomish usage --markdown` moves to where the tracker report can
reach it and gains three things: the end of the elapsed time as an argument, a form that
names its parts (totals lines, stage table, role and model tables in a collapsed block), and
the compact figures UX4 states — a figure of 1000 and above rounded with a unit (`141.2M`), a
duration in hours, minutes and seconds — rendered by `UsageMarkdownCells`, so the comment and
`gnomish usage --markdown` show the same text and `--json` keeps the exact figures. The
finish passes the end of the last recorded round — its start plus its recorded durations — so
the text depends on the record only; the command passes the clock, as today. The parts enter
`TrackerCommentFit` as shortening parts: the collapsed tables go first, the stage table next,
before any round of the listing is shortened. Stage names and model ids leave through the
tracker plane. The checkpoint report is built without the totals. *Alternative zero:* no usage
in the report, a pointer to `gnomish usage`. Rejected: the reader of a delivered task is the
human in the tracker, who has no clone. *Alternative rejected:* a second, shorter renderer for
the comment — the second owner this change removes.

**D9 — One text form of usage on the line planes (FR13).** The one-line form of tokens by
model that `AnchorLog` renders today, with its word for "unreported", becomes the form of the
status text and of the usage text's totals; the words for rounds and cost stay with
`UsageCostWords`. *Alternative rejected:* give `TokenUsage` a readable `toString` — an
accidental concatenation would then pass unnoticed, and the form would be owned by a record.

**D10 — Sync surfaces.**

- `LedgerJsonMapper` ↔ `LedgerAggregator` + `SweepActionAggregator` (registry row): both ends
  change in tasks 4.1–4.3; the row records the new fields and the older-format rule.
- `TaskSummaryAssembler` ↔ `SummaryAccumulatorListener` (declared): the shared half is
  extracted (D4, preference 1). What stays a pair is the mapping of a terminal result and of an
  engine outcome onto the four families, whose sources differ; the markers are reworded.
- `GitTaskRepository.commitStaged` ↔ `TaskLifecycleCommitWriter.build` (declared, the anchor
  line): extracted into one emitter in `adapters/git` that both call (preference 1); the
  markers lose that sentence.
- `TerminalWriteMarker` ↔ `GitObjectsTerminalCommits.clearPending` (declared): the invariant
  "both label the write `RESUMED`" becomes "both name `WRITE_CONFIRMED`"; both javadocs change.
- `GitTaskRepository` ↔ `GitObjectsTaskRepository` (declared): both ends change in task 2.2
  (the confirmation names `WRITE_CONFIRMED`, the cleanup `CLEANUP`, on each medium; the denials
  commit, `INTERRUPTED_DENIALS`, exists on the container medium only); the invariant, one write
  sequence on both media, is unchanged and the markers keep their text.
- No new parallel implementation is added. `add-epic-decomposition` adds a `decomposed` outcome
  to the same ledger line; whichever change lands second writes its line with the fields of D5.

**D11 — Single-owner mechanisms.**

| Owner | Value (type) | Requires | Consumers | Old way removed | Enforced by |
|-------|--------------|----------|-----------|-----------------|-------------|
| `TaskLifecycleEvent` with `ServiceCommitMessages` | the name of a lifecycle commit (`TaskLifecycleEvent`) | nothing | `GitTaskRepository`, `TerminalWriteMarker`, `GitObjectsTerminalCommits`, `GitObjectsTaskRepository`, `TaskLifecycleCommitWriter`, `StateFileWrite`, `RequiredTaskJson`, `LifecycleRange`, `DeliveredBranchReader`, `GitOperatorAdmission`, `GitShowTip`, `PushBestEffortTaskRepository`, `PushBestEffortTaskLifecycleStore`, `GitTaskRepositoryException`, the anchor emitter | `ServiceCommitMessages.cleanup()`, `trackerWriteConfirmed()` and `interruptedDenials()`; the message parameter of `commitWith`; outside access to `metadata(String, String)`; the two string labels of `PushBestEffortTaskLifecycleStore`; `pushFor(String, String)` | the parameter type; `LifecycleEventOwnerSpec` in `:bootstrap`: the anchor's sentence and the subject prefix each in one production file. Identity spec: `LifecycleAnchorIdentitySpec`, every event on a real repository, anchor word = subject word |
| `UsageFold.since` with the baseline holder | a pickup's usage (`UsageSnapshot`, baseline as `PickupBaseline`) | the engine's events of the pickup, in the same process | `TaskSummary`'s factory, reached from `TaskSummaryAssembler` (`TakeDispatcher`, `SlotOutcomeLog`, `TaskOutcomeLineAssembler`) and `SummaryAccumulatorListener` | `UsageFold.byModel(finalState.totals())` and `finalState.attemptsUsed()` as the line's figures in both assemblers; the constructor call at `SlotOutcomeLog.java:174` goes through the factory | the factory's parameter types; `UsageFoldOwnerBoundarySpec` (existing). Identity spec: `PickupUsageIdentitySpec`, a task parked, returned and delivered on a real repository: the pickups add up to the tip's totals |
| the escalation kind words | the kind's word (`String` from one function over the sealed `EscalationReport`) | nothing | `EscalationMapper`, `TaskSummary`, `LoggingEventListener` | the six literals in `EscalationMapper` | the function is an exhaustive switch; `EscalationKindOwnerSpec`: each word in one production file |
| the usage renderers | the text of a task's usage (one-line form; Markdown parts) | recorded rounds and a snapshot | `AnchorLog`, `StatusTextRenderer`, `UsageTextRenderer`, `UsageCommand`, `TrackerReport` | `AnchorLog.renderTokens`; the map appended at `StatusTextRenderer.java:165`; the `TOTAL:` format of `UsageTextRenderer` | `UsageTextOwnerSpec`: the totals label and the per-model form each in one production file; a spec that no human render holds `TokenUsage[` |

The primitive in the third row cannot be a type of its own without a second enum beside the
sealed interface; the exhaustive switch and the gate stand in for it.

**D12 — No transition changes (NFR-R3).** `crash-consistency.md` does not apply beyond this
statement: every write keeps its steps, order and content, except the text of the finish
report, which is rendered before the transition's intent as today and from the same read. The
three new events take the arms of the events they borrowed in every switch: `CLEANUP` the arm
of `COMPLETED`, `WRITE_CONFIRMED` and `INTERRUPTED_DENIALS` the arm of `RESUMED`; none of those
arms decides behaviour. `lock-scope.md`: the holder of D3 is a concurrent map with no lock held
across a call. `daemon-loops.md`: no thread is added.

**D13 — The logging rule's new section is the operator's edit (FR14).** The rule half of FR14
is a section of `.claude/rules/logging.md`, a path no pipeline stage may change
(`.claude/rules/rule-edits.md`), so no task edits it: the operator adds it on `main` after the
merge (`tasks.md`, "Operator follow-up"), and until then this decision is the statement of the
rule for this change. The section, titled "A line names its subject and the scope of its
numbers", has three clauses and the failure each exists for (findings 1, 2, 4, 6 and 21 of the
2026-10-28 run):

1. A line rendered from an event names the event's own subject, never a counter of the state
   after it (D6).
2. A number carries its scope in its name: stage, pickup or task (D1).
3. A label is derived from the thing written, never passed beside it (D6, D7).

Each clause adds one item to the rule's checklist, worded as the question a reviewer asks of a
new line: whose subject does it name, what scope does each number carry, and where does its
label come from. On the branch the clauses are verified by the specs of groups 2–7; task 1.2
checks this text against the code as built.

## Risks / Trade-offs

- [The holder of D3 is a side channel keyed by task id; a stale entry would give a pickup a
  wrong baseline] → the pickup's start clears the entry before any run can start; a result
  with no entry is a pickup with no engine run; `PickupUsageIdentitySpec` runs two pickups of
  one task in one process.
- [A pickup killed before its terminal result writes no ledger line, so the pickups of a task
  can add up to less than the task] → stated as NG8 and in the operator guide; every line
  carries the task's own totals, so a reader can see the difference.
- [The anchor's word changes case, `COMPLETED` to `completed`] → release notes; INFO lines carry
  no contract code and their wording is free by the logging policy.
- [The finish comment grows by the usage tables] → bounded by D8's drop order within the
  existing comment budget; the collapsed block keeps the visible part to a dozen lines.
- [`RunStarted` gains a component; every listener that reads it is touched] → the compiler
  names each;
  `add-stage-finished-event` modifies the same requirement and is updated against this change
  before it is applied (NG5).
- [A project still running a `usage-report` stage posts a second, differently counted report]
  → release notes and the operator guide say the stage is optional and what to call instead.

## Migration Plan

One release. Ledger files already on disk are read by the rule of D5 and age out with the
existing retention. Rollback is the previous release: it reads lines of the new format as
`taskOutcome` lines with no `tokensByModel`, which its aggregator already tolerates.
