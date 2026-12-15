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
- [ ] 1.2 Check the text of design D13 (the logging rule's new section) against the code as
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

## 3. Pickup usage and the summary (FR3, FR4, FR5, FR8, FR9, D2–D4, D7, D11 rows 2, 3)

- [ ] 3.1 Add `UsageFold.since(before, after)`: tokens per role and model, rounds and cost of
  what `after` holds beyond `before`; refuses an `after` that does not extend `before`. Spec:
  `since(s, s)` is empty; `fold` then `since` returns the folded round; an incomplete cost stays
  incomplete; the refusal. Verify: `:domain:test --tests '*UsageFold*'`; PIT on `UsageFold`.
- [ ] 3.2 Carry the starting totals on `EngineEvent.RunStarted` (emitted from the resumed state
  at `Engine.java:47`); update every listener's arm. Verify: `:domain:test --tests
  '*EngineEvent*' --tests '*EngineSpec'`, `:application:compileTestGroovy`.
- [ ] 3.3 Add the escalation kind words as one function over the sealed `EscalationReport` and
  route `EscalationMapper` through it. Spec: all six kinds, exhaustively. Add
  `EscalationKindOwnerSpec` (each word in one production file). Verify: both specs by name; the
  status JSON specs unchanged and green; PIT on the function and `EscalationMapper`.
- [ ] 3.4 Add the per-task holder (D3): records the totals of the first `RunStarted` after the
  pickup's start and the escalation report of `TaskFinished`; cleared at the pickup's start;
  read without consuming. Spec: two pickups of one task id in one process; a second `RunStarted`
  in one pickup keeps the first baseline; no entry reads as "no engine run"; a real-thread
  feature for a start and a read on different threads. Verify: its spec by name; PIT on it.
- [ ] 3.5 Give `TaskSummary` the facts of D4 (stage attempts, pickup usage, task usage,
  escalation kind) and its one factory over a `PickupBaseline`; delete the duplicated `summary`
  and `stageOf` of `TaskSummaryAssembler` and `SummaryAccumulatorListener`; route
  `SlotOutcomeLog`'s crash summary through the factory. Reword the pair's `Kept in sync with`
  markers. Verify: `TaskSummarySpec`, `TaskSummaryAssemblerSpec`,
  `SummaryAccumulatorListenerSpec` by name; PIT on the three classes.
- [ ] 3.6 Wire the holder into `take`, `serve` and `run`: cleared where a pickup starts, read
  where `TakeDispatcher`, `SlotOutcomeLog` and the ledger writer assemble. Verify:
  `ServeRuntimeWiringSpec` gains one feature per wiring, each red with the wiring removed; the
  take dispatch spec by name.
- [ ] 3.7 Render the summary (`AnchorLog`) with scoped names, with `AnchorLog`'s own one-line
  usage form (task 5.1 makes it the shared owner), and the escalation kind; render the attempt line and the closing line in
  `LoggingEventListener` (stage, attempt, result, position after, stage attempts; kind; the
  question line capped at `REQUEST_EXCERPT_CHARS` through the log exit). Verify:
  `AnchorLogSpec`, `LoggingEventListenerSpec` by name with the scenarios of the factory-logging
  delta; PIT on both.
- [ ] 3.8 Add `PickupUsageIdentitySpec` on a real repository: a task parked after two rounds,
  returned and delivered after three; assert each summary's pickup and task figures and that
  the pickups add up to the tip's totals; a pickup killed after one round is followed by one
  whose `pickupRounds` excludes it. Verify: green, and red with `since` replaced by the task's
  totals.

## 4. Ledger and dashboard (FR6, FR7, D5)

- [ ] 4.1 Rename the fields of `TaskOutcomeLine`, `TaskOutcomeLineDto` and `LedgerJsonMapper`
  to `stageAttempts`, `pickupRounds`, `pickupTokensByModel`, `taskRounds`, `taskTokensByModel`;
  build them in `TaskOutcomeLineAssembler` from the summary. Verify: the mapper's and the
  assembler's specs by name, the scenarios of the serve-observability delta included; PIT on
  the three classes.
- [ ] 4.2 Read `pickupTokensByModel` in `LedgerAggregator`; count a `taskOutcome` line without
  it in the outcomes and in a new older-format count of the history view; confirm
  `SweepActionAggregator` still ignores the line. Verify: `LedgerAggregatorSpec` by name with
  the four scenarios of the dashboard-page delta, written through the real mapper for the new
  format and from a committed old-format line; PIT on `LedgerAggregator`.
- [ ] 4.3 Render the older-format note on the dashboard page; update the registry row of
  `LedgerJsonMapper` ↔ `LedgerAggregator` in `docs/sync-pair-registry.md`. Verify: the
  page's spec by name; the row names the five fields and the older-format rule.

## 5. Usage renderers (FR10, FR13, D8, D9, D11 row 4)

- [ ] 5.1 Make the one-line form of tokens by model (today `AnchorLog.renderTokens`) the owner
  of that form, with its word for unreported usage; use it in `StatusTextRenderer.appendTotals`
  and in `UsageTextRenderer`'s totals; reword "rounds folded" to the summary's word. Verify:
  `StatusTextRendererSpec`, `UsageTextRendererSpec` by name with the scenarios of the
  status-report delta, and the main-spec scenario "Text render names the snapshot's position",
  whose feature in `StatusTextRendererSpec` is updated to the new word with its marker kept;
  PIT on the owner and both renderers.
- [ ] 5.2 Move the Markdown usage renderer and its cells where `status` can reach them; give it
  the end of the elapsed time as an argument and a result that names its parts (totals lines,
  stage table, collapsed role and model tables); make `UsageMarkdownCells` render the compact
  figures of UX4 (a figure of 1000 and above rounded with a unit, a duration in hours, minutes
  and seconds). `UsageCommand` passes the clock and prints the parts joined, its output changing
  by the collapsed block and the compact figures; `--json` keeps the exact figures. Verify:
  `UsageMarkdownRendererSpec` and the usage command's spec by name, with the scenario "A large
  figure is shown with a unit"; PIT on the renderer and `UsageMarkdownCells`.
- [ ] 5.3 Add `UsageTextOwnerSpec` to `:bootstrap`: the totals label and the per-model form
  each in one production file; and a feature rendering the summary line, the status text, the
  finish report and the checkpoint report and asserting none holds `TokenUsage[` or
  `tokensByModel=`. Verify: green; red with `appendTotals` restored.

## 6. Tracker reports (FR10, FR11, FR12, NFR-R1, NFR-S1, D8)

- [ ] 6.1 Build the finish report with the usage parts: `TrackerReport` renders them from the
  recorded rounds and the totals it already holds, the elapsed time ending at the last recorded
  round's end, stage names and model ids through the tracker plane; an unreadable history
  yields the "usage unavailable" line. Verify: `TrackerReportSpec` by name with the scenarios
  "A delivered task carries its usage", "An incomplete cost is a lower bound", "A stage name
  cannot break the table", "An unreadable history is said"; PIT on `TrackerReport`.
- [ ] 6.2 Enter the usage parts into `TrackerCommentFit` in the drop order of D8, ahead of the
  round listing's shortening. Verify: `TrackerReportFitSpec` by name with "A long report keeps
  the totals"; PIT on the fit's changed class.
- [ ] 6.3 Build the checkpoint report without totals (`TakePauseExit`) and confirm the
  escalation report carries none. Verify: the pause exit's and the escalation exit's specs by
  name with the two scenarios of "Only the finish report carries usage".
- [ ] 6.4 Assert the agreement and the recovery on the real flow: a task of three stages with
  one failed round is delivered; `gnomish usage --markdown` on the same tip gives the same
  per-stage, per-role and per-model figures; a finish recovered after a kill, with the clock
  moved an hour, posts the same usage. Verify: the spec green; it carries the markers of "The
  report and the usage command agree", "The posting round is not missing" and "A recovered
  finish posts the same usage".

## 7. Truth spec (NFR-O1, NFR-O2, M5)

- [ ] 7.1 Add one spec in `:bootstrap` that drives a task, on a bare origin and the real
  adapters, through a failed attempt, a pass, an escalation, a return, a delivery and the
  cleanup, capturing the log through `LogCaptureSupport` and the ledger file, and asserts:
  every lifecycle anchor's word against the subject of the commit at that point of `git log`;
  every attempt line against the round the branch records; both summaries and both ledger lines
  against the tip's recorded rounds and totals; the dashboard aggregate of the two lines
  against the tip's totals. Verify: green; then, one at a time, revert the fix of FR1, FR3, FR4
  and FR5 locally and record that the spec goes red for each.

## 8. Documentation (FR14, UX5)

- [ ] 8.1 Update `docs/guides/operator-guide-inspect.md` (the totals' text form; the Markdown
  report is what the factory posts at delivery and what a project may post elsewhere),
  `docs/guides/operator-guide-observability.md` and `operator-guide-dashboard.md` (the summary
  line's fields, the ledger line's fields, the older-format note, the killed-pickup limit of
  NG8) and `docs/reference-pipelines.md` (the usage stage is optional). Verify: `grep -rn
  "attemptsUsed\|tokensByModel=\|rounds folded" docs/guides` returns only the status document's
  `currentStage.attemptsUsed`.
- [ ] 8.2 Add to the next release's notes in `docs/releases/<next tag>.md` (the file the
  release workflow reads at the tagged commit), created if absent with the next version the
  release process will tag (today `v0.2.0`), under a heading of their own: the two removed and five
  added `taskOutcome` fields with what to read instead; the anchor's words (`cleanup`,
  `write-confirmed`, lower case); the usage in the finish comment; a project's `usage-report`
  stage is optional, and a script that reads `executorUsage` or `judgeUsage` from `state.json`
  must call `gnomish usage --markdown` instead. Verify: the notes hold the four items.

## 9. Final gate

- [ ] 9.1 `openspec validate fix-untruthful-operator-reports --strict` and
  `scripts/check-merged-specs.sh fix-untruthful-operator-reports` pass; `./gradlew
  checkSpecContract` passes with every scenario of the six deltas marked.
- [ ] 9.2 Root `./gradlew check` green, once; fix what fails and rerun.
- [ ] 9.3 Report the old-way sweeps of D11, with the grep and every hit:
  `ServiceCommitMessages.cleanup\|trackerWriteConfirmed\|interruptedDenials`; `"TRACKER_WRITE_CONFIRMED"\|"CLEANUP"`;
  `byModel(.*finalState` in `status` and `app/take`; `renderTokens`; the six kind literals.
  Recommend a commit message; do not commit.

## Operator follow-up

- After this change's pull request has merged, the operator adds to `.claude/rules/logging.md`
  on `main` the section and the three checklist items of design D13, in a commit of its own
  (`docs(rules): a line names its subject and the scope of its numbers`). Check:
  `grep -n "A line names its subject" .claude/rules/logging.md` is not empty.

## Workflow follow-up

- Update `add-stage-finished-event` against this change before it is applied (its D5 and its
  `Engine events` delta), and sequence `add-epic-decomposition`'s `decomposed` line after the
  fields of D5.
- A project that runs a `usage-report` stage removes it or repoints its script when it moves
  to the release that carries this change.
