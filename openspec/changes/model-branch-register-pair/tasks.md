# Tasks: model-branch-register-pair

Traceability: FR, NFR, UX and M IDs from `proposal.md`; decisions D1 to D22 from `design.md`.
This change starts after `fix-torn-pair-read`, `answer-git-questions-once`,
`refuse-task-with-gone-branch`, `own-sandbox-box`, `answer-tracker-calls-once`,
`unify-run-ending`, `single-entry-task-run` and `drive-task-run-over-medium` are archived.
The change is larger than one initiative by the owner's decision of 2026-12-24. It is done in
the phases of design D20. A task group is a phase. Each task is sized for one implementer who
sees that task alone.

Rules for every task:

- After the task every touched module compiles, the specs the task names are green and
  Spotless is clean. A task never leaves a caller without the member it calls: a task that
  removes something starts with the grep that shows that no caller is left.
- A task that changes a signature quotes the signature the design expects. If the code
  differs, stop and correct the design through `/opsx:update` first.
- TDD per `.claude/rules/testing.md`: every task's spec is written red first, and every
  scenario of the deltas gets its marker `// Scenario: <spec-id> / <title>` with the test that
  exercises it. A task says "carry the marker of" for each scenario it proves.
- A red spec that is written before its fix carries `@PendingFeature` with a comment that
  names the task that makes it pass. That task removes the mark.
- Per-task verification follows `.claude/rules/verification-scope.md`: the named specs, the
  compile of the touched modules, Spotless, and `pitestVerifyAllKilled -PpitScope=<the task's
  classes>`. A task of groups 11 and 12 moves files and changes no behaviour, so its
  verification is the compile of every module, the specs of the moved classes, its grep, and
  the mutation run the task names.
- From task 2.2 on, every task that adds, moves or deletes a file of the git code runs
  `:bootstrap:test --tests '*GitScanCoverageSpec*'`. From task 2.6 on, every task runs
  `:bootstrap:test --tests '*GitLayerBoundarySpec*'`.
- A task that removes a factory import or an upward reference deletes its line from the
  committed list and appends the lower length, with its own task number, to the record of that
  list. No task appends a higher length and no task edits an earlier line of a record. A task
  that cannot finish without a longer list stops, and the design is corrected through
  `/opsx:update`.
- A task that moves or renames a file of the git code reads
  `bootstrap/src/test/resources/git-layers/scan-inventory.txt`, brings every architecture spec
  that names the file to the new path in the same task, and runs `:bootstrap:test --tests
  '*architecture*'`.
- The last task of a group is the gate of its phase (design D20): the compile of every module,
  the specs the phase changed by name, `:bootstrap:test --tests '*architecture*'`, Spotless,
  and the stated condition with the grep or the spec that shows it. The root `check` runs
  once, in group 14.
- Specs whose subject is git's own behaviour (group 1, and the specs of the two stores, of the
  fetch and of the git directory) also run through `scripts/linux-specs.sh`, from a standalone
  clone, with the same `--tests` arguments.
- Git is a real repository in a temporary directory with a bare origin beside it. A push that
  is cut off, an origin that does not answer and an interrupted command are produced by the
  scripted git stand-in (`ScriptedGit`, `stand-in.sh`) with committed presets. No task makes a
  request to a remote service, and none needs a container runtime beyond the existing
  container specs.

Path prefixes: `G` = `adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git`,
`GT` = `adapters/git/src/test/groovy/com/github/oinsio/gnomish/adapter/git`,
`P` = the package `com.github.oinsio.gnomish.gitpair`, `PT` = its tests,
`R` = the package `com.github.oinsio.gnomish.gitrun`, `RT` = its tests,
`O` = `gitobjects/src/main/java/com/github/oinsio/gnomish/gitobjects`,
`OT` = `gitobjects/src/test/groovy/com/github/oinsio/gnomish/gitobjects`,
`X` = `gittransfer/src/main/java/com/github/oinsio/gnomish/gittransfer`,
`A` = `application/src/main/java/com/github/oinsio/gnomish/app`,
`BT` = `bootstrap/src/test/groovy/com/github/oinsio/gnomish/architecture`,
`BR` = `bootstrap/src/test/resources/git-layers`.
Until group 12 the packages `P` and `R` lie under `adapters/git/src/main/java`, and their tests
under `adapters/git/src/test/groovy`. A class of today is named by its path under `G` until
the task that moves it. A spec of a type of `P` or `R` names no class of the record layer, so
that it can move with its subject (design D17).

## 0. Phase 0: read the code the earlier changes left (G6, D3, D16)

- [ ] 0.1 (D3, D4, D7, D19) Re-read the files of the table of design D16 and the signatures
      quoted in design D3. List every difference from the design: a signature, a line number,
      a class that an earlier change deleted, moved or renamed (`RefWrite`, `RefWriteOutcome`,
      `RefusedWrite`, `CommitGraph`, `OriginRemote.url`, `GitRefusal`, `Unanswered`,
      `ResumeOpener`). Read the five catching places of design D19 and say for each whether
      `answer-git-questions-once` already made it a value. Verify by a report that names each
      file read. Correct the artifacts through `/opsx:update` before group 1 when a difference
      changes a decision or a consumer list.
- [ ] 0.2 (D10) Grep the callers of `TaskWorktreeGit.reconcile`, of `DivergenceOutcome`, of
      `AdmittedRange`, of `PushOutcome`, of `OriginDelivery`, of `ReplicaRelation`, of
      `HarvestAdmission.pushAdmitted` and of `CommitRequest.alongside()` in every `src/main`.
      Compare the hits with the tables of design D3, D5, D6 and D7. A caller the design does
      not name stops the group: add it through `/opsx:update`.
- [ ] 0.3 (FR2, FR24, D2, D3, D7) Read what `refuse-task-with-gone-branch` built:
      `FactoryRegister.removeLeft`, `FactoryRegister.dropGoneTracking`, `G/LeftRegister.java`,
      `G/LeftRegisterAtOrigin.java`, `G/OriginPairListing.java`, `GitPush.overLeftRegister`, and
      the new branches of `G/FirstPush.java` and `G/OriginReconciliation.java`. Compare each
      with the rows of design D2, the factory methods of design D3, the table of design D4 and
      the protocol `pushOrReplace` of design D7. Verify by a report that names each file and
      each difference. Correct the artifacts through `/opsx:update` where the code differs. If
      that change is not archived, stop: this change waits for it. If that change landed
      without its push form, because the owner refused the exception, remove the replacing
      step of design D7, its scenario and its tasks through `/opsx:update`.
- [ ] 0.4 (D20) List every active change under `openspec/changes/` whose tasks edit a file
      under `adapters/git`, `gitobjects` or `gittransfer`. Stop only when one of the eight
      changes named in the header is not archived. Write every other one into the report with
      its state, for task 11.1. For `add-subprocess-access-log` say whether it landed, and if
      it did, whether `GitProcessRunner` imports `logtext` for its emitter (design D10).
- [ ] 0.5 (FR4, D4) Once `answer-git-questions-once` is archived, create
      `specs/git/git-answers/spec.md` of this change with the text of design D4, word for word,
      through `/opsx:update`. Compare its two scenarios and its `**Implements**` ids with the
      requirement "A refused write is repeated within the existing passes" in
      `openspec/specs/git/git-answers/spec.md`: every scenario of the stable text is in the
      delta. Verify by `openspec validate model-branch-register-pair --strict` and
      `scripts/check-merged-specs.sh model-branch-register-pair`, both green.
- [ ] 0.6 Gate of phase 0: the reports of tasks 0.1 to 0.4 exist, every correction they asked
      for is in the artifacts, the delta of task 0.5 exists, and both validations are green.

## 1. Phase 1: measurements and red specs (M8, Q1, Q2, Q3, D12, D13, D22)

- [ ] 1.1 (FR10, Q1, D12) Write `GT/TouchpointFetchTagCollisionSpec.groovy` on a real clone
      with a bare origin. Origin holds a branch `gnomish/T-1` and a tag `gnomish/T-1` on
      another commit, and in a second feature the tag alone. Assert that the observed tip is
      the branch's commit, and that the tag alone is answered as "origin carries no such
      branch". Run it on macOS and through `scripts/linux-specs.sh`. Red proves Q1: keep both
      features under `@PendingFeature` until task 8.1. Green on both platforms refutes it:
      record the measurement, and drop FR10, design D12, the requirement "A touchpoint fetch
      names the task branch in full" and task 8.1 through `/opsx:update`.
- [ ] 1.2 (FR1, D3) Write `GT/PairMoveSeamIdentitySpec.groovy`. Apply the same close of a pair
      through `FactoryRegister` over a worktree and through `PairCommitWrite` over the object
      store, on two copies of one repository, with a stand-in that records the standard input
      of `update-ref --stdin`. Assert that both texts are equal. Add the feature of the
      scenario "A move over the object store verifies what it does not move". Verify that both
      are red, name the differing lines in the task report, and keep both under
      `@PendingFeature` until task 6.11.
- [ ] 1.3 (FR8, D7) Write `GT/DeliveryFenceAfterCutOffSpec.groovy` with the scripted git
      stand-in: the push ends `TIMED_OUT`, and the `ls-remote` that follows answers that origin
      carries the commit. Run `ParkDeliveryFence.ensureDelivered` and
      `RemoteAttemptDelivery.ensureDelivered` against the same presets. Assert that both give
      the same outcome. Verify that it is red: the park answers delivered and the external
      check answers "could not be verified". Keep it under `@PendingFeature` until task 7.4.
      Add the committed presets to the stand-in library, per `.claude/rules/testing.md`,
      "Stand-ins are prepared, not generated".
- [ ] 1.4 (FR4, D4, NG12) Write `GT/RefStoreBusySpec.groovy` on a real reftable clone, with
      three features. Hold `reftable/tables.list.lock` during the first try and release it
      before the second, for a lifecycle commit through `TaskLifecycleCommitWriter`, for a host
      round commit through `WorktreeClosingCommit` and for `HarvestAdmission.admit`. Assert
      that each lands. Run it on macOS and through `scripts/linux-specs.sh`. Red proves the
      consequence: keep the first feature under `@PendingFeature` until task 6.8 and the other
      two until task 6.12. If a write lands on the unchanged code, because git's own wait
      absorbs the lock, record the measurement and the lock time used, and through
      `/opsx:update` make the way `fixed` of design D4 one try, drop the delta of task 0.5 and
      drop the requirement "A move refused with nothing moved is repeated".
- [ ] 1.5 (FR16, Q2, D13) Trace by grep and reading every caller that reaches
      `GitObjects.open(cloneDir.resolve(".git"), …)` at `G/GitTaskRepository.java:108`,
      `G/GitAttemptChanges.java:54` and `G/GitOperatorAdmission.java:145`, and say for each
      whether the path can be a task worktree. If one can, write a red spec that opens it over
      a worktree and reads a commit, under `@PendingFeature` until task 8.3. Verify by the task
      report, which lists each caller with `file:line` and the answer to Q2.
- [ ] 1.6 (FR25, Q3, D22) Write `GT/InPlaceRegisterLandingSpec.groovy` on a real clone with a
      bare origin. Origin holds the pair with its register at commit `C1`. The clone holds no
      head. Between the presence check of `G/TaskBranchLocator.java:111` and its fetch at
      `:119`, a second process creates the head and lands a closing commit `C2`, so the clone's
      register names `C2`. Use `ActsAfterGitCall` to act between the two commands. Assert that
      the register still names `C2` after the fetch. Trace by reading which callers run the
      locator while another process can hold the task (`G/BranchStateReader.java:85`,
      `G/UsageHistoryWalker.java:96`, `G/DeliveredBranchReader.java:137`). Red proves Q3: keep
      the spec under `@PendingFeature` until task 8.6, and confirm design D22 through
      `/opsx:update`, which also adds the third exception to the requirement "The register
      moves forward under its own expected value" in the words of design D22. Green, or no
      such caller, refutes it: record the measurement, and drop FR25, design D22, the
      requirement "A register in a clone without a head follows origin by a ref transaction"
      and tasks 8.5 and 8.6 through `/opsx:update`.
- [ ] 1.7 (D18, UX5) Write `GT/BaseRefusalReportSnapshotSpec.groovy`. For every site that
      builds a `BaseRefusal` in `G/BaseRefresh.java`, `G/FetchRefusal.java`,
      `G/TagBaseFetch.java` and `G/UndeliveredBase.java`, produce the refusal on a real clone or
      with the scripted stand-in and record its text and its remedy in a committed fixture.
      The spec is green now and is the reference of task 10.6. Report the list of sites with
      `file:line`, and for each the facts its text holds, for task 10.5.
- [ ] 1.8 Gate of phase 1: `:adapters:git:test` for the six specs of this group is green, with
      every red feature pending and its task named. `git status` shows no production file
      changed in this group.

## 2. Phase 2: the gates, before any code of the model (FR11, FR12, FR23, FR26, M9, M13, D9, D21)

- [ ] 2.1 (FR26, D21) Write `BR/scan-inventory.txt`. Find the files with `grep -lE
      "adapters/git|adapter\.git|adapter/git" BT/*.groovy`: 59 in the working copy of
      2026-12-24. Give each one line: the file, what it scans today (named files, the package
      directory, the main sources of the module, the test sources), and what it must scan after
      the moves (the whole git code, or the record layer alone with the reason). Mark the
      seeded paths a spec uses for its own intruder. Verify by a report with the three counts:
      the files, those that name a file of the two library layers (21 expected), those that
      spell a source directory (42 expected). This task changes no spec.
- [ ] 2.2 (FR26, M13, D21) Add `GitSourceRoots` beside `RepoSourceTree` in the test sources of
      `bootstrap`, with the production files and the test files of the git code, and a second
      method for the files of the package `adapter.git`. Write `BT/GitScanCoverageSpec.groovy`
      with the four cases of design D21 and a seeded intruder for each. Case 2 lists, for now,
      every walking spec of the inventory as not yet converted. Carry the markers of "A class
      outside the roots fails the build", "A spec that walks a directory of its own fails the
      build" and "A path to a moved file fails the build". Verify by `:bootstrap:test --tests
      '*GitScanCoverageSpec*'`.
- [ ] 2.3 (FR26, D21) Convert the first fourteen walking specs of the inventory, in its order,
      to `GitSourceRoots`. For each, print the number of files it read before and after the
      edit and assert in the task report that the two are equal. Delete their lines from the
      list of not yet converted specs. Verify by `:bootstrap:test` for the fourteen specs by
      name and for `GitScanCoverageSpec`.
- [ ] 2.4 (FR26, D21) Convert the next fourteen walking specs, as task 2.3.
- [ ] 2.5 (FR26, M13, D21) Convert the remaining walking specs, as task 2.3. The list of not
      yet converted specs is empty and is deleted: case 2 of `GitScanCoverageSpec` now holds
      only the specs the inventory marks as naming files or as about the record layer alone.
      Verify by `:bootstrap:test --tests '*architecture*'`.
- [ ] 2.6 (FR11, D9) Write `BT/GitLayerBoundarySpec.groovy` over `GitSourceRoots` with
      `BR/layers.txt` from the assignment of design D9. Read each class placed and report
      every class whose layer differs, with the reason: a difference that changes a resolution
      of design D10 stops the task. Add the seeded intruders for a class without a line and
      for a stale line. Carry the markers of "A new class without a layer fails the build" and
      "A deleted class leaves no assignment behind".
- [ ] 2.7 (FR12, FR23, M9, D9, D10) Add `BR/factory-imports.txt`, generated from the code by
      the definition of design D9, and `BR/factory-imports.lengths.txt` with its first line.
      Add the equality check, the check of the record (no line higher than the one before,
      the last line equal to the length of the list) and a seeded intruder for each. Compare
      the list with the table of design D10, 75 lines in 34 classes on the working copy of
      2026-12-24: a line that has no resolution stops the task until the design is corrected
      through `/opsx:update`. Report the length: it is the first number of M9. Carry the
      markers of "A new factory import in a library layer fails the build", "A listed import
      that is gone fails the build", "An added line with an unchanged recorded length fails
      the build", "A recorded length that rises fails the build" and "A removed import lowers
      the recorded length".
- [ ] 2.8 (FR12, FR23, D9, D10) Add `BR/upward-references.txt`, generated from the code, and
      `BR/upward-references.lengths.txt`, with the same two checks and seeded intruders.
      Compare the list with the rules of design D10: a line that no rule resolves stops the
      task until the design is corrected through `/opsx:update`. Report the length. Carry the
      marker of "A generic class that names a record class fails the build".
- [ ] 2.9 Gate of phase 2: `GitScanCoverageSpec` and `GitLayerBoundarySpec` are green,
      `:bootstrap:test --tests '*architecture*'` is green, and `git status` shows no file under
      a `src/main` changed in this group.

## 3. Phase 3: the two packages, the namespaces and the names (FR14, FR15, D1, D8)

- [ ] 3.1 (FR12, D1) Create the packages `P` and `R` under `adapters/git/src/main/java`, each
      with a `package-info.java` that states what the package may import. Grep the `bootstrap`
      tests and the build scripts for rules that select by `adapter.git` or `..adapter..`
      (`BT/LayerReachSpec.groovy` and its `VERTICAL_PACKAGES`, the PIT scope conventions of
      `build-logic`, `adapters/git/verification.gradle`). Extend each so that the two packages
      are mutated, scanned and counted as part of the git adapter. Add the seeded intruder for
      an import of `domain` inside `P`, with the marker of "A factory import in the pair model
      fails the build". Verify by `:bootstrap:test --tests '*LayerReachSpec*'`, by
      `GitScanCoverageSpec`, and by the report that `GitSourceRoots` answers two files more.
- [ ] 3.2 (FR14, NFR-S1, D8) In `gittransfer` add `X/RefNamespace.java`, and give `RegisterRef`
      and `QuarantineRef` a second way to be built, from a namespace and a task key. Delete
      nothing in this task: `RegisterRef.forTask`, `QuarantineRef.forTask` and the three
      constants stay for their callers. Red first: a namespace under `refs/heads/`,
      `refs/tags/` and `refs/remotes/` is refused for a register and a quarantine, and a
      fetched-copy namespace outside `refs/remotes/` is refused. Keep
      `GitTransfer.harvest(Container, String, QuarantineRef)`. Carry the markers of the two
      scenarios of "A namespace that could name a branch is refused". Verify with the specs of
      `gittransfer` and the scoped PIT run.
- [ ] 3.3 (FR14, FR15, NFR-S3, M7, D8) Add `P/PairLayout.java` and `P/PairNames.java`. Hold the
      factory's one layout in `G/FactoryRegisterRefs.java` with the one spelling of the three
      namespaces, add `names(String taskId)`, and let `of`, `quarantine`, `fetchedInPlace`,
      `fetchedTracking`, `TaskBranchRefs.head` and `TaskBranchRefs.tracking` answer from it.
      Then delete what has no caller left: grep `forTask` and the three `NAMESPACE` constants
      over every `src/main` and `src/test`, move each remaining caller to the new way, and
      delete `RegisterRef.forTask`, `QuarantineRef.forTask`, `RegisterRef.NAMESPACE`,
      `RegisterRef.TRACKING_NAMESPACE` and `QuarantineRef.NAMESPACE`. Red first: the names of
      task `PROJ-42` are those of the scenario "The names of a pair are those the adapter
      spelled before". Sweep: `grep -rn "gnomish-factory\|gnomish-quarantine"
      gittransfer/src/main` is empty. Edit the rows of `BT/FactoryRegisterOwnerSpec.groovy` and
      `BT/TaskBranchRefsGateSpec.groovy` that name the speller of a namespace. Carry the
      markers of the two scenarios of "The transfer leaf holds no ref name of the factory".
- [ ] 3.4 (D2) Add the glossary entries of design D2 to `docs/glossary.md`: Pair, Pair reading
      (*Legacy:* `RegisterReading`), Pair standing, Commit relation (*Never:* divergence
      outcome), Pair move, Move outcome, Pair layout, Pair names, Pair site, Delivery, Discard
      grant, and Layer of the git code. Update the type names in the entries Factory register,
      Registered commit, Judged range, Harvest quarantine, Delivery fence, Branch adoption and
      Left register. Task 13.5 checks every type name against the code as built.
- [ ] 3.5 Gate of phase 3: the sweep of task 3.3 is empty, the specs of `gittransfer` and the
      specs of `FactoryRegisterRefs` and `TaskBranchRefs` are green, and both lists of
      `GitLayerBoundarySpec` are as long as after phase 2 or shorter.

## 4. Phase 4: one relation and one standing (FR5, FR13, M5, D5)

- [ ] 4.1 (FR5, D5) Add `P/CommitRelation.java` (`between`, `reaches`) over `CommitGraph` and
      `P/PairStanding.java`. No class of today changes. Red first in `PT`: each of the four
      relations on a real repository, the standing for a register that is the tip, an
      ancestor, a descendant and unrelated, and an unanswered ancestry question thrown as the
      refusal and never returned as a value. Carry the marker of "A register that is an
      ancestor of the tip stands below it".
- [ ] 4.2 (FR5, FR13, M5, D1, D5) The reading with its standing, in one task, because the
      third field of the reading changes its type. Move `RegisterReading`
      (`G/FactoryRegisterRead.java:186`) to `P/PairReading.java` with `standing()` of type
      `PairStanding`, move `G/RegisteredCommit.java` to `P`, and add `P/ObservedPair.java`.
      Make `G/PairRelation.java` derive the standing by `reaches`, with the marker path from
      the layout. Move `G/FactoryRegisterRead.java`, `G/FactoryRegister.java`,
      `G/JudgedRange.java` and `G/HarvestAdmission.java` off `TipRelation`. Build the domain's
      fact in `G/RefTipSource.java` by one exhaustive `switch`, and let
      `G/ForeignRangeRetreat.java` and `G/AdmissionTrailer.java` read through it. Update the
      imports of the reading in every module. Red first: a data-driven spec maps every
      standing to its `TipRelation` and compares the commits, with the marker of "The standing
      maps to every branch fact". This task changes a type and no behaviour: verify with the
      classifier specs, the `BranchShape` specs and the specs of the five classes by name.
      Delete the five lines of `TipRelation` and the line of `EnvelopePaths` in `PairRelation`
      from `factory-imports.txt` and append the length.
- [ ] 4.3 (FR5, FR13, D5) Delete `DivergenceOutcome` and `G/ReplicaRelation.java`, after their
      callers moved in this same task: `G/ReplicaPairReconciler.java:156` and
      `G/OriginReconciliation.java:71` ask `CommitRelation.between`, `G/FactoryRegister.java:137`
      and `G/OriginRegisterArms.java:73` take a `CommitRelation`, `TaskWorktreeGit.reconcile`
      returns nothing, and `OriginReconciliation` gets its own arm for "origin holds no such
      branch". Delete `HarvestRefusedException.verdict()` when a grep finds no reader. Red
      first: the scenarios "A local branch that is missing is not a relation" and "The
      application holds no relation of two commits". Sweep: `grep -rn "DivergenceOutcome"
      --include='*.java' .` is empty. Check `DelegatingDecoratorCompletenessSpec` for the
      decorators of `TaskWorktreeGit`. Delete the four lines and append the length.
- [ ] 4.4 Gate of phase 4: no line of `factory-imports.txt` names `TipRelation` or
      `DivergenceOutcome`, with the marker of "The pair layer does not use the factory's
      branch fact". The reconciler specs, the take lifecycle specs and the classifier specs
      are green by name.

## 5. Phase 5: one verdict of a range (FR6, D6)

- [ ] 5.1 (FR6, D6) Add `P/RangeVerdict.java` with `map`, `P/RangeInspection.java`,
      `P/Inspected.java` and `P/PairTransitionRefusedException.java`. `GnomeRangeInspection`
      answers `RangeVerdict<Inspected>` and gains `under(AdmissionRule)`, which answers a
      `RangeInspection`. The old `RangeVerdict` of the flat package is replaced in this task
      at each of its readers. Set the layer of `GnomeRangeInspection`, `AdmissionRule` and
      `PathPermit` to `record` in `layers.txt` if task 2.6 placed them otherwise. Verify with
      the specs of the inspection by name.
- [ ] 5.2 (FR6, FR12, D6) Move `JudgedRange` to `P/JudgedRange.java` with the two signatures of
      design D6. It answers `RangeVerdict<JudgedRange>` and throws
      `PairTransitionRefusedException` for a standing that takes no commit. Delete
      `JudgedRange.Judgement` in this task, at its three readers (`G/LifecycleRange.java:90`,
      `G/SalvageImport.java:135`, `G/HarvestAdmission.java:113`), which bind the rule through
      `under`. Red first: the scenario "The judgement takes the inspection as a port". Verify
      with the specs of `JudgedRange`, of the lifecycle range and of the salvage import.
- [ ] 5.3 (FR6, D6) Make `HarvestAdmission.admit` take a `RangeInspection` and the fact
      whether the commit closes the round, and answer `RangeVerdict<ObjectId>`. Its callers
      bind the rule: `G/InBoxSnapshot.java:97`, `G/MidRoundHarvestListener.java:152-167`,
      `G/SnapshotJudgement.java:53-55` and `G/InBoxPendingCommit.java:112-114`. Delete
      `AdmittedRange` after the four moved, with the grep. Verify with the harvest and snapshot
      specs by name. Delete the upward references of `HarvestAdmission` to `AdmissionRule` and
      append the length.
- [ ] 5.4 (FR6, D6) Add `G/RangeFailures.java` and route the six translations of design D6
      through it. Leave the three places that keep a `switch`, each with a comment that gives
      its reason. `G/GitOperatorAdmission.java:76-81` reads the verdict and catches no
      exception of `LifecycleRange`. Red first: the two scenarios "A violated range is a
      boundary violation on every path" and "A range that cannot be verified is never a
      violation", one feature per path. Sweep: `grep -rn "new RoundBoundaryViolationException("
      adapters/git/src/main` names `RangeFailures` and the listed exemptions alone. Report the
      hits.
- [ ] 5.5 Gate of phase 5: `grep -rn "AdmittedRange\|JudgedRange.Judgement" --include='*.java'
      .` is empty, and the container harvest specs and the host round specs are green by name.

## 6. Phase 6: one writer and one rule of repetition (FR1 to FR4, FR24, NFR-P2, NFR-R1 to NFR-R3, NFR-S2, M1, M2, D2, D3, D4)

- [ ] 6.1 (FR1, D3) Move `RefTransaction` to `O/RefTransaction.java` as a public value over
      `RefName` and `ObjectId`, and bring its users in `G` to the import. Add `RefWriteOutcome
      GitObjects.write(RefTransaction)`, which judges a refusal through `RefusedWrite`.
      `CommitBuilder` is not touched. Red first in `OT`: a transaction with a verification
      that no longer holds answers a lost race that names the ref, and a held lock answers
      "nothing moved". Run the spec on macOS and through `scripts/linux-specs.sh`. Bring the
      architecture specs the inventory lists for `RefTransaction.java` to the new path.
- [ ] 6.2 (FR2, FR24, D2, D3) Add `P/PairMove.java` with a private constructor and the factory
      methods of design D3, the two of `refuse-task-with-gone-branch` included, and
      `P/OriginPair.java`, whose case `NoBranch` two of them take as the proof of origin's
      answer. Write
      `PT/PairMoveSpec.groovy` as one feature per row of the state table of design D2 and per
      line of its table of writers, a forbidden row included, with no git process. Carry the
      markers of "A closing commit on a diverged pair is refused before git runs", "A gnome
      range is admitted only above a register", "A range judged for another reading moves
      nothing" and "A closing harvest lands on a pair that stands at its register". No class
      of today changes.
- [ ] 6.3 (FR1, FR3, FR4, NFR-R2, D3, D4) Add `P/PairRefStore.java`, `P/ObjectsPairRefStore.java`
      over `GitObjects.write`, `G/RunnerPairRefStore.java` over `RefWrite` (layer `pair` in
      `layers.txt`), `P/FactoryRegister.java` with the package-private `apply(PairMove)`, and
      `P/PairRetry.java` with `TRIES = 3` and `fixed`. The old `G/FactoryRegister.java` is not
      touched: add `P/FactoryRegister.java` to the list of `BT/FactoryRegisterOwnerSpec.groovy`
      with the note "until task 6.15". Write `PT/PairRefStoreIdentitySpec.groovy` on real git:
      the same move through both stores on two copies of one repository gives the same text
      and the same refs, for a move that lands and for one whose verification fails. Write
      `PT/PairRetrySpec.groovy` over a scripted store for `fixed`: "nothing moved" is tried
      three times, a lost race and "unknown" end it at once. Carry the markers of "A write
      over the object store that lost a race answers a lost race", "A held lock answers
      nothing moved on both seams" and "A ref store that stays locked fails the write with
      git's words". Run both specs on macOS and through `scripts/linux-specs.sh`.
- [ ] 6.4 (FR4, NFR-P2, NFR-O2, D4) Add `PairRetry.rebuilt` with `Pass` and `Result`. Extend
      `PT/PairRetrySpec.groovy`: a lost race and "nothing moved" both start the next pass,
      "unknown" ends it, and the sentence of a spent bound names a second writer only after a
      lost race. Prove NFR-P2 for both ways: a feature asserts that `PairRetry` has no
      constructor parameter and no field of a clock, a sleeper or a `Duration`, and that the
      scripted store saw the tries with no call between them. Carry the marker of "A repeated
      move adds no wait of the factory's own".
- [ ] 6.5 (FR2, FR4, D3, D4) Move `G/ReplicaPairReconciler.java:148-178` onto
      `PairMove.movedToOrigin` and `registerBroughtForward` through `PairRetry.rebuilt`. The
      arms of `G/OriginRegisterArms.java:69-113` become the bodies of the two factory methods,
      and the class is deleted in this task: its two callers are the reconciler and the old
      `FactoryRegister.adopt`, whose last caller this task moves, so delete `adopt` and
      `follow` from the old class with the grep. The warning `ORIGIN_REGISTER_BELOW_CLONE` is
      logged by the reconciler from a fact the move carries, until task 9.5. Delete the
      constant `MAX_PASSES` of the reconciler. Verify with the reconciler specs and the take
      lifecycle specs by name, with the stable scenario "A fetched register below the clone's
      is not written", and with the marker of "Three lost races name a second writer".
- [ ] 6.6 (FR2, FR4, D3, D4) Move `G/TaskBranchAdoption.java:84-116` with `:138-159` onto
      `PairMove.headCreated` through `PairRetry.rebuilt`, whose pass locates the branch again.
      Delete its constant `MAX_PASSES` and, with the grep, `createHead` of the old
      `FactoryRegister`. It keeps its failure type and takes the sentence from `PairRetry`.
      Verify with the existing race specs of the adoption and with the four stable scenarios
      of "An adoption holds the register it observed" by name.
- [ ] 6.7 (FR1, NFR-R1, D3) Add `ObjectId GitObjects.writeCommit(CommitRequest)`, which moves
      no ref, beside `GitObjects.commit`, which stays. Give `PairCommitWrite` three new forms
      that build the commit object and answer the `PairMove` that lands it, for a close, for
      an abort and for a birth. The forms of today (`land`, `landAbort`, `createFirst`) stay
      for their callers. Red first in `GT`: for each new form, the commit object exists after
      the call and no ref moved, and applying the move through `PairRetry.fixed` over
      `ObjectsPairRefStore` gives the refs the old form gives. A stand-in that records the git
      calls asserts the order: the object write, then one `update-ref`. Carry the marker of "A
      closing commit is one object write and one ref transaction".
- [ ] 6.8 (FR4, NFR-R3, UX2, D4) Move `G/TaskLifecycleCommitWriter.java:182-220` and
      `G/RegisteredCommitWrite.java:50-58` onto the new forms through `PairRetry.fixed`. The
      catch at `G/TaskLifecycleCommitWriter.java:216` becomes a `switch` over the outcome.
      Log the one INFO line of a repeated move. Remove `@PendingFeature` from the first
      feature of task 1.4. Bring the spec that carries the marker of "A refused write adds no
      pass" for these two writers to three tries. Carry the markers of "A lifecycle commit
      lands after the ref store was busy" and "A lifecycle commit that lost a race fails".
      Verify that the five scenarios of "A write through the task worktree stands on one
      reading" stay green, and the lifecycle specs of both media by name.
- [ ] 6.9 (FR4, D4) Move `G/SalvageImport.java:84-127` with `G/SalvageCommit.java:77` onto
      `PairRetry.rebuilt`: a pass merges over the new tip and answers the move of the new
      form. The catch at `G/SalvageCommit.java:77` goes. Delete the constant `PASSES` of
      `SalvageImport`. Verify with the existing race specs of the salvage import by name.
- [ ] 6.10 (FR4, D4) Move `G/GitOperatorAdmission.java:69-103` with `:151-158` onto
      `PairRetry.rebuilt`: a pass judges the range of the new reading. The catch at `:154`
      goes. Delete its constant `PASSES`. Verify with the existing race specs of the admission
      and with the marker of "An admission that lost a race admits over the new reading".
- [ ] 6.11 (FR1, FR3, M1, D3) Remove the second text of the ref transaction. First the grep:
      no production caller of `PairCommitWrite.land`, `landAbort`, `createFirst`, of
      `GitObjects.commit` or of `CommitRequest.alongside()` is left. Move
      `test-fixtures/…/gitobjects/FixtureCommits.groovy` to `writeCommit` followed by
      `GitObjects.write`. Then delete the three old forms, `GitObjects.commit`, the fields
      `ref`, `expectedTip` and `alongside` of `CommitRequest`, `CommitBuilder.advanceRef`,
      `transaction`, `line` and `checkPrecondition`, and `StaleTipException` and
      `RefusedWriteException` when a grep finds no other thrower. Remove `@PendingFeature`
      from both features of task 1.2, rewritten over the two production writers as they are
      now. Carry the markers of "Both ways of writing render the same transaction" and "A move
      over the object store verifies what it does not move". Verify with the specs of
      `gitobjects` and of `PairCommitWrite`, and bring `BT/GitObjectsBoundarySpec.groovy` and
      list 2 of `GitAnswerBoundarySpec` to the one speller of `"update-ref"`.
- [ ] 6.12 (FR4, NFR-R3, D4) Move `G/WorktreeClosingCommit.java:131-139` onto `PairMove.closed`
      and `G/HarvestAdmission.java:146-155` onto `closed` and `advanced`, each through
      `PairRetry.fixed`. Delete `close` and `advance` of the old `FactoryRegister` with the
      grep. Remove `@PendingFeature` from the second and third feature of task 1.4. Carry the
      markers of "A host closing commit lands after the ref store was busy" and "An admitted
      harvest lands after the ref store was busy". Verify with the host round specs and the
      harvest specs by name.
- [ ] 6.13 (FR2, FR4, FR24, D2, D4) Move the two deletions of
      `refuse-task-with-gone-branch` onto the one writer. First make
      `G/OriginPairListing.java` answer `OriginPair` in place of its own sealed type, at its
      three consumers (`G/UndeliveredFetchClassifier.java`, `G/LeftRegister.java`,
      `G/LeftRegisterAtOrigin.java`), and bring the feature of
      `BT/BranchAloneWriteBoundarySpec.groovy` that lists the one file which constructs
      `NoBranch` to the new type. Then move, through `PairRetry.fixed`, the drop of the
      tracking ref of a gone branch in `G/UndeliveredFetchClassifier.java`
      (`goneTrackingDropped`) and the removal of a left register in `G/LeftRegister.java`
      (`leftRegisterRemoved`). Each keeps its line and its failure of today. Delete
      `dropGoneTracking` and `removeLeft` of the old `FactoryRegister` with the grep, and bring
      the feature of the same spec that lists the files which build a deletion of a register
      to `P/PairMove.java`. Carry the marker of "A left register is removed by a
      transition of the pair", and keep the marker of the stable scenario "A left register is
      removed under the value read" on its test. Verify with the specs of the listing and of the
      two classes, and with the specs of `refuse-task-with-gone-branch` for a gone branch by name.
- [ ] 6.14 (FR2, FR4, NFR-P1, M1, D3, D4) Move the drop of a fetched copy in
      `G/TouchpointFetch.java:118-119` onto `PairMove.fetchedCopyDropped` through
      `PairRetry.fixed`, with its DEBUG line of today, and delete `dropFetchedCopy` of the old
      `FactoryRegister` with the grep. Move `G/TaskBranchCreator.java` onto
      `PairMove.headCreatedAt` through `PairRetry.fixed`. Red first: the scenarios "The branch of a new host task is
      created by a ref transaction", "A taken branch name is answered as already existing" and
      "A head is created at a base only beside no register", and a feature for a creation that
      git refuses with nothing moved three times, which throws the `GitTaskRepositoryException`
      of today. Delete the question `RefLookup.present` after a refusal. A stand-in that
      records the git calls asserts that the creation costs one git process, as today. Verify
      with the specs of `GitTaskRepository.createTask` by name.
- [ ] 6.15 (FR1, NFR-R1, M1, M2, D16) Delete the old writer and sweep. First the grep: no
      production file names a method of `G/FactoryRegister.java`. Delete the class and its
      line in `BT/FactoryRegisterOwnerSpec.groovy`. `grep -rn '"update-ref"' --include='*.java'`
      over every `src/main` names `O/RefTransaction.java` alone, `new RefTransaction(` is
      spelled in `P/FactoryRegister.java` and the fixture alone, `grep -rn '"branch",'
      --include='*.java'` over every `src/main` finds no git command, and `grep -rnE
      "MAX_PASSES|\bPASSES\b" adapters/git/src/main gitobjects/src/main` is empty. Edit
      `BT/FactoryRegisterOwnerSpec.groovy` and `BT/BranchAloneWriteBoundarySpec.groovy` (its row
      for `git branch` becomes "no production file runs it") to the one owner, each with a
      seeded second speller, and add the scan for the two constant names to
      `GitLayerBoundarySpec`. Every spec that carries the marker of "A refused write adds no
      pass" asserts three tries for a writer of the way `fixed`. Prove NFR-R1: run the kill-point specs under
      `bootstrap/src/test/groovy/…/app/killpoint/` by name, and verify by `git diff --stat`
      that this group changed no file of that directory but imports. Carry the markers of "One
      file spells the ref transaction" and "The bound of the tries is declared once". Report
      the greps and their hits.
- [ ] 6.16 (FR2, D2) Make `G/WorktreeResync.java:45` run `git reset --hard` with no commit.
      Red first: the scenario "A resync of the worktree writes no ref", on a real clone with a
      worktree, with a stand-in that records the argv. Verify with the specs of the reconciler
      in host mode by name.
- [ ] 6.17 Gate of phase 6: the conditions of task 6.15 hold, no feature of tasks 1.2 and 1.4
      is pending, and the take, round, harvest, salvage and admission specs of `:adapters:git`
      and the lifecycle specs of `:bootstrap` are green by name, on macOS and through
      `scripts/linux-specs.sh` for the specs of the two stores.

## 7. Phase 7: one delivery and one fence (FR7, FR8, FR9, FR19, FR24, NFR-P1, NFR-R4, M3, M4, D7)

- [ ] 7.1 (FR7, FR8, FR19, FR24, D7) Add `P/OriginLink.java`, `P/Delivery.java`, `P/PairDelivery.java` and `P/OriginRoute.java` with the three
      protocols. No class of today changes. Write `PT/PairDeliverySpec.groovy` over a scripted
      `OriginLink`, one feature per row. For the fence: origin already carries, pushed, refused
      then pushed, refused twice, cut off then confirmed, cut off then absent, cut off then
      silent, interrupted, no origin, origin unanswered. For `pushOrReplace`: pushed, failed
      then listed at the local tip, failed then listed at another tip, failed then a left
      register replaced, failed then the replacement refused, failed then neither listed,
      failed then unanswered. Assert that `url()` is asked once in every feature and count the
      calls of each. Carry the markers of "One delivery asks about origin once", "An
      unanswered question about origin is unverified", "An interrupted push asks origin
      nothing", "Origin silent after a cut-off push is unverified", "A first push that lands
      asks origin nothing", "A first push that failed but landed is delivered" and "A first
      push beside a left register replaces it".
- [ ] 7.2 (FR7, FR24, D7) Add `G/GitOriginLink.java` (layer `pair` in `layers.txt`) over
      `OriginRemote`, `RemoteBranchTip`, `OriginPairListing` and `ClosingPush`, with the push
      over a left register through `GitPush.overLeftRegister`.
      `G/LeftRegisterAtOrigin.java` is not touched yet, so two files call the
      push form: add `GitOriginLink` to the list of
      `BT/GitTransferConstructionBoundarySpec.groovy` with the note "until task 7.6". Verify on
      a real clone with a bare origin that a push through the link sends the ids of one
      reading, with `PushedPairIdentitySpec` green, and that the push over a left register
      gives the outcomes of the measurement of `refuse-task-with-gone-branch` (its design
      D4): replaced, a branch appeared, the register moved. `NoForcePushGuardSpec` stays green
      unchanged.
- [ ] 7.3 (FR8, FR9, UX4, D7) Move `G/ParkDeliveryFence.java` onto `ensureCarried`, with one
      mapping to `ParkDeliveryVerdict`. The five `PARK_FENCE_*` lines and the INFO line
      between the two pushes keep their codes, facts and order. Carry the marker of "A park
      without origin carries no note". Run the stable scenarios of "Delivery fence before a
      park's tracker write" by name, and the log specs of the fence.
- [ ] 7.4 (FR8, FR9, UX3, D7) Move `G/RemoteAttemptDelivery.java` onto `ensureCarried`, with
      one mapping to `AttemptDelivery.Outcome`. Remove `@PendingFeature` from the spec of task
      1.3. Carry the markers of "A park and an external check answer alike after a cut-off
      push", "An external check proceeds when origin carries the commit after a cut-off push"
      and "An external check without origin cannot deliver". Verify with the specs of the
      external check by name.
- [ ] 7.5 (FR19, FR24, NFR-P1, D7) Move `G/FirstPush.java` onto `toOrigin()` once and
      `pushOrReplace` per attempt, under its `GitInfrastructureRetry`, and delete
      `FirstPush.Attempt`. Red first: a spec with the scripted stand-in that counts the git
      commands of three attempts, of one attempt that lands and of one that is refused, and
      asserts the numbers of the code before the task, with the marker of "Three attempts ask
      once whether the clone has an origin". The DEBUG line of a failed attempt and the INFO
      line of a replacement keep their text and order. Verify with the specs of `FirstPush`
      and with the specs of `refuse-task-with-gone-branch` for a register left at origin by
      name.
- [ ] 7.6 (FR24, D7) Move the catch-up push of `G/OriginReconciliation.java` to an origin
      without the branch onto `pushOrReplace`. Then, with the grep that shows no caller of
      `LeftRegisterAtOrigin.replace`, delete `G/LeftRegisterAtOrigin.java` and its line in
      `BT/GitTransferConstructionBoundarySpec.groovy`. Verify with the specs of the
      reconciliation by name, which assert the one WARN of today for every other outcome.
- [ ] 7.7 (FR7, FR9, NFR-R4, UX4, D7) Add `G/DeliveryLog.java`. Move
      `G/BestEffortClosingPush.java`, `G/BestEffortPush.java`, `G/LifecyclePush.java` and the
      remaining pushes of `G/OriginReconciliation.java` onto `push` and the helper. Verify with
      the log specs of each push class, which assert the same event code and facts as before,
      and with the marker of "A best-effort push without origin is silent".
- [ ] 7.8 (FR7, D7) Delete `HarvestAdmission.pushAdmitted` after its one caller,
      `G/MidRoundHarvestListener.java:157`, calls `push` and `DeliveryLog`. Delete
      `G/OriginDelivery.java` after its one holder, `G/GitOperatorAdmission.java:68`, calls
      `push` and maps the outcome. Delete `PushOutcome` with the grep. Verify with the specs of
      the listener and of the admission by name. Delete the lines that left
      `HarvestAdmission` from `factory-imports.txt` and append the length.
- [ ] 7.9 (M3, M4, D16) Sweep and gate of phase 7. `new ClosingPush(` is spelled in
      `GitOriginLink` alone, `GitPush.overLeftRegister` is called by it alone, and the files
      that construct `OriginRemote` are that one and the exemptions of design D16. Edit
      `BT/FactoryRegisterOwnerSpec.groovy` (the holders of `ClosingPush`), and add to
      `GitLayerBoundarySpec` the list of `OriginRemote` holders and the list of the two files
      that call `pushOrReplace`, each with a seeded intruder. Carry the markers of "One file
      asks the delivery's question about origin" and "One file sends the push over a left
      register". Report the greps and their hits. The spec of task 1.3 is not pending, and the
      push, park and first-push specs are green by name.

## 8. Phase 8: the small owners and the two conditional fixes (FR10, FR16, FR17, FR25, NFR-P3, D12, D13, D14, D22)

- [ ] 8.1 (FR10, D12) Only if task 1.1 was red: build the branch refspec of
      `G/TouchpointFetch.java` from `PairNames.head()`. Check
      `G/UndeliveredFetchClassifier.java` and the recognition of a missing remote ref against
      the message git prints for a full name. Remove `@PendingFeature` from the spec of task
      1.1 and run it on macOS and through `scripts/linux-specs.sh`, with the locator specs and
      the take specs by name. Carry the markers of "A tag named like the task branch is not
      fetched as the branch" and "A tag alone is not a branch".
- [ ] 8.2 (FR16, NFR-P3, D13) Add `O/GitDirectory.java` with `of(Path)`, which asks git under
      `GitInvocation`, and a second `GitObjects.open` that takes it. The `open` of today stays
      for its callers. Add `O/GitDirectory.java` to the list of `BT/GitLaunchBoundarySpec.groovy`
      as a launcher of git. Red first in `OT`: the scenarios "A worktree answers the clone's
      git directory" and "A directory git cannot answer for opens nothing", on a real clone
      with a linked worktree, on macOS and through `scripts/linux-specs.sh`.
- [ ] 8.3 (FR16, NFR-P3, D13) Move the six sites of design D13 to the owner. An opener built in
      a constructor asks at its first read. Then delete the `GitObjects.open` that takes a
      `Path`, with the grep. Remove `@PendingFeature` from the spec of task 1.5, if one was
      written. Red first: the scenarios "The law reader takes the directory from the same
      owner" and "Wiring starts no git process". Sweep: `grep -rn 'resolve(".git")'
      --include='*.java'` over every `src/main` shows no opener of `GitObjects`. Verify that
      `adapters/build.gradle` gained no project. Report the hits.
- [ ] 8.4 (FR17, D14) Add `O/ShowRefLine.java` and use it in `G/RefLookup.java`,
      `O/RefRead.java` and `G/ShownPair.java`. Red first: the scenario "A ref that only ends
      like the asked name is not taken", for the three readers. Keep the lists of
      `RefReadBoundarySpec` and `PairReadBoundarySpec` in step.
- [ ] 8.5 (FR25, D22) Only if task 1.6 was red. Add `PairMove.registerCopied` with its row in
      `PT/PairMoveSpec.groovy`: it verifies that the head is absent, sets the register to the
      observed one under the value read, and creates it when the clone holds none. A standing
      with a head is refused. No class of today changes. Carry the marker of "A clone without
      a head takes origin's register".
- [ ] 8.6 (FR25, NFR-P1, D22) Only if task 1.6 was red. Make `G/TaskBranchLocator.java` read
      the clone's pair once in place of the presence check of `:111`, fetch with the register
      in its tracking copy, and apply `registerCopied` through `PairRetry.rebuilt` when the
      observed register differs from the clone's. Delete `TouchpointFetch.Landing` and
      `FactoryRegisterRefs.fetchedInPlace` after the grep shows no caller. Remove
      `@PendingFeature` from the spec of task 1.6. A stand-in that records the git calls
      asserts that a touchpoint whose register equals origin's sends no ref transaction. Carry
      the markers of "A register under a head is not moved by a fetch" and "A register that
      equals origin's costs no write". Verify with the locator specs, the `status` and `usage`
      specs, the specs of the claimless cleanup, the four stable scenarios of "An adoption
      holds the register it observed" and the stable scenario "A third party's fetch brings
      the branch without its register" by name, on macOS and through `scripts/linux-specs.sh`.
- [ ] 8.7 Gate of phase 8: no spec of group 1 is pending. For each of Q1, Q2 and Q3 the report
      says "fixed" with the task, or "refuted" with the measurement. The sweep of task 8.3 is
      empty.

## 9. Phase 9: refusals, observers and parameters (FR12, FR15, FR21, FR22, NFR-O1, NFR-R6, D8, D10, D19)

- [ ] 9.1 (FR22, NFR-R6, D19) Add `R/Unread.java`, `R/Read.java` and the interface
      `R/Refusals.java` with its three methods, and `G/GitRefusals.java`, which takes over
      `GitRefusal` and builds `BranchTipUnavailableException` and
      `CloneRefFormatRefusedException` with the constructors and arguments of today. Build the
      runner seam with it. No library class changes its imports yet. Red first: a spec gives
      every kind of `Unread` to `GitRefusals` and compares the type, the message, `reason()`
      and `cutOff()` with the exception the library class builds today for the same facts.
      Carry the marker of "An unanswered read reaches the application as before", through a
      claimed run with the scripted stand-in.
- [ ] 9.2 (FR22, D19) The classes that only throw: `GitReadGate`, `RefLookup`, `HeadRead`,
      `ShownRef`, `VerifiedTip`, `TagBaseFetch`, `RefreshedTip` and `FactoryCloneRefFormat`.
      Each builds an `Unread` and throws what `Refusals` builds. Verify with the specs of each
      class by name, which assert the same exception type and message as before, and carry the
      marker of "A clone on another ref backend is refused as before". Delete the eight lines
      from `factory-imports.txt` and append the length.
- [ ] 9.3 (FR22, D19) The reading of the pair: `ShownPair`, `PairRelation`, `PairAnswer` and
      `FactoryRegisterRead`. `ShownPair` answers `Read<ShownPair>`, `PairAnswer.Unread` holds
      an `Unread`, and the catch at `G/FactoryRegisterRead.java:89` becomes a case. Each reader
      of `PairAnswer.Unread` in the record layer that threw the held exception asks
      `GitRefusals`. The invariant of `fix-torn-pair-read` does not change: verify with the
      specs of the pair reading and of its torn-read cases by name. Delete the four lines and
      append the length.
- [ ] 9.4 (FR22, D19) The callers: `HostBranchProbe` (`reasonOf` for `HeadPosition.Unread`),
      `WorktreeClosingCommit` and `HarvestAdmission` (the evidence from the message of the
      built failure), `TaskBranchLocator` and `UndeliveredFetchClassifier`. Red first: the
      scenario "A read the library guards with a value throws nothing", and a spec that
      compares the text of `HeadPosition.Unread` and of the two evidences with the text before
      the task. Add to `GitLayerBoundarySpec` the list of the files that spell `new
      BranchTipUnavailableException(`, with a seeded intruder and the marker of "One file
      builds the exception of an unread ref". Delete the five lines and append the length.
- [ ] 9.5 (FR21, NFR-O1, UX4, D8, D19) Add the observer `P/PairEvents.java`, the record
      `P/PairSite.java`, `G/PairEventLog.java` and `FactoryRegisterRefs.site(Path, String)`.
      Route every coded line of `ReplicaPairReconciler` and the line of a repeated move
      through the observer, at the place the line is written today. Red first: the scenarios
      "A discarded local line keeps its coded line" and "A coded line names the task by its
      id", for a task whose id differs from its branch key, and a log spec per event that
      compares code, level and facts with the line before the task. Delete the line of
      `OperatorEvent` in the reconciler and append the length.
- [ ] 9.6 (FR21, UX4, D19) Route the remaining lines of the pair's process classes that name a
      task through `PairEvents`: the two lines of `G/TouchpointFetch.java:113` and `:123`, the
      INFO line between the two pushes of the fence, and the three INFO lines of
      `refuse-task-with-gone-branch` (a left register removed, a tracking ref removed, a
      register replaced at origin). Verify with a log spec per line that compares level, text
      and facts with the line before the task.
- [ ] 9.7 (FR21, NFR-O1, UX4, D10, D19) Add the observer `R/GitRunEvents.java` with a default
      that does nothing, and `G/GitRunEventLog.java`, which reads `ShutdownPhase`. Route the
      three coded lines of `G/GitProcessRunner.java:387`, `:399`, `:433` through it, and the
      record of a launch if task 0.4 found the emitter of `add-subprocess-access-log`. Wire it
      in `bootstrap`. Replace `LogText.forLog` at `G/RemoteDefaultBranch.java:97` by the method
      of `UntrustedText`. Add `R/DoNotMutate.java` after `O/DoNotMutate.java`, use it in
      `G/GitNetworkCommands.java:121`, and name it in the mutation convention where
      `gitobjects` names its own. Red first: the scenarios "A killed git command keeps its
      coded line" and "A runner without an observer runs silently". Delete the four lines
      (`OperatorEvent`, two of `logtext`, `DoNotMutate`) and append the length.
- [ ] 9.8 (FR12, D10) Add the port `P/DiscardGrant.java` and `G/TenureDiscardGrant.java` over
      `ClaimEpochSource` and `ForeignRangeRetreat`. `ReplicaPairReconciler.forWorktree` and
      `forClone` take the grant in place of `ClaimEpochSource`. Their callers are
      `G/GitTaskWorktrees.java:63` and `G/ContainerResumeBranch.java:63`. Red first: the
      scenario "A pair class that needs a fact of the record takes it through a port". Verify
      with the reconciler specs by name. Delete the two imports and the upward reference and
      append both lengths.
- [ ] 9.9 (FR12, D10) Give `GitInfrastructureRetry` a `Pause` of `R` in place of
      `TimeEquipment`. Its constructors are in `bootstrap` and in the classes that take a
      retry. Verify with the specs of the retry by name. Delete the line and append the
      length.
- [ ] 9.10 (FR12, D10) Move `FactoryRegisterRead.snapshotOf` to `G/GitAttemptChanges.java` and
      `FactoryRegisterRead.envelopeRevision` to the record layer beside `G/GitShowTip.java`.
      `FactoryRegisterRead.observed` takes an `ObservedPair`, as `PairMove.headCreated` does
      since task 6.2, and its callers in the record layer build it. Verify with the specs of
      `DeliveredBranchReader`, `TaskBase` and `RefTipSource` by name. Delete the lines of
      `ClosedRound`, `EnvelopePaths` and `BranchLocation` that left and append both lengths.
- [ ] 9.11 (FR15, D8, D19) Give the entries of `ClosingPush`, `HarvestAdmission`,
      `TouchpointFetch`, `WorktreeClosingCommit`, `PairCommitWrite`, `FactoryRegisterRead`,
      `LeftRegister` and `OriginPairListing` a `PairSite` or a `PairNames` in place of a task
      id. Their callers in the record layer derive it through `FactoryRegisterRefs`. Verify
      with the specs of each class by name. Delete the lines of `TaskIdSanitizer` and
      `InvalidTaskIdException` and append both lengths.
- [ ] 9.12 (FR15, D8) Give `LocalBranchTip`, `RemoteBranchTip`, `HostBranchProbe` and every
      other class of layer `git` that calls `TaskBranchRefs` or `FactoryRegisterRefs` a
      `RefName` or a `BranchName` in place of a task id. Verify with the specs of each class by
      name, and carry the marker of "The pair model has no task id in its signatures". Delete
      the upward references and append the length.
- [ ] 9.13 Gate of phase 9: `factory-imports.txt` holds no line of
      `BranchTipUnavailableException`, `CloneRefFormatRefusedException`, `operatorevent` but
      that of `GitVersionCheck`, `logtext`, `TimeEquipment` or `TaskIdSanitizer`. The log specs
      of this group and the claimed-run specs for an unread ref are green by name.

## 10. Phase 10: the library's answers and the mappers (FR13, UX5, M11, D10, D18)

- [ ] 10.1 (FR13, D18) Add `P/BranchSighting.java` and `G/BranchLocations.java`.
      `TaskBranchLocator` and `UndeliveredFetchClassifier` answer the sighting. The five
      holders of a locator in the record layer map. Red first: the scenario "A location
      survives the way to the port and back" and a data-driven spec over every case. Verify
      with the locator specs by name. Delete the lines and append both lengths.
- [ ] 10.2 (FR13, D18) Add `P/HeadAdoption.java` and `G/BranchAdoptions.java`.
      `TaskBranchAdoption` takes a sighting, answers the adoption and throws none of the three
      exceptions. Its callers in the record layer map. Red first: a spec that gives every
      member to the mapper and asserts the port's value or the port's exception of today, with
      the marker of "Every answer of the library has a word of the port". Verify with the
      adoption specs and the take routing specs by name. Delete the five lines and append the
      length.
- [ ] 10.3 (FR13, D18) Add `P/Reconciliation.java` and `G/Reconciliations.java`. The reconcile
      answers it, and the mapper throws `DivergedBranchException` for the case without a
      grant. Verify with the reconciler specs and with the specs of `TakeResumeBootstrap` and
      `AdmitCommand` by name, which assert the exception of today. Delete the line and append
      the length.
- [ ] 10.4 (FR13, FR24, D18) Add `P/LeftRegisterClearing.java` and `G/LeftRegisterClearings.java`.
      `LeftRegister.clear` answers the clearing and throws none of the three exceptions. The
      two creations (`G/GitTaskRepository.java`, `G/GitObjectsTaskRepository.java`) map. Red
      first: a spec that gives every member to the mapper and asserts the exception, the
      reason and the message of today. Verify with the specs of `refuse-task-with-gone-branch`
      for a left register on both media by name. Delete the lines and append the length.
- [ ] 10.5 (FR13, UX5, D18) Add `BaseKind`, `OriginReach`, `BaseFetch` and the sealed
      `BaseRefusalCause` in `R`, with one record for each site of task 1.7 that carries exactly
      the facts that site's text holds, and `G/BaseAnswers.java` with the mapping of the kind,
      of the reach and of every cause to its text and remedy. This task changes no caller. Red
      first: for every cause, the mapper's report equals the committed snapshot of task 1.7.
      Carry the marker of "A cause carries the facts its report prints".
- [ ] 10.6 (FR13, UX5, D18) Move `G/BaseRefresh.java`, `G/TagBaseFetch.java`,
      `G/CommitBaseFetch.java`, `G/RefreshedTip.java`, `G/RemoteBaseRef.java`,
      `G/FetchRefusal.java` and `G/UndeliveredBase.java` onto `BaseFetch`, in one task, because
      the answer type passes through all seven. Every site of task 1.7 answers its cause, and
      its text and remedy are deleted where `BaseAnswers` now holds them. The check
      `CheckoutName.violation` moves in front of the call, in the record layer.
      `G/GitBaseRefs.java` and `G/ResumeBaseResolution.java` map. Verify that the spec of task
      1.7 is green against the mapped reports, with the marker of "Every cause of a refused
      base keeps its report", and with the specs of the base refresh and of the resume base
      by name. Delete the seventeen lines and append the length.
- [ ] 10.7 (FR13, D18) Add `DefaultBranchRead` in `R`. `RemoteDefaultBranch` answers it, and
      `BaseAnswers` builds `DefaultBranchDiscovery` and the `DefaultBranch`. Verify with the
      specs of the default-branch discovery by name. Delete the two lines and append the
      length.
- [ ] 10.8 (FR13, D10) Add `G/GitVersionGate.java` with the refusing form of
      `G/GitVersionCheck.java:89-120` and its coded line, and move its callers. Then delete
      `verify()` from `GitVersionCheck`, which keeps `assess()`. Verify with the startup specs
      and the `doctor` specs by name. Delete the two lines and append the length.
- [ ] 10.9 (FR13, M9, M11, D16) Sweep and gate of phase 10. Add to `GitLayerBoundarySpec` the
      list of the files that construct each mapped port type, with a seeded intruder, and the
      marker of "One file builds each word of a port". Verify by `git status` and `git diff
      --stat` against the base of the change that no file under `application/src/main` or
      `domain/src/main` changed in groups 9 and 10 but those of task 4.3. `factory-imports.txt`
      is empty and the last line of its record is 0. If a line remains, name it and stop. The
      specs of the base refresh, of the locate, of the adoption and of the reconcile are green
      by name.

## 11. Phase 11: the package moves, layer by layer (FR11, FR26, M10, NFR-R5, D9, D17, D20, D21)

- [ ] 11.1 (D20) Before the first move: rebase on `main`, run the gate of phase 10 again, and
      verify by the report of task 0.4, read again, that none of the eight other active
      changes that edit `adapters/git` is in flight. Split the classes of layer `git` in
      `layers.txt` into three batches and those of layer `pair` into two, each of at most
      fifteen classes, so that no batch names a class of a later batch of its own layer that
      is not public yet. Write the batches into tasks 11.3 to 11.7 through `/opsx:update`, and
      add a task per further batch if a layer needs more.
- [ ] 11.2 (D17) Sort the specs of the classes of the two library layers by the rule of design
      D17. List in the report: the specs that move with their subject, the specs that stay in
      `:adapters:git` because they name a class of the record layer, and the helpers under
      `GT` that are no spec and that a moving spec uses (`ScriptedGit`, `ActsAfterGitCall`,
      fixtures). Write the three lists into tasks 11.3 to 11.7 through `/opsx:update`, each
      spec and helper with its batch. This task moves nothing.
- [ ] 11.3 (FR11, FR26, D9, D21) Move the first batch of layer `git` into the package `R`: the
      package line, the imports in every module, and `public` where the compiler asks for it.
      Move the specs of the batch into `RT`, and the helpers of the batch into `test-fixtures`.
      Delete the lines of the batch from `layers.txt`. Bring every architecture spec the
      inventory lists for a file of the batch to the new path. Verify by the compile of every
      module, the specs of the batch, `:bootstrap:test --tests '*architecture*'`, and the grep:
      no file of the batch under `G` or `GT`, and no import of `adapter.git.<Class>` for a
      class of the batch in any module. Report the number of types made public, the number of
      files `GitSourceRoots` answers before and after (equal), and the specs that stay behind.
- [ ] 11.4 (FR11, FR26, D9, D21) Move the second batch of layer `git`, as task 11.3.
- [ ] 11.5 (FR11, FR26, D9, D21) Move the last batch of layer `git`, as task 11.3. Verify that
      `layers.txt` holds no line of layer `git`.
- [ ] 11.6 (FR11, FR26, D9, D21) Move the first batch of layer `pair` into the package `P`, as
      task 11.3, with the specs into `PT`.
- [ ] 11.7 (FR11, FR26, D9, D21) Move the last batch of layer `pair`, `RunnerPairRefStore` and
      `GitOriginLink` included, as task 11.3. Verify that `layers.txt` holds no line of layer
      `pair`.
- [ ] 11.8 (FR11, FR12, M10, D9) Sweep and gate of phase 11. `upward-references.txt` is empty
      and the last line of its record is 0. Add the scans of `GitLayerBoundarySpec` for the
      two namespace literals and for a WARN or ERROR call in `P` and `R`, each with a seeded
      intruder. `GitScanCoverageSpec` is green. Carry the markers of "The adapter's package
      holds the record layer alone", "The library holds no warning call" and "The library
      names no ref namespace of the factory". Report the count of types in `adapter.git`
      beside 186. `:adapters:git:test` is green as a whole, once, because every class of the
      module moved or changed an import.

## 12. Phase 12: the module split (FR20, FR26, M6, M13, M14, G4, G5, D17, D21)

- [ ] 12.1 (FR20, FR26, D17, D21) Create the module `:gitrun`: `settings.gradle`,
      `gitrun/build.gradle` after the convention of `gitobjects`, with the edges of design D17,
      its `layering` allowlist, the mutation convention with `R/DoNotMutate.java`, and
      `testImplementation project(':test-fixtures')`. Move the directories of `R` and `RT` into
      it with `git mv`. Add the edge to `adapters/git/build.gradle`, to `test-fixtures` and to
      the allowlist of every module the layering gate names. Write `gitrun/gradle.lockfile`
      with `--write-locks`. Add the two directories of the module to `GitSourceRoots`:
      `GitScanCoverageSpec` is red before that edit and green after it. Place one seeded
      offender in the module through the intruder fixture of the walking specs and report that
      each spec of the inventory read it. Verify by the compile of every module, `:gitrun:test`
      as a whole (the first test run of the module), and the layering gate. Carry the markers
      of "The generic git module depends only on the library below it and two leafs", "The
      generic module cannot name the pair" and "A gate sees a class of a library module".
- [ ] 12.2 (M14, D17) The first mutation run of `:gitrun`: `./gradlew
      :gitrun:pitestVerifyAllKilled -PpitScope='com.github.oinsio.gnomish.gitrun.*'`. Report the
      number of mutants and every survivor with its class. This task writes no test. If
      survivors exist, write them into task 12.6 through `/opsx:update`, one task per at most
      five classes.
- [ ] 12.3 (FR20, FR26, D17, D21) Create the module `:gitpair` the same way, with `P` and `PT`,
      its lockfile, its two directories in `GitSourceRoots` and its seeded offender. Verify by
      the compile of every module, `:gitpair:test` as a whole, and the layering gate. Carry
      the markers of "The pair module depends only on the git library and two leafs" and "The
      git library and its adapter are separate projects".
- [ ] 12.4 (M14, D17) The first mutation run of `:gitpair`, as task 12.2, with the package
      `com.github.oinsio.gnomish.gitpair.*`.
- [ ] 12.5 (FR20, M6, D17) Bring the build conventions to the two modules: the PIT scope, the
      verification conventions, and the specs of `bootstrap` that list modules. Add a spec
      with a seeded import of `domain` in a source of each module that asserts the compile
      fails, with the marker of "A factory import in a library module does not compile".
      Carry the markers of "Only the git adapter and the composition root declare the two
      library modules", "The application cannot name the two library modules", "Modules
      resolve as distinct Gradle projects" and "Both lists are empty when the library is cut
      out". If the gate reports a third production module that must declare one of the two,
      correct the scenario through `/opsx:update`.
- [ ] 12.6 (M14, D17) Only if task 12.2 or 12.4 reported a survivor: write the missing spec
      for each class in the module of the class, naming no class of the record layer, until
      `pitestVerifyAllKilled` of the module is green. A spec that stays in `:adapters:git` is
      not moved or copied: the new spec tests the class through its own entries.
- [ ] 12.7 (G5, D17) Verify the claim of G5 by a dry run in a temporary directory outside the
      repository: copy the directories `gittransfer`, `gitobjects`, `gitrun`, `gitpair`,
      `subprocess` and `untrustedtext`, and grep their `src/main` for an import of any other
      package of `com.github.oinsio.gnomish`. The grep is empty. Report it. Gate of phase 12:
      the layering gate, `:gitrun:pitestVerifyAllKilled` and `:gitpair:pitestVerifyAllKilled`
      are green, and `:bootstrap:test --tests '*architecture*'` is green.

## 13. Phase 13: the record of the code (FR18, D10, D11, D15, D17)

- [ ] 13.1 (FR18, D15) Run `grep -rn "Kept in sync with"` over the `src/main` of the five git
      modules and compare each marker with design D15. Correct the rows of
      `docs/sync-pair-registry.md` and the comments for the pairs of design D15:
      `GitAttemptPersistence` with `EnvironmentAttemptPersistence`, `GitTaskRepository` with
      `GitObjectsTaskRepository`, `WorktreeSalvage` with `EnvironmentSalvage`,
      `MidRoundPushListener` with `MidRoundHarvestListener`, and `RefLookup` with `RefRead`.
      Check each row's text against the code as built. Add the two dissolved twins (the ref
      transaction, the delivery fence) to the record of dissolved pairs.
- [ ] 13.2 (FR18, D11, D15) Declare the pair of the two checks of an object id and of a branch
      name (`gitobjects` and `X/GitPush.java`): markers at both ends and a registry row. Write
      the identity spec in `bootstrap`, with the marker of "The two checks of an object id
      agree".
- [ ] 13.3 (FR18) Write a spec in `bootstrap` that reads the rows of the registry which name a
      class of the five git modules, and asserts that every class and every `Class.method` a
      row names exists. Red first on the row that names `BestEffortPush.closing`. Carry the
      marker of "A row names no method that is gone".
- [ ] 13.4 (D10, D17, D21, G5) Write the ADR on the layers and modules of the git code, under
      the next free number in `docs/adr/`: the three layers, the five modules and their edges,
      the two leaves, the rule of design D10, the ports and observers the library declares,
      the decision of design D11, the owner of the roots of design D21, and what NG1 to NG3 of
      the proposal leave. Add the notes of design D17 to
      `docs/adr/0008-git-transfer-policy.md` and `docs/adr/0012-git-invocation-policy.md`.
      Verify that each names only files under `docs/` and classes that exist.
- [ ] 13.5 (UX1, UX3) Bring `docs/guides/operator-guide-run.md` in line where it describes an
      external check whose delivery could not be verified. Verify by a grep for "could not be
      verified" in `docs/guides/`. Check the glossary entries of task 3.4 against the type
      names as built, and correct each entry whose type has another name.
- [ ] 13.6 Gate of phase 13: the specs of tasks 13.2 and 13.3 are green, and `grep -rn
      "temporary-docs" docs/adr docs/glossary.md docs/sync-pair-registry.md` is empty.

## 14. Phase 14: integration (M1 to M14)

- [ ] 14.1 (M1 to M8, M10, M11, M13) Run the sweeps of tasks 3.3, 4.3, 5.4, 6.15, 7.9, 8.3,
      10.9, 11.8 and 12.7 once more and report each count beside the number of the proposal's
      metric.
- [ ] 14.2 (M9) Read `BR/factory-imports.lengths.txt` and `BR/upward-references.lengths.txt`
      and report every line of both beside the first lengths of tasks 2.7 and 2.8. Both end
      at 0, and no line is higher than the one before it. The spec holds the same, so this
      task reads two files and no history.
- [ ] 14.3 (M12, M14) Run `scripts/linux-specs.sh` for the specs named in the header, then the
      root `./gradlew check` once. Run `scripts/check-spec-contract.sh` and
      `scripts/check-merged-specs.sh model-branch-register-pair`. All green.

## Operator follow-up

- The owner of `refuse-task-with-gone-branch` confirms or refuses the named exception to
  "the factory never forces a push" (its Q1) before this change starts. Task 0.3 reads the
  outcome.
- The owner of `add-subprocess-access-log` writes its emitter in `GitProcessRunner` against
  the observer `GitRunEvents` if that change lands after this one (design D10).

This change edits no file under `.claude/` or `.gnomish/`.
