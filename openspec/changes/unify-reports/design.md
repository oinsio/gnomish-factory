# Design: unify-reports

Path prefixes used below:

- `A` = `application/src/main/java/com/github/oinsio/gnomish`
- `D` = `domain/src/main/java/com/github/oinsio/gnomish/domain`
- `AG` = `adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git`
- `SD` = `sandbox/docker/src/main/java/com/github/oinsio/gnomish/sandbox/environment`
- `EC` = `executor-contract/src/main/java/com/github/oinsio/gnomish/executorcontract`
- `BT` = `bootstrap/src/test/groovy/com/github/oinsio/gnomish`

Line numbers are those of the working copy on 2026-12-24, before the sibling changes land. Task
0.1 reads the code as the siblings left it.

## Context

See `proposal.md`, "Why", for the copies and their differences. This section holds only what
shapes the approach.

The reports the factory gives, and what stands behind each today:

| Report | Renders | One value behind them today | This change |
|---|---|---|---|
| `gnomish status <task>` | text, JSON | yes: `A/status/StatusReport.java:81`, built once (`AG/BranchStateReader.java:125-135`) and printed by `StatusTextRenderer` and `StatusReportJsonMapper` | reads the outcome word from its type (D8) and the check mapping from the shared wire parts (D11) |
| the shape report of a refused branch | text, JSON | yes: the shape, printed by `A/app/BranchShapeReportRenderer.java` | used by `usage` too (D9) |
| the task list | text, JSON | partly: `A/app/port/git/TaskListRow.java:37-42` is one row, and the text decides the outcome cell itself (`A/app/TaskListRenderer.java:85-99`) | the row answers where the task stands (D8) |
| `gnomish usage <task>` | text, JSON, Markdown | no: three renderers over raw rows (`A/app/UsageCommand.java:111-117`) | the usage report (D1) |
| the usage block of the finish comment | Markdown | no: `A/status/TrackerReport.java:138-150` calls the Markdown renderer over the rounds | the usage report (D1) |
| the head of a park or finish comment | comment text | yes: `StatusReport.withoutRounds` (`A/status/TrackerReport.java:69-72`) | unchanged |
| `gnomish board` | text, JSON, the dashboard's blocks | yes: `A/board/BoardModel.java`, with `BoardLabels` for the annotations | the park reason word moves to its type (D6) |
| `gnomish boxes` | text, JSON | yes: `List<InventoriedBox>` and `BoxRemovalReport` | the role word comes from its type (D7) |
| the summary line of a pickup | log line, and the `taskOutcome` ledger line built from it | yes for the line: `A/status/TaskSummary.java`. It is assembled in two places | one assembler, one outcome type (D4, D5) |
| the dashboard's history blocks | HTML | `A/dashboard/LedgerHistoryView.java`, with sums of its own | sums by the usage fold (D3), the outcome by its type (D4) |

Three reports already have the shape this change asks for: the status report, the board and
the boxes inventory. The usage report does not, and the summary and the list have it in part.

Constraints.

- The git code stays a standalone library. No type of git enters `domain` or `application`.
  The usage walk hands the application text and domain values (D10).
- Stable requirements fix the text of many reports. This change alters the forms the proposal
  names in "What Changes", and no other. Every other printed character is pinned by a spec
  before the code moves
  (D13).
- The sibling changes move types this design names: `ParkReason` to `domain`
  (`unify-run-ending`, design D4), `RunEnding` in `domain` (its D1), the one parse of a
  registered commit that hands back the task record (`single-entry-task-run`, design D5), the
  stamp as the only source of a role (`own-sandbox-box`, design D5). This design builds on them
  by name. Task 0.1 checks each.
- Three scenarios of the siblings fix a text or a code this change alters. This change modifies
  each requirement explicitly, layered on the sibling's delta (D18).

## Goals / Non-Goals

**Goals:** one value behind the renders of the usage report; one owner for each figure of a
round; one type for each word set that a report and the ledger share; one read of the task's
record for `status` and `usage`.

**Non-Goals:** the ledger and the snapshot as owned formats (NG1 of the proposal); the printed
forms of durations, counts and moments (NG2); the sentences of tracker reports (NG3). No class
of the engine is changed. No requirement of the state file is changed.

## Domain model

| Concept | Pattern | Module | Why |
|---|---|---|---|
| **Agent time** of a round, **checks time** of a round | queries of the value object `AttemptRecord` | `domain` | The properties of the round are enough to answer both. The rule "which participants count" is a definition of the domain, not of a renderer. |
| **Round times** of several rounds | value object `RoundTimes` | `domain` | Two durations that are always summed over the same rounds and printed together. |
| Token arithmetic | domain service `UsageFold` (exists) | `domain` | Design D15 of `define-executor-contract` made it the one owner. This change routes the last two consumers through it. |
| **Park reason** with its word | value object (enum) | `domain`, after `unify-run-ending` | The word is part of the value, as `EscalationKind.word` and `AttemptRecord.Result.wire()` are. |
| **Recorded outcome** with its word | value object (sealed type) | `domain` | Same reason. |
| **Pickup outcome** | value object (enum) | `application`, package `status` | It is a projection of a run ending for an operator. Which endings make a summary is a rule of reporting. |
| **Usage report** | value object, a read model | `application`, package `usage` | It is built from domain values and holds no rule of the domain. Two usage reports of equal rounds and totals are equal. |
| **Standing** of a listed task | value object (sealed type) | `application`, port package `app/port/git` | It is what one row of the list says. The shape and the outcome it is derived from are domain values. |
| **Role** of a factory object with its word | value object (enum) | `sandbox/docker` | The role is a concept of the sandbox, and the word is the value of its Docker label. |

No entity has a new state, so no state table is added. No aggregate is added: a report changes
nothing.

## Decisions

**D1. The usage of a task is one value, made only from usage that agrees with the record.**

*Context:* driven by FR1, FR3, NFR-O1, NFR-S1 and G1.

A new record `A/usage/UsageReport.java` holds everything the renders of a usage report print:

- `rounds`: one `UsageRound` for each recorded round, in order. It holds the `AttemptRecord`,
  the round's tokens summed over its participants and models (`TokenUsage`), its agent time
  (`Optional<Duration>`) and its checks time (`Duration`).
- `stages`: one `UsageStage` for each stage, in the order of first appearance. It holds the
  stage name, the number of rounds, the agent time, the checks time, the tokens and the cost of
  the stage.
- `totals`: the recorded `UsageSnapshot`, with the agent time, the checks time and the elapsed
  time of the task, and the token counts by role and by model.

It has two factories, and both take a `RecordedUsage.Agreed`
(`A/status/RecordedUsage.java:42`), whose constructor is private. So a usage report cannot be
built from rounds that fold to other totals than the branch records. That is the gate the
stable scenario "A mismatch between the fold and the tip is an error" asks for, and it becomes
a property of the type.

- `UsageReport.asOf(RecordedUsage.Agreed usage, Instant now)`: the elapsed time ends now. It
  is what `gnomish usage` prints.
- `UsageReport.asRecorded(RecordedUsage.Agreed usage)`: the elapsed time ends at the end of the
  last recorded round. It is what the finish comment prints. The rule for that end is written
  today inside the Markdown renderer (`A/status/UsageMarkdownRenderer.java:80-88`), and it moves
  into the factory.

Every sum is computed in the factories, by `UsageFold` and by `RoundTimes` (D2). The three
renderers take a `UsageReport` and format it:

| Renderer | Today takes | After |
|---|---|---|
| `A/app/UsageTextRenderer.java:41` `render(List<UsageRow>, UsageSnapshot)` | rows, folds each (`:54`), picks the wall time (`:68-74`) | `render(UsageReport)` |
| `A/status/UsageMarkdownRenderer.java:56`, `:80` `render(Agreed, Instant)`, `renderRecorded(Agreed)` | rounds, groups by stage (`:148-154`), folds (`:139`), sums times (`:163-184`) | `render(UsageReport)` |
| `A/usage/json/UsageReportJsonMapper.java:58` `serialize(String, List<UsageRow>, UsageSnapshot)` | rows | `serialize(String, UsageReport)`. It maps `rounds` and `totals` and prints what it prints today. |

The JSON keeps every participant entry, so it reads the `AttemptRecord` of each `UsageRound`.
Mapping a value to a document is not a computation. The document of `usage --json` does not
change, by one byte.

The text of a stage name, a model id and a check label reaches the report as it is recorded,
and each renderer passes it through the exit of its plane as today
(`A/status/UsageMarkdownCells.java:46-51`). The usage report holds no rendered string.

`A/status/UsageMarkdownRenderer.java`, `UsageMarkdownCells.java` and `UsageMarkdown.java` move
to the package `A/usage`, beside the value they print. `A/status/TrackerReport.java:146` builds
`UsageReport.asRecorded(agreed)` and hands it to the Markdown renderer.

*Rationale:* the three renders can then be compared against one value, and a new figure is
added in one factory.

*Alternatives rejected:* (0) No value: correct the agent time in the text renderer and leave
three assemblies. The next figure is again computed per renderer, and nothing can be asserted
about "the usage of this task" apart from its printed forms. (1) Put the report in `domain`.
It is the strongest alternative, because the figures are domain facts. It is rejected because
the report is a selection and a grouping for a reader (rows per round, lines per stage), and
the facts it groups already have their owners in `domain`. (2) One renderer with three output
modes. The three forms differ in grain and in plane, and one class would hold three layouts.

**D2. The agent time and the checks time are answers of the round.**

*Context:* driven by FR2, FR3 and G2.

`AttemptRecord` (`D/engine/AttemptRecord.java:101`) gains two queries:

- `agentTime()` returns `Optional<Duration>`: the sum of `wallTime()` over the entries of
  `usage()` whose role is `TRANSFORM` and whose wall time is not null. It is empty when no such
  entry exists.
- `checksTime()` returns `Duration`: the sum of `duration()` over `checkResults()`.

A new record `D/engine/RoundTimes.java` holds `Duration agent` and `Duration checks`, with the
factory `RoundTimes.over(List<AttemptRecord>)`. It adds the agent time of every round that has
one, and every checks time.

Which rule, and why. The two rules of today are "the first transform participant" and "the sum
over transform participants". The stable specs require neither. The scenario "Markdown usage
carries the stage, role and model tables" of `cli/task-inspection` names an agent time for each
stage and gives no rule for it. The scenario "Round metrics carry wall time, tool aggregates
and per-model tokens" of `pipeline/stage-engine` gives each usage entry its own optional wall
time and names no entry as the first. So the rule is a decision of this change, and the delta
adds it as a requirement. The sum is chosen, for two reasons.

1. The sum is what the factory already publishes. The Markdown of `gnomish usage` and the
   usage block of the finish comment sum over every `transform` entry
   (`A/status/UsageMarkdownRenderer.java:163-173`), and the finish comment is the figure an
   operator reads for a delivered task. Taking the first entry everywhere would change two
   published reports. Taking the sum changes none for a record with one transform entry, and
   every record written today has one (`D/engine/Participants.java:32`).
2. The tokens of the same text row are "summed over participants and models by the one usage
   fold" (scenario "Text usage is a stage and round table with totals" of
   `cli/task-inspection`). A row whose tokens are of every participant and whose time is of one
   would describe two different sets.

The requirement of `executor/infrastructure-retry` on a request that is issued again is no
ground for this rule. It speaks of the tries of one request and how they are recorded as one
entry. It says nothing of several `transform` entries in one round.

"Unknown" is kept as its own answer, because the text prints `-` for it today and the status
contract says "`wallMillis` on an entry is optional". A sum over rounds counts the known ones,
which is what the Markdown does today. So no printed character changes for a record with one
transform entry.

Consumers: `A/usage/UsageReport.java` (D1) for the three renders, and
`A/status/StatusLineFormatter.java:174-178` (`totalMillis`), which becomes
`record.checksTime().toMillis()`.

*Alternatives rejected:* (0) No owner: make the text renderer sum as well. Two functions then
hold the same rule, which is the state this change removes. (1) The first participant in both.
It drops reported time, and it contradicts reason 1. (2) A function in `UsageFold`. `UsageFold`
folds usage into a snapshot, and a time of a round is not part of the snapshot. The round
already holds everything the answer needs.

**D3. Token counts are added by the usage fold, and the twin type is removed.**

*Context:* driven by FR4 and NFR-C1.

`UsageFold` (`D/engine/UsageFold.java`) gains two public functions: `sum(TokenUsage,
TokenUsage)`, which is private today (`:181-187`), and `cached(TokenUsage)`, the cache creation
plus the cache read. `count(TokenUsage)` exists (`:123`).

`A/serveobservability/LedgerTokenUsage.java` is deleted. Its class comment gives the reason it
exists: the package "must not pull in the engine module's wiring". The record imports
`domain.engine.TokenUsage` itself (`:3`), and `TokenUsage` is an inert record with no wiring.

Duties of `LedgerTokenUsage`, read from the code, each with its carrier:

| Duty | Carrier |
|---|---|
| Holds four counts, compared by content | `TokenUsage` |
| Refuses a negative count (`:25-30`, `:46-51`) | Task 3.1 reads `TokenUsage` and adds the same refusal there if it is absent, with a spec. |
| `of(TokenUsage)` (`:36-38`) | deleted: no conversion is left |

Callers, from a grep over the main sources:
`A/dashboard/LedgerHistoryView.java:30`, `A/dashboard/HistoryTokens.java:25`, `:48-57`,
`:60-74`, `A/dashboard/DashboardTokensCardRenderer.java:36`, `:79`, `:99-110`,
`A/serveobservability/TaskOutcomeLineAssembler.java:120-122`, `:147-151`,
`A/serveobservability/RunSummaryAccumulator.java:62-66`,
`A/serveobservability/TaskOutcomeLine.java:60-62`, `A/serveobservability/RunSummaryLine.java:33`,
`A/serveobservability/json/LedgerJsonMapper.java:231-240`. Each takes `TokenUsage`.

After: `HistoryTokens` merges by `UsageFold.sum` and totals by `UsageFold.count`.
`DashboardTokensCardRenderer` reads `UsageFold.count` and `UsageFold.cached`.
`A/app/UsageTextRenderer.java:63` reads `UsageFold.cached` through the usage report. The two
conversions (`RunSummaryAccumulator.java:62-65`, `TaskOutcomeLineAssembler.java:147-150`) are
deleted.

This withdraws an exemption on purpose. Design D10 of the archived `define-executor-contract`
named the dashboard's history as the one place that may add token counts outside `UsageFold`,
because it adds figures of ledger lines over JSON with no domain type. The gate
`BT/architecture/UsageFoldOwnerBoundarySpec.groovy` holds that exemption in three rules (`:29`,
`:50`, `:53`, `:60`) and names `LedgerTokenUsage` in its pattern of usage types (`:40`). The
ground is gone: the history reads `TokenUsage`, a domain type. So the exemption is deleted
with the sums, and the gate allows the owner alone. There is one gate for the rule "token
counts are added by `UsageFold`", the one that exists. No second spec states it (D15).

`HistoryTokens.grandTotal` adds with `Math.addExact` (`:51-55`), and `UsageFold.count` adds
with `+`. Task 3.1 keeps the overflow behaviour of the page by a spec: if the page's total
relies on the exact addition, `UsageFold.count` and `sum` take it, for every consumer.

*Alternatives rejected:* (0) No change: declare `LedgerTokenUsage` and `TokenUsage` a pair.
Both ends are in modules that share a classpath, so the pair rule asks for one type. (1)
`plus` and `total` as methods of `TokenUsage`. It is the strongest alternative, because a value
object with its own arithmetic is the usual shape. It is rejected because design D15 of
`define-executor-contract` gave the arithmetic to `UsageFold` so that the rule "an absent cost
stays absent in a sum" has one place, and nothing found here argues against that layout.

**D4. The outcome of a pickup is one type with its word, and one tally counts it.**

*Context:* driven by FR5, NFR-R2 and G3.

`A/status/TaskSummary.Outcome` (`A/status/TaskSummary.java:169-196`) becomes the top-level enum
`A/status/PickupOutcome.java`, with what it has today (`word()`, `worthLookingAt()`) and two
additions:

- `PickupOutcome.ofWord(String)` returns `Optional<PickupOutcome>`.
- `PickupOutcome.of(RunEnding ending)` returns `Optional<PickupOutcome>`. It is one switch over
  the sealed type with no `default`: a delivered ending is `DELIVERED`, a parked ending is
  `AWAITING_HUMAN`, an aborted ending is `ABORTED`, a revoked ending is `REVOKED`, a park owed
  is the constant `unify-run-ending` adds in its task 5.8, and a skipped ending, "nothing to
  do" and a stopped run are empty.

`A/serveobservability/TaskOutcome.java` is deleted. Its callers and their carriers:

| Caller | Today | After |
|---|---|---|
| `A/serveobservability/TaskOutcomeLine.java:52`, `:69` | a component of the line | `PickupOutcome` |
| `A/serveobservability/TaskOutcomeLineAssembler.java:130-137` (`outcomeOf`) | converts one enum to the other | deleted |
| `A/serveobservability/json/LedgerJsonMapper.java:208-215` (`toOutcome`) | a word table | `outcome.word()` |
| `A/dashboard/LedgerAggregator.java:154-165` (`parseOutcome`) | a word table | `PickupOutcome.ofWord`. An empty answer skips the line, as the stable scenario "An unknown outcome is skipped" asks. |

A new class `A/serveobservability/OutcomeTally.java` counts outcomes: `add(PickupOutcome)` and
`counts()`, which returns the `OutcomeCounts` of today. `add` is a switch with no `default`.
`A/serveobservability/RunSummaryAccumulator.java:46-52` and
`A/dashboard/LedgerAggregator.java:96-131` both hold one.

*Alternatives rejected:* (0) No type: keep two enums and declare the pair. Both are in one
module. (1) The word on `RunEnding` in `domain`. A run ending has eight members and a pickup
has a summary for five of them, so three members would carry a word nobody prints. (2) Count
with a map from outcome to number. `OutcomeCounts` is the type the ledger line and the day row
already carry, and a map would add a conversion.

**D5. One function assembles the summary of a pickup from the run ending.**

*Context:* driven by FR6 and G4. This takes up NG4 of `unify-run-ending`.

A new class `A/status/PickupSummaries.java` holds the `PickupHolder` and one function:

`Optional<TaskSummary> summaryOf(String taskId, RunEnding ending, @Nullable TaskState finalState,
@Nullable EscalationReport escalation, Duration wall)`.

It answers empty when `PickupOutcome.of(ending)` is empty. It builds `TaskSummary.withoutState`
when the state is null, and `TaskSummary.of` with the baseline of the pickup otherwise. The
park reason is `ending.parkReason()`, which `unify-run-ending` gives every ending.
`TaskSummary` carries the reason as a `ParkReason` after that change, and its factories take a
`PickupOutcome`.

`A/app/take/TaskSummaryAssembler.java` is deleted. Its duties, read from the code:

| Duty | Carrier |
|---|---|
| Maps a take result to an outcome, or to no summary for the results that are no pickup (`:72-91`) | `PickupOutcome.of(result.ending())` |
| Passes the park reason of an awaiting-human result (`:79`) | `result.ending().parkReason()` |
| Builds a summary without state when the result has none (`:107-109`) | `PickupSummaries.summaryOf` |
| Takes the escalation of the pickup from the holder (`:113`) | the caller passes `pickups.escalation(taskId).orElse(null)`, through `PickupSummaries.ofTake` below |
| Takes the baseline of the pickup from the holder (`:115`) | `PickupSummaries.summaryOf` |

To keep the callers of a take result at one line, `PickupSummaries` has a second entry,
`ofTake(String taskId, TakeResult result, Duration wall)`. It reads `result.ending()`, the
final state the result carries and the escalation of the holder, and calls `summaryOf`. It
holds no switch over the outcome.

A slot that died with no take result has a summary too, and two places build it today, each
by `TaskSummary.withoutState(ABORTED, null, wall)`: `A/app/serve/SlotOutcomeLog.java:181` for
the summary line, and `A/serveobservability/TaskOutcomeLineAssembler.java:97` (`crashed`) for
the ledger line. `PickupSummaries` gets a third entry for them, `ofCrashedSlot(Duration wall)`.
It answers the summary without state whose outcome is `ABORTED` and whose park reason is
absent. It takes no ending, because a crashed slot has none. Both places call it, so the line
and the ledger line of a crashed slot are built by one function. The printed line and the
ledger line stay as they are.

The spec of the deleted assembler, `AT/app/take/TaskSummaryAssemblerSpec.groovy`, carries the
only markers of two stable scenarios of `observability/factory-logging`: "A crashed pickup
keeps the rounds it recorded" (`:130`) and "A quarantined task keeps its recorded figures"
(`:151`). Both features move to `PickupSummariesSpec` with their markers, rewritten over
`ofTake`. The other features of that spec are compared with `PickupSummariesSpec`, and a case
that is missing there is moved too.

Callers of `TaskSummaryAssembler`, from a grep over the main sources, each moved to
`PickupSummaries.ofTake`: `A/app/BareTakeResult.java:47`, `A/app/TakeDispatcher.java:125`,
`A/app/serve/SlotOutcomeLog.java:142`, `A/app/serve/TakeSlotRunner.java:172`,
`A/serveobservability/TaskOutcomeLineAssembler.java:75`. It is constructed at
`A/app/SlotWiring.java:129` and passed through `A/app/LedgerWriters.java`,
`A/app/ServeAssembly.java`, `A/app/ObservabilityAssembly.java` and
`A/serveobservability/writer/TaskOutcomeLedgerWriter.java`.

`A/status/SummaryAccumulatorListener.java:102-136` calls `summaryOf` with
`RunEnding.of(outcome)`, the final state of the outcome and the report of an escalated
outcome. Its switch over the engine's outcome is reduced to reading the state and the report.
The `Kept in sync with` markers of both classes are removed, and the pair leaves the list of
declared pairs.

`A/serveobservability/TaskOutcomeLineAssembler.java:143-145` (`parkReasonOf`) reads the park
reason from the take result beside the summary. After: the line takes it from
`summary.parkReason()`, so the ledger line and the summary line cannot name two reasons.

*Alternatives rejected:* (0) No change: the pair stays declared, as `unify-run-ending` left it.
Every new ending is then mapped twice. (1) `TakeResult` builds its own summary. The result
would need the pickup holder, which is a listener of the engine. (2) `RunEnding` builds the
summary in `domain`. The summary holds the pickup's baseline and the wall time of the process,
which are facts of `application`.

**D6. A park reason carries its word.**

*Context:* driven by FR7, UX1 and G3. This takes up the first part of NG14 of
`unify-run-ending`.

`ParkReason` gains `word()`: `escalation`, `checkpoint`, `infra`. The enum is in `domain` after
`unify-run-ending` (its D4).

| Place | Today | After |
|---|---|---|
| `A/board/BoardLabels.java:69-75` (`parkReasonLabel`) | a word table | deleted. Its callers read `reason.word()`: `A/app/BoardTextRenderer.java`, `A/board/json/BoardJsonMapper.java`, `A/dashboard/DashboardAttentionCardRenderer.java`. The comment of `A/board/json/AwaitingHumanRowDto.java` is corrected. |
| `A/serveobservability/json/LedgerJsonMapper.java:217-226` (`toParkReason`) | a word table | `reason.word()` |
| `A/status/AnchorLog.java:143-149` | prints the `String` the summary carries, which is the constant's name | prints `summary.parkReason().word()` |
| `A/app/take/TakeResultDescription.java:33` | `"parked (" + awaitingHuman.reason() + "): "`, the constant's name. It is the line of the batch summary of `take` (`A/app/TakeBatchOutcome.java:87`) and of the drain report (`A/app/serve/DrainReport.java:38`). | `awaitingHuman.reason().word()` |
| `A/app/take/RevocationReason.java:25` | `"task parked awaiting human (" + awaitingHuman.reason() + ")"`, in the message of a revocation | `awaitingHuman.reason().word()` |
| `A/app/TakeDisposition.java:143` | `"Task is parked awaiting a human (" + reason + "). "`, the reason of a skipped take | `reason.word()` |
| `A/app/serve/SlotOutcomeLog.java:87` | the DEBUG line `slot for task {} parked ({})` with the constant | `awaitingHuman.reason().word()` |

The first two print the same words as before. The other five are the alteration the proposal
declares: the name of the constant becomes the word. `(ESCALATION: attemptsExhausted)` becomes
`(escalation: attemptsExhausted)` in the summary line, and `parked (ESCALATION): …` becomes
`parked (escalation): …` in the result line. The delta modifies the stable scenario "Exhausted
attempts are named" of `observability/factory-logging`, and a task corrects the guide
(`docs/guides/operator-guide-observability.md:325`, `:330`). Three scenarios of the siblings
name the upper-case word in the summary line, and D18 modifies them.

The last four places are the ones NG3 of the proposal first left out. They are taken up,
because each is one call of the same owner and the sentence around the word stays as it is.
Without them the requirement "None of these places SHALL print the name of a constant" would
be false on the day it is archived. Only the word inside the brackets changes. The sentences
stay deferred (NG3).

The list of places is closed by a search, not by memory. Task 4.7 lists every main source of
`application` that formats a `ParkReason` into text (a string concatenation, a format
argument of a log line, `String.valueOf`, `name()`), and each hit is one of the seven places
above or is added to this table through `/opsx:update`.

What stays, by name. The labels and markers a tracker adapter writes for a park are not words
of a report. They stay with the adapter. The note the in-memory tracker writes into its own
thread, `parked (INFRA): …`
(`adapters/src/main/java/com/github/oinsio/gnomish/adapter/tracker/inmemory/InMemoryWriteOps.java:56`),
is the adapter's text in its tracker, and it stays. Pickup: the change that gives the tracker
adapters one text for a park note.

*Alternatives rejected:* (0) No change: three places, two spellings. (1) Keep the upper-case
name in the log and make the other three places follow. Two of them are JSON documents with
readers (`gnomish board --json`, the ledger), and the stable requirement "AwaitingHuman column
with park reasons" names the lower-case words. (2) Keep both: a `word()` for documents and the
constant's name for the log. A name of a Java constant is then still a printed word, which is
what design D11 of `unify-run-ending` removed for shapes and run states. Q1 of the proposal
asks the owner to confirm the choice. (3) Leave the four result lines and narrow the
requirement to the summary line, the board, the ledger and the dashboard. An operator would
still read `parked (ESCALATION)` in the batch summary beside `(escalation: …)` in the summary
line of the same pickup, which is the defect this decision is about.

**D7. A role carries its word, and the sweep prints it.**

*Context:* driven by FR8, UX2 and NFR-R2. This takes up NG8 of `own-sandbox-box`.

`ObjectRole` (`SD/ObjectRole.java:19-29`) gains `word()`. For a stampable role it returns the
label (`main`, `judge`, `verification`, `guard`, `seed-helper`, `salvage-helper`, `probe`). For
`UNRECOGNIZED` it returns `InventoriedBox.UNRECOGNIZED`
(`A/app/port/run/InventoriedBox.java:28`), the word the inventory already prints. `label()`
stays, for the stamp alone.

`SweepVerdictEmitter.roleLabel` (`SD/SweepVerdictEmitter.java:99-101`) is deleted. Its callers
read `c.role().word()`: `SD/SweepVerdictEmitter.java:53`, `:77`,
`SD/SandboxLifecycleDecision.java:167` and `SD/SandboxLifecycleAging.java:59`. `SD/BoxReading.java:51`
reads `word()` in place of `label()`.

What changes on the wire: `main-box` becomes `main` in the role of a sweep verdict, in its
reason, in the sweep's log line and in the `role` field of a `sweepAction` line. Every other
role prints the word it printed. The dashboard reads the `role` of a line into a row
(`A/dashboard/SweepActionAggregator.java:102`) and tests no value of it, so a line of an older
build is counted as before. A spec feeds a line with `main-box` to prove it.

The role stays text in the ports of `application` (`InventoriedBox.role`,
`A/app/sandboxlifecycle/SweepVerdict.java:41`). The enum is private to the sandbox, and a
report only prints the role. The owner is enforced on the sandbox's side, where the word is
produced (D15).

*Alternatives rejected:* (0) No change: one box keeps two names. (1) Make everything say
`main-box`. The label is on every Docker object that exists, and `gnomish boxes --json` has
readers. (2) Move the role enum to `application` so that the reports hold a type. The sweep's
decision matrix is the sandbox's, and the reports would gain a type they only print.

**D8. A recorded outcome carries its word, and a row of the list says where the task stands.**

*Context:* driven by FR9, FR10 and G3.

`RecordedOutcome` (`D/engine/RecordedOutcome.java`) gains `word()`: `completed`, `paused`,
`escalated`, `aborted`, by a switch with no `default`.

`TaskListRow.Read` (`A/app/port/git/TaskListRow.java:37-42`) carries the outcome as a
`@Nullable RecordedOutcome` in place of a `String`, and gains one query, `standing()`, which
returns a sealed `Standing`:

| Member | When | Text cell | JSON |
|---|---|---|---|
| `Refused(String phrase, String diagnosis)` | the disposition of the shape is quarantine | the phrase | `diagnosis`, `inProgress: false`, and `outcome` when one is recorded |
| `Ended(RecordedOutcome outcome)` | an outcome is recorded | `outcome.word()` | `outcome`, `inProgress: false` |
| `InProgress()` | no outcome, and the tip carries state | `in progress` | `inProgress: true` |
| `NotStarted()` | no outcome, and the tip carries no state | `-` | `inProgress: false` |

The order of the rows is the order of the tests in `A/app/TaskListRenderer.java:85-99` today.
The JSON keeps printing `diagnosis` for every shape that has one, as `:154-156` does.

The field `outcome` of the JSON row is not derived from the standing. It stays the recorded
outcome of the row, for every row, as `A/app/TaskListRenderer.java:141-147` prints it today. So
a refused row keeps its outcome: a foreign range above a parked run prints
`"outcome": "escalated"` beside its diagnosis, as today. The JSON row is built from the row's
fields, and the standing adds `inProgress` alone. A renderer that printed the JSON by a switch
over `Standing` would lose that field, and the pin of task 2.1 holds a row of that kind.

A row of a branch git refused to read (`TaskListRow.Unread`, `:148-149`) has no standing. Its
JSON keeps the fields it has today and gains `"inProgress": false`.

`AG/TaskBranchLister.java:187-195` (`outcomeLabel`) is deleted, and the lister passes the
recorded outcome. `A/status/json/StatusReportJsonMapper.java:100-106` reads the type word of
each outcome from `RecordedOutcome.word()` through the status report's `Outcome`. The four
words do not change.

The state file's mapper keeps its own words (NG7 of the proposal).

*Alternatives rejected:* (0) No change: the adapter spells words of a report, and the text
knows a fact the JSON does not. (1) A fourth field `state` with four words in the JSON, in
place of `inProgress`. It would repeat `outcome` and `diagnosis` in a second form. (2) Leave
the JSON as it is and move only the rule. A script still cannot tell a running task from a
branch with no state without knowing the shapes.

**D9. `gnomish usage` classifies the registered commit as `gnomish status` does.**

*Context:* driven by FR11, NFR-P1, NFR-R1, UX3 and G5. This takes up NG13 of
`single-entry-task-run`. The governing rule of the series holds: no exit code and no output
changes unless a proposal declares it by name. The owner decided on 2026-12-24 that a task
record that cannot be read has one exit code, 7. This decision does that for `usage`, and no
more.

Today `UsageHistoryWalker.walkFrom` (`AG/UsageHistoryWalker.java:122-131`) reads `task.json`
through `TaskBase.read` and the `state.json` of the registered commit through `TaskHistory.of`
(`AG/TaskHistory.java:68-74`). Both parse with no classification, so a file that does not parse
or is of another version is thrown to the command, and every such exception exits 1
(`A/app/RunExitCodeMapper.java:105-106` gives 6 and 7 to two types only).

What the two commands classify. `gnomish status` classifies the pair: the tip and the register
(`AG/TipEnvelopeReader.java:36-54`). `gnomish usage` reports the history up to the registered
commit and never reads the tip, by its stable requirement. So `usage` classifies the registered
commit alone. It is the same parse and the same classifier, asked with the relation "the tip
is the registered commit".

After: `AG/TipEnvelopeReader.java` gains a second entry, `readRegistered(BranchTipSource)`. It
reads `task.json` and `state.json` at the registered commit once, builds the facts by
`BranchTipFactsReader.factsFrom` with `TipRelation.AtRegister` and classifies them by
`BranchShapeClassifier`. After `single-entry-task-run` it hands back the task record of that
one parse. `AG/UsageHistoryWalker.java` calls it where it calls `TaskHistory.of` today.
`UsageHistoryResult` (`A/app/port/git/UsageHistoryResult.java`) gains one member,
`Refused(BranchShape shape)`: no usage can be read from this branch, and this is the shape of
its record.

The rule of the adapter, in the order it is applied:

1. No branch: `NotFound`, as today.
2. The clone holds no register for the task: `Unregistered`, as today
   (`AG/UsageHistoryWalker.java:123-127`). Nothing is read.
3. The registered commit is the cleanup commit: the record is read at the commit before it
   through `AG/DeliveredBranchReader.java`, as the manual resume reads it. A record that reads
   gives `Found`. A record that does not gives `Refused` with the shape the delivered reader
   names for the fault (`AG/DeliveredBranchReader.java:133`).
4. The classification of the registered commit is `UnsupportedVersion`, `Corrupt` or `Unknown`:
   `Refused(shape)`.
5. The classification is a run with both files: `Found` with the rounds of the walk and the
   recorded totals.
6. The classification is a run in `Created` with no `state.json`, or `Bare`: `Found` with no
   rounds and empty totals. No walk is started.

The rule asks no disposition. `shape.disposition()` is quarantine for a foreign range and for
a branch with no register too (`D/branch/BranchShape.java:119-120`), and neither is a record
that cannot be read. A foreign range never comes out of step 4, because the relation of the
tip is not passed.

The table below has one row for each shape of a branch. The column `status` is read from
`A/app/StatusCommand.java:114-157` and `AG/TipEnvelopeReader.java:36-54`. The column "`usage`
today" is read from `A/app/UsageCommand.java:80-119`, `AG/UsageHistoryWalker.java:95-131`,
`AG/TaskHistory.java:68-74`, `AG/TaskBase.java:50-58` and `AG/FactoryRegisterRead.java:153-164`.
A cell marked (m) was read from the code and not run. Task 1.4 measures every row, and a
measurement that differs stops the work for `/opsx:update`.

| # | The branch | `gnomish status` today | `gnomish usage` today | `gnomish usage` after |
|---|---|---|---|---|
| 1 | no branch | "task not found", 6 | "task not found", 6 | equal |
| 2 | a run in any of the seven run states, with both files at the registered commit | the status report, 0 | the usage report, 0 | equal |
| 3 | a foreign range (`ForeignRange`): the tip stands above a parked, aborted or gated run | the status report and the diagnosis line, 0 | the usage report of the registered commit, 0 | equal |
| 4 | a delivered task: the registered commit is the cleanup commit | the shape report `Delivered`, 0 | the usage report read behind the cleanup, 0 | equal |
| 5 | a delivered task whose record behind the cleanup cannot be read | the shape report `Delivered`, 0. `status` reads nothing behind the cleanup. | the exception of the parser, 1 (m) | **the shape report of the fault, 7**, as `gnomish run --resume` answers that branch |
| 6 | no register and no factory files at the tip (`Bare`) | the shape report, 0 | the empty usage report, 0 | equal |
| 7 | no register and factory files at the tip (`Unregistered`) | the shape report, 7 | the empty usage report, 0 | equal. Named exception 1 below. |
| 8 | a register that is not an ancestor of the tip (`Unknown`, diverged) | the shape report, 7 | the usage report of the registered commit, 0 (m) | equal. Named exception 2 below. |
| 9 | a `task.json` or `state.json` of an unsupported version at the registered commit (`UnsupportedVersion`) | the shape report, 7 | the line of `UnsupportedStateFileVersionException`, 1 | **the shape report, 7** |
| 10 | a `task.json` or `state.json` that does not parse (`Corrupt`) | the shape report, 7 | the generic line, 1 | **the shape report, 7** |
| 11 | files that parse and break an invariant of the task run, an unknown word in a round record for one (`Corrupt`) | the shape report, 7 | `usage` maps no file to the domain: the report with exit 0, or the refusal over differing totals with exit 1 (m) | **the shape report, 7** |
| 12 | files at the registered commit that make no run: `state.json` with no `task.json`, or a `task.json` that records an outcome with no `state.json` (`Unknown`) | the shape report, 7 | `BranchStateFileMissingException`, 1 (m) | **the shape report, 7** |
| 13 | a `task.json` with no outcome and no `state.json`, a tip from before the contract (a run in `Created`) | the shape report, 0 | `BranchStateFileMissingException`, 1 (m) | **the empty usage report, 0** |
| 14 | a register that names a commit with no factory files and that is no cleanup commit (`Bare`) | the shape report, 0 | `BranchStateFileMissingException`, 1 (m) | **the empty usage report, 0** |
| 15 | origin could not be asked, the branch was not delivered, or a read of git did not answer | the exception of the read, 1 | the exception of the read, 1 | equal |
| 16 | the fold of the walked rounds differs from the recorded totals | not a case of `status` | the refusal, 1 | equal code. The text gains the block of D10. |

No shape has two rows. Rows 6 and 7 differ by the files at the tip, rows 8 and 12 by the
relation of the register, rows 10 and 11 by where the read fails.

The two alterations, each declared in the proposal.

- **A record that cannot be read exits 7** (rows 5, 9, 10, 11 and 12), where `usage` exited 1,
  or printed a report for row 11. Its reason is the one the owner gave for the manual resume on
  2026-12-24: one fault had two codes by where it was met. After this change `gnomish status`,
  `gnomish run --resume` and `gnomish usage` answer one such record with one code and one
  report.
- **A branch that `status` prints calmly and that carries no state file exits 0** (rows 13 and
  14), where `usage` exited 1. Its reason: no record is at fault. The branch records no round,
  and "no round" is what `usage` already answers for row 6. Both shapes are rare: row 13 is a
  branch from before the contract, and no writer of today produces row 14.

The two named exceptions. In both, `status` exits 7 and `usage` keeps exit 0, as today. The
owner's decision is about a record that cannot be read, and in neither row is one.

1. A branch with no register (row 7). Nothing is read at a register that is not there. `usage`
   answers "no round is recorded" on purpose: FR24 and design D5 as amended 2026-12-05 of
   `harden-verification-integrity` made it so, and `AGT/UsageHistoryWalkerSpec.groovy:178-188`
   pins it.
2. A register that is not an ancestor of the tip (row 8). The record at the registered commit
   reads, and `usage` reports the rounds that record lists. `status` refuses because of where
   the tip stands, and `usage` does not read the tip.

Whether `usage` should refuse these two as `status` does is a question for the owner (Q3 of the
proposal). It would be two more changes of an exit code, from 0 to 7.

`A/app/UsageCommand.java:83-89` handles `Refused` through one helper it shares with
`A/app/StatusCommand.java:137-146`: print the shape report by `BranchShapeReportRenderer` and
throw `BranchShapeRefusedException`. The helper is the printing half of today's `printShape`,
moved to a class both commands hold, so the report and the exception of a refused branch are
written once. `StatusCommand` keeps its own test of the disposition, because it refuses by the
pair.

The line and the code of an unsupported version are fixed by a scenario of `unify-run-ending`
that names `gnomish usage` ("A refusal by version keeps its own line" of
`lifecycle/run-ending`, exit 1). This change modifies that requirement (D18). Task 5.4 greps
for a thrower of `UnsupportedStateFileVersionException` that can still reach a command. If
none is left, the row of the failure table of `unify-run-ending` (design D5, 1 own) is removed
in this change with the table's spec.

`RecordedRoundsRead` (`A/app/port/git/RecordedRoundsRead.java:57-68`) reads the same port for
the finish comment. It maps `Refused` to "unavailable" with the shape's word as the reason, as
it maps the two other answers that are no rounds.

`TaskHistory.of` no longer reads the files of the registered commit for the usage walk. It
takes the task id, the base commit and the recorded totals from the record the classification
parsed. `TaskBase.read` stays for its other readers (`AG/TaskStateWalk.java:132-153`,
`AG/DecisionCommitWalk.java`).

*Alternatives rejected:* (0) No change: keep exit code 1, as NG13 of `single-entry-task-run`
left it. One record keeps two codes. (1) Catch the two exceptions in `UsageCommand` and map
them to 7. The command would then name the faults of a parser, and `usage` would still parse
the record by a second path. (2) Use the loading of the resume, `TaskRunLoad`. It takes the
pipeline definition, which a report does not have and must not need: `usage` and `status` work
on any clone. (3) Refuse every shape whose disposition is quarantine, as `StatusCommand.java:143`
does. It is the strongest alternative, because one test would then serve both commands. It is
rejected because it changes three exit codes nobody decided: a foreign range, a branch with no
register and a diverged register print a report with exit 0 today, and for a foreign range
`status` prints a report with exit 0 too. (4) Classify the pair in `usage` as `status` does.
The usage report never reads the tip, so the answer would depend on a commit the report does
not show.

**D10. The walk hands back what it skipped, and the refusal names it.**

*Context:* driven by FR12, NFR-O2, NFR-S1, UX4 and G6.

`UsageHistoryResult.Found` gains a third component, `List<UntrustedText> skipped`: one text for
each commit of the history whose `state.json` the walk could not read. The adapter words it:
the short commit id and the reason of the failed read. It is untrusted text of the family the
reason came from, so every render passes it through its plane. No commit id type crosses the
port.

`AG/UsageHistoryWalker.java:179-187` adds the text where it logs
`USAGE_HISTORY_COMMIT_UNREADABLE` today. The warning stays.

A history that could not be listed at all is handed back in the same list. When the `git log`
over the task's history fails, the walk logs `USAGE_HISTORY_LISTING_FAILED` and goes on with
no commit (`AG/UsageHistoryWalker.java:136-148`). The fold of no row then differs from the
recorded totals, and the command refuses. So the walk adds one text to `skipped` there: the
history of the task could not be listed, with the exit code of git. The event code and the
level of the warning do not change. The refusal says "no commit was skipped" only when the
history was listed and every commit of it was read.

`RecordedUsage.of` (`A/status/RecordedUsage.java:33-39`) takes the skipped list and puts it
into `Disagreeing`. `UsageTotalsMismatchException` (`A/app/UsageTotalsMismatchException.java:35-38`)
prints one more block: "skipped commits:" with one line for each entry of the list, or "no
commit was skipped" when the list is empty.
`A/status/TrackerReport.java:147-149` keeps its sentence, which already sends the reader to
`gnomish usage`.

A skipped commit whose rounds a later commit still lists loses nothing. The fold then agrees,
the report is rendered, and the list is not printed. That is the stable scenario "Unreadable
historical commit is skipped, not fatal", and it stays as it is.

What the audit said and what the code says. The audit reported that `usage` under-counts with
no sign when one `state.json` cannot be read. Reading both ends gives four cases. A history
that cannot be listed is the fourth, described above. A `git show`
that fails is read as "the cleanup commit" at DEBUG: that is closed by task 5.5 of
`answer-git-questions-once`. A file that does not parse is skipped with a WARN. And when rounds
are lost, the fold no longer equals the recorded totals, so the command refuses and renders
nothing. So the report is not under-counted in silence. What is missing is the cause in the
refusal. Task 1.5 measures this on a real repository, and if a report with fewer rounds is
rendered with exit code 0, the task stops for `/opsx:update`.

*Alternatives rejected:* (0) No change: the WARN names the commit. It is a line in the log,
and the refusal on the console names two figures. (1) Print the skipped commits in every
report. When the fold agrees nothing was lost, and the JSON document would gain a field for a
case with no consequence. (2) Fail the walk on the first commit that cannot be read. The stable
scenario asks for the skip.

**D11. A check and a finding are mapped by the shared wire parts.**

*Context:* driven by FR13. This takes up the half of NG11 of `fix-untruthful-operator-reports`
that lies inside `application`.

The package `A/usage/wire` already holds the parts the status document and the usage report
share (`UsageSnapshotWire`, `ParticipantUsageWire`). It gains `CheckWire`: the word of a
verdict (`pass`, `fail`, `cannotVerify`) by one switch with no `default`, and the mapping of a
finding. `A/status/json/AttemptMapper.java:96-147` and
`A/usage/json/UsageReportJsonMapper.java:85-124` call it. The two `CheckDto` records stay,
because the status document carries the denials of a check and the usage report does not.

The row of `docs/sync-pair-registry.md` for the state file against the status document and the
usage report is corrected: its application end is one mapping.

*Alternatives rejected:* (0) No change: two copies of one switch in one module. (1) One
`CheckDto` for both documents. The usage report would gain a field, which changes a JSON
contract. (2) The words on `Verdict` in `domain`, used by the state file too. The state file is
versioned apart from the reports, and its mapper keeps its copy on purpose (NG6).

**D12. `SarifLevel.passes` is deleted.**

*Context:* driven by FR14 and M6.

What it does today: `EC/SarifLevel.java:49-58` answers whether a verdict passes against a
threshold. Who calls it today, from a grep over every source set: no main source. Two specs
do: `executor-contract/src/test/groovy/.../VerdictThresholdSpec.groovy:25`, `:59-60` and
`adapters/src/test/groovy/.../adapter/check/ShellExecutorSpec.groovy:105`, `:126`. The comment
of `EC/Answer.java:63` links it.

The duty has an owner: `D/engine/VerdictDerivation` with `D/engine/ResultLevel.java:39`
(`reaches`), which `VerdictDerivationSpec` covers.

| Duty | Carrier |
|---|---|
| The pass derivation against a threshold | `VerdictDerivation`, which every run uses |
| The cases of `VerdictThresholdSpec` | task 6.1 compares them with `VerdictDerivationSpec`, adds a missing case there, and deletes the spec |
| The only marker of the stable scenario "Verdict pass is derived, not declared" of `executor/wire-contract` (`VerdictThresholdSpec.groovy:49`) | moved to the feature of `VerdictDerivationSpec` that derives a pass against a threshold. The active change `add-signal-transitions` modifies that scenario, and the marker follows its title. |
| The two assertions of `ShellExecutorSpec` | they assert the levels of the results in place of `passes` |
| The comment of `Answer.java:63` | corrected to name the derivation of the engine in words, with no link across modules |

The module `executor-contract` is not published as an API of its own. Task 6.1 confirms it by
reading `openspec/specs/release/release-distribution/spec.md` and the publishing conventions.
If it is published, the task stops, because a public method of a published module is removed
only with a version.

*Alternatives rejected:* (0) Keep it: a second copy of a rule that only specs call drifts from
the rule the engine uses, and the specs then prove the wrong copy. (1) Make the engine call it.
`domain` does not depend on `executor-contract`, and the two level enums are a declared pair
for that reason.

**D13. Measurement first, and every report is pinned before the code moves.**

*Context:* driven by M1, M7 and NFR-O1.

Group 1 of the tasks writes six red specs on the code as it stands, each marked
`@PendingFeature` with the task that turns it green, so the build stays green between the
tasks: the agent time of a round with two transform participants in the
text and in the Markdown; the park reason of one park in the summary line and on the board; the
role of one box in the inventory and in the sweep's verdict; `usage` against `status` on a real
git repository with a record that cannot be read, and with a skipped commit inside the
history; the list's text against its JSON for a running task.

A spec that passes on today's code refutes its consequence. The task then says so and the part
of the work that rested on it ends. The agent time is the likely case of a narrow result: no
executor records two transform entries today, so the spec builds the record by hand, as the
state file permits it. The rule still gets one owner, because two rules for one figure are the
defect.

Task 2.1 pins what must not change. For each report of the table in "Context" one
golden-output spec exists or is added, over a fixed input: the bytes of the text, of the JSON
and of the Markdown. The specs that exist are named in the task. The code moves only after the
pins are green.

Two outputs are pinned by name, because D3 to D8 move the code that writes them and no
scenario spec holds their whole text. The first is the ledger: one line of each kind that
`A/serveobservability/json/LedgerJsonMapper.java` writes with an outcome, a park reason, a role
or token counts, that is `taskOutcome`, `runSummary` and `sweepAction`. The dashboard and
operators' scripts read these lines. The second is the task list's JSON for the rows the
standing does not describe by itself: a foreign range with a recorded outcome, which keeps its
`outcome` beside the diagnosis, and a row git refused to read (D8).

*Alternatives rejected:* (0) No pins: rely on the scenario specs. They assert fields and not
whole outputs, and this change moves the code that formats them.

**D14. Sync surfaces.**

The change touches four declared pairs and adds none.

- `A/status/SummaryAccumulatorListener.java` and `A/app/take/TaskSummaryAssembler.java`
  (markers at both ends): dissolved into one owner by D5. Both markers are removed, and the
  pair is recorded in `docs/sync-pair-registry.md` among the pairs that were dissolved.
- `LedgerJsonMapper` against `LedgerAggregator`, `HistoryTokens` and `SweepActionAggregator`
  (a row of the registry): the outcome words leave the pair, because the writer and the reader
  call `PickupOutcome`. The category words, the type words and the usage fields stay. The row
  is corrected, and it names what is still kept by hand (NG1 of the proposal).
- The state file against the status document and the usage report (a row of the registry, the
  words of a stop and of a check verdict): the application end becomes one mapping (D11). The
  row is corrected.
- The outcome tokens of `TaskJsonMapper` and `StatusReportJsonMapper`, which `unify-run-ending`
  declares: the status document's end reads `RecordedOutcome.word()` (D8). The state file's
  end keeps its literals, so the pair stays, and its row names the new owner of the report
  end.

New parallel implementations: none. `PickupSummaries.summaryOf`, `ofTake` and `ofCrashedSlot`
are one rule with three entries. The second holds no decision, and the third is the one case
that has no ending.

**D15. Single-owner mechanisms.**

| Owner | Value (type) | Requires | Consumers | Old way removed | Enforced by |
|---|---|---|---|---|---|
| `AttemptRecord.agentTime`, `AttemptRecord.checksTime`, `RoundTimes.over` (D2) | the times of a round and of several (`Optional<Duration>`, `Duration`, `RoundTimes`) | nothing. They are queries of a value. | `A/usage/UsageReport.java`, `A/status/StatusLineFormatter.java` | `A/app/UsageTextRenderer.java:68-74`, `A/status/UsageMarkdownRenderer.java:163-184`, `A/status/StatusLineFormatter.java:174-178` | a new `BT/architecture/RoundFigureOwnerSpec`, for the times alone: no main source of `application` outside `A/usage/wire` and the JSON mappers reads `ParticipantUsage.wallTime()` or `CheckResult.duration()`. `A/status/LoggingEventListener.java:138` is no finding: it prints `ExecutorUsage.wallTime()` of one finished execution in the line "execution finished", which is no figure of a round, and the rule names the type `ParticipantUsage`. |
| `UsageReport.asOf`, `UsageReport.asRecorded` (D1) | the usage of a task (`UsageReport`) | usage that agrees with the record (`RecordedUsage.Agreed`) | `A/app/UsageCommand.java`, `A/app/UsageTextRenderer.java`, `A/usage/UsageMarkdownRenderer.java`, `A/usage/json/UsageReportJsonMapper.java`, `A/status/TrackerReport.java` | the three `render` signatures over rows and rounds; `UsageFold.foldAll` called in a renderer | the parameter type: each renderer takes a `UsageReport`. The identity spec of task 2.6: the three renders agree on every stage. |
| `UsageFold` (`sum`, `count`, `cached`) (D3) | sums of token counts (`TokenUsage`, `long`) | nothing | `A/dashboard/HistoryTokens.java`, `A/dashboard/DashboardTokensCardRenderer.java`, `A/usage/UsageReport.java`, `A/serveobservability/RunSummaryAccumulator.java`, `A/status/UsageMarkdownCells.java` | `A/serveobservability/LedgerTokenUsage.java`; `A/dashboard/HistoryTokens.java:48-57`, `:68-73`; `A/dashboard/DashboardTokensCardRenderer.java:100`, `:107-109`; `A/app/UsageTextRenderer.java:63` | the gate that exists, `BT/architecture/UsageFoldOwnerBoundarySpec.groovy`, and no second one. Its exemption of `HistoryTokens.java` is deleted from three rules, and `LedgerTokenUsage` leaves its pattern of usage types (D3). It gains one rule: no main source outside `UsageFold` adds two different kinds of one value with `+` or `addExact` (`x.cacheCreation() + x.cacheRead()`, `DashboardTokensCardRenderer.java:100`, `:107-109`, `UsageTextRenderer.java:63`). The rule matches an arithmetic `+` between two calls of a kind. It does not match kinds printed side by side: the string concatenations of `A/status/UsageText.java:83` and `A/app/UsageTotalsMismatchException.java:55-57` are display, which the gate leaves alone on purpose. Its detector feature plants both forms. |
| `PickupOutcome` (D4) | the outcome of a pickup and its word (`PickupOutcome`) | nothing | `A/status/TaskSummary.java`, `A/status/AnchorLog.java`, `A/status/PickupSummaries.java`, `A/app/serve/SlotOutcomeLog.java`, `A/serveobservability/TaskOutcomeLine.java`, `A/serveobservability/OutcomeTally.java`, `A/serveobservability/json/LedgerJsonMapper.java`, `A/dashboard/LedgerAggregator.java` | `A/serveobservability/TaskOutcome.java`; `TaskOutcomeLineAssembler.outcomeOf`; `LedgerJsonMapper.toOutcome`; `LedgerAggregator.parseOutcome` | the component type of `TaskOutcomeLine`; the identity spec of task 3.5: every constant written is read back |
| `OutcomeTally` (D4) | counts by outcome (`OutcomeCounts`) | nothing | `A/serveobservability/RunSummaryAccumulator.java`, `A/dashboard/LedgerAggregator.java` | the two switches with four counters | `OutcomeCounts` has no other producer in main sources but the ledger's reader of a `runSummary` line; a grep in task 3.4 |
| `PickupSummaries` (D5) | the summary of a pickup (`Optional<TaskSummary>`) | the pickup holder | `A/status/SummaryAccumulatorListener.java` (`summaryOf`); `A/app/BareTakeResult.java`, `A/app/TakeDispatcher.java`, `A/app/serve/SlotOutcomeLog.java:142`, `A/app/serve/TakeSlotRunner.java`, `A/serveobservability/TaskOutcomeLineAssembler.java:75` (`ofTake`); `A/app/serve/SlotOutcomeLog.java:181`, `A/serveobservability/TaskOutcomeLineAssembler.java:97` (`ofCrashedSlot`) | `A/app/take/TaskSummaryAssembler.java`; the switch of `SummaryAccumulatorListener.java:102-120`; `TaskOutcomeLineAssembler.parkReasonOf`; the two direct calls of `TaskSummary.withoutState` for a crashed slot | the factories of `TaskSummary` become package-private to `A/status`, so no other class builds one |
| `ParkReason.word` (D6) | the word of a park reason (`ParkReason`, printed by its owner) | nothing | `A/app/BoardTextRenderer.java`, `A/board/json/BoardJsonMapper.java`, `A/dashboard/DashboardAttentionCardRenderer.java`, `A/serveobservability/json/LedgerJsonMapper.java`, `A/status/AnchorLog.java`, `A/app/take/TakeResultDescription.java`, `A/app/take/RevocationReason.java`, `A/app/TakeDisposition.java`, `A/app/serve/SlotOutcomeLog.java` | `BoardLabels.parkReasonLabel`; `LedgerJsonMapper.toParkReason`; the `String` reason of `TaskSummary`; the four concatenations of the constant into a result line | the component type `ParkReason` of `TaskSummary`, `TaskOutcomeLine` and the board's row; `BT/architecture/ReportWordOwnerSpec`: no main source of `application` holds the literals `"escalation"`, `"checkpoint"` and `"infra"` as a group; the identity spec of task 4.7: for every park reason, no output of these places holds the name of the constant |
| `ObjectRole.word` (D7) | the word of a role (text, produced in the sandbox alone) | nothing | `SD/SweepVerdictEmitter.java`, `SD/SandboxLifecycleDecision.java`, `SD/SandboxLifecycleAging.java`, `SD/BoxReading.java` | `SweepVerdictEmitter.roleLabel`; the derivation of a word from a constant's name | the text cannot be replaced by the enum in the ports (D7). `ReportWordOwnerSpec`: no main source of `sandbox/docker` calls `name().toLowerCase` on an `ObjectRole`, and the identity spec of task 4.4 compares the inventory with the verdict for every role. |
| `RecordedOutcome.word`, `TaskListRow.Read.standing` (D8) | the word of a recorded outcome and the standing of a listed task (`RecordedOutcome`, `Standing`) | nothing | `A/app/TaskListRenderer.java`, `A/status/json/StatusReportJsonMapper.java`, `AG/TaskBranchLister.java` | `TaskBranchLister.outcomeLabel`; `TaskListRenderer.outcomeCell`; the literals of `StatusReportJsonMapper.java:100-106` | the component type `RecordedOutcome` of the row; the switch over `Standing` in both renders has no `default` |
| `TipEnvelopeReader` as the one read of a record for a report (D9) | the shape and the record of a registered commit | the `.git` of the clone and the task's register. No worktree, no pipeline, no claim. | `AG/BranchStateReader.java`, `AG/TaskBranchLister.java` (`read`, the pair); `AG/UsageHistoryWalker.java` (`readRegistered`, the registered commit) | the reads of `task.json` and of `state.json` at the registered commit in `AG/TaskHistory.java:68-74` for the usage walk | `UsageHistoryResult.Refused`: the port cannot answer a record it did not classify. The identity spec of task 5.3: `status`, `usage` and the manual resume answer one unreadable record with one code. The spec of task 1.4 holds one feature for each row of the table of D9. |
| `CheckWire` (D11) | the wire form of a check verdict and of a finding | nothing | `A/status/json/AttemptMapper.java`, `A/usage/json/UsageReportJsonMapper.java` | the two switches over `Verdict` | `ReportWordOwnerSpec`: the literal `"cannotVerify"` appears in one main source of `application` beside the stop mapping |

**D16. Glossary text.**

The change adds or changes these entries of `docs/glossary.md`, as a task:

- **Agent time** (new, section "Pipeline execution"): the sum of the wall times that the
  `transform` participants of a round reported. Unknown when none reported one. *Not:* the
  elapsed time of the round, which also holds the checks. *Never:* "round wall time".
- **Checks time** (new): the sum of the durations of a round's checks.
- **Usage report** (new, section "Observability"): the one value behind the text, the JSON and
  the Markdown of `gnomish usage` and the usage block of the finish comment. *Not:* the
  **usage snapshot**, which is the task's recorded totals.
- **Pickup outcome** (new): how a pickup ended, for an operator, by one word. *Legacy:*
  `TaskSummary.Outcome`, `TaskOutcome` of the ledger, until this change deletes them.
- **Canonical task summary** and **Park reason** (changed): the summary prints the park reason
  by its word.
- **Round box** (changed): its role word is `main`. *Never:* `main-box`.

**D17. Rule edits.** None. No file under `.claude/` or `.gnomish/` needs an edit for this
change.

**D18. The deltas that are layered on the siblings.**

*Context:* driven by FR7, FR11 and `.claude/rules/delta-specs.md`, "Overlapping MODIFIED
requirements are declared and ordered". The siblings come first, and this change is written
over their text.

Three requirements of the siblings fix a text or a code this change alters.

| Requirement | Capability | Where it is today | The scenario | What this change makes of it |
|---|---|---|---|---|
| "Exit codes by outcome family" | `cli/manual-run` | in the stable specs, modified by `unify-run-ending` and then by `single-entry-task-run` | "An infrastructure escalation in run exits 13": the summary line names the park reason `INFRA` | the summary line names `infra` |
| "Run and take report the park reason the escalation answers" | `tracker/tracker-take` | added by `unify-run-ending`, not yet in the stable specs | "The summary of a run names the reason the tracker would show": the line of both names `INFRA` | the line of both names `infra` |
| "A failure of a run is classified once" | `lifecycle/run-ending` | added by `unify-run-ending`, not yet in the stable specs | "A refusal by version keeps its own line": `gnomish usage` prints `task.json: unsupported version` and exits 1 | `gnomish usage` prints the shape report and exits 7 |

The first requirement is in the stable specs, so its delta is written now:
`specs/cli/manual-run/spec.md`, a MODIFIED block over the text of `single-entry-task-run`, with
the preamble that names both siblings. Task 0.2 compares it with the stable text after the
siblings are archived and copies every difference.

The other two requirements are not in the stable specs yet. A MODIFIED block for a requirement
that the stable specs do not hold cannot be merged, so `scripts/check-merged-specs.sh` would
fail today. Task 0.2 is the first task after the siblings are archived, and it creates the two
deltas. Each is the whole requirement as the stable specs then hold it, with every scenario
kept, this change's IDs added to the traceability line, and one scenario rewritten under its
title. A title cannot be changed through MODIFIED, so the titles stay.

The text task 0.2 writes for `tracker/tracker-take`, in "Run and take report the park reason
the escalation answers":

```
#### Scenario: The summary of a run names the reason the tracker would show
- **WHEN** `gnomish run` stops on "cannot execute" and a `gnomish take` stops on the same escalation
- **THEN** the task summary line of both names the park reason `infra`
```

with the line `**Implements**: FR3, UX3 of unify-run-ending; FR7 of unify-reports` and the note
`**Notes**: unify-reports prints the park reason by its one word, where the summary line printed the name of the constant.`

The text task 0.2 writes for `lifecycle/run-ending`, in "A failure of a run is classified
once":

```
#### Scenario: A refusal by version keeps its own line
- **WHEN** `gnomish usage` reads a task branch whose `task.json` carries an unsupported version
- **THEN** the process prints the shape report that names `UnsupportedVersion`, the file and the two numbers, prints no stack trace, and exits 7
```

with the line `**Implements**: FR8, FR9, NFR-O3 of unify-run-ending; FR11 of unify-reports` and
the note `**Notes**: Since unify-reports the line of an unsupported version is the diagnosis of the shape report, and gnomish usage exits 7 as gnomish status does (design D9 of unify-reports).`

The scenario "The inspection commands keep their codes" of the same requirement stays as it
is. It speaks of a read of the branch that failed and of an origin that cannot be reached,
and both keep exit 1 (row 15 of the table of D9).

Two specs of the siblings assert the old form, and the tasks name them: the spec that carries
the marker of "A refusal by version keeps its own line", and the feature of task 6.3 of
`single-entry-task-run` that asserts exit 1 of `gnomish usage` for an unsupported version
(task 5.3). The specs that carry the markers of the two `INFRA` scenarios are named in task
4.2.

If the owner reverses Q1, the two `infra` rows of the table leave this decision with the rest
of D6.

*Alternatives rejected:* (0) No delta: let the stable specs keep `INFRA` and exit 1. The
stable specs would then require two answers for one input, and the specs with the markers
would be red. (1) Edit the deltas of the siblings. They are true for the code those changes
leave: the line prints `INFRA` and `usage` exits 1 until this change. (2) Write the two
missing deltas today. The merge check cannot pass before the requirements exist, so the
change would not be valid.

## Risks / Trade-offs

- [A script greps the summary line for `ESCALATION`.] → The release notes name the old and the
  new form (UX5), and the guide is corrected in the same change. Q1 lets the owner reverse the
  choice before the code moves.
- [A script tests exit code 1 of `gnomish usage`.] → The release notes say so. Exit code 7 is
  what `gnomish status` answers for the same record today.
- [A cell of the table of D9 that was read from the code is wrong.] → Task 1.4 measures every
  row before any code moves, and a difference stops the work for `/opsx:update`.
- [A script greps the batch summary of `take` or the drain report for `parked (ESCALATION)`.]
  → The release notes name the old and the new form.
- [A sibling is archived with a text other than the one D18 was written over.] → Task 0.2
  writes the layered deltas from the stable text of that day.
- [A consumer of the ledger filters `sweepAction` lines by `role == "main-box"`.] → The release
  notes say so. The ledger is "disposable, write-only history" by its stable requirement, and
  the dashboard tests no value of the field.
- [The move of the Markdown renderer to another package breaks an import outside the report
  code.] → The grep of task 2.4 lists every importer first.
- [A sibling leaves a signature other than this design expects, for example the place of
  `ParkReason` or the record that the one parse hands back.] → Task 0.1 reads the code, and a
  difference stops the work for `/opsx:update`.
- [The golden-output pins make later, intended changes of a report noisy.] → Each pin is one
  fixture file per render. A later change edits the file and shows the difference in review,
  which is the purpose.
- [`UsageFold.count` overflows where the page's exact addition threw.] → Task 3.1 decides the
  overflow rule once, in the owner, with a spec.

## Migration Plan

No data is migrated. Ledger files on disk are read as before (NFR-R2). The alterations the
proposal declares take effect with the build that carries the change, and the release notes
list them. A
rollback is the previous build: it reads every file the new build wrote, because no format
gains a field that an older reader must know. The `inProgress` field of the list's JSON is
ignored by a reader that does not know it.

## Open Questions

None that can be answered later without changing the specs. Q1 to Q4 of the proposal are for
the owner.

- Q1: the lower-case word of a park reason in the summary line and the result lines (D6).
- Q2: the order of `own-ledger-and-snapshot-formats` and `model-daemon-conditions`. The advice
  recorded in NG1 of the proposal is: two changes, the formats first.
- Q3: whether `gnomish usage` refuses a branch with no register and a diverged register as
  `gnomish status` does (D9, the two named exceptions). The design keeps exit 0.
- Q4: whether `gnomish usage` may exit 0 with an empty report for the two calm shapes with no
  state file, where it exits 1 today (D9, rows 13 and 14). The design takes exit 0.
