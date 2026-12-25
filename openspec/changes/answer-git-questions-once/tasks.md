# Tasks: answer-git-questions-once

Traceability: FR, NFR, UX and M IDs from `proposal.md`; decisions D1 to D16 from `design.md`.
This change starts after `fix-torn-pair-read` is archived.
TDD per `.claude/rules/testing.md`: every task's spec is written red first, and every scenario of
the delta gets its marker `// Scenario: git/git-answers / <title>` with the test that exercises
it.
Per-task verification follows `.claude/rules/verification-scope.md`: the named specs, the
compile of the touched modules, Spotless, and `pitestVerifyAllKilled -PpitScope=<the task's
classes>`. The root `check` runs once, in group 12.
Specs whose subject is git's own behaviour (group 1 and the owner specs of groups 2 to 9) also
run through `scripts/linux-specs.sh`, from a standalone clone, with the same `--tests` arguments.
A failure of git is produced on a real repository where that is possible (a loose object file
overwritten with garbage, an object file removed, a lock file left in the ref store) and by the
scripted git stand-in (`ScriptedGit`, `stand-in.sh`) where it is not (a command cut off, a
configuration read that fails after the refs were read).

Path prefixes: `G` = `adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git`,
`GT` = `adapters/git/src/test/groovy/com/github/oinsio/gnomish/adapter/git`,
`O` = `gitobjects/src/main/java/com/github/oinsio/gnomish/gitobjects`,
`OT` = `gitobjects/src/test/groovy/com/github/oinsio/gnomish/gitobjects`.

## 1. Measurements and the consequences before the fix (FR1, M2, M5, D1, D5, D6, D9, D16)

- [ ] 1.1 (FR1, M5, D1) Write `OT/GitExitCodeFactsSpec.groovy` on a real repository at the git
      floor. For each row of the table of D1 it runs the command for "yes", for "no" and for one
      failure (a damaged object, a missing commit, a configuration that cannot be read) and
      records the exit code. Verify that it passes on macOS and, through `scripts/linux-specs.sh`,
      on Linux. A code that differs from the table of D1 stops the group: correct D1 through
      `/opsx:update` before group 2.
- [ ] 1.2 (FR4, D5) In the same spec measure `cat-file -e <id>` and `cat-file -e <id>^{commit}`
      for a missing object, a loose object that holds garbage, and an id that names a blob.
      Verify on both platforms that the results match the Context of `design.md`.
- [ ] 1.3 (FR4, D5) In the same spec hold every row of the table "What git says about one commit
      id" of the Context of `design.md`: a held commit on a sound store, an id that is not held,
      a truncated pack index, an `objects/pack` directory that cannot be opened, an `objects/xx`
      directory that cannot be opened, a loose object that holds garbage, a clone with no
      `objects` directory, and an id that names a tree. For each row record the exit code of
      `rev-parse --verify --quiet --end-of-options <id>^{commit}` and the line `cat-file
      --batch-check` prints for the id on standard input. Verify on macOS and on Linux that the
      results match the table. The rows with a directory that cannot be opened are skipped when
      the spec runs as root, and the task report says so. A row that differs on Linux stops the
      group: correct D5 through `/opsx:update` before group 4.
- [ ] 1.4 (FR14, D16, Q1) Measure `rev-parse --verify --quiet --end-of-options <rev>^{commit}`
      for a full ref name, a short name, a full id, an abbreviation in lower and in upper case,
      an abbreviation that does not resolve, a name that does not exist, and `<root>^`. Measure
      `rev-parse --verify --quiet --symbolic-full-name --end-of-options <rev>` for a branch
      name, an abbreviated id, a full id and a name that does not exist. Verify on both
      platforms that the results match the Context of `design.md` and the rows
      `RESOLVES_COMMIT` and `NAMES_REF` of D1.
- [ ] 1.5 (FR5, D6) Measure `ls-tree <commit> -- <path>` for a held path, a path that is not
      there, a directory, a path with `*` and `[` in its name, a path with a leading `:` (for
      example `:README.md` in a tree that holds `README.md` and no `:README.md`), and a commit
      whose tree object is removed, on the `GitExec` seam and on the `GitRunner` seam. Verify on
      both platforms that each path matches itself only. If the path with a leading `:` finds
      another entry on the `GitRunner` seam, the task report names the argument or the
      environment entry that makes it literal, for task 5.1.
- [ ] 1.6 (FR3, M2) Write a red spec `GT/AncestryFailureConsequenceSpec.groovy` on a real
      reftable clone with a damaged commit object between the clone's register and origin's tip.
      It drives `ReplicaPairReconciler.reconcile` for a diverged branch under a tenure with no
      register at origin, and `FactoryRegisterRead.at` for a branch above its register. It
      asserts that the register is not deleted and that the branch is not `Diverged`. Verify
      that both features fail on the current code. A feature that passes means the consequence is
      refuted: record the measurement in the task report and drop the matching row of D4.
- [ ] 1.7 (FR5, M2) Write a red spec on a real bare clone in which the blob of `state.json` at
      the registered commit is overwritten with garbage. It asserts that
      `readRecordedTask` does not answer the initial state (closed by task 7.4a of
      `fix-torn-pair-read`; expect this assertion green and say so in the report), that neither
      `TakeContainerResumeBootstrap` nor the host take (`TakeResumeBootstrap`) takes a damaged
      `task.json` for a delivered task, and
      that `TaskLifecycleCommitWriter.registeredState` does not answer an empty list. Verify that
      each fails on the current code, or record the refutation as in 1.6.
- [ ] 1.8 (FR8, M2) Write a red spec with `ScriptedGit` answering `remote get-url origin` with
      exit 128, and once with a cut-off command. It asserts that `ParkDeliveryFence` does not
      answer `Delivered`, that `FirstPush.deliver` does not return silently, and that
      `UndeliveredFetchClassifier` does not answer `NotFound`. Verify that each fails on the
      current code, or record the refutation. In the same spec write two features that pass on
      the current code and must keep passing: `LifecyclePush.pushAfter` and
      `HarvestAdmission.pushAdmitted` return normally when the question about `origin` is not
      answered. Add for each a red feature that the skipped push writes one WARN with git's
      words.
- [ ] 1.9 (FR9, M2, D9) Write a red spec on a real reftable clone in which the ref transaction
      is refused while both refs keep their expected values: a file `tables.list.lock` left in
      the `reftable` directory. It asserts that the failure of `ReplicaPairReconciler` after its
      passes does not name a second writer, and that `CommitBuilder` does not throw
      `StaleTipException`. Verify that both fail on the current code, or record the refutation.
      Add two features that pass on the current code and must keep passing. In the first the
      lock is removed after the first refused pass, and the reconciliation succeeds. In the
      second the lock stays, and the number of `update-ref` invocations equals the number of
      passes of today. Record in the task report how long one refused transaction took, against
      the 0.2 s of the Context.
- [ ] 1.10 (FR7, FR6, M2) Write red features for `WorktreeSalvage.hasLeftovers` with a failing
      `git status` (it must not answer "no leftovers"), for `HarvestedStateCommitCheck` with a
      failing read of the second parent (it must not pass), and for `SnapshotJudgement` with a
      failing message read (it must not report a boundary violation). Verify that each fails on
      the current code, or record the refutation.
- [ ] 1.11 (FR14, UX3, D16) Write features on a real clone that pass on the current code and must
      keep passing through every later group: a law bound at the revision `refs/heads/<branch>`
      through `LawSources` resolves to the branch's commit, a pin without a kind resolves the
      same way on a resume, and `CommitBaseFetch` resolves the first seven characters of a held
      commit, in lower and in upper case, with no fetch. Verify that all pass on the current
      code. Scenarios "A base given as a full ref name" and "A base given as an abbreviated
      commit id".
- [ ] 1.12 (FR2, D2) Write a feature that passes on the current code and must keep passing:
      with `ScriptedGit` interrupting `merge-base --is-ancestor`, the listing of
      `TaskBranchLister` throws the refusal, and with `merge-base` exiting 128 the branch is
      listed as a row that was not read. Verify that it passes on the current code. Scenario "An
      interrupted question stops a listing of branches".

## 2. The answer type, the table, the seam port and the names (FR1, FR2, FR10, NFR-S1, D1, D2, D3, D10)

- [ ] 2.1 Re-read every file named in the single-owner table of D15 as `fix-torn-pair-read` left
      it, and `RefReadBoundarySpec` with the three lists its task 6.3 added (the files that
      spell `"--verify"`, `"show-ref"` and `"rev-parse"`). Correct a consumer list or a line
      reference that drifted through `/opsx:update`. Verify: the task report lists each file
      with "as designed" or the correction, and it lists which entries of the three lists tasks
      4.1, 4.4 and 5.6 will change.
- [ ] 2.2 (FR1, D1) Add `O/GitAnswer.java` (sealed, `Yes`, `No`, `Unanswered` with the command,
      the `Termination`, the exit code and git's words, `Fact.HOLDS`, `holdsOr`, `valueOr`, no
      boolean accessor) and `O/GitQuestion.java` with the rows of D1 as confirmed by 1.1 and
      1.4. Verify with `OT/GitQuestionSpec.groovy`: a data table of every constant
      against exit 0, its "no" code, 1, 2, 128 and a command that was interrupted or timed out,
      with the ending and the exit code kept in `Unanswered`.
      Scenarios "The documented exit code is the answer no", "Another exit code is not the answer
      no", "A command that was cut off is not the answer no".
- [ ] 2.3 (FR1, D1, D3) Add `O/GitSeam.java` and `O/GitReply.java`, make `GitExec` implement the
      seam, and add `GitExec.Result.answer(GitQuestion)`. Verify with a spec that a `GitReply`
      built by `GitExec` always reports that it ran to its own exit, and that an interrupt is
      still thrown as `GitObjectsInterruptedException`.
- [ ] 2.4 (FR1, FR2, D1, D2, D3) Add `GitCommandResult.answer(GitQuestion)`,
      `G/RunnerGitSeam.java` and `G/GitRefusal.java`, and make `G/WorkingCopyGit.java` implement
      the seam. Amend the `Kept in sync with` comment of `GitCommandResult` as D14 states.
      Verify with a spec that a result with `TIMED_OUT` or `INTERRUPTED` answers `Unanswered`
      whatever its exit code and keeps that ending. Verify that `GitRefusal` builds a
      `BranchTipUnavailableException` whose `cutOff()` is present for `TIMED_OUT` and
      `INTERRUPTED` and empty for `EXITED`, and which carries the command, the exit code and
      git's words for `EXITED`.
- [ ] 2.5 (FR10, FR14, NFR-S1, D10, D16) Add `O/RefName.java`, `O/BranchName.java`,
      `O/CommitRange.java` and `O/Revision.java`. Verify with specs for the scenarios "A short
      name is not a ref name", "An abbreviated id is not a commit id" and "A range cannot carry
      an option", with a data table of names git refuses (a leading `-`, `..`, a trailing
      `.lock`, a control character), and with a data table of texts a `Revision` accepts
      (`main`, `refs/heads/main`, `1a2b3c4`, `1A2B3C4`, a full id, a text with a leading `-`)
      and the one it refuses (a blank text).
- [ ] 2.6 (FR10, M4, D10) Make `G/VerifiedTip.java` and `G/RegisteredCommit.java` build an
      `ObjectId` and delete their own patterns. `G/CommitBaseFetch.java` is not touched here:
      its pattern and its length constants ask about an operator's text (D10). Verify:
      `grep -rn '0-9a-f\]{40}' adapters/git/src/main gitobjects/src/main` names
      `O/ObjectId.java` alone, and the specs of the two classes pass.
- [ ] 2.7 (FR10, D10, D14) Make `G/RefLookup.java`, `O/RefRead.java`, `G/RefTransaction.java`
      and `O/CommitRequest.java` take a `RefName` where they check a `String` today, and read
      their exit codes through `GitQuestion` (`REF_EXISTS`, `HEAD_NAMES_BRANCH`). The behaviour
      does not change. Verify with the existing specs of the four classes, unchanged in what
      they assert.

## 3. Ancestry (FR3, NFR-R2, NFR-R3, D4)

- [ ] 3.1 (FR3, D4) Add `O/CommitGraph.java` with `isAncestor`. Verify with
      `OT/CommitGraphSpec.groovy` on a real repository: an ancestor, a commit that is not one,
      equal ids with no process run, a commit the clone does not hold and a damaged commit (both
      `Unanswered`). Scenario "A commit that is not an ancestor is still answered no". Grep the
      callers of every `isAncestor` in `adapters/git/src/main` and list them in the task report
      against the consumers of D15.
- [ ] 3.2 (FR3, D4) Change `G/ReplicaRelation.java` and `G/OriginRegisterArms.java` to take the
      `CommitGraph` in place of `BiPredicate<String, String>`, and move
      `G/ReplicaPairReconciler.java` and `G/FactoryRegister.java` to it. Delete their private
      `isAncestor` methods. Verify with the spec of 1.6 for the reconciler, now green, and the
      scenarios "A failed ancestry question deletes no register" and "A failed ancestry question
      does not discard a local line".
- [ ] 3.3 (FR3, UX1, D4) Move `G/PairRelation.java` and `G/ForeignRangeRetreat.java` to the owner.
      Verify with the second feature of 1.6, now green, and the scenario "A failed ancestry
      question does not quarantine a sound branch". Add a feature over the in-memory take that a
      claimed take which meets the refusal ends in `ClaimedRunFailureDispatch` as a crashed run
      and moves no ref. Scenario "A claimed run meets an unanswered question".
- [ ] 3.4 (FR3, D4) Move `G/HostBranchProbe.java` with `G/BestEffortPush.java`,
      `G/SalvageImport.java`, `G/HarvestAdmission.java` and `G/GnomeRangeInspection.java` to
      the owner, with the outcomes of the table of D4. Verify with one feature per consumer for
      an unanswered question, and with the scenario "A best-effort step meets an unanswered
      question". `AdmittedRange.Unverified` carries the unanswered question as a value, for
      the read of the pair too (NG14 of `fix-torn-pair-read`): `SnapshotJudgement` and
      `InBoxPendingCommit` let a cut-off read out as the bare exception, as
      `GitAttemptPersistence` does, and name the cause of a refused one. The poll of
      `MidRoundHarvestListener` still judges again at the next poll. Red first for both. Then
      drop the reservation from the row of the pair in `docs/sync-pair-registry.md`. The two
      callers that ask about a commit the clone may not hold
      (`RemoteBranchTip`, `OriginReconciliation`) move in task 4.5, after the owner of presence
      exists.

## 4. An operator's revision and the presence of a commit (FR4, FR14, NFR-R3, UX3, D5, D16)

- [ ] 4.1 (FR14, D16, D13) Add `O/RevisionResolution.java` with `resolve` and `namesRef`, read
      through `GitQuestion.RESOLVES_COMMIT` and `GitQuestion.NAMES_REF` as task 1.4 confirmed.
      Add the file to the `"rev-parse"` and `"--verify"` lists of `RefReadBoundarySpec`, with
      its reason. Verify with `OT/RevisionResolutionSpec.groovy` on a real repository through
      both seams: a full ref name, a short name, a full id, an abbreviation in lower and in
      upper case, `<tip>^`, a name that does not exist ("does not resolve"), a damaged loose
      commit and a cut-off command (both `Unanswered`), and `namesRef` for a branch name, an
      abbreviated id and a name that does not exist. Scenarios "A revision that does not
      resolve" and "A revision that git could not resolve is not an unknown name". Verify that
      `RefReadBoundarySpec` passes.
- [ ] 4.2 (FR4, D5) Add `O/CommitPresence.java` with `holds`, which asks
      `RevisionResolution.resolve` with the full id. Verify with `OT/CommitPresenceSpec.groovy`
      on a real repository, one feature per row of the table that task 1.3 holds: a held commit
      (`Yes`), an id that is not held, a truncated pack index and an id that names a tree
      (`No`, "not established"), a loose object that holds garbage (`Unanswered`). Scenarios "A
      damaged object is not a missing commit" and "A commit in a pack git cannot read is not
      established".
- [ ] 4.3 (FR14, UX3, D16, D13) Make `GitObjects.resolveRef` take a `Revision` and call
      `RevisionResolution.resolve`, make `LawSources.commitOf` build the `Revision`, and move
      `G/GitObjectsTaskRepository.java` (`:155`) to `CommitPresence.holds`.
      `G/HarvestedStateCommitCheck.java` builds a `Revision` from its three texts until task
      6.2 moves it. Keep the lists of
      `RefReadBoundarySpec` in step in this task: `GitObjects` leaves the `"rev-parse"` and
      `"--verify"` lists if `resolveRef` was its last speller. Verify with the features of 1.11
      for `LawSources`, still green, with a feature that a damaged loose commit behind an
      operator's revision is a failure with git's words and not "resolves to no commit", with
      the existing specs of `LawSources`, `GitObjectsReadSpec` and `GitObjectsTaskRepository`,
      and with `RefReadBoundarySpec`.
- [ ] 4.4 (FR4, FR14, D5, D16, D13) Move `G/TaskBranchCreator.java` to `CommitPresence.holds`,
      and `G/CommitBaseFetch.java` (`commit`, `namesRef`) and `G/ResumeBaseResolution.java`
      (`localTip`) to `RevisionResolution`. `CommitBaseFetch` keeps `looksLikeCommit` and its
      length test. `BranchCreationResult.BaseCommitMissing` is answered only for "not
      established". Remove `CommitBaseFetch` and `ResumeBaseResolution` from the `"rev-parse"`
      and `"--verify"` lists of `RefReadBoundarySpec` in this task. Verify with features for a
      base that is not held (as before), a base whose loose object holds garbage (the refusal),
      the features of 1.11 for `CommitBaseFetch`, still green, a feature that an unanswered
      `namesRef` is a thrown refusal and not `BaseRefreshOutcome.Unavailable`, and the scenario
      "A base commit that cannot be read is not a missing base". Verify that
      `RefReadBoundarySpec` and `BaseNameResolutionBoundarySpec` pass. Sweep: `VerifiedTip.read`
      has no caller in `CommitBaseFetch` and `ResumeBaseResolution`.
- [ ] 4.5 (FR3, FR4, D4, D5) Move `G/RemoteBranchTip.java` (`isAncestor`, `confirm`) and
      `G/OriginReconciliation.java` to `CommitGraph`, asking `CommitPresence.holds` for origin's
      tip first. Delete `RemoteBranchTip.ancestryVerdict`. Verify with specs for: a tip of
      origin the clone does not hold (the catch-up push is declined as before, and `confirm`
      answers `Carriage.UNKNOWN` as before), a held tip that cannot be compared (the
      reconciliation is skipped with one log line), and `Carriage.UNKNOWN` for an unanswered
      question. Scenario "A commit origin holds and the clone does not". Sweep:
      `grep -rn '"--is-ancestor"' adapters gitobjects application bootstrap --include='*.java'
      | grep /src/main/` names `O/CommitGraph.java` alone (M1).

## 5. The presence of a path and the reads of a file (FR5, NFR-P1, NFR-R3, D6)

- [ ] 5.1 (FR5, D6) Add `O/CommitTree.java` with `entry`, with the literal-path argument task
      1.5 recorded. Verify with `OT/CommitTreeSpec.groovy` on a real repository through both
      seams. Scenarios "A commit without the path" and "A tree that cannot be listed".
- [ ] 5.2 (FR5, D6) Change `GitObjects.exists`, `readBlob`, `listTree` and `listChanges` as D6
      states. Verify with features on a real repository: a missing path is
      `MissingObjectException` after exactly one more process, a damaged blob at a path the
      tree holds is a `GitObjectsException` that is not a `MissingObjectException`, a path that
      is a tree where a blob is asked is `MissingObjectException`, and a good read runs one
      process.
- [ ] 5.3 (FR5, D6) Verify the consumers of `GitObjects` with the specs of 1.7, now green, and
      add features for `GitObjectsTerminalCommits` (three places), `GitObjectsLawSource` and
      `PinnedBlob`. No `catch` of `MissingObjectException` changes. Scenarios "An aborted run
      keeps the registered state file", "A cleanup is not skipped on an unanswered question", "A
      task with recorded rounds is not started over", "A failed read of task.json is not a
      delivered task", "A commit that carries no state file", "A law directory that cannot be
      listed is not an empty law".
- [ ] 5.4 (FR5, NFR-O1, D6) Move `G/GitShowTip.java` (`readAtRegister`) to ask `entry` after a non-zero
      `show`, and remove its DEBUG line "reading as absent" for a failure. Verify with features
      for a path that is not there (empty, one more process) and a damaged blob (the refusal),
      and run the specs of its six readers (`GitTaskStore`, `TipEnvelopeReader`,
      `BranchTipFactsReader`, `TaskBase`, `SnapshotTipCheck`, `FactoryRegisterRead`).
- [ ] 5.5 (FR5, D6) Move `G/DeliveredBranchReader.java`, `G/TaskStateWalk.java` and
      `G/DecisionCommitWalk.java` to the same reading. Verify with one feature each for a
      damaged blob: the usage walk and the decision walk fail and do not skip the commit, and
      the delivered reader names git's failure.
- [ ] 5.6 (FR5, D6, D13) Move `G/PairRelation.java` (`withoutRegister`), `G/RegisterBase.java`
      (`carries`) and `G/PendingStateLag.java` (`chainCarries`, and its two index reads through
      `GitQuestion`) to the owner. Verify with features: a tip whose tree cannot be listed is
      not classified as a bare branch, and a failed index read in a box is a failed restore
      with git's words. Sweep: `VerifiedTip.read` has no caller, and it is deleted. Keep the
      three lists of `RefReadBoundarySpec` in step in this task: `VerifiedTip` leaves every
      list that names it, and `PendingStateLag` stays only in the lists whose word its index
      read still spells. Verify that `RefReadBoundarySpec` passes.

## 6. The text of a commit (FR6, D7)

- [ ] 6.1 (FR6, D7) Add `O/CommitText.java` with `subject`, `message` and `parents`. Verify with
      `OT/CommitTextSpec.groovy` on a real repository: a root commit, a merge commit, a message
      with a trailer, and a damaged commit.
- [ ] 6.2 (FR6, D7) Make `GitObjects.commitMessage` return the message or throw, delete
      `GitObjects.historyContains`, and move `G/SnapshotJudgement.java` and
      `G/HarvestedStateCommitCheck.java` to the owner. Its read of the tip (`:60`) asks
      `CommitPresence.holds`, and after this task `GitObjects.resolveRef` has `LawSources` as
      its only caller. Verify with the features of 1.10, now green. Scenarios "A harvested commit with an unreadable second parent" and "A failed
      subject read is not a gnome violation".
- [ ] 6.3 (FR6, NFR-O1, D7) Move `G/GitShowTip.java` (`isCleanupCommit`), `G/SnapshotTipCheck.java` and
      `G/PendingChain.java` to the owner and remove their DEBUG lines for a failed read. Verify
      with one feature each for a failed read, and the scenario "A failed subject read is not an
      undelivered task".

## 7. The working tree's status and the in-box script (FR7, FR12, NFR-S2, D8, D11, D14)

- [ ] 7.1 (FR7, D8) Add `G/WorkingTreeStatus.java` and move `G/WorktreeSalvage.java`
      (`hasLeftovers`) and `G/EnvelopeRestore.java` to it. Verify with the first feature of
      1.10, now green, and the scenario "A failed status on the host does not skip the salvage".
- [ ] 7.2 (FR12, NFR-S2, D11) Change the two lines of `COMMIT_SCRIPT` in `G/EnvironmentSalvage.java` as
      D11 states. Verify with the container spec of the in-box salvage: a `git` in the box that
      fails `status` ends the script with exit 1 and not with `NOTHING_LEFT`, a `git` that fails
      `ls-tree` stages nothing, and a clean and a dirty box behave as before. Scenarios "A
      failed status in the box does not end the salvage as nothing left" and "A failed tree
      question in the box does not skip the restore".
- [ ] 7.3 (D14) Amend the `Kept in sync with` comments of `WorktreeSalvage` and
      `EnvironmentSalvage` with the obligation of D11. Verify: both comments name it.

## 8. The origin of a clone (FR8, NFR-R3, D8)

- [ ] 8.1 (FR8, D8) Change `G/OriginRemote.java` to the one question `url`, read through
      `GitQuestion.REMOTE_URL`. Keep `isConfigured` as a call of it for this task only. Verify
      with a spec on a real clone (an origin, no origin) and with `ScriptedGit` (exit 128, a
      cut-off command). Scenario "A clone without origin".
- [ ] 8.2 (FR8, D8) Move the callers that must run to `holdsOr` with `GitRefusal`:
      `G/FirstPush.java`, `G/RemoteAttemptDelivery.java`, `G/RemoteBaseRef.java`,
      `G/RemoteDefaultBranch.java`, `G/ResumeBaseResolution.java` and
      `G/UndeliveredFetchClassifier.java` (both places). Verify with the features of 1.8 for
      `FirstPush` and the classifier, now green, and one feature per remaining caller.
      Scenarios "A first push is not skipped on an unanswered question" and "A task is not
      routed fresh on an unanswered question".
- [ ] 8.3 (FR8, NFR-R2, UX1, D2, D8) Move the callers with a case of their own, none of which
      throws: `G/ParkDeliveryFence.java` (`Undelivered` with git's words),
      `G/OriginDelivery.java` (`Delivery.Undelivered` with git's words),
      `G/LifecyclePush.java` and `G/HarvestAdmission.java` (`pushAdmitted`) (the push is skipped
      and the push's one WARN quotes git), `G/BestEffortPush.java`,
      `G/BestEffortClosingPush.java` and `G/OriginReconciliation.java` (skip and log). Delete
      `OriginRemote.isConfigured`. Verify with the features of 1.8 for the fence and for the
      two pushes, now all green, with a feature that `GitOperatorAdmission` reports an
      admission as landed and not delivered with git's words, and with the scenarios "A park is
      not delivered on an unanswered question" and "A lifecycle push after a landed commit does
      not fail the write". Sweep: `grep -rn 'isConfigured(' adapters/git/src/main` prints
      nothing.
- [ ] 8.4 (FR8, D8) Move the three readers of the URL in `bootstrap`
      (`ContainerRunSupportFactory`, `SandboxLifecyclePassFactory`, `TrackedImageReadiness`) to
      `valueOr`. Verify with a feature that an unanswered question fails the derivation and
      that a clone without `origin` derives the identity it derives today. Scenario "The project
      identity is not derived without the URL".

## 9. A refused write (FR9, NFR-P1, NFR-R1, D9)

- [ ] 9.1 (FR9, D9) Add `O/RefusedWrite.java` with `judge` over a reader of one ref, and
      implement the reader by `RefLookup` and `RefRead`. Verify with a spec on a real reftable
      repository: a ref that moved (`LostRace` naming it), a ref that must not exist and exists
      (`LostRace`), unmoved refs (`NothingMoved` with git's words), and a ref that cannot be
      read (the reader's refusal).
- [ ] 9.2 (FR9, NFR-R1, D9) Change `CommitBuilder.advanceRef` to throw `StaleTipException` only
      for `LostRace` and the new `O/RefusedWriteException.java` for `NothingMoved`. Make
      `G/SalvageCommit.java` and `G/GitOperatorAdmission.java` repeat the pass for either
      exception within their three passes and report the last one, and make
      `G/TaskLifecycleCommitWriter.java` name "tip moved concurrently" only for
      `StaleTipException`. Verify with the second feature of 1.9, now green, and with features
      of the three consumers: a write refused with nothing moved in every pass fails with git's
      words after the passes of today and is not named "moved under every pass" or "tip moved
      concurrently", and a write refused once and then accepted succeeds.
- [ ] 9.3 (FR9, D9) Add `G/RefWrite.java` and `RefWriteOutcome`, and change the six methods of
      `G/FactoryRegister.java` to return it. Verify with the spec of `FactoryRegister` for
      each of the four outcomes. Scenario "A write that was cut off has an unknown outcome".
- [ ] 9.4 (FR9, NFR-R1, UX2, D9) Move `G/ReplicaPairReconciler.java` and
      `G/TaskBranchAdoption.java` to the outcome. Both repeat `LostRace` and `NothingMoved`
      within the passes they have today. Verify with the features of 1.9: the first now green
      (git's words, no "second writer"), and the two that passed before still green (a lock
      removed after the first pass lets the write through, and the number of `update-ref`
      invocations did not grow). Add a feature in which the last pass loses a race and the
      message "a second writer" is reached. Scenarios "A ref that moved is a lost race", "A
      refusal with unmoved refs is not a lost race", "A lock held for a moment does not fail the
      write" and "A refused write adds no pass".
- [ ] 9.5 (FR9, D9) Move `G/TouchpointFetch.java` (`dropFetchedCopy`), `G/HarvestAdmission.java`
      (`move`) and `G/WorktreeClosingCommit.java` to the outcome. None of them gains a retry.
      Verify with one feature each that names a lost race and a write refused with nothing
      moved apart.

## 10. The single checks of the clone (FR13, D12)

- [ ] 10.1 (FR13, D12) Move `G/FactoryCloneRefFormat.java` to `GitQuestion.PRINTS`. Verify with
      features for a `files` clone (the refusal of today) and a failed read (git's words, no
      advice to clone again). Scenario "A failed ref format read does not advise a new clone".
- [ ] 10.2 (FR13, D12) Move `G/TaskWorktreeManager.java` (`isRegisteredWorktree`) and
      `G/SalvageCommit.java` (`requireOwnedPathsOf`) to the table. Verify with features for a
      failed `worktree list` and a cut-off `diff-tree`. Scenario "A failed worktree listing is
      not an unregistered worktree".

## 11. The gate, the glossary and the registry (FR11, G3, M3, D13, D14)

- [ ] 11.1 (FR11, M3, D13) Write
      `bootstrap/src/test/groovy/com/github/oinsio/gnomish/architecture/GitAnswerBoundarySpec.groovy`
      with the two lists of D13, each compared for equality, each entry with its reason, and a
      seeded intruder for each list. Verify: the spec passes, and it fails when a line
      `result.exitCode() == 0` is added to an unlisted file of `adapters/git` and when
      `"--is-ancestor"` is spelled in a second file. Scenarios "A new reader of an exit code
      fails the build", "A second speller of an owned question fails the build", "A stale entry
      fails the build". Record the length of list 1 against M3. Verify that
      `RefReadBoundarySpec` passes and that its `"rev-parse"` list names `RevisionResolution`
      and no file of D16's old ways (`CommitBaseFetch`, `ResumeBaseResolution`).
- [ ] 11.2 (D14) Update `docs/sync-pair-registry.md`: the row of `RefLookup` and `RefRead` names
      the table for the exit codes, and the salvage pair gets the row it lacks with the
      obligation of D11. Verify: `grep -rn "Kept in sync with" adapters/git/src/main
      gitobjects/src/main` and the registry name the same pairs.
- [ ] 11.3 Add to `docs/glossary.md` the terms "git answer", "unanswered question", "commit
      presence" with its answer "not established", "operator's revision", "refused write",
      "refused with nothing moved" and "lost race", each defined by what the code does. Check the
      existing entries "registered commit", "factory register" and "harvest quarantine" against
      the new types. Verify: each new type's javadoc uses the glossary's word.
- [ ] 11.4 Add `Implements FR<n> of answer-git-questions-once` to the doc comment of every new
      class and every changed owner. Verify:
      `grep -rln "of answer-git-questions-once" gitobjects/src/main adapters/git/src/main`
      names every owner of D15.

## 12. Final verification (M1 to M6)

- [ ] 12.1 Run the old-way sweeps of D15 once more, each expected empty or equal to its
      exemption list: the private `isAncestor` methods, `BiPredicate` in `ReplicaRelation` and
      `OriginRegisterArms`, `isConfigured(`, `VerifiedTip.read(`, `historyContains(`, the object
      id patterns of `VerifiedTip` and `RegisteredCommit`, `resolveRef(` outside `GitObjects`
      and `LawSources`, and `a + ".." + b` in the six files of D10. Record each result.
- [ ] 12.2 (UX1, UX2, UX3) Read the operator-facing messages the change touched against the
      three criteria: a failed run carries git's command and words (UX1), "a second writer" is
      said only after a last pass that lost a race (UX2), and the features of 1.11 for every
      accepted form of `--base` are green (UX3). Verify:
      `grep -rn "second writer" adapters/git/src/main gitobjects/src/main` names only the
      branch of a lost race, and the task report lists the spec that holds each criterion.
- [ ] 12.3 Run `openspec validate answer-git-questions-once --strict`,
      `scripts/check-merged-specs.sh answer-git-questions-once` and `./gradlew
      checkSpecContract`.
- [ ] 12.4 Run the specs of groups 1 to 9 through `scripts/linux-specs.sh` from a standalone
      clone, then the root `./gradlew check` (M6).

## Operator follow-up

None. This change edits no file under `.claude/` or `.gnomish/`.
