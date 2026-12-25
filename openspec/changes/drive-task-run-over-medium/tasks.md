# Tasks: drive-task-run-over-medium

Traceability: FR, NFR, UX and M IDs from `proposal.md`; decisions D1 to D17 from `design.md`.
This change starts after `fix-torn-pair-read`, `answer-git-questions-once`,
`refuse-task-with-gone-branch`, `own-sandbox-box`, `answer-tracker-calls-once`,
`unify-run-ending` and `single-entry-task-run` are archived. `model-branch-register-pair`
comes after it. Every task that changes a signature quotes the signature the design expects.
If the code differs, stop and correct the design through `/opsx:update` first.

Three questions wait for the owner: Q1 (the fence of a park in container mode, row 1 of the
proposal), Q3 (what a stale worktree with work of its own ends as, row 7) and Q5 (a worktree of
an older build with uncommitted files, row 7). Group 4 does not start before Q1 is answered,
and group 8 not before Q3 and Q5.

TDD per `.claude/rules/testing.md`: every task's spec is written red first, and every scenario
of the deltas gets its marker `// Scenario: <spec-id> / <title>` with the test that exercises
it. Per-task verification follows `.claude/rules/verification-scope.md`: the named specs, the
compile of the touched modules, Spotless, and `pitestVerifyAllKilled -PpitScope=<the task's
classes>`. The root `check` runs once, in group 11. A red spec stays in the tree under Spock's
`@PendingFeature(reason = "drive-task-run-over-medium task <n>: ...")`, where `<n>` is the
task that turns it green. It is never put under `@Ignore`.

Architecture specs that exist (D17). A task that deletes, renames or unwires a file searches
`BT/architecture/` for the file's name in the same step, edits every spec that names it, and
runs those specs. The tasks below name the specs the table of D17 lists. A spec the search
finds and the table lacks is edited the same way, and the task report names it.

Order. No task needs a type, a method or a signature that a later task builds. A task that
finds it does stops, and the order is corrected through `/opsx:update`.

Git is a real repository in a temporary directory with a bare origin beside it. A box run uses
the scripted fixture of `ContainerResumeSpecBase`, and the container specs that exist use real
docker as they do today. The tracker is the in-memory tracker. No task makes a request to a
remote service.

Path prefixes are those of `design.md`, with `AT`, `AGT` and `BT` for the test trees of
`application`, `adapters/git` and `bootstrap`, and `TF` for
`test-fixtures/src/main/groovy/com/github/oinsio/gnomish`.

## 0. Read the code the siblings left (D1 to D17)

- [ ] 0.1 (D1, D2, D7) Read the six sequences and their callers as the seven siblings left
      them: the files of the context table of `design.md`, `A/OpenedRun.java`,
      `A/ResumeMechanics.java`, `A/ResumeEntry.java`, `AG/ResumeOpener.java`, the engine's
      entry in `D/engine/Engine.java` and `D/engine/RunEnding.java`. Write the current line
      numbers and signatures into a report. Correct the tables of the design through
      `/opsx:update` where a class, a method or an order differs.
- [ ] 0.2 (D4, D5, D6, D17) Run the caller greps of the design again and compare with its
      lists: `GitOutcomeRecorder\.`, `reconcileRemote(`, `fenceParkDelivery(`,
      `pushClosingBestEffort(`, `new RevocationHandler(`, `termination\.`, `leftovers\.`,
      `settlement\.`, `reader\.` in `B/ContainerRunSupport.java`, `DeliveredCleanup\.(host|container)(`.
      A caller the design does not name is a finding against the decision: stop and update it.
      Search `BT/architecture/` for every file name of M1 and for `ManualRunDrive`,
      `ContainerRunSupport`, `ContainerResumeRunner` and `TaskBranchGit`, and correct the table
      of D17.
- [ ] 0.3 (Impact) Confirm that no type this change edits is exposed by `gnomish-plugin-api`:
      `grep -rn "TaskBranchGit\|TaskGit\|SandboxRunSupport\|TakeResult" gnomish-plugin-api/src/main`.
      If one is, stop: the change then needs a version decision.
- [ ] 0.4 (Impact) List every active change under `openspec/changes/` whose tasks edit a file
      this change deletes or rewrites (`grep -rln` over their `tasks.md` for the file names of
      M1). Report the list. For `model-task-coordination`, state which of the two is applied
      first and which starts with `/opsx:update`.
- [ ] 0.5 (Q1, Q3, Q5) Record the owner's answers to Q1, Q3 and Q5. If Q3 is answered with
      row 7, write the layered delta of "Exit codes by outcome family" of `cli/manual-run`
      through `/opsx:update`: the text of `single-entry-task-run`, with code 7 named also for a
      worktree a resume refuses to stage from. If Q1 is answered with (b), remove row 1, FR9
      and the modified fence requirement through `/opsx:update`. If Q5 is answered with (b),
      remove part (b) of row 7 and the scenario "A worktree of an older build with uncommitted
      files is refused" through `/opsx:update`.

## 1. Measurement first: the six paths as they are (NFR-R2, FR20, NFR-R3, NFR-O1, NFR-O2, NFR-P1, M8, M11, D9, D10, D13)

Each spec of this group is run on the code as it is. A feature that passes is a
characterisation and carries no mark. A feature that asserts a row of "What an operator sees
change" fails today and carries `@PendingFeature` with the task that turns it. A consequence
that its spec does not show ends that part of the work: record it and correct the proposal
through `/opsx:update`.

The specs of tasks 1.2 to 1.7 are the proof of FR20, NFR-O1, NFR-O2 and NFR-P1 (design D9).
Each feature asserts the whole trace. After group 4 a feature differs from its first version
only when it names the row of the proposal that turns it.

- [ ] 1.1 (NFR-R2, FR20, NFR-O1, NFR-O2, NFR-P1) Add the fixture `TF/app/RunPathTrace.groovy`.
      For one run it records, in order: every commit that lands on the task branch (subject,
      changed paths, the owed mark of `task.json`), every move of the register, every call of
      the in-memory tracker, every call to the bare origin (a read of refs or a push), every
      coded log line with its level, every stop or disposal of a box, and the exit code of
      the command. Verify with `BT/app/RunPathTraceSpec.groovy` on one host take.
- [ ] 1.2 (NFR-R2, FR20) `BT/app/drive/ManualHostFreshPathSpec.groovy`: `run` on a host
      worktree. Features: a completed run, an escalation, a manual checkpoint, an abort. Each
      asserts the whole trace.
- [ ] 1.3 (NFR-R2, FR20) `BT/app/drive/ManualHostResumePathSpec.groovy`: `run --resume` on a
      host worktree, the same four endings.
- [ ] 1.4 (NFR-R2, FR20) `BT/app/drive/ManualBoxPathSpec.groovy`: `run` and `run --resume` in
      a box, the same four endings, a failure out of the engine, and a refused description.
- [ ] 1.5 (NFR-R2, FR20) `BT/app/drive/TakeHostPathSpec.groovy`: `take` on a host worktree,
      fresh and resumed: the four endings, a revocation, a refused description, and a failure
      out of the engine.
- [ ] 1.6 (NFR-R2, FR20) `BT/app/drive/TakeBoxPathSpec.groovy`: `take` in a box: the same
      seven, and a revocation whose salvage the gnome range rule refuses. The features of the
      revocation and of the failure out of the engine assert that the run neither stops nor
      disposes the box. They carry no mark: this change does not turn them.
- [ ] 1.7 (NFR-R2, FR20, Q1) `BT/app/drive/InPlacePathSpec.groovy`: `run --mode in-place`: a
      completion, an escalation, a checkpoint. Then `AGT/ParkFenceOverBoxCloneSpec.groovy`:
      the delivery fence, called on the clone of a scripted box run after its park commit,
      delivers to the bare origin and answers its verdict. If the fence cannot run there,
      stop: Q1 has only answer (b).
- [ ] 1.8 (NFR-R1, NFR-R3, D10) Map every row of the table of D10 to the feature that proves
      it, and write the mapping into the design through `/opsx:update`. Add a feature for each
      row with none, on the code as it is. Add the two features of the declared windows,
      pending on tasks 4.5 and 4.7: a box abort killed after the stop and before the record;
      a box park of `take` killed after the record and before the fence ends. Confirm that the
      window "a box park of `run` killed after the keep and before the record" is proved by
      the feature of the stable scenario "Kill between the round commit and the park record of
      an exhausted stage", and add no feature for it. Name the spec that proves "A run that
      ends without settling its box". Every feature of this task runs the pickup, asserts the
      shape, and asserts that a second pass of the recovery changes nothing (NFR-R3).
- [ ] 1.9 (M11, D9) From the traces of 1.2 to 1.7, write the measured table of differences
      between the six paths into the design in place of the table that was read. Every row is
      marked "intended, an operation of the port", "intended, a claim term", or "removed" with
      its row A1 to A8. A difference the reading missed is added. A row A1 to A8 that the
      measurement refutes is removed from the proposal. No row stays "unexplained".
- [ ] 1.10 (FR22, FR23, D13) `AGT/WorktreeBehindRecordSpec.groovy`, on a real clone with a
      worktree. Feature 1 reproduces the loss: a commit with a new work file is added to the
      task branch and its register through the bare-object writer, then each of the four host
      writers runs (`GitTaskRepository`, `GitAttemptPersistence`, `WorktreeSnapshot`,
      `WorktreeSalvage`); assert that the file is still on the branch. Record which of the
      four lose it. Feature 2: a resume opens that worktree; record what
      `WorktreeSalvage.hasLeftovers` answers and what the salvage commits. Both are pending on
      task 8.3. Features 3 and 4 are characterisations and carry no mark: a host round with a
      pending verification, then its close; and a polled host round, in which the executor
      works in the worktree above the pending commit. Both pass today and must pass unchanged
      after task 8.3. Feature 5, a characterisation: a host run after a lifecycle commit made
      on bare objects stages and lands.
- [ ] 1.11 (D13) Answer the reachability question and write the answer into the design. This
      task comes before any code of group 8. By specs: `BT/app/drive/MediumChangeSpec.groovy`
      runs a task on the host to a park, resumes it in a box in the same clone to a second
      park, and resumes it on the host; record whether each step is allowed and what the last
      one does to the files the box run added. By reading: name every stable requirement that
      binds a task to one execution mode, or state that none does. By grep: list every writer
      that moves the register of a task in host mode without its worktree, with the paths its
      commit can change, and correct the table of writers of D13. State whether anything
      stages from a worktree after the host cleanup. If no route reaches a worktree that lacks
      content of the record outside the factory-owned paths, D13, FR22, FR23, row 7, Q3, Q5 and
      group 8 end here, by `/opsx:update`.
- [ ] 1.12 (D13) Repeat the measurements of D13 as a spec, `AGT/WorktreeRefFactsSpec.groovy`,
      on the reftable backend, on macOS and in the Linux container of `scripts/linux-specs.sh`
      run from a standalone clone. The facts: one `update-ref --stdin` transaction run in the
      worktree moves the stand, the branch and the register, and with a wrong old value of the
      branch moves none of them; a ref under `refs/worktree/` is read in its worktree, is not
      seen from another worktree, from the main clone or through the common directory, and is
      gone after `git worktree remove`; the two tree comparisons outside the factory-owned
      paths answer 0, 1 and "no answer" as D13 states, with real commits; the three parts of
      "clean against a commit" answer as D13 states; the ancestry question, which the design
      session did not measure. Record the git version and the OS of each run in the design. A
      fact that differs stops group 8 until D13 is corrected.

## 2. The closing behind the task-git port (FR5, FR7, FR8, D4)

- [ ] 2.1 (FR8) Add `AG/Touchpoint.java` and give `AG/OriginReconciliation.java` and
      `AG/ResumeOpener.java` the type in place of the text. Spec:
      `BT/architecture/TouchpointLiteralSpec.groovy`: each of the two literals appears in
      `Touchpoint.java` alone among production files.
- [ ] 2.2 (FR5, FR7) Add `A/port/git/RunClosing.java` with `Closed` and `ClosingKind`, and
      `AG/RunCloser.java` with the order of D4. Add `TaskGit.closing(...)`. Spec
      `AGT/RunCloserSpec.groovy` on a real clone with a bare origin, over both lifecycle
      repositories: a completion, an abort, a claimed park, an unclaimed park; the scenarios
      of "A run is closed by one operation". The old writers stay and are not called by it.
- [ ] 2.3 (FR7) Add `deliverRecordedPark`, `confirmTrackerWrite` and `recordDenials` to the
      port and the closer. Spec: `RunCloserSpec` gains a recorded park fenced again, a receipt
      that clears the mark, and denials appended and pushed.

## 3. The medium port, its three implementations, and what the drive will call (FR3, FR6, FR15, D2, D3, D5)

- [ ] 3.1 (FR3) Add `A/port/run/ExecutionMedium.java` with the operations of D2 and D7, and
      `A/port/run/BoxOpening.java`. Add `A/run/InPlaceMedium.java` and
      `A/run/WorktreeMedium.java`. Specs `AT/run/InPlaceMediumSpec.groovy` and
      `BT/app/WorktreeMediumSpec.groovy` (real clone): each operation does what the host
      sequences do today for the same step. `settleRevoked` of the worktree medium stops and
      removes nothing.
- [ ] 3.2 (FR3) Rename `B/ContainerRunSupport.java` to `B/BoxMedium.java` and make it
      implement `ExecutionMedium` and `BoxOpening` beside `SandboxRunSupport`, which stays
      until task 6.6. `quiesce`, `keep` and `settleRevoked` call what `completeAndDispose`,
      `keepStopped` and `revocationSalvageAndPush` call today, without the record and without
      the reconcile. `settleRevoked` does not stop the box. Spec `BT/app/BoxMediumSpec.groovy`
      over `ContainerResumeSpecBase`. Rename the file in the lists of `ReceiptProbeGateSpec`,
      `AttemptChangesBoundarySpec`, `NoSalvageOwnerSpec`, `KeptBoxSettlementBoundarySpec`,
      `GitRunnerBoundarySpec`, `ContainerEquipmentSplitSpec`, `CurrentRoundWriterSpec` and
      `RuntimeDiskProbeOwnerSpec`, and run the eight.
- [ ] 3.3 (FR15) Add `A/port/run/RoundEquipment.java` and its three implementations in
      `bootstrap`. Add `RunAssembly.over(RoundEquipment)` beside the two old methods. Rewrite
      `B/ExecutorAdapterSelector.java`, `B/RunAssembler.java`, `B/CheckEquipment.java`,
      `B/ClaudeEntry.java` and `B/ExecutorRegistry.java` to ask the equipment at the eleven
      places of D3. The old two methods build the matching equipment. Specs: the specs of the
      five classes stay green; `BT/app/RoundEquipmentSpec.groovy` asserts each answer for each
      medium.
- [ ] 3.4 (FR15) Add `A/port/run/ExecutionMedia.java` and `B/ExecutionMediaFactory.java`.
      Spec `BT/app/ExecutionMediaFactorySpec.groovy`: the medium by run mode and execution
      mode, and a container run without its prerequisites refused as today.
- [ ] 3.5 (FR6, D5) `A/take/RevocationHandler.java` takes the medium, with the signature of
      D5. `A/TakeEngineExecution.java:157` hands it the worktree medium.
      `A/TakeContainerEngineExecution.java:150-159` calls it with the box medium in place of
      its inline lines. The two markers "Kept in sync with" of this pair are removed. Spec
      `AT/take/RevocationHandlerSpec.groovy` over a recording medium: the settlement, one
      note, one release, and no call of `quiesce`, `keep` or `release`. The revocation features
      of `TakeHostPathSpec` and `TakeBoxPathSpec` pass unchanged. The two new scenarios of
      "Revocation detected at round boundaries" get their markers here.
- [ ] 3.6 (FR2, D1, D2) Add `DeliveredCleanup.over(ExecutionMedium)` beside `host(...)` and
      `container(...)`: the cleanup commit through `medium.lifecycle()`, then
      `medium.release()`. The two old factories build it from the matching medium. The spec
      of `DeliveredCleanup` that exists gains the same features over a recording medium: the
      order "the cleanup commit, then the release", a delivered tip that changes nothing, and
      a lost race.

## 4. The drive, and the six sequences replaced one at a time (FR1, FR2, FR4, FR9 to FR13, FR16, D1, D8, D9)

Each task of 4.2 to 4.7 moves one path onto the drive. Its characterisation spec of group 1
must pass unchanged, except the features the task names.

- [ ] 4.1 (FR1, FR2, FR4, FR16, NFR-S2) Add `A/run/ClaimTerms.java` with the rows of D1,
      `A/run/RunResult.java`, `TakeResult.of(RunResult)`, `A/ManualRunReport.java` and
      `A/run/TaskRunDrive.java` with the order of D1. Spec `AT/run/TaskRunDriveSpec.groovy`,
      with a recording medium, a recording closing and the in-memory tracker: the order of
      the steps for each ending under each claim term; a refused description; a failure out of
      the loop, which keeps the medium without a claim and calls nothing on it under a claim;
      a revocation, which calls the handler and neither `quiesce` nor `release`; a completion
      under a claim whose finish does not land, which releases nothing; an abort whose cause
      keeps its untrusted type in the result (NFR-S2). It carries the markers of the scenarios
      of `lifecycle/task-run-drive` that no later task names.
- [ ] 4.2 (FR14) In place: `B/ManualRunDrive.java` calls the drive with the in-place medium,
      through new `A/ManualFreshRun.java`. Delete `driveInPlace`. `InPlacePathSpec` passes
      unchanged. Edit and run `DecisionLogWiringSpec`.
- [ ] 4.3 (FR12) `run` on a host worktree, fresh: `A/ManualFreshRun.java` replaces the body of
      `A/GitModeRunner.java`, which becomes a call of it. The protocol of a run without a
      claim writes the cleanup commit and calls `medium.release()` after a completion, with no
      read of the tip's shape and no log line that `GitOutcomeRecorder.recordAndCleanUp` does
      not write today. `ManualHostFreshPathSpec` passes. The feature of row 5 (no read back)
      turns green.
- [ ] 4.4 (FR12) `run --resume` on a host worktree: new `A/ManualResume.java` replaces
      `runToTerminalBoundary` of `A/GitResumeContinuation.java`. `ManualHostResumePathSpec`
      passes.
- [ ] 4.5 (FR10, FR11, FR13) `run` in a box: `A/ContainerGitModeRunner.java` and
      `A/ContainerResumeOutcomes.java` call the drive, and `A/ContainerTerminalDrive.java`
      loses its last caller. `ManualBoxPathSpec` passes, with the features of rows 2, 3, 4
      and 6 (a) and (b) turned green and the abort kill-window feature of 1.8.
      `BT/app/RunParkKillPointContainerE2ESpec.groovy`: the feature "killed after its push,
      before the box keep" is rewritten to the window before it and names rows 2 and 3.
- [ ] 4.6 (FR4) `take` on a host worktree: `A/TakeFreshClaim.java` and
      `A/TakeResumeExecution.java` call the drive in place of `A/TakeEngineExecution.java`.
      `TakeHostPathSpec` and `BT/app/killpoint/TransitionKillPointSpec.groovy` pass unchanged.
- [ ] 4.7 (FR9, FR11, FR13) `take` in a box: `A/TakeContainerFreshClaim.java` and
      `A/TakeContainerResumeRunner.java` call the drive in place of
      `A/TakeContainerEngineExecution.java`. `TakeBoxPathSpec` passes, with the features of
      rows 1, 4 and 6 (c) turned green and the fence kill-window feature of 1.8. Its features
      of a revocation and of a failure out of the engine pass unchanged: the box is left to
      the sweep. The scenario "A sandboxed park is fenced" gets its marker here.
- [ ] 4.8 (M1) Delete `A/ContainerTerminalDrive.java`, `A/TakeEngineExecution.java`,
      `A/TakeContainerEngineExecution.java` and `A/TakeResumeExecution.java`. Remove their
      names from `DecisionLogWiringSpec` and `ReceiptProbeGateSpec` and run both. Sweep:
      `grep -rn "ContainerTerminalDrive\|EngineExecution" --include='*.java' . | grep /src/main/`
      returns no line.

## 5. One writer and one handler (FR5, FR6, D4, D5)

- [ ] 5.1 (FR6, M7) The drive is the one caller of `A/take/RevocationHandler.java` after task
      4.8. Add `BT/architecture/RevocationOwnerSpec.groovy` (D14). Sweep:
      `grep -rn "RevocationStopNote.of(" --include='*.java' . | grep /src/main/` names one
      file, and M7.
- [ ] 5.2 (FR5) Move the last callers of `A/GitOutcomeRecorder.java` onto `RunClosing`:
      `A/HostResumeMechanics.java:79-81` (the park at a gate) and
      `A/TakeLoadedBranchRoutes.java:129` (`deliverRecordedPark`). Delete
      `GitOutcomeRecorder`. Add `BT/architecture/RunClosingBoundarySpec.groovy` (D14). In
      `ReceiptProbeGateSpec`, replace the exemption of `GitOutcomeRecorder` by the class that
      holds the protocol of a run without a claim, with the reason "a manual run has no
      tracker write to wait for". Remove the name from `ForeignRangeGateBoundarySpec`. Run
      both. Sweep: M2.
- [ ] 5.3 (FR5, FR14) Delete `B/ContainerRunTermination.java`. Its duties and carriers are
      the rows of D6: the order (the drive), the record (`RunCloser`), the sweep ownership
      (the caller of `run` passes `SweepOwnership.NONE` to `BoxOpening.sweepOrphans`), the
      receipt and the cleanup commit (`RunClosing`, the lifecycle port). `BoxMediumSpec` and
      the box path specs pass. Remove the name from `ReceiptProbeGateSpec` and run it.
- [ ] 5.4 (FR7, FR8) Remove `reconcileRemote`, `fenceParkDelivery` and
      `pushClosingBestEffort` from `A/port/git/TaskBranchGit.java`, `AG/GitTaskBranches.java`
      and `A/serve/RemoteOutageSignalingTaskBranchGit.java`. Sweep: M3 and M4.
      `RemoteOutageSignalingTaskBranchGitSpec` loses the three pass-through features and keeps
      the rest. Run `UseCasePortSpec`.

## 6. One class for each caller (FR18, D7)

- [ ] 6.1 (FR18) `A/ManualFreshRun.java` takes its medium from `ExecutionMedia`. Delete
      `A/GitModeRunner.java` and `A/ContainerGitModeRunner.java`, and the two fresh beans of
      `B/ManualRunners.java`. The banner lines come from `medium.banner()`: the specs that
      assert them pass unchanged. Edit and run `DecisionLogWiringSpec` and
      `ManualRunOfflineBoundarySpec`.
- [ ] 6.2 (FR18) `A/ManualResume.java` and new `A/ManualResumeRouter.java` replace
      `A/GitResumeContinuation.java`, `A/ContainerResumeOutcomes.java`, `A/GitResumeRunner.java`
      and `A/ContainerResumeRunner.java`. The preparation of leftovers is
      `medium.prepareResume`. `ManualResumeExitCodeSpec` of `single-entry-task-run` passes
      unchanged in both modes. Edit and run `DecisionLogWiringSpec`,
      `AttemptChangesBoundarySpec`, `NoSalvageOwnerSpec` and `ForeignRangeGateBoundarySpec`.
- [ ] 6.3 (FR12, FR18) One `A/TakeFreshClaim.java`. It builds its opened run from the run it
      created, with no read back (row A8, row 5 (b)). Delete `A/TakeContainerFreshClaim.java`.
      Edit and run `BaseHeadDefaultBoundarySpec` and `InventedStateBoundarySpec`.
- [ ] 6.4 (FR18) One `A/TakeResumeRunner.java`. Delete `A/TakeContainerResumeRunner.java`.
      Edit and run `AttemptChangesBoundarySpec` and `DecisionOwnerSpec`.
- [ ] 6.5 (FR18) `A/ResumeMechanics.java` becomes a class over the medium, and `OpenedRun`
      loses its type parameter. Delete `A/HostResumeMechanics.java` and
      `A/ContainerResumeMechanics.java`. Remove `DeliveredCleanup.host` and `.container`: the
      callers `A/ClaimlessDeliveredCleanup.java:205-213` and the resume classes use
      `DeliveredCleanup.over(medium)` of task 3.6. `InventedStateBoundarySpec` needs no edit:
      `HostResumeMechanics` left its list in `fix-torn-pair-read`. Verify that
      `grep -c "HostResumeMechanics" BT/architecture/InventedStateBoundarySpec.groovy` prints
      0, and run the spec.
- [ ] 6.6 (M1) Delete `A/port/run/SandboxRunSupport.java` and `A/ContainerSupportFactory.java`
      when the grep of their names in `src/main` returns no caller. `A/TakeWorkRouter.java`
      and `B/ManualRunners.java` ask `ExecutionMedia`. Add
      `BT/architecture/MediumChoiceBoundarySpec.groovy` (D14) and remove
      `RunAssembly.withSandbox` and `withHostGitPush`. Edit and run
      `KeptBoxSettlementBoundarySpec`. Sweep: M5 and M6.

## 7. The rules that leave bootstrap (FR14, NFR-R4, NFR-S1, D6)

- [ ] 7.1 (FR14, NFR-R4) Add `A/port/run/KeptBoxes.java` with its five operations, and
      `A/run/BoxLeftovers.java` with the four settlements of `B/ContainerLeftovers.java` and
      the settlement of a lost round. The settlement of a revocation asks
      `KeptBoxes.salvageLive()` and the pending verification of task 7.4's reader, hands both
      to `NoSalvageOverVerification.inLiveBox`, and pushes after it. The push after a salvage
      goes through `RunClosing`. Delete `B/ContainerLeftovers.java`. Specs:
      `AT/run/BoxLeftoversSpec.groovy` with a recording `KeptBoxes`, the revocation with a
      live box, with no live box and over a pending verification included; the kill-point
      specs of the lost round and `BT/app/BoxLifecycleSalvageKillPointSpec.groovy` pass
      unchanged. Move the name of the one caller of `settleLost` in `BoxDisposalOwnerSpec` to
      `BoxLeftovers` and run it. Until task 7.4 the pending verification is read through
      `B/ContainerTipReader.java`, handed in by `bootstrap`.
- [ ] 7.2 (FR14) Add `A/run/KeptDenialsSettlement.java` with the steps of
      `B/KeptGuardDenialsStep.java` over `A/KeptDenialsFate.java` and `RunClosing.recordDenials`.
      Delete the step. `BT/app/KeptGuardDenialsKillPointSpec.groovy` passes unchanged, and the
      coded line keeps its code, its level and its words.
- [ ] 7.3 (FR14, NFR-S1) Add `BT/architecture/TaskRunDriveBoundarySpec.groovy` (D14) with its
      seeded violations: a class of `bootstrap` that calls `quiesce`, one that calls
      `RunClosing`, one that calls `KeptBoxes.salvageLive`, and one that constructs
      `RunCommand.End`. It asserts the callers of `keep`, `release` and `settleRevoked` that
      D14 lists. It asserts that no method of `ExecutionMedium`, `RoundEquipment` or
      `RunClosing` takes or returns a remote address or a credential, with a seeded method
      that returns one (NFR-S1). The scenarios of `build-system/module-layering` and "A medium
      hands out no remote address and no credential" get their markers here.
- [ ] 7.4 (D6, D11) The reader of an interrupted verification. Quote
      `TaskWorktreeGit.interruptedVerification(Path, String)` and the clone reader of
      `B/ContainerTipReader.java`. Make the clone reader a method of `TaskStoreGit` in
      `adapters/git`, and route the worktree reader through it when it needs nothing of the
      worktree. Otherwise keep both and place the markers "Kept in sync with" at both ends
      with the reason. `BoxLeftovers` reads through it. Delete `B/ContainerTipReader.java`.
      Edit and run `GitRunnerBoundarySpec` and `PairReadBoundarySpec`.
      `InventedStateBoundarySpec` needs no edit: `ContainerTipReader` left its list in
      `fix-torn-pair-read`. Verify that
      `grep -c "ContainerTipReader" BT/architecture/InventedStateBoundarySpec.groovy` prints
      0, and run the spec.

## 8. The worktree holds what the record holds (FR22, FR23, M12, D13)

This group runs only if tasks 1.10 and 1.11 showed the loss and a route to it, after task
1.12 confirmed the facts of D13, and after Q3 and Q5.

- [ ] 8.1 (FR22, FR23) Add `AG/WorktreeStand.java`: read the stand, and answer the admission
      for a reading of the pair by the four rules of D13, in their order. It writes the stand
      alone only under rules 2 and 3. A question git did not answer fails the write and is no
      "equal". Spec `AGT/WorktreeStandSpec.groovy` on a real clone: every row of the table of
      rules, every row of the table "What a round and a run see", and every row of the table
      of kill windows, the refused transaction and the three cut transactions included. The
      rows of a cut transaction are built by writing the refs one at a time. The spec asserts
      for each refused row that no file and no ref changed.
- [ ] 8.2 (FR22) The stand moves with the pair. `AG/WorktreeClosingCommit.java`, through
      `FactoryRegister.close`, adds the line for `refs/worktree/gnomish/stand` to the ref
      transaction of a host closing commit, and runs it in the worktree. No writer on bare
      objects gains the line. Spec `AGT/WorktreeClosingCommitSpec.groovy` gains: the three
      refs name the landed commit; a transaction refused for a moved branch moves none of the
      three. The scenario "A refused transaction moves no stand" gets its marker here.
- [ ] 8.3 (FR22) Each of the four host writers asks the owner before `git add -A`, with the
      reading it lands under: `AG/GitTaskRepository.java`, `AG/GitAttemptPersistence.java`,
      `AG/WorktreeSnapshot.java`, `AG/WorktreeSalvage.java`. Features 1 and 2 of task 1.10
      turn green, and its features 3 to 5 pass unchanged. Add
      `AGT/WorktreeStandIdentitySpec.groovy` (M12) and
      `BT/architecture/WorktreeStandBoundarySpec.groovy` (D14). Run
      `HostUndefendedRangeBoundarySpec`, `EnvelopeRegisterOwnerSpec`, `AtomicWriteBoundarySpec`
      and `ClaimlessGitBoundarySpec`. Measure the time of one host round close before and
      after and write both numbers into the task report. Sweep:
      `grep -rn '"add", "-A"' adapters/git/src/main` names the files of the gate's list.
- [ ] 8.4 (FR23, UX1) The opening of a worktree medium asks the owner in
      `AG/ResumeOpener.java`, after the reconcile and before the leftovers are judged. A
      worktree that rule 3 admits is brought up. A refusal is answered as a typed result that
      `take` parks as `INFRA` through the quarantine and `run --resume` reports with exit 7.
      `--discard-work` brings the files to the tip and writes the stand. The refusal is one
      sentence and one coded log line, and it adds no key, flag or exit code (UX1). Specs:
      the scenarios of "A worktree that lacks content of the record is brought up or refused",
      and `MediumChangeSpec` of task 1.11 with its expectation turned.
- [ ] 8.5 (D11) State in the task report why `EnvironmentAttemptPersistence` needs no
      mirrored edit, and update the row of `GitAttemptPersistence` in
      `docs/sync-pair-registry.md`: the host end asks the worktree stand before it stages, and
      the box end stages from no worktree.

## 9. The result of a run (FR16, FR17, D8, D9a)

- [ ] 9.1 (FR16) From a grep of the constructions of the five run members of `TakeResult` in
      `src/main`, write the list of files into the design (D14) and add
      `BT/architecture/TakeResultOwnerSpec.groovy`. `TakeResult.of(RunResult)` and
      `A/ManualRunReport.java` exist since task 4.1. Sweep: M9.
- [ ] 9.2 (FR17) Add `A/take/Binding.java`. `A/FreshClaimBaseBinding.java`,
      `A/ResumeLawBinding.java` and `A/TaskTierLaw.java` return it, and their three `Outcome`
      types are deleted. Before the edit, grep for a reader that tells `Parked` from
      `Released` and stop if one exists. The specs of the three classes pass with the type
      renamed.
- [ ] 9.3 (D11) Remove the markers "Kept in sync with" that name a deleted class. Sweep: M5.

## 10. Documents (FR19, FR21, UX2 to UX4)

- [ ] 10.1 (FR19) `docs/glossary.md`: add the five entries of D15 and correct "Touchpoint".
      Check each name against the code as built.
- [ ] 10.2 (FR21) `docs/sync-pair-registry.md`: add a paragraph that records the seven pairs
      of D11 as dissolved into the drive and the medium port, and check the two rows that
      stay against the code.
- [ ] 10.3 (UX2, UX3) `docs/guides/operator-guide-run.md` and the guide of `take`: a park is
      fenced in both execution modes; a resume that finds its worktree without the content of
      the record, a worktree of an older build with uncommitted files, and what
      `--discard-work` and a commit in the worktree do.
- [ ] 10.4 (UX4) The release notes of the next version list the seven rows of "What an
      operator sees change", with both parts of rows 5, 6 and 7.
- [ ] 10.5 (FR14) `docs/architecture/` pages that name the deleted classes: replace each name
      by its carrier. Sweep: `grep -rn` of the file names of M1 over `docs/` returns only
      release notes and ADR history.

## 11. The whole build (FR20, UX1, M1 to M12)

- [ ] 11.1 (FR20, UX1) Run every sweep of M1 to M7 and M9 and paste the output into the
      report. Confirm M8 and M11 from the specs of group 1: list every feature of tasks 1.2
      to 1.7 and 1.10 whose assertions differ from their first version, each with the row of
      the proposal it names, and state that no other feature changed and none was deleted
      (FR20). Confirm UX1: a comparison with `main` of the configuration property classes
      and of the command option classes shows no new key and no new option.
- [ ] 11.2 Run `scripts/check-spec-contract.sh` and
      `scripts/check-merged-specs.sh drive-task-run-over-medium`. Both green.
- [ ] 11.3 Run the container specs of the box paths on Linux by name, from a standalone
      clone (`scripts/linux-specs.sh`), before the root check.
- [ ] 11.4 Run the root `./gradlew check` once and fix what fails. No scenario of
      `openspec/specs/` is removed (M10).

## Operator follow-up

- Design D16: in `.claude/rules/manual-sync-pairs.md`, section "Preference order", item 1,
  replace "`ResumeMechanics<M>`" by "`ExecutionMedium`". Commit subject: "Name the execution
  medium as the model of a shared abstraction". Apply on `main` after the pull request of this
  change has merged. Check: `grep -n "ExecutionMedium" .claude/rules/manual-sync-pairs.md`
  names one line.
