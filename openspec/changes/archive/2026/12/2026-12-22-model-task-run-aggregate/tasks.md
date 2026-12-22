# Tasks: model-task-run-aggregate

Traceability: FR/NFR/M IDs from `proposal.md`; decisions D1 to D19 from `design.md`.
Groups 8 to 13 were written on 2026-12-18, after the escalation of task 8.1: D3 and D8 are amended,
D15 to D19 are new. The glossary, the ADRs, the guides, the release notes and the registry row
these groups rely on were edited on the same day. The tasks below change code and tests, and a
task that finds one of those texts wrong for the code as built corrects the text and says so in
its report.
Until task 11.2, `./gradlew checkSpecContract` reports six dangling markers, five in
`StateLegacyReadSpec` and one in `BranchTipFactsReaderSpec`: they name the legacy scenarios the
delta no longer holds, and task 11.2 deletes them with their features.
TDD per `.claude/rules/testing.md`: every task's spec is written red first, and every scenario of
every delta gets its marker `// Scenario: <spec-id> / <title>` with the test that exercises it.
Per-task verification follows `.claude/rules/verification-scope.md`: the named specs, and
`pitestVerifyAllKilled -PpitScope=<the task's classes>`; the root `check` runs once, in group 14.

Path prefixes: `D` = `domain/src/main/java/com/github/oinsio/gnomish/domain`,
`A` = `application/src/main/java/com/github/oinsio/gnomish/app`,
`G` = `adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git`.

## 1. The record of the decision and the language

- [x] 1.1 Write `docs/adr/0024-stage-transitions-by-signal.md` (D14): the decision that pipelines
      stop being forward-only, the evidence (49 escalations on seven task branches, 27 of 32
      questions caused by a wrong plan), the six causes found in the code, the two-change order.
      Verify: the file exists and `design.md` cites it by path.
- [x] 1.2 Add the glossary entries of D10 to `docs/glossary.md` and correct Round and Attempt
      (FR10). Verify: `grep -n "Stage visit\|Visit opening\|Task run\|Checkpoint\|Position" docs/glossary.md`
      shows five headwords, and the Round entry carries a `*Legacy:*` part naming `AttemptRecord`,
      `AttemptKey.attempt` and the `attempts` field.

## 2. Characterise today's behaviour before changing it

- [x] 2.1 Write `TaskRunStateTableSpec` in `:domain` with one feature per row of the state table
      in `design.md`, asserting position, attempt counter, round list and outcome as the code
      produces them today (NFR-R1). Verify: fourteen features green on the unchanged code.
- [x] 2.2 Record what `TaskOutcome.Completed.finalState()` holds after the last stage passes
      (`D/engine/Engine.java:116-118` calls `advanceTo(PipelineEnd)`), as a feature of the same
      spec. Verify: the feature is green on the unchanged code.
- [x] 2.3 Write three characterisation features for "does this escalation ask a human":
      `A/take/TakeOutcomeMapper.java:100-105`, `A/TakeLoadedBranchRoutes.java:176-181`,
      `A/EscalationResume.java:71-83`, one row per `EscalationKind`. Verify: green on the
      unchanged code. If the three disagree for any kind, stop and report it under
      `.claude/rules/spec-mismatch.md`; do not start group 8.

## 3. The stage visit in the domain

- [x] 3.1 Add the visit value (number, opening) and the five opening words to `:domain`, and the
      current visit to `TaskState`; `AttemptRecord` gains its visit number, stamped by `TaskState`
      when it records a round (D1, D2; FR1, FR2). Verify: `TaskStateVisitSpec` covers each row of
      the state table that opens a visit and each that does not.
- [x] 3.2 Replace the `PASSED` test of `TaskState.startOfStage` (`D/engine/TaskState.java:165-172`)
      with the filter "rounds whose visit number is the state's" (D2; FR3). Consumer: `Engine.resumedFrom`
      (`D/engine/Engine.java:69`). Verify: `TaskStateVisitSpec` and group 2's spec green.

## 4. The wire form

- [x] 4.1 Add `visit` to `StateJsonDto` and to `StateAttemptDto` (`G/state/`), omitted when absent,
      and map both in `StateJsonMapper` (D3; FR1, FR2). Verify: the scenarios of "The state file
      records the stage visit" and "A round record names its visit", `StateVisitWireSpec`
      round-tripping every opening word from `values()`.
- [x] 4.2 Implement the legacy read in `StateJsonMapper` alone: no `visit` gives number 0 and the
      opening `unrecorded`, and the old `PASSED` rule stamps the closed visit's rounds (D3; FR4,
      NFR-R2). Verify: the three scenarios of "A state file without a visit record reads as
      before", on state files copied from the branch of task 149 into the test resources.
- [x] 4.3 Declare the position-token pair (D11): a row in `docs/sync-pair-registry.md` for the
      state mapper and `application/.../status/json/StatusReportJsonMapper` with `PositionDto`,
      `Kept in sync with` markers at both ends, and `StatusPositionWireSpec` beside
      `StatePositionWireSpec`. Verify: both specs green; `grep -rn "Kept in sync with" */src/main`
      shows the two new markers.

## 5. Readers of the visit

- [x] 5.1 Carry the opening in `BranchTipFacts` and read it in `BranchShapeClassifier.resumable`
      (`D/branch/BranchShapeClassifier.java:164-168`); the legacy arm lives in
      `G/BranchTipFactsReader` alone (D4; FR3, FR4). Verify: the four scenarios of "A resumable
      shape is judged from the recorded visit opening".
- [x] 5.2 Add the query "a decision opened this visit and no round ran" to `TaskState` and use it
      in `A/take/TrackerAdvisoryNote.java:101-107` (D4; FR3).
      Verify: the two scenarios of "The advisory note is posted again only for a visit a decision
      opened".
- [x] 5.3 Add `VisitRecordBoundarySpec` to `:bootstrap` (D12): it fails on
      `getLast().result() ==` / `!= AttemptRecord.Result.PASSED` and on `attempts().isEmpty()`
      beside `decisions()` in production sources outside the two exemptions, and asserts it reached
      both. Sweep: `grep -rn "attempts().isEmpty()\|getLast().result()" --include='*.java' */src/main`;
      list every hit and its fate in the task report. Display-only readers
      (`status/OutcomeLines.java:41`, `status/StatusTextRenderer.java:132`) are listed in the spec
      with that reason.

## 6. One chooser of a position, named transitions, one exhaustion rule

- [x] 6.1 Give `Advancement` the start position and route the nine consumers of D12's second row
      through it; remove `TaskState.atStageStart(String)`. Mirrored edit: `A/TakeFreshClaim.java:70-71`
      and `A/TakeContainerFreshClaim.java:58-59,109` in this task (D5, D11; FR8). Sweep:
      `grep -rn "stages().getFirst()" --include='*.java' */src/main`, expected one hit, in
      `Advancement`. Verify: the two scenarios of "A task starts at one position".
- [x] 6.2 Make the pass transition of `TaskState` take the stage and the definition and ask
      `Advancement`; `StageAttemptLoop.java:153` passes no position (D6; FR5, FR6). Verify:
      `TaskRunStateTableSpec` rows 2 to 4.
- [x] 6.3 Delete the `Advancement.nextStage` call at `D/engine/Engine.java:113` and continue from
      the recorded position; replace `advanceTo(PipelineEnd)` at `:118` so that the final state
      equals what task 2.2 recorded (D5, D6; FR5). Write `RecordedPositionIdentitySpec` on a real
      bare origin. Sweep: `grep -rn "advanceTo(\|Advancement.nextStage(" --include='*.java' --exclude-dir=build . | grep /src/main/`,
      expected no hit outside `Advancement`. Verify: both scenarios of "A run continues from the
      position the pass recorded".
- [x] 6.4 Replace `resetAttempts()` with the decision and resume transitions, and the body of
      `approveGate` with the approval transition (D6; FR6). Callers, all in this task:
      `D/engine/DecisionTransition.java:161`; `A/TakeDecisionResume.java:80,83,113,151`;
      `A/EscalationResume.java:84`; `A/CheckpointApproval.java:48`. At `A/TakeDecisionResume.java:113`
      only the escalated arm calls the resume transition; the non-escalated arm (an abort retried, a
      legacy pause past its stage) calls no visit-opening transition and keeps the state as recorded
      (row 14). Sweep: `grep -rn "resetAttempts(" --include='*.java' */src/main`, expected empty. Verify:
      `TaskRunStateTableSpec` rows 7, 9, 10, 11, 14, the scenarios of group 4 that name those commits,
      and the scenario "A retried abort opens no visit".
- [x] 6.5 Add the exhaustion query to `TaskState` and call it from `D/engine/EnginePreflight.java:107-108`
      and `D/engine/StageAttemptLoop.java:188` (D7; FR7). Verify: the scenario of "Attempt
      exhaustion has one rule on entry and after a round".
- [x] 6.6 Add `PositionOwnerBoundarySpec` to `:bootstrap` (D12): `new Position.` only in
      `Advancement`, `TaskState` and the state mapper; `stages().getFirst()` only in `Advancement`;
      no comparison of `attemptsUsed()` outside `TaskState`. Verify: the spec is green and asserts
      it reached every allowlisted file.

## 7. The recorded outcome in the domain (cut line, see proposal "Impact")

- [x] 7.1 Move `RecordedOutcome` from `A/port/git/` to `D/engine/` with no change of shape, and
      update the twenty production and twenty-nine test files that import it; both task
      repositories change by import only (D8, D11; FR9). Verify:
      `./gradlew compileJava compileTestGroovy` and `grep -rn "app.port.git.RecordedOutcome" .`
      empty.

Further prefix: `B` = `domain/src/main/java/com/github/oinsio/gnomish/domain/branch`.

## 8. The task run in the domain

- [x] 8.1 Add `TaskRun`, the sealed `RunCommand`, the sealed `RunChange` and `RunRefusal` to
      `D/engine/` as D17 states them, and move `TrackerWrite` from `A/port/` to `D/engine/` with no
      change of shape (thirteen production files import it, and the classes of `app.port` use it
      with no import). `TaskRun.handle(RunCommand)` is an
      exhaustive switch with no `default`, and `TaskRun.replyRequired(EscalationReport)` is the one
      test of a question (D8, D17; FR9, FR14). Write `TaskRunSpec` first: one feature per cell of
      D8's table, one per row 7 and 11 of the state table, one per `End` case (each outcome kind,
      the mark owed and not owed, the last escalation carried and replaced, the outcome already
      recorded), and one per `RunRefusal`. Carry the markers of the first six scenarios of "A
      returned task continues by one rule". Add rows 7, 9, 10, 11, 14 and 15 to
      `TaskRunStateTableSpec` through `handle`. The transitions of `TaskState` stay public until
      task 9.6. Verify: `:domain:test --tests 'TaskRunSpec' --tests 'TaskRunStateTableSpec'`;
      `:domain:pitestVerifyAllKilled -PpitScope=<the new classes>`;
      `./gradlew compileJava compileTestGroovy` for the moved import.

## 9. The task repository port takes the event

Each of 9.1 to 9.5 leaves the build green: the new method stands beside the old ones until 9.6.

- [x] 9.1 Add `RunChange apply(String taskId, RunCommand command)` to `A/port/TaskRepository.java`
      and implement it in `G/GitTaskRepository.java` and `G/GitObjectsTaskRepository.java` through
      one new `G/LifecycleWrite.java` (D17; FR14, G7). `LifecycleWrite` reads `task.json` and
      `state.json` at the registered commit, builds the run, calls `handle`, and answers with the
      two documents to write and the `TaskLifecycleEvent`: `RESUMED` for the two returns and the
      arbiter's decision, `APPROVED`, and the event `TaskOutcomeLifecycleEvent` gives an outcome. It
      carries the birth facts and the interrupted-round denials from the tip's document. Each
      repository keeps its medium's steps as they stand in the four old methods: the range closing,
      the removal of consumed requests for the three outcome-clearing events, the restored
      `state.json` of an aborted outcome on the object medium, the no-op for `Unchanged`. A
      `Refused` maps to `ResumedWriteRefusedException` or `CheckpointApprovalRefusedException` with
      the WARN that exists, and writes nothing. Add `apply` to `PushBestEffortTaskRepository` and
      `PushBestEffortTaskLifecycleStore`. Add `TaskRun run(TaskState state)` to
      `A/ResumedBranch.java` and to `A/port/git/TaskRecord.java`, each a call of the record's
      constructor over what the type already holds (D17). Write `LifecycleWriteParitySpec` in `:adapters:git` on a real bare
      origin with the five scenarios of "A lifecycle write asks the task run what its event
      changes". Verify: that spec; `GitTaskRepositorySpec`, `GitObjectsTaskRepositorySpec` and their
      `ApproveCheckpoint`, `ResumeFrom` and `ConsumedRequest` siblings unchanged and green;
      `pitestVerifyAllKilled -PpitScope=` the three classes.
- [x] 9.1a Settle the kept box after the write (D20; FR17, NFR-R3). First assert the three
      premises of D20 as features, and stop and report under `.claude/rules/spec-mismatch.md` if
      the first or the second fails. In `ContainerRunSupportSpec`: a salvage over the kept box of
      a round that closed lands no commit and disposes the box. In `KeptGuardDenialsStepSpec`: a
      denials commit lands on a tip whose last commit is a resumed commit, a decision commit and
      an approval commit. In the same spec, under the marker of "A return does not record a closed
      round's denials again" (`sandbox/sandbox-egress`): a kept guard whose denial a closed round
      recorded yields no denials commit after a resumed commit and after a decision commit; it is
      red first. Make it green as D20 says ("What a kept guard is merged against"):
      `G/TipRecordedDenials.java` (`recorded(BranchTipSource source)`) and
      `bootstrap/src/main/java/com/github/oinsio/gnomish/app/ContainerTipReader.java:146-153`
      (`recordedIdentities`) add the identities of the round records of the task's history, through
      one walk extracted from `stateTouchingCommits` and `readStateAt` of
      `G/UsageHistoryWalker.java`, which then uses it too; the history is read only when the
      settlement found a box, and a history that cannot be listed leaves the identities of the
      tip. `TipRecordedDenialsSpec` gains the history rows, and `UsageHistoryWalker*Spec` stay
      unchanged and green. Then delete the five disposals before a lifecycle write:
      `A/ContainerResumeMechanics.java:76` (`resumeFrom`) and `:68` (`approveCheckpoint`),
      `A/TakeContainerResumeRunner.java:127` (`appendDecision`),
      `A/ContainerResumeOutcomes.java:101` (`resumeEscalated`) and `:134` (`resumePaused`). Remove
      the `beforeWrite` parameter of `approve` and `continuePause` in `A/CheckpointApproval.java`;
      `A/HostResumeMechanics.java` and `A/GitResumeContinuation.java` drop the no-op they pass.
      Give the three continuations that lack it the call of
      `ContainerResumePreparation.prepare(support, discardWork, position, taskId)`, with the
      position of the state they continue from, and hand its answer to the run where they pass
      `null` today: `TakeContainerResumeRunner.resumeDecided` (`:99-110`),
      `ContainerResumeOutcomes.resumeEscalated` and `ContainerResumeOutcomes.resumePaused`. The
      two that call it today keep it: `TakeContainerResumeRunner.resumeWithoutDecision` and
      `ContainerResumeOutcomes.resumeFromRecordedPosition`. Past the pipeline's end
      `A/ContainerResumePreparation.java:63-65` calls `support.disposeExistingEnvironment()` when
      the register names no interrupted verification, where it returns at once today (D20); add
      the features of "An approval of the last gate removes the kept box" to
      `ContainerResumeRoutingSpec` for `run --resume` and to `TakeContainerResumeRoutingSpec` for
      `take`, and to `ContainerResumeRoutingSpec` the feature of "A return after a round that did
      not close salvages its box": a return after a cannot-execute park whose kept box holds work
      the branch lacks lands the salvage commit above the resumed commit. Correct the javadoc of
      each site that says the box is disposed first, the `Kept in sync with` markers of
      `A/GitResumeContinuation.java:25-36` and `A/ContainerResumeOutcomes.java:18-29` included, to
      what D11 says stays in step. Add `KeptBoxSettlementBoundarySpec` to `:bootstrap` with
      the four files of D20, each asserted reached. Add the kill of D20 to the kill-point matrix:
      for a return with a reply, a return with none and an approval, kill after the lifecycle
      commit, run the pickup, and assert the three facts of NFR-R3. The recovery of these rows
      ends at the preparation and runs no round (D20, "Enforcement"). The decision and the
      approval extend their container rows of `TransitionKillPointSpec`; the return with none adds
      a container row to `ResumedKillPoints`, whose javadoc says host only today and is corrected
      to name that limit. Markers of the new scenarios
      of `sandbox/execution-environment`: "A continued task settles its kept box before its first
      round", "An approval of the last gate removes the kept box", "A return after a round that
      did not close salvages its box", "A refused event keeps the box", "A kill between the write
      and the settlement converges", "No step removes a kept box before a lifecycle write". Delete the markers of the
      two scenarios this change removes, in `ContainerRunSupportSpec` (`:306`) and
      `ContainerResumeRoutingSpec` (`:282`), and rewrite the features under them to the new
      order. `KeptGuardDenialsStepSpec` (`:133`) keeps its marker and asserts the new order: the
      denials commit above the commit that records the resume. Sweep, each hit and its fate in
      the report: `grep -rn "disposeExistingEnvironment\|beforeWrite" --include='*.java' */src/main`.
      Verify: the specs above by name, `ContainerResumeRoutingSpec`, `TakeContainerResumeRoutingSpec`,
      `ContainerResumeEscalationSpec`, `TipRecordedDenialsSpec`, `KeptGuardDenialsKillPointSpec`,
      and `TransitionKillPointSpec`, which runs `ApprovalKillPoints`, `DecisionKillPoints` and
      `ResumedKillPoints`; `pitestVerifyAllKilled -PpitScope=` the classes changed.
- [x] 9.2 Move the returns to `apply` (D8, D17 as amended). `A/EscalationResume.java:71-117`:
      `decide` and `land` become one method, `resume(TaskRepository repository,
      TaskOutcome.Escalated escalated, @Nullable String decision)`. It keeps its
      `PipelineMismatch` test, applies `ReturnWithReply` or `ReturnWithoutReply`, and switches
      over the answer with no `default`: `StillAsked` restates and throws
      `DecisionRequiredException`, `Applied` gives the `Resumption` from the applied run,
      `Unchanged` cannot arise for a return and throws `IllegalStateException`. Its callers
      follow: `A/GitResumeContinuation.java:107-110` and `A/ContainerResumeOutcomes.java:93-102`.
      No caller asks `handle`. `A/TakeDecisionResume.java:74-88`: the guard asks
      `TakeOutcomeMapper.parkReason` and throws the same `IllegalStateException` for any reason
      but `ESCALATION`; the switch over the report becomes a switch over the answer of `apply`,
      with `ReturnWithReply` when a reply is pending and `ReturnWithoutReply` otherwise, and the
      question of a re-park comes from `StillAsked`. A re-park writes nothing and touches no
      box, in either medium, because task 9.1a took the disposal out of the path to the write.
      `A/TakeDecisionResume.java:113-117`: `resumeReturned` applies `ReturnWithoutReply`.
      `A/TakeLoadedBranchRoutes.java:176-181`: `isEscalationDecision` keeps its outcome guard and
      asks `parkReason`. The callers below them follow: `resumeFrom` and `appendDecision` of
      `A/HostResumeMechanics.java` and `A/ContainerResumeMechanics.java`, `appendDecision` of
      `A/TakeResumeRunner.java` and `A/TakeContainerResumeRunner.java`, `continuePause` of
      `A/CheckpointApproval.java`. The premise feature of `TakeDecisionResumeSpec` is written and
      green: on every branch the lifecycle writers leave, `outcome` is `Escalated(report)` exactly
      when `lastEscalation` equals that report. Add a feature to `TakeContainerResumeRoutingSpec`
      with the marker of "A return that changes nothing keeps the box": a container task parked
      by a question and returned with no reply is parked again, no commit lands and the kept box
      is still present. Verify: `EscalationResumeSpec` and `RunTerminalDecisionsSpec` moved to
      `resume` over a repository double, with every row and expectation unchanged;
      `TakeDecisionResumeSpec`, `TakeLoadedBranchRoutesSpec`, `TakeResumeRoutingSpec`,
      `ResumeRoutingParitySpec`, `EscalationAsksHumanCharacterisationSpec` unchanged and green,
      `DecisionKillPoints` and `ResumedKillPoints` by name, and the scenario "The routing of a
      returned park reads the park reason from its one owner".
- [x] 9.3a Give the in-place run its lifecycle port in memory (D23; FR14, G2). No caller changes
      in this task, so the build stays green.
      - Add `A/port/LifecycleEvents.java` with `RunChange apply(String taskId, RunCommand command)`
        and move the javadoc contract of `apply` to it. `A/port/TaskRepository.java` extends it and
        no longer declares `apply` itself.
      - Add `A/port/LifecycleRefusal.java` with
        `static RuntimeException of(String taskId, TaskRun run, RunRefusal refusal, RunCommand command)`.
        Move the switch of the private `refusal` method of `G/LifecycleWrite.java` (lines 190-200)
        into it. `LifecycleWrite` calls it, and the WARN line of a refused approval stays in
        `G/CheckpointApprovalCheck.java`: split its `refused` into the line and the exception so
        that the line is written once, by `LifecycleWrite`, before the throw.
      - `adapters/src/main/java/com/github/oinsio/gnomish/adapter/engine/InMemoryAttemptPersistence.java`
        keeps the last state the medium recorded, through `persist`, `persistPending` and a
        package-private method the lifecycle write calls.
      - Add `InMemoryLifecycleEvents.java` in the same package, as D23 describes: built from the
        task context, the initial state and the `InMemoryAttemptPersistence`; `apply` builds the
        `TaskRun` from what the medium holds, asks `handle`, keeps an `Applied` answer and throws a
        refusal through `LifecycleRefusal.of`. An event that names another task than the one the
        port was built for is a wiring fault and throws `IllegalArgumentException`.
      - Add `InMemoryTaskRun.groovy` to
        `test-fixtures/src/main/groovy/com/github/oinsio/gnomish/domain/engine/fake/`: built from a
        task context and the fake `InMemoryAttemptPersistence` of that package, it answers an
        arbiter's decision with the applied run. Task 9.3 uses it in the doubles of `DecisionRound`.
      - Write `InMemoryLifecycleEventsSpec` in `:adapters` first: for each `RunCommand` the answer
        is the run's; an `apply` after a `persist` reads the persisted state; a second `apply`
        reads what the first kept; a refusal throws the exception `LifecycleRefusal.of` names and
        keeps nothing. Add to `LifecycleWriteParitySpec` that a refused event throws that same
        exception.
      - Write `LifecycleRefusalSpec` in `:application` (`app/port`): each `RunRefusal` maps to the
        exception the table of D12 names. It is the spec the scoped mutation run of
        `LifecycleRefusal` needs.
      Verify: `:adapters:test --tests 'InMemoryLifecycleEventsSpec' --tests 'InMemory*Spec'`;
      `LifecycleRefusalSpec`; `LifecycleWriteParitySpec`, `TransitionKillPointSpec`, which runs the
      rows of `ApprovalKillPoints`, and the scenarios "A refused event writes
      nothing" and "A stale approval refuses" unchanged and green;
      `:adapters:pitestVerifyAllKilled -PpitScope=com.github.oinsio.gnomish.adapter.engine.InMemory*`
      and the same for `LifecycleRefusal` in `:application` and `LifecycleWrite` in `:adapters:git`.
- [x] 9.3 Move the arbiter's decision (D17, D23). Consumers of the answer, each visited:
      - `D/engine/port/DecisionRound.java:68` becomes `TaskRun record(String taskId, Decision decision)`.
      - `D/engine/DecisionTransition.java` (`acted`, lines 160-168) drops `recorded.decided()` and
        `context.withDecision(decision)`, and answers `Next.Answered` with the context and the
        state of the returned run.
      - `A/DecisionLog.java` takes a `LifecycleEvents`. `record` applies `ArbiterDecided`, posts
        the note for `Applied` and returns its run, and throws `IllegalStateException` for
        `Unchanged` and `StillAsked`. Add `DecisionLog.unattached()`, whose `record` throws
        `IllegalStateException`.
      - `A/RunAssembly.java:197` and `ManualRunAssembly.withDecisionLog` take a `LifecycleEvents`.
      - `bootstrap/src/main/java/com/github/oinsio/gnomish/app/ConsultRound.java` holds a decision
        log that is never `null` and returns what it returns.
        `ExecutorAdapterSelector.java:150` hands it `DecisionLog.unattached()` when the assembly
        attached none.
      - `bootstrap/src/main/java/com/github/oinsio/gnomish/app/ManualRunDrive.java` (`driveInPlace`)
        attaches `withDecisionLog(new InMemoryLifecycleEvents(...), AdvisoryNote.NONE)` over the
        synthesized context, the initial state and `inPlacePersistence`.
      - `D/engine/port/NoArbiter.java` keeps its throw under the new signature.
      - Every double of the port that has no task branch answers through `InMemoryTaskRun` of
        task 9.3a: `DecisionTransitionSpecBase` (two doubles), `KillableArbiter`, and each other
        such hit of `grep -rln "implements DecisionRound\|new DecisionRound" --include='*.groovy' .`.
        A double that works on a real task branch has no memory to answer from. It answers
        through the lifecycle write itself, `store.apply(taskId, new RunCommand.ArbiterDecided(decision))`:
        `ArbiterResumePickup`, and the rows of `ArbiterKillPoints` and `ArbiterSnapshotKillPoints`.
      - A fixture that runs an arbiter attaches a decision log, because an unattached one now
        refuses: `PendingRoundResumeSpecBase` attaches the task repository of its medium, on both
        media, and `PlantedInstructionConsultSpecBase` attaches an `InMemoryLifecycleEvents`.
        `ExecutorVersionPinFlowSpec` moves from the four-argument `appendDecision` to `apply`.
      Sweep, each hit and its fate in the report:
      `grep -rnE "\.decided\(\)|withDecision\(" --include='*.java' domain/src/main application/src/main bootstrap/src/main adapters`,
      expected `TaskRun` alone for `decided()`, and for `withDecision` `TaskRun` and its
      declaration in `TaskContext`.
      Specs. Add `InPlaceArbiterDecisionSpec` in `:bootstrap` under the marker of "An in-place run
      continues in a visit the decision opened": an in-place run through the real assembly with
      an arbiter that decides, shown red with the attachment in `driveInPlace` removed. Rewrite
      the second feature of `ConsultRoundRecordSpec` ("with no repository attached, recording
      writes nothing") to the unattached log that refuses, under the marker of "A run with no
      decision log attached ends instead of continuing unrecorded", and put the marker of "A run
      on a task branch continues from the run its decision commit records" on the feature of
      `TransitionKillPointSpec` that runs the row of `ArbiterKillPoints` which continues after the
      decision commit. Update `DecisionLogWiringSpec`
      to the new parameter type. Verify: `DecisionTransition*Spec`, `DecisionRoundSpec`,
      `ConsultRound*Spec`, `DecisionLogWiringSpec`, `InPlaceArbiterDecisionSpec`,
      `TransitionKillPointSpec`, which runs the rows of `ArbiterKillPoints` and
      `ArbiterNoteKillPoints`, `TaskRunStateTableSpec` row 7;
      `PaidSmokeDecisionArbiterSpec` compiles unchanged.
- [x] 9.4 Move the approval (D17). `A/CheckpointApproval.java` (`approve`) applies `Approve` and
      returns the state of the answer; its callers `A/HostResumeMechanics.java`,
      `A/ContainerResumeMechanics.java` and `A/TakeLoadedBranchRoutes.java` (`resumeAtGate`) follow.
      A refused approval leaves the kept box in place (D20): add that feature to
      `ContainerResumeRoutingSpec` under the marker of "A refused event keeps the box".
      Verify: the scenarios "Approval is one commit past the gate", "Approval of a non-gate tip
      refuses" and "A stale approval refuses" unchanged and green; `ApprovalKillPoints` and
      `GateKillPoints` by name.
- [x] 9.5 Move the outcome (D17). `A/GitOutcomeRecorder.java:74-107` and
      `bootstrap/src/main/java/com/github/oinsio/gnomish/app/ContainerRunTermination.java:84,97,128` apply `End` with the recorded form of the outcome.
      Verify: `ParkKillPoints`, `FinishKillPoints`, `RunParkKillPointSpec`,
      `ContainerStateCommitKillPointSpec` by name; the scenarios "Park outcome and marker are one
      commit" and "The last escalation outlives the visit and drives no recovery" unchanged and green.
- [x] 9.6 Remove the old way (D12, D17; M7, M9, and the `OutcomeClearingTaskJson` half of M10: `RecordedTerminal` leaves in task 12.2). Delete `appendDecision`, `approveCheckpoint`,
      `resumeFrom` and `recordOutcome` from the port, both repositories and both decorators; delete
      `G/OutcomeClearingTaskJson.java` and the two refusal tests D17's table names,
      `ResumedWriteCheck.requireRecordedOutcome` and `CheckpointApprovalCheck.requireAdmitted`,
      keeping the log lines of `ResumedWriteCheck` and `CheckpointApprovalCheck`. Their subjects
      go with them: the feature "an approval whose state is itself at a gate refuses" on both
      media, and the "decision append" rows of `HostCheckDenialsPersistSpec` and
      `GitObjectsCheckDenialsLifecycleSpec`, whose property the resume row keeps. Make `resumed()`, `decided()` and
      `approved(PipelineDefinition)` of `D/engine/TaskState.java` package-private. Sweeps, each hit
      and its fate in the report:
      `grep -rnE "\.(resumed|decided)\(\)|\.approved\(" --include='*.java' application/src/main bootstrap/src/main adapters`;
      `grep -rn "appendDecision(\|approveCheckpoint(\|resumeFrom(\|recordOutcome(" --include='*.java' */src/main adapters`,
      expected only `ResumeMechanics` methods of those names, which take no state the caller
      computed. Add to `:bootstrap`: `LifecycleWriteBoundarySpec` (no file of
      `adapters/git/src/main` but `LifecycleWrite`, the mapper `state/TaskJsonMapper` and the document `state/TaskJsonDto`,
      whose withers carry the registered outcome unchanged, builds a `task.json` with an
      outcome; `.handle(` of a `TaskRun` appears in the production Java of every module in exactly two files,
      `LifecycleWrite` and `InMemoryLifecycleEvents`, each asserted reached, D23),
      `EscalationClassificationBoundarySpec` with the list of D12, and in
      `:application` `ReturnRuleParkReasonSpec` with the marker of "A kind that needs a reply parks
      as an escalation" and `ResumeDecisionGuardRuleSpec`. Rewrite `OutcomeConsumptionGateSpec` to
      the declarations alone, since no file outside `:domain` calls a transition after D20, and the class comment of `EscalationAsksHumanCharacterisationSpec`,
      which names the first form of D8. Rewrite the `Kept in sync with` marker of both
      repositories to what stays mirrored after D17. Verify: the new specs by name;
      `:bootstrap:test --tests '*BoundarySpec' --tests '*GateSpec'`.
- [x] 9.7 Refuse a reply at a gate in the task run (the state table's note of 2026-12-19; FR9, G5).
      Add `REPLY_AT_GATE` to `D/engine/RunRefusal.java`. `TaskRun.returnWithReply` answers
      `Refused(REPLY_AT_GATE)` when the position is `Position.AwaitingApproval`, before it reads
      the outcome. `A/port/LifecycleRefusal.java` throws it as a `ResumedWriteRefusedException`: with
      the outcome when the gate records one, and with the task alone when it records none,
      because the run refuses before it reads the outcome.
      `A/ResumeDecisionGuard.java` is unchanged. Specs first: a row of `TaskRunStateTableSpec`
      under the marker of "A reply at a gate is refused", for every recorded outcome at a gate;
      a row of `LifecycleRefusalSpec`; `ResumeDecisionGuardRuleSpec` loses its separate feature
      and its class comment for the pair at a gate, and asserts equality over every pair.
      `TaskRunSpec`: the answer table loses the row of a pause at its own gate, the row of
      `NOT_AN_ESCALATION` moves to a completed run, a row of `REPLY_AT_GATE` is added, and the
      closed list of refusals holds five values. `EscalationResumeSpec`: the row "a decision is
      scoped to the stage the gate names" goes, since that reply is now refused, and a feature
      takes its place: a decision on an escalation at a gate refuses the write, lands nothing
      and prints nothing. How a gate scopes a decision to its stage stays with
      `DecisionBuilderSpec`.
      Verify: those three specs by name, `InMemoryLifecycleEventsSpec`, `LifecycleWriteParitySpec`;
      `:domain:pitestVerifyAllKilled -PpitScope=com.github.oinsio.gnomish.domain.engine.TaskRun,com.github.oinsio.gnomish.domain.engine.RunRefusal`
      and `:application:pitestVerifyAllKilled -PpitScope=com.github.oinsio.gnomish.app.port.LifecycleRefusal`.
- [x] 9.8 Close the mapper's entry that still takes an outcome (D12, D17; M7). The four-argument
      `TaskJsonMapper.toDto(TaskRecord, TaskOutcome, EscalationReport, boolean)` has one production
      caller left, `createTask` of both repositories (`G/GitTaskRepository.java:135`,
      `G/GitObjectsTaskRepository.java:156`), which passes no outcome. Replace it with
      `TaskJsonMapper.birth(TaskRecord)`, which takes none, so that the only entry that maps an
      outcome is `toDto(TaskRecord, TaskRun)`. The specs of the mapper that pass an outcome move
      to that entry with a `TaskRun`. `LifecycleWriteBoundarySpec` drops its clause about an
      outcome argument other than `null`, because no such parameter is left. Sweep, each hit and
      its fate in the report: `grep -rn "TaskJsonMapper.toDto(" --include='*.java' --include='*.groovy' .`.
      Verify: `:adapters:git:test --tests 'TaskJson*Spec'`, `LifecycleWriteBoundarySpec`,
      `LifecycleWriteParitySpec`;
      `:adapters:git:pitestVerifyAllKilled -PpitScope=com.github.oinsio.gnomish.adapter.git.state.TaskJsonMapper`.

## 10. What the operator is told at a park

- [x] 10.1 Give `A/EscalationParkComment.java:44-47,88` the two sentences of D16 and UX3, chosen
      from the park reason and `TaskRun.replyRequired`, and `A/TakeDisposition.java:121-130` its new
      `ESCALATION` sentence (FR12). Correct the javadoc of
      `gnomish-plugin-api/src/main/java/com/github/oinsio/gnomish/app/port/tracker/ParkReason.java`
      and of `A/TakeEscalationExit.java:31-32` to the glossary entry Park reason. Verify: the two
      return-path scenarios of "Escalation parks and exits"; `EscalationParkCommentSpec`,
      `TakeEscalationExitSpec`, `TakeDecisionResumeSpec` and `ParkDeliveryNoteBudgetSpec`, each
      expected sentence read from the production constant and not retyped;
      `pitestVerifyAllKilled -PpitScope=` the two classes;
      `grep -rn "a human decision is needed" gnomish-plugin-api/src/main` empty.

## 11. Version 2 of the task branch format

- [x] 11.1 Raise the version of `task.json` and `state.json` to 2 (D3; FR4). The gate is called at
      `G/state/StateJsonMapper.java:86` and `G/state/TaskJsonMapper.java:62`; give the number one
      constant that both mappers write and gate by. Make `visit` required in `StateJsonDto` and in
      `StateAttemptDto`. Sweep the fixtures:
      `grep -rlE '"version": ?1' --include='*.json' --include='*.json'l --include='*.groovy' .` outside
      `build/` (33 files on 2026-12-18). Each becomes version 2 with a visit record, except the four
      contracts of `docs/adr/0016-json-contract-versioning.md`, which keep their own version, and
      `adapters/git/src/test/resources/legacy-state/`, which task 11.3 uses. List every file and
      its fate in the report. Verify: the scenarios "Unknown version refuses resume", "Unknown
      version refuses the inspection commands" and "A version 2 state file with no visit is
      unreadable", by the names of their specs. The module's whole `test` and the scoped mutation
      run of this task's classes are run in task 11.2: until the legacy read is deleted, the
      features of `StateLegacyReadSpec` and the rows of `BranchTipFactsReaderSpec` for "A legacy
      tip with a decision and no round is Answered" read a format this task made unreadable.
- [x] 11.2 Delete the legacy read (D3, D4; G6). `G/state/StateJsonMapper.java`: `legacyRounds` and
      every branch on an absent `visit`. `G/BranchTipFactsReader.java`: the legacy arm of the
      opening. `StateLegacyReadSpec`: the whole spec, its fixtures kept for task 11.3. `VisitRecordBoundarySpec`: both exemptions. The features and markers of the scenarios
      the delta no longer holds: "A legacy state after a pass starts the next stage clean", "A
      legacy state mid-visit keeps its rounds", "The previous release reads a state that carries the
      visit" and "A legacy tip with a decision and no round is Answered". Sweep
      `grep -rn "UNRECORDED" --include='*.java' */src/main adapters`: keep the constant only where an
      absent or unreadable state envelope needs it, and give the reason for each hit. Verify: M5
      and M8 as greps; `./gradlew checkSpecContract` reports no dangling marker;
      `VisitRecordBoundarySpec`, `StateVisitWireSpec`, `BranchTipFactsReaderSpec`; `:adapters:git:test`
      whole, and `:adapters:git:pitestVerifyAllKilled -PpitScope=` the classes tasks 11.1 and 11.2
      changed, for both tasks.
- [x] 11.3 Prove the move from 0.1.0 (FR13, NFR-R2, UX2). Write `VersionOneBranchMigrationSpec` in
      `:bootstrap` on a real bare origin, with a version 1 branch built from
      `adapters/git/src/test/resources/legacy-state/`. A pickup parks the task once with the
      `UnsupportedVersion` diagnosis and runs no round. Then the steps of the section "The task
      branch format is version 2" of `docs/releases/v0.2.0.md` are applied as written, and the
      next pickup starts the task at its first stage in visit 1. If a step of the notes does not
      do that, correct the notes to the steps the spec proves. Copy the diagnosis into the notes
      from `BranchShapeDiagnosis`. Add a branch delivered under 0.1.0, its register at the cleanup
      commit, with the marker of "A delivered branch of release 0.1.0 stays Delivered": a pickup
      and the list of `gnomish status` read it as `Delivered` and no commit lands. On the same
      branch record as features what `gnomish status` and `gnomish usage` print. `usage` refuses
      before it walks the history, with exit code 1 as before this change, because
      `TaskHistory.of` reads `task.json` through the version gate first (`G/TaskHistory.java:69`).
      Record also what the re-drive of a finish that never reached the tracker does
      (`G/DeliveredBranchReader.java:89-91` reads the `Completed` commit behind the version
      gate): after task 11.6 it parks once, under the marker of "A delivered task whose record
      cannot be read parks once". This task is checked after task 11.6. The notes say today "A task that was delivered before the upgrade
      is not affected": replace that sentence with what the features prove. Verify: the three
      last scenarios of "State-file JSON contract v1" carry their markers in that spec.
- [x] 11.4 Name the state file once in a `Corrupt` diagnosis (UX2). A version 2 state with no
      visit is diagnosed today as "state.json: state.json: visit is missing":
      `MalformedStateFileException` puts the file name before its detail, and
      `D/branch/BranchShapeClassifier.java:142` puts it before every unreadable reason. The
      classifier stays the one place that names the file. Give `MalformedStateFileException` an
      accessor for its detail, and make `faultOf` of `G/BranchTipFactsReader.java:162-167` carry
      that detail for this exception, and the message as today for every other failure. The
      exception's own message keeps the file name for its other readers. Sweep:
      `grep -rn "new MalformedStateFileException(" --include='*.java' .`, nine sites on
      2026-12-19, each read through the reader. Spec first: a feature of `BranchTipFactsReaderSpec`
      that a malformed state classifies to a diagnosis naming the file exactly once. Task 11.3
      copies the diagnosis into the release notes after this task. Verify: that spec by name;
      `:adapters:git:pitestVerifyAllKilled -PpitScope=com.github.oinsio.gnomish.adapter.git.BranchTipFactsReader,com.github.oinsio.gnomish.adapter.git.state.MalformedStateFileException`.
- [x] 11.4a Name the state file once for every kind of unreadable state (UX2). Task 11.4 covered
      one kind. A file that does not parse, or does not bind, is still diagnosed as "state.json:
      state.json: malformed JSON": `G/state/StateFileVersionGate.java` (lines 73 and 84) throws
      an `UncheckedIOException` whose message starts with the file name, and `faultOf` of
      `G/BranchTipFactsReader.java` passes that message on. The reader must not cut the name off
      the text, because that would be a second place that knows the message's form. Add the role
      interface `StateFileFault` in `G/state/` with `String detail()`, the fault without the
      file name. `MalformedStateFileException` implements it. The gate throws
      `UnparsedStateFileException`, a subclass of `UncheckedIOException` that implements it too,
      so that every `catch (UncheckedIOException ...)` of today keeps working and every message
      keeps its file name for a log. `faultOf` carries `detail()` for a `StateFileFault` and the
      message for any other failure. Sweep, each hit and its fate in the report: every exception
      that can reach `faultOf`, with its message, found from the `try` blocks of
      `BranchTipFactsReader` and `grep -rn "catch (UncheckedIOException" --include='*.java' adapters/git/src/main bootstrap/src/main application/src/main`.
      A failure whose message names the file and is no `StateFileFault` becomes one. Spec first:
      the feature of `BranchTipFactsReaderSpec` about the safe reason becomes a table over every
      kind of failure (malformed JSON, failed bind, a refused field) for `task.json` and
      `state.json`, and asserts that the reason carries no file name and that the diagnosis of
      the classified shape names the file exactly once. Task 11.3 copies diagnoses into the
      release notes after this task. Verify: that spec by name, and the specs of the two mappers that read
      through the gate (`TaskJson*Spec`, `StateJson*Spec`);
      `:adapters:git:pitestVerifyAllKilled -PpitScope=com.github.oinsio.gnomish.adapter.git.BranchTipFactsReader,com.github.oinsio.gnomish.adapter.git.state.StateFileVersionGate,com.github.oinsio.gnomish.adapter.git.state.UnparsedStateFileException,com.github.oinsio.gnomish.adapter.git.state.MalformedStateFileException`.
- [x] 11.6 Answer for the record behind a delivered tip (D3 as amended 2026-12-20, D12; NFR-R2,
      UX2). Consumers of the answer, each visited: the port
      `A/port/git/TaskBranchGit.java:147`, which returns the sealed `DeliveredRecord` in
      `app.port.git` (the record, or the `BranchShape` of the file that could not be read);
      `G/GitTaskBranches.java:151` with `G/DeliveredBranchReader.java`, which maps a refusal of
      the version gate and a file that does not parse through the fault mapping
      `BranchTipFactsReader` uses and the classifier's naming of the file, shared and not copied;
      the decorator `A/serve/RemoteOutageSignalingTaskBranchGit.java:103`;
      `A/TakeReconcileFinish.java:73`, which throws `BranchQuarantineException` for the
      unreadable arm; `A/CompletedResume.java:51`, for `GitResumeRunner.java:123` and
      `ContainerResumeRunner.java:124`, which refuses as `StatusCommand` refuses a tip of that
      shape. Give `BranchQuarantineReport` a form for a delivered task, beside `ofViolation`: it
      says that the task was delivered, that only its finish in the tracker is owed, and gives
      the diagnosis. Sweep, each hit and its fate in the report:
      `grep -rn "readDelivered(" --include='*.java' --include='*.groovy' .`. Specs first: in
      `VersionOneBranchInspectionSpec` the three pickups that end in the abort fuse become one
      pickup that parks, under the marker of "A delivered task whose record cannot be read parks
      once", with a second feature for a completed commit whose `state.json` does not parse;
      a feature that `run --resume` of that branch refuses with the diagnosis and writes
      nothing; the specs of `DeliveredBranchReader` and `TakeReconcileFinish` for both arms.
      Rewrite the paragraph "One case needs a hand" of `docs/releases/v0.2.0.md` to what the
      spec proves. Verify: those specs by name; `:application:pitestVerifyAllKilled -PpitScope=`
      and `:adapters:git:pitestVerifyAllKilled -PpitScope=` the classes changed.
- [x] 11.5 Remove the state with no visit (D3; FR4, G6). After task 11.2 no production code builds
      a `TaskState` without a visit: the two shorter constructors of `D/engine/TaskState.java`
      (lines 81 and 105), which fill in `StageVisit.UNRECORDED`, are called by specs alone, about
      140 sites in 117 Groovy files on 2026-12-20. A state the mapper refuses to write is then a
      state only a spec can make. Delete both constructors and `StageVisit.UNRECORDED`, so that a
      visit number is always positive. `VisitOpening.UNRECORDED` stays for its one reader,
      `BranchTipFacts`, when the state envelope is absent or unreadable; its arms in
      `G/state/StateJsonMapper.java` (lines 242 and 252) go if nothing can reach them. The specs
      take their state from the fixture owner in `:test-fixtures`,
      `domain/engine/fake/StartStates.groovy`: add to it the forms the sites need (a state at a
      stage with given attempts and rounds, in visit 1), each built through `TaskState.atStart`
      and the state's own transitions, and no site spells a visit itself unless the visit is its
      subject. Sweeps, each hit and its fate in the report:
      `grep -rn "UNRECORDED" --include='*.java' domain adapters application bootstrap | grep -v OperatorEvent`
      and `grep -rln "new TaskState(" --include='*.groovy' .`. Verify:
      `./gradlew compileTestGroovy` in every module; the specs of `TaskState`, `StageVisit` and
      `StateJsonMapper` by name;
      `:domain:pitestVerifyAllKilled -PpitScope=com.github.oinsio.gnomish.domain.engine.TaskState,com.github.oinsio.gnomish.domain.engine.StageVisit`
      and the same for `StateJsonMapper` in `:adapters:git`. The specs that only changed how they
      build a state are proven by the final gate of group 14.

## 12. The run state

- [x] 12.1 Add the sealed `RunState` to `D/engine/` with the seven values of D19 and
      `TaskRun.runState()`; give `B/BranchShape.java` the variant `Run(RunState)` in place of
      `Created`, `InProgress`, `AwaitingApproval`, `Parked`, `Answered` and `CompletedUncleaned`,
      and answer its six queries (`recoveryOwner`, `disposition`, `tipCarriesState`,
      `forwardedByBranchPass`, `label`, `isClean`) for `Run` from the run state, `Aborted` as
      `Parked` (D19; FR15, FR16, G8). `B/BranchTipFacts.java` carries `Optional<TaskRun> run` in
      place of `recordedOutcome`, `recordedPosition`, `roundsRecorded` and `visitOpening`;
      `B/RecordedTerminal.java` is deleted; `B/BranchShapeClassifier.java` asks the run, keeps
      "`task.json` and no `state.json` is `Run(Created)`", and names the foreign range by the three
      run states of D19; `G/BranchTipFactsReader.java` builds the run through
      `StateJsonMapper.fromDto` and `TaskJsonMapper.fromDto`, then `TaskRecord.run`. Write
      `RunStateSpec` in `:domain` first, one feature per value and per boundary between two values.
      Two of the boundaries are the state right after `recordPassAndAdvance` and the state right
      after `approved`: rounds of the closed visit only, and the answer `InProgress` (D19), with
      the marker of "A run that just advanced or was just approved is InProgress". The run state is
      asked of the state as recorded, before `startOfStage`. Add to `BranchTipFactsReaderSpec` a
      `state.json` that reads as a document and fails the mapping to the domain: the state
      envelope is unreadable and the classifier answers `Corrupt` (D19). Rewrite the property spec
      of the classifier over the new facts. Verify: the scenarios of "Total branch-shape
      classification" and of "A resumable shape is judged from the recorded visit opening", the
      new ones with their markers; `pitestVerifyAllKilled -PpitScope=` the classes of this task.
      The main code of `:application` and `:adapters:git` does not compile between this task and
      12.2, and `:test-fixtures` depends on both. So this task runs its specs by name outside
      Gradle, and the Gradle run of those specs and the PIT run over the classes of this task
      belong to 12.2.
- [x] 12.1a Classify an outcome recorded without a state file as `Unknown` (D19 as amended
      2026-12-20; FR15, NFR-R1). `B/BranchTipFacts.java` gains `boolean taskRecordsOutcome`;
      `G/BranchTipFactsReader.java` (`factsFrom`) sets it from the parsed `TaskRecord.outcome()`,
      false when `task.json` is absent or unreadable. `B/BranchShapeClassifier.java` (`readable`)
      answers, for no run and an absent `state.json`,
      `Unknown("task.json records an outcome without state.json")` when the fact is true and
      `Run(Created)` otherwise. The arm for parsed envelopes with no run stays. Bring back the
      classifier feature for a `task.json` with an outcome and no `state.json`, one row per
      outcome, with the marker of "An outcome recorded without a state file is Unknown". Keep
      the feature task 12.1 rewrote for a `state.json` with no round. Add the fact to the
      generator of the property spec. Verify with 12.2: the classifier's specs and
      `BranchTipFactsReaderSpec` by name, PIT over the two classes.
- [x] 12.2 Move every reader (D19). The compiler names each switch. The switches:
      `G/GitOperatorAdmission.java:110-113` (an `Aborted` run takes the step of a `Parked` one, and
      its line is the sentence of D19), `A/TakeDispositionResume.java:80-101`,
      `A/ClaimlessDeliveredCleanup.java:152-157`, `A/branch/BranchShapeDiagnosis.java:34-57`,
      `A/branch/BranchRepairLog.java:76-87`. The `instanceof` tests, which it does not name:
      `A/DeliveredCleanup.java:129,136`, `A/ContainerResumeRunner.java:123`,
      `A/GitResumeRunner.java:110`, `A/TakeWorkRouter.java:53`, `A/branch/ForeignRangeGate.java:39`,
      `A/branch/BranchQuarantineReport.java:92-102`, `G/ForeignRangeRetreat.java:77`. The
      javadoc of `A/port/git/BranchStateResult.java:37` links `BranchShape.Created` and is
      rewritten to the run state. `A/branch/BranchRecoveryFailedException.java:36` names the
      shape by `label()`, not by the simple class name, which would print "Run" for every run
      state. `BranchShapeOwnerSpec` in `:bootstrap` lists the eight shape names and asserts
      that `RunState` is sealed over its seven names and that no switch over it in production
      code has a `default`. The glossary entry "Awaiting approval" names
      `RunState.AwaitingApproval`. `AdmissionLine` gains the sentence of D19 for an aborted run.
      The line numbers in this task are approximate; the class and the construct name the site.
      Sweep
      `grep -rn "BranchShape\." --include='*.java' */src/main adapters` and give each hit its fate.
      Replace the ordered `if` chain of `A/TakeLoadedBranchRoutes.java` (`route`) by a switch over
      the run state with no `default`; the owed tracker write stays a test of the run inside the
      arms. Verify: the scenario "A pickup routes a readable run by its state with no catch-all";
      `TakeLoadedBranchRoutesSpec`, `TakeShapeRoutingSpec`, `TakeResumeRoutingSpec`,
      `ResumeRoutingParitySpec`, `TaskListRendererSpec`, the admission specs; the kill-point matrix
      specs by name. Then, once the main code compiles again, the specs of tasks 12.1 and
      12.1a through Gradle by name, and `pitestVerifyAllKilled -PpitScope=` the classes of
      12.1, 12.1a and this task.
- [x] 12.3 Write `RunStateIdentitySpec` in `:bootstrap` on a real bare origin with the marker of
      "The classifier and a resume read one run": for a branch in each run state, the state the
      classifier reports equals `runState()` of the run a resume loads. Add the scenario "An
      aborted outcome is Aborted" to the classifier's spec. Verify: both specs by name.

## 13. Boxes the operator can see and remove

- [x] 13.1 Make a disposal answer what it left (D22; FR21). Add the sealed `Disposal` (`Gone`,
      `Left` with the objects that still exist) beside
      `sandbox/docker/src/main/java/com/github/oinsio/gnomish/sandbox/environment/ContainerEnvironmentDisposal.java`.
      `dispose(BoxName)` returns it, judged by what the runtime lists for the box after the four
      steps, and writes the INFO line `disposed` only for `Gone`. Its callers follow.
      `ContainerTaskExecutionEnvironment.java:180` and `KeptBox.java:135` report `Left` in one
      coded warning with the next free `OperatorEvent` code, naming the task key and the objects
      left. `SandboxLifecycleActions.java:62-67` takes the answer per box of the key and loses its
      own read-back (`gone`, and the read after the key disposal); a `Left` becomes the verdict a
      refused removal has today. The port method `TaskEnvironmentDisposal.dispose(String)` keeps
      its signature and delegates. Add `BoxDisposalOwnerSpec` to `:bootstrap` with the list of
      D12, each file asserted reached. Sweep, each hit and its fate in the report:
      `grep -rn "removeContainer(\|removeVolume(\|removeNetwork(\|ContainerEnvironmentDisposal(" --include='*.java' */src/main sandbox`.
      Markers: "A disposal that left an object is not reported as disposed", "A repeated
      disposal of a box that is gone answers gone"; "A removal by the operator that left an
      object says so and fails" is written with task 13.3. Verify: the specs of the three callers and
      the sweep's action specs by name, the scenario "A refused removal is not reported as a
      removal" unchanged and green, and
      `:sandbox:docker:pitestVerifyAllKilled -PpitScope=<the classes changed>`.
      As built (D22, "As built by task 13.1"): the warning is `[GF224]` and has one writer,
      `disposeReporting`; the sweep takes the role interface `KeyDisposal`; the allowlist of
      `BoxDisposalOwnerSpec` holds `DockerCommands`, `SandboxLifecycleActions` and
      `SalvageHelperCommands` beside the owner. The markers of "A box the runtime could not
      list is not reported as gone" and "A sweep that finds no box of a key reports no
      disposal" are added with task 13.2, on the features task 13.1 wrote for them.
- [x] 13.2 Build the box inventory (D21; FR18, FR19, FR20). In `:application`, in the package of
      the sandbox run ports: `InventoriedBox`, `BoxCondition`, the sealed `BoxScope` with its one
      factory, `BoxSelection`, `BoxRemovalReport`, and the port `BoxInventory` with
      `list(BoxSelection)`, `preview(BoxSelection)` and `remove(BoxSelection)`. In
      `:sandbox:docker`: its implementation over `KeptBoxes.find`, with a selector form for every
      factory object of the host, of any key and any project; `StampSelector` has
      `StampSelector(String environmentKey, @Nullable String projectId)` today. The age is read
      from the runtime's timestamps, as `SandboxLifecycleAging` reads it. The removal reads each
      box's condition when its turn comes, stops a running container through `KeptBox.stop`,
      reads each guard through `SweptGuardRead`, and removes through the owner of task 13.1. The
      glossary entries of D10 are written; check them against the names as built. Markers of
      every scenario of "The operator can list every box the factory left on a host", "The
      operator can remove whole boxes", "A running box is removed only when the operator
      includes it" and "The operator's removal reads the guard first", but the two the command
      owns in task 13.3. Add the two markers task 13.1 left for this task (see 13.1). One spec on a real container runtime creates the boxes of two project
      identities, removes one project, and asserts that the other project's objects are all
      still there. Verify: the new specs by name. `scripts/linux-specs.sh` mounts no socket of
      the container runtime, so that spec runs on macOS here and on Linux first in CI; its
      subject is the runtime, whose daemon is the same Linux one on both.
- [x] 13.2a Three corrections the review of task 13.2 found (D21, "As built by task 13.2"; FR18,
      FR19, FR21, UX5). First, the one owner of "is the object still there".
      `SandboxLifecycleActions.stillExists(ListedDockerObject)` answers from a listing by the
      object's own name and kind, and an unanswered or refused listing means it is still there.
      Its consumers, each visited: `SandboxLifecycleDecision.java:184` (`skipUnreadable`, which
      now gives a verdict when the runtime is down), `BoxReading.java:89` (`container`),
      `BoxRemoval.java:77` (`stillThere`). Sweep
      `grep -rn "inspectExists(" --include='*.java' sandbox/docker/src/main`: no reader but the
      owner decides "gone" from it. Second, the scope of a stamped object outside a box.
      `BoxScope.coversUnrecognized()` is replaced by a question that takes the project identity
      and the task key the object's labels carry, each or both absent: `OneTask` and
      `WholeProject` cover the object when its labels place it in them, `WholeHost` covers every
      object. `DockerBoxInventory.selected` asks it. Third, one parse of an object's name into a
      box: `KeptBoxes.find`, `BoxGrouping.boxOf` and `SweptGuardRead.guardBox` (found while
      building) call `BoxObjectName.parse` beside `BoxName`, and the list of the four prefixes
      is held once. Markers: "A stamped object outside a box goes with
      its project", "A container whose state cannot be read counts as running". Verify: the
      specs of `BoxReading`, `BoxRemoval`, `DockerBoxInventory`, `BoxScope`, `KeptBoxes`,
      `BoxGrouping` and `SandboxLifecycleUnreadableObjectSpec` by name; `BoxInventoryRuntimeSpec`;
      PIT over the classes changed.
- [x] 13.3 Add the `boxes` command (D21; FR18, FR19, FR22, UX5). It is answered with no project
      directory resolved, through `ConfigurationTarget` `NONE` as `executor` is (as built; the
      first text named `VersionCommand`). Code 4 is returned for `BoxesLeftException` alone
      (task 14.3c moves the row into the one mapper), and the spec of the mapper carries the marker of "Code 4 is a box removal that left an
      object" (`cli/manual-run`). `gnomish boxes` prints the inventory through
      `ConsoleIO.print`, one row per box. `gnomish boxes rm` takes `--task`, `--project`, `--all`,
      `--older-than`, `--include-running` and `--dry-run`; the listing takes `--task`,
      `--project` and `--older-than`. An unknown option, no scope and two scopes that do not
      narrow each other are usage errors, exit 2. Exit 0 for a removal that left nothing, for a
      scope that matched nothing and for a dry run, 8 for a container runtime that cannot be
      reached, 4 when an object was left. With `--json` both print one document through
      `ConsoleIO.printMachine`: add `BoxInventoryJsonMapper` and `BoxRemovalJsonMapper` with the
      reference files `box-inventory-v1.reference.json` and `box-removal-v1.reference.json`,
      each mapper spec asserting its sample byte for byte, and a round-trip spec for the four
      result words and the three conditions over `values()`. Markers of "The inventory needs no
      project directory", "A scope is exactly one" and the three scenarios of "The box inventory
      and the removal report have a machine-readable form". Verify: the command's and the
      mappers' specs by name, `ConsoleOwnerGateSpec`, `UntrustedTextGateSpec`,
      `LogContractGateSpec` and `ApplicationBeanInventorySpec` by name.

## 14. Final gate

- [x] 14.1 Run the success metrics M1 to M5 and M7 to M13 of `proposal.md` as greps and record
      the output in the report.
- [x] 14.2 Confirm NFR-O1: run the `gnomish status` and `gnomish usage` specs that render recorded
      fixture branches. The expected outputs this change edits are the return-path sentence of UX3
      and the word `Aborted` of UX4; list every renderer fixture in
      `git diff main --stat -- '*Renderer*Spec*'` with its reason.
- [x] 14.3 `openspec validate model-task-run-aggregate --strict`,
      `scripts/check-merged-specs.sh model-task-run-aggregate` and `./gradlew checkSpecContract`.
- [x] 14.3a Take the breaking bump of the plugin API (D24; FR13). Set `version = '0.22.0'` in
      `gnomish-plugin-api/build.gradle` and bring its comment in line: 0.22.0 of
      `model-task-run-aggregate`, D24, is the twentieth BREAKING move. Run
      `./gradlew :gnomish-plugin-api:updateApiCompatibilityBaseline`. Check the row of 0.22.0 in
      `gnomish-plugin-api/README.md`, "Versioning", against
      `gnomish-plugin-api/build/reports/japicmp/api-compatibility.txt` as it stood before the
      baseline moved, and correct the row where a removed member is missing. Sweep
      `grep -rn "0\.21\.0" --include='*.gradle' --include='*.md' --exclude-dir=build --exclude-dir=archive .`:
      the README row of 0.21.0 is the one line left. Verify:
      `./gradlew :gnomish-plugin-api:japicmpApiGate` green.
- [x] 14.3b Write the spec that shows the defect first (D21, "The exit code of a failure has
      one owner"). A spec on the packaged application, beside `TakeExitCodeE2eSpec`, runs
      `gnomish take` to an escalation park and asserts exit 10. It is expected red before task
      14.3c: record the code it got in the report. If it is green, stop and report, since the
      premise of 14.3c is then refuted.
- [x] 14.3c One mapper for every exit code (D21, same section; FR19, UX5). `RunExitCodeMapper`
      gains three rows: `TakeExitCodeException` and `ServeExitCodeException` give the code they
      carry, `BoxesLeftException` gives 4. Delete `BoxesLeftExitCodeMapper`,
      `TakeExitCodeExceptionMapper`, `ServeExitCodeExceptionMapper`,
      `SingleExceptionExitCodeMapper` and their specs, and move their cases into
      `RunExitCodeMapperSpec`, the marker of "Code 4 is a box removal that left an object"
      included. The javadoc of `RunExitCodeMapper` says what Boot does: it asks the mappers in
      registration order, keeps the first code that is not 0 and reads no `@Order`, which is why
      one mapper exists. Add an architecture spec in `:bootstrap`, `ExitCodeMapperOwnerSpec`: a
      scan of every module's `src/main` finds `implements ExitCodeExceptionMapper` in
      `RunExitCodeMapper.java` alone and asserts it reached that file. Sweep
      `grep -rln "ExitCodeExceptionMapper" --include='*.java' --exclude-dir=build . | grep /src/main/`
      names `RunExitCodeMapper.java` alone, and
      `grep -rn "highest" --include='*ExitCode*.java' --exclude-dir=build .` returns no line.
      Bring the exit code row of `boxes rm` in `docs/guides/operator-guide-run.md` in line if it
      names a mapper. Verify: `RunExitCodeMapperSpec`, `ExitCodeMapperOwnerSpec`,
      `ApplicationBeanInventorySpec`, the spec of 14.3b now green, `ExitCodeMatrixSpec`,
      `ParkExitCodeSpec` and `TakeExitCodeE2eSpec` by name; PIT over `RunExitCodeMapper`.
- [x] 14.4 Run the kill-point matrix specs by name, then the root `./gradlew check` (NFR-R1, M6).
- [x] 14.5 Recommend a commit message from the diff; do not commit.

## Operator follow-up

None. This change edits no file under `.claude/` or `.gnomish/`.
