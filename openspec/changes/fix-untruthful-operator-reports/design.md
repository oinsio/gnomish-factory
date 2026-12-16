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
engine run start, which `RunStarted` now carries (a break of the plugin contract surface,
accepted below); a pickup with no run start has `before` equal
to `after`. *Rationale:* a difference of the recorded totals adds up to the task's totals by
construction, whatever path recorded a round; the fold is the one owner of usage arithmetic
(`UsageFoldOwnerBoundarySpec`). `since` refuses an `after` that does not extend `before` (fewer
rounds, or a smaller count): that is a broken record, not a pickup of negative cost.
*Alternative rejected:* fold the rounds a listener sees in `AttemptFinished`. A path that
records a round without the event (a consult's asking round, a recovery) would make the
pickups add up to less than the task with nothing red.

*Amended 2026-12-16 (the final gate; `japicmpApiGate` red).* `EngineEvent.RunStarted(String
taskId, Position position, int attemptsUsed)` became `RunStarted(String taskId, Position
position, int attemptsUsed, UsageSnapshot totals)` in task 3.2, and `:domain` is part of the
contract surface `gnomish-plugin-api` exposes, so the lost three-argument constructor is a
binary break; the gate's report names this one change and no other. It is accepted the way the
module's README, "Versioning", prescribes before 1.0: the version goes from 0.20.0 to 0.21.0,
the table gains a row, and `compat-baseline/` is regenerated in this change (task 9.0).
*Alternative rejected:* keep a three-argument constructor that supplies empty totals. A
`RunStarted` built through it would give the pickup a baseline of nothing, and the pickup would
be charged the task's whole usage, the defect this decision removes.

**D3 — The baseline is held per task between the run start and the terminal result (FR5).**
The summary of `take` and `serve` is assembled from a `TakeResult`, which has 17 construction
sites and carries the final state only. The baseline therefore travels beside it: a listener
of the engine's events records, per task id, the totals of the first `RunStarted` and the
escalation report of `TaskFinished` (D7); the pickup's start clears the task's entry, and the
readers do not consume it, since the log line and the ledger line of one `serve` result are
assembled separately. `HeartbeatProgress` is the in-repo model of such a holder.
*Alternative rejected:* a baseline component on the four summarised `TakeResult` variants —
17 call sites would pass a value only the engine's start knows. *Risk:* see Risks.
*Amended 2026-12-15 (task 3.6 wired the holder and keyed the bare `take`'s read by
`MDC.get`):* the holder's key reaches every reader as a value, never through the logging
context. A bare `take` learns its task at the claim inside `BareTakeClaimWalk.resolve(RunOrder,
Tracker, InstanceId, List<ReadyTask>, int, ProviderConditionView)`, which returns a bare
`TakeResult` through `TakeBareAuto.run(RunOrder, Tracker, InstanceId)`; both return the claimed
`TaskRef` beside the result (none where nothing was claimed), and `TakeDispatcher` passes its id
to the assembler. An MDC key that is absent fails nothing: the read would find no entry, and a
pickup that ran the engine would be reported as one that spent nothing. `MdcReadBoundarySpec`
in `:bootstrap` asserts that no production source calls `MDC.get(`; the call task 3.6 added at
`TakeDispatcher.java:105` is the only one today.

**D4 — One construction of the summary facts (FR4; sync surface).** `TaskSummary` gains a
factory from the outcome family, the park reason, the escalation kind, the final state, the
baseline and the wall time; it derives the stage, `stageAttempts`, the pickup's usage (D2) and
the task's usage. The baseline and the task's totals are both `UsageSnapshot`: the baseline
travels as its own value type, `PickupBaseline`, so the two cannot be transposed
(`process-invariants.md`, "Parameter count limit"). Both assemblers call the factory and their
duplicated `summary` and `stageOf` methods are deleted. The class has two entries and a private
constructor: `of(Outcome, parkReason, EscalationReport, TaskState, PickupBaseline, Duration)` for
a result with a final state, and one for a result with none, which claims the outcome and the
wall time only (as built in task 3.5: a second entry is preferred to an invented `TaskState`).
Task 3.5 built the second entry as `crashed(Duration)`, for a slot ended by an unclassified
throwable; D14 gives it its general form, `withoutState(Outcome, parkReason, Duration)`, since a
failure arm of the claimed run can end stateless too.

**D5 — The ledger line is renamed, not extended (FR6, FR7).** `stageAttempts`,
`pickupRounds`, `pickupTokensByModel`, `taskRounds`, `taskTokensByModel` replace `attemptsUsed`
and `tokensByModel`. The reader adds `pickupTokensByModel`; a line without it counts its
outcome and no tokens, and the history view carries the number of such lines, which the page
renders as one note. *Rationale:* a field that keeps its name and changes its meaning is the
defect this change removes; the factory has no other ledger reader (decision of 2026-12-13),
and the release notes name the fields. *Alternative rejected:* keep `tokensByModel` with the
new meaning — a reader of both formats could not tell them apart.

*Amended 2026-12-15 (task 3.5 found a consumer the table missed; premise read in the code).* The
`runSummary` line of a drain run had the same defect one line over:
`RunSummaryAccumulator.record(TakeResult)` added `UsageFold.byModel(finalState.totals())` of
every slot result (`RunSummaryAccumulator.java:76`), so a task that had recorded rounds before
the run, or was parked, returned and taken again within it, booked the task's whole spend on the
run each time. The other readers of `TaskState.totals()` were read and are of the task's scope by
intent (the tracker reports, the status document, the state file, the summary's own factory and
the baseline holder). So the accumulator becomes a consumer of the pickup's usage (D11, row 2):
`record` takes the `TaskSummary` of the result, counts by its outcome and adds its pickup usage
through the fold; it no longer sees a `TakeResult` or a `TaskState`. The line's field is renamed
`pickupTokensByModel`, for the reason above (FR15). The factory has no reader of the line.
*Alternative zero:* drop the tokens from `runSummary`; a reader adds the run's `taskOutcome`
lines. Rejected: the line exists so that a drain run's total needs no reading back, the sum is
one call on a value the write point already has, and removing it moves the addition to every
operator's script. *Alternative rejected:* feed the accumulator the `TaskOutcomeLine` itself, so
that the sum is the lines' by construction. The line carries `LedgerTokenUsage`, the ledger's own
copy of the token record, and adding those would be usage arithmetic outside the fold
(`UsageFoldOwnerBoundarySpec`); the identity is held by a spec on the real ledger instead.

**D6 — Three lifecycle events, and the event is the only name a commit is given (FR1, FR2).**
`TaskLifecycleEvent` gains `CLEANUP`, `WRITE_CONFIRMED` and `INTERRUPTED_DENIALS`.
`ServiceCommitMessages` renders the subject of every event, the three fixed-message methods
folded into it with their text unchanged (`gnomish: cleanup`, `gnomish: task write-confirmed`,
`gnomish: task interrupted-denials`, byte for byte); the event's word is the event's own,
`TaskLifecycleEvent.word()` (as built in group 2). The denials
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

*Amended 2026-12-15 (decision review of task 3.3's blocker; premises read in the code).* The six
words were found written by hand in four production files, not one: `EscalationMapper` and the
`@JsonSubTypes` names of `EscalationDto` (the status document, `application/status/json`), and
`TaskEscalationMapper` and the `@JsonSubTypes` names of `EscalationReportDto` (the state file,
`adapters/git/.../state`), with no marker and no registry row between the two documents. Three
of the words — `decisionNeeded`, `cannotVerify`, `budgetExhausted` — are also words of three
other vocabularies (the attempt result, the round's stop, the check verdict), spelled in eight
more files. So:

- **The owner is `EscalationKind`, a final class in `:domain` beside `EscalationReport`**: six
  `public static final String` constants and `word(EscalationReport)`, an exhaustive switch over
  the sealed interface returning them. The sealed interface keeps its "no rendering method"
  contract. `:domain` is the module every consumer already reaches, and a domain type owning its
  wire word is the precedent of `DecisionScope.wire()`; the constants exist because an annotation
  value must be a compile-time constant. All consumers are in this one build, so the inlining of a
  constant into a dependent (JLS 13.4.9) leaves no stale copy.
- **The kind has one word in every document and line the factory writes** — the state file, the
  status document, the summary and the closing line. An operator reads all four for one task, and
  FR8's "the words the status document uses" has a meaning only while they agree. The state file
  is a persisted format: a word, once written, is never renamed, since a branch written before the
  rename must still be read. The owner's spec therefore spells the six words by hand, as the
  record of the format, and a rename fails it. Pickup condition for separating the two documents:
  a change that must rename a kind for operators; it adds the old word as a read alias of the
  state file before it does.
- **Both documents take the word from the owner**: each mapper passes `EscalationKind.word(report)`
  as the `type` it writes, and each DTO's `@JsonSubTypes.Type` names the constant. What the
  compiler cannot hold — a DTO subclass annotated with another kind's constant — is held by one
  identity feature per document: for each of the six kinds, the `type` the real mapper's JSON
  carries equals `EscalationKind.word(report)`, and the state file reads it back as the same kind.

*Alternative zero:* no owner; the summary and the closing line spell the words a fifth and a
sixth time. Rejected: FR8 would rest on six hand-typed copies. *Alternative rejected:* own the
words for the status document only and declare its state-file twin a sync pair. Its case: the
two documents change for different reasons, and a display word should be free to move without
touching a persisted one. It breaks on `manual-sync-pairs.md`, preference 1: this change adds the
third and fourth speller of the rule, both ends share `:domain`, and the words are equal today by
intent, so no barrier justifies a declared pair; the freedom it would keep is the pickup
condition above. *Alternative deferred (NG11):* one owner per vocabulary for the round's stop and
the check verdict. They are the same class of duplication, between the same two documents and the
usage report, and this change adds no consumer to them; until their pickup they are a registered
pair (D10). The third such vocabulary, the attempt result, gained a consumer in task 3.7 and has
its owner by D15.

**D8 — The finish report takes its usage from the usage report's renderer (FR10–FR12,
NFR-R1).** The renderer of `gnomish usage --markdown` moves to where the tracker report can
reach it and gains three things: the end of the elapsed time as an argument, a form that
names its parts (totals lines, stage table, role and model tables in a collapsed block), and
the compact figures UX4 states — a figure of 1000 and above rounded with a unit (`141.2M`), a
duration in hours, minutes and seconds — rendered by `UsageMarkdownCells`, so the comment and
`gnomish usage --markdown` show the same text and `--json` keeps the exact figures. The summary
line's `wall=` takes its text from the same duration cell (UX1; task 5.2, once the cells are
where `status` can reach them), so an operator reads one form of a duration in the log and in
the comment; until then the line carries `Duration`'s own text. The
finish passes the end of the last recorded round — its start plus its recorded durations — so
the text depends on the record only; the command passes the clock, as today. The parts enter
`TrackerCommentFit` as shortening parts: the collapsed tables go first, the stage table next,
before any round of the listing is shortened. Stage names and model ids leave through the
tracker plane. The checkpoint report is built without the totals.

*Amended 2026-12-16 (task 6.1 gave the renderer its second caller; read in the code).* The
renderer's closing line says the rounds were "folded once and checked against its recorded
totals" (`UsageMarkdownRenderer.render(List<AttemptRecord>, UsageSnapshot, Instant)`), and the
check was the caller's: `UsageCommand.print(UsageArguments, UsageHistoryResult.Found)` folds the
rounds, compares the fold with the recorded totals and throws `UsageTotalsMismatchException`
(`UsageCommand.java:103`). The finish report had no such check, so task 6.1 wrote a second one
in `TrackerReport.usage()` (`TrackerReport.java:137`). One rule in two places is what
`manual-sync-pairs.md` refuses at the second consumer, and a third caller could print the claim
with no check at all. So the check gets one owner in `status`, `RecordedUsage`:
`RecordedUsage.of(List<AttemptRecord> rounds, UsageSnapshot recordedTotals)` folds once and
answers `Agreed`, carrying the rounds and the totals, or `Disagreeing`, carrying the fold and
the recorded totals; an `Agreed` can be made by that method only. The renderer's two entries
take the `Agreed` in place of the list and the snapshot (`render(Agreed, Instant)`,
`renderRecorded(Agreed)`), so the sentence it prints cannot be reached without the check.
`UsageCommand` throws its exception on `Disagreeing` and hands every rendering the `Agreed`'s
totals. `TrackerReport` renders, for `Disagreeing`, the usage heading and one line saying the
usage is unavailable because the recorded rounds fold to other totals than the task records,
naming `gnomish usage` as the command that shows both; the finish is still posted, since a
delivered task is not held back by its report (the rule of "An unreadable history is said").
Only the usage is withheld: the round listing below it stays, since each of its lines is one
recorded round read as written and makes no claim about a total. The listing keeps its own
exact figures as well (a check's duration in milliseconds); the compact figures of UX4 are the
usage's, rendered by `UsageMarkdownCells`.

*Amended 2026-12-16 (task 6.3; premise read in the code).* The scenario "A checkpoint report has
no totals" said the report "lists the rounds and carries … no times", and a listed round carries
one: `StatusLineFormatter.java:171` ends a round's summary with its checks' duration (`1 checks
passed, 20000ms`), `RoundListing.java:40` takes it, and the checkpoint report posts the listing
(`TakePauseExit`). The two halves of that THEN could not both hold as worded. "Times" there are
the times of FR10, the task's elapsed, agent and checks time, which FR11 withholds as usage; a
round's own line is the record of that round, the same in every report that lists it. The
scenario's THEN now says so, and the listing is untouched. *Alternative rejected:* drop the
duration from the checkpoint's listing. One round would then read differently in two reports
of one task. *Alternative rejected:* drop it from every listing. The listing is where a human
sees which round's checks were slow, and no finding of this change concerns it.
*Alternative zero:* no check in the finish report, and the sentence dropped from its text.
Rejected: the comment would state figures of a record that disagrees with itself as the task's
cost, to the one reader with no clone to check them. *Alternative rejected:* keep the two
comparisons and declare them a pair. Both ends are in `:application`; no barrier exists.

*Alternative zero:* no usage
in the report, a pointer to `gnomish usage`. Rejected: the reader of a delivered task is the
human in the tracker, who has no clone. *Alternative rejected:* a second, shorter renderer for
the comment — the second owner this change removes.

**D9 — One text form of usage on the line planes (FR13).** The one-line form of tokens by
model that `AnchorLog` renders today, with its word for "unreported", becomes the form of the
status text and of the usage text's totals; the words for rounds and cost stay with
`UsageCostWords`. *Amended 2026-12-16 (task 5.1 found a render the table missed; read in the
code).* The agent round's closing line, `LoggingAgentProgressListener.onProgress
(AgentProgressEvent)` at `LoggingAgentProgressListener.java:69`, logs `round finished:
tokensByModel={}` with the event's `Map<String, TokenUsage>` as the argument, so the INFO log
carries `{model=TokenUsage[input=…]}`. It is a human render in the sense of the status-report
delta ("No human render SHALL print a value in a programming language's own notation"), and
one of two a sweep of the log calls of every `src/main` found (the second is below). The owner as built in
task 5.1, `UsageText` in `status`, renders a snapshot (`tokens(UsageSnapshot)`); it gains the
same form for one round's map, `tokens(Map<String, TokenUsage>)`, and the snapshot entry folds
by model and calls it, so the form stays in one method. The listener's line becomes `round
finished: tokens=…`, in model-id order, `unreported` for an empty map. `adapters/agent` already
depends on `:application`. *Alternative rejected:* leave the line as an exemption, since FR13
names `gnomish status` only. It breaks on the delta's own sentence, and the operator reads this
line beside the summary of the same pickup.

*Amended again 2026-12-16 (the sweep of task 5.1a; read in the code).* The sentence above named
one such line and there are two: `LoggingEventListener.logExecutionFinished
(EngineEvent.ExecutionFinished)` logs `execution finished: …, byModel={}` with
`finished.usage().byModel()`, a `Map<String, ModelUsage>` of the record `ModelUsage(TokenUsage
tokens, @Nullable BigDecimal costUsd)`, so the line carries `ModelUsage[tokens=TokenUsage[…],
costUsd=…]`. Its entries hold a cost the token form has no place for, so `UsageText` gains one
more entry, `usage(Map<String, ModelUsage>)`: per model, in model-id order, the token form of
`tokens(Map<String, TokenUsage>)` followed by the model's cost as `$` and
`UsageCostWords.dollars`, or by `unpriced` (the word `UsageCostWords` uses) when the executor
reported none; `unreported` for an empty map. The token part is the same private rendering, so
the form is still spelled once. The line's key becomes `usage=`. Both sweeps were of text, and
the first missed this line; what holds the class from here on is the real flow: the truth spec
of task 7.1 asserts that the whole captured log of its run holds no `TokenUsage[`, `ModelUsage[`
or `UsageSnapshot[`. The same line passed the executor's wall time as a nullable argument and
read `wallTime=null` when none was reported; it takes the dash its neighbouring fields already
use for an absent value (`orDash`, task 5.1c). *Alternative rejected:* print the tokens through `ModelUsages.tokensOf` and
the cost through `UsageCostWords.cost`. That method words a folded `UsageCost`; folding one
execution's map into it here would be a second fold beside `UsageFold`. *Alternative rejected:* give `TokenUsage` a readable `toString` — an
accidental concatenation would then pass unnoticed, and the form would be owned by a record.

**D10 — Sync surfaces.**

- `LedgerJsonMapper` ↔ `LedgerAggregator` + `SweepActionAggregator` (registry row): both ends
  change in tasks 4.1–4.3; the row records the new fields and the older-format rule, and names
  `HistoryTokens`, the part of the reader end that holds the window's tokens (as built in task
  4.2). The `runSummary`
  line's renamed field (task 4.1a) has a writer and no reader in the factory; the row says so.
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
- `EscalationMapper` + `EscalationDto` ↔ `TaskEscalationMapper` + `EscalationReportDto`
  (undeclared until this change: the six kind words in two documents): collapsed into
  `EscalationKind` (D7 as amended, preference 1); no marker and no row is added. The shapes of
  the two DTO families stay their own: only the words were one rule.
- The words of a round's stop and of a check verdict, each spelled by the state file
  (`StateStopDto`, `StateStopMapper`, `StateCheckMapper`) and by the status document and the
  usage report (`AttemptMapper`, `StopDto`, `UsageReportJsonMapper`) (undeclared, predating the
  rule): this change adds no consumer to them, so they keep one row in the registry's first table
  (task 3.3a, narrowed by task 3.6a) and leave by NG11.
- The words of the attempt result, spelled by `StateJsonMapper`, `AttemptMapper`,
  `UsageReportJsonMapper` and `UsageTextRenderer` (the third set of that row until task 3.6a):
  the attempt line of FR3 is a fifth writer, so the set is collapsed into
  `AttemptRecord.Result.wire()` (D15, preference 1); no marker is added and the set leaves the
  row.
- No new parallel implementation is added. `add-epic-decomposition` adds a `decomposed` outcome
  to the same ledger line; whichever change lands second writes its line with the fields of D5.

**D11 — Single-owner mechanisms.**

| Owner | Value (type) | Requires | Consumers | Old way removed | Enforced by |
|-------|--------------|----------|-----------|-----------------|-------------|
| `TaskLifecycleEvent` with `ServiceCommitMessages` | the name of a lifecycle commit (`TaskLifecycleEvent`) | nothing | `GitTaskRepository`, `TerminalWriteMarker`, `GitObjectsTerminalCommits`, `GitObjectsTaskRepository`, `TaskLifecycleCommitWriter`, `StateFileWrite`, `RequiredTaskJson`, `LifecycleRange`, `DeliveredBranchReader`, `GitOperatorAdmission`, `GitShowTip`, `PushBestEffortTaskRepository`, `PushBestEffortTaskLifecycleStore`, `GitTaskRepositoryException`, the anchor emitter | `ServiceCommitMessages.cleanup()`, `trackerWriteConfirmed()` and `interruptedDenials()`; the message parameter of `commitWith`; outside access to `metadata(String, String)`; the two string labels of `PushBestEffortTaskLifecycleStore`; `pushFor(String, String)` | the parameter type; `LifecycleEventOwnerSpec` in `:bootstrap`: the anchor's sentence and the subject prefix each in one production file. Identity spec: `LifecycleAnchorIdentitySpec`, every event on a real repository, anchor word = subject word |
| `UsageFold.since` with the baseline holder | a pickup's usage (`UsageSnapshot`, baseline as `PickupBaseline`) | the engine's events of the pickup, in the same process | `TaskSummary`'s factory, reached from `TaskSummaryAssembler` (`TakeDispatcher`, `SlotOutcomeLog`, `TaskOutcomeLineAssembler`) and `SummaryAccumulatorListener`; `RunSummaryAccumulator`, which takes the summary; `TaskOutcomeLedgerWriter.writeCrashed`, whose line `TaskOutcomeLineAssembler.crashed` builds from the stateless summary (found by task 4.1) | `UsageFold.byModel(finalState.totals())` and `finalState.attemptsUsed()` as the line's figures in both assemblers; the constructor call at `SlotOutcomeLog.java:174` goes through the factory; `RunSummaryAccumulator.record(TakeResult)` with its read of `finalState.totals()`; the `new TaskOutcomeLine(` of `TaskOutcomeLedgerWriter.writeCrashed`, which built a crashed slot's line beside the summary: the constructor is called in `TaskOutcomeLineAssembler` alone | the factory's parameter types; the parameter type of `RunSummaryAccumulator.record` (`TaskSummary`); `UsageFoldOwnerBoundarySpec` (existing). Identity specs: `PickupUsageIdentitySpec`, a task parked, returned and delivered on a real repository: the pickups add up to the tip's totals; `RunSummaryLedgerIdentitySpec`, a drain run with the real slot runner and ledger writers: the `runSummary` line's `pickupTokensByModel`, read from the ledger file, equals the sum over the run's `taskOutcome` lines |
| `EscalationKind` in `:domain` | the kind's word (`String`: `word(EscalationReport)`, and the six constants it returns) | nothing | `EscalationMapper`, `EscalationDto`, `TaskEscalationMapper`, `EscalationReportDto`, `TaskSummary`, `LoggingEventListener` | the six literals in `EscalationMapper`, in `TaskEscalationMapper`, and in the `@JsonSubTypes` names of `EscalationDto` and `EscalationReportDto` | the function is an exhaustive switch; `EscalationKindOwnerSpec` in `:bootstrap` (below). Identity specs: for each of the six kinds, the `type` of the status document's JSON and of the state file's JSON, written by the real mappers, equals `word(report)`, and the state file reads back the same kind |
| the usage renderers | the text of a task's usage (one-line form; Markdown parts) | recorded rounds and a snapshot | `AnchorLog`, `StatusTextRenderer`, `UsageTextRenderer`, `UsageCommand`, `TrackerReport`, `LoggingAgentProgressListener` (one round's map, D9 as amended), `LoggingEventListener.logExecutionFinished` (one execution's map with costs, D9 as amended again) | `AnchorLog.renderTokens`; the map appended at `StatusTextRenderer.java:165`; the `TOTAL:` format of `UsageTextRenderer`; the `Map<String, TokenUsage>` passed as a log argument at `LoggingAgentProgressListener.java:69`; the `Map<String, ModelUsage>` passed as a log argument in `LoggingEventListener.logExecutionFinished`. Exemption: `UsageTotalsMismatchException.describe`, the message of a refused `gnomish usage` render, which names both disagreeing snapshots per role and model with every figure labelled, a diagnostic of a broken record and no report of usage | `UsageTextOwnerSpec`: the totals label and the per-model form each in one production file; a spec that no human render holds `TokenUsage[` |
| `RecordedStateRead` | the state of a failure arm's result (`TaskState`, or none) | the factory clone's `.git` with the task's register; no worktree, no network | `TakeCrashAbort`, `TakeQuarantinePark` | `TaskState.atStageStart(order.run().definition().stages().getFirst().name())` as a result's state in both, deleted | the `@Nullable` component of the two result variants under NullAway; `InventedStateBoundarySpec` in `:bootstrap`. Identity spec: `PickupUsageIdentitySpec`, a pickup that records rounds and then crashes, followed by a second pickup, on a real repository: the two add up to the tip's totals |
| `AttemptRecord.Result` in `:domain` | the result's word (`String`: `wire()`; `fromWire(String)` for the one reader) | nothing | `StateJsonMapper` (writes and reads), `AttemptMapper`, `UsageReportJsonMapper`, `UsageTextRenderer`, `OutcomeLines` (the attempt line) | the five-arm `switch` in each of the first four, and the reading `switch` of `StateJsonMapper`, deleted. Exemption: `StatusLineFormatter.resultLabel`, the spaced label of the status text (`quality failure`), a sentence for a human and no document's word | `wire()` is a field of the constant, so a sixth constant does not compile without a word; `AttemptResultOwnerSpec` in `:bootstrap` (below). Identity specs: `AttemptResultWireSpec` in `:domain`, the five words spelled by hand and `fromWire(wire(r)) == r` over `values()`; one feature over `values()` in the spec of each document's mapper and of the attempt line: the word written equals `wire()` |
| `RecordedUsage` in `status` | a task's rounds with totals they fold to (`RecordedUsage.Agreed`), or the two that disagree | recorded rounds and the recorded totals; nothing else | `UsageMarkdownRenderer` (both entries), `UsageCommand` (all three renderings), `TrackerReport` (the finish report) | the fold and comparison at `UsageCommand.java:103` and at `TrackerReport.java:137`; the `List<AttemptRecord>, UsageSnapshot` parameters of `UsageMarkdownRenderer.render` and `renderRecorded` | the renderer's parameter type, and `Agreed` constructible by `RecordedUsage.of` alone. Identity spec: task 6.4, the finish report and `gnomish usage --markdown` on one tip |

The primitive in the third row cannot be a type of its own without a second enum beside the
sealed interface; the exhaustive switch and the gate stand in for it.

`EscalationKindOwnerSpec` is a scan of every module's `src/main` Java, comments stripped, for the
six words as string literals. It cannot be "each word in one production file": three of the
words belong to other vocabularies too, and a text scan cannot tell whose word a literal is. It
asserts instead:

- the owner spells all six, and `attemptsExhausted`, `pipelineMismatch` and `cannotExecute`
  appear in no other production file;
- `decisionNeeded`, `cannotVerify` and `budgetExhausted` appear outside the owner only in the
  files of an allowlist, each with the vocabulary it spells as its reason, and each listed file
  is asserted to still spell one of them (the shape of `InfrastructureReasonOwnerSpec`). The
  list after D15 (task 3.6a): `AttemptRecord` (the attempt result, its owner); `StateStopDto`,
  `StateStopMapper`, `StopDto` (round stop); `StateCheckMapper`, `UsageReportJsonMapper` (check
  verdict); `AttemptMapper` (round stop and check verdict). `StateJsonMapper` and
  `UsageTextRenderer` spelled the attempt result only and leave the list with their literals.
  The four escalation files are not on it, so a literal left in one fails the gate;
- a later task of this change that moves or renames a listed file moves its entry; the
  reached assertion fails until it does.

What the scan cannot see is a new escalation literal added inside a listed file; the identity
specs and review hold that. Test sources are not scanned: specs spell the words on purpose.

`AttemptResultOwnerSpec` is the same kind of scan, of every module's `src/main` Java, comments
stripped. It asserts that the literal `"qualityFailure"` appears in `AttemptRecord.java` alone,
and that a `case QUALITY_FAILURE` arm appears only in `StatusLineFormatter.java`, the one listed
exemption, asserted reached. The first holds the word; the second holds a sixth hand-written
mapping in any words. `qualityFailure` is the gated word because it is the set's only word no
other vocabulary and no other text uses: `passed` is also a key of a judge's reply and a word of
the briefing, and the other three are escalation kinds, held by `EscalationKindOwnerSpec`'s list.

`InventedStateBoundarySpec` scans `application/src/main` and `bootstrap/src/main`, comments
stripped, for `atStageStart(`: it appears only in the files of an allowlist, each with its
reason and each asserted reached. The list as read on 2026-12-15: `TakeFreshClaim`,
`TakeContainerFreshClaim`, `TaskTierLaw` (a fresh claim records no round);
`HostResumeMechanics`, `ContainerTipReader` (a branch with no state yet);
`AdHocTaskSynthesizer`, `TrackerTaskSynthesizer` (a new task). `TakeCrashAbort` and
`TakeQuarantinePark` are not on it.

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
rule for this change. *Amended 2026-12-16 (task 1.2 checked the text against the code as built).* The first wording
gave three one-line clauses. Two of them said more than was built: the attempt line of FR3
prints figures of the state after the event (`position=`, `stageAttempts=`), under names that
say so, and the summary of UX1 states a scope by the group a figure stands in (`pickup: …;
task: …`). The text below is the one the operator copies; it carries a fourth clause, for the
class D9's two amendments found (a record printed in Java's own notation). The findings are 1,
2, 4, 6, 7 and 21 of the 2026-10-28 run.

**Where.** `.claude/rules/logging.md`: the section below is inserted directly before the heading
`## Before you commit the line, check`, and the four checklist items are appended to that
section's list as items 10–13 (it holds items 1–9 today).

**The section, verbatim:**

```markdown
## A line names its subject and the scope of its numbers

An operator reads one task on four planes — the log, the ledger and its dashboard, the tracker
comments, `gnomish status` — and a line that names the wrong thing misleads more than a line
that is missing. Four clauses:

1. **A line rendered from an engine event or a lifecycle write names that event's own subject.**
   The attempt line names the stage, the attempt and the result of the round that finished (the
   event's key and its last recorded round), and never puts a counter of the state after it in
   their place; a figure of the state after the event is printed under a name that says so
   (`position=`, `stageAttempts=`). The failure: `attempt finished: attemptsUsed=0` after a pass
   printed the stage's counter, which a pass resets, instead of the attempt that finished.
2. **A number carries its scope: stage, pickup or task** (`docs/glossary.md`, "Attempt",
   "Pickup"). A ledger field spells the scope in its key (`stageAttempts`, `pickupRounds`,
   `pickupTokensByModel`, `taskRounds`, `taskTokensByModel`); a log line may print a group of
   figures under its scope's name (`pickup: rounds=…, wall=…, tokens=…; task: rounds=…,
   tokens=…`). A time of the line's own span (`startedAt`, `finishedAt`, `wallMillis` of a
   `taskOutcome` line) is the line's subject and needs no prefix. The failure: the canonical
   task summary took its attempts from the stage visit, its wall time from the pickup and its
   tokens from the whole task and named none of them, so a delivered task read `attempts=0`,
   and the dashboard added a returned task's whole usage once for every pickup.
3. **A label is derived from the thing written, never passed beside it.** A lifecycle commit's
   subject, its anchor word, its failure message and its push label all come from its
   `TaskLifecycleEvent`; an escalation's kind from `EscalationKind.word(report)`; an attempt's
   result from `AttemptRecord.Result.wire()`. A caller that hands a writer a label and the thing
   separately can hand it the wrong pair. The failure: the cleanup commit was logged as
   `event=COMPLETED` and the tracker-write confirmation as `event=RESUMED`, while `git log` said
   `gnomish: cleanup` and `gnomish: task write-confirmed`.
4. **A figure is printed in the factory's words, never in a programming language's own
   notation.** A record, a map of records or a `null` passed to a log call or appended to a
   report prints `TokenUsage[input=…]`; the forms of usage are `UsageText`'s, and an absent
   value has a word or a dash. The failure: `gnomish status`, the round's closing line and the
   execution's closing line each printed a usage record as Java renders it, and two text
   searches for the pattern each missed one of them.

The instances that exist are gated: `LifecycleEventOwnerSpec`, `LifecycleAnchorIdentitySpec`,
`EscalationKindOwnerSpec`, `AttemptResultOwnerSpec` and `UsageTextOwnerSpec` in `:bootstrap`,
and `OperatorReportTruthSpec`, which compares every anchor, attempt line, summary and ledger
line of one real flow with the task branch and asserts that the captured log holds no record
notation. A new line is held by review, against items 10–13 below. Introduced by
`fix-untruthful-operator-reports`.
```

**The checklist items, verbatim:**

```markdown
10. Whose subject does the line name? A line rendered from an event names that event's stage,
    attempt or commit; a figure of the state after it says so in its name.
11. What scope does each number carry — stage, pickup or task — and does its name, or the group
    it is printed under, say so?
12. Where does each label come from? From the value written (its event, its report, its
    result), never from a string or a constant the caller passes beside it.
13. Is any argument a record, a collection of records or a nullable? It is rendered by its
    owner, never by its `toString`.
```

The clauses rest on D6, FR3 and D15 (the first), D1 (the second), D6, D7 and D15 (the third) and
D9 (the fourth). On the branch they are verified by the specs the section names; the names in
the text were checked against the code by task 1.2.

**D14 — A failure arm's result carries the recorded state or none, never an invented one
(FR16, FR5).** *Added 2026-12-15: task 3.6 wired the holder of D3, and a crash after the engine
had started threw in `TaskSummary`'s constructor.* Two arms of
`ClaimedRunFailureDispatch.onFailure` end a claimed run with no state in hand, and each made one
up: `TakeCrashAbort.onCrash(TakeOrder, RuntimeException)` (`TakeCrashAbort.java:78`) and
`TakeQuarantinePark.park` (`TakeQuarantinePark.java:87`, behind `onQuarantine(TakeOrder,
BranchQuarantineException)` and `onViolation(TakeOrder, BoundaryViolationException)`) pass
`TaskState.atStageStart` of the pipeline's first stage: zero rounds, at a stage the task may
have left long ago. The summary read that as the record. A task with recorded rounds was
reported at its first stage with no usage, against the scenario "A pickup in which no engine ran
has spent nothing", which promises the task's recorded figures; and once the holder supplies the
baseline, `UsageFold.since` rightly refuses a baseline larger than the invented totals, after
the terminal writes. The other uses of `atStageStart` are true and stay: a fresh claim has no
recorded round (`TakeFreshClaim`, `TakeContainerFreshClaim`, and `TaskTierLaw.park`, reached
from a fresh claim only), the resume readers return it for the legal shape of a branch with no
state yet (`HostResumeMechanics`, `ContainerTipReader`), and the synthesizers make a new task
(`AdHocTaskSynthesizer`, `TrackerTaskSynthesizer`). `ResumeLawBinding` and
`TaskTierLaw.parkUndescribed` are handed the state the resume read.

The decision has three parts.

1. *One reader for both arms.* `RecordedStateRead` in `app/take` (the model is
   `RecordedRoundsRead`) has one method, `read(Path cloneDir, String taskId)`, which returns the
   state of the task's registered commit, or none. It calls
   `TaskStoreGit.readRecordedState(Path worktree, String taskId)` in the factory clone
   (`order.run().cloneDir()`): the register's ref store is the clone's on both media, and
   `RecordedRoundsRead` and `lastDecision` already read there. It therefore needs no worktree,
   starts no fetch, takes no lock, and re-enters none of the resume or salvage machinery whose
   failure may be what the arm is reporting. It never throws: no register and no state envelope
   are "none"; a read that failed is "none" and one WARN under a new operator event,
   `SUMMARY_STATE_UNREADABLE`, with the failure (`ABORT_FACTS_UNREADABLE` in `TakeCrashAbort`
   is the model). A failed read is one that did not run to its own exit or whose record does
   not parse; a git read that ran to a fatal exit (a directory that is no repository) is
   read as absence one layer down, in `VerifiedTip.answered` and `GitShowTip.readAtRegister`,
   for every reader of the register, and separating the two there is NG12. The arms read
   before they run the abort or the park, and neither protocol changes (D12).
2. *The result says when it has no state.* `TakeResult.Aborted(TaskState finalState,
   UntrustedText cause)` and `TakeResult.AwaitingHuman(TaskState finalState, ParkReason reason,
   String report)` take a `@Nullable TaskState`, and so do `AbortFuse.handle` and
   `AbortHandler.handle`, which pass it through; `Delivered` and `Revoked` keep theirs. The
   engine's sites are untouched, and NullAway names every reader: `TaskSummaryAssembler`, and
   `RunSummaryAccumulator` until task 4.1a hands it the summary.
3. *The summary of a result without a state claims the outcome and the wall time only.*
   `TaskSummary.crashed(Duration)` becomes `withoutState(Outcome, parkReason, Duration)`: no
   stage, zero attempts, usage of zero rounds for the pickup and the task, and no call of
   `since`. Its callers are `TaskSummaryAssembler` for a result with no state,
   `SlotOutcomeLog.crashed` and `TaskOutcomeLineAssembler.crashed` (the ledger line of a crashed
   slot, task 4.1). The zeros are the form the delta already states for a crashed slot
   ("has spent nothing it can name"); the WARN of part 1 says why a state was not read. The
   summary line of such a result reads `stage=none` (as built in task 3.7): `pipelineEnd` is a
   position a state names, and this summary had no state to name one.

*Rationale:* the recorded totals are the one figure that makes pickups add up to the task (D2).
The baseline is the recorded totals at the pickup's first run start and the record only grows
within a pickup, so the state read at the end extends the baseline by construction, and the
next pickup starts from the same figure: the rounds a crashed pickup recorded are counted once,
in its own line. A refusal of `since` stays what D2 says it is, a broken record.
*Alternative zero:* no state on a failure arm's result at all, the stateless summary every
time. Rejected: a pickup that recorded rounds and then failed on its tracker write would report
zero, and the next pickup's baseline already holds those rounds, so they would belong to no
pickup, with nothing red. That is the loss NG8 accepts only for a killed process, which writes
no line. *Alternative rejected:* read the state as the resume paths do, through
`ResumeMechanics`. It needs a bootstrapped branch per medium, and the bootstrap is among the
things that crashed. *Alternative rejected:* keep the last state the engine's events carried in
the holder. It misses a round recorded without an event, the alternative D2 rejects.
*Alternative rejected:* catch the refusal of `since` and report a pickup with no engine run. The
line would be visible and wrong. *Alternative rejected:* a new `TakeResult` variant for a
stateless end. Every exhaustive switch over the nine variants would gain an arm that repeats
`Aborted`'s or `AwaitingHuman`'s.

**D15 — The attempt result's word has one owner (FR3; the pickup condition of NG11, met).**
*Added 2026-12-16: task 3.7 rendered the attempt line, whose scenarios require the result as
`passed` and `qualityFailure`.* D7 and NG11 deferred an owner for this vocabulary on the premise
that this change adds no reader of its words, with the pickup condition "a further place that
prints their words". The attempt line of FR3 is that place, so the premise was false for this
one set of the three; for the round's stop and the check verdict it holds (task 3.7 prints
neither). The spellers as read on 2026-12-16, each a five-arm `switch` over
`AttemptRecord.Result` (`PASSED`, `QUALITY_FAILURE`, `CANNOT_VERIFY`, `DECISION_NEEDED`,
`BUDGET_EXHAUSTED`, an enum with no members): `StateJsonMapper.toResult(AttemptRecord.Result)`
with its reader `fromResult(String)`, which throws `IllegalArgumentException("Unknown
AttemptRecord.Result: " + result)`; `AttemptMapper.toResult(AttemptRecord.Result)`;
`UsageReportJsonMapper.toResult(AttemptRecord.Result)`; `UsageTextRenderer.renderResult(UsageRow)`.

The enum owns its word, as `DecisionScope` does: each constant is constructed with it,
`wire()` returns it, and `fromWire(String)` returns the constant a token names or empty. The
four spellers and the attempt line (`OutcomeLines.attemptFinished(EngineEvent.AttemptFinished)`)
call `wire()`; `StateJsonMapper` reads through `fromWire` and keeps its exception and message
for an unknown token. `AttemptMapper` returns to a package-private class and loses `toResult`:
task 3.7 had made both public so that the log line could borrow the status document's mapper. The state file
is a persisted format, so the five words are never renamed, and the owner's spec spells them by
hand as the record of the format (D7's rule for the kinds). `StatusLineFormatter.resultLabel
(AttemptRecord.Result)` stays: the status text shows a spaced label (`quality failure`) inside a
sentence for a human, which no document carries and no reader parses.

*Alternative zero:* no word in the line, the constant's name (`PASSED`). Rejected: the scenarios
of FR3 name the words, and an operator would read one result under two spellings in the log and
in `gnomish status --json`. *Alternative rejected:* spell the words a fifth time in the log class
and add it to `EscalationKindOwnerSpec`'s list. Its case: no file outside task 3.7 changes. It
is the hand-kept copy `manual-sync-pairs.md` forbids once a shared module exists, and the
pickup condition of NG11 names exactly this event. *Alternative rejected:* the log line calls
`AttemptMapper.toResult` (the form task 3.7 first built). Its case: no new copy and one changed
modifier. It makes the mapper of one document the owner of a word four other writers spell, by
the accident of who was reached first, widens that mapper's visibility for it, and leaves the
four copies in place. *Alternative deferred (NG11):* the round's stop and the check verdict in
the same task. They have no new consumer here, and their words sit in `@JsonSubTypes` names and
DTO strings whose move is a design of its own.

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
- [The crash arm gains a git read at the moment something has just failed] → one local read
  of the register in the clone, bounded by the subprocess deadline, with no fetch and no lock;
  a failure of the read is a WARN and a summary without a state, never a second crash (D14).
- [A project still running a `usage-report` stage posts a second, differently counted report]
  → release notes and the operator guide say the stage is optional and what to call instead.

## Migration Plan

One release. Ledger files already on disk are read by the rule of D5 and age out with the
existing retention. Rollback is the previous release: it reads lines of the new format as
`taskOutcome` lines with no `tokensByModel`, which its aggregator already tolerates.
