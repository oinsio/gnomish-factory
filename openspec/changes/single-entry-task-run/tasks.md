# Tasks: single-entry-task-run

Traceability: FR, NFR, UX and M IDs from `proposal.md`; decisions D1 to D16 from `design.md`.
This change starts after `fix-torn-pair-read`, `answer-git-questions-once`, `own-sandbox-box`,
`answer-tracker-calls-once` and `unify-run-ending` are archived. Every task that changes a
signature quotes the signature the design expects. If the code differs, stop and correct the
design through `/opsx:update` first.
No question waits for the owner. The owner decided that a manual resume continues an aborted
run (design D6), that a branch which is no readable run exits 7, and that a record which
cannot be read has one exit code, 7 (design D5). The owner confirmed design D1 on 2026-12-24.
This change goes before `add-signal-transitions`, which starts with `/opsx:update` after this
change is archived. If the working copy already holds code of `add-signal-transitions` when
group 2 starts, stop and report it: the order was broken.
The compatibility gate of the plugin API (`japicmpApiGate`) is red from task 2.2 to task 9.3 on
purpose (design D11). No per-task verification of groups 2 to 8 runs it.
TDD per `.claude/rules/testing.md`: every task's spec is written red first, and every scenario of
the deltas gets its marker `// Scenario: <spec-id> / <title>` with the test that exercises it.
Per-task verification follows `.claude/rules/verification-scope.md`: the named specs, the
compile of the touched modules, Spotless, and `pitestVerifyAllKilled -PpitScope=<the task's
classes>`. The root `check` runs once, in group 9.
No task makes a request to a remote service and none needs a container runtime. Git is a real
repository in a temporary directory with a bare origin beside it. A box run uses the scripted
fixture of `ContainerResumeSpecBase`. The tracker is the in-memory tracker.

Path prefixes: `D` = `domain/src/main/java/com/github/oinsio/gnomish/domain`,
`DT` = `domain/src/test/groovy/com/github/oinsio/gnomish/domain`,
`A` = `application/src/main/java/com/github/oinsio/gnomish/app`,
`AT` = `application/src/test/groovy/com/github/oinsio/gnomish/app`,
`AS` = `application/src/main/java/com/github/oinsio/gnomish/status`,
`AG` = `adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git`,
`AGT` = `adapters/git/src/test/groovy/com/github/oinsio/gnomish/adapter/git`,
`AD` = `adapters/src/main/java/com/github/oinsio/gnomish/adapter`,
`B` = `bootstrap/src/main/java/com/github/oinsio/gnomish/app`,
`BT` = `bootstrap/src/test/groovy/com/github/oinsio/gnomish`,
`TF` = `test-fixtures/src/main/groovy/com/github/oinsio/gnomish`.

## 1. The consequences before the fix (M6)

Each spec of this group asserts the behaviour the proposal asks for and is run on the code as it
is. A feature that fails stays in the tree under Spock's
`@PendingFeature(reason = "single-entry-task-run task <n>: ...")`, where `<n>` is the task that
turns it green. It is never put under `@Ignore`. A feature that passes today is a
characterisation and carries no mark. A consequence that its spec does not show ends that part
of the work: record the measurement in the task report and correct the proposal and the design
through `/opsx:update` before the group that would fix it.

- [ ] 1.1 (FR7, FR8, FR9) Add the fixture `TF/adapter/git/UnwrittenShapes.groovy`. It builds, on
      a real repository with a bare origin, the three branches no current build writes, each
      from a task that `createTask` created, by one commit on the branch with its register
      moved through the ref transaction: `recordWithoutProgress` (the `state.json` removed, no
      outcome), `outcomeWithoutProgress` (the `state.json` removed, an escalated outcome
      recorded) and `progressWithoutRecord` (the `task.json` removed, no cleanup). Its name and
      its class comment say that production cannot write these shapes. Verify with
      `AGT/UnwrittenShapesSpec.groovy`: `classifyShape` answers `Run(Created)`, `Unknown` and the
      shape the classifier gives the third, and record that third shape in the report.
- [ ] 1.2 (FR7, M6) Write `BT/app/RecordWithoutProgressSpec.groovy` with four features over
      `recordWithoutProgress`, each asserting that the first stage runs from its start:
      `take` in host mode and `take` in container mode through the in-memory take fixture,
      `run --resume` in host mode through the fixture of `GitResumeBootstrapSpec`, and
      `run --resume` in container mode through `ContainerResumeSpecBase`. The container take
      feature also asserts that the task's abort count is unchanged. Verify and record: the
      host take, the container take and the container resume pass; the host resume fails with
      `InternalErrorException` from `A/GitResumeRunner.java:164-167`. The container take
      passes since task 7.4a of `fix-torn-pair-read`: the record and the progress are read as
      one value, and `RecordedTask.stateOrStart` answers the start state
      (`A/TakeLoadedBranchRoutes.java:72`). Before that task it failed with
      `MissingObjectException` and charged the abort fuse. A take feature that fails today is
      a finding against `fix-torn-pair-read`: stop and report it. Mark the failing resume
      feature pending for task 6.3.
- [ ] 1.3 (FR8, FR19, M6) In the same spec, features over `outcomeWithoutProgress`, built once
      for each recorded outcome (`Escalated`, `Paused`, `Aborted`, `Completed`). Each asserts
      that no round runs and no commit lands: the two takes assert a quarantine park, the two
      resumes assert `BranchShapeRefusedException` with the shape `Unknown`, the shape report on
      the console and exit code 7 through `RunExitCodeMapper`. Verify and record what each path
      does today, against the table of "Context" in `design.md`: the two takes pass; the host
      resume fails with `InternalErrorException` for every outcome
      (`A/GitResumeRunner.java:164-167`); the container resume fails with
      `GitTaskRepositoryException` "reading state.json" for `Escalated` and `Paused`, with
      `UsageException` for `Aborted`, and for `Completed` it lands the cleanup commit and exits
      0. No container feature shows a first stage starting. An observation that differs is
      recorded, and the tables of `design.md` and of the proposal are corrected through
      `/opsx:update`. Mark the failing features pending for task 6.3.
- [ ] 1.4 (FR9, FR19, M6) Write `BT/app/MissingRecordSpec.groovy`. The local branch is a readable
      run and origin holds one more commit, the one of `progressWithoutRecord`, so that the
      first classification says `Run` and the reconcile brings the missing record. Four
      features, one for each path, each asserting "no readable run": a quarantine park for the
      takes, `BranchShapeRefusedException` with the shape report and exit code 7 for the
      resumes. Verify and record the three answers of today: both takes attempt the finish of a
      delivered task (`A/TakeLoadedBranchRoutes.java:64-70`); the host resume ends with
      `AbsentEnvelope.task` (`A/GitResumeRunner.java:110-112`); the container resume throws
      `MissingObjectException` uncaught (`A/ContainerResumeRunner.java:135`). Mark the failing
      features pending for tasks 5.5 and 6.3. If the reconcile refuses to bring that commit,
      record why and build the branch state another way that reaches the load after a first
      classification of `Run`.
- [ ] 1.5 (FR10, M6) Write `BT/app/AbortedRunResumeSpec.groovy`. A branch whose run recorded an
      abort at a stage, through `RunCommand.End`. Four features, each asserting that the engine
      continues at that stage after one commit that clears the outcome. Verify and record: both
      takes pass; both resumes fail with `UsageException` (`A/GitResumeRunner.java:188-194`,
      `A/ContainerResumeRunner.java:161-164`). Mark the two failing features pending for task 6.2.
- [ ] 1.6 (FR2) Write `BT/app/EngineStartRunSpec.groovy`: a characterisation that drives each
      continuation that starts the engine (a fresh take, a fresh run, and a resume from each run
      state, in host mode and in container mode) with a scripted executor that, at its first
      request, reads `task.json` at the registered commit of the branch and asserts that it
      records no outcome at that moment. Verify that every feature passes. A feature
      that fails is a path that starts the engine over a recorded outcome: stop and report it,
      because design D1 would then turn it into a fault.
- [ ] 1.7 (FR19, FR20, M11) Write `BT/app/ManualResumeExitCodeSpec.groovy`: one feature for
      each row of the table of exit codes of design D5, in host mode and in container mode,
      asserting the failure type, the exit code through `RunExitCodeMapper` and the line form
      through `RunExceptionReporting`. The rows the table calls "equal" are characterisations
      and pass today: a foreign range (9, own), a delivered task whose `Completed` commit does
      not parse (7, reported), no branch anywhere (2), a diverged branch (5). A row that does
      not pass today is a finding against the table: stop and correct design D5 through
      `/opsx:update`. The rows the table alters are marked pending for task 6.3. Marker of "A
      foreign range keeps exit 9".
- [ ] 1.8 (FR19) Measure the two shapes whose answer of today was not read in the code. In
      `ManualResumeExitCodeSpec`, build a branch whose register is no ancestor of its tip
      (`Unknown`) and a branch whose tip carries both files with no register after the
      touchpoint fetch (`Unregistered`), and run `run --resume` in both modes. Record the
      failure type, the code and what was written. A shape that fails today gets its row in
      design D5 confirmed, and its feature is marked pending for task 6.3 with exit code 7. A
      shape that resumes today ends this part of the work: record it, and correct design D5 and
      the proposal through `/opsx:update` so that the shape keeps its answer.
- [ ] 1.9 (FR22, M6) The one code of a record that cannot be read, red first. In
      `ManualResumeExitCodeSpec`, build three undelivered branches on a real repository: a
      `state.json` of an unsupported version, a `task.json` that does not parse, and a
      `task.json` whose outcome is an escalation with no last escalation. For each, three
      features assert the shape report and exit code 7: `gnomish status`, `run --resume` in
      host mode and `run --resume` in container mode. A fourth feature for the first two files
      puts the same file into the `Completed` commit of a delivered task and asserts 7 for
      `run --resume`. Verify and record what each does today, against the table "the same
      record under the three readers" of design D5: `status` passes for the first two files
      and fails with an uncaught `IllegalStateException` and exit 1 for the third; the two
      resumes fail with exit 1 for all three (`UnsupportedStateFileVersionException` with its
      own line, a parse fault with the generic line, `InternalErrorException`); the delivered
      features pass. A feature that passes today where the table says 1, or fails where it
      says 7, is a finding: stop and correct design D5 and the proposal through
      `/opsx:update`. Mark the failing `status` feature pending for task 4.1 and the failing
      resume features for task 6.3. Markers of "An unsupported version is refused as status
      refuses it", "A state file that cannot be read is refused as status refuses it" and "An
      unreadable record has one exit code wherever it is met".
- [ ] 1.10 Run `./gradlew :adapters:git:test --tests '*UnwrittenShapesSpec'` and
      `:bootstrap:test --tests '*RecordWithoutProgressSpec' --tests '*MissingRecordSpec' --tests
      '*AbortedRunResumeSpec' --tests '*EngineStartRunSpec' --tests '*ManualResumeExitCodeSpec'`.
      Write the table of results into the report: path, expected, observed, exit code. It
      replaces the tables of "Context" in `design.md` where it differs, through `/opsx:update`.

## 2. The task run has one entrance (FR1 to FR5, D1, D2, D3)

- [ ] 2.1 (FR3, D2) Write `DT/engine/TaskRunInvariantSpec.groovy`, a property spec over runs
      built by the constructor as it is today: for every `RunCommand` applied to a generated
      run that itself satisfies the two invariants of D2, the applied run satisfies them. Marker
      `// Scenario: pipeline/stage-engine / Every run a lifecycle event produces can be rebuilt`.
      Verify that it passes before any production change. If it fails, stop: the invariant is
      wrong, and the report names the command and the run.
- [ ] 2.2 (FR3, D2) Add `TaskRun.started` (two forms), `TaskRun.recorded` and
      `TaskRun.recordedWithoutProgress`, and the exception `D/engine/RunRecordFault.java`. Make
      the constructor private. Rename `TaskRecord.run(TaskState)` to `TaskRecord.rebuild(TaskState)`
      with its two callers (`AG/LifecycleWrite.java:69`, and `ResumedBranch.run` at
      `A/ResumedBranch.java:104-106`, which keeps its name until task 5.4 deletes the type).
      Consumers to move, each shown in the report: `A/port/git/TaskRecord.java:73`
      (`recorded`) and `AD/engine/InMemoryLifecycleEvents.java:63` (`recorded`).
      `ResumedBranch` is no consumer: since `fix-torn-pair-read` it holds a `RecordedTask` and
      asks `TaskRecord.run`, so it calls no constructor. Verify:
      `grep -rn "new TaskRun(" --include='*.java' application/src/main` names
      `TaskRecord.java` alone.
      Write red first in `DT/engine/TaskRunSpec.groovy`, with the markers of "A started run
      stands at the start position", "An escalated outcome without a last escalation is refused"
      and "An owed mark without a park is refused". Sweep:
      `grep -rn "new TaskRun(" --include='*.java' . | grep /src/main/` names `TaskRun.java` alone
      (M2). The spec sources that build a run by the constructor move to the factories; list
      them in the report.
- [ ] 2.3 (FR1, FR2, D1) Add the six round events to `TaskRun` (`roundPassed`, `roundFailed`,
      `roundStopped`, `roundConsulted`, `pipelineEnded`, `pendingWork`), each refusing a run
      that records an outcome with `IllegalStateException`. Write red first in
      `DT/engine/TaskRunRoundEventSpec.groovy`: each event answers what the method of
      `TaskState` it delegates to answers, and each is refused for each of the four recorded
      outcomes. Marker "A round is not recorded on a parked run".
- [ ] 2.4 (FR5, D3) Add `TaskRun.currentVisit()` and `TaskRun.nextRoundNumber()`, and move
      `Engine.resumedFrom` into `TaskRun` as a private method. Write red first in
      `DT/engine/TaskRunVisitViewSpec.groovy`, with the markers of "A run that just advanced
      shows no round of the closed visit" and "Pending work survives the view". The second uses
      a progress whose pending commit carries the previous stage's pass.
- [ ] 2.5 (FR4, D3) Change `TaskOutcome`: each of its four records takes a `TaskRun run` in
      place of `TaskState finalState, TaskContext finalContext`, and the interface keeps
      `finalState()` and `finalContext()` as methods that read the run. Change
      `StageResult.Passed(TaskRun)`, `DecisionTransition.Next.Answered(TaskRun)` and
      `EnginePreflight.Admission.Admitted(TaskRun, StageDefinition)`. `:domain` compiles only
      with 2.6, and `:application` only with 3.1, which changes the ten places that build an
      outcome. Write the specs of 2.5 and 2.6 first, and land 2.5, 2.6 and 3.1 as one step.
- [ ] 2.6 (FR1, FR4, FR5, D1, D3) Change the engine to work on the run. Signature after:
      `Engine.run(PipelineDefinition definition, TaskRun run, Workspace workspace, EnginePorts
      ports)`, refusing a run that records an outcome before `RunStarted`. Consumers of the
      round events, each visited: `D/engine/StageAttemptLoop.java:144-157`,
      `D/engine/DecisionTransition.java:118-120`, `:182`, `D/engine/Engine.java:124`,
      `D/engine/RoundAsk.java:94`, `:99`, `D/engine/PendingRound.java:117`, `:132`. Consumers of
      the view, each visited: `Engine.java:46`, `EnginePreflight.java:57`, `:80`, `:106`,
      `StageAttemptLoop.java:103-106`, `RoundExecution.java:104-108`. The persistence port keeps
      its signatures and receives `run.state()`. Markers in `DT/engine/EngineSpec.groovy` or the
      spec that already covers the row: "A passed round is recorded by the task run", "A failed
      round burns an attempt through the task run", "The engine ends with the run it ended
      with", "The engine does not start on a run that records an outcome".
- [ ] 2.7 (FR1, D1) Make `recordUnburnedRound`, `recordConsultedRound`, `recordQualityFailure`,
      `recordPassAndAdvance`, `completed` and `withPendingPolls` of `TaskState` package-private.
      Change `AG/state/StateJsonMapper.java:121` to build the progress through the record's
      constructor. Sweep (M1):
      `grep -rnE "\.(recordUnburnedRound|recordConsultedRound|recordQualityFailure|recordPassAndAdvance|withPendingPolls)\(" --include='*.java' . | grep /src/main/`
      names `TaskRun.java` and `TaskState.java` alone. Sweep (M9):
      `grep -rn "resumedFrom(" --include='*.java' . | grep /src/main/` names `TaskRun.java` alone.
- [ ] 2.8 (FR1, FR5, FR21, D1, D2, D14) Write `BT/architecture/TaskRunEntryBoundarySpec.groovy`:
      a scan of the production Java of every module, comments stripped, with these bans. (a) A
      call of `recordUnburnedRound(`, `recordConsultedRound(`, `recordQualityFailure(`,
      `recordPassAndAdvance(` or `withPendingPolls(` outside `TaskRun.java` and
      `TaskState.java`. This is the ban that holds against the engine's own classes, which
      share the package. (b) A call of `.completed(` in `domain/engine` outside the same two
      files. The scan is limited to that directory because `ExecutionResult` has a method of
      the same name. (c) A call of a round event outside `domain/engine`. (d) `startOfStage(`
      outside `TaskRun.java` and `TaskState.java`. (e) `TaskRun.recorded(`,
      `TaskRun.recordedWithoutProgress(` and `.rebuild(` outside the lists of design D2. While
      groups 3 to 6 are open two entries are added, each with the task that removes it:
      `A/ResumedBranch.java` for `.rebuild(` until task 5.4, and
      `A/ContainerResumeOutcomes.java` for `.rebuild(` until task 6.3. The spec asserts that it reached the five consumer
      files of 2.6 and every listed file, and it has a detector feature for each ban with a
      seeded call and a commented one, as `InventedStateBoundarySpec` has. One seeded call sits
      in a file of `domain/engine`. Markers of "A progress method called beside the task run
      fails the build" and "A rebuild outside the listed files fails the build".
- [ ] 2.9 Run `./gradlew :domain:test` and
      `:domain:pitestVerifyAllKilled -PpitScope=com.github.oinsio.gnomish.domain.engine.TaskRun*,com.github.oinsio.gnomish.domain.engine.TaskState*,com.github.oinsio.gnomish.domain.engine.Engine*,com.github.oinsio.gnomish.domain.engine.StageAttemptLoop*,com.github.oinsio.gnomish.domain.engine.DecisionTransition*,com.github.oinsio.gnomish.domain.engine.EnginePreflight*,com.github.oinsio.gnomish.domain.engine.RoundExecution*`,
      and `:bootstrap:test --tests '*TaskRunEntryBoundarySpec' --tests '*LifecycleWriteBoundarySpec'
      --tests '*VisitRecordBoundarySpec' --tests '*PositionOwnerBoundarySpec'`.

## 3. The pairs outside the engine, and the creation of a task (FR4, D3, D4)

- [ ] 3.1 (FR4, D3) Change the callers of the engine to hand it a run:
      `A/RunnerOutcomeLoop.java:79`, `A/TakeEngineExecution.java:152`,
      `A/TakeContainerEngineExecution.java:148`. Delete `RunnerOutcomeLoop.Resumption`
      (`A/RunnerOutcomeLoop.java:169`); `A/EscalationResume.java:84-95` returns the applied
      `TaskRun`, and its two callers (`GitResumeContinuation.resumeEscalated`,
      `ContainerResumeOutcomes.resumeEscalated`) continue from it. In the same task, give each
      of the seven places that build an outcome from a branch the run it holds, by the table of
      design D3: `A/TakeLoadedBranchRoutes.java:186`, `A/TakeReconcile.java:121`, `:128`,
      `A/TakeReconcileFinish.java:86`, `:118`, `A/GitResumeContinuation.java:107`,
      `A/ContainerResumeOutcomes.java:96`. Until group 5 gives them the opened run, a site
      that holds a `ResumedBranch` asks `branch.run(finalState)`, and a site that holds a
      `TaskRecord` asks `rebuild`. No site calls `TaskRun.recorded`. Verify with
      `AT/EscalationResumeSpec.groovy`, `AT/EscalationResumeSupersedeSpec.groovy` and the specs
      of the callers.
- [ ] 3.2 (FR4, D3) Delete `AdHocTaskSynthesizer.SynthesizedTask` (`A/AdHocTaskSynthesizer.java:161`)
      and `TrackerTaskSynthesizer.SynthesizedTrackerTask` (`A/take/TrackerTaskSynthesizer.java:61`).
      Both synthesizers return `TaskRun.started(...)`. Update `InventedStateBoundarySpec`: the
      two synthesizers leave the allowlist of `atStart(` when they no longer spell it.
- [ ] 3.3 (FR4, D4) Change `createTask` at the port and in its four implementations, in one
      task with both ends of the declared pair. Signature today, after `unify-run-ending`:
      `TaskCreation createTask(TaskContext context, ObjectId lawCommit, BasePin pin, TaskState
      initialState)`. After: `TaskCreation createTask(TaskRun started, ObjectId lawCommit,
      BasePin pin)`. Implementations: `AG/GitTaskRepository.java:120`,
      `AG/GitObjectsTaskRepository.java:142`, `AG/PushBestEffortTaskLifecycleStore.java:70`,
      `AG/PushBestEffortTaskRepository.java:75`. Callers through
      `A/GitFreshTaskSupport.java:68-76`: `A/TakeFreshClaim.java:106`,
      `A/TakeContainerFreshClaim.java:97`, `A/GitModeRunner.java:120`,
      `A/ContainerGitModeRunner.java:77`. Write red first in the specs of both repositories: a
      started run that records an outcome is refused. `LifecycleWriteParitySpec` stays green.
- [ ] 3.4 (FR4, D3) Delete `A/port/git/DeliveredBranchState.java`. `DeliveredRecord.Read`
      carries a `TaskRun`, rebuilt at `AG/DeliveredBranchReader.java:122` through
      `TaskRecord.run`. Readers to change: `A/CompletedResume.java:58-62`,
      `A/TakeReconcileFinish.java:77-79`, `A/GitResumeRunner.java:122`,
      `A/ContainerResumeRunner.java:125`. A record of the `Completed` commit that breaks an
      invariant is `DeliveredRecord.Unreadable` with the shape `Corrupt`; write that feature red
      first in the spec of `DeliveredBranchReader`.
- [ ] 3.5 (FR4, D3) The three places that build `Completed` after the engine
      (`A/GitModeRunner.java:161-165`, `A/GitResumeContinuation.java:182-186`,
      `A/ContainerTerminalDrive.java:116`). First write `BT/app/CompletedOutcomeSourceSpec.groovy`
      on the code as it is: for a run that completes, fresh and resumed, in host mode and in
      container mode, the progress read from the registered commit after the engine returned
      equals the progress of the engine's outcome. Verify that it passes. If it fails, stop:
      report the difference and correct design D3 through `/opsx:update` (its alternative 3).
      Then change the three sites to record the engine's outcome. The second read stays in
      place and stays required: `AbsentEnvelope.state` keeps its two callers, and
      `readFinalState` keeps its one. Each site carries a comment that names NG1 as the owner
      of the read. No site calls `TaskRun.recorded` or `rebuild`.
- [ ] 3.6 Run the specs of the classes of 3.1 to 3.5 by name, `:adapters:git:test --tests
      '*TaskRepository*' --tests '*DeliveredBranchReader*' --tests '*LifecycleWriteParitySpec'`,
      and the scoped PIT runs of the changed classes.

## 4. One loading with one answer (FR6 to FR9, FR17, FR18, D2, D5)

- [ ] 4.1 (FR3, FR18, D2) Move the build of the run in `AG/BranchTipFactsReader.java` inside
      the guard of the task file (today `:118`, after both guards at `:98-115`), so that a
      `RunRecordFault` becomes `EnvelopeStatus.Unreadable` of `task.json` with the fault's
      sentence. Delete `BranchStateReader.requireLastEscalation`
      (`AG/BranchStateReader.java:181-188`); `readReport` builds the run through
      `TaskRecord.run`. Write red first in `AGT/BranchTipFactsReaderSpec.groovy` and
      `AGT/BranchStateReaderSpec.groovy`, with the markers of "An escalated outcome with no last
      escalation classifies as Corrupt" and "Status shows a corrupt record instead of failing".
      Remove the pending mark of the `status` feature of 1.9.
      The property spec of the classifier ("Every generated tip classifies to exactly one
      shape") stays green.
- [ ] 4.2 (FR6, D5) Add `A/port/git/LoadedRun.java`, `A/port/git/TaskBirth.java`,
      `A/port/git/HostWorkplace.java`, `A/port/git/CloneWorkplace.java` and the sealed
      `A/port/git/ResumeOpening.java` with `Opened`, `Delivered`, `NotARun` and `Nowhere`.
      `NotARun` refuses the shapes `Run` and `Delivered` in its constructor. Write the specs of
      the constructors first.
- [ ] 4.3 (FR6 to FR9, NFR-R2, D5) Add `AG/TaskRunLoad.java`. Extend
      `BranchTipFactsReader.factsFrom` to hand back the parsed `TaskRecord` beside the facts,
      with no second parse. `TaskRunLoad` answers by the table of D5, row by row. Write red
      first `AGT/TaskRunLoadSpec.groovy`, one feature for each row of that table, over real
      repositories and the fixture of 1.1, with the markers of "A record with no outcome and no
      progress starts the pipeline", "A record with an outcome and no progress is no run", "A
      cleaned tip loads as delivered", "A missing record on an uncleaned tip is no run" and "An
      unanswered read of the progress starts nothing". The last feature uses a runner that
      fails the read of `state.json` with a non-zero exit while the tree lists the file. The
      two reads that `fix-torn-pair-read` left refuse this case already
      (`GitTaskStore.readRecordedTask` with `BranchTipUnavailableException`,
      `ContainerTipReader.readRecordedTask` with `GitObjectsException`), and
      `AGT/RecordedTaskReadSpec.groovy` and `BT/app/ContainerRecordedTaskSpec.groovy` hold the
      features "a state.json git cannot read is refused". The loading keeps that answer.
- [ ] 4.4 (FR17, D14) Write `BT/architecture/TaskDocumentReadBoundarySpec.groovy`: a scan of
      `application/src/main` and `bootstrap/src/main`, comments stripped, for
      `readRecordedState(`, `readRecordedTask(` and `readFinalState(`. The files that match must
      be exactly its list, each with its reason and each asserted reached. The scan matches a
      declaration as it matches a call, so the list holds two kinds of entry. Readers: every
      caller of today while this group is open; tasks 5.5 and 6.3 shorten them to the five
      files of D14. Declarations, with the reason "declaration", which stay:
      `A/port/git/TaskStoreGit.java`, `A/port/run/SandboxRunSupport.java`,
      `B/ContainerRunSupport.java`, `B/ContainerTipReader.java`. Marker "A new reader of a state
      file fails the build".
- [ ] 4.5 Run `:adapters:git:test --tests '*TaskRunLoadSpec' --tests '*BranchTipFactsReader*'
      --tests '*BranchStateReader*'`, `:domain:test --tests '*BranchShapeClassifier*'`, and the
      scoped PIT runs of `TaskRunLoad`, `BranchTipFactsReader` and `BranchStateReader`.

## 5. One opening, one opened run (FR11, FR12, FR13, NFR-R1, NFR-R4, NFR-O2, D7, D8, D9)

- [ ] 5.1 (FR11, FR12, D8) Add `AG/ResumeOpener.java` and the two port methods on
      `A/port/git/TaskBranchGit.java`, implemented in `AG/GitTaskBranches.java`:
      `ResumeOpening<HostWorkplace> openInWorktree(RegisteredClone clone, String taskId,
      PipelineDefinition definition)` and `ResumeOpening<CloneWorkplace> openInClone(Path
      cloneDir, String taskId, PipelineDefinition definition)`. The steps are the nine rows of
      the table of D8. Before writing, check each row against the three sequences as they stand
      (`A/TakeResumeBootstrap.java:77-108`, `A/TakeContainerResumeBootstrap.java:57-89`,
      `A/ContainerResumeRunner.java:106-139`) and report every difference. Write red first
      `AGT/ResumeOpenerSpec.groovy` with the markers of "A foreign range is answered before any
      push", "The opening delivers a commit an earlier pickup never pushed", "A box opening
      materializes no worktree", "A branch found nowhere is answered before any write" and "An
      opening reads each state file once". The last counts the reads of the two files through a
      runner that wraps the real one.
- [ ] 5.2 (NFR-R3, D14) Write the two identity specs. `AGT/OpeningParitySpec.groovy`: for a
      branch in each run state and for the three branches of 1.1, `openInWorktree` and
      `openInClone` answer the same member with equal loaded runs and leave the same refs;
      marker "Host and box load the same run". `BT/app/killpoint/LoadedRunIdentitySpec.groovy`,
      beside `RunStateIdentitySpec`: the run state of the loaded run equals the run state of
      the classified shape; marker "The loaded run and the classification agree". A third
      feature, in `OpeningParitySpec`, proves the sentence of design D5 about a settlement
      after the load: open a branch, land a salvage commit and record the denials of an
      interrupted round through the adapter's own writers, as the settlement of a kept box
      and of a lost round do (design D16 of `own-sandbox-box`), and open again. The two
      openings answer equal task runs, and the second holds the longer list of denials. If
      the task runs differ, stop and correct design D5 through `/opsx:update`.
- [ ] 5.3 (FR13, D7) Add `A/OpenedRun.java` and `A/ResumeEntry.java`, and change
      `A/ResumeMechanics.java` to `ResumeMechanics<M>` with the methods of the table of D7.
      Change both implementations in this task: `A/HostResumeMechanics.java` and
      `A/ContainerResumeMechanics.java`, with `A/TakeResumeRunner.java` and
      `A/TakeContainerResumeRunner.java` behind them (a declared pair: both ends). The two
      calls of `RecordedTask.stateOrStart` in `approveCheckpoint`
      (`A/HostResumeMechanics.java:65`, `A/ContainerResumeMechanics.java:60`) go, because the
      opened run holds the run. Change the
      eight signatures of register entry O2: `A/TakeLoadedBranchRoutes.java` (`deliverOwedPark`,
      `finishUncleaned`, `resumeParked`, `resumeAtGate`), `A/TakeDecisionResume.java` (`resume`,
      `resumeReturned`, `ackAndResume`) and `resumeWithoutDecision`. Change the other takers of
      `ResumedBranch`: `A/AnsweredTipRedrive.java:41`, `A/TakeReconcile.java:110`,
      `A/TakeReconcileFinish.java:117`, `A/TakeDispositionResume.java`, `A/TakeWorkRouter.java:92`,
      `:101`, `A/TakeEngineExecution.java:120`, `A/GitResumeContinuation.java:48`. Add
      `TaskRun.parkOwed()` and `TaskRun.pausedAtGate()` with their specs in `DT/engine`, and
      delete `TakeLoadedBranchRoutes.isOrphanedPark`. `isEscalationDecision` stays in that
      class, takes the `TaskRun` and asks `EscalationReport.parkReason()`, the owner
      `unify-run-ending` left in `domain`; if the code still names `TakeOutcomeMapper`, stop,
      because `unify-run-ending` is not applied. The four places of design D3 that take "the
      opened run" in these classes now read `OpenedRun.loaded().run()`. `ResumeEntry` sets the task id of the log
      context for `Opened` (NFR-O2).
- [ ] 5.4 (FR13, D7) Change `A/TakeFreshClaim.java:114-121` and `A/TakeContainerFreshClaim.java`
      to build an `OpenedRun` (both ends of the declared pair), and delete
      `A/ResumeBootstrap.java`, `A/ContainerResumeBootstrap.java` and `A/ResumedBranch.java`.
      `TakeFreshClaim` builds the run through `TaskRecord.rebuild` (design D2, D7). Remove the
      interim entry of `A/ResumedBranch.java` for `.rebuild(` from `TaskRunEntryBoundarySpec`.
      Sweep: `grep -rln "ResumedBranch\|ResumeBootstrap" --include='*.java' . | grep /src/main/`
      returns no file. `AT/TaskRunOfLoadSpec.groovy` is rewritten over `LoadedRun`, or deleted
      when `TaskRunLoadSpec` holds every assertion it made; the report says which.
- [ ] 5.5 (FR6, FR7, FR9, FR11, D5, D8) Route the take through the opening.
      `TakeLoadedBranchRoutes.route` switches over `ResumeOpening` with no `default`: `Opened`
      routes by the run state, `Delivered` reconciles the finish, `NotARun` throws
      `BranchQuarantineException`, `Nowhere` throws `UsageException.branchNotFound`. Delete
      `A/TakeResumeBootstrap.java`, `A/TakeContainerResumeBootstrap.java`,
      `A/branch/ForeignRangeGate.java` and the call of `RecordedTask.stateOrStart` at
      `A/TakeLoadedBranchRoutes.java:72`. `ResumeMechanics.readFinalState`, which this task
      named before, is gone since task 7.4a of `fix-torn-pair-read`. Verify that it is absent:
      `grep -rln "readFinalState(" --include='*.java' application/src/main` names
      `ContainerTerminalDrive.java` and `SandboxRunSupport.java` alone. Remove the pending
      marks of the take features of 1.4 (the take features of 1.2 carry none since
      `fix-torn-pair-read`), and add the markers of the four scenarios of
      `tracker/tracker-take`. `AT/ResumeRoutingParitySpec.groovy`, `AT/TakeResumeRoutingSpec.groovy`,
      `AT/TakeContainerResumeRoutingSpec.groovy` and `AT/TakeLoadedBranchRoutesSpec.groovy` are
      moved to the opened run and stay green; a scenario marker they hold stays on the feature
      that exercises it.
- [ ] 5.6 (NFR-R1) Move the spec doubles that stand on a step the opening now makes inside
      the adapter. Find them with
      `grep -rlE "\.(locate|adopt|ensureLocalTaskBranch|reconcileRemote|ensureWorktree|classifyShape|readTaskRecord|readRecordedState)\(" --include='*.groovy' application/src/test bootstrap/src/test`
      (52 files on 2026-12-23) and keep the ones whose `Stub`, `Mock` or delegating double
      answers one of those methods on a resume path. For each, the report names the spec, the
      method it stood on and where it stands after: on `openInWorktree` or `openInClone` when
      it scripted the answer of the step, or on a real repository through the fixtures of group
      1 when it scripted a failure inside the sequence. The kill doubles
      `KillAfterResumeStoreGit`, `KillingStoreGit`, `CutOffStateReadStore` and
      `AdoptionThrowsAfterBox` hook the lifecycle write, the report read and the fresh path, so
      they do not move; confirm that by running their specs. Then run the kill-point matrix by
      name (`:bootstrap:test --tests 'com.github.oinsio.gnomish.app.killpoint.*'`). No row of
      it changes its expectation. A row that must change is a finding: stop.
- [ ] 5.7 (NFR-R4, D8) Wrap `openInWorktree` and `openInClone` in
      `A/serve/RemoteOutageSignalingTaskBranchGit.java` with `signalingOutage`. Write red first
      `AT/serve/RemoteOutageOpeningSpec.groovy`: a branch that exists only on origin, origin
      unreachable, the opening ends with `BranchLocationUnavailableException` and the gate was
      opened once. Marker "An unreachable origin opens the remote-outage condition once".
- [ ] 5.8 (G5, G6, D9, D14) Rewrite `BT/architecture/ForeignRangeGateBoundarySpec.groovy`: the
      literal `resume-start` appears in `AG/ResumeOpener.java` alone (M4), after the
      classification. Write `BT/architecture/ResumeEntryBoundarySpec.groovy`: `openInWorktree(`
      and `openInClone(` are called in `A/ResumeEntry.java` and the decorator alone. Report the
      list of files this change edited under `AG`, and confirm it is: `ResumeOpener` (new),
      `TaskRunLoad` (new), `GitTaskBranches`, `BranchTipFactsReader`, `BranchStateReader`,
      `DeliveredBranchReader`, `GitTaskRepository`, `GitObjectsTaskRepository`,
      `PushBestEffortTaskLifecycleStore`, `PushBestEffortTaskRepository`,
      `state/StateJsonMapper`, `TaskBranchLister` and `PendingWrite`. A file outside that list
      is a finding against D9.
- [ ] 5.9 Run the specs of 5.1 to 5.8 by name, `:application:test --tests '*Take*Resume*'
      --tests '*TakeLoadedBranchRoutes*' --tests '*ResumeRoutingParity*'`, `:bootstrap:test
      --tests '*InMemoryTake*' --tests '*RecordWithoutProgressSpec' --tests '*MissingRecordSpec'`,
      and the scoped PIT runs of the changed classes.

## 6. The manual resume routes by the run state (FR8, FR9, FR10, FR12, FR19, FR20, FR22, UX2, UX3, D5, D6)

- [ ] 6.1 (FR10, D6) Add `A/ManualResumeRoute.java` and the interface `A/ManualContinuation.java`
      with the arms `resumePaused`, `resumeFromRecordedPosition`, `reportCompleted`,
      `resumeEscalated` and `resumeReturned`. `GitResumeContinuation` implements it, and a new
      `A/ContainerManualContinuation.java` implements it over `ContainerResumeOutcomes`. The
      switch over the run state has no `default` and follows the table of D6. Write red first
      `AT/ManualResumeRouteSpec.groovy`: one feature for each row of that table, with a
      recording continuation.
- [ ] 6.2 (FR10, D6) Add `resumeReturned` to `A/GitResumeContinuation.java` and to
      `A/ContainerResumeOutcomes.java`, both ends in this task: apply `ReturnWithoutReply`
      through the lifecycle store, then continue from the recorded position of the applied run.
      The container arm starts its continuation with `ContainerResumePreparation.prepare` after
      the write, and `KeptBoxSettlementBoundarySpec` lists it. Remove the pending marks of the
      two resume features of 1.5. Markers of "An aborted run resumes from its recorded
      position", "A kill after the commit that clears the abort does not clear twice" (a kill
      feature in `BT/app/killpoint`) and "A decision over an aborted run is refused". Update
      both `Kept in sync with` markers to name five arms.
- [ ] 6.3 (FR7, FR8, FR9, FR12, FR19, FR20, FR22, UX2, D5, D6, D8) Change `A/GitResumeRunner.java` and
      `A/ContainerResumeRunner.java` to open through `ResumeEntry` and hand the opened run to
      `ManualResumeRoute`. `Nowhere` throws `UsageException.branchNotFound`, `Delivered` prints
      the done report as today, and `NotARun` goes to the new `A/ManualResumeRefusal.java`. Write
      it red first in `AT/ManualResumeRefusalSpec.groovy`, one feature for each shape: a switch
      with no `default` that throws `BranchQuarantineException` for `ForeignRange`, and for
      `UnsupportedVersion`, `Corrupt`, `Unknown`, `Unregistered` and `Bare` prints the shape
      report and throws `BranchShapeRefusedException`. Move the print and throw of
      `A/CompletedResume.java:63-67` into it. The classifier and the table of exit codes of
      `unify-run-ending` gain no arm and no row: this task adds no failure type. Confirm with a
      feature that no manual resume ends with `UnsupportedStateFileVersionException`,
      `MalformedStateFileException` or `UnparsedStateFileException` for a task branch, and
      that `gnomish usage` still ends with exit 1 for a state file of an unsupported version
      (NG13 of the proposal). Delete the two ladders, the sequence at `A/ContainerResumeRunner.java:106-139`,
      the state read at `A/GitResumeRunner.java:164-167` with its call of
      `AbsentEnvelope.state`, the call of `AbsentEnvelope.task` at `:111`, and
      `readRecordedTask` of `A/port/run/SandboxRunSupport.java:194` with
      `B/ContainerRunSupport.java:188-191` and `B/ContainerTipReader.java:91-123` (the method
      and its private `stateOf`). Then delete `RecordedTask.stateOrStart`
      (`A/port/git/RecordedTask.java:21-30`), which has no caller left. `readTaskJson` and
      `readStateOrInitial`, which this task named before, are gone since task 7.4a of
      `fix-torn-pair-read`: `readRecordedTask` replaced both. The features of
      `BT/app/ContainerRecordedTaskSpec.groovy` move to `TaskRunLoadSpec`, or are deleted when
      it holds every assertion they made; the report says which, and a scenario marker stays
      on the feature that exercises it. Do not delete `AbsentEnvelope.state`,
      `AbsentEnvelope.task`, `readFinalState`, `TaskStoreGit.readRecordedTask` or the type
      `RecordedTask`: design D8 lists their remaining callers.
      `ResumeDecisionGuard.requireEscalatedFor` takes the `TaskRun`. The
      two manual places of design D3 (`A/GitResumeContinuation.java:107`,
      `A/ContainerResumeOutcomes.java:96`) read the run of the opened run.
      Remove the pending marks of the resume features of 1.2, 1.3, 1.4, 1.7, 1.8 and 1.9, and add
      the markers of the scenarios of `cli/manual-run` that tasks 1.7 and 6.2 did not place:
      the four of "A manual resume routes by the run state" and "An outcome without a progress
      file is refused as status refuses it", "A recorded completion without a progress file
      lands no cleanup" and "A missing record on an uncleaned tip is refused as status refuses
      it". The scenario "Each tool failure has its exit code below 10" keeps its marker. Sweep
      (M3): `grep -rn "readRecordedTask()\|stateOrStart(" --include='*.java' . | grep /src/main/`
      returns no line, and `grep -rn "AbsentEnvelope.state" --include='*.java' . | grep /src/main/`
      names `GitModeRunner.java` and `GitResumeContinuation.java` alone. Shorten the readers of
      `TaskDocumentReadBoundarySpec` to the five files of D14 (M8), remove the interim entry of
      `A/ContainerResumeOutcomes.java` for `.rebuild(` from `TaskRunEntryBoundarySpec`, and
      shorten `InventedStateBoundarySpec` by `A/port/git/RecordedTask.java`, the entry that
      replaced `HostResumeMechanics` and `ContainerTipReader` in `fix-torn-pair-read`. Extend
      `ResumeEntryBoundarySpec`:
      `new BranchShapeRefusedException(` appears in `ManualResumeRefusal.java` and
      `StatusCommand.java` alone. Task 5.3 of `unify-reports` changes the feature on
      `gnomish usage` (exit 1 for a state file of an unsupported version) to the shape report
      and exit 7; say so in the comment of the feature.
- [ ] 6.4 (FR10) `ResumeDecisionGuardRuleSpec` stays green over the run: for every pair of
      recorded outcome and position, the guard refuses exactly where `ReturnWithReply` is
      refused. Verify by name.
- [ ] 6.5 (D13) Rewrite the `Kept in sync with` markers of `GitResumeRunner` and
      `ContainerResumeRunner` to what stays mirrored: each builds its medium's continuation
      and hands it to `ManualResumeRoute`. Verify with
      `grep -n "Kept in sync with" A/GitResumeRunner.java A/ContainerResumeRunner.java`.
- [ ] 6.6 Run `:application:test --tests '*ManualResumeRoute*' --tests '*ManualResumeRefusal*' --tests '*GitResumeRouting*'
      --tests '*ContainerResumeRouting*' --tests '*ResumeDecisionGuard*'`, `:bootstrap:test
      --tests '*GitResume*' --tests '*ContainerResume*' --tests '*AbortedRunResumeSpec' --tests
      '*RecordWithoutProgressSpec' --tests '*MissingRecordSpec' --tests '*ManualResumeExitCodeSpec'
      --tests '*TaskRunEntryBoundarySpec' --tests '*ResumeEntryBoundarySpec' --tests '*InventedStateBoundarySpec'
      --tests '*TaskDocumentReadBoundarySpec' --tests '*KeptBoxSettlementBoundarySpec'`, and the
      scoped PIT runs.

## 7. A position names its stage (FR14, FR15, D10)

- [ ] 7.1 (FR15, D10) Add `Position.stage()` and `Position.runningStage()`, and
      `TaskState.atGate()`. Write red first in `DT/engine/PositionSpec.groovy`, with the markers
      of "A gate names the stage that passed" and "The pipeline end names no stage".
- [ ] 7.2 (FR14, FR15, D10) Replace the sites of the table of D10, each shown in the report:
      `D/engine/DecisionBuilder.java:78-84`, `AS/StatusReport.java:187-192`,
      `AS/TaskSummary.java:104-110`, `AS/MdcEventListener.java:83-86`,
      `A/lease/HeartbeatProgress.java:109-112`, `A/ContainerResumePreparation.java:90-92`,
      `AG/TaskBranchLister.java:178-184`, `AG/PendingWrite.java:45`,
      `B/RunCheckRunContext.java:60-67`, `D/engine/TaskRun.java:109`, `:173`, `:191`,
      `A/CheckpointApproval.java:72`. Each site keeps what it printed: the existing spec of each
      class stays green with no expectation changed.
- [ ] 7.3 (FR15, D14) Extend `BT/architecture/PositionOwnerBoundarySpec.groovy`: a
      `case Position.AtStage` in production fails outside the files D10 lists as keeping their
      switch (`StateJsonMapper`, `StatusReportJsonMapper`, `OutcomeLines`, `StatusTextRenderer`,
      `Engine`, `EnginePreflight`, `Position`). Sweep (M7):
      `grep -rn "instanceof Position.AwaitingApproval" --include='*.java' application/src/main bootstrap/src/main`
      names `CheckpointApproval.java:46` and `ResumeDecisionGuard.java` alone.
- [ ] 7.4 Run the specs of the changed classes by name, `:bootstrap:test --tests
      '*PositionOwnerBoundarySpec'`, and the scoped PIT runs.

## 8. Documents (FR16, FR20, UX2, UX3, UX4, D12, D13)

- [ ] 8.1 (FR16, D12) Add to `docs/glossary.md`, context "Pipeline execution", the entries
      loaded task run, opened run, birth facts, round event and resume opening, and the two
      sentences of the entry "Task run", with the text of D12 checked against the types as
      built. Verify: `grep -n "Loaded task run\|Opened run\|Birth facts\|Round event\|Resume opening" docs/glossary.md`
      names five entries.
- [ ] 8.2 (UX2, UX3, UX4, FR20) In `docs/guides/operator-guide-run.md`, change four places.
      (a) The list of recorded outcomes of `--resume`, entry "aborted" (`:93` today, "refuses
      to resume (exit 2)"): `run --resume` continues an aborted run from its recorded position.
      (b) The table of next commands, row of exit code 12 (`:159` today, "resuming refuses, so
      fix the cause and start a new task"): fix the cause, then resume. (c) The table of exit
      codes, row 7 (`:186` today): add that `run --resume` exits 7 with the shape report for a
      branch it cannot read as a run, a record that cannot be read included. (d) The same
      table, row 9 (`:188`): the text stays, and the task confirms that it still names the
      foreign range alone. Add the eight situations of the proposal to the release notes
      of the version that carries this change, under `docs/releases/`, each with its exit code
      before and after, and the list of codes that did not change. The notes say in one
      sentence that a script which tested exit code 1 of `run --resume` for an unreadable
      state file tests 7. Verify by reading the four
      places and the notes against the table of the proposal, and with
      `grep -n "resuming refuses\|refuses to resume" docs/guides/operator-guide-run.md`, which
      returns no line.
- [ ] 8.3 (D13) In `docs/sync-pair-registry.md`, add to the paragraph of dissolved pairs: the
      two resume bootstraps of `take` (into `ResumeOpener`), the two resume bundles (into
      `OpenedRun`) and the two readers of an absent progress file (into `TaskRunLoad`), each
      with the spec that keeps it single (`ResumeEntryBoundarySpec`, the type itself,
      `TaskDocumentReadBoundarySpec`). Check each sentence against the code as built.
- [ ] 8.4 In `docs/refactoring-register.md`, delete the entries "model-task-run-aggregate O2"
      and "model-task-run-aggregate O4", after checking each piece of their evidence against
      the code: every location is gone or is one of the three destructuring sites D10 keeps.
      The entries O1 and O3 stay. Verify: `grep -c "^### model-task-run-aggregate" docs/refactoring-register.md`
      prints 2.
- [ ] 8.5 Update the javadoc that names a deleted type, found by
      `grep -rn "TakeResumeBootstrap\|TakeContainerResumeBootstrap\|ResumeBootstrap\|ResumedBranch\|ForeignRangeGate\|readRecordedTask()\|stateOrStart" --include='*.java' --include='*.groovy' . | grep -v /build/`:
      at least `A/AdmitCommand.java:21`, `A/UsageException.java:31-32`,
      `A/take/TrackerTaskSynthesizer.java:19` and `A/HostResumeMechanics.java`. The command
      returns no line afterwards. Two comments name the deleted box read without the
      parentheses, so the command does not find them. Correct them by hand:
      `A/port/run/SandboxRunSupport.java:179` and the class comment of
      `B/ContainerTipReader.java` (`:48-50`).

## 9. The whole build (M1 to M11)

- [ ] 9.1 Run every sweep of M1 to M5 and M7 to M9 of the proposal and paste the output into
      the report. Check M6 and M11: no feature of group 1 carries a pending mark, and none was
      deleted.
- [ ] 9.2 Run `scripts/check-spec-contract.sh` and `scripts/check-merged-specs.sh
      single-entry-task-run`. Every scenario of the four deltas resolves to a marker.
- [ ] 9.3 (D11) The plugin API, after the last change of the published surface (tasks 2.2 to
      2.7, 5.3 and 7.1). Run `./gradlew :gnomish-plugin-api:japicmpApiGate` and record what it
      reports. The version follows the one-version rule of the series (design D16 of
      `model-task-coordination`). Read the newest row of the table "Versioning" of
      `gnomish-plugin-api/README.md`. If it names a change of this series, raise nothing: add
      the breaks of this change to that row, with the name `single-entry-task-run`, and to the
      comment of the build script. If it names no change of this series, raise the version in
      `gnomish-plugin-api/build.gradle` by one minor step, write the row that names this
      change, and name the breaks in that comment. The breaks and the additions are the table
      of design D11. Report which of the two arms the task took. Run `./gradlew :gnomish-plugin-api:updateApiCompatibilityBaseline`,
      then `:gnomish-plugin-api:japicmpApiGate` and `:gnomish-plugin-api:check`, both green.
      Verify that the regenerated `compat-baseline/` holds `TaskRun.parkOwed`,
      `TaskRun.pausedAtGate`, `Position.stage`, `Position.runningStage` and `TaskState.atGate`.
      If the first run of the gate reports nothing, record that and change no version.
- [ ] 9.4 Run the root `./gradlew check` once and fix what fails. No scenario of
      `openspec/specs/` loses its test (M10).

## Operator follow-up

- Design D16: in `.claude/rules/manual-sync-pairs.md`, section "Preference order", item 1,
  replace "`ResumeMechanics<B>`" by "`ResumeMechanics<M>`". Commit subject: "Name the resume
  mechanics by its medium parameter in the sync-pair rule". Apply on `main` after the pull
  request of this change has merged. Check: `grep -n "ResumeMechanics<M>" .claude/rules/manual-sync-pairs.md`
  names one line.
