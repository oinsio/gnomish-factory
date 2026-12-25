# Proposal: model-branch-register-pair

## Why

Every task has two refs that are only true together: the task branch and its factory register.
The glossary calls them "the pair". The rules of the pair say who may move it, what one reading
is, how the tip stands against the register, what may lie above the register, and how the pair
reaches origin. A review of the code on 2026-12-23 read every file of the git modules and found
these rules spread over about 27 classes, with no object that holds them.

The owner wants the git code to become a standalone library, possibly a repository of its own.
Today it is neither a library nor a model. What the reading found, each re-read for this
proposal:

- **Two writers of one ref transaction.** The glossary names `FactoryRegister` the owner of the
  pair in the clone. `PairCommitWrite` moves the same pair without it, through `CommitBuilder`
  in `gitobjects`, which holds its own text of the transaction
  (`gitobjects/…/CommitBuilder.java:132-158` beside `adapters/git/…/RefTransaction.java:151-168`).
  One end writes `verify` lines and spells a creation as an update from the all-zero id. The
  other has no `verify` and spells `create`. The two are not a declared pair. A third writer
  creates the branch of a new host task alone, by `git branch`
  (`adapters/git/…/TaskBranchCreator.java:77`).
- **One loop written four times.** "The pair moved, read it again and repeat" exists in
  `ReplicaPairReconciler.java:73`, `TaskBranchAdoption.java:51`, `SalvageImport.java:43` and
  `GitOperatorAdmission.java:48`. Each has its own constant with the value 3, its own counter
  and its own exception when the passes are spent. Three more writers repeat nothing at all
  (`TaskLifecycleCommitWriter.java:212-220`, `WorktreeClosingCommit.java:137-139`,
  `HarvestAdmission.java:151-153`), also when git refused the write while no ref moved.
- **Two words for one relation.** How two commits relate is `TipRelation` in `domain` (24 uses
  in `adapters/git`) and `DivergenceOutcome` in `application`. Its member
  `NO_REMOTE_TRACKING_REF` means "either tip is unknown" in `ReplicaRelation.java:39-41` and
  "the local branch does not exist" in `ReplicaPairReconciler.java:151-153`.
- **Three types for one verdict.** A judged range is `RangeVerdict`, `JudgedRange.Judgement`
  and `AdmittedRange`, with two converters and nine places that turn the verdict into an
  exception.
- **Ten push classes around one sender.** The question "is origin configured" is asked in nine
  of them, and the answer "no origin" becomes four different things. In
  `ParkDeliveryFence.java:74-76` it becomes "delivered". The glossary defines one delivery
  fence. Its two implementations differ after a push that was cut off by its deadline:
  `ParkDeliveryFence.java:146-180` asks origin once more, and
  `RemoteAttemptDelivery.java:96-111` does not.
- **The direction of the dependency.** Of the 226 files of `adapters/git`, 111 import
  `application` and 99 import `domain`. The types the git code answers with are declared at its
  user. In the other direction `domain` holds the relation of the pair, and `gittransfer`,
  which is otherwise generic, holds the factory's ref namespaces
  (`RegisterRef.java:25`, `:31`, `QuarantineRef.java:27`).
- **A suspected defect.** The task branch is fetched by its short name
  (`TouchpointFetch.java:92`), while a base is fetched by its full name
  (`BaseRefresh.java:130-134`) and a name that is both a branch and a tag is refused because
  "Git would silently prefer the tag" (`BaseRefresh.java:152-157`). A tag on origin with the name of a task
  branch may then be what the touchpoint fetch lands.

None of the consequences was reproduced. Each is derived by reading the code, so the work on
each starts with a measurement on a real repository.

The sibling change `answer-git-questions-once` handed six items to this change in its NG1, and
`single-entry-task-run` drew its line with this change in its design D9. This is the change
they name.

Scope, by the owner's decision of 2026-12-24. A first draft of this change modelled the pair
and left the rest of the library to three follow-up changes. A review measured that this
turned about a sixth of the dependency: of 80 imports of the factory in the classes of the
library, about 14 left. The owner decided that the git library is made in this one change,
because a series would stretch the work too far. The rule "one change is one initiative of one
to four weeks" (`.claude/rules/process-invariants.md`) does not bound this change, by that
decision. What stays out is the move of the library into a repository of its own. The change
is made safe by its order: every task leaves its modules compiling and its named specs green,
every phase ends with a stated gate, and a build gate holds the direction from the second
phase.

Order: this change starts after `fix-torn-pair-read`, `answer-git-questions-once`,
`refuse-task-with-gone-branch`, `own-sandbox-box`, `answer-tracker-calls-once`,
`unify-run-ending`, `single-entry-task-run` and `drive-task-run-over-medium` are archived.
`drive-task-run-over-medium` is written. It comes before this change, and its proposal states
the same order. These artifacts are written against
the working copy of 2026-12-23 and against the written artifacts of the others, so the first
task group reads the code again and corrects the artifacts through `/opsx:update`.

Two requirements are modified by an earlier sibling and by this change. "The register moves
forward under its own expected value" is modified by `refuse-task-with-gone-branch`, and the
delta of this change is layered on that one. "A refused write is repeated within the existing
passes" is added by `answer-git-questions-once`, and this change modifies it (design D4). The
capability `git/git-answers` has no stable spec until that sibling is archived, and OpenSpec
refuses a `MODIFIED` delta for a capability that does not exist. So the text of that delta is
held in design D4, and task 0.5 writes it into `specs/git/git-answers/spec.md` as soon as the
sibling is archived, before any code of this change.

Eight more active changes edit a file under `adapters/git`: `add-subprocess-access-log`,
`rename-tracker-token`, `add-claim-return`, `add-signal-transitions`, `add-stage-iteration`,
`add-vault-secrets-provider`, `parallelize-nightly-mutation-run` and
`require-operator-grant-for-law-secrets`. None of them blocks the start. Each lands before
the package moves of this change begin or after this change is archived (design, Risks).

## What Changes

- The pair becomes one model inside the git code, in a package of its own that imports no type
  of the factory. The model holds one reading, one relation of two commits, one standing of the
  tip against the register, one verdict of a range, and the moves of the pair as named
  transitions.
- Every move of the pair is one ref transaction written by one owner, on both process seams.
  `CommitBuilder` stops moving refs.
- A refused move is repeated by one rule with one bound. A move that git refused while no ref
  moved is repeated by every writer. A move that lost a race is repeated only where the writer
  builds its content again from a new reading. The requirement of `answer-git-questions-once`
  that a writer without a loop gains no retry is modified to this rule.
- What `refuse-task-with-gone-branch` built joins the model. The removal of a left register
  and the removal of the tracking ref of a gone branch are written by the one writer. The
  replacement of a register that origin kept is a protocol of the one delivery service, and
  the push form with two leases has one sender.
- The pair is delivered to origin by one service with one outcome. The service asks once
  whether origin is configured. The delivery fence is written once, and after a push that was
  cut off it asks origin once, for a park and for an external check alike.
- The branch of a new host task is created by the same writer, and no longer by `git branch`.
- `DivergenceOutcome` leaves `application`. `TipRelation` stays in `domain` as the factory's
  own fact about a branch, and the git code no longer uses it.
- The factory's ref namespaces leave `gittransfer`. The factory hands them over once, as one
  value.
- Every production class of `adapters/git` is assigned to one of three layers: generic git,
  the pair, and the factory's record on the branch. Each class is moved into the package of its
  layer.
- The two library layers stop importing the factory. Every import of `domain`, `application`,
  the event catalog and the base leaf in them gets a resolution in this change: a type of the
  library takes its place, or the adapter passes what is needed as a parameter, or the class
  belongs to the adapter.
- The answers that are shaped by git get types of the library. `application` and `domain` keep
  their answer types as the words of their ports, and one mapper in the adapter builds each.
- The library becomes Gradle modules of its own: `gitrun` and `gitpair`, beside `gitobjects`
  and `gittransfer`. They depend on each other and on the two generic leaves `subprocess` and
  `untrustedtext`. The factory's adapter `adapters:git` is a separate module over them.
- A build gate holds the direction from the second phase, before any code of the model: the list of factory imports in the
  library layers is a committed list with a recorded length, the length only goes down, and it
  ends at zero. The lengths are held in a committed record that the build checks, so the rule
  needs no history of commits.
- The touchpoint fetch names the task branch by its full ref name, if the measurement confirms
  the suspected defect.
- No fetch writes the register of a clone, if the measurement confirms that the forced
  in-place fetch can move a register under a head. The fetch then lands a copy, and the
  register of a clone without a head is set by a ref transaction that verifies that no head
  exists.
- The architecture specs that walk the sources of the git code take their directories from
  one owner. The build fails when a class of the git code lies where no spec looks, so a gate
  cannot check less after a class moved.
- The registry of declared pairs is brought in line with the code for the pairs of the git
  adapter.

No operator-facing format, file, option or exit code changes. Nothing is breaking. Every line
of the log keeps its code, its level and its facts. One behaviour that an operator can see
changes: an external check whose push was cut off while
origin already holds the attempt commit goes on to poll, where it reported "could not be
verified" before.

## Capabilities

### New Capabilities

- `git/branch-register-pair`: how the pair of a task branch and its factory register is moved,
  repeated after a refusal, compared and delivered to origin.
- `git/git-library-boundary`: which part of the git code is a library, which modules it is,
  what it may depend on, and what the factory hands to it.

### Modified Capabilities

- `git/git-task-persistence`: the requirement "The register moves forward under its own
  expected value" says that a writer whose move lost its reading reads the pair again. That
  holds for some writers and contradicts the requirement "A write through the task worktree
  stands on one reading" of `fix-torn-pair-read` for the others. The scenario is brought in
  line with the one rule of this change.
- `git/git-answers`: the requirement "A refused write is repeated within the existing passes",
  which `answer-git-questions-once` adds, forbids a retry to a writer that has no loop. It is
  modified to the one rule of this change: every writer of the pair repeats a refusal with
  nothing moved, within three tries. The delta is written by task 0.5 from the text of design
  D4, because the capability does not exist until that sibling is archived.
- `build-system/module-layering`: the requirements "Layered Gradle module tree" and "Enforced
  acyclic dependency direction" gain the two new modules and their permitted edges. No scenario
  of either is dropped, and the three scenarios about `gittransfer` and `gitobjects` stay true
  as they are written.

## Impact

- A new module `gitpair` (package `com.github.oinsio.gnomish.gitpair`): the model of the pair,
  about 25 new types, and the process classes of the pair moved from `adapters/git`.
- A new module `gitrun` (package `com.github.oinsio.gnomish.gitrun`): about 40 generic classes
  moved from `adapters/git`, with four new answer types, two ports and one observer.
- `adapters/git`: keeps the record layer, about 125 classes, in its package. Every class of it
  that calls a moved class changes its imports. About 15 new small classes: the mappers, the
  two observers' implementations, the refusal function, and the holders of what moved up from
  library classes. Deleted: `ReplicaRelation`, `OriginRegisterArms`, `AdmittedRange`,
  `PushOutcome`, `OriginDelivery`, and `LeftRegisterAtOrigin` of
  `refuse-task-with-gone-branch`, whose decision becomes a protocol of the delivery.
- Tests: a spec moves with its class when it names no class of the record layer. A spec that
  names one stays in `adapters:git`. The shared test helpers of the git specs (`ScriptedGit`,
  `ActsAfterGitCall` and the fixtures the moved specs use) move to `test-fixtures`. The
  `bootstrap` tests that name a class of the git adapter (289 files) change their imports.
- `gitobjects`: `CommitBuilder`, `CommitRequest`, `GitObjects`, `RefRead`, and the new
  `RefTransaction`, `GitDirectory` and `ShowRefLine`. Its module edges do not change.
- `gittransfer`: `RegisterRef`, `QuarantineRef`, `GitPush`, `GitTransfer` (the harvest form),
  and the new `RefNamespace`. Its module edges do not change: it stays without any.
- `application`: `DivergenceOutcome` is deleted, and `TaskWorktreeGit.reconcile` answers
  nothing. No other type of `application` changes. `BranchLocation`, `BranchAdoption`,
  `LocalTaskBranch`, `BaseRefKind`, `BaseRefreshOutcome`, `ResumeBaseOutcome`, `BaseRefusal`,
  `OriginContact`, `DefaultBranchDiscovery`, `ParkDeliveryVerdict`, `OperatorAdmission.Delivery`
  and the exceptions of the git port keep their names and their members.
- `domain`: no type changes. `TipRelation` is built by the adapter.
- `adapters` (the coarse module) and `bootstrap`: the openers of the object store take the git
  directory from its one owner. `bootstrap` wires the two observers and the refusal function.
- Build: `settings.gradle`, two new `build.gradle` files, two new `gradle.lockfile` files, the
  mutation and verification conventions for the two modules, and the layering allowlist of
  every module that reaches the new modules.
- `bootstrap` tests: 59 architecture specs name the git adapter. 21 of them name files of the
  two library layers, and 42 walk a source directory of the adapter. A new owner of the roots
  of the git code and a new spec `GitScanCoverageSpec` keep each of them seeing the classes
  that move. A second new spec, `GitLayerBoundarySpec`, holds three committed lists and two
  records of lengths.
- `docs/glossary.md`, `docs/sync-pair-registry.md`, a new ADR on the layers and modules of the
  git code, and notes in `docs/adr/0008-git-transfer-policy.md` and
  `docs/adr/0012-git-invocation-policy.md`.
- No new external library. The git floor (2.56) does not change.

## Goals

- G1: every rule of the pair has one holder: one writer of its ref transaction, one rule of
  repetition, one vocabulary of relation, one verdict of a range, one delivery to origin.
- G2: the git library imports no type of the factory. It answers with its own types and takes
  what it needs from the factory as parameters.
- G3: the three layers of the git code are three packages, and the build holds the direction
  between them from the second phase of the change to its end.
- G4: the library is modules of its own. No git module gains a dependency on the core,
  `gittransfer` loses its knowledge of the factory's ref names and keeps its empty dependency
  list.
- G5: the library can leave the repository by moving four module directories and two leaves,
  with no edit of a source file.
- G6: the change can be implemented task by task by an implementer who sees one task. After
  every task every touched module compiles and the specs the task names are green, and every
  phase ends with a stated gate that passes.

## Non-Goals

- NG1: moving the library into a repository of its own: its build, its versions, its
  publication, and the factory consuming it as an artifact. This change ends with the library
  as four modules of this repository (`gittransfer`, `gitobjects`, `gitrun`, `gitpair`) and
  two leaves (`subprocess`, `untrustedtext`). What the follow-up does: it moves those six
  directories, gives them a build and a version, and replaces the six project dependencies of
  the factory by artifacts. It also renames the product-named constants that stay in
  `gittransfer` (`GitTransfer.BRANCH_PARAMETER`, `TransferSource.SeedPath.SAFE_DIRECTORY_CONFIG`),
  which are wire names shared with the sandbox script. Pickup: the change that makes a second
  product or a second repository consume the git library.
- NG2: one outcome type of a base in `application`. `BaseRefreshOutcome` and
  `ResumeBaseOutcome` are twins, and four switches turn them into the same three fates. This
  is NG2 of `unify-run-ending`, which named this change as the pickup. This change takes the
  half that is git's: the library answers both with one type, and the adapter builds both
  application types from it. The two application types and their four switches stay, because
  they are words of the ports and their switches are in `application`. Pickup, restated: the
  change that adds a third outcome type of a base refresh or a fifth switch over the two.
- NG3: the application's direct use of `gitobjects`. `application` declares `:gitobjects` and
  imports `GitObjects` in 10 files and `ObjectId` in 20, also in signatures of its ports. This
  change adds no such use and adds no edge: `application` cannot name `gitrun` or `gitpair`.
  Pickup: the change of NG1, or the change that adds a port of `application` whose signature
  names a type of `gitobjects` other than `ObjectId`.
- NG4: a leaf of git names below `gittransfer`. Design D11 decides that it is not created, and
  the module tree is drawn without it. This closes NG3 of `answer-git-questions-once`, whose
  pickup was that leaf: the shape of an object id and of a branch name stays checked in
  `gitobjects` and in `gittransfer`, and the two checks become a declared pair with an identity
  spec. Pickup: none. It is a decision and not a deferral.
- NG5: the rules of a restart after a gone branch. They are the subject of
  `refuse-task-with-gone-branch`, which lands before this change: who may remove a register
  that a branch left behind, on which answer of origin, and the named exception to "the
  factory never forces a push" (its design D15, which awaits the owner's confirmation in its
  Q1). This change changes none of those rules. It gives what that change built a place in the
  model: the two removals are transitions of the one writer, and the replacement at origin is
  a protocol of the one delivery (design D2, D3, D7). If the owner refuses the exception, that
  change drops its push form, and the third protocol of design D7 loses its replacing step
  through `/opsx:update`. Pickup, if `refuse-task-with-gone-branch` is not archived when
  this change starts: this change waits for it, because both edit the writers of the pair.
- NG6: one shape check of a pending commit. Three classes check it on the container path
  (`HarvestedStateCommitCheck`, `InBoxPendingCommit`, `GnomeRangeInspection`).
  `answer-git-questions-once` (design D7) removes the one check that passed when git failed.
  The three stay. Pickup: the change that adds a kind of closing commit, or that changes what
  a pending commit may hold.
- NG7: the closing commit as a value with kinds, one host writer of "restore, stage, stamp and
  land", and the record of a task at a registered commit as one loaded value. They are the
  factory's record on the branch, not the pair. The second is the subject of
  `single-entry-task-run`. Pickup for the first: the change that adds a kind of closing commit
  or a fifth host writer of one.
- NG8: the removal of `exitCode()` from `GitCommandResult`. Design D13 of
  `answer-git-questions-once` left it to this change "which moves those classes". This change
  moves them, so the condition is met, and the item is re-deferred on purpose: 51 files read
  `exitCode()`, the removal rewrites the failure message of every command, and the moves of
  this change edit no behaviour (design D20). Pickup, restated: the change that adds a file to
  the list of `GitAnswerBoundarySpec` that holds the readers of `exitCode()`, or the change
  that changes the failure message of a git command of `gitrun`.
- NG9: one implementation of the read of one ref for both process seams. This is NG4 of
  `answer-git-questions-once`. Its pickup names the change that moves
  `BranchTipUnavailableException` into the library. This change does not move it: the library
  gets the failure from a function the adapter passes (design D19), and the exception stays
  the application's. This change gives the three parsers of a `show-ref` line one parser and
  leaves the two flows. Pickup, restated: the change that adds a third reader of one ref, or
  that changes what `RefLookup` or `RefRead` answers for a ref git could not read.
- NG10: one write path for the lifecycle commits of the two media. This is NG6 of
  `fix-torn-pair-read` and NG8 of `model-task-run-aggregate`. This change gives both media one
  writer of the ref transaction and leaves the two builders of the commit object. It adds no
  medium and no durable step, so the deferral stands with its condition.
- NG11: one pointer instead of the branch and its register. This is NG1 of
  `fix-torn-pair-read` and NG11 of `harden-verification-integrity`. This change adds no branch
  shape and finds no defect that one reading and id-carrying writes cannot express. The
  deferral stands with its condition.
- NG12: git's own wait for the lock of the ref store. NG3 of `own-git-invocation-policy` left
  it alone because "there is no evidence of ref-lock contention", and named no condition. It
  is judged here: the wait is not raised. Task 1.4 of this change is the first measurement of
  a writer that fails on a held lock. Pickup: that measurement shows a lock held longer than
  three passes absorb.
- NG13: the retry policy of a best-effort push. NG1 of `bound-subprocess-commands` holds: a
  best-effort push stays one attempt and one WARN.
- NG14: the entry "model-task-run-aggregate O1: 'This write is an outcome's, and maybe an
  abort's' is worked out again at each step of a lifecycle write" of
  `docs/refactoring-register.md`. This change edits `TaskLifecycleCommitWriter` and
  `LifecycleRange`, which the entry names, and adds neither a `RunCommand` variant nor a
  lifecycle event. The entry stands with its pickup.
- NG15: a local head without its register. NG5 of `fix-terminal-receipt-convergence` stands.
  This change does not touch the local arm of the locate.

## Users & Scenarios

- U1: two `serve` slots of one clone work on two tasks. One fetches while the other writes a
  lifecycle commit, and the fetch holds the lock of the ref store longer than git waits. Today
  the lifecycle write fails and the run ends in the crash arm, though no ref of the task moved.
  After this change the write is repeated and lands.
- U2: an external check delivers its attempt commit. The push is cut off by its deadline after
  origin has taken the commit. Today the check answers "could not be verified". After this
  change the fence asks origin, origin carries the commit, and the check polls.
- U3: somebody pushes a tag named `gnomish/T-1` to origin. If the measurement confirms the
  suspicion, today the touchpoint fetch of task `T-1` lands the tag's commit as origin's tip.
  After this change the fetch names `refs/heads/gnomish/T-1` and lands the branch.
- U4: a developer adds a rule to the ref transaction of the pair. Today the rule reaches one
  process seam. After this change there is one text of the transaction.
- U5: a developer adds an import of `application` to a class of the library. The module does
  not compile, because `gitrun` and `gitpair` have no such dependency.
- U6: a developer wants to use the pair of a branch and a register in another product. He
  takes the four modules and the two leaves. He hands in his own ref namespaces, his own rule
  of a range, his own refusals and his own observer, and imports nothing of the factory.
- U7: a developer implements this change one task at a time. After each task the modules
  compile, and a task that would add a factory import to the library fails the gate before
  review.
- U8: a developer moves a class of the git code into another package. An architecture spec
  that walked the old directory fails and names the file it no longer sees, and does not stay
  green.

## Requirements

### Functional

- FR1: every move of a task branch or its register in a clone is one ref transaction built by
  one owner, on both process seams. The text of the transaction has one renderer.
- FR2: the factory changes the pair in a clone only through the transitions of its state
  table, the creation of the branch of a new host task included. A transition that the table
  does not have for the standing of the pair is refused before any git process runs. The
  writes the table does not hold are named exemptions, each with its reason.
- FR3: a move of the pair has one answer type on both process seams: landed, lost race,
  refused with nothing moved, and unknown.
- FR4: a move that git refused while no ref moved is repeated by every writer of the pair,
  within one bound that is named once. A move that lost a race is repeated only by a writer
  that builds its content again from a new reading. Every other writer fails on a lost race
  with the step named, as it does today.
- FR5: how two commits relate has one vocabulary inside the git code: the same, ancestor,
  descendant, diverged. Where the tip stands against the register is derived from it. A
  question git did not answer is never one of these values.
- FR6: the verdict about a range of commits has one type with three values: passed, violated,
  cannot verify. It is turned into the failure of a port in one place. The rule a range is
  inspected by reaches the pair model through a port, so the model knows no rule of the
  factory.
- FR7: delivering the pair to origin has one outcome type: delivered, origin behind,
  unverified, and no origin. The question "is origin configured" is asked once for one
  delivery, by the delivery service.
- FR8: the delivery fence has one implementation. It checks that origin carries the commit,
  pushes the pair, pushes once more after a refusal, and asks origin once after a push that
  was cut off by its deadline. After an interrupt it asks nothing.
- FR9: the answer "no origin" keeps the consequence it has today for each consumer, and each
  consumer states it in one place: a park has nothing to deliver, an external check cannot
  deliver, a best-effort push sends nothing and says nothing, an admission reports that there
  is no origin.
- FR10: a touchpoint fetch names the task branch by its full ref name, so a tag of the same
  name on origin is never landed as the branch.
- FR11: every production class of the git adapter is assigned to one of three layers: generic
  git, the pair, or the factory's record on the branch. At the end of the change each layer is
  a package of its own: `gitrun`, `gitpair` and `adapter.git`.
- FR12: a class of the generic layer or of the pair layer imports no type of `domain`,
  `application`, the sandbox modules or another module of the factory. A class of the generic
  layer names no class of the other two layers, and a class of the pair layer names no class
  of the record layer.
- FR13: the types the library answers with are declared in the library. `domain` and
  `application` keep answer types in their own words, with the names and members they have
  today, and one mapper in the adapter builds each of them.
- FR14: `gittransfer` holds no ref namespace of the factory. The factory hands the namespaces
  of the register, of its fetched copy and of the harvest quarantine to the git code once, as
  one value. A namespace that could name a branch, a tag or a remote-tracking branch is
  refused.
- FR15: the names of one pair (the branch, its head ref, its tracking ref, the register, the
  register's fetched copy and the quarantine) are derived once, as one value. A class of the
  library takes that value or a ref name, and never a task id.
- FR16: the git directory of a clone or of a worktree is found by one owner, which every
  opener of the object store can reach without a new edge between modules.
- FR17: one parser reads a line of `git show-ref` for the read of one ref on both process
  seams and for the read of the pair.
- FR18: the rows of `docs/sync-pair-registry.md` and the `Kept in sync with` comments of the
  declared pairs of the git code say what the code does.
- FR19: one attempt of the first push of a new task is one plain push and, when the push did
  not report success, one question to origin, as `refuse-task-with-gone-branch` leaves it.
  It is a protocol of the one delivery service. The question whether the clone has an origin
  is asked once for all attempts.
- FR20: the library is the modules `gittransfer`, `gitobjects`, `gitrun` and `gitpair`. The
  two new modules depend on the library's modules below them, on `subprocess` and on
  `untrustedtext`, and on no other module of the factory. `adapters:git` holds the record
  layer and depends on them. `gittransfer` and `gitobjects` keep the module edges they have.
- FR21: the library writes no line at WARN or ERROR and names no event code of the factory. It
  reports what happened to an observer it declares, and the adapter writes each line with the
  code, the level and the facts the line has today.
- FR22: a question git did not answer, and a clone on another ref backend, leave the library
  as the failure a function of the adapter builds. The exception that reaches the application
  is the one of today. Between its own classes the library carries such a failure as a value.
- FR23: the imports of the factory in the two library layers, and the references from a lower
  layer to a higher one, are two committed lists. The build compares each with the code for
  equality. The lengths each list had are a committed record, one line for every lowering.
  The build fails when a recorded length is higher than the one before it or when the last
  one is not the length of the list. Both lists are empty at the end of the change.
- FR24: the writers and the delivery that `refuse-task-with-gone-branch` adds are part of
  the model. The removal of a left register is a transition of the state table. The removal
  of the tracking ref of a gone branch is written by the same writer. The replacement of a
  register that origin kept is a step of the first-push protocol of the delivery service, and
  one file sends the push form that carries a lease.
- FR25: no fetch writes the register of a clone. A touchpoint fetch lands origin's register
  in its tracking copy, and the register of a clone without a head is then set by one ref
  transaction that verifies that the clone holds no head. The requirement holds only if task
  1.6 confirms the roll-back.
- FR26: every architecture spec that walks the sources of the git code takes its directories
  from one owner of the roots. The build fails when a class of the git code lies outside those
  roots, when a spec spells such a directory itself, and when a spec names a file that is
  gone.

### Non-Functional: Performance

- NFR-P1: a move that lands costs the same number of git processes as today, the creation of
  the branch of a new host task included. A delivery costs the same number, with one
  exception: an external check's push that was cut off is followed by one `ls-remote`. The
  first push of a new task costs what it costs after `refuse-task-with-gone-branch`, whose
  NFR-P1 stands: a take with no left register makes no call to origin that it does not make
  today. If FR25 holds, a touchpoint of a clone without a head costs one ref transaction more
  when origin's register differs from the clone's.
- NFR-P2: a repeated move adds no wait of the factory's own. Git's wait for the lock is inside
  each `update-ref` process, as today. The scenario "A repeated move adds no wait of the
  factory's own" holds it, and task 6.4 proves it.
- NFR-P3: an opener of the object store that resolved the git directory by a path now asks git
  once, at its first read: one `rev-parse` at each of five sites. Wiring starts no process.

### Non-Functional: Reliability

- NFR-R1: no durable step is added, removed or moved, so the kill-point matrix does not
  change. Every move stays one ref transaction. The scenario "A closing commit is one object
  write and one ref transaction" holds it, and tasks 6.7 and 6.15 prove it, the second by
  the unchanged kill-point specs.
- NFR-R2: a move is repeated at most twice after its first try. No loop is unbounded.
- NFR-R3: a write whose content was built from an earlier reading never lands on a pair that
  moved since. The requirement "A write through the task worktree stands on one reading" of
  `fix-torn-pair-read` stands.
- NFR-R4: a best-effort delivery never fails the operation it follows.
- NFR-R5: after each task of the change every touched module compiles and the specs the task
  names are green, and each phase ends with its gate. A task that moves a class changes no
  behaviour, and a task that changes behaviour moves no class. A task that removes a member is
  placed after the task that moves its last caller.
- NFR-R6: a failure of the library reaches the application as the exception type it has today,
  on every path. No port method needs a translation that could be forgotten.

### Non-Functional: Observability

- NFR-O1: no operator event code is added or removed. Every WARN keeps its code, its facts and
  its place in the order of the lines. The library holds no event code: it reports to an
  observer, and the adapter writes the lines.
- NFR-O2: a repeated move is one INFO line with the pass number and git's words. A move that
  failed after the last pass names a second writer only when the last pass lost a race.

### Non-Functional: Security

- NFR-S1: a harvest can still name no destination but a quarantine. The value of the
  namespaces refuses a quarantine or register namespace under `refs/heads/`, `refs/tags/` or
  `refs/remotes/`.
- NFR-S2: in the container tier the register is still moved only by the factory, only with a
  closing commit, and only over a judged range. One writer of the ref transaction makes that
  checkable in one file.
- NFR-S3: a ref name and a commit id are checked once, where they are built, by the types of
  `answer-git-questions-once`.

### Non-Functional: Cost

Considered: this change makes no model call and has no cost requirement.

## Operator Experience Criteria

- UX1: the operator sees no new option, file, command or exit code.
- UX2: a round is not failed by a ref store that was busy for a moment. The log holds one INFO
  line that says a move was repeated.
- UX3: an external check whose push was cut off reports "could not be verified" only when
  origin did not answer the question that followed.
- UX4: every line a push, a reconcile or a git command writes today is written after the
  change with the same event code, level and facts.
- UX5: the report of a refused base and its remedy read word for word as today.

## Success Metrics

- M1: the literal `"update-ref"` is spelled in one production file. It is spelled in two today
  (`RefTransaction`, `CommitBuilder`). No production file runs `git branch`. One does today.
- M2: the bound of the passes is declared in one production file. It is declared in four today.
- M3: the question about origin is asked by one file of the delivery. Nine push classes ask it
  today.
- M4: one type answers a delivery inside the git code. Five answer today (`Delivery`,
  `ParkDeliveryVerdict`, `AttemptDelivery.Outcome`, `FirstPush.Attempt`, the nullable text of
  `PushOutcome`).
- M5: no file of `gitrun` or `gitpair` imports `TipRelation`. Five classes of those layers do
  today. `DivergenceOutcome` exists in no file.
- M6: the modules `gitrun` and `gitpair` declare no project but `gitobjects`, `gittransfer`,
  `subprocess`, `untrustedtext` and, for `gitpair`, `gitrun`. A seeded import of `domain` in
  either does not compile.
- M7: `gittransfer`, `gitrun` and `gitpair` hold no literal `gnomish-factory` and no literal
  `gnomish-quarantine`.
- M8: each of the consequences of task group 1 has a spec on a real repository or on the
  scripted git stand-in that shows it before the fix and passes after it. A consequence the
  measurement refutes is recorded as refuted, with the measurement, and its fix is dropped.
- M9: the list of factory imports of the two library layers has 75 lines in the working copy
  of 2026-12-24 under the assignment of design D9. Task 2.7 records its length on the code as
  the siblings left it. The list is empty at the end of phase 10 and stays empty. The list of
  upward references is empty at the end of phase 11. Task 14.2 reads both records of lengths.
- M10: the package `adapter.git` holds no class of the layers `git` and `pair`. It holds 186
  types of all three today.
- M11: no type of `application` or `domain` but `DivergenceOutcome` and the return type of
  `TaskWorktreeGit.reconcile` changes its name or its members.
- M12: the root `./gradlew check` is green.
- M13: no architecture spec but the listed specs of the record layer spells a source directory
  of the git code. Today 42 do. A seeded class in each library module is read by every spec
  that walks the git code.
- M14: `pitestVerifyAllKilled` is green for `:gitrun` and for `:gitpair`, each run with the
  tests of its own module alone.

## Open Questions

- Q1: does git land a tag when a fetch names a short source that is both a tag and a branch on
  origin? It is answered by task 1.1 on macOS and Linux. If git lands the branch, FR10 and its
  tasks are dropped through `/opsx:update`.
- Q2: is `cloneDir.resolve(".git")` reached with the path of a worktree? It is answered by
  task 1.5. If it is not, FR16 keeps its one owner and loses its red spec.
- Q3: can the touchpoint fetch that lands origin's register in place roll back a register
  under a head? The locator checks that the clone holds no head
  (`adapters/git/.../TaskBranchLocator.java:111`) and then fetches with a forced refspec onto
  the register itself (`:119`). The two are separate commands, and no lock spans them. The
  locator runs without a claim from `status`, from `usage` and from the claimless cleanup. It
  is answered by task 1.6. If the spec is red, FR25 holds and tasks 8.5 and 8.6 fix it. If the
  measurement refutes it, FR25, its requirement, design D22 and the two tasks are dropped
  through `/opsx:update`.
- Q4, for the owner: the named exception to "never force" of `refuse-task-with-gone-branch`
  (its Q1) is not decided yet. This change gives the push form one sender and changes nothing
  of the rule. If the owner refuses the exception, the replacing step of design D7 is removed.
