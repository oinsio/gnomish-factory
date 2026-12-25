# Tasks: fix-torn-pair-read

Traceability: FR, NFR and M IDs from `proposal.md`; decisions D1 to D10 from `design.md`.
TDD per `.claude/rules/testing.md`: every task's spec is written red first, and every scenario of
the delta gets its marker `// Scenario: git/git-task-persistence / <title>` with the test that
exercises it.
Per-task verification follows `.claude/rules/verification-scope.md`: the named specs, and
`pitestVerifyAllKilled -PpitScope=<the task's classes>`. The root `check` runs once, in group 8.
Group 7 was added on 2026-12-22, after task 1.3 found the fault of design D7, and tasks 2.6 and
4.6 to 4.8 after task 2.4 found the fault of design D8, and task 3.5 after task 3.3 found the
fault of design D9. Tasks 4.9 and 4.10 were added after task 4.4 met the fault of design D10;
their scenarios are in the delta of `tracker/tracker-take`.
Specs whose subject is git's own behaviour (groups 1 to 4) also run through
`scripts/linux-specs.sh`, from a standalone clone, with the same `--tests` arguments.

Path prefixes: `G` = `adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git`,
`GT` = `adapters/git/src/test/groovy/com/github/oinsio/gnomish/adapter/git`,
`X` = `gittransfer/src/main/java/com/github/oinsio/gnomish/gittransfer`.

## 1. The pair is read as one snapshot, and one ref by one owner (FR1, FR2, FR12, NFR-P1, NFR-R1, NFR-R3, D1, D11)

- [x] 1.1 Write a spec of `G/FactoryRegisterRead.java` on a real reftable repository that moves both
      refs in one ref transaction after the reader's first git call and before any second one,
      through a `GitRunner` that wraps the real runner. It asserts that the reading is one of the
      two whole pairs. Verify that it fails on the current `at` every run.
- [x] 1.2 Change `FactoryRegisterRead.at(Path, String, String)` to learn both ids from one
      `git show-ref <tip ref> <register ref>`: a line counts only when its ref name equals the name
      asked for, each id is checked with `VerifiedTip.isObjectId`, exit 0 and exit 1 are answers,
      and any other exit or a non-exit is `BranchTipUnavailableException`. The signature and
      `RegisterReading` do not change. Verify with the spec of 1.1 and with new features for: a ref
      whose name ends with the task head's name, an absent register, an absent tip, and a
      directory that is no repository.
- [x] 1.3 Consumer check, with evidence in the report: `git grep -n '"rev-parse"' G/FactoryRegisterRead.java`
      shows the calls of `registered` and `completedBefore` only, and every consumer of the first
      row of the single-owner table still compiles against `at` unchanged
      (`./gradlew :adapters:git:compileTestGroovy :bootstrap:compileTestGroovy`).
- [x] 1.4 Run `./gradlew :adapters:git:test --tests '*FactoryRegisterRead*' --tests
      '*BranchTipSourceSpec' --tests '*BranchDocumentCarrierSpec' --tests
      '*GitShowTipTerminationSpec' --tests '*GitOperatorAdmission*'`, the same through `scripts/linux-specs.sh`, and
      `:adapters:git:pitestVerifyAllKilled -PpitScope=com.github.oinsio.gnomish.adapter.git.FactoryRegisterRead*,com.github.oinsio.gnomish.adapter.git.ShownPair`.

- [x] 1.5 (FR12, D11; added 2026-12-22, replaces the earlier text of 1.5) Add `G/RefLookup.java`
      as design D11 describes it: `present`, `id`, `commit`, the refusal of a name outside `refs/`,
      and `BranchTipUnavailableException` for every answer that is neither "present" nor git's
      "missing". The id is read by `show-ref --verify`, never by `rev-parse` of a
      ref name (amended 2026-12-23). Write red first, in `GT/RefLookupSpec.groovy` on a real
      reftable repository, the five scenarios of "A ref is absent only when git reports it missing"
      (`// Scenario: git/git-task-persistence / <title>`), with the store damaged as the table of
      D1 lists it: the table cut short, and a block before the ref overwritten. With the scripted
      git, verify the ref created between the two commands, the ref that exists and still does not
      resolve, an exit of `show-ref --exists` that is neither 0 nor 2, and an invocation cut off.
- [x] 1.6 (FR2, D1, D11) Change `FactoryRegisterRead.registered` to `RefLookup.commit`, and make
      `idsAt` confirm a register that was not printed: `RefLookup.present`, then one more reading
      of the pair when the register exists, then the answer that the pair was not read. Write red
      first, on a real repository, for `registered` and for `at`: "A register that names a missing
      object is unavailable to every reader", "A ref store that cannot be read is not an absent
      register", and "A register that exists and was not printed is not absent" with a register
      that is a symbolic ref to nothing. Check each caller of `registered` named in design D1 for
      a branch that relied on "no register" for such a clone, and name it in the report.
- [x] 1.7 (FR12, D11) Move the other readers of one ref to `RefLookup`, each keeping its result
      type: `TaskBranchLocator.refExists`, the head check in `G/TaskWorktreeManager.java`,
      `ReplicaPairReconciler.present`, `FactoryRegister.dropFetchedCopy`, `LocalBranchTip.read`,
      `TagBaseFetch.localTagObject`, the read in `G/RefreshedTip.java`, the required quarantine ref
      in `G/SalvageImport.java` and `G/HarvestAdmission.java`, and the tip in
      `G/RoundTokenMint.java` where its caller passes a ref name (name each caller and what it
      passes in the report; a caller that passes `HEAD` keeps `rev-parse`). In `TaskBranchLocator`,
      `RefreshedTip` and `TagBaseFetch` the refusal becomes the class's own "could not read"
      answer; verify each with one case. Sweep, with the hits in the report: `git grep -n
      '"rev-parse"' -- '*/src/main/*'` shows no call that is given a ref name, and each remaining
      call is one design D11 lists as not changed. Stop and report when a reader is given a name that is no full
      ref name. Sweep also, with the hits in the report, every git command other than
      `rev-parse` that is given a ref name where git reads a revision (`log`, `merge-base`,
      `cat-file`, `show`, `restore --source`, `diff`), starting from the files that spell
      `TaskBranchRefs.head(` and `FactoryRegisterRefs.`: such an argument is open to the same tag,
      and it is replaced by an id the owner read. Stop and report when a hit needs a decision.
- [x] 1.8 (FR12, D11) Add `GitObjects.ref(String)` in `gitobjects` with the same rule, and move
      `ContainerTipReader.localTip` and the head's presence check in
      `G/GitObjectsTaskRepository.java` to it. Write its spec red first on a real bare repository:
      a missing ref, a tag of the same name beside a missing ref, and a store that cannot be opened.
      Add to the spec of `ContainerTipReader` (`ContainerRunSupportSpec` or a spec of its own) the
      case of a clone whose ref store cannot be opened: `localTip` refuses and does not answer
      "no tip". Move `GitObjects.commit` to `ref` for the ref it is about to move, red first: a
      store that cannot be opened makes the commit refuse with the read's own failure and not with
      `StaleTipException`. In `ContainerRunTermination.reconcileRemote` catch the refusal of
      `localTip`, log it at DEBUG with its reason and skip the reconcile, red first on
      `completeAndDispose` and on `keepStopped`; correct the comments that still say "bare-object
      resolveRef". Put `Kept in sync with` on `RefLookup` and
      on `GitObjects.ref`. The pair's row is already in `docs/sync-pair-registry.md`; name in the
      report any word of it that the code does not match.
- [x] 1.9 Run `./gradlew :adapters:git:test --tests '*RefLookup*' --tests '*FactoryRegisterRead*'
      --tests '*SnapshotTipCheck*' --tests '*TaskStateWalk*' --tests '*DecisionCommitWalk*' --tests
      '*GitTaskStore*' --tests '*TaskBranchLocator*' --tests '*TaskWorktreeManager*' --tests
      '*ReplicaPairReconciler*' --tests '*LocalBranchTip*' --tests '*TagBaseFetch*' --tests
      '*RefreshedTip*'`, `:gitobjects:test`, `:bootstrap:test --tests '*ContainerRunSupportSpec*' --tests
      '*ContainerResumeDeliveredSpec*' --tests '*KeptGuardDenials*'`, the
      first two through `scripts/linux-specs.sh`, and the scoped PIT runs of the changed classes.
      Name in the report every pattern that matched no spec.
- [x] 1.10 (FR13, D12) Make `A/port/git/TaskListRow.java` a sealed type with `Read` and `Unread`,
      and answer `Unread` in `TaskBranchLister.readRow` for a read git refused; a read with a
      `cutOff()` is thrown as today. Write red first, in `GT/TaskBranchListerSpec.groovy` on a real
      clone: one branch whose register names an object the clone does not hold beside two healthy
      branches gives three rows. Render the row in `A/TaskListRenderer.java`, text and JSON, with
      its spec. In `A/serve/DeliveredBranchPass.java` handle the `Read` rows first and then throw
      the first refusal, with a spec that a healthy delivered branch is still converged. Update
      every other consumer of `TaskListRow` the compiler names. Run the specs of these four
      classes, `StatusCommand`'s spec, and the scoped PIT runs.
- [x] 1.11 (FR12, D11) Add `LawBinding.AtRef` with the factory `atRef`, which refuses a name that
      does not start with `refs/`. Use it in `A/ManualResumeLawBinding.java` for a pin that names a
      branch or a tag, and open it in `LawSources.open` through `GitObjects.ref`. Write red first
      on a real repository: with no `refs/heads/<base>` and a tag `refs/tags/refs/heads/<base>` the
      open throws the `UsageException` of a base that resolves to no commit. Add the arm to every
      switch over `LawBinding` the compiler names. Run the specs of `LawSources`,
      `ManualResumeLawBinding` and `LawBinding`, and the scoped PIT runs.
- [x] 1.12 (FR12, D11) Add `RefLookup.head(Path)` and `GitObjects.head()` by the rule of design
      D11 (`symbolic-ref --quiet HEAD`, then the branch as a ref, or `show-ref --verify HEAD` when
      detached), both ends under the pair's `Kept in sync with` comment. Write red first on real
      repositories: a worktree whose branch was deleted beside a ref `refs/tags/HEAD`, a detached
      `HEAD`, and a repository with no commit yet, which answers "no commit" and does not throw.
      Move `RoundTokenMint.openOnHead`, `HostBranchProbe.readHead` with its two callers, the
      ancestry question of `HostBranchProbe` (give it the id), and `LawSources.checkoutOf`.
      Verify that `git grep -n '"rev-parse"' -- '*/src/main/*'` shows no call given `HEAD` or a
      ref name, and run the specs of the moved classes on macOS and through
      `scripts/linux-specs.sh`, with the scoped PIT runs.
- [x] 1.13 (FR12, D11) In `G/TaskBranchCreator.java` ask `RefLookup.present` after a refused `git
      branch`, and answer `AlreadyExists` only for a branch that exists. Every other refusal fails
      the creation with git's words, through the failure the callers of `createBranch` already
      map for a git step that failed; stop and report when none fits. Write red first: a store
      that cannot be opened does not answer `AlreadyExists`. Run the spec of the class and its
      scoped PIT run.
- [x] 1.14 (FR12, D11) In `G/ResumeBaseResolution.java` read a pin of the kind `BRANCH` or `TAG`
      by its full name through `RefLookup.commit` when the clone has no `origin`, and let the
      refusal of a ref that cannot be read propagate. Write red first on a real clone: a tag
      `refs/tags/<base>` beside a branch `refs/heads/<base>` at another commit binds the branch's
      commit for the kind `BRANCH`, and a store that cannot be opened throws and answers neither
      `Refused` nor `Unavailable`. Give the full ref name of a base one owner, a method of
      `A/port/git/BaseRefKind.java`, and use it in `ManualResumeLawBinding`, `RemoteBaseRef`,
      `TagBaseFetch`, `BaseRefresh` and here. Run the specs of these classes and the scoped PIT
      runs.
- [x] 1.16 (FR14, D11) Remove the catch of `BranchTipUnavailableException` in
      `TaskBranchLocator.attempt`, in `G/RefreshedTip.java` (with `unread`) and in
      `G/TagBaseFetch.java`, so the refusal propagates. First name in the report every caller of
      `locate` and of the base refresh, with what a thrown refusal does there: inside a claimed
      take, in a command outside a claim, in the janitor, and before a claim in `serve`. Stop and
      report when a caller before a claim would end the daemon's loop. Write red first: a take
      whose locate meets a store that cannot be opened ends through the crash arm of
      `ClaimedRunFailureDispatch`, the outage condition stays closed, and the abort accounting
      counts it. Replace the cases task 1.7 added for the "could not read" answers. Run the specs
      of the three classes, of `RemoteOutageSignalingTaskBranchGit`,
      `RemoteOutageSignalingBaseRefGit` and `ClaimedRunFailureDispatch`, on macOS and through
      `scripts/linux-specs.sh`, with the scoped PIT runs.
- [x] 1.17 (FR15, D13) In `G/TaskBranchLocator.java` ask `RemoteBranchTip.confirmBranch` after
      every touchpoint fetch that ran to its own exit, was not refused by object validation and
      has an origin configured, with a tracking ref in the clone or without one. Add
      `BranchLocation.Undelivered` and `OriginRead.Undelivered` for "origin carries the branch and
      the fetch did not deliver it", retried like `Unavailable`. Add
      `A/port/git/BranchUndeliveredException.java` and throw it in `GitTaskBranches.classifyShape`,
      `TaskBranchAdoption.adopt`, `DeliveredBranchReader`, and in `BranchStateReader` and
      `UsageHistoryWalker` when no copy is held. The two readers show the copy of
      `OriginRead.Undelivered` as they show an unobserved one, and `ClaimlessDeliveredCleanup`
      skips its tick. First name in the report every `switch` over the two types and every catch
      of `BranchLocationUnavailableException`, with what the new exception does there, and stop
      when a caller before a claim would end the daemon's loop. Write red first on a real clone
      with a live origin and a ref that names a missing object: the take ends through the crash
      arm of `ClaimedRunFailureDispatch`, the attempt is counted, the outage condition stays
      closed and the claim is not released outside the abort accounting, and `gnomish status`
      shows the earlier copy. Keep the cases of an origin that does not answer as they are.
      Measure and report, without changing it, what a take does when the clone holds a tracking
      ref of a branch origin no longer carries. Run the specs of the named classes and of
      `RemoteOutageSignalingTaskBranchGit` on macOS and through `scripts/linux-specs.sh`, with
      the scoped PIT runs.
- [x] 1.18 (FR14, FR15, D13) Three texts and one event. In `RefreshedTip.undelivered` and
      `CommitBaseFetch.unresolved` give git's words first and name both causes: origin refused to
      serve it, or the clone could not store what origin sent. In `TrustedTierStartup.refresh`
      turn a refusal of the clone's ref that was not cut off into `DefaultBranchUnboundException`
      under GF134 with a cause that names the clone's ref, red first; a cut-off read propagates.
      Give the message of `BranchTipUnavailableException` a text that names no role of the ref
      (task 1.20 sets its final words) and update the specs that quote it. Run the specs of the four classes.
- [x] 1.20 (D13) Make both messages of `BranchTipUnavailableException` read "could not read
      `<ref>`: git `<command>` ..." with no "in the clone", and update the specs that quote them.
      Run the specs of the exception, of `VerifiedTip` and of `RemoteBranchTip`.
- [x] 1.21 (D13) Split `G/TaskBranchLocator.java`, which task 1.17 grew past the file-size rule:
      move the classification of a fetch that did not deliver into a class of its own in the same
      package, with no change of behaviour. Run the specs of the locator and its scoped PIT run.
- [x] 1.22 (FR12, D11) Make `HostBranchProbe.isOnExpectedBranch` answer one of three things from
      `git symbolic-ref --quiet HEAD`: on the branch, off the branch (another name, or exit 1),
      and unread (any other exit, or a cut-off read). `HostRoundBoundary.committed` answers
      `CannotVerify` for unread, red first on a store that cannot be opened: the verdict is not
      `Violated`. `BestEffortPush` skips the push for unread and says that `HEAD` could not be
      read, and `MidRoundPushListener` skips its poll. Run the specs of the four classes on macOS
      and through `scripts/linux-specs.sh`, with the scoped PIT runs.
- [x] 1.23 (FR12, D11) In the kindless arm of `G/ResumeBaseResolution.java` ask `RefLookup.head`
      when the pin is the word `HEAD` (`BaseRefResolver.LOCAL_HEAD_REF`), red first with the
      branch deleted beside a ref `refs/tags/HEAD`: the base is refused and the tag's commit is
      not bound. Every other kindless pin keeps `rev-parse`. In the report, confirm from code
      that `RoundBox` reads the branch tip before the clone of a box is made and that the box is
      materialized at that commit (design D11, the accepted case of `GitTransfer.clone`). Run
      the specs of the class.
- [x] 1.24 (FR12, D11) Confirm exit 1 of `git symbolic-ref --quiet HEAD` in `RefLookup.headName`
      by `git show-ref --verify HEAD`: a commit id is a detached `HEAD`, anything else is unread.
      `head` and `HostBranchProbe.headPosition` take the confirmed answer, so neither holds a
      rule of its own. Red first on a store with no `tables.list`: `HostRoundBoundary.committed`
      answers `CannotVerify` and not `Violated`. Check that `GitObjects.head()` answers the same
      on that store and bring it to the rule when it does not (the declared pair of
      `docs/sync-pair-registry.md`). Run the specs of `RefLookup`, `HostBranchProbe`,
      `HostRoundBoundary` and `GitObjects` on macOS and through `scripts/linux-specs.sh`, with
      the scoped PIT runs.
- [x] 1.25 (FR12, D11) In `G/ResumeBaseResolution.java` refuse the pin `HEAD` with no kind when an
      origin is configured, before `BaseRefresh` is asked, red first with a tag `refs/tags/HEAD`
      on origin: the base is refused and the tag's commit is not bound. The refusal says that the
      task was started from the checkout of a clone with no base named and that origin holds no
      such base. Name `gnomish run --resume` as the way to continue it only after confirming in
      code that the manual resume binds this pin from the clone's checkout; otherwise name no
      remedy and say so in the report. Run the specs of the class and of the resume base binding.
- [x] 1.26 (FR12, D11) In `DockerSeedCloneCommand.seedScript` check after the clone that `git
      symbolic-ref HEAD` is `refs/heads/<branch>` and fail the step otherwise, red first in a
      container spec with the branch missing and a tag of its name: no box is handed out. Name in
      the report every box that goes through this script. Run the specs of the seed clone on
      macOS and through `scripts/linux-specs.sh`.
- [x] 1.27 (FR12, D11) Confirm exit 2 of `git show-ref --exists <ref>` by `git show-ref --exists
      main-worktree/HEAD` in `G/RefLookup.java` and in `gitobjects/.../RefRead.java`, the two ends
      of the declared pair: exit 0 means absent, anything else is unavailability. First repeat
      the measurement through `scripts/linux-specs.sh` (no `tables.list`, an empty one, no
      `reftable` directory; from a clone and from a linked worktree; a fresh `git init` and a
      bare repository must answer 0) and stop when Linux answers differently. Write red first on
      a real repository: with no `tables.list` an existing register and an existing task branch
      are unavailable and not absent, through `RefLookup`, `GitObjects.ref` and
      `FactoryRegisterRead`. Count in the report how many absent reads one fresh take and one
      resume make. Run the specs of the pair on macOS and Linux, with the scoped PIT runs.
- [x] 1.28 (FR12, D11) Give the rule "`HEAD` names a checkout and never a branch or a tag" one
      owner in `baseref`, beside `RefNameSyntax`. `BaseRefresh` refuses a base of that name for
      every kind before origin is asked, red first with a tag `refs/tags/HEAD` and with a branch
      `refs/heads/HEAD` on origin: nothing is fetched and the tracking ref of the default branch
      does not move. `DefaultBranch` and `BaseConfigMapper.checkDefault` ask the same rule, and
      the copy in `DefaultBranch` goes. Confirm in the report that a manual run without `--base`
      and its manual resume never reach `BaseRefresh`. Run the specs of `baseref`, of the base
      refresh and of the configuration mapper.
- [x] 1.29 (D11) Let the refusal of a resume base carry its own remedy, and make
      `ResumeBaseReport` print it in place of `ParkedBaseTrailer.REPOINT_BASE`; a refusal with no
      remedy of its own keeps the general ending. Red first: the tracker comment of a task
      parked on the pin `HEAD` names `gnomish run --resume` and does not tell the operator to
      re-point the base. Run the specs of the report and of the trailer.
- [x] 1.30 (FR12, D11) Believe an empty listing of refs only when `main-worktree/HEAD` exists. Name
      in the report every caller of `git for-each-ref` in main sources and what an empty answer
      means there. In `G/TaskBranchLister.java`, and in each other caller where an empty answer
      is a statement about the clone, confirm an empty listing through the owner of the
      confirmation (`RefLookup`), red first on a store with no `tables.list`: `gnomish status`
      fails with git's condition named and does not print "no tasks found". A listing with at
      least one line asks nothing more. Repeat the measurement of the empty listing through
      `scripts/linux-specs.sh`. Run the specs of the lister and of the status command.
- [x] 1.31 (D11) Make the remedy of `BaseRefusal` mandatory and remove `BaseRefusal.of` with no
      remedy, the empty remedy and `ParkedBaseTrailer.REPOINT_BASE`, with the specs that held
      them. Name in the report every remedy text that tells the operator to correct or re-point
      the pinned base, with the reader it reaches (a new task, a resume, the startup read). A
      reader with a pin gets what its operator can do: restore on origin the branch or the tag
      the pin names and return the task, or close the task and create a new task for the work
      (reworded on 2026-12-24 from "start the task again by the documented steps", by the
      owner's decision that a task is not started a second time). A new
      task keeps the advice to name another base, after confirming in code that no pin exists
      yet. Red first on one such report. Fix the first line of the comment that says "its
      pinned base ref no longer resolves" for the pin `HEAD`. Run the specs of the refusal, the
      trailer and the two reports, with the scoped PIT run.
- [x] 1.15 (FR12, D11) Three places that still give git the word `HEAD` or a short name. In
      `HostBranchProbe.isOnExpectedBranch` compare the full name from `git symbolic-ref HEAD`,
      red first with a tag of the branch's name beside the branch. In `WorktreeSalvage.discard`
      ask `RefLookup.head` first and run no reset when it answers no commit or refuses, red first
      with the branch deleted beside a ref `refs/tags/HEAD`: the working copy is left as it was;
      the reset keeps the word `HEAD`. In `LawSources.peel` read the revision `HEAD` through
      `GitObjects.head()`, red first on the same store. Run the specs of the three classes on
      macOS and through `scripts/linux-specs.sh`, with the scoped PIT runs.

## 2. Origin's pair is the fetch's own report (FR3, D2)

- [x] 2.1 Add the reporting fetch to `X/GitTransfer.java` as its own form for an origin source: the
      argv of `fetch(Origin, Refspec, Refspec...)` plus `--porcelain` and `--verbose`. Verify in
      the transfer's spec that the plain form's argv is unchanged and that the new form carries
      both flags before `--end-of-options`.
- [x] 2.2 Write the parser of the fetch report in `adapters/git`: from standard output it takes the
      new id of the line whose local ref equals a given name, and answers empty when there is no
      such line or more than one. Mark it as the parser of untrusted text that it is. Verify with
      a unit spec over the outputs measured for design D2: a new ref, an unchanged ref, a
      fast-forward, a forced update, and empty output.
- [x] 2.3 Change `G/TouchpointFetch.java` to use the reporting fetch for both of its fetches and to
      build `OriginObservation.Observed` from the report at exit zero. Delete the private `tipOf`.
      Write red first: a spec in which a second fetch moves both tracking refs after the first
      fetch returned, through a wrapping `GitRunner`, and the first answer must still name the
      first pair. Add features for an unchanged pair and for a fetch that prints its lines and
      exits non-zero (a ref standing under the tracking branch's name).
- [x] 2.4 Old-way sweep, with the hits in the report: `git grep -n 'rev-parse' G/TouchpointFetch.java`
      is empty. Change the reason of `TouchpointFetch` in
      `bootstrap/src/test/groovy/com/github/oinsio/gnomish/architecture/OriginObservationBoundarySpec.groovy`
      to "the fetch's destination, never read back".
- [x] 2.5 Run `./gradlew :gittransfer:test`, `:adapters:git:test --tests '*TouchpointFetch*'
      --tests '*TaskBranchLocator*' --tests '*ReplicaPairReconciler*' --tests '*ReportingFetchSpec'
      --tests '*FetchReportSpec'`, the same through
      `scripts/linux-specs.sh`, `:bootstrap:test --tests '*OriginObservationBoundarySpec'`, and the
      scoped PIT runs of the changed classes.

- [x] 2.6 Narrow the plain form `GitTransfer.fetch(Origin, Refspec, Refspec...)` in
      `X/GitTransfer.java` to one refspec, and remove its `--atomic` arm: the reporting form alone
      takes several refspecs and carries `--atomic`. Its three callers (`G/BaseRefresh.java`,
      `G/CommitBaseFetch.java`, `G/TagBaseFetch.java`) pass one refspec each. Verify in the
      transfer's spec that the argv of a one-refspec fetch is unchanged, and with
      `git grep -n 'GitTransfer.fetch(' -- '*/src/main/*'` that no call passes more than one. Then
      run the checks of 2.5 again for `:gittransfer`.

## 3. A push sends one reading of the pair (FR4, NFR-S1, D3)

- [x] 3.1 Replace `GitPush.closing(String branch, RegisterRef register)` in `X/GitPush.java` by the
      form that takes each ref with its id as one value and pushes `<tip id>:refs/heads/<branch>` and
      `<register id>:<register ref>`. It refuses a value that is not one full object id. Verify in
      `GitPushSpec`.
- [x] 3.2 Change `G/ClosingPush.java`: `push(Path, String)` reads the pair with
      `FactoryRegisterRead.at` and pushes its ids. A reading with no register sends nothing and
      answers a failed result. A reading that could not be made does the same and never throws:
      the result fails the way the reading failed, and keeps a termination that is not an exit. Write red first, in `GT/PushedPairIdentitySpec.groovy`: a ref
      transaction lands between the reading and the send, through a wrapping `GitRunner`, and the
      bare origin must hold the pair that was read. Add features to `GT/ClosingPushSpec.groovy` for
      a register that is not a fast-forward and for a clone without a register.
- [x] 3.3 Consumer check, with evidence in the report: the nine consumers of the third row of the
      single-owner table call `push(Path, String)` unchanged, and
      `git grep -n 'GitPush.closing' -- '*/src/main/*'` shows `ClosingPush` alone.
- [x] 3.4 Run `./gradlew :gittransfer:test --tests '*GitPushSpec'`, `:adapters:git:test --tests
      '*ClosingPush*' --tests '*PushedPairIdentitySpec' --tests '*LifecyclePush*' --tests
      '*FirstPush*' --tests '*ParkDeliveryFence*'`, the same through `scripts/linux-specs.sh`,
      `:bootstrap:test --tests '*GitTransferConstructionBoundarySpec'`, and the scoped PIT runs.

- [x] 3.5 (FR10, UX3, D9) Change `ParkDeliveryNotes.behind` and `unverified` in `adapters/git` to
      take the task id and to print the atomic push of both refs, and for `unverified` the check
      of both refs. Write red first the two scenarios of "A hand push the factory advises carries
      the pair". Verify with `./gradlew :adapters:git:test --tests '*ParkDeliveryNote*' --tests
      '*ParkDeliveryFence*'`, with `ParkDeliveryNoteBudgetSpec` in particular, since the line grows,
      and with the scoped PIT run of `ParkDeliveryNotes`. `docs/guides/operator-guide-run.md` was
      corrected with the artifacts on 2026-12-22.

- [x] 3.6 (FR10, D9) Change the `RangeRefused` line of
      `application/src/main/java/com/github/oinsio/gnomish/app/AdmissionLine.java` to print the
      atomic push of both refs to the registered commit, the lease named for the branch only.
      Write red first: the scenario "A refused admission names an atomic push of both refs", in a
      spec that runs the printed command against a real bare origin in two states. With origin's
      register equal to the clone's, the branch goes back and the register stays. With origin's
      register behind it, the branch goes back and the register moves forward. In neither is the
      register forced. Update `AdmitCommandSpec`, and run `./gradlew :application:test --tests
      '*AdmissionLine*' --tests '*AdmitCommandSpec'`, the real-origin spec through
      `scripts/linux-specs.sh` as well, and the scoped PIT run of `AdmissionLine`.
      `docs/guides/operator-guide.md` was corrected with the artifacts on 2026-12-22.

## 4. An adoption holds the register it observed (FR5, NFR-R2, NFR-O1, D4)

- [x] 4.1 Change `BranchLocation.OriginRead.Observed(String tip)` in `application` to
      `Observed(String tip, Optional<String> register)` and fill it in `G/TaskBranchLocator.java`
      from the observation. Update every pattern over `Observed` (`G/TaskBranchAdoption.java`,
      `G/GitTaskBranches.java`, `G/DeliveredBranchReader.java` and the test fixtures). Verify with `./gradlew compileTestGroovy`.
- [x] 4.2 Give `G/RefTransaction.java` a verify-only entry (`verify <ref> <id>`, the all-zero id for
      absence) and verify its script in the transaction's spec.
- [x] 4.3 Change `FactoryRegister.createHead(Path repo, String taskId, String tip)` to take the
      register the adoption stands on and to verify it in the same transaction: the register
      the location carries (`BranchLocation.OriginRead.Observed`), which `TaskBranchLocator` fills
      by the rule of 4.7. The adoption reads no register itself.
      Add the feature "a clone register survives an adoption from an origin that lost its own". Write red first, in
      `GT/TaskBranchAdoptionSpec.groovy`: the register moves between the locate and the create, and
      no head may be created by that transaction. Verify that
      `BranchAloneWriteBoundarySpec` still passes: the create still moves the branch alone.
- [x] 4.4 Change `G/TaskBranchAdoption.java`: after a refused create with no local head it locates
      again and adopts the new observation, at most three passes, with one DEBUG line per repeat,
      and then throws the existing `IllegalStateException`. Wrap `adopt` in
      `application/.../app/serve/RemoteOutageSignalingTaskBranchGit.java` with the outage signal
      the classification of a ready location has, and correct its comment. Check every caller of
      `adopt` for one that acts, after the adoption, on a shape read before it, and name each in
      the report. Verify with features for: the newer
      observation is adopted, another adopter won, and three refusals in a row.
- [x] 4.5 Run `./gradlew :adapters:git:test --tests '*TaskBranchAdoption*' --tests '*RefTransaction*'
      --tests '*TaskBranchLocator*' --tests '*FactoryRegister*'`, the same through
      `scripts/linux-specs.sh`, `:bootstrap:test --tests '*BranchAloneWriteBoundarySpec'`, and the
      scoped PIT runs.

- [x] 4.6 (FR9, D8; do it right after 4.1, since it changes the same type) Move the ref name out
      of an observed location: `BranchLocation.RemoteTracking(String ref, OriginRead origin)`
      becomes `RemoteTracking(OriginRead origin)`, and `OriginRead.Unobserved(UntrustedText reason)`
      becomes `Unobserved(String ref, UntrustedText reason)`. Update every pattern over them:
      `G/TaskBranchLocator.java`, `G/TaskBranchAdoption.java`, `G/GitTaskBranches.java`,
      `G/BranchStateReader.java`, `G/DeliveredBranchReader.java`, `G/UnrefreshedTrackingRead.java`,
      `application/.../app/ClaimlessDeliveredCleanup.java` and the test fixtures. Verify with
      `./gradlew compileTestGroovy`.
- [x] 4.7 (FR9, D8) Give `G/FactoryRegisterRead.java` the reading of two given ids, the part of
      `at` after its `show-ref`, and make `at` use it. Change `GitTaskBranches.classifyShape`,
      `BranchStateReader.read`, `DeliveredBranchReader` and `UsageHistoryWalker.walk` to read an
      observed location from its pair. When origin carried no register, the clone's own register
      stands in its place (design D8, "An origin without a register"): `G/TaskBranchLocator.java`
      reads it once as it makes the location, and the location carries the register it is read at,
      so no reader and no adoption reads it again. Write red first: a plain fetch moves the tracking branch after the locate, through a
      wrapping `GitRunner`, and the shape of a parked task must stay the parked shape; the head an
      adoption creates is the tip the shape was read at; a status read shows the observed register; a usage read walks from it; and an origin that lost
      its register is read at the clone's register.
      Old-way sweep, with the hits in the report: no production file reads a ref name taken from
      an observed location, which the shape of `BranchLocation` now makes impossible to write.
      In the same split, give `ClosingPush` the two ids alone, with no second question
      (`merge-base`, `cat-file`) asked for a push, and verify in `GT/ClosingPushSpec.groovy` that a
      push runs one git process before the send. `FactoryRegisterRead.java` is at the 200-line
      limit, so the split moves code into a class of its own; the read stays one owner, and
      `PairReadBoundarySpec` lists the new file.
- [x] 4.8 (FR9, D8) Run `./gradlew :adapters:git:test --tests '*GitTaskBranches*' --tests
      '*BranchStateReader*' --tests '*DeliveredBranchReader*' --tests '*UsageHistoryWalker*' --tests
      '*TaskBranchLocator*' --tests '*UnrefreshedTrackingRead*'`, `:application:test --tests '*ClaimlessDeliveredCleanup*' --tests
      '*TakeClaimAndWorkSpec' --tests '*TakeClaimLocateOutageSpec'` (the two specs that cover
      `TakeWorkRouter`, which has no spec of its own name), `:bootstrap:test --tests '*OriginObservationBoundarySpec'`, and the
      scoped PIT runs of the changed classes.

- [x] 4.9 (FR11, D10) Make `ClaimedRunFailureDispatch.onFailure` classify the cause a
      `BranchRecoveryFailedException` carries by the arms it has for an unwrapped failure, the
      operator preconditions among them, and keep the wrapper for the crash arm alone. Delete the
      pass-through list in `TakeDispositionResume.resumeExisting`, except that the wrapper does not
      wrap itself. Write red first the three scenarios of "A refusal met during a repair keeps its
      own outcome" (`// Scenario: tracker/tracker-take / <title>`), and one spec that runs every
      typed arm of the dispatcher under a parked shape and compares the outcome with a clean
      shape's. Extend `TakeClaimLocateOutageSpec` to a parked task. Sweep, with the hits in the
      report: every `catch` of a type the dispatcher has an arm for, between `resumeExisting` and
      `onFailure`.
- [x] 4.10 (FR11, D10) Run `./gradlew :application:test --tests '*ClaimedRunFailureDispatch*'
      --tests '*TakeCrashAbort*' --tests '*TakeClaimLocateOutageSpec'` with a `--tests` pattern for
      each spec task 4.9 added (`TakeDispositionResume` has no spec of its own name before 4.9),
      `:bootstrap:test --tests '*TakeLifecycle*'`, and the scoped PIT runs of the two changed
      classes. Name in the report every pattern that matched no spec.

## 5. An admission reports the commit it wrote (FR6, D5)

- [x] 5.1 Make `TaskLifecycleCommitWriter.commit(String, List<TreeEdit>, TaskLifecycleEvent,
      LifecycleRange.Closing)` return the `ObjectId` it landed. Its other callers ignore the value
      by name (`var _ =`). `landAbort`, `create` and `createFirst` return the id they landed too.
- [x] 5.2 Change `G/GitOperatorAdmission.java` to build `OperatorAdmission.Admitted` from that id and
      delete its private `reading` method. Write red first, in
      `GT/GitOperatorAdmissionSpec.groovy`: a commit lands on the branch right after the
      admission's transaction, through a wrapping `GitRunner`, and the admission must name its own
      commit.
- [x] 5.2a (FR6, UX1, D5) Change the sentence of `AdmissionLine` to "closed by the factory's commit
      <id>, written to the branch and the register together", and the expectations of
      `AdmitCommandSpec` and `InMemoryTakeAdmissionSpec` with it. The sample in
      `docs/guides/operator-guide.md` already reads so.
- [x] 5.3 Run `./gradlew :adapters:git:test --tests '*GitOperatorAdmission*' --tests
      '*TaskLifecycleCommitWriter*'`, `:application:test --tests '*AdmitCommandSpec'`, and the
      scoped PIT runs.

## 6. The owners are listed (FR7, M2, D6)

- [x] 6.1 Write `bootstrap/src/test/groovy/com/github/oinsio/gnomish/architecture/PairReadBoundarySpec.groovy`
      after `OriginObservationBoundarySpec`: two allowlists compared for equality, the files that
      spell `TaskBranchRefs.head(` and the files that spell `FactoryRegisterRefs.of(`, each file
      with its reason, and the assertion that the scan reached every module. Verify that it passes,
      and that adding a call to an unlisted file fails it (try it and revert).
- [x] 6.2 Bring the class comments of `FactoryRegisterRead`, `TouchpointFetch`, `ClosingPush`,
      `FactoryRegister`, `TaskBranchAdoption` and `GitPush` in line with what they now do, and add
      `Implements FR<n> of fix-torn-pair-read` to each. Check `docs/glossary.md` and the operator
      guides for a sentence that describes the old reads, and correct any that is found.
- [x] 6.3 (FR12, D11) Add three more lists compared for equality (as built: in `RefReadBoundarySpec.groovy` beside `PairReadBoundarySpec`, with the shared search in `SourceSpelling.groovy`), each
      file with its reason: the files under `src/main` that spell `"--verify"`, the files that
      spell `"show-ref"` and the files that spell `"rev-parse"`. Verify that a `rev-parse --verify` added to an unlisted file fails it
      (try it and revert).

## 7. A write through the task worktree stands on one reading (FR8, D7)

Consumers, all in `G`: `GitTaskRepository.java` (`apply`, `confirmTerminalWrite`, `createTask`),
`GitAttemptPersistence.java` (`persist`), `WorktreeSnapshot.java` (`commit`), `WorktreeSalvage.java`
(`salvage`). Each red-first spec uses a `GitRunner` that wraps the real runner and lands a commit
with its register, through a ref transaction, after the writer's reading of the pair.
Tasks 7.1 to 7.4 change signatures that compile only together. Write the red-first specs of all
four first, then make the production edits, and run each task's named checks once the module
compiles.

- [x] 7.1 Change `RegisterBase.show` and `carries`, `EnvelopeRestore.restore` (and
      `HostRoundBoundary.restore`), `RequiredTaskJson.atRegisterOf`, `RequiredTaskState.atRegisterOf`
      and `TerminalWriteMarker.clearPending` to read at a `RegisteredCommit` the caller passes, where
      they take a task id and spell the register's name. A caller with no register restores
      nothing. Change `carries` to `git ls-tree <commit> -- <path>` (design D7): a printed line is
      yes, exit 0 with no line is no, and every other exit is `BranchTipUnavailableException`.
      Write red first: a registered commit whose tree the clone does not hold makes
      `EnvelopeRestore.restore` refuse, where it skipped the restore. Verify with the specs of these classes and with
      `git grep -n 'FactoryRegisterRefs' G/RegisterBase.java G/EnvelopeRestore.java`, which is empty.
- [x] 7.2 Change `WorktreeClosingCommit.commit` and `commitAllowingEmpty` to take the
      `RegisterReading` from the caller and delete the reading inside `close`. Write red first, in
      `GT/WorktreeClosingCommitSpec.groovy`: the pair moves after the reading the caller passes, and
      the outcome is `Failed` at the closing ref transaction with neither ref moved by it.
- [x] 7.3 Change `GitTaskRepository`: `apply` and `confirmTerminalWrite` read the pair first
      (`LifecycleRange.read`), read `task.json`, `state.json` and the restore at its registered
      commit, and pass the reading to the closing commit; `createTask` passes the reading it takes
      after the branch is created. A lifecycle write on a branch with no register fails as it does
      today. Write red first two features: a commit that lands during
      `apply` fails it with `GitTaskRepositoryException` and stays the tip, and a register that
      moves between the two document reads changes neither document.
- [x] 7.4 Change `GitAttemptPersistence.persist`, `WorktreeSnapshot.commit` and
      `WorktreeSalvage.salvage` the same way: the reading is taken at the start of the method,
      before the restore. Write red first one feature for each: a commit that lands after the
      reading fails the write (`GitPersistFailedException`, `GitPersistFailedException`,
      `GitSalvageFailedException`) and lands nothing. A register that cannot be read at the
      start of the write keeps the same outer type of each write, with
      `BranchTipUnavailableException` as its cause, as `GitTaskRepository` already answers
      `GitTaskRepositoryException`: red first one feature for each.
- [x] 7.4a (FR8, D7) Make `bootstrap/.../app/ContainerTipReader.java` answer `task.json` and
      `state.json` from one reading of the register, at one registered commit, and make
      `ContainerResumeRunner` take both from it. Write red first: a closing commit that lands
      between the two reads gives both documents of the first commit. Check the host reads of
      `HostResumeMechanics` for the same and bring them to it when they differ, with the finding
      in the report. Leave `recordedIdentities` as it is. Run the specs of the reader and of the
      box resume, with the scoped PIT run.
- [x] 7.5 Old-way sweep, with the hits in the report: `git grep -n 'pair.at\|new FactoryRegisterRead'
      G/WorktreeClosingCommit.java` is empty, and every caller of `commit` and
      `commitAllowingEmpty` passes a reading it took before its first read at the register. `RegisterBase`
      and `EnvelopeRestore` left the register list of `PairReadBoundarySpec` at task 7.1. The four
      callers are not added to the list of the branch: they name no branch, and one line,
      `WriteReading`, stands for them. Bring both first readings of a
      write, the pair (`WriteReading.begin`) and the tree of the registered commit
      (`EnvelopeRestore`), to one rule by `BranchTipUnavailableException.cutOff()`: a read that
      was cut off leaves as the bare exception, and a read git refused leaves as the outer type
      of the write with the refusal as its cause. Red first for each of the four writes: a
      cut-off read of the pair is not wrapped, and a refused read of the tree is. Bring the
      comment of `WorktreeSalvage.salvage` to the rule. Add the obligation "the write stands on the
      reading it began with" to the `Kept in sync with` comments of the eight classes of the four
      pairs named in design.md, "Sync surfaces", and to `docs/sync-pair-registry.md`: the row of
      the `GitAttemptPersistence` pair gains it, and the three pairs that have no row get one.
- [x] 7.5a (D7, D11) Two follow-ups of task 7.5. First, bring the container end of the salvage
      pair to the `cutOff()` rule: `SalvageImport.read` turns a cut-off read into
      `GitSalvageFailedException` and drops the cause. A cut-off read leaves as the bare
      exception, and a read git refused leaves as `GitSalvageFailedException` with the refusal
      as its cause. Red first for both. Second, order the advice of a parked task with a pinned
      base so that it does not contradict itself: `ParkedBaseTrailer` appends "Then return the
      task to work." to every advice. The order is the repair, then "Then return the task to
      work.", then "If that is not possible, close this task and create a new task for the
      work: the factory does not start a task a second time." The advice of a new task keeps
      its ending. Change the specs that quote the text. Leave `docs/releases/v0.2.0.md` and
      `VersionOneBranchMigrationSpec` as they are: `refuse-task-with-gone-branch` rewrites them.
- [x] 7.6 Run `./gradlew :adapters:git:test --tests '*WorktreeClosingCommit*' --tests
      '*GitTaskRepository*' --tests '*GitAttemptPersistence*' --tests '*WorktreeSnapshot*' --tests
      '*WorktreeSalvage*' --tests '*EnvelopeRestore*' --tests '*TerminalWriteMarker*' --tests
      '*HostRoundBoundary*'`, the same through `scripts/linux-specs.sh`, `:bootstrap:test --tests
      '*TakeLifecycle*' --tests '*InMemoryTake*' --tests '*PairReadBoundarySpec'`, and the scoped
      PIT runs of the changed classes.

## 8. The whole build (M1, M4)

- [x] 8.1 Run the race feature of `InMemoryTakeAdmissionSpec` 40 times under CPU load on macOS
      (a temporary `where:` of 40 runs, reverted afterwards) and through
      `scripts/linux-specs.sh --repeat`. Verify 40 of 40 on each.
- [x] 8.2 Run `openspec validate fix-torn-pair-read --strict`, `scripts/check-merged-specs.sh
      fix-torn-pair-read` and `./gradlew checkSpecContract`.
- [x] 8.3 Run `scripts/linux-specs.sh :adapters:git:test :gittransfer:test`, then the root
      `./gradlew check` once, and fix what fails.

## Workflow follow-up

- Archive the change with `/opsx:archive` in the same pull request, so the main specs move with
  the code.
- The operator commits and pushes; the factory's agent never commits.
