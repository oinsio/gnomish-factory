# Tasks: fix-untruthful-operator-reports

Per task: compile and format the touched modules, run the named specs, and mutate the task's
own classes (`-PpitScope=<fqcn>`), as `.claude/rules/verification-scope.md` states. Every new
scenario's test carries its `// Scenario: <spec-id> / <title>` marker. The root `check` runs
once, in group 9.

## 1. Vocabulary and rule

- [x] 1.1 Add the glossary entry **Pickup** and restate **Canonical task summary** (stage
  attempts; the pickup's rounds, wall time and tokens; the task's rounds and tokens) and the
  **Attempt** entry's "visit of a stage" cross-reference in `docs/glossary.md`. Verify: the
  entries exist and no entry says "attempts used" for the summary. (FR14, D1)
- [x] 1.2 Check the text of design D13 (the logging rule's new section) against the code as
  built once groups 2–6 are done: every clause names a mechanism that exists (the event's own
  subject on the line, the scope in a number's name, the label derived from the thing written).
  `.claude/rules/logging.md` is NOT edited on this branch (`.claude/rules/rule-edits.md`); a
  clause that no longer matches is corrected in the bullet under "Operator follow-up". Verify:
  the comparison is in the task report. (FR14, D13)

## 2. Lifecycle events (FR1, FR2, D6, D11 row 1)

- [x] 2.1 Add `CLEANUP`, `WRITE_CONFIRMED` and `INTERRUPTED_DENIALS` to `TaskLifecycleEvent`;
  make `ServiceCommitMessages` render the subject of every event (`gnomish: cleanup`,
  `gnomish: task write-confirmed` and `gnomish: task interrupted-denials` byte for byte as
  today) and expose the event's word; delete `cleanup()`, `trackerWriteConfirmed()` and
  `interruptedDenials()`. Route `GitShowTip.isCleanupCommit` through the subject rendered for
  `CLEANUP`. Spec: a data-driven feature over `values()` asserting one subject per event and no
  shared subject. Verify: `:adapters:git:test --tests '*ServiceCommitMessagesSpec'`; the specs
  that drive the delivery read, `GitTaskRepositoryCleanupSpec`, `GitObjectsTaskRepositorySpec`
  and `GitShowTipTerminationSpec`, by name; PIT on `ServiceCommitMessages` and `GitShowTip`.
- [x] 2.2 Route the writers through the event. Consumers to visit, each shown to pass an event
  and no message: `GitTaskRepository` (`commitWith` loses its message parameter;
  `confirmTerminalWrite` and its `restoredWorktree` read name `WRITE_CONFIRMED`; the cleanup's
  `LifecycleRange.read` names `CLEANUP`), `TerminalWriteMarker`, `GitObjectsTerminalCommits`
  (`clearPending`, `cleanUp`, and `appendInterruptedDenials`, whose `readCommitted`,
  `putTaskJson` and `build` calls name `INTERRUPTED_DENIALS`), `GitObjectsTaskRepository` (the
  two `range.judged` calls at the confirmation and the cleanup, and the one in `append`, which
  names `INTERRUPTED_DENIALS`; the denials write exists on the container medium only),
  `TaskLifecycleCommitWriter` (`metadata(String, String)` no
  longer reachable from outside the class). Leave `StateFileWrite`, `RequiredTaskJson`,
  `LifecycleRange`, `DeliveredBranchReader` and `GitOperatorAdmission` as they are and record
  for each that it names its own write. Update the `Kept in sync with` javadoc of
  `TerminalWriteMarker` and `GitObjectsTerminalCommits.clearPending` (both name
  `WRITE_CONFIRMED`; the "why `RESUMED`" paragraph goes). Verify: the existing specs of those
  classes, by name; PIT on the changed classes. Report the sweep: `grep -rn
  "TaskLifecycleEvent\.\(RESUMED\|COMPLETED\)" adapters/git/src/main`, each hit justified.
- [x] 2.3 Extract the anchor line into one emitter in `adapters/git`, called by
  `GitTaskRepository.commitStaged` and `TaskLifecycleCommitWriter.write`, printing the event's
  word; make `GitTaskRepositoryException` print the same word. Update the two `Kept in sync
  with` markers (the anchor sentence leaves the pair). Verify: the specs asserting the anchor,
  by name, with the new word; PIT on the emitter.
- [x] 2.4 Label the pushes by the event: `PushBestEffortTaskLifecycleStore` drops its two
  string constants, `PushBestEffortTaskRepository` passes the event, `pushFor` takes a
  `TaskLifecycleEvent`. Verify: their specs by name, including the scenario "A push names the
  write it carries"; PIT on both.
- [x] 2.5 Add `LifecycleEventOwnerSpec` to `:bootstrap` (the anchor's sentence and the subject
  prefix each in exactly one production file, the scan asserted to reach both) and
  `LifecycleAnchorIdentitySpec` (every event written on a real repository, both media where the
  event exists on both; anchor word = subject word). Verify: both specs green, and red with
  task 2.2's `WRITE_CONFIRMED` reverted to `RESUMED`.

## 3. Pickup usage and the summary (FR3, FR4, FR5, FR8, FR9, FR16, D2–D4, D7, D14, D15, D11 rows 2, 3, 5, 6)

- [x] 3.1 Add `UsageFold.since(before, after)`: tokens per role and model, rounds and cost of
  what `after` holds beyond `before`; refuses an `after` that does not extend `before`. Spec:
  `since(s, s)` is empty; `fold` then `since` returns the folded round; an incomplete cost stays
  incomplete; the refusal. Verify: `:domain:test --tests '*UsageFold*'`; PIT on `UsageFold`.
- [x] 3.2 Carry the starting totals on `EngineEvent.RunStarted` (emitted from the resumed state
  at `Engine.java:47`); update every listener's arm. Verify: `:domain:test --tests
  '*EngineEvent*' --tests '*EngineSpec'`, `:application:compileTestGroovy`.
- [x] 3.3 Add `EscalationKind` to `:domain` beside `EscalationReport` (D7 as amended, D11 row 3):
  six `public static final String` constants and `word(EscalationReport)`, an exhaustive switch.
  Route every consumer that exists today through it, the signatures unchanged:
  `EscalationMapper.toDto(EscalationReport)` and `TaskEscalationMapper.toDto(EscalationReport,
  List<Decision>)` pass `EscalationKind.word(report)` as the `type` component their DTO records
  already take first; the `@JsonSubTypes.Type` names of `EscalationDto` and `EscalationReportDto`
  name the constants; `TaskEscalationMapper.fromDto(EscalationReportDto, List<Decision>)` keeps
  its switch over the DTO classes. Both documents stay byte-identical. (`TaskSummary` and
  `LoggingEventListener`, the other two consumers of the row, take the word in tasks 3.5, 3.7.)
  Specs: `EscalationKindSpec` in `:domain`, all six kinds with the six words spelled by hand
  (the record of the persisted format; a rename fails it) and the six distinct; one identity
  feature in the status JSON spec and one in `TaskEscalationMapperSpec`: for each of the six
  kinds, the `type` of the JSON the real mapper writes equals `EscalationKind.word(report)`, and
  the state file reads back the same kind; each asserts it covered every permitted subclass of
  `EscalationReport`. Add `EscalationKindOwnerSpec` to `:bootstrap` as D11 words it: the three
  escalation-only words in the owner alone; the three shared words outside the owner only in the
  allowlisted files of the other vocabularies, each with its reason and asserted reached. Verify:
  the four specs by name; the existing status JSON and state-file specs unchanged and green;
  `EscalationKindOwnerSpec` red with one literal restored in `TaskEscalationMapper`; PIT on
  `EscalationKind`, `EscalationMapper` and `TaskEscalationMapper`. Report the sweep: the grep for
  the six literals over every `src/main`, each hit and what happened to it.
- [x] 3.3a Add to the first table of `docs/sync-pair-registry.md` the row of the three other
  word sets the two documents share (D10; NG11): the attempt result, the round's stop and the
  check verdict, the state file's spellers against the status document's and the usage report's,
  with the invariant "one word per constant in every document" and the pickup condition of NG11.
  Check the row's files and words against the code. Verify: every file the row names is on
  `EscalationKindOwnerSpec`'s allowlist or spells none of the three shared words.
- [x] 3.4 Add the per-task holder (D3): records the totals of the first `RunStarted` after the
  pickup's start and the escalation report of `TaskFinished`; cleared at the pickup's start;
  read without consuming. Spec: two pickups of one task id in one process; a second `RunStarted`
  in one pickup keeps the first baseline; no entry reads as "no engine run"; a real-thread
  feature for a start and a read on different threads. Verify: its spec by name; PIT on it.
- [x] 3.5 Give `TaskSummary` the facts of D4 (stage attempts, pickup usage, task usage,
  escalation kind) and its one factory over a `PickupBaseline`; delete the duplicated `summary`
  and `stageOf` of `TaskSummaryAssembler` and `SummaryAccumulatorListener`; route
  `SlotOutcomeLog`'s crash summary through the factory. Reword the pair's `Kept in sync with`
  markers. Verify: `TaskSummarySpec`, `TaskSummaryAssemblerSpec`,
  `SummaryAccumulatorListenerSpec` by name; PIT on the three classes.
- [x] 3.5a Give the failure arms the recorded state (D14, FR16; D11 row 5). Add
  `RecordedStateRead` in `app/take`: `read(Path cloneDir, String taskId)` over
  `TaskStoreGit.readRecordedState(Path worktree, String taskId)` run in the factory clone, never
  throwing; a failed read is none and one WARN under the new operator event
  `SUMMARY_STATE_UNREADABLE` (catalog entry and its gates in this task). Consumers, each shown
  to take the state from it: `TakeCrashAbort.onCrash(TakeOrder, RuntimeException)` and
  `TakeQuarantinePark` (`onQuarantine`, `onViolation`); delete both
  `TaskState.atStageStart(order.run().definition().stages().getFirst().name())`. Make the state
  `@Nullable` on `TakeResult.Aborted(TaskState, UntrustedText)`, `TakeResult.AwaitingHuman(TaskState,
  ParkReason, String)`, `AbortFuse.handle` and `AbortHandler.handle`; replace
  `TaskSummary.crashed(Duration)` with `withoutState(Outcome, parkReason, Duration)` and call it
  from `TaskSummaryAssembler` for a result with no state and from `SlotOutcomeLog.crashed`;
  `RunSummaryAccumulator` adds no tokens for such a result until task 4.1a replaces its
  parameter. Add `InventedStateBoundarySpec` in `:bootstrap` with the allowlist of D11. Specs:
  `RecordedStateReadSpec` on a real repository (a state at the register read by the clone's
  path with no worktree; no register; a failing read, with its WARN), the crash and quarantine
  specs with a task that has recorded rounds, `TaskSummarySpec`, `TaskSummaryAssemblerSpec`.
  Verify: those by name, with `InMemoryTakeAbortAccountingSpec` and
  `InMemoryTakeLifecycleAbortSpec` green again; `InventedStateBoundarySpec` red with the
  literal restored in `TakeCrashAbort`; PIT on `RecordedStateRead`, `TakeCrashAbort`,
  `TakeQuarantinePark`, `TaskSummary`, `TaskSummaryAssembler`. Report the sweep of
  `atStageStart(` with every hit.
- [x] 3.6 Wire the holder into `take`, `serve` and `run`: cleared where a pickup starts, read
  where `TakeDispatcher`, `SlotOutcomeLog` and the ledger writer assemble (the drain run's
  accumulator reads it the same way, in task 4.1a). Verify:
  `ServeRuntimeWiringSpec` gains one feature per wiring, each red with the wiring removed; the
  take dispatch spec by name. The bare `take`'s task id reaches the assembler as a value (D3 as
  amended): `BareTakeClaimWalk.resolve` and `TakeBareAuto.run` return the claimed `TaskRef`
  beside the `TakeResult`, the `MDC.get` at `TakeDispatcher.java:105` is deleted, and
  `MdcReadBoundarySpec` in `:bootstrap` asserts no production source calls `MDC.get(`. Verify
  also: that spec, red with the call restored; a bare-take feature whose summary names the
  pickup's rounds with the MDC key cleared before the summary is assembled.
- [x] 3.6a Give the attempt result's word its owner (D15, D11 row 6). `AttemptRecord.Result`
  gains a word per constant (`passed`, `qualityFailure`, `cannotVerify`, `decisionNeeded`,
  `budgetExhausted`), `wire()` and `fromWire(String)` returning the constant or empty, in the
  shape of `DecisionScope`. Consumers, each checked off: `StateJsonMapper.toResult` and
  `fromResult` (the reader keeps its `IllegalArgumentException` and message for an unknown
  token), `AttemptMapper.toResult`, `UsageReportJsonMapper.toResult`,
  `UsageTextRenderer.renderResult`: the five-arm switches are deleted and the call sites take
  `wire()`. `AttemptMapper` is a package-private class again, with no `toResult`. Exemption, not touched:
  `StatusLineFormatter.resultLabel`. Specs: `AttemptResultWireSpec` in `:domain` (the five words
  by hand; `fromWire(wire(r)) == r` over `values()`; an unknown token is empty); one feature
  over `values()` in the spec of each of the four consumers asserting the word written equals
  `wire()`; `AttemptResultOwnerSpec` in `:bootstrap` as D11 words it. In
  `EscalationKindOwnerSpec`'s list, `StateJsonMapper` and `UsageTextRenderer` leave,
  `AttemptRecord` joins as the attempt result's owner, and the reasons of `AttemptMapper` and
  `UsageReportJsonMapper` lose the attempt result. In `docs/sync-pair-registry.md`, the row of
  task 3.3a loses the attempt result, `StateJsonMapper` and `UsageTextRenderer`, and names D15
  for the set that left. Verify: the named specs; the existing state-file, status JSON, usage
  JSON and usage text specs unchanged and green; `AttemptResultOwnerSpec` red with one switch
  restored in `UsageTextRenderer`; PIT on `AttemptRecord*`, `StateJsonMapper`, `AttemptMapper`,
  `UsageReportJsonMapper`, `UsageTextRenderer`. Report the sweep: the grep for
  `"qualityFailure"` and for `case QUALITY_FAILURE` over every `src/main`, each hit and what
  happened to it.
- [x] 3.7 Render the summary (`AnchorLog`) with scoped names, with `AnchorLog`'s own one-line
  usage form (task 5.1 makes it the shared owner), and the escalation kind; render the attempt line and the closing line in
  `LoggingEventListener` (stage, attempt, result, position after, stage attempts; kind; the
  question line capped at `REQUEST_EXCERPT_CHARS` through the log exit). The result is
  `AttemptRecord.Result.wire()` (task 3.6a), never a mapper of another document. A summary
  without a state reads `stage=none` (D14, part 3). The run-start line of the same listener
  names its counter `stageAttempts=` (D1, D13 clause 2; it reads `attemptsUsed=` today at
  `LoggingEventListener.java:73`) and renders its position as the attempt line does. Verify:
  `AnchorLogSpec`, `LoggingEventListenerSpec` by name with the scenarios of the factory-logging
  delta; PIT on both.
- [x] 3.8 Add `PickupUsageIdentitySpec` on a real repository: a task parked after two rounds,
  returned and delivered after three; assert each summary's pickup and task figures and that
  the pickups add up to the tip's totals; a pickup killed after one round is followed by one
  whose `pickupRounds` excludes it. Two more features for D14: a pickup that records two rounds
  and then crashes on its terminal tracker write is followed by a pickup that records one, and
  the two lines add up to the tip's totals; a task with recorded rounds parked for a quarantined
  branch names them as the task's. Verify: green, and red with `since` replaced by the task's
  totals; the crash feature red with `RecordedStateRead` returning none.

## 4. Ledger and dashboard (FR6, FR7, D5)

- [x] 4.1 Rename the fields of `TaskOutcomeLine`, `TaskOutcomeLineDto` and `LedgerJsonMapper`
  to `stageAttempts`, `pickupRounds`, `pickupTokensByModel`, `taskRounds`, `taskTokensByModel`;
  build them in `TaskOutcomeLineAssembler` from the summary. Verify: the mapper's and the
  assembler's specs by name, the scenarios of the serve-observability delta included; PIT on
  the three classes.
- [x] 4.1a Make the drain run's summary a consumer of the pickup's usage (FR15; D5 as amended;
  D11 row 2). `RunSummaryAccumulator.record(TakeResult)` becomes `record(TaskSummary)`: it counts
  by `summary.outcome()` and adds `UsageFold.byModel(summary.pickupUsage())` through
  `UsageFold.addByModel`; the class no longer imports `TakeResult` or `TaskState`. Its caller
  (`TakeSlotRunner.java:179`) hands it the summary of the result, assembled as the ledger line's
  is, the holder of task 3.6 read without consuming; a result with no summary feeds nothing.
  Rename the `tokensByModel` component of `RunSummaryLine` and of `RunSummaryLineDto`, and the
  accumulator's accessor, to `pickupTokensByModel`, through `RunSummaryLineAssembler` and
  `LedgerJsonMapper`. Add `RunSummaryLedgerIdentitySpec` where the real slot runner and ledger
  writers are assembled (`ServeRuntimeWiringSpec`'s fixture is the model), with the three
  scenarios of the delta's "runSummary only for drain runs": a task with rounds recorded before
  the run, and a task parked, returned and delivered within it; the line's tokens, read from the
  ledger file, equal the sum over the run's `taskOutcome` lines. Verify: the accumulator's, the
  assembler's and the mapper's specs by name and the new spec; the new spec red with the
  accumulator adding `summary.taskUsage()`; PIT on `RunSummaryAccumulator`,
  `RunSummaryLineAssembler` and the mapper. Sweep: `grep -rn "\.totals()" --include='*.java'`
  over every `src/main`, each hit named with its scope.
- [x] 4.2 Read `pickupTokensByModel` in `LedgerAggregator`; count a `taskOutcome` line without
  it in the outcomes and in a new older-format count of the history view; confirm
  `SweepActionAggregator` still ignores the line. Verify: `LedgerAggregatorSpec` by name with
  the four scenarios of the dashboard-page delta, written through the real mapper for the new
  format and from a committed old-format line; PIT on `LedgerAggregator`.
- [x] 4.3 Render the older-format note on the dashboard page; update the registry row of
  `LedgerJsonMapper` ↔ `LedgerAggregator` in `docs/sync-pair-registry.md`. Verify: the
  page's spec by name; the row names the five fields, the older-format rule, and the `runSummary`
  line's `pickupTokensByModel` as written with no reader in the factory. The row's reader end
  names `dashboard/HistoryTokens` beside `LedgerAggregator`: task 4.2 moved the read of
  `pickupTokensByModel` and the older-format count there.

## 5. Usage renderers (FR10, FR13, D8, D9, D11 row 4)

- [x] 5.1 Make the one-line form of tokens by model (today `AnchorLog.renderTokens`) the owner
  of that form, with its word for unreported usage; use it in `StatusTextRenderer.appendTotals`
  and in `UsageTextRenderer`'s totals; reword "rounds folded" to the summary's word. Verify:
  `StatusTextRendererSpec`, `UsageTextRendererSpec` by name with the scenarios of the
  status-report delta, and the main-spec scenario "Text render names the snapshot's position",
  whose feature in `StatusTextRendererSpec` is updated to the new word with its marker kept;
  PIT on the owner and both renderers.
- [x] 5.1a Render the agent round's closing line through the owner (D9 as amended; D11 row 4).
  `UsageText` gains `tokens(Map<String, TokenUsage>)`, the per-model form for one round's map,
  and `tokens(UsageSnapshot)` calls it after the fold, so the form is spelled once.
  `LoggingAgentProgressListener` logs `round finished: tokens=…, summary=…` from it instead of
  passing the map as an argument (`LoggingAgentProgressListener.java:69`). Verify: the
  listener's spec by name, with a feature for two models (model-id order, no `TokenUsage[`, no
  `tokensByModel=`) and one for an empty map (`unreported`); `UsageText`'s spec; PIT on
  `UsageText` and `LoggingAgentProgressListener`. Report the sweep: every log call in every
  `src/main` whose argument is a `TokenUsage`, a map of them or a `UsageSnapshot`, with each hit.
- [x] 5.1b Render the execution's closing line through the owner (D9 as amended again; D11 row
  4). `UsageText` gains `usage(Map<String, ModelUsage>)`: per model, in model-id order, the
  token form followed by `$` and `UsageCostWords.dollars` of the model's cost, or by `unpriced`
  when it has none; `unreported` for an empty map; the token part shares the rendering of
  `tokens(Map<String, TokenUsage>)`. `LoggingEventListener.logExecutionFinished` logs
  `usage=…` from it in place of `byModel={}` with the map. Verify: the listener's spec by name,
  with features for a priced model, an unpriced one and an empty map, each asserting no
  `ModelUsage[` and no `TokenUsage[`; `UsageText`'s spec; PIT on `UsageText` and
  `LoggingEventListener`.
- [x] 5.1c In `LoggingEventListener.logExecutionFinished`, pass the executor's wall time through
  `orDash`, as the line's other absent fields are, so an unreported time reads `wallTime=-`
  and never `wallTime=null` (D9 as amended again). Verify: the listener's spec by name with a
  feature for an execution that reported no wall time; PIT on `LoggingEventListener`.
- [x] 5.2 Move the Markdown usage renderer and its cells where `status` can reach them; give it
  the end of the elapsed time as an argument and a result that names its parts (totals lines,
  stage table, collapsed role and model tables); make `UsageMarkdownCells` render the compact
  figures of UX4 (a figure of 1000 and above rounded with a unit, a duration in hours, minutes
  and seconds). The summary line's `wall=` (`AnchorLog`) takes its text from the same duration
  cell (D8, UX1), and the specs that pin `wall=PT…` move to that form. `UsageCommand` passes the clock and prints the parts joined, its output changing
  by the collapsed block and the compact figures; `--json` keeps the exact figures. Verify:
  `UsageMarkdownRendererSpec` and the usage command's spec by name, with the scenario "A large
  figure is shown with a unit"; PIT on the renderer and `UsageMarkdownCells`.
- [x] 5.3 Add `UsageTextOwnerSpec` to `:bootstrap`: the totals label and the per-model form
  each in one production file; and a feature rendering the summary line, the status text, the
  finish report, the checkpoint report, the agent round's closing line (task 5.1a) and the
  execution's closing line (task 5.1b) and asserting none holds `TokenUsage[`, `ModelUsage[` or
  `tokensByModel=`. Verify: green; red with `appendTotals` restored.

## 6. Tracker reports (FR10, FR11, FR12, NFR-R1, NFR-S1, D8)

- [x] 6.1 Build the finish report with the usage parts: `TrackerReport` renders them from the
  recorded rounds and the totals it already holds, the elapsed time ending at the last recorded
  round's end, stage names and model ids through the tracker plane; an unreadable history
  yields the "usage unavailable" line. The check of the rounds against the recorded totals has
  one owner (D8 as amended; D11, the `RecordedUsage` row): add `RecordedUsage.of(rounds,
  recordedTotals)` in `status`, answering `Agreed` or `Disagreeing`; `UsageMarkdownRenderer.render`
  and `renderRecorded` take the `Agreed`; `UsageCommand.print` throws
  `UsageTotalsMismatchException` on `Disagreeing` and passes the `Agreed`'s totals to its three
  renderings; `TrackerReport` renders the unavailable line for `Disagreeing` and still posts; the
  comparisons at `UsageCommand.java:103` and `TrackerReport.java:137` are deleted. Verify:
  `TrackerReportSpec` and `TrackerReportUsageSpec` by name with the scenarios
  "A delivered task carries its usage", "An incomplete cost is a lower bound", "A stage name
  cannot break the table", "An unreadable history is said", "A record that disagrees with
  itself is said"; `RecordedUsage`'s spec; the usage command's spec unchanged and green; PIT on
  `TrackerReport`, `RecordedUsage`, `UsageMarkdownRenderer` and `UsageCommand`. Report the sweep:
  `foldAll(` over every `src/main`, each hit and whether it compares with recorded totals.
- [x] 6.2 Enter the usage parts into `TrackerCommentFit` in the drop order of D8, ahead of the
  round listing's shortening. Verify: `TrackerReportFitSpec` by name with "A long report keeps
  the totals"; PIT on the fit's changed class.
- [x] 6.3 Build the checkpoint report without totals (`TakePauseExit`) and confirm the
  escalation report carries none. Verify: the pause exit's and the escalation exit's specs by
  name with the two scenarios of "Only the finish report carries usage".
- [x] 6.4 Assert the agreement and the recovery on the real flow: a task of three stages with
  one failed round is delivered; `gnomish usage --markdown` on the same tip gives the same
  per-stage, per-role and per-model figures; a finish recovered after a kill, with the clock
  moved an hour, posts the same usage. Verify: the spec green; it carries the markers of "The
  report and the usage command agree", "The posting round is not missing" and "A recovered
  finish posts the same usage".

## 7. Truth spec (NFR-O1, NFR-O2, M5)

- [x] 7.1 Add one spec in `:bootstrap` that drives a task, on a bare origin and the real
  adapters, through a failed attempt, a pass, an escalation, a return, a delivery and the
  cleanup, capturing the log through `LogCaptureSupport` and the ledger file, and asserts:
  every lifecycle anchor's word against the subject of the commit at that point of `git log`;
  every attempt line against the round the branch records; both summaries and both ledger lines
  against the tip's recorded rounds and totals; the dashboard aggregate of the two lines
  against the tip's totals; and that the whole captured log holds no `TokenUsage[`, `ModelUsage[`
  or `UsageSnapshot[` (D9 as amended again: the gate of the class, on the real flow). Verify: green; then, one at a time, revert the fix of FR1, FR3, FR4
  and FR5 locally and record that the spec goes red for each.

## 8. Documentation (FR14, UX5)

- [x] 8.1 Update `docs/guides/operator-guide-inspect.md` (the totals' text form; the Markdown
  report is what the factory posts at delivery and what a project may post elsewhere),
  `docs/guides/operator-guide-observability.md` and `operator-guide-dashboard.md` (the summary
  line's fields, the ledger line's fields, the `runSummary` line's `pickupTokensByModel`, the
  older-format note, the killed-pickup limit of
  NG8) and `docs/reference-pipelines.md` (the usage stage is optional). Verify: `grep -rn
  "attemptsUsed\|tokensByModel=\|rounds folded" docs/guides` returns only the status document's
  `currentStage.attemptsUsed`.
- [x] 8.2 Add to the next release's notes in `docs/releases/<next tag>.md` (the file the
  release workflow reads at the tagged commit), created if absent with the next version the
  release process will tag (today `v0.2.0`), under a heading of their own: the two removed and five
  added `taskOutcome` fields with what to read instead; the renamed tokens of the `runSummary`
  line; the anchor's words (`cleanup`,
  `write-confirmed`, lower case); the usage in the finish comment; a project's `usage-report`
  stage is optional, and a script that reads `executorUsage` or `judgeUsage` from `state.json`
  must call `gnomish usage --markdown` instead. Verify: the notes hold the four items.

## 9. Final gate

- [x] 9.0 Accept the break of the plugin contract surface (D2 as amended): in
  `gnomish-plugin-api/build.gradle` set the version to 0.21.0 and bring the comment above it up
  to date (the nineteenth breaking move, this change and D2); add the 0.21.0 row to the README's
  "Versioning" table (`EngineEvent.RunStarted` carries the task's totals at the run's start: it
  gained a `UsageSnapshot totals` component, so its three-argument constructor is gone); run
  `./gradlew :gnomish-plugin-api:updateApiCompatibilityBaseline`. No three-argument constructor
  is restored. Verify: `./gradlew :gnomish-plugin-api:japicmpApiGate` green; the gate's report
  before the regeneration named `RunStarted` and nothing else, quoted in the task's report.
- [x] 9.1 `openspec validate fix-untruthful-operator-reports --strict` and
  `scripts/check-merged-specs.sh fix-untruthful-operator-reports` pass; `./gradlew
  checkSpecContract` passes with every scenario of the six deltas marked.
- [x] 9.2 Root `./gradlew check` green, once; fix what fails and rerun.
- [x] 9.3 Report the old-way sweeps of D11, with the grep and every hit:
  `ServiceCommitMessages.cleanup\|trackerWriteConfirmed\|interruptedDenials`; `"TRACKER_WRITE_CONFIRMED"\|"CLEANUP"`;
  `byModel(.*finalState` in `status`, `app/take` and `serveobservability`; `renderTokens`; the six kind literals
  (outside `EscalationKind`: only the allowlisted files of the other vocabularies);
  `"qualityFailure"` (only `AttemptRecord`) and `case QUALITY_FAILURE` (only
  `StatusLineFormatter`);
  `atStageStart(` (only the allowlist of `InventedStateBoundarySpec`); `MDC.get(` (no hit).
  Recommend a commit message; do not commit.

## Operator follow-up

- After this change's pull request has merged, the operator adds to `.claude/rules/logging.md`
  on `main` the section and the four checklist items (10–13) of design D13, copied verbatim, in a commit of its own
  (`docs(rules): a line names its subject and the scope of its numbers`). Check:
  `grep -n "A line names its subject" .claude/rules/logging.md` is not empty.

## Workflow follow-up

- Update `add-stage-finished-event` against this change before it is applied (its D5 and its
  `Engine events` delta), and sequence `add-epic-decomposition`'s `decomposed` line after the
  fields of D5.
- A project that runs a `usage-report` stage removes it or repoints its script when it moves
  to the release that carries this change.
