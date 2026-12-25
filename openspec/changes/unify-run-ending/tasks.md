# Tasks: unify-run-ending

Traceability: FR, NFR, UX and M IDs from `proposal.md`; decisions D1 to D16 from `design.md`.
This change starts after `answer-git-questions-once`, `own-sandbox-box` and
`answer-tracker-calls-once` are archived. Task 5.1 reads the signature of
`TerminalWriteRetry.guarded` as that change left it, and task 8.1 reads
`Termination.ranToOwnExit()`. If either differs from the design, stop and correct the design
through `/opsx:update` first.
TDD per `.claude/rules/testing.md`: every task's spec is written red first, and every scenario of
the deltas gets its marker `// Scenario: <spec-id> / <title>` with the test that exercises it.
Per-task verification follows `.claude/rules/verification-scope.md`: the named specs, the
compile of the touched modules, Spotless, and `pitestVerifyAllKilled -PpitScope=<the task's
classes>`. The root `check` runs once, in group 10.
No task makes a request to a remote service. The tracker is the in-memory tracker, wrapped in
`DelegatingTracker` (test fixtures) where a call must fail. Git is a real repository in a
temporary directory. Time comes from the virtual clock.

Path prefixes: `D` = `domain/src/main/java/com/github/oinsio/gnomish/domain`,
`DT` = `domain/src/test/groovy/com/github/oinsio/gnomish/domain`,
`A` = `application/src/main/java/com/github/oinsio/gnomish/app`,
`AE` = `A/ending` (a new package),
`AT` = `application/src/test/groovy/com/github/oinsio/gnomish/app`,
`AS` = `application/src/main/java/com/github/oinsio/gnomish/status`,
`AST` = `application/src/test/groovy/com/github/oinsio/gnomish/status`,
`AG` = `adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git`,
`AGT` = `adapters/git/src/test/groovy/com/github/oinsio/gnomish/adapter/git`,
`AD` = `adapters/src/main/java/com/github/oinsio/gnomish/adapter`,
`ADT` = `adapters/src/test/groovy/com/github/oinsio/gnomish/adapter`,
`AA` = `adapters/agent/src/main/java/com/github/oinsio/gnomish/adapter/agent`,
`AAT` = `adapters/agent/src/test/groovy/com/github/oinsio/gnomish/adapter/agent`,
`SP` = `subprocess/src/main/java/com/github/oinsio/gnomish/subprocess`,
`SPT` = `subprocess/src/test/groovy/com/github/oinsio/gnomish/subprocess`,
`OE` = `operatorevent/src/main/java/com/github/oinsio/gnomish/operatorevent`,
`BT` = `bootstrap/src/test/groovy/com/github/oinsio/gnomish`,
`PA` = `gnomish-plugin-api/src/main/java/com/github/oinsio/gnomish/app/port/tracker`.

The compatibility gate of the plugin API (`japicmpApiGate`) is red on purpose from task 2.1
until task 9.5. No per-task verification before 9.5 runs it.

## 1. The consequences before the fix (M1)

Each spec of 1.1 to 1.5, 1.7 and 1.9 is written to assert the behaviour the proposal asks for, and
is shown to fail on the code as it is. It stays in the tree under Spock's
`@PendingFeature(reason = "unify-run-ending task <n>: ...")`, where `<n>` is the task that
turns it green, until that task removes the annotation (`.claude/rules/testing.md`, "A defect a
new test reveals is not exempted"). It is never put under `@Ignore`. Below, "remove the pending
mark" means removing that annotation. A consequence that its spec does not show ends that part
of the work: record the measurement in the task report and correct the proposal and the design
through `/opsx:update` before the group that would fix it.

- [ ] 1.1 (FR12, M1) Write red `AT/take/LostParkSpec.groovy`. One feature for each of the five
      places that park by themselves (`A/take/AbortHandler.java:157`,
      `A/take/TakeQuarantinePark.java:110`, `A/FreshClaimBaseFailures.java:66`,
      `A/ResumeLawBinding.java:190`, `A/TaskTierLaw.java:165`), each driven through its public
      entry with the in-memory tracker behind a `DelegatingTracker` whose `park` throws
      `TrackerUnavailableException`. Each asserts that the result is not `AwaitingHuman` while
      the tracker shows no park. Verify that all five fail today, and record the result type
      and the one log line of each.
- [ ] 1.2 (FR10, M1) In the same spec, a sixth feature for `A/TakeDecisionResume.java:136`: a
      returned task whose question has no answer, and a tracker whose `park` is unavailable.
      It asserts that the tracker's failure does not escape. Verify that it fails today, and
      record which arm of `ClaimedRunFailureDispatch` receives the failure and whether an
      abort is recorded.
- [ ] 1.3 (FR12, M1) In the same spec, a seventh feature for the guarded park: an escalated
      run through `A/TakeEscalationExit.java`, the tracker unavailable past the virtual bound.
      It asserts that the result is not `AwaitingHuman`. Verify that it fails today and that
      the branch keeps the outcome as tracker-write pending.
- [ ] 1.4 (FR15, M1) Write red `BT/e2e/AbortedStatusJsonSpec.groovy` on a real git repository:
      a task branch whose `task.json` holds an `aborted` outcome written by
      `TaskJsonMapper`, then `gnomish status --json` as a real command run. It asserts that no
      value contains `AttemptKey[`. Verify that it fails today, and record the printed
      `failedAt` and the text in `task.json`.
- [ ] 1.5 (FR5, FR6, M1) In `BT/e2e/ExitCodeMatrixSpec.groovy` add two red rows on real command
      runs. First: `gnomish serve` on a factory clone whose ref backend is `files` asserts exit
      8. Second: `gnomish run` with a pipeline whose stage cannot execute asserts exit 13.
      Verify that the first exits 1 and the second exits 10 today, and that
      `BT/e2e/ParkExitCodeSpec.groovy` shows 13 for the same escalation under `take`.
- [ ] 1.6 (FR3, M1) Write red `AST/ParkReasonAgreementSpec.groovy`: the same engine outcome
      (`Escalated` with `CannotExecute`, then with `CannotVerify`) is given to
      `AS/SummaryAccumulatorListener.java` and, as the take result of the same escalation, to
      `A/take/TaskSummaryAssembler.java`. It asserts equal park reasons. Verify that it fails
      today with `ESCALATION` against `INFRA`.
- [ ] 1.7 (FR16, M1) Write red `BT/e2e/FirstWriteFailureSpec.groovy` on a real git repository:
      `gnomish run` of a fresh task in a clone where the staging of the first commit fails
      (an `index.lock` left in the clone's git directory), with a free task id and a present
      base. It asserts exit 12. Verify that it exits 2 today, and record the printed message.
      In the same spec write two features that are green today and stay in the tree with no
      pending mark: a taken task id exits 2 in host mode and in container mode, and a missing
      base commit exits 2 in both. They pin what task 7.1 must keep at both ends of the pair.
- [ ] 1.8 (Q1, D10) Write `ADT/command/ShellExitFactsSpec.groovy`, a measurement that runs the
      real `sh -c` for three commands: one that is missing, one that is not executable, and a
      script that itself exits 127. It pins the exit code of each and prints what the shell
      wrote. Run it on macOS and, by its name, in the local Linux container the project uses
      for platform specs. Record both outputs with the OS and the shell in this task's report.
      Nothing is fixed by this task, and the design rests on no result of it.
- [ ] 1.9 (FR22, M1) Write red `BT/e2e/FailureLineNamesCommandSpec.groovy` on a real git
      repository, as real command runs. First: `gnomish status` on a clone whose reftable
      store has no `tables.list`, the case task 1.30 of `fix-torn-pair-read` measured. It
      asserts that stderr holds no `gnomish run failed`. Record the whole line and which form
      the classification gives it today. If the failure prints its own message and never the
      generic line, record that, and drive the generic line through a fault no classification
      names instead (the board on a tracker outage, as `BT/app/BoardCommandOutageSpec.groovy:99`
      does). Second, green today and kept with no pending mark: `gnomish run` with an
      unclassified fault prints `gnomish run failed: <message>`.

## 2. The park reason and the run ending in the core, and the exit codes (FR1, FR2, FR4, FR6, D1, D2, D3, D4)

- [ ] 2.1 (FR3, G7, M10, D4, D14) Move `ParkReason` from `PA/ParkReason.java` to
      `D/engine/ParkReason.java`: the same three constants in the same order, with a comment
      that says why a parked task waits for a human. Move `ParkReasonSpec` from
      `gnomish-plugin-api/src/test/groovy/.../app/port/tracker` to `DT/engine`. Change the
      import in every file that names the type. Design D14 counts 162 files and lists the 51
      main sources by module: before the edit, run `grep -rlw ParkReason --include="*.java"
      --include="*.groovy" . | grep -v /build/ | wc -l` and stop for `/opsx:update` if the
      count is not 162 and the difference is not explained by a change archived since
      2026-12-24. The four files of `PA` that stay (`Tracker.java`, `TrackerHealthTracker.java`,
      `TrackerTaskState.java`, `package-info.java`) gain the import. The six test files that
      import the whole package `app.port.tracker` gain one more import. Correct the import of
      the sample plugin
      (`gnomish-plugin-api/sample/src/main/java/com/github/oinsio/gnomish/sample/SampleTracker.java:15`).
      No constant, no signature and no behaviour changes in this task. Verify by the compile
      of every module, test sources included, and by the specs of `domain` and of
      `gnomish-plugin-api`. Sweep: `grep -rn "app\.port\.tracker\.ParkReason" --include="*.java"
      --include="*.groovy" --include="*.md" . | grep -v /build/ | grep -v openspec/` is empty
      but for the README of the plugin API, which task 9.5 corrects. Report the grep.
- [ ] 2.2 (FR4, D2) Add `AE/ExitCode.java` with the eighteen constants of design D2, declared
      in the order of their numbers, and `number()`. Write `AT/ending/ExitCodeSpec.groovy`: the
      numbers are 0 to 17, each once, and the declared order is the order of the numbers. It
      carries the marker of "One number, one meaning".
- [ ] 2.3 (FR8, D5) Add `AE/RunFailureClass.java` with the seven classes of design D5 and,
      for each, whether it charges the fuse. Write `AT/ending/RunFailureClassSpec.groovy` as a
      data table of the first table of D5.
- [ ] 2.4 (FR1, FR2, G7, D1) Add `D/engine/RunEnding.java`: the sealed interface, its sealed
      sub-interface `Decided` with seven members, the member `Stopped` with no component, and
      the four queries `humanNeeded()`, `takenAgain()`, `chargesFuse()` and `parkReason()`.
      Write `DT/engine/RunEndingSpec.groovy` as a data table of the first table of D1, one
      row for each member and each park reason. It carries the markers of "A parked run
      needs a human and is not retried", "An aborted run is retried and charges the fuse",
      "A stopped run charges nothing" and "A park owed needs no human yet". Add
      `ExitCode.of(RunEnding.Decided)` to `AE/ExitCode.java`, an exhaustive switch with no
      `default` arm, and to `AT/ending/ExitCodeSpec.groovy` the scenario "Every decided ending
      has one exit code", over every permitted member of `Decided` and every park reason,
      with no hand-listed subset. Verify that `domain` gains no dependency: `git diff
      domain/build.gradle` is empty.
- [ ] 2.5 (FR4, M3, D2) Change the three carriers to hold an `ExitCode`:
      `A/TakeExitCodeException.java` (`TakeExitCodeException(int exitCode)` today),
      `A/ServeExitCodeException.java` (`ServeExitCodeException(int exitCode)` today) and
      `A/AdmissionStoppedException.java` with every place that builds one. Replace
      `A/BoxesLeftException.java:19` and `A/ConfigurationViolationsException.java:27` by the
      constants. Make `A/TakeBatchExitCode.java:34-43` compare `ExitCode` values and return
      one. `number()` is called in three files: `A/RunExitCodeMapper.java`,
      `A/ConfigurationViolationsException.java:47` and `A/TakeBatchOutcome.java:109`. Verify
      with the existing `AT/RunExitCodeMapperSpec.groovy`, `AT/TakeExitCodeExceptionSpec.
      groovy` and the spec of the batch exit code, unchanged in what they assert.
- [ ] 2.6 (FR6, D3) In `A/ServeStartupGates.java:107` throw the carrier with
      `ExitCode.OPERATOR_PRECONDITION`. Lines `:79` and `:133` keep `INTERNAL_ERROR`. Remove
      the pending mark of the first row of 1.5. Add to `BT/app/ServeStartupFailureSpec.groovy`
      the scenarios "Serve refused at startup exits 8", "The three commands agree" and "A
      refused startup exits with the code of an unmet operator precondition".
- [ ] 2.7 (FR4, M3, D14) Extend `BT/architecture/ExitCodeMapperOwnerSpec.groovy`: no integer
      literal is an argument of a carrier's constructor, and `ExitCode.number()` is called in
      exactly the three files of 2.5, each listed in the spec with its reason from design D2
      and asserted reached. The scan asserts that it reached every main source file of
      `application` and `bootstrap`. Add to `BT/e2e/ExitCodeMatrixSpec.groovy` the scenario "A
      code outside the set is never returned": every row of the matrix ends with a member of
      `ExitCode`. Sweep: `grep -rnE "ExitCodeException\([0-9]" application
      bootstrap --include="*.java"` is empty. Report the grep and its hits.

## 3. The escalation answers its park reason (FR3, FR5, UX3, M9, D1, D3, D4)

Design D4 reverses design D8 part 2 of `model-task-run-aggregate`: the rule from the kind of
an escalation to its park reason moves into `domain`, and `TakeOutcomeMapper` is deleted.
Parts 1 and 3 of that decision stand, so no task of this group edits `D/engine/TaskRun.java`
or the stable requirement "A returned task continues by one rule". If a task seems to need
such an edit, stop and return to `/opsx:update`.

- [ ] 3.1 (FR1, FR3, D1, D4) Add the abstract method `ParkReason parkReason()` to
      `D/engine/EscalationReport.java`. Each of the six records answers with a constant, as
      the switch of `A/take/TakeOutcomeMapper.java:98-107` answers today: `AttemptsExhausted`,
      `DecisionNeeded` and `BudgetExhausted` give `ESCALATION`, and `CannotVerify`,
      `CannotExecute` and `PipelineMismatch` give `INFRA`. Write
      `DT/engine/EscalationParkReasonSpec.groovy` over the permitted subclasses of the sealed
      report, with no hand-listed subset. It carries the marker of "Each kind of escalation
      has one park reason". Before the method is used, the spec also asserts, for every
      kind, that the new answer equals `TakeOutcomeMapper.parkReason`. That assertion lives
      in `AT/take/TakeOutcomeMapperSpec.groovy` until task 3.2 deletes the file. Add the
      factory `RunEnding.of(TaskOutcome)` to `D/engine/RunEnding.java`, which returns a
      `Decided`, and to `DT/engine/RunEndingSpec.groovy` the scenario "Every engine outcome
      names its run ending", over every permitted outcome and every kind of escalation.
- [ ] 3.2 (M9, D4, D14) Move the four callers of the old owner to `report.parkReason()`:
      `A/TakeEscalationExit.java:112`, `A/TakeLoadedBranchRoutes.java:218`,
      `A/TakeDecisionResume.java:78` and `A/EscalationParkComment.java:104`. Delete
      `A/take/TakeOutcomeMapper.java` whole (`map`, `mapEscalated` and `parkReason`) and
      `AT/take/TakeOutcomeMapperSpec.groovy`. Correct the comments that point at the class:
      `A/TakeFinishReport.java:18-19`, `A/TakePauseExit.java:19-20`,
      `A/TakeEscalationExit.java:17-18`, `:25`, `A/TakeDecisionResume.java:21`,
      `A/TakeLoadedBranchRoutes.java:210`, `A/EscalationParkComment.java:99`,
      `A/take/TakeResult.java:15`, `:101`, `:120`, and the comments of
      `BT/app/TakeResumeRunnerWithoutDecisionSpec.groovy:33`,
      `BT/app/TakeEngineExecutionEscalationSpec.groovy:19`, `:91`,
      `AT/TakeEscalationExitSpec.groovy:29` and `AT/TakeFinishReportSpec.groovy:44`. Make
      `AT/EscalationAsksHumanCharacterisationSpec.groovy` (`:64`, `:109-115`) and
      `AT/TakeLoadedBranchRoutesSpec.groovy:220-246` ask the report. The scenario "The routing
      of a returned park reads the park reason from its one owner" keeps its marker where it
      is. Sweep: `grep -rn "TakeOutcomeMapper" --include="*.java" --include="*.groovy" .` is
      empty. Report the grep.
- [ ] 3.3 (D4, D14) The two specs that guarded the archived decision. Rewrite the list and
      the header comment of `BT/architecture/EscalationClassificationBoundarySpec.groovy`: the
      row of `TakeOutcomeMapper.java` goes, no row is added, and the comment says that the
      escalation answers its park reason itself and that `TaskRun.java` owns the return rule.
      The detector and its data table are not changed. The spec carries the marker of "Only
      the escalation tells its kinds apart for a park reason". Verify that it is red when a
      `case EscalationReport.CannotExecute` is added to
      `AS/SummaryAccumulatorListener.java`, and remove the probe. Delete
      `AT/take/ReturnRuleParkReasonSpec.groovy` and write `DT/engine/ReturnRuleParkReasonSpec.
      groovy` with the same six samples and the same three features. It asks
      `report.parkReason()` and `TaskRun.replyRequired`, and it keeps the marker of
      "pipeline/stage-engine / A kind that needs a reply parks as an escalation". Report for
      each of the two specs what it asserted before and what it asserts after.
- [ ] 3.4 (FR5, D3) Make `A/RunParkedException.java` carry a `RunEnding.Parked`, delete
      `checkpoint()`, and return `ExitCode.of` of the ending in `A/RunExitCodeMapper.java:108`.
      Do not edit `A/RunnerOutcomeLoop.java:127-130` or `EscalationResume`: a pipeline mismatch
      stays an internal error of `run`. Remove the pending mark of the second row of 1.5. Add
      to `BT/e2e/ExitCodeMatrixSpec.groovy` the scenarios "A question exits 10", "A gate exits
      11", "A broken environment exits 13", "An infrastructure escalation in run exits 13",
      "A pipeline mismatch stays an internal error of run" and "Run and take name the same
      ending for the same engine outcome". Two stable scenarios change their text and keep
      their titles: find the tests that carry the markers of "Escalation ends the process
      with its return path on stdout" and "Each terminal outcome has its exit code", and make
      each assert 10 for a park reason `ESCALATION` and 13 for `INFRA`.
- [ ] 3.5 (FR3, UX3, D4, D13) Type `AS/TaskSummary.java:28` as `ParkReason`. In
      `AS/SummaryAccumulatorListener.java:102-118` take the reason from
      `RunEnding.of(outcome).parkReason()`, and in `A/take/TaskSummaryAssembler.java:71-90`
      pass the reason of the result with no `name()`. The renderer of the summary line
      prints the name of the reason, so read the stable requirement "Canonical per-task
      summary line" and the specs that pin the line first, and verify that the line of
      `take` is byte-equal before and after. Leave `application/.../board/BoardLabels.java:69-75`
      and `application/.../serveobservability/json/LedgerJsonMapper.java:218-225` as they are
      (NG14). Correct the `Kept in sync with` sentences at both ends: the park reason is no
      longer written at the `run` end. Remove the pending mark of 1.6, which becomes the
      identity spec of this row of D14 and carries the marker of "The summary of a run names
      the reason the tracker would show".

## 4. One classification of a failure (FR7, FR8, FR9, NFR-O3, M2, D5)

- [ ] 4.1 (FR8, FR9, D5) Add `A/RunFailure.java`, sealed, with the seven members of design D5,
      and `A/RunFailureClassifier.java`: the carriers, the named types, the fallback, and the
      unwrapping of `BranchRecoveryFailedException` with its recovery cause. Write
      `AT/RunFailureClassifierSpec.groovy` as a data table with one row for each row of the
      second table of D5 and one for an unknown exception. Before the classifier is wired
      in, each row asserts three things against the code as it is: the code
      `RunExitCodeMapper.getExitCode` returns, the line `RunExceptionReporting.calmLine`
      gives, and the member the classifier returns. A row that differs from the column
      "today" of D5 stops the task: correct the table through `/opsx:update`. The spec
      carries the marker of "Every known failure has one class".
- [ ] 4.2 (FR9, D1, D5) Add `ending()` and `exitCode()` to `A/take/TakeResult.java`. Each of
      the nine records answers both. The six results with a decided ending return
      `ExitCode.of(ending())`. The three stopped results return their constant:
      `OperatorPreconditionUnmet` is `OPERATOR_PRECONDITION`, `ProviderHeld` is
      `PROVIDER_HELD` and `InfrastructureUnavailable` is `DEPENDENCY_UNREACHABLE`, as
      `A/take/TakeExitCodeMapper.java:60-62` maps them. Task 5.2 adds the tenth record. Move
      `A/TakeRefDispatch.java:81` and `A/TakeBatchOutcome.java:75` to `result.exitCode()`, and
      `A/TakeBatchOutcome.java:101-106` to the classifier. Delete
      `A/take/TakeExitCodeMapper.java` and move the cases of its spec into
      `AT/take/TakeResultEndingSpec.groovy`, a data table over every permitted record with
      its ending and its exit code. It carries the marker of "Every result of a take names
      its run ending". Sweep: `grep -rn "TakeExitCodeMapper\|new RunExitCodeMapper"
      application bootstrap --include="*.java"` finds the Spring component alone.
- [ ] 4.3 (FR9, NFR-O3, D5) In `A/RunExitCodeMapper.java:97-121` replace the switch by the
      classifier. In `A/RunExceptionReporting.java` delete the two lists (`:55-78`), make
      `calmLine` (`:164`) switch over the form of the line, and read the hold in `heldBy`
      (`:190-195`) from the member `ProviderHeld`. `ReportedFailureExceptionReporter` keeps
      reading `calmLine`. Verify with the existing specs of both classes, unchanged in what
      they assert, and add the scenarios "The operator's line is fixed at the
      classification", "A refusal by version keeps its own line" (beside
      `VersionOneBranchInspectionSpec`, on its committed branch) and "The inspection commands
      keep their codes" (a real `gnomish status` and `gnomish usage` on a clone whose origin
      cannot be reached).
- [ ] 4.4 (FR7, FR9, D5) In `A/ClaimedRunFailureDispatch.java:126-143` switch over the seven
      members of `RunFailure`, and hand each arm the typed failure of its member. Hand
      `A/take/TakeCrashAbort.java` the run failure and delete `categoryOf` (`:101-108`). Move
      `A/FirstBoxStep.java:44` to the classifier. Verify with the existing specs of the
      dispatch, unchanged in what they assert, and add the scenarios "The claimed run and the
      command agree on the class", "A refused request under a claim releases the claim", "A
      pipeline that does not load under a claim is an abort", "An unexpected failure of run
      exits 1", "An unexpected failure under a claim is an abort", "A foreign range refuses a
      resume" and "A foreign range parks a claimed task".
- [ ] 4.5 (M2, D14) Widen `BT/architecture/OperatorPreconditionOwnerSpec.groovy`: a failure
      type of the second table of D5 appears in a `case` or an `instanceof` in
      `RunFailureClassifier` and `OperatorPreconditionRefusals` alone, over the main sources
      of `application` and `bootstrap`. The scan asserts that it reached every file. The one
      exemption is `A/RunExceptionReporting.java`, for the stop record of
      `RunParkedException` and `DecisionRequiredException` (`:121-125`): list it with that
      reason and assert it reached. A `catch` clause is not scanned. The callers in `serve`
      that ask for the precondition kind are not exemptions: they name no type. Report the
      scan's hits before and after. If another site survives, stop and return to
      `/opsx:update`: do not add an exemption.
- [ ] 4.6 (FR22, UX8, D16) Add `word()` to `A/Subcommand.java`, which returns the token of
      the member (`:65-76`). Change the entry of the reporter from `void run(ThrowingAction
      action, Logger log)` (`A/RunExceptionReporting.java:115`) to `void run(Subcommand
      command, ThrowingAction action, Logger log)`. Add `Subcommand.reportedAs(args)`, which
      answers as `parse` does and answers `RUN` where `parse` throws, and pass it at the one
      caller, `bootstrap/src/main/java/com/github/oinsio/gnomish/app/ManualRunRunner.java:115`.
      The usage error of an unknown command word is still thrown inside the reported action
      and still prints its own line: add a feature that pins it. The generic line
      becomes `gnomish <word> failed: <message>` and the WARN `gnomish <word> terminated with
      an unhandled exception` (`:139-143`). `RUN_UNHANDLED_EXCEPTION` keeps its name and its
      number. Remove the pending mark of 1.9. Correct the specs that pin the old words for a
      command other than `run`: `BT/app/BoardCommandOutageSpec.groovy:68`, `:99` asserts
      `gnomish board failed`. `BT/app/ManualRunRunnerSpec.groovy:262-289` and
      `AT/RunExceptionReportingSpec.groovy:326`, `:350` keep `gnomish run failed` for `run`. Add
      the scenarios "An unclassified fault of an inspection command names that command" and
      "An unclassified fault of run keeps its line". The two stable scenarios "A completed
      take is not an unhandled failure" and "An unclassified fault keeps its trace" change
      their text and keep their titles: find the tests that carry their markers and make them
      assert the word of the command. Sweep: `grep -rn "gnomish run failed\|gnomish run
      terminated" --include="*.java" application bootstrap` is empty. Report the grep.

## 5. One guarded park (FR10, FR11, FR12, FR21, NFR-R1, NFR-R2, NFR-O1, D6, D12)

- [ ] 5.1 (FR11, NFR-P1, D6) Add `A/take/ParkPlace.java` and `A/take/ParkResult.java`
      (`Written`, `ClaimLost`, `Owed` with its cause), and the factory
      `ParkTransition.unrecorded()`. Use the factory at `A/TakeEscalationExit.java:82` and
      `A/TakePauseExit.java:87`. Change `GuardedPark.attempt` to take a `ParkPlace` in place of
      the `String kind` and to return `ParkResult`, built from the four results of
      `TerminalWriteRetry.guarded` and from the landing probe: a park the probe finds in the
      tracker already (`A/take/GuardedPark.java:129-141`) is `Written(report)` with no write.
      The three log lines gain the field `place`. Verify with `AT/take/GuardedParkSpec.groovy`
      and `AT/take/GuardedParkLogSpec.groovy`, one feature for each of the five rows of the
      table of D6. Add the scenario "Each attempt of a park reads the claim once", with a
      counting tracker and the virtual clock.
- [ ] 5.2 (FR11, FR12, D6) Add `TakeResult.ParkOwed`, with its `ending()` and its
      `exitCode()` and its row in `AT/take/TakeResultEndingSpec.groovy`, and make the state of
      `TakeResult.Revoked` nullable. Add `ParkResult.result(finalState, reason)`. Extend every
      exhaustive switch over `TakeResult` that the compiler names:
      `A/take/TaskSummaryAssembler.java`, `A/take/TakeResultDescription.java`,
      `A/serve/SlotOutcomeLog.java`, and the line of `A/TakeRefDispatch.java` for a park owed
      (UX2). Two places test a result with `instanceof`, so the compiler does not name them.
      `application/.../serveobservability/TaskOutcomeLineAssembler.java:144` (`parkReasonOf`)
      reads the park reason from `AwaitingHuman` alone: make it answer the reason of a
      `ParkOwed` too, and nothing for a `Revoked` with no state, so the ledger line of a park
      owed names its reason. `A/serve/TakeSlotRunner.java:184` tests for
      `OperatorPreconditionUnmet` alone: read it, confirm that a `ParkOwed` and a `Revoked`
      with no state open no daemon condition, and say so in the task report. Sweep: `grep -rn
      "instanceof TakeResult\." application/src/main bootstrap/src/main --include="*.java"`,
      each hit reported with what it does for the two results. Verify with the specs of each,
      and add the scenarios "The operator's line of a park owed", "A park owed exits 16" and
      "A park skipped on a lost claim exits 14".
- [ ] 5.3 (FR12, D6) Move `A/TakeEscalationExit.java:118-126` and `A/TakePauseExit.java:129-137`
      to `ParkResult.result`. Remove the pending mark of 1.3. Add the scenarios "A lost park
      is not reported as awaiting a human", "A refused park is a park owed", "A written park
      is awaiting a human" and "An owed park with an outcome on the branch is delivered by
      the reconcile". The stable scenario "Give-up past the bound names the unreconciled
      state" changes its text and keeps its title: find the test that carries its marker and
      make it assert a park owed for a park and the delivered result for a finish.
- [ ] 5.4 (FR10, NFR-P2, NFR-S1, D6) Move `A/take/AbortHandler.java` (delete `parkBestEffort`,
      `:157-167`) and `A/take/TakeQuarantinePark.java` (`:110-120`) to `GuardedPark.attempt`
      with `ParkTransition.unrecorded()` and the places `ABORT_FUSE` and `QUARANTINE`. Both
      need the take order and the retry: state in the task report the signature of each entry
      before and after, and where the retry comes from (`SlotWiring.terminalWriteRetry()`).
      `AbortHandler.recordAbortBestEffort` is not changed: the abort record stays one try.
      Remove the pending marks of the two features of 1.1. Add the scenarios "A fuse park
      waits out a tracker outage", "A park at the fuse is retried and the abort record is
      not" and "A guarded fuse park keeps the comment budget" (the capped cause of
      "Oversized cause is capped before the tracker write", read from the park the in-memory
      tracker received).
- [ ] 5.5 (FR10, D6) Move `A/FreshClaimBaseFailures.java` (`:66-77`, results at `:51`, `:64`),
      `A/ResumeLawBinding.java` (`:190-201`) and `A/TaskTierLaw.java` (`:165-176`, results at
      `:132`, `:162`) the same way, with the places `FRESH_BASE`, `RESUME_BASE` and
      `BASE_LAW`. State the signatures before and after in the task report. Remove the
      pending marks of the three features of 1.1. Add the scenarios "A base park is skipped
      on a lost claim" and "An owed park with nothing on the branch is parked by the next
      pickup".
- [ ] 5.6 (FR10, NFR-R4, D6) Move `A/TakeDecisionResume.java:136` the same way, with the place
      `RESTATED_QUESTION`. The record gains a second component:
      `TakeDecisionResume(ResumeMechanics<B> mechanics, TerminalWriteRetry retry)`, supplied
      where `A/TakeLoadedBranchRoutes.java:48` already holds the retry. The private
      `reparkRestatingQuestion` takes the order in place of the tracker and the ref. The
      signatures the register entry "model-task-run-aggregate O2" lists (`resume`,
      `resumeReturned`, `ackAndResume`, the routes, `ResumeMechanics`) gain no parameter:
      verify it with `git diff` and say so in the task report. If one of them needs a
      parameter after all, the entry's pickup is met: stop and return to `/opsx:update`.
      Remove the pending mark of 1.2. Add the scenarios "A restated question is guarded" and
      "An interrupted wait ends the park".
- [ ] 5.7 (M4, M5, D14) Add `BT/architecture/ParkOwnerSpec.groovy`: `Tracker.park` is called in
      `A/take/GuardedPark.java` and in the classes that implement `Tracker` alone, and
      `new TakeResult.AwaitingHuman` appears in `A/take/ParkResult.java` alone, over the main
      sources of `application` and `bootstrap`. The scan asserts that it reached every file.
      Sweep: `grep -rn "\.park(" application/src/main --include="*.java"` and `grep -rn "new
      TakeResult.AwaitingHuman" application/src/main --include="*.java"`. Report both with
      each hit and what it is.
- [ ] 5.8 (NG4, D13) Add the outcome word of a park owed to `AS/TaskSummary.java`'s `Outcome`,
      to `application/.../serveobservability/TaskOutcome.java`, to `LedgerJsonMapper` and to
      `application/.../dashboard/LedgerAggregator.java`, so that the writer and the reader
      change together. Check the row of the pair in `docs/sync-pair-registry.md` against the
      code and correct it. Verify with the ledger's mapper spec and the aggregator's spec.
- [ ] 5.9 (FR21, NFR-O1, D12) Delete the five constants `ABORT_PARK_FAILED`,
      `QUARANTINE_PARK_FAILED`, `BASE_LAW_PARK_FAILED`, `RESUME_BASE_PARK_FAILED` and
      `FRESH_CLAIM_BASE_PARK_FAILED` from `OE/OperatorEvent.java`, each with the comment the
      catalogue's rule asks for (the code, this change, this task, "retired, not refilled").
      Add the scenario "A park owed after a tripped fuse and after a quarantine share a
      code". Verify that the static catalogue gate is green.
- [ ] 5.10 (FR21, D12) Make `A/ClaimOutageRelease.java` log a failed release itself, under
      the new `CLAIM_RELEASE_FAILED` (the next free number), with a word for why the claim
      was being released. Delete the callback parameter of its three entries and the five
      constants of design D12, with their comments. Its callers:
      `A/FreshClaimBaseFailures.java`, `A/ResumeLawBinding.java`,
      `A/TaskBranchLookupOutage.java`, `A/ClaimedRunFailureDispatch.java` (two calls). Add
      the scenarios "A failed release has one code" and "A retired code is never written".
      Correct the rows of the ten retired codes in the event tables of the guides: `grep -rnE
      "GF(081|094|133|136|138|141|143|159|170|205)" docs`. The row of `[GF205]` is at
      `docs/guides/operator-guide.md:1051`. Each row is replaced by the row of the code that
      took its place. Report the grep before and after.

## 6. The place of an abort (FR13, FR14, FR15, NFR-R3, D7)

- [ ] 6.1 (FR14, D7) Run `git tag -l v0.2.0` and read `docs/releases/`. If the tag exists,
      version 2 of the task branch format is released and design D7 no longer holds: stop the
      group and return to `/opsx:update` for the bump to version 3. If it does not, record
      the output of the command in the task report and go on.
- [ ] 6.2 (FR13, FR14, NFR-R3, D7) Change `RecordedOutcome.Aborted`
      (`D/engine/RecordedOutcome.java:69`) to `Aborted(AttemptKey failedAt, UntrustedText
      cause)` and `RecordedOutcome.of` (`:42`) to pass the key. Change
      `AG/state/TaskOutcomeDto.java:62` to a nested record with `stage` and `attempt`, which
      refuses a text with a `MalformedStateFileException` that names the file and the field.
      Change both arms of `AG/state/TaskJsonMapper.java:172-199`.
      `StateFileVersionGate.VERSION` stays 2. In `AGT/state/TaskJsonMapperSpec.groovy` replace
      the assertion that pins the printed record (`:261`) and add the scenarios "The place of
      an abort round-trips", "The file holds two fields" and "A place that is not an object
      is refused". Regenerate the committed fixtures of version 2 that hold an aborted
      outcome, and report which they were.
- [ ] 6.3 (FR15, UX4, D7) Add `AttemptKey.label()`. In `AG/BranchStateReader.java:168-172` pass
      the key that was read. In `AS/json/StatusReportJsonMapper.java:104-108` write the label
      and the two new fields, and add them to `OutcomeDto.Aborted`. Remove the pending mark
      of 1.4, which becomes the identity spec of this row of D14. Add the scenarios "An
      aborted task prints its place once", "No key is nested in a key" and "The live report
      and the branch report agree on the place".
- [ ] 6.4 (FR15, D7) Check whether `status-report-v1.reference.json` and
      `status-report-v1.escalations.reference.jsonl` carry an aborted outcome. If one does,
      regenerate it and confirm that the diff is the three fields alone. The document keeps
      `"version": 1`. Report what was found.
- [ ] 6.5 (D13) Declare the pair of the outcome tokens: `Kept in sync with` markers in
      `AG/state/TaskJsonMapper.java` and `AS/json/StatusReportJsonMapper.java` (the four
      `type` words and the fields of each arm), and a row in the second table of
      `docs/sync-pair-registry.md` that names the barrier (`application` has no compile edge
      to `adapters/git`). Check the row's text against the code as built.
- [ ] 6.6 (FR14, UX5, D7) Commit as a fixture a task branch of version 2 whose `task.json`
      holds the old text in `outcome.failedAt`, written as the build before this change
      wrote it. Add to the section "The task branch format is version 2" of
      `docs/releases/v0.2.0.md` one paragraph: the place of an abort is two fields, a branch
      that a build of the development branch wrote with an aborted outcome is refused as
      `Corrupt` with the file and the field named, and it is restarted by the steps the
      section already gives. Write `BT/app/OldAbortPlaceBranchSpec.groovy` beside
      `VersionOneBranchMigrationSpec`, on the fixture: a pickup parks the task once and runs
      no round ("A branch with the old text parks once"), and the steps as written restart
      it ("The restart steps move a branch with the old text").

## 7. The first write of a task (FR16, UX6, D8, D13)

- [ ] 7.1 (FR16, D8, D13) Add `A/port/TaskCreation.java` (`Created`, `TaskIdTaken`,
      `BaseUnavailable`) and change `TaskRepository.createTask` (`A/port/TaskRepository.
      java:71`, `void` today) to return it. Change both ends of the declared pair in this one
      task. `AG/GitTaskRepository.java:124-137` returns `TaskIdTaken` and `BaseUnavailable`
      where it throws for `AlreadyExists` and `BaseCommitMissing`.
      `AG/GitObjectsTaskRepository.java:145-160` returns the same two where it throws for a
      present ref and for a base that does not resolve. The two decorators
      (`AG/PushBestEffortTaskLifecycleStore.java:70`, `AG/PushBestEffortTaskRepository.java:75`)
      pass the result on, and every fake of the port in test sources returns one. Read the
      `Kept in sync with` sentences of both repositories (`:55`, `:63`) and correct them if
      they no longer describe the code. Verify with the specs of both repositories on a real
      git repository: one feature for each of the three results, in each implementation.
- [ ] 7.2 (FR16, UX6, D8) Add `A/FirstWriteFailedException.java`. In
      `A/GitFreshTaskSupport.java:68-88` turn the two refusals into a `UsageException`, each
      with its own sentence, and make the catch throw `FirstWriteFailedException` with the
      cause. Add its row to the classifier (`PERSISTENCE`, 12, own message). Remove the
      pending mark of 1.7, and keep its two green features green. Add the scenarios "A taken
      task id is a refused request" and "A missing base commit is a refused request", each
      in host mode and in container mode, "A failed first commit is a persistence failure",
      "A first write that failed exits 12" and, with the in-memory tracker, "A failed first
      commit under a claim is an abort" and "A taken task id under a claim releases the
      claim" (container mode). Sweep: `grep -rn "catch (GitTaskRepositoryException"
      application/src/main` finds `A/DeliveredCleanup.java` and `A/GitFreshTaskSupport.java`
      alone.

## 8. How a launched program ended (FR17, FR18, FR19, FR20, D9, D10, D11)

- [ ] 8.1 (FR17, FR18, D9) Add `SP/ProgramEnding.java` with its four members, `ranToOwnExit()`
      and the two factories. `of` asks `HostLauncher.couldNotExec` and
      `Termination.ranToOwnExit()`. Write `SPT/ProgramEndingSpec.groovy`. It carries the
      markers of "A program that exits carries its code", "A killed program carries no code",
      "The launcher's line makes a refusal" and "The code alone is the program's exit".
      Verify that the module still has no dependency ("The supervision module is
      dependency-free").
- [ ] 8.2 (FR17, D9) Change `AD/command/CommandRunOutcome.java` to the record
      `CommandRunOutcome(ProgramEnding ending, String outputTail, Duration elapsed)` and
      build it once in `AD/command/CommandRun.java:74-99`. Add the scenario "A program the
      environment refused was not started". Verify with the specs of the command core.
- [ ] 8.3 (FR19, D10) Add `AD/command/ShellExitConvention.java`. Delete
      `CommandProcessRunner.CommandOutcome` (`AD/check/CommandProcessRunner.java:160`) with its
      `-1` and its `null`, and make `AD/check/ShellOutcome.java:41-68` and
      `AD/check/ShellCommandCheckRunner.java:178` read the `CommandRunOutcome` and ask the
      convention. The two WARN lines of `CommandProcessRunner` stay. Verify with the specs of
      the shell check: the verdict of every case is what it was.
- [ ] 8.4 (FR19, D10) Make `AA/command/CommandRoundReport.java:71-127` switch over the program
      ending and ask the convention. Delete `NOT_EXECUTABLE` and `NOT_FOUND`. Add, in one
      spec that drives both readers, the scenarios "The check and the stage word a missing
      command alike", "The check and the stage word a non-executable command alike" and "A
      launcher's refusal is not the shell's".
- [ ] 8.5 (M7, D14) Add `BT/architecture/ProgramExitCodeOwnerSpec.groovy`: the literals 126 and
      127 appear in `SP/HostLauncher.java` and `AD/command/ShellExitConvention.java` alone,
      over the main sources of `subprocess`, `adapters` and `adapters/agent`. The scan asserts
      that it reached every file. Report the hits before and after.
- [ ] 8.6 (FR20, D11) Replace `getClass().getSimpleName()` in `D/engine/RunState.java:46-48`
      and `D/branch/BranchShape.java:168-170` by exhaustive switches over literals equal to
      today's names. Write `DT/branch/ShapeWordsSpec.groovy` with the scenarios "Every shape
      and run state has a word" and "The words of the list are pinned".

## 9. The documents (UX1, UX5, NFR-O2)

- [ ] 9.1 (D1 to D10) Add to `docs/glossary.md` the entries run ending, run failure class,
      park owed, program ending and shell exit convention, each with its type, its context
      and what it is not. The entry "run ending" names its two groups, a decided ending and
      a stopped run, and says that the ending is a type of the core and that its exit code
      is the application's. The entry "run failure class" says that it is not the executor's
      failure class (`docs/glossary.md:1043`), and that entry is not edited. Correct the
      entry "Park" (`:110`, it says that `run` exits 10 or 11) and the entry "Escalation"
      (`:116-118`, "in `run`, via exit code 10"). Correct the entry "Park reason" (`:817-822`):
      it is why a parked task waits for a human, in `run` and under the tracker alike, the
      escalation answers it, and its type is `ParkReason` of `domain.engine`. Verify that
      every term the artifacts of this change introduce has an entry.
- [ ] 9.2 (UX1) Make the table "Exit Codes" of `docs/guides/operator-guide.md` (`:1384-1409`,
      the table of `take`) the one full table, with the columns code, ending, who acts, and
      whether the factory retries. Correct the line under it, "Codes shared with `gnomish
      run` (0/1/2/3/8/10/11/12/17)": 13 is shared now. Make the tables of
      `docs/guides/operator-guide-run.md` (`:154`, `:173`) and
      `docs/guides/operator-guide-serve.md` (`:63`) agree with it and link to it. Correct the
      prose that names the old codes: `docs/guides/operator-guide.md:56` ("`serve` … (exit
      1)"), `docs/guides/operator-guide-serve.md:74` and `:95` (exit 1 of a refused startup,
      and the advice to run `doctor` for an exit 1 or 2). Check each row against `ExitCode`
      and `RunEnding` as built. Sweep: `grep -rnE "exit(s| code)? (1|10)\b" docs/guides`, each
      hit read and reported as correct or corrected.
- [ ] 9.3 (UX5, NFR-O2) Complete `docs/releases/v0.2.0.md` beside the paragraph of task 6.6:
      `run` may exit 13, `serve` exits 8 on an unmet precondition, a park the tracker did not
      take exits 16 and a park skipped on a lost claim exits 14, a failed first write exits
      12, the ten retired event codes each with its replacement, and the line of an
      unclassified failure, which names its command. One sentence points at the README of
      the plugin API for the move of `ParkReason`.
- [ ] 9.4 (D13) Check every row of `docs/sync-pair-registry.md` that names a class this change
      edited against the code as built, and correct the text. Report the rows read.
- [ ] 9.5 (UX7, D4) The plugin API, after the last change of its published surface (tasks
      2.1, 2.4, 3.1, 5.9, 5.10, 6.2 and 6.3). Run `./gradlew :gnomish-plugin-api:japicmpApiGate`
      and record what it reports. The version follows the one-version rule of the series
      (design D16 of `model-task-coordination`). Read the newest row of the table
      "Versioning" of `gnomish-plugin-api/README.md`. If it names a change of this series,
      raise nothing: add the breaks of this change to that row, with the name
      `unify-run-ending`, and to the comment of the build script (`:28-39`). If it names no
      change of this series, raise the version in `gnomish-plugin-api/build.gradle` by one
      minor step, write the row of this version, which names `unify-run-ending`, and name the
      breaks in that comment. The breaks are: `ParkReason` left the package
      `app.port.tracker` for `domain.engine`, `OperatorEvent` lost ten constants, and what
      else the gate reported. The row carries the old and the new package of `ParkReason` and
      the ten codes. Report which of the two arms the task took. Correct the surface table of that file (`:36` lists `ParkReason` in the
      family of the tracker port): the type is a type of `:domain` that the port names.
      Correct `docs/guides/adapter-author-guide.md` where it says or implies the package of
      `ParkReason` (`:143`, `:177`, `:208`, `:476`): read each and report it as correct or
      corrected. Run `./gradlew :gnomish-plugin-api:updateApiCompatibilityBaseline`, then
      `:gnomish-plugin-api:japicmpApiGate` and `:gnomish-plugin-api:check`, both green, and
      the build of the sample plugin. Verify that the regenerated `compat-baseline/` holds
      `domain.engine.ParkReason`, `domain.engine.RunEnding` and
      `EscalationReport.parkReason`. If the first run of the gate reports a break that
      design D4 does not list, add it to the README row and say so in the task report.

## 10. The final gate

- [ ] 10.1 (M1 to M10) Run the root `./gradlew check` and `scripts/check-spec-contract.sh`
      once. Verify that both are green on macOS and in CI on Linux, that `grep -rn
      "unify-run-ending task" --include="*.groovy" .` finds no `@PendingFeature` left from
      group 1, and that the report lists M2 to M10 with the grep and the count of each.

## Operator follow-up

- Nothing is asked of the owner before the work starts. Q1 to Q6 of the proposal are
  decided.
- The tag `v0.2.0` waits for this work, as the owner stated. Task 6.1 checks it.
- Two other changes name the owner that this change deletes. `single-entry-task-run`
  (`design.md`, D1, D4 and D5 of this change as it cites them, and the sentence "it asks the
  park reason, whose owner is in `application`") and `add-signal-transitions` (`design.md`
  D11 and its tasks, `TakeOutcomeMapper.parkReason`) start with `/opsx:update` after this
  change is archived: the park reason is `EscalationReport.parkReason()` in `domain`.
- The plugin API takes a breaking version in task 9.5. An adapter outside this repository
  changes the import of `ParkReason`.
- No file under `.claude/` or `.gnomish/` needs an edit for this change.
