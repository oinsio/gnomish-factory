# Tasks: unify-reports

Traceability: FR, NFR, UX and M IDs from `proposal.md`; decisions D1 to D18 from `design.md`.
This change starts after `answer-git-questions-once`, `own-sandbox-box`,
`answer-tracker-calls-once`, `unify-run-ending`, `single-entry-task-run`,
`model-branch-register-pair`, `refuse-task-with-gone-branch` and `model-task-coordination`
are archived. Task 0.1 checks what they left. If a signature differs from the design, stop and
correct the design through `/opsx:update` first.
TDD per `.claude/rules/testing.md`: every task's spec is written red first, and every scenario
of the deltas gets its marker `// Scenario: <spec-id> / <title>` with the test that exercises
it. Per-task verification follows `.claude/rules/verification-scope.md`: the named specs, the
compile of the touched modules, Spotless, and `pitestVerifyAllKilled -PpitScope=<the task's
classes>`. The root `check` runs once, in group 10.
No task makes a request to a remote service. Git is a real repository in a temporary
directory. Docker is the fake host of the sandbox's specs (`FakeDockerHost`), and no task
creates a docker object. Time comes from the virtual clock.

Path prefixes: `A`, `D`, `AG`, `SD`, `EC`, `BT` as in `design.md`, and
`AT` = `application/src/test/groovy/com/github/oinsio/gnomish`,
`DT` = `domain/src/test/groovy/com/github/oinsio/gnomish/domain`,
`AGT` = `adapters/git/src/test/groovy/com/github/oinsio/gnomish/adapter/git`,
`SDT` = `sandbox/docker/src/test/groovy/com/github/oinsio/gnomish/sandbox/environment`.

Every task leaves every module compiling and the build green. A task that changes a signature
changes every caller of it in the same task. A task that deletes a class comes after the task
that moves the last caller of that class. A spec that is red until a later task is marked
`@PendingFeature` with the number of that task, and the task removes the mark.

Two stops. Task 4.2 does not start before the owner has answered Q1 of the proposal. If the
answer reverses the choice, `/opsx:update` changes FR7, design D6 and D18, the deltas of
`observability/factory-logging`, `cli/manual-run` and `tracker/tracker-take`, and tasks 0.2,
4.1, 4.2, 4.7 and 9.3 first. Task 5.2 does not start before the owner has answered Q3 and Q4.
If an answer reverses the choice, `/opsx:update` changes FR11, the table of design D9, the two
usage requirements of `cli/task-inspection` and tasks 1.4, 5.2 and 9.1 first.

## 0. What the siblings left

- [ ] 0.1 Read the code as the eight siblings left it and write the findings into this task as
      a short list, each with its file and line: the package of `ParkReason` (D6 expects
      `domain`); the type of the park reason in `A/status/TaskSummary.java` (D5 expects
      `ParkReason`); `RunEnding` with `parkReason()` and `RunEnding.of(TaskOutcome)`, and
      `TakeResult.ending()` (D4, D5); the outcome constant of a park owed in
      `TaskSummary.Outcome` and whether `OutcomeCounts` gained a fifth count (D4); the class
      and the signature through which the one parse of a registered commit hands back the task
      record, and where `TipEnvelopeReader`, `BranchStateReader`, `TaskBranchLister`,
      `UsageHistoryWalker`, `TaskHistory`, `TaskBase` and `DeliveredBranchReader` live after
      the package split of `model-branch-register-pair` (D9); whether `TaskStateWalk.stateAt`
      refuses a failed `git show` (task 5.5 of `answer-git-questions-once`, D10); the source of
      a role after `own-sandbox-box` (`StampReading.role()`, D7); and whether `BoardModel` and
      the board's rows changed their park reason component in `model-task-coordination`. Also
      record the commit this change starts on (`git rev-parse HEAD`), for task 10.2. Verify:
      the list names each fact, and a difference from the design stops the work for
      `/opsx:update`.
- [ ] 0.2 (FR7, FR11, D18) Layer the deltas on what the siblings left in `openspec/specs/`.
      First: compare the MODIFIED block of `specs/cli/manual-run/spec.md` of this change with
      "Exit codes by outcome family" of `openspec/specs/cli/manual-run/spec.md`, and copy every
      difference but the word `infra` and this change's own ID and notes into the delta. Do not
      copy the notes of the siblings that point forward to this change ("`unify-reports`
      (sequenced after this change) rewrites the scenario ..."): they are stale once this delta
      lands.
      Second: create `specs/tracker/tracker-take/spec.md` with a MODIFIED block for "Run and
      take report the park reason the escalation answers": the whole requirement as the stable
      specs hold it, every scenario kept, and the scenario, the traceability line and the note
      of design D18. Third: create `specs/lifecycle/run-ending/spec.md` with a MODIFIED block
      for "A failure of a run is classified once", in the same way, with the scenario "A
      refusal by version keeps its own line" as design D18 writes it. Each block opens with
      the note `Layered on … as modified by unify-run-ending (sequenced before this change)`.
      If a requirement or a scenario title is not in the stable specs as D18 names it, stop
      for `/opsx:update`. Verify: `openspec validate unify-reports --strict` and
      `scripts/check-merged-specs.sh unify-reports` are green, and no scenario of the three
      stable requirements is missing from its block.

## 1. The consequences before the fix (M1, D13)

Each spec of this group is committed red, with `@PendingFeature` naming the task that turns it
green. A spec that passes on the code as it stands refutes its consequence: the task then says
so in its report, and the part of the work that rested on it ends through `/opsx:update`.

- [ ] 1.1 (FR2, D2) In a new `AT/app/UsageAgentTimeAgreementSpec.groovy`, build one round with
      two `transform` participants (wall times 40 s and 20 s) and render it by
      `UsageTextRenderer` and by `UsageMarkdownRenderer`. Assert that both show one minute for
      the round. Add a second feature for a round whose only transform participant reported no
      wall time. Record in the task report whether any production path can record two
      transform entries today (read `D/engine/Participants.java` and its callers). Verify: the
      first feature is red on today's code, with 40000 against `1 min`.
- [ ] 1.2 (FR7, D6) In a new `AT/status/ParkReasonWordAgreementSpec.groovy`, park one task for
      each reason, render its summary line by `AnchorLog` and its board row by
      `BoardTextRenderer` and `BoardJsonMapper`, and assert one word in all three. Verify: red
      on today's code, `ESCALATION` against `escalation`.
- [ ] 1.3 (FR8, D7) In a new `SDT/RoleWordAgreementSpec.groovy`, over `FakeDockerHost`, list
      the box of a round by the inventory and let the sweep stop the same box. Assert that the
      role of the inventory row equals the role of the verdict, for every role the inventory
      can show. Verify: red on today's code for the round's box, `main` against `main-box`.
- [ ] 1.4 (FR11, D9) In a new `AT/app/UsageRecordReadSpec.groovy`, over a real git repository,
      run `StatusCommand` and `UsageCommand` on one branch for each of the rows 1 to 14 of the
      table of design D9: no branch; a run with both files; a foreign range above a parked run;
      a delivered task; a delivered task whose record behind the cleanup commit does not parse;
      a branch with no register and no factory file; a branch with no register and factory
      files at its tip; a register that is not an ancestor of the tip; a `state.json` of an
      unsupported version; a `task.json` that does not parse; a `state.json` that parses and
      holds an unknown word in a round record; a `task.json` that records an outcome with no
      `state.json`; a `task.json` with no outcome and no `state.json`; a register that names a
      commit with no factory file. Record the exit code and the first line of each command for
      each branch in the task report. Where a measurement differs from the columns "today" of
      the table, stop and correct the table through `/opsx:update`: a cell marked (m) was read
      from the code and not run. Each feature asserts the column "after" of its row. Verify:
      the features of rows 5 and 9 to 14 are red on today's code and marked `@PendingFeature`
      for task 5.2, and the features of rows 1 to 4 and 6 to 8 are green on today's code and
      carry no mark.
- [ ] 1.5 (FR12, D10) In `AGT/UsageHistoryUnreadableCommitSpec.groovy` and a new
      `AT/app/UsageSkippedCommitSpec.groovy`, over a real git repository, make the last commit
      of a stage carry a `state.json` that does not parse, with readable commits after it. Run
      `UsageCommand`. Record what happens: the design expects the refusal over differing
      totals, exit code 1 and no commit named. Assert that the refusal names the skipped
      commit. If the command renders a report with fewer rounds and exits 0, stop for
      `/opsx:update`: the consequence is then worse than the design says. Add a second feature
      over a scripted git whose `git log` of the history fails: the refusal says that the
      history could not be listed, and it does not say "no commit was skipped". Verify: both
      are red on today's code and marked `@PendingFeature` for task 5.5.
- [ ] 1.6 (FR10, D8) In `AT/app/TaskListRendererSpec.groovy`, render one running task in text
      and in JSON and assert that the JSON says the task is in progress. Verify: red on today's
      code, because the JSON has no such field.

## 2. The usage report (FR1 to FR3, FR13, D1, D2, D11, D13)

- [ ] 2.1 (NFR-O1, M7, D13) Pin what must not change. Add golden-output features, one fixture
      file for each render under the test resources, for: `StatusTextRenderer` and
      `StatusReportJsonMapper` over one report with two attempts, a decision and an
      escalation; `TaskListRenderer` text and JSON over one row of each shape, and beside
      them a foreign range above a run that records the outcome escalated (its JSON row holds
      `"outcome": "escalated"` and a diagnosis) and a row git refused to read
      (`TaskListRow.Unread`);
      `UsageTextRenderer`, `UsageReportJsonMapper` and `UsageMarkdownRenderer` over three
      stages with a failed round, a judge vote without cost and one transform participant per
      round; `TrackerReport.renderFinish` over the same rounds; `BoardTextRenderer` and
      `BoardJsonMapper` over `BoardReferenceFixture`; `BoxesTextRenderer` and
      `BoxInventoryJsonMapper` over three boxes; `AnchorLog.taskSummary` for each outcome;
      `LedgerJsonMapper` for one `taskOutcome` line of each outcome with a park reason and
      token counts of two models, one `runSummary` line and one `sweepAction` line of each
      role; `TakeResultDescription.describe` for each take result;
      `DashboardHtmlRenderer` over the fixture of `DashboardSandboxHygieneFixtureSpec`. Where a
      spec already pins the whole output, name it in the task report and add nothing. Verify:
      every pin is green on the code as task 0.1 found it.
- [ ] 2.2 (FR2, FR3, D2) Add `agentTime()` and `checksTime()` to `D/engine/AttemptRecord.java`
      and the record `D/engine/RoundTimes.java` with `over(List<AttemptRecord>)`. Write red
      first in a new `DT/engine/RoundTimesSpec.groovy`: two transform participants are summed,
      a participant of another role is not counted, no reported wall time is empty, one
      reported beside one unreported is the reported one, the checks time is the sum of the
      checks, and `over` counts the known agent times alone. Verify with that spec and the
      scoped PIT run of `AttemptRecord` and `RoundTimes`.
- [ ] 2.3 (FR1, D1) Add `A/usage/UsageReport.java` with `UsageRound`, `UsageStage` and the two
      factories over `RecordedUsage.Agreed`. Move the rule of the recorded end from
      `A/status/UsageMarkdownRenderer.java:80-88` into `asRecorded`. Write red first in a new
      `AT/usage/UsageReportSpec.groovy`: the stages appear in the order of first appearance,
      the tokens of a stage equal the fold of its rounds, the times of the task equal
      `RoundTimes.over` of all rounds, `asOf` ends the elapsed time at the given instant,
      `asRecorded` at the end of the last round, and an empty usage gives an empty report.
      Verify with that spec and the scoped PIT run.
- [ ] 2.4 (FR1, D1) List the importers first: `grep -rn "UsageMarkdownRenderer\|UsageMarkdownCells\|UsageMarkdown\b"
      --include="*.java" --include="*.groovy" .`, and put the list into the task report. Move
      `UsageMarkdownRenderer`, `UsageMarkdownCells` and `UsageMarkdown` from `A/status` to
      `A/usage`, and change the renderer to `render(UsageReport)`. Delete its private
      `agentTime`, `checksTime`, `byStage`, `elapsed` and `stageLine` folds. `AnchorLog`
      keeps reading the duration form through the moved class. In the same task change its two
      callers, so that the module compiles: the Markdown arm of `A/app/UsageCommand.java:115-116`
      builds `UsageReport.asOf`, and `A/status/TrackerReport.java:138-150` builds
      `UsageReport.asRecorded`. Verify: the pins of 2.1 for the Markdown, the finish comment
      and the summary line are green with no edit of a fixture, `TrackerReportUsageSpec` is
      green, and the Markdown half of 1.1 passes (the feature keeps its mark until 2.5).
- [ ] 2.5 (FR1, FR2, D1) Change `A/app/UsageTextRenderer.java` to `render(UsageReport)` and
      delete `executorWall` and the per-row fold. Change
      `A/usage/json/UsageReportJsonMapper.java` to `serialize(String, UsageReport)`. Change
      `A/app/UsageCommand.java:101-119` in the same task to build one `UsageReport.asOf` and
      hand it to the render the arguments name. Remove the pending mark of 1.1. Add the scenarios "Two
      transform participants are summed in every render", "A round with no reported wall time
      is unknown in the text", "One reported wall time beside an unreported one is the round's
      agent time" and "An unchanged record prints an unchanged report" with their markers.
      Verify: `AT/app/UsageAgentTimeAgreementSpec`, `UsageTextRendererSpec`,
      `UsageReportJsonMapperSpec`, `UsageCommandSpec` and the pins of 2.1 are green.
- [ ] 2.6 (FR1, NFR-O1, D1, D15) Write the identity spec
      `AT/usage/UsageRendersAgreeSpec.groovy`: for a generated set of rounds, with one to three
      transform participants per round and with unreported wall times among them, the tokens,
      the agent time and the checks time of each stage in the Markdown equal the sums of the
      text rows and the sums over the JSON entries. Add the scenarios "The three renders agree
      on a round's tokens and times" and "The finish comment restates the usage report" with
      their markers. Verify with that spec, `TrackerReportUsageSpec` and the pin of the finish
      comment.
- [ ] 2.7 (FR13, D11) Add `A/usage/wire/CheckWire.java` with the word of a verdict and the
      mapping of a finding, and make `A/status/json/AttemptMapper.java:96-147` and
      `A/usage/json/UsageReportJsonMapper.java:85-124` call it. Change
      `A/status/StatusLineFormatter.java:174-178` to `record.checksTime()`. Verify: the JSON
      pins of 2.1 for the status document and the usage report are green with no edit, and
      `grep -rn '"cannotVerify"' application/src/main` names `CheckWire.java` and the stop
      mapping of `AttemptMapper.java` alone.

## 3. Token sums, the outcome of a pickup and its summary (FR4 to FR6, D3, D4, D5)

- [ ] 3.1 (FR4, NFR-C1, D3) Make `UsageFold.sum` public and add `UsageFold.cached`. Read
      `D/engine/TokenUsage.java`: if it accepts a negative count, add the refusal that
      `A/serveobservability/LedgerTokenUsage.java:25-30` holds, with a feature. Decide the
      overflow rule once: write a feature in `DT/engine/UsageFoldSpec.groovy` for a sum beyond
      `Long.MAX_VALUE`, and make `sum` and `count` add exactly if `HistoryTokens.grandTotal`
      relies on it. Verify with `UsageFoldSpec` and the scoped PIT run.
- [ ] 3.2 (FR4, D3) Replace `LedgerTokenUsage` by `TokenUsage` at every caller design D3
      lists, delete the two conversions and `A/serveobservability/LedgerTokenUsage.java`, and
      make `HistoryTokens`, `DashboardTokensCardRenderer` and the usage report read
      `UsageFold.sum`, `count` and `cached`. Add the scenarios "The page's total equals the
      fold of its lines" and "The cache share is computed from the fold's figures" with their
      markers. In the same task edit the gate that exists,
      `BT/architecture/UsageFoldOwnerBoundarySpec.groovy`: delete the exemption of
      `HistoryTokens.java` from its three rules (`:50`, `:53`, `:60`) with the constants
      `AGGREGATOR` and `DAY_VIEW`, and delete `LedgerTokenUsage` from the pattern `USAGE_TYPE`
      (`:40`). The gate fails while an exempted file no longer holds a sum, so it is red
      between the two edits. Sweep: `grep -rn "LedgerTokenUsage" --include="*.java"
      --include="*.groovy" .` returns no line. Verify with the specs of `HistoryTokens`,
      `LedgerAggregator`, `LedgerJsonMapper`, `UsageFoldOwnerBoundarySpec`, the ledger pins and
      the dashboard pin of 2.1.
- [ ] 3.3 (FR5, D4) Move `TaskSummary.Outcome` to `A/status/PickupOutcome.java` and add
      `ofWord` and `of(RunEnding)`. Write red first in a new
      `AT/status/PickupOutcomeSpec.groovy`: every constant has a word that is not blank and
      that `ofWord` reads back, an unknown word is empty, every run ending has an answer, and
      a skipped ending, "nothing to do" and a stopped run are empty. Verify with that spec and
      the scoped PIT run.
- [ ] 3.4 (FR5, D4) Add `A/serveobservability/OutcomeTally.java` and hold one in
      `RunSummaryAccumulator` and in `LedgerAggregator.dayRow`. Make `TaskOutcomeLine` carry a
      `PickupOutcome`, `LedgerJsonMapper` write `outcome.word()` and `LedgerAggregator` read
      `PickupOutcome.ofWord`. Delete `TaskOutcomeLineAssembler.outcomeOf`,
      `LedgerJsonMapper.toOutcome`, `LedgerAggregator.parseOutcome` and
      `A/serveobservability/TaskOutcome.java`. Sweep: `grep -rn "new OutcomeCounts("
      application/src/main` names `OutcomeTally.java` and the reader of a `runSummary` line
      alone. Verify with the specs of the three classes and the stable scenario "An unknown
      outcome is skipped", which stays green with no edit.
- [ ] 3.5 (FR5, NFR-R2, D4, D15) Write the identity spec
      `AT/serveobservability/LedgerOutcomeRoundTripSpec.groovy`: for every `PickupOutcome`,
      one `taskOutcome` line written by `LedgerJsonMapper` is counted by `LedgerAggregator`
      under that outcome. Add the scenario "Every outcome that is written is counted" with its
      marker. Verify with that spec.
- [ ] 3.6 (FR6, D5) Add `A/status/PickupSummaries.java` with `summaryOf`, `ofTake` and
      `ofCrashedSlot`. Write red first in a new `AT/status/PickupSummariesSpec.groovy`: each
      decided ending gives the outcome and the park reason of the ending, an ending that is no
      pickup gives no summary, a null state gives the summary without state, `ofTake` and
      `summaryOf` give equal summaries for a take result and an engine outcome of one ending,
      and `ofCrashedSlot` gives the summary without state with the outcome aborted, no park
      reason and the given wall time. Move
      `SummaryAccumulatorListener` to `summaryOf`. Verify with that spec,
      `SummaryAccumulatorListenerSpec` and the pin of the summary line.
- [ ] 3.7 (FR6, G4, D5, D14) Move the five callers design D5 lists from
      `TaskSummaryAssembler.assemble` to `PickupSummaries.ofTake`, and the wiring at
      `A/app/SlotWiring.java:129` and through `LedgerWriters`, `ServeAssembly`,
      `ObservabilityAssembly` and `TaskOutcomeLedgerWriter`. Move the two builders of a crashed
      slot's summary, `A/app/serve/SlotOutcomeLog.java:181` and
      `A/serveobservability/TaskOutcomeLineAssembler.java:97`, to
      `PickupSummaries.ofCrashedSlot`. Make the ledger line take the park reason from the
      summary and delete `TaskOutcomeLineAssembler.parkReasonOf`. Before the deletion, move the
      two features of `AT/app/take/TaskSummaryAssemblerSpec.groovy` that carry the markers of
      the stable scenarios "A crashed pickup keeps the rounds it recorded" (`:130`) and "A
      quarantined task keeps its recorded figures" (`:151`) to `PickupSummariesSpec`, with
      their markers, rewritten over `ofTake`. Compare its other features with
      `PickupSummariesSpec` and move each case that is missing there. Then delete
      `A/app/take/TaskSummaryAssembler.java`, `TaskSummaryAssemblerSpec.groovy` and
      `AT/status/SummaryAssemblerPairEquivalenceSpec.groovy`, whose subject is gone, and remove
      the `Kept in sync with` marker of `SummaryAccumulatorListener`. Make the factories of
      `TaskSummary` package-private, after the last caller outside `A/status` is moved. Add
      the scenarios "A manual run and a take summarize one ending alike", "The summary and the
      ledger name one outcome alike" and "A skipped task writes no summary" with their
      markers. Sweep: `grep -rn "TaskSummaryAssembler" --include="*.java" --include="*.groovy"
      .` returns no line, and `grep -rn "TaskSummary\.\(of\|withoutState\)("
      application/src/main` names `A/status` alone, and `grep -rn "Scenario: observability/factory-logging
      / A crashed pickup keeps\|Scenario: observability/factory-logging / A quarantined task keeps"
      application/src/test` names `PickupSummariesSpec.groovy`. Verify with the specs of the
      seven callers, the pin of the summary line, the ledger pins of 2.1 and
      `AT/serveobservability` for the ledger line.

## 4. One word for each value (FR7 to FR10, D6, D7, D8)

- [ ] 4.1 (FR7, D6) Add `ParkReason.word()` with a feature that pins the three words and their
      distinctness. Make `BoardTextRenderer`, `BoardJsonMapper`,
      `DashboardAttentionCardRenderer` and `LedgerJsonMapper` read it, and delete
      `BoardLabels.parkReasonLabel` and `LedgerJsonMapper.toParkReason`. Correct the comment
      of `A/board/json/AwaitingHumanRowDto.java`. Add the scenarios "Every park reason has a
      word" and "A park is written by the word of its reason" with their markers. Verify: the
      board, ledger and dashboard pins of 2.1 are green with no edit.
- [ ] 4.2 (FR7, UX1, D6) After the owner's answer to Q1: make `A/status/AnchorLog.java:143-149`
      print `summary.parkReason().word()`. Edit the fixture of the summary line pin for the
      three parked forms and nothing else. Correct every spec that expects the upper-case word
      in the summary line: list them first by `grep -rn "(ESCALATION\|(CHECKPOINT\|(INFRA"
      --include="*.groovy" .`, put the list into the task report, and edit each hit that is a
      summary line. `AT/status/SummaryAccumulatorListenerSpec.groovy:124-125` is one. So are
      the specs that carry the markers of the two scenarios design D18 rewrites: "An
      infrastructure escalation in run exits 13" of `cli/manual-run` and "The summary of a run
      names the reason the tracker would show" of `tracker/tracker-take`. A hit that is a note
      of the in-memory tracker (`PARK: parked (INFRA): …`) or a comment of a spec stays.
      Remove the pending mark of 1.2. Add the scenarios
      "The summary and the board name one park alike" and "An infrastructure park is named in
      lower case" with their markers, and move the marker of "Exhausted attempts are named" to
      the new text. Verify with `AnchorLogSummarySpec`, `SummaryAccumulatorListenerSpec`,
      `ParkReasonWordAgreementSpec`, the specs of the two rewritten scenarios and the pin.
- [ ] 4.3 (FR8, UX2, D7) Add `ObjectRole.word()` with a feature in a new
      `SDT/ObjectRoleWordSpec.groovy` that pins the eight words. Make
      `SweepVerdictEmitter.java:53`, `:77`, `SandboxLifecycleDecision.java:167`,
      `SandboxLifecycleAging.java:59` and `BoxReading.java:51` read it, and delete
      `SweepVerdictEmitter.roleLabel`. Correct the specs that expect `main-box` in a verdict
      or a reason that the sweep produced (`SDT/SweepVerdictStampSpec`,
      `SandboxLifecycleTrackedDecisionSpec`, `SandboxLifecycleFailedActionSpec`,
      `SandboxLifecycleManualDecisionSpec`). A spec that builds a `SweepVerdict` or a ledger
      line by hand with `main-box` keeps its text, because it stands for a line of an older
      build. Add the scenarios "The round's box is main in the verdict", "Every role has one
      word" and "An object with an unknown role label is unrecognized in both" with their
      markers. Sweep: `grep -rn "roleLabel(" sandbox/docker/src/main` returns no line. Verify
      with the named specs and the scoped PIT run of `ObjectRole` and `SweepVerdictEmitter`.
- [ ] 4.4 (FR8, NFR-R2, D7, D15) Remove the pending mark of 1.3 and widen
      `RoleWordAgreementSpec` to every role the inventory can show. In
      `AT/dashboard/SweepActionAggregatorSpec.groovy` add a feature for a `sweepAction` line
      whose `role` is `main-box`: it is counted. Add the scenarios "The inventory and the
      sweep name a judge box alike", "A sweep action names the role by the word of the
      inventory" and "An older sweep action is still counted" with their markers. Verify with
      both specs.
- [ ] 4.5 (FR9, FR10, D8) Add `RecordedOutcome.word()` with a feature that pins the four
      words. Make `TaskListRow.Read` carry a `RecordedOutcome` and add `standing()` with the
      sealed `Standing`. Write red first in a new `AT/app/port/git/TaskListRowStandingSpec.groovy`,
      one feature for each row of the table of design D8 and one for the order of the tests.
      Delete `TaskBranchLister.outcomeLabel` and pass the outcome. In the same task make the two
      readers of the component in `A/app/TaskListRenderer.java` (`:93-96`, `:146`) read
      `outcome.word()`, so that the module compiles and prints what it printed. Verify with
      that spec, the lister's specs, the pin of the task list with no edit and the scoped PIT
      run.
- [ ] 4.6 (FR9, FR10, D8) Make `A/app/TaskListRenderer.java` print the standing in text, by a
      switch with no `default`, and add `inProgress` to its JSON row. The JSON row keeps its
      `outcome` from the row's recorded outcome for every row, a refused one included, and the
      row of `TaskListRow.Unread` carries `"inProgress": false` (design D8). Delete
      `outcomeCell`.
      Make `A/status/json/StatusReportJsonMapper.java:100-106` read the outcome words from
      `RecordedOutcome.word()`. Edit the JSON fixture of the list pin for the new field and
      nothing else. Remove the pending mark of 1.6. Add the six scenarios of "The task list
      says where a task stands in both renders" with their markers. Verify with
      `TaskListRendererSpec`, the status document pin and `StatusRenderAgreementSpec`.
- [ ] 4.7 (FR7, UX6, D6, D15) After task 4.2: list every main source of `application` that
      formats a `ParkReason` into text, by reading each file that
      `grep -rln "ParkReason" --include="*.java" application/src/main` names for a string
      concatenation, a format argument of a log line, `String.valueOf` and `name()`. Put the
      list into the task report. A hit that design D6 does not name stops the work for
      `/opsx:update`. Make `A/app/take/TakeResultDescription.java:33`,
      `A/app/take/RevocationReason.java:25`, `A/app/TakeDisposition.java:143` and
      `A/app/serve/SlotOutcomeLog.java:87` print `reason.word()`. Correct the specs that expect
      the constant (`AT/app/TakeBatchSummarySpec.groovy:36`,
      `AT/app/serve/DrainReportSpec.groovy:90`,
      `AT/app/take/RevocationCheckingAttemptPersistenceSpec.groovy:116`) and the fixture of the
      pin of `TakeResultDescription` for the parked form, and nothing else. Widen
      `ParkReasonWordAgreementSpec` to these four places: for every park reason, no output
      holds the name of the constant. Add the scenarios "The result line of a take names the
      park by its word" and "A revocation names the park by its word" with their markers.
      Verify with the named specs.

## 5. One read of the record for status and usage (FR11, FR12, D9, D10)

- [ ] 5.1 (FR11, UX3, D9) The application side first, so that every task compiles. Add
      `UsageHistoryResult.Refused(BranchShape)`. Move the printing half of
      `StatusCommand.printShape` into a class that `StatusCommand` and `UsageCommand` both
      hold. In the same task add the arm of `Refused` to the two switches with no `default`
      over the result: `A/app/UsageCommand.java:83-89` prints the shape report through that
      class and throws `BranchShapeRefusedException`, and
      `A/app/port/git/RecordedRoundsRead.java:57-67` maps `Refused` to "unavailable" with the
      shape's word. No adapter answers `Refused` yet. Write red first in `UsageCommandSpec` and
      in the spec of `RecordedRoundsRead`, over a port that answers `Refused`. Verify with
      those specs, `StatusCommandSpec`, `TrackerReportUsageUnavailableSpec` and the pins of
      2.1 for `status`.
- [ ] 5.2 (FR11, NFR-P1, NFR-R1, D9) After the owner's answers to Q3 and Q4: add
      `TipEnvelopeReader.readRegistered` and make `AG/UsageHistoryWalker.java` answer by the
      six steps of the rule of design D9. Make `TaskHistory` take the task id, the base commit
      and the recorded totals from the parsed record. Write red first in
      `AGT/UsageHistoryWalkerSpec.groovy` and `AGT/UsageHistoryWalkerEdgeCasesSpec.groovy`, one
      feature for each row of the table of design D9, and one that counts the git processes
      that read `task.json` of the registered commit. The feature
      `AGT/UsageHistoryWalkerSpec.groovy:178-188` (a branch with no register is told apart as
      unregistered) stays green with no edit. Remove the pending marks of 1.4. Add the seven
      scenarios of "Usage refuses a task record it cannot read as status does" and the five of
      "Usage keeps its answer for a record that is not at fault" with their markers. Verify
      with the usage specs of `adapters/git`, `UsageRecordReadSpec`, `UsageCommandSpec`,
      `StatusUsageReadOnlySpec` and the scoped PIT run.
- [ ] 5.3 (FR11, G5, M5, D9, D15) Write the identity spec
      `BT/app/UnreadableRecordOneCodeSpec.groovy`: over one real branch with a `state.json` of
      an unsupported version, `gnomish status`, `gnomish run --resume` and `gnomish usage`
      each exit 7 and print the same shape and diagnosis. Two specs of the siblings assert the
      old answer of `gnomish usage`, and this task changes both to the shape report and exit
      7: the feature that task 6.3 of `single-entry-task-run` wrote (`gnomish usage` still
      ends with exit 1 for a state file of an unsupported version), and the spec that carries
      the marker `// Scenario: lifecycle/run-ending / A refusal by version keeps its own line`,
      whose scenario task 0.2 rewrote. Find both by `grep -rn "A refusal by version keeps its
      own line\|unsupported version" --include="*.groovy" bootstrap application` and name them
      in the task report. Verify with that spec and the two changed specs.
- [ ] 5.4 (FR11, D9) Sweep for the throwers that can still reach a command:
      `grep -rn "UnsupportedStateFileVersionException\|MalformedStateFileException\|UnparsedStateFileException"
      --include="*.java" application/src/main adapters/git/src/main`. Report each hit with the
      command it can end. If no thrower of `UnsupportedStateFileVersionException` can reach a
      command, remove its row from the failure table and from `RunExceptionReporting`, with
      the table's spec. Verify: the report lists every hit, and the exit code specs of
      `unify-run-ending` are green.
- [ ] 5.5 (FR12, NFR-O2, NFR-S1, UX4, D10) Add the component `skipped` to
      `UsageHistoryResult.Found`, filled where `UsageHistoryWalker` logs
      `USAGE_HISTORY_COMMIT_UNREADABLE`, and where it logs `USAGE_HISTORY_LISTING_FAILED`
      (`AG/UsageHistoryWalker.java:136-148`) with one text that says the history could not be
      listed and names the exit code of git. Change every constructor call of `Found` in the
      same task. Pass the list through `RecordedUsage.of` into `Disagreeing` and print it in
      `UsageTotalsMismatchException`. Neither event code and neither level changes. Remove the
      pending marks of 1.5. Add the four scenarios of "A usage refusal over differing totals names the skipped commits" with
      their markers. Verify with `UsageHistoryUnreadableCommitSpec`, `UsageSkippedCommitSpec`,
      `UsageTotalsMismatchSpec`, `RecordedUsageSpec` and a feature that a control sequence in
      the reason is neutralized on the console.

## 6. Dead code (FR14, D12)

- [ ] 6.1 (FR14, M6, D12) Confirm that `executor-contract` is not published as an API of its
      own, by reading `openspec/specs/release/release-distribution/spec.md` and the publishing
      conventions of `build-logic`. If it is, stop for `/opsx:update`. Compare the cases of
      `VerdictThresholdSpec` with `DT/engine/VerdictDerivationSpec.groovy` and add each missing
      case there. Move the marker `// Scenario: executor/wire-contract / Verdict pass is
      derived, not declared` (`VerdictThresholdSpec.groovy:49`, its only carrier) to the
      feature of `VerdictDerivationSpec` that derives a pass against a threshold. If
      `add-signal-transitions` has changed the title of that scenario by then, the marker
      takes the title the stable spec holds. Delete `SarifLevel.passes` and
      `VerdictThresholdSpec`, change the two
      assertions of `ShellExecutorSpec.groovy:105`, `:126` to assert the levels of the
      results, and correct the comment of `EC/Answer.java:63`. Sweep: `grep -rn "\.passes("
      --include="*.java" --include="*.groovy" .` returns no line that names a `SarifLevel`,
      and `grep -rn "Verdict pass is derived, not declared" --include="*.groovy" .` names
      `VerdictDerivationSpec.groovy`. Verify with `VerdictDerivationSpec`, `ShellExecutorSpec`
      and the compile of `executor-contract`.

## 7. The owners are kept by the build (D15)

- [ ] 7.1 (FR2, FR3, FR4, M2, D15) Two gates, one rule each. First: add
      `BT/architecture/RoundFigureOwnerSpec.groovy`, in the form of the owner specs that exist
      there (for example `AttemptResultOwnerSpec`), for the times alone. It fails when a main
      source of `application` outside `A/usage/wire` and the JSON mappers reads
      `ParticipantUsage.wallTime()` or `CheckResult.duration()`. It names the type, so
      `A/status/LoggingEventListener.java:138`, which prints `ExecutorUsage.wallTime()` of one
      execution, is no finding and needs no exemption. Second: add the rule "two different
      kinds of one value added" to the gate that exists,
      `BT/architecture/UsageFoldOwnerBoundarySpec.groovy`, with `UsageFold.java` as its only
      allowed file. No second spec states a rule about token counts. The rule matches an
      arithmetic `+` or `addExact` between two calls of a kind, and does not match the string
      concatenations of `A/status/UsageText.java:83` and
      `A/app/UsageTotalsMismatchException.java:55-57`. Give each gate a detector feature over
      planted sources: the sum is found, and the concatenation is not. Verify with both
      specs, and with the grep of M2.
- [ ] 7.2 (FR5, FR7, FR8, FR9, FR13, M4, D15) Add `BT/architecture/ReportWordOwnerSpec.groovy`:
      no main source of `application` holds the three park reason words as literals, the four
      outcome words of a pickup outside `PickupOutcome`, or `"cannotVerify"` outside
      `CheckWire` and the stop mapping; no main source of `sandbox/docker` derives a word from
      the name of an `ObjectRole`. Give it a detector feature. Verify with that spec and the
      greps of M4.

## 8. Glossary and registry (D14, D16)

- [ ] 8.1 (D16) Edit `docs/glossary.md` with the entries of design D16: agent time, checks
      time, usage report and pickup outcome are added, and canonical task summary, park reason
      and round box are corrected. Verify: each entry has the form the head of the glossary
      asks for, and `grep -n "main-box" docs` returns the *Never* line of the round box alone.
- [ ] 8.2 (D14) Edit `docs/sync-pair-registry.md`: record the pair of the two summary
      assemblers among the dissolved pairs; correct the row of `LedgerJsonMapper` so that it
      names the category words, the type words and the usage fields and no longer the outcome
      words; correct the row of the state file against the status document and the usage
      report, whose application end is `CheckWire`; correct the row of the outcome tokens
      that `unify-run-ending` added, whose report end is `RecordedOutcome.word()`. Verify:
      each row is checked against the code it names, and `grep -rn "Kept in sync with"
      application/src/main` lists no marker whose other end is gone.

## 9. Guides and release notes (UX1 to UX5)

- [ ] 9.1 (UX3, UX4) Edit `docs/guides/operator-guide-inspect.md`: `gnomish usage` answers a
      record it cannot read with the shape report and exit code 7, it keeps exit code 0 for a
      branch with no register and for a register that is not an ancestor of the tip, where
      `gnomish status` exits 7, the refusal over differing totals names the skipped commits or
      a history that could not be listed, and the JSON of the task list carries `inProgress`.
      Verify: the guide's examples equal the fixtures of the pins.
- [ ] 9.2 (UX2) Edit `docs/guides/operator-guide-observability.md:125` and
      `docs/guides/operator-guide-sandbox.md` where they describe the `role` of a
      `sweepAction` line or of a verdict: the words are those of `gnomish boxes`. Verify:
      `grep -rn "main-box" docs/guides` returns no line.
- [ ] 9.3 (UX1) After task 4.2: edit `docs/guides/operator-guide-observability.md:325` and
      `:330` to the lower-case park reason. Verify: the example line equals the fixture of the
      summary line pin.
- [ ] 9.4 (UX5, UX6) Add every alteration "What Changes" of the proposal names to the release
      notes under `docs/releases/`, each with the old form, the new form and the script it
      affects, as UX5 lists them. Verify: the notes name `ESCALATION` in the summary line and
      in `parked (ESCALATION)`, `main-box`, exit code 1 of `gnomish usage` for a record that
      cannot be read, exit code 0 for the two calm shapes, `inProgress` and the block of
      skipped commits.

## 10. Final gate

- [ ] 10.1 (M1 to M7) Check every success metric of the proposal and write the result of each
      grep and each spec into this task. Verify: all seven hold.
- [ ] 10.2 Run `scripts/check-spec-contract.sh`, `openspec validate unify-reports --strict`
      and `scripts/check-merged-specs.sh unify-reports`, then the root `./gradlew check` once,
      with PIT scoped to the classes changed since the commit of task 0.1. Verify: all four are
      green, and every scenario of the eight deltas has its marker.

## Operator follow-up

None. No file under `.claude/` or `.gnomish/` needs an edit for this change (design D17).

## Workflow follow-up

- Answer Q1 of the proposal before task 4.2 starts, and Q3 and Q4 before task 5.2 starts.
- Schedule `own-ledger-and-snapshot-formats` (NG1 of the proposal) and its order with
  `model-daemon-conditions` (Q2). The advice recorded in NG1 is two changes, the formats
  first.
- After the archive of this change, the sibling changes that are still active and name a class
  this change deletes or moves (`TaskSummaryAssembler`, `LedgerTokenUsage`,
  `UsageMarkdownRenderer`, `serveobservability/TaskOutcome`) start with `/opsx:update`.
  `add-epic-decomposition` is one: its task 7.1 adds the outcome word `decomposed` to the
  pair of `LedgerJsonMapper` and `LedgerAggregator`, which this change replaces by
  `PickupOutcome`.
