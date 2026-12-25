# Tasks: refuse-task-with-gone-branch

Traceability: FR, NFR, UX and M IDs from `proposal.md`; decisions D1 to D11 from `design.md`.
TDD per `.claude/rules/testing.md`: every task's spec is written red first, and every scenario
of the deltas gets its marker `// Scenario: <spec-id> / <title>` with the test that exercises
it.
Per-task verification follows `.claude/rules/verification-scope.md`: the named specs, compile,
Spotless, and `pitestVerifyAllKilled -PpitScope=<the task's classes>`. The root `check` runs
once, in group 8.
Specs whose subject is git's own behaviour (groups 1 and 2) also run through
`scripts/linux-specs.sh`, from a standalone clone, with the same `--tests` arguments.
The consequences this change relies on were measured by hand before the artifacts were written
(the table in `design.md`, "Context"). Group 1 turns each into a spec on the real system before
any fix: a red spec for what the factory does wrong today, and a green spec for each fact of
git the design rests on. A consequence that a spec of group 1 refutes ends the part of the work
that rests on it: the task stops and the design is corrected through `/opsx:update`.

Path prefixes: `G` = `adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git`,
`GT` = `adapters/git/src/test/groovy/com/github/oinsio/gnomish/adapter/git`,
`A` = `application/src/main/java/com/github/oinsio/gnomish/app`,
`AT` = `application/src/test/groovy/com/github/oinsio/gnomish/app`,
`D` = `domain/src/main/java/com/github/oinsio/gnomish/domain`,
`BT` = `bootstrap/src/test/groovy/com/github/oinsio/gnomish`.

## 0. Read the code again (D10)

- [ ] 0.1 Verify that `fix-torn-pair-read` is archived. If it is not, stop: this change waits
      for it. Then compare the MODIFIED block "Routing decides only on origin-confirmed state"
      of this change's delta of `tracker/tracker-take` with the requirement as archived: the
      fourth arm of the diagram, its sentence and `FR15 of fix-torn-pair-read` are present.
      Verify with `openspec validate refuse-task-with-gone-branch --strict` and
      `scripts/check-merged-specs.sh refuse-task-with-gone-branch`.
- [ ] 0.2 Read every location the design cites and compare it with the working copy:
      `G/UndeliveredFetchClassifier.java` (`classify`, `heldCopy`, `noCopy`, `fallBack`),
      `G/RemoteBranchTip.java` (`confirmBranch`, `tipOf`), `G/GitTaskBranches.java`
      (`classifyShape`), `G/GitTaskRepository.java` and `G/GitObjectsTaskRepository.java`
      (`createTask`), `G/TaskBranchAdoption.java`, `G/DeliveredBranchReader.java`,
      `G/BranchStateReader.java`, `G/UsageHistoryWalker.java`, `G/UnrefreshedTrackingRead.java`,
      `A/ClaimedRunFailureDispatch.java` (`onFailure`), `A/take/TakeQuarantinePark.java`,
      `A/branch/BranchQuarantineReport.java` (`nextStep`), `A/RunExceptionReporting.java`,
      `A/RunExitCodeMapper.java`, `A/StatusCommand.java`, `A/UsageCommand.java`,
      `A/AdmitCommand.java`, `A/GitModeRunner.java`, `A/ContainerGitModeRunner.java`,
      `A/GitFreshTaskSupport.java`, `A/port/git/BaseRefusalReader.java`,
      `D/branch/BranchShapeClassifier.java`, `BT/app/VersionOneBranchFixture.groovy`,
      `docs/releases/v0.2.0.md`. Verify by a report that names each difference. A difference
      that changes a decision is corrected through `/opsx:update` before group 2 starts.
- [ ] 0.3 If `answer-git-questions-once` or `unify-run-ending` is archived, read what it changed
      in the places of design D4, D6 and D10: `OriginRemote.url`, the table of exit codes for
      `ls-remote`, the classification of a claimed run's failure, the guarded park and the
      table of exit codes. Write the signatures found into the report of this task and use
      them in groups 2 to 4. If neither is archived, say so in the report.
- [ ] 0.4 Run the sweeps and keep their output for group 7:
      `grep -rn "confirmBranch" --include='*.java' .`,
      `grep -rniE "restart a task|start the task again|whose branch is refused|releases/v0" --include='*.java' --include='*.groovy' --include='*.md' application adapters bootstrap docs`,
      `grep -rn "applyReleaseNotesRestart\|releaseNotesRestartSteps\|releaseNotesSection" --include='*.groovy' .`,
      `grep -rn "switch (location)\|switch (located)\|switch (current)\|instanceof BranchLocation" --include='*.java' application adapters bootstrap/src/main`.
      A text or a reader of a location that the design does not name stops the group: add it
      through `/opsx:update`.

## 1. Measure before the fix (M1, M2, M3, D1, D2)

- [ ] 1.1 (FR1, FR2, FR4, M1, M3) Write `BT/app/GoneBranchAtTakeSpec.groovy`, which extends
      `UnreadableRefSpecBase` and uses `PlumbingCommitFixture`. One feature with five rows:
      the clone holds a tracking ref and a register, a tracking ref alone, a register alone;
      origin holds a register alone and the clone nothing; nothing anywhere. Each row makes one
      commit that is not on the base's line (`plumbCommit`), points the held refs at it,
      asserts that `git ls-remote --exit-code origin refs/heads/gnomish/PROJ-1` exits 2, records
      `git for-each-ref` of the clone and of origin, and runs `claimAndWork` of a `serve` slot
      twice. For the four refusing rows it asserts: one `tracker.park` with the reason `INFRA`,
      no `tracker.release`, no `tracker.recordAbort`, the remote condition stays closed, the
      second pickup writes no second park, and both `for-each-ref` outputs are unchanged. For
      the row "nothing" it asserts that the branch and its register reach origin. Markers: the
      scenarios of "A take of a task whose branch is gone parks the task once" from "A tracking
      ref and a register in the clone park the task" to "A gone branch moves no ref". Verify
      that the four refusing rows fail and the row "nothing" passes, and write into the report,
      for each failing row, how the first take ends today and what the second pickup does. If
      another set of rows fails, stop.
- [ ] 1.2 (FR3, D1) Write `GT/OriginListingFactsSpec.groovy` on a real clone and a real bare
      origin, both on the reftable backend. It holds rows 1 to 5 of the design's table as
      features, each with the exact arguments of its row. Verify that every feature passes on
      git as it is: these are the premises of design D1 and D2. A feature that fails stops the
      task.
- [ ] 1.3 (FR5, M2) Write the container twin of 1.1,
      `BT/app/GoneBranchAtTakeContainerSpec.groovy`, on the base the existing container take
      specs use, with a real box. The same five rows and the same assertions, and for the
      refusing rows also that no box was started. Verify that it is red and write the failure
      of each row into the report. The design read the failure from
      `GitObjectsTaskRepository.createTask`: if a row fails for another reason than the one in
      the design's table, stop and correct the design.
- [ ] 1.4 (FR6) Write red features in `BT/app` for the manual commands, each on a real clone and
      origin: a fresh `gnomish run` on the host beside a register alone, and beside a tracking
      ref alone; `gnomish run --resume` beside a tracking ref; a fresh run that resolves to the
      container mode beside a register. Each asserts exit code 2, the three parts of the report
      on the console, no stack trace, no `gnomish/<task>` and no worktree of the task
      afterwards, and unchanged refs. Markers: the first five scenarios of "A manual run of a
      task whose branch is gone refuses", the third of which ("A fresh run in a clean clone
      starts") counts the git calls and is green today. Verify that the others are red, and
      write into the report what each prints and leaves today. The feature beside a tracking
      ref alone is expected to start the task today.
- [ ] 1.5 (FR7) Write red features beside the existing specs of `G/BranchStateReader.java` and
      `G/UsageHistoryWalker.java`, and one at the command level through `StatusCommand`, on a
      real clone and origin, for a clone that holds a tracking ref and a register of a gone
      branch, for a clone that holds a register alone, and for an origin that holds a register
      alone. Markers: "cli/task-inspection / A copy of a gone branch is shown with the report",
      "... / A register alone is not found, with the report", "... / Usage answers the same",
      "... / The machine output is unchanged". Verify that they fail today only for the missing
      report, and that the exit codes they assert are the ones of today.
- [ ] 1.6 (NG3) Measure the delivered-branch pass on a real clone and origin: the clone holds
      the tracking ref of a branch of the shape `Unregistered` that origin no longer carries.
      Run two ticks of `A/serve/DeliveredBranchPass.java` through a `GitRunner` that wraps the
      real one and counts the calls. Verify by a report that names the git calls and the log
      lines of each tick. The result is written into the guide in task 6.2. No fix follows in
      this change.
- [ ] 1.7 (NG10) Measure the kept container environment of a task that starts fresh under an
      id that was used before, with a real box: park a task in the container mode so that its
      box and the volume of its working copy are kept, remove every ref of the task in the
      clone and at origin by hand, take the task again. Verify by a report that names the box
      and the working copy the new run used, the commit that working copy was at, and what
      became of the kept box and volume. Hand the report to the owner of `own-sandbox-box`. If
      the new run used the kept box, stop and tell the owner of this change before group 2.

## 2. Origin's answer and the rule (FR1, FR2, FR3, NFR-P1, NFR-R2, NFR-S1, D1, D2)

- [ ] 2.1 (D1) Add `G/OriginPairListing.java` with its sealed answer `Carries`, `NoBranch`,
      `Unanswered`, over `LsRemote.refs` with the two full ref names. A line counts only when
      its second field equals a name asked for. Each id goes through `VerifiedTip.shaped`.
      Write `GT/OriginPairListingSpec.groovy` on a real origin with the markers of the five
      scenarios of "Origin's answer about a task is one listing of its branch and its
      register", the fifth with an origin that holds only `refs/tags/refs/heads/gnomish/<task>`.
      Verify with the spec and with
      `pitestVerifyAllKilled -PpitScope=com.github.oinsio.gnomish.adapter.git.OriginPairListing*`.
- [ ] 2.2 (D2) Add `A/port/git/GoneBranch.java`: the branch name, the three optional commits,
      whether the clone has an origin, and `restoreAt()`. Its constructor refuses a value with
      no commit. Write `AT/port/git/GoneBranchSpec.groovy` for the order of `restoreAt()`
      (origin's register, the clone's register, the tracking ref) and for the refusal. Markers:
      "tracker/tracker-take / The commit to restore at is the registered one" and "... / A
      tracking ref alone names its own commit". Verify with the spec.
- [ ] 2.3 (D2) Add the variant `BranchLocation.Gone(GoneBranch gone)` and
      `A/port/git/BranchGoneException.java` with the task id and the value. Name the variant in
      every `switch` over a location that 0.4 found: `G/TaskBranchLocator.java` (`settled`:
      settled), `G/GitTaskBranches.java` (`classifyShape`), `G/TaskBranchAdoption.java` and
      `G/DeliveredBranchReader.java` (each throws `BranchGoneException`),
      `G/BranchStateReader.java` and `G/UsageHistoryWalker.java` (for now each throws it, until
      group 5). Verify with a compile of every module, which names each `switch` that lacks the
      case, and with the specs of the six files.
- [ ] 2.4 (D2) Add `G/GoneBranchCheck.java` with `after(Path, String,
      OriginPairListing.NoBranch)`. Write `GT/GoneBranchCheckSpec.groovy` on a real clone and
      bare origin with the markers of "A gone branch is told from a new task by the refs it
      left": the three refs one by one, no ref anywhere, and a ref of the clone that git
      refuses to read. Verify with the spec and with `pitestVerifyAllKilled` scoped to
      `GoneBranchCheck`.
- [ ] 2.5 (D1, D2, FR1, FR2) Change `G/UndeliveredFetchClassifier.java`: both arms ask
      `OriginPairListing`. `Carries` and `Unanswered` answer as today. `NoBranch` asks
      `GoneBranchCheck.after` and answers `Gone`, or `NotFound` when no ref is left. A clone
      without origin that holds a tracking ref or a register answers `Gone` with "no origin".
      The guard for a fetch that was cut off stays. Delete `RemoteBranchTip.confirmBranch`.
      Extend `GT/TaskBranchLocatorSpec.groovy` with features and markers for "An origin that
      does not answer makes nothing gone" (also "tracker/tracker-take / An origin that does not
      answer is still an outage"), "A clone without origin decides on its own refs", and a held
      copy with a fetch that was cut off. Verify with that spec, with an empty
      `grep -rn "confirmBranch" --include='*.java' .`, and with `pitestVerifyAllKilled` scoped
      to `UndeliveredFetchClassifier*`.

## 3. The report and the park (FR4, FR8, NFR-O1, NFR-O2, UX1, D4, D5)

- [ ] 3.1 (D5) Add `A/port/git/NewTaskAdvice.java`, the constant sentence, and
      `A/port/git/GoneBranchReader.java` with `CLAIMED_TASK`, `MANUAL_TASK` and `INSPECTION`
      and the three parts of design D5. Make the message of `BranchGoneException` the text for
      `MANUAL_TASK`. Write `AT/port/git/GoneBranchReaderSpec.groovy`: the order of the parts,
      the refs named for each combination of the three, the form for a clone without origin,
      the third part of each reader, and that no text holds `update-ref`, `--delete`, `push
      origin :` or `.gnomish-task/`. Markers: "tracker/tracker-take / The report names no
      command that deletes a ref". Verify with the spec and with `pitestVerifyAllKilled` scoped
      to `GoneBranchReader`.
- [ ] 3.2 (D4) Add `BranchQuarantineReport.ofGone(String taskId, GoneBranch gone, AbortFacts
      facts)` and `TakeQuarantinePark.onGone(TakeOrder, BranchGoneException)`, and the arm
      `case BranchGoneException` in `A/ClaimedRunFailureDispatch.java` (`onFailure`). Extend
      `AT/branch/BranchQuarantineReportSpec.groovy`, the spec of `TakeQuarantinePark` and the
      spec of the dispatch: one park with `INFRA`, no abort, no release, and the comment with
      the three parts in order. Marker: "tracker/tracker-take / The park comment carries the
      three parts". Verify with the three specs, with the size budget the report already keeps,
      and with `pitestVerifyAllKilled` scoped to the three classes.
- [ ] 3.3 (FR4, M1) Run `GoneBranchAtTakeSpec` of 1.1. The rows with a tracking ref and the row
      with origin's register are green now. The row with a register alone in the clone is green
      on the locate's answer. Add the features with the markers "tracker/tracker-take / A later
      pickup skips the parked task" and "... / A restored branch is resumed": the second
      restores the branch at origin at the commit the comment names, returns the task, and
      asserts that the pickup resumes it. Verify with the spec.

## 4. The creation and the manual commands (FR5, FR6, FR9, UX2, D3, D6, D9)

- [ ] 4.1 (D3) Add `GoneBranchCheck.beforeCreation(Path clone, String taskId)` in the order of
      design D3: the read of the local head, the read of the two refs, the clone without
      origin, the listing, and then `BranchGoneException`, the `GitTaskRepositoryException` for
      a branch at origin, or `BranchLocationUnavailableException`. Extend
      `GT/GoneBranchCheckSpec.groovy` on a real clone and bare origin with the markers "A
      branch that lives at origin is a taken task id", "An origin that does not answer the
      creation is an outage" and "A clone that holds nothing of the task asks nothing". The
      last one counts the git calls through a `GitRunner` that wraps the real one. The silent
      origin is such a runner that cuts the listing off. Verify with the spec and with
      `pitestVerifyAllKilled` scoped to `GoneBranchCheck`.
- [ ] 4.2 (FR5, D3, D9) Call `GoneBranchCheck.beforeCreation` first in
      `G/GitTaskRepository.java` (`createTask`, before `branchCreator.createBranch`) and in
      `G/GitObjectsTaskRepository.java` (`createTask`, before the read of the head). Add to the
      "Kept in sync with" marker of each the sentence that no ref is written before that call.
      Markers: "git/git-task-persistence / The host creation leaves no branch beside a
      register" and "... / The creation over bare objects refuses the same way". Verify with
      features in the specs of both repositories on a real repository, with
      `grep -n "GoneBranchCheck" G/GitTaskRepository.java G/GitObjectsTaskRepository.java`,
      which shows the call and the marker's sentence in both, and with a compile of every
      module, which shows that no caller of `createTask` changed.
- [ ] 4.3 (FR6, D6) Add `BranchGoneException` to the families of
      `A/RunExceptionReporting.java` whose own message is the operator's line, and give it exit
      code 2 in `A/RunExitCodeMapper.java`. Extend the specs of both classes. Verify with them
      and with the features of 1.4, now green, the sixth scenario included: "cli/manual-run / A
      fresh run beside a branch that lives at origin is a taken task id". Add a feature that
      `gnomish admit` of such a task exits with code 2 and the report.
- [ ] 4.4 (M2) Run `GoneBranchAtTakeContainerSpec` of 1.3 with a real box. Verify that all five
      rows are green. This is the first run of the container path, so a red row is reported
      with its cause before anything is changed.
- [ ] 4.5 (FR9, M4) Add the feature with the marker "git/git-task-persistence / A take beside a
      gone branch changes no ref" to `GoneBranchAtTakeSpec`, over the take, the fresh manual
      run and `gnomish status`. Put the marker "git/git-task-persistence / No push form carries
      a lease" on the existing feature of `GT/NoForcePushGuardSpec.groovy`, and change nothing
      else in that file. Verify with both specs and with `git diff --stat` of the guard spec,
      which shows one added line.

## 5. The inspection commands (FR7, UX3, D6)

- [ ] 5.1 Give `A/port/git/BranchStateResult.java` and `A/port/git/UsageHistoryResult.java` a
      result for a gone branch: the `GoneBranch` and what the reader answers for the clone's
      copy, or nothing. `G/BranchStateReader.java` and `G/UsageHistoryWalker.java` build it for
      the location `Gone`, reading the tracking copy as the unobserved copy is read today.
      `G/UnrefreshedTrackingRead.java` gets the reason "origin answered that it carries no
      branch of this task" for that copy. Marker: "cli/task-inspection / The copy is said to be
      gone from origin". Verify with the features of 1.5 at the reader level, now green, and
      with `pitestVerifyAllKilled` scoped to the two readers.
- [ ] 5.2 Make `A/StatusCommand.java` and `A/UsageCommand.java` print the first part as they
      print it today, or `task not found: <task>`, then the report of
      `GoneBranchReader.INSPECTION` on the human path, and exit as for the first part. Markers:
      "cli/task-inspection / The inspection changes no ref" and "... / An origin that does not
      answer still shows the copy". Verify with the command-level features of 1.5, now green,
      with the feature for `--json`, and with the existing features of "task not found", whose
      exit code is unchanged.

## 6. The texts that advised a restart, and the quarantine report (FR10, FR11, UX4, UX5, M5, D7, D8)

- [ ] 6.1 (D7) Replace the literal of `A/port/git/BaseRefusalReader.java` (`PINNED_TASK`) by
      `NewTaskAdvice`, and correct the comment above it. Update the sentence in
      `AT/port/git/BaseRefusalSpec.groovy`, `AT/take/ParkedBaseTrailerSpec.groovy`,
      `BT/app/GonePinnedBranchSpec.groovy` and `GT/UndeliveredBaseRefreshSpec.groovy`. Marker:
      "tracker/tracker-take / The refusal of a pinned base advises a new task". Verify with the
      four specs and with an empty
      `grep -rn "start the task again\|releases/v0" --include='*.java' application adapters bootstrap/src/main`.
- [ ] 6.2 (D7, UX5) Write the section "A task is not started a second time" in
      `docs/guides/operator-guide.md` with what design D7 lists, and with the result of task
      1.6. In `docs/releases/v0.2.0.md` replace the paragraph "To restart a task whose branch
      is refused", its fenced block and the sentence after it by the paragraph of design D7,
      and correct the sentence "Before you upgrade". Update
      `docs/guides/operator-guide-inspect.md` (what `status` and `usage` print for a gone
      branch, and what the list mode shows) and `docs/guides/operator-guide-run.md` (what a
      fresh run and a resume do for such a task). Verify by reading each text against the
      deltas, and with the sweep of M5.
- [ ] 6.3 (D7) Delete `applyReleaseNotesRestart` and `releaseNotesRestartSteps` from
      `BT/app/VersionOneBranchFixture.groovy`. Their callers are
      `VersionOneBranchMigrationSpec.groovy:73` and `VersionOneBranchFixture.groovy:127`. Their
      duty, to prove the text of the notes, moves to the feature of
      `BT/app/VersionOneBranchMigrationSpec.groovy` with the marker "git/git-task-persistence /
      The steps of the release notes restart a refused task", which is rewritten: the refused
      task stays parked, a new task with another id is taken and starts at its first stage in
      visit 1 on a version 2 branch, the refs of the old task are unchanged, and the section of
      the notes holds the sentence of `NewTaskAdvice`. `releaseNotesSection` stays, with its
      caller at `:55`. Verify with the spec and with an empty
      `grep -rn "applyReleaseNotesRestart\|releaseNotesRestartSteps" --include='*.groovy' .`.
- [ ] 6.4 (FR11) Add to `AT/port/git/GoneBranchReaderSpec.groovy` the features with the markers
      "tracker/tracker-take / One sentence serves every message" (a scan of the main sources
      for the words of the advice outside `NewTaskAdvice.java`, and for a second reader of the
      components of `GoneBranch`) and "... / The documents advise no restart" (a scan of
      `docs/guides` and `docs/releases/v0.2.0.md` for the old paragraph's words). Each scan
      gets a seeded text it must fail. Verify with the spec.
- [ ] 6.5 (D8) Give `BranchShape.Unknown` the component `Subject` (`ENVELOPE`, `PAIR`) in
      `D/branch/BranchShape.java`, and set it at the four places of
      `D/branch/BranchShapeClassifier.java`: `PAIR` for a register that is not an ancestor of
      the tip (`:121`), `ENVELOPE` for the three that name a file (`:92`, `:170`, `:173`). Run
      `grep -rn "Unknown(" --include='*.java' --include='*.groovy' .` and update every
      construction and every deconstruction of `BranchShape.Unknown`. Verify with the
      classifier's specs, extended with the subject of each of the four, by running the specs
      of every file the sweep found, module by module, and with `pitestVerifyAllKilled` scoped
      to `BranchShapeClassifier`.
- [ ] 6.6 (D8, UX4) Change `A/branch/BranchQuarantineReport.java` (`nextStep`): the text of
      design D8 for `PAIR`, with the registered commit and `NewTaskAdvice`, and the advice
      about files for `ENVELOPE`. Extend `AT/branch/BranchQuarantineReportSpec.groovy` with the
      markers "tracker/tracker-take / A register that is not an ancestor of the tip gets advice
      about the history" and "... / A diagnosis that names a file keeps the advice about
      files". Verify with the spec and with `pitestVerifyAllKilled` scoped to
      `BranchQuarantineReport`.

## 7. Gates, markers and documents (D11)

- [ ] 7.1 Replace the entry of `RemoteBranchTip.java` in
      `BT/architecture/PairReadBoundarySpec.groovy` by what that file still does, add
      `OriginPairListing.java` and `GoneBranchCheck.java` with their reasons, and add the
      feature that one file of the main sources constructs `GoneBranch`, with a seeded
      intruder. Add the parser warrant of the listing to
      `BT/architecture/UntrustedTextGateSpec.groovy`. Verify with the two specs.
- [ ] 7.2 Add to `docs/glossary.md`: "gone branch" (a task's branch that origin no longer
      carries while a ref of it is left: a tracking ref in a clone, a factory register in a
      clone or at origin), and "report of a gone branch". The first entry says that a task of
      which no ref is left is a new task for the factory. Verify by reading each entry
      against the deltas of `git/git-task-persistence` and `tracker/tracker-take`.
- [ ] 7.3 Add the marker "tracker/tracker-take / Confirmed-missing ref routes fresh" to the row
      "nothing" of `GoneBranchAtTakeSpec`, beside "Nothing anywhere is a new task", if the
      feature that holds it today does not state that no ref of the task is left. Verify by
      reading the feature that carries the marker against the scenario's new text.
- [ ] 7.4 Run `scripts/check-spec-contract.sh --changes`. Verify that every scenario of the
      four deltas has its marker and that every requirement has its `**Implements**` line.

## 8. Final gate (M6)

- [ ] 8.1 Run `openspec validate refuse-task-with-gone-branch --strict` and
      `scripts/check-merged-specs.sh refuse-task-with-gone-branch`. Both are green.
- [ ] 8.2 Run the root `./gradlew check` once, and the specs of groups 1 and 2 through
      `scripts/linux-specs.sh` from a standalone clone. Both are green.
- [ ] 8.3 Tell the owner of `model-branch-register-pair` that its artifacts rest on the earlier
      form of this change: the removal of a left register, the replacement at origin, the push
      form with a lease, the deletion of a tracking ref and the layered delta of "The register
      moves forward under its own expected value" do not exist. What it takes instead is
      `G/OriginPairListing.java`, `G/GoneBranchCheck.java`, `BranchLocation.Gone` and
      `GoneBranch`. Tell the owners of `fix-torn-pair-read`, `answer-git-questions-once`,
      `unify-run-ending`, `single-entry-task-run`, `drive-task-run-over-medium`,
      `model-task-coordination` and `unify-reports` the new name of this change and what design
      D10 lists for each. Verify by a note in the report of this task that names each change
      and the sentence it was given.

## Operator follow-up

None. This change edits no file under `.claude/` or `.gnomish/`.
