# Design: model-branch-register-pair

## Context

See `proposal.md`, "Why", for the fault. This change is sequenced after `fix-torn-pair-read`,
`answer-git-questions-once`, `refuse-task-with-gone-branch`, `own-sandbox-box`,
`answer-tracker-calls-once`, `unify-run-ending`, `single-entry-task-run` and
`drive-task-run-over-medium`, which is written. It builds on what the first two leave:

- One reading of the pair: `FactoryRegisterRead` (`idsAt`, `at`, `observed`) with `ShownPair`
  and `PairRelation`, and the value `RegisterReading` (design D1, D7, D8 of
  `fix-torn-pair-read`).
- Origin's pair as the fetch's own report: `TouchpointFetch` and `OriginObservation` (its D2).
- A push that sends ids: `ClosingPush` over `GitPush.closing` (its D3).
- One answer type for a question to git, `GitAnswer`, the owners of the questions
  (`CommitGraph`, `CommitPresence`, `OriginRemote.url`), the name types `ObjectId`, `RefName`,
  `BranchName`, `CommitRange`, and a typed answer of a ref transaction, `RefWriteOutcome`
  (`Written`, `LostRace`, `NothingMoved`, `Unknown`), judged by `RefusedWrite` (designs D1 to
  D10 of `answer-git-questions-once`). Its design D2 already makes the refusal of an unanswered
  question a function that the seam is given, built in `adapters/git` by `GitRefusal`.

Paths below use `G` for `adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git`,
`P` for the package `com.github.oinsio.gnomish.gitpair`,
`R` for the package `com.github.oinsio.gnomish.gitrun`,
`O` for `gitobjects/src/main/java/com/github/oinsio/gnomish/gitobjects`,
`X` for `gittransfer/src/main/java/com/github/oinsio/gnomish/gittransfer`,
`A` for `application/src/main/java/com/github/oinsio/gnomish/app` and
`BT` for `bootstrap/src/test/groovy/com/github/oinsio/gnomish/architecture`.
A class of today is named by its path under `G` also where this change moves it to `P` or `R`.

Line numbers and counts are those of the working copy of 2026-12-23, and the count of imports
is that of 2026-12-24. The siblings change these files before this change starts, so task
group 0 reads them again. The classes that `refuse-task-with-gone-branch` adds are named as
its design names them: `G/LeftRegister.java`, `G/LeftRegisterAtOrigin.java`,
`G/OriginPairListing.java`, `FactoryRegister.removeLeft`, `FactoryRegister.dropGoneTracking`
and `GitPush.overLeftRegister`.

Four facts of the code shape the design.

- The code already has two owners of a pair write, on purpose. Design D23 of
  `harden-verification-integrity` named "the ref transactions in `FactoryRegister`, the
  bare-object commits in `PairCommitWrite`", and `BT/BranchAloneWriteBoundarySpec.groovy` holds
  both. What that design did not see is that the second owner reaches a second text of the
  transaction in another module. The same spec holds a third writer by name: `git branch` in
  `G/TaskBranchCreator.java:77`.
- A host write on a pair that moved fails on purpose (design D7 of `fix-torn-pair-read`). Its
  content was decided on the earlier reading. So "repeat a lost write" cannot mean one thing
  for every writer.
- The package is flat and closed. Of its 186 types, 111 are package-private. A split into
  packages makes public everything that crosses.
- The stable requirement "Enforced acyclic dependency direction" promises that the
  dependency-free leafs, `gittransfer` among them, declare no internal module "now or in any
  later change", and a scenario title cannot be changed through a `MODIFIED` delta.

The owner's constraint applies: the git code is to become a library. Types of git concepts live
inside the git code, and no edge from it to the core is added. On 2026-12-24 the owner decided
that the library is made in this one change and not in a series. The rule "one change is one
initiative of one to four weeks" of `.claude/rules/process-invariants.md` does not bound this
change, by that decision. D20 is what makes the size safe: the order of the tasks follows the
dependencies between the new types, and every task leaves the build green.

## Goals / Non-Goals

**Goals:** one holder for each rule of the pair. A git library in modules of its own, which
import no type of the factory. The factory's adapter as a separate module over it. A build gate
that holds the direction from the first phase to the last.

**Non-Goals:** moving the library into a repository of its own, the merge of the application's
two outcome types of a base, and the application's direct use of `gitobjects`. They are NG1 to
NG3 of the proposal. This design also does not change how a reading is taken, how origin is
observed, or what a push sends.

## Decisions

**D1. The model of the pair is a package of its own, and it is born clean.**

*Context:* driven by FR12, FR13, FR20, G2 and G5.

A new package `com.github.oinsio.gnomish.gitpair` is created inside the module `adapters:git`.
It is named like the modules `gitobjects` and `gittransfer`, and not like the adapter, so that
the module split of D17 moves a directory and changes no import. From its first class it may
import the JDK, `gitobjects`, `gittransfer`, `subprocess`, `untrustedtext` and `gitrun`, and
nothing else. The package `com.github.oinsio.gnomish.gitrun` is created in the same task, with
the same rule without `gitpair`. It holds the new generic types of D18 and D19 as they are
written, and the classes of the generic layer join it in phase 11.

A class that is built over a package-private class of the flat package cannot lie in `P` before
that class is public. So two new classes of the pair layer are born in the flat package, with
the layer `pair` in `layers.txt`, and move in phase 11 with the classes they stand on:
`RunnerPairRefStore` (over `RefWrite`) and `GitOriginLink` (over `OriginRemote`,
`RemoteBranchTip`, `ClosingPush` and `OriginPairListing`). The interfaces they implement lie in
`P` from the start.

| Type in `P` | What it is | Where it comes from |
|---|---|---|
| `PairLayout`, `PairNames`, `PairSite` | The namespaces the factory hands over, the names of one pair, and one pair in one ref store with the observer of its task | New (D8, D19) |
| `PairReading`, `RegisteredCommit` | One reading of the pair, and the commit the register names | Moved from `G/FactoryRegisterRead.java:186` and `G/RegisteredCommit.java` |
| `CommitRelation`, `PairStanding` | How two commits relate, and where the tip stands against the register | New (D5) |
| `RangeVerdict`, `JudgedRange`, `RangeInspection`, `Inspected` | The verdict of a range, the proof that a range was judged, the port that inspects a range, and the proof of an inspection | Moved from `G` and reshaped, the last two new (D6) |
| `ObservedPair` | Origin's tip and register as one fetch reported them | New, built from `OriginObservation.Observed` |
| `PairMove` | One planned change of the pair's refs with the expected value of each | New (D3) |
| `PairRefStore` | The port that writes a ref transaction, on either process seam | New (D3) |
| `FactoryRegister` | The one writer of the pair | New in `P`. It takes the place of `G/FactoryRegister.java`, which is deleted when its last caller moved (D3) |
| `PairRetry` | The one rule of repetition | New (D4) |
| `OriginLink`, `OriginPair`, `Delivery`, `PairDelivery`, `OriginRoute` | The port to origin, origin's listing of the branch and the register, the outcome of a delivery, the delivery service, and the route to an origin that is configured | New (D7). `OriginPair` takes the cases of `OriginPairListing` of `refuse-task-with-gone-branch` |
| `DiscardGrant` | The port that says whether a local line may be given up | New (D10) |
| `BranchSighting`, `HeadAdoption`, `Reconciliation`, `LeftRegisterClearing` | Where a branch was found, what an adoption came to, what a reconcile came to, what the clearing of a left register came to | New (D18) |
| `PairEvents` | The observer of what the process classes of the pair did | New (D19) |

The process classes of the pair join the package in phase 11 (D20): the reading
(`FactoryRegisterRead`, `ShownPair`, `PairRelation`, `PairAnswer`), the fetch (`TouchpointFetch`,
`OriginObservation`), `ReplicaPairReconciler`, `TaskBranchAdoption`, `TaskBranchLocator`,
`UndeliveredFetchClassifier`, `OriginPairListing`, `LeftRegister`, `ClosingPush`,
`PairCommitWrite`, `WorktreeClosingCommit` and `HarvestAdmission`. Each loses its rule to the
model and keeps its git commands. The three classes that hold the factory's rule of a gnome
range (`GnomeRangeInspection`, `AdmissionRule`, `PathPermit`) are no part of the pair layer.
They implement the port `RangeInspection` from the record layer (D6, D9).

*Rationale:* new code costs nothing to place well. A package that never had a factory import
needs no list of exceptions, and its public surface is the surface of the module.

*Alternatives rejected:* (0) No package: write the model into the flat package and let the gate
of D9 list its classes. The model would then be born beside 111 package-private types it can
reach. (1) A Gradle module `:gitpair` from the first task. The compiler would enforce the rule
at once, and this is the strongest alternative. It is rejected because the model's two ports
are implemented over `GitRunner`, which stays in the flat package until phase 11. A module that
cannot name its runner needs the generic layer to be a module first, and that is one of the
last phases, not the first. (2) The package name `adapter.git.pair`: every gate that selects by
`..adapter..` would keep working unchanged, and the module split would rename the package.

**D2. The domain model of the pair.**

*Context:* driven by FR1, FR2 and the rule `domain-driven-design.md`. The pair is a concept of
the git library, so its model lives in `P` and not in `:domain`. The factory's facts reach it as
parameters: the namespaces, the rule of a gnome range, whether a local line may be given up.

Language. New glossary entries are a task of this change: **Pair**, **Pair reading**, **Pair
standing**, **Commit relation**, **Pair move**, **Move outcome**, **Pair layout**, **Pair
names**, **Delivery**, **Discard grant** and **Layer** (of the git code). **Judged range**,
**Origin observation**, **Registered commit**, **Delivery fence** and **Factory register**
exist and get their new type names.

Events, in the past tense: the pair was born, the head was created at a base, the head was
created from an observed pair, the pair was closed by a closing commit, a gnome range was
admitted, the pair was moved to origin's line, the register was brought forward to origin's,
a left register was removed, the fetched copy of the register was dropped, the tracking ref of
a gone branch was dropped, the pair was delivered to origin.

Invariants, each a requirement of the delta or of the stable spec:

- Both refs of the pair change in one ref transaction that names the expected value of each.
- The register moves only to a descendant of the commit it named. The two exceptions are the
  discard of a diverged local line under a grant and the removal of a left register, as the
  requirement "The register moves forward under its own expected value" names them after
  `refuse-task-with-gone-branch`.
- The register never moves over a range that nobody judged. Host mode judges none and says so
  by name.
- The branch moves without its register in three transitions only: an admitted gnome range, the
  creation of a head at a base, and the creation of a head from an observed pair.

The tactical model:

| Pattern | In this change |
|---|---|
| Aggregate | The pair: the head of the task branch and the factory register in one ref store. Its state lives in git. It is loaded as a `PairReading` and changed only by a `PairMove`. |
| Value object | `PairNames`, `PairLayout`, `PairSite`, `PairReading`, `PairStanding`, `CommitRelation`, `RegisteredCommit`, `ObservedPair`, `OriginPair`, `RangeVerdict`, `JudgedRange`, `PairMove`, `Delivery`, `BranchSighting`, `HeadAdoption`, `Reconciliation`, `LeftRegisterClearing`, and `RefWriteOutcome` of `gitobjects`. |
| Domain service | `PairRetry` (repeat a refused move), `PairDelivery` (deliver the pair to origin). |
| Port | `PairRefStore`, `OriginLink`, `RangeInspection`, `DiscardGrant`, `PairEvents`. |
| Repository | `FactoryRegisterRead` loads the pair. `FactoryRegister` stores a move through `PairRefStore`. |
| Domain event | The events above. Each is the name of a factory method of `PairMove` or of an outcome of `PairDelivery`. |
| Entity | None. The pair has no identity beyond its names. |

The state table of the pair in one clone. It was derived writer by writer from the code. The
state is the standing of the last reading. "Absent" means that the clone holds no head of the
branch. The last column of the second table names the writer of today.

| From | Event | Condition | Action | To |
|---|---|---|---|---|
| Absent, no register | Born | The head and the register are both absent | Create both at the first closing commit | At the register |
| Absent, a register is left | Born | None | Forbidden. The transaction refuses, and the move answers a lost race on the register. The removal below runs before a birth | Unchanged |
| Absent, a register is left | Left register removed | Origin answered in the same step that it carries no branch of the task (`OriginPair.NoBranch`), and the clone holds no head. The rule is design D3 of `refuse-task-with-gone-branch` | Verify that the head is absent, delete the register under the value read | Absent, no register |
| Absent, no register | Head created at a base | The clone holds the base commit | Create the head at the base and verify that the register is absent | No register |
| Absent, a register is left | Head created at a base | None | Forbidden. The verification refuses, and the creation answers the refusal of today. The removal above runs before a creation, so this row is reached only when a register appeared in between | Unchanged |
| Absent | Head created from an observed pair | Origin's pair was observed, and the clone's register is the one the location carries, or absent with it | Create the head at the observed tip, verify the register | The standing of the observed pair |
| No register | Closed | The judgement is "host undefended" | Move the head, create the register | At the register |
| No register | Closed | Any other judgement | Forbidden | Unchanged |
| At the register | Closed | The judgement is "nothing above" and the commit stands on the tip; or it is "inspected" and the commit lies above the tip, over the inspected range from the register to the commit; or it is "host undefended" | Move both to the commit | At the register |
| Above the register | Closed | The judgement is "inspected", for a commit on the tip or above it; or it is "host undefended"; or it is "refused" and the commit is the `Aborted` outcome | Move both to the commit | At the register |
| Diverged | Closed | None | Forbidden | Unchanged |
| At or above the register | Gnome range admitted | The range from the register to the commit was inspected, the commit descends from the tip and is not on the branch yet | Move the head, verify the register unmoved | Above the register |
| No register, or diverged | Gnome range admitted | None | Forbidden | Unchanged |
| Any standing with a head | Moved to origin's line | The tip is an ancestor of origin's tip; or it is a descendant and the grant says a foreign range leaves the clone; or the lines diverged and the grant is held | Move the head to origin's tip. The register goes forward to origin's when origin's descends from the clone's or the clone holds none. On a diverged line it goes to origin's whatever their relation, or is deleted when origin has none and the clone's is not on origin's line. Else it stays | The standing of the register that results against origin's tip |
| Diverged from origin, no grant | Moved to origin's line | None | Forbidden. The reconcile answers "diverged without a grant" | Unchanged |
| At or above the register, or no register | Register brought forward | The tip is origin's tip or a descendant of it, origin's register differs from the clone's, the clone's is absent or an ancestor of origin's, and origin's register is the tip or an ancestor of it | Verify the head, move the register to origin's | At or above the register |
| Any | Register brought forward | The clone's register is not an ancestor of origin's | Nothing is written, and one warning names both | Unchanged |

The writers of today, each with its row:

| Row | Judgement or condition | Writer today |
|---|---|---|
| Born | None | `G/PairCommitWrite.java:76-78` (`createFirst`), called by `G/TaskLifecycleCommitWriter.java:182-187` for a container task |
| Left register removed | `OriginPair.NoBranch` | `FactoryRegister.removeLeft`, called by `G/LeftRegister.java` (`clear`) as the first step of both creations (`refuse-task-with-gone-branch`, design D3) |
| Head created at a base | None | `G/TaskBranchCreator.java:77`, `git branch`, called by `G/GitTaskRepository.java:122` for a host task |
| Head created from an observed pair | None | `G/FactoryRegister.java:212-221` (`createHead`), called by `G/TaskBranchAdoption.java:91` |
| Closed, "host undefended" | `JudgedRange.hostUndefended` | `G/WorktreeClosingCommit.java:132` for `G/GitAttemptPersistence.java:132`, `G/WorktreeSnapshot.java:81`, `G/WorktreeSalvage.java:108` and `G/GitTaskRepository.java:343`; `G/PairCommitWrite.java:57-59` for `G/GitTaskRepository.java:209` |
| Closed, "nothing above" | `JudgedRange.over` on a tip at its register, and `JudgedRange.nothingAbove` | `G/PairCommitWrite.java:57-59` for the lifecycle commits and the salvage; `G/RegisteredCommitWrite.java:50-58`, whose reading is the one a round recorded (`RegisterReading.recorded`) and stands at its register by construction |
| Closed, "inspected", commit on the tip | `JudgedRange.over(inspection, reading)` | `G/LifecycleRange.java:90`, `G/SalvageImport.java:135` |
| Closed, "inspected", commit above the tip | `JudgedRange.over(inspection, reading, top, rule)` with a closing rule | `G/HarvestAdmission.java:113-116`, `:148-149`: the closing harvest of a round in a box, from a tip at or above its register |
| Closed, "refused" | `JudgedRange.refused` | `G/LifecycleRange.java:93`, written by `G/PairCommitWrite.java:66-68` (`landAbort`). It arises only above the register: a tip at its register has no range to violate |
| Gnome range admitted | A rule that is not closing | `G/HarvestAdmission.java:150` (`advance`) |
| Moved to origin's line | The arms of design D24 of `harden-verification-integrity` | `G/FactoryRegister.java:132-148` (`adopt`) with `G/OriginRegisterArms.java:69-98`, called by `G/ReplicaPairReconciler.java:258` |
| Register brought forward | `OriginRegisterArms.forward` | `G/FactoryRegister.java:183-198` (`follow`), called by `G/ReplicaPairReconciler.java:217` |

Two refs beside the pair are deleted by the same writer, each as a move of one name of
`PairNames`, and neither is a row. The fetched copy of the register is deleted by
`G/FactoryRegister.java:159-166`, called by `G/TouchpointFetch.java:118`. The tracking ref of
a branch that origin no longer carries is deleted by `FactoryRegister.dropGoneTracking`,
called by `G/UndeliveredFetchClassifier.java` (`heldCopy`) on the answer `OriginPair.NoBranch`
(`refuse-task-with-gone-branch`, design D8). Both deletions name the value that was read.

Writes that this model does not hold, each a named exemption with its reason:

| Exemption | Where | Reason |
|---|---|---|
| A gnome's own commits in a host worktree | The gnome's `git commit` | The gnome is not the factory. The requirement speaks of the factory's writes. The next close judges the range as "host undefended" |
| The register landed in place by the touchpoint fetch | `G/TaskBranchLocator.java:119` with `G/FactoryRegisterRefs.java:49-52` | A fetch is git's own write and cannot be a transaction of the factory. It is meant to run only when the clone holds no head. The check (`:111`) and the fetch (`:119`) are two commands with no lock over both, so task 1.6 measures whether a head can appear in between (Q3 of the proposal). If it can, this exemption is removed by D22, and the write becomes a transition |
| The refs beside the pair that a transfer writes | The tracking ref and the fetched copy (`G/TouchpointFetch.java:92-97`), the quarantine (`G/ContainerHarvestFetch.java:62`) | They are no ref of the pair. `PairNames` names them, and the transfer owner builds their refspecs |
| The repository inside a box | `G/InBoxGitCommand.java` and the gnome in the box | It holds no register. Its commits reach the clone only through the quarantine and the rows "Closed" and "Gnome range admitted" |
| Origin's pair | Every push, the push over a left register included | A push writes origin and not the clone. It is the delivery of D7 |

One write stops being an exemption. `G/WorktreeResync.java:45` runs `git reset --hard <origin's
tip>` after the transaction that moved the head, so git writes the head a second time through
`HEAD`. After this change it runs `git reset --hard` with no commit: the tree is brought to the
head the transaction set, and no ref gets a value from this command.

Three checks. Every state but "Absent" is entered by a row: "No register" by the creation of a
head at a base and by a deletion on a diverged line, "Diverged" by a head created from an
observed pair that is diverged at origin. Every state is left by a row: "Diverged" and "No
register" are left by "Moved to origin's line" and, for "No register", by the host's first
closing commit. "Absent, a register is left" is entered by a branch that was removed while
its register stayed, which no row of the factory does, and it is left by "Left register
removed". Every pair of state and event with no row is impossible, because a `PairMove`
has no public constructor and one factory method per event, and each factory method refuses a
standing the table does not list.

Two states of a branch that exists nowhere were named and not repaired by the first draft of
this model: a register left in the clone, and a register left on origin.
`refuse-task-with-gone-branch` repairs both and lands before this change. Its repairs are
part of this model. The removal in the clone is the row "Left register removed", with the
factory method `PairMove.leftRegisterRemoved` (D3), applied through `PairRetry.fixed` (D4). The
replacement on origin writes origin and not the clone, so it is no row. It is a step of the
first-push protocol of the delivery (D7). "Head created at a base" verifies that no register
is left: the clearing runs before both creations and returns only with no register or with a
head, so the verification costs no process and closes the window between the two steps.
Task 0.3 reads what that change built and corrects these rows if its code differs from its
design.

*Alternative rejected:* (0) No state table: keep the checks where they are
(`FactoryRegister.advance`, `JudgedRange.expectedRegisterOfAbort`, `OriginRegisterArms`). The
rules are right today. They are found by reading five classes.

**D3. One writer of the ref transaction, on both process seams.**

*Context:* driven by FR1, FR2, FR3, NFR-S2 and M1. This is the sync-surface decision for the
undeclared twin `G/RefTransaction.java:151-168` and `O/CommitBuilder.java:132-158`.

Signatures today, to be checked by the task that changes them:

- `FactoryRegister`: `close(Path repo, String taskId, String commit, RegisterReading reading,
  JudgedRange judged)`, `advance(Path, String, String, RegisterReading)`, `adopt(Path, String,
  RegisterReading, OriginObservation.Observed, DivergenceOutcome)`, `dropFetchedCopy(Path,
  String)`, `follow(Path, String, String localRef, String localTip, @Nullable String
  localRegister, String originRegister)`, `createHead(Path, String,
  BranchLocation.OriginRead.Observed)`. Each returns `GitCommandResult` in the working copy and
  `RefWriteOutcome` after `answer-git-questions-once`.
- `PairCommitWrite`: `land(String taskId, Draft, RegisterReading, JudgedRange)`, `landAbort`
  (same parameters), `createFirst(String taskId, ObjectId base, Draft)`.
- `TaskBranchCreator`: `createBranch(Path cloneDir, String taskId, ObjectId lawCommit)`,
  returning `BranchCreationResult` (`Created`, `AlreadyExists`, `BaseCommitMissing`).
- `GitObjects.commit(CommitRequest)`, and `CommitRequest(String ref, Optional<ObjectId>
  expectedTip, ObjectId parent, List<TreeEdit> edits, CommitMetadata metadata, Alongside
  alongside, Optional<ObjectId> tree)`.
- From `refuse-task-with-gone-branch`: `FactoryRegister.removeLeft(repo, taskId, held,
  noBranch)` and `FactoryRegister.dropGoneTracking(repo, taskId, held, noBranch)`, each with
  the parameter type `OriginPairListing.NoBranch` as the proof of origin's answer.

The decision:

- `RefTransaction` moves to `gitobjects` as a public value with its `script()`. It takes
  `RefName` and `ObjectId`. It is the one renderer of the transaction.
- `GitObjects` gains `RefWriteOutcome write(RefTransaction)`. It runs `update-ref --stdin` over
  its own seam and judges a refusal through `RefusedWrite`, as `G/RefWrite.java` does on the
  `GitRunner` seam.
- `P/PairRefStore.java` is one interface with one method, `RefWriteOutcome
  write(RefTransaction)`. It has two implementations in the pair layer: `RunnerPairRefStore`
  over `RefWrite`, and `ObjectsPairRefStore` over `GitObjects.write`.
- `P/PairMove.java` is the planned change of the refs of one pair. It has a private constructor
  and one factory method per event of the state table: `born`, `headCreatedAt`, `headCreated`,
  `closed`, `closedByAbort`, `advanced`, `movedToOrigin`, `registerBroughtForward`,
  `leftRegisterRemoved`, `fetchedCopyDropped` and `goneTrackingDropped`. Each takes the
  `PairNames`, the `PairReading` it stands on and what the event brings, and each refuses a
  standing the table does not list with `PairTransitionRefusedException`, a type of `P` that
  carries the pair as it was read. `leftRegisterRemoved` and `goneTrackingDropped` take an
  `OriginPair.NoBranch`, so the proof of origin's answer stays a parameter type, as
  `refuse-task-with-gone-branch` enforces it. The arms of
  `G/OriginRegisterArms.java:69-113` become the body of `movedToOrigin` and
  `registerBroughtForward`. The questions about ancestry they ask go to `CommitGraph`.
- `P/FactoryRegister.java` keeps its name, because the glossary names it the owner of the
  register in the clone. It has one method, `RefWriteOutcome apply(PairMove)`, over a
  `PairRefStore`. It renders the move into a `RefTransaction`. The method is package-private:
  only `PairRetry` calls it (D4).
- The way from the old writer to the new one. The class of today, `G/FactoryRegister.java`,
  stays as it is while it has a caller. Each writer of the table of D4 is moved by a task of
  its own from a method of the old class onto a `PairMove` applied through `PairRetry`. The
  task that moves the last caller is followed by the task that deletes the old class. Between
  those tasks two files build a ref transaction over a task branch, and the list of
  `BT/FactoryRegisterOwnerSpec.groovy` holds both, each line with the task that removes it. No
  wrapper is written, and no task leaves a caller without its method.
- `PairCommitWrite` builds the commit object and answers the `PairMove` that lands it. A
  writer of the way `fixed` applies it. A writer of the way `rebuilt` answers it from its
  pass. `GitObjects` gains `ObjectId writeCommit(CommitRequest)`, which moves no ref. The
  forms of today (`land`, `landAbort`, `createFirst` over `GitObjects.commit`) stay until
  their last caller moved, and one task then deletes them with `GitObjects.commit`, the
  fields `ref`, `expectedTip` and `alongside` of `CommitRequest` and the ref methods of
  `CommitBuilder`. The order "the commit object, then one ref transaction" does not change,
  so no durable step is added or moved (NFR-R1).
- `TaskBranchCreator` stops running `git branch`. It asks `CommitPresence` for the base, applies
  `PairMove.headCreatedAt` through `PairRetry.fixed`, which creates the head and verifies that
  the register is absent, and maps the outcome: `Written` is
  `Created`, a lost race on the head is `AlreadyExists`, and "nothing moved" after the last try
  or "unknown" is the `GitTaskRepositoryException` it throws today. The question
  `RefLookup.present` after a refused creation goes away, because the outcome names the ref
  that stood in the way. `BranchCreationResult` keeps its three members. The class holds no git
  command afterwards and speaks the words of the task repository port, so its layer is the
  record layer (D9). The cost stays one git process for the creation.

The companion line of a host closing commit. It applies only if the measurement of
`drive-task-run-over-medium` (its task 1.11) shows the loss reachable (its design D13). A host
closing commit lands through a move that carries one companion line outside the pair,
`refs/worktree/gnomish/stand` set to the commit that lands, with no expected value.
`FactoryRegister.apply` writes it in the same `update-ref --stdin` transaction and runs that
transaction in the task worktree, because the ref resolves nowhere else. The pair stays two
refs: the stand is not shared, is never pushed, and no reader of the pair reads it. A move
made on bare objects carries no such line.

Deleted, with callers, duties and carriers:

| Deleted | Callers today | Duty | Carrier |
|---|---|---|---|
| `CommitBuilder.advanceRef`, `transaction`, `line` (`O/CommitBuilder.java:132-158`) | `CommitBuilder` itself, reached from `G/PairCommitWrite.java:77`, `:82` | Move the ref and its companion under their expected values | `FactoryRegister.apply` through the store over `GitObjects.write` |
| The same | The same | Tell a refusal to the caller, as `StaleTipException` and, after `answer-git-questions-once`, `RefusedWriteException` | The value `RefWriteOutcome`. The catches at `G/SalvageCommit.java:77`, `G/GitOperatorAdmission.java:154` and `G/TaskLifecycleCommitWriter.java:216` become a `switch` over it |
| `CommitBuilder.checkPrecondition` | `CommitBuilder` | Refuse before any object is built when the ref is not where the request expects it | Deleted with a reason: the transaction compares the values, and the cost is one unreferenced commit object on a pair that moved, which the host path already leaves |
| `CommitRequest.Alongside` and the fields `ref`, `expectedTip` | `G/PairCommitWrite.java:85-95`, `O/CommitRequest.java` (its wither), `test-fixtures/…/gitobjects/FixtureCommits.groovy` | Name the two refs and their expected values | `PairMove`. The fixture, which builds history on refs that are no task branch, calls `writeCommit` and then `GitObjects.write` with a transaction of its own |
| `StaleTipException`, `RefusedWriteException` | Thrown by `CommitBuilder` alone | Carry the refusal | Deleted once the task greps no other thrower |
| The six methods of `G/FactoryRegister.java` (`close`, `advance`, `adopt`, `dropFetchedCopy`, `follow`, `createHead`) and the two of `refuse-task-with-gone-branch` (`removeLeft`, `dropGoneTracking`) | The writers of the table of D4 | Build one ref transaction each from a task id and loose values | The factory methods of `PairMove`. The class is deleted by the task that follows the move of its last caller |
| `G/OriginRegisterArms.java` | `G/FactoryRegister.java:140`, `G/ReplicaPairReconciler.java:211` | Decide where the register goes when the head moves to origin's line. Log `ORIGIN_REGISTER_BELOW_CLONE` | The decision is the body of two factory methods of `PairMove`. The warning is reported through `PairEvents` from a fact the move carries, and the adapter writes it (D19) |
| The command `git branch` in `G/TaskBranchCreator.java:77` and the row of `BT/BranchAloneWriteBoundarySpec.groovy:93-97` that holds it | `G/GitTaskRepository.java:122` | Create the head of a new host task, and tell "already exists" from a refusal | `PairMove.headCreatedAt` through `PairRetry.fixed`. The gate's row becomes "no production file spells `git branch`" |

*Rationale:* the rule "one class owns every ref transaction over a task branch" is already the
stable requirement "The register moves forward under its own expected value". It holds for one
seam. The model makes it hold for both, with the transitions as the only doors.

*Alternatives rejected:* (0) No mechanism: declare `RefTransaction` and `CommitBuilder` a pair
with markers and a registry row. The two share a classpath after the move of `RefTransaction`
into `gitobjects`, so `manual-sync-pairs.md` asks for the shared abstraction. (1) Let
`CommitBuilder` render its script through the moved `RefTransaction` and keep moving refs
itself. One text, two writers: the transitions would still be decided in two places, and the
`verify` lines of an adoption could not be asked of the object seam. This is the strongest
alternative, because it changes five lines. It is rejected because G1 asks for one holder of
the rule, not one spelling. (2) Route every pair write through the `GitRunner` seam and delete
the object seam's write. `TaskLifecycleCommitWriter` and `RegisteredCommitWrite` are built over
a `GitObjects` alone, and the container path has no worktree to run in. (3) Keep `git branch`
as a named exemption of the model. It costs nothing now. It leaves the head of every host task
born outside the one writer, which is what G1 excludes.

**D4. One rule of repetition, with one bound.**

*Context:* driven by FR4, NFR-R2, NFR-R3, NFR-O2 and M2. It takes up "one retry loop" of NG1
of `answer-git-questions-once`, whose design D9 gave the loops one reading of a refusal and
left them where they are. It modifies the requirement that change adds, "A refused write is
repeated within the existing passes", whose last sentence says that a writer without a loop
"SHALL NOT gain a retry".

`P/PairRetry.java` holds `TRIES = 3` and two ways to write. A writer gets a `PairRetry` and
never a `FactoryRegister`, so no move is applied outside the rule.

- `RefWriteOutcome fixed(PairMove move)`, for a writer whose content was decided on its
  reading. It applies the move. `NothingMoved` is tried again with the same move, up to the
  bound. `Written`, `LostRace` and `Unknown` end it at once. The caller fails on `LostRace` as
  it fails today.
- `Result<T> rebuilt(Supplier<Pass<T>> pass)`, for a writer whose content is a function of the
  reading alone. A pass reads the pair, and answers either a result that needs no move or a
  move with the result to give when it lands. `LostRace` and `NothingMoved` both start the next
  pass, up to the bound. `Unknown` ends it at once. When the bound is spent the result carries
  the last outcome, and its sentence names a second writer only when that outcome is
  `LostRace`.

Git's own wait for the lock is inside each `update-ref` process. The rule adds no wait of the
factory's (NFR-P2): `PairRetry` is built with no clock and no sleeper, and its spec holds
that. A repeated move is reported through `PairEvents` (D19).

| Writer | Loop today | Way | Why |
|---|---|---|---|
| `G/ReplicaPairReconciler.java:73`, `:148-178` | `MAX_PASSES = 3`, counted from 0, `IllegalStateException` | `rebuilt` | The move follows from the two readings |
| `G/TaskBranchAdoption.java:51`, `:84-116`, `:138-159` | `MAX_PASSES = 3`, counted from 1, an unbounded `for`, `IllegalStateException` | `rebuilt` | A pass locates the branch again |
| `G/SalvageImport.java:43`, `:84-127` with `G/SalvageCommit.java:77` | `PASSES = 3`, `GitSalvageFailedException` | `rebuilt` | The merge is made again over the new tip |
| `G/GitOperatorAdmission.java:48`, `:69-103`, `:151-158` | `PASSES = 3`, `GitTaskRepositoryException` | `rebuilt` | The range is judged again |
| `G/TaskLifecycleCommitWriter.java:212-220` | None | `fixed` | The run decided the write on the earlier reading |
| `G/WorktreeClosingCommit.java:131-139` | None | `fixed` | The index was staged for the earlier reading |
| `G/HarvestAdmission.java:146-155` | None | `fixed` | The range was judged for the earlier reading |
| `G/RegisteredCommitWrite.java:50-58` | None | `fixed` | A pending commit stands on a recorded commit |
| `G/TouchpointFetch.java:119` (the drop of a fetched copy) | None | `fixed` | The copy was read once |
| `G/TaskBranchCreator.java:77` | None | `fixed` | The base was decided by the caller |
| `G/LeftRegister.java` (`clear`, the removal of a left register, from `refuse-task-with-gone-branch`) | None | `fixed` | The register was read once, and origin was asked once |
| `G/UndeliveredFetchClassifier.java` (`heldCopy`, the drop of the tracking ref of a gone branch, from the same change) | None | `fixed` | The tracking ref was read once |

Each caller keeps its own failure type, since it is the type of its port. The sentence about
the last outcome comes from `PairRetry`.

Which rule the library keeps. `answer-git-questions-once` decided, for itself, to add no retry:
its design D9 keeps the four loops and says of the other writers that each "still does not"
retry. That was a bound on the scope of that change and not a finding about the writers. Read
from the code, the answer "refused with nothing moved" means that every ref the transaction
named still holds the value the transaction expected (`RefusedWrite`, design D9 of that
change). The same transaction with the same content is therefore safe to send again by every
writer: it is conditional on the same expected values, so a second try can land only on the
pair the first try saw. That holds for each of the eight writers of the way `fixed`:

- A lifecycle commit, a host round commit and an admitted harvest name the expected tip and
  register, and their content was built for exactly those.
- A pending commit on a recorded commit names both refs at the recorded commit.
- The creation of a head names "must not exist".
- The three deletions (the fetched copy, the tracking ref of a gone branch, a left register)
  name the value that was read, and the last also verifies that the head is absent.

So the library keeps the rule of this decision, and the requirement of the sibling is modified
to it. Its two scenario titles stay, since a title cannot be changed through a `MODIFIED`
delta. The capability `git/git-answers` has no stable spec until that sibling is archived, and
OpenSpec refuses a `MODIFIED` delta for a capability that does not exist, so the preview of the
merge would fail today. Task 0.5 writes this text into `specs/git/git-answers/spec.md` once the
sibling is archived, and runs both validations. The preamble is an HTML comment, because
`openspec validate --strict` reports free text in a delta as a warning:

```markdown
# Spec Delta: git/git-answers

<!-- Layered on "A refused write is repeated within the existing passes" as added by answer-git-questions-once (sequenced before this change). -->

## MODIFIED Requirements

### Requirement: A refused write is repeated within the existing passes
A writer of the pair SHALL repeat a write that git refused while no ref moved, and SHALL make at most three tries of one write. A writer that builds its content again from a new reading SHALL repeat a lost race within the same three tries, and no other writer SHALL repeat a lost race. When the tries are spent, a writer SHALL name a second writer only if the last try lost a race, and otherwise it SHALL fail with git's words.
**Implements**: FR9, NFR-R1, UX2 of answer-git-questions-once; FR4, NFR-R2 of model-branch-register-pair
**Notes**: The reftable backend takes one lock for the whole ref store, and git waits on it for a bounded time inside each transaction. A refusal with nothing moved is what a lock held longer than that wait gives, so it is repeated and not failed at once (design D9).
**Notes**: Before model-branch-register-pair only the four writers with a loop repeated a refused write. A refusal with nothing moved leaves every expected value in place, so the same transaction is safe to send again by every writer (design D4 of model-branch-register-pair).

#### Scenario: A lock held for a moment does not fail the write
- **WHEN** a ref transaction is refused once while another writer holds the lock of the ref store, no ref moved, and the lock is released before the next pass
- **THEN** the next pass writes, and the operation succeeds

#### Scenario: A refused write adds no pass
- **WHEN** a ref transaction is refused in every pass, for either reason
- **THEN** the writer makes at most three tries of that write, and no more
```

The delta keeps both scenarios of the requirement and both ids of its `**Implements**` line.
If task 1.4 shows that git's own wait absorbs a held lock for the three writers it measures,
the way `fixed` repeats nothing, and this delta is not written (task 1.4 says what is dropped).

*Rationale:* a refusal with nothing moved may pass on the next try while nothing else changed,
so every writer may repeat it. A lost race means that the content is stale for a writer whose
content was decided earlier, so only a writer that builds again may repeat it. The four loops
already follow the second half. Nothing follows the first half for the eight writers below
them.

*Alternatives rejected:* (0) No mechanism: leave the four loops and add a private repeat of
`NothingMoved` to the eight writers. Twelve places would then hold a bound. (1) Repeat a lost
race everywhere by building the content again. A lifecycle write's content is the task run
after an event the engine applied to the earlier state. Building it again means asking the
engine again, which is a second run of a decision. The requirement of `fix-torn-pair-read`
forbids it. This is the strongest alternative, because one way would serve every writer. (2)
A wait between the tries. It needs a time seam in a package that has none, and git already
waits inside each try. NG12 of the proposal names what would bring it back. (3) Keep the rule
of `answer-git-questions-once` and bring this decision inside it: the eight writers repeat
nothing, and `PairRetry.fixed` is one try. No requirement would be modified. A host round
would then still fail when another slot's fetch holds the lock of the ref store for longer
than git waits (U1 of the proposal), which is the consequence this decision exists to
remove.

**D5. One vocabulary for how two commits relate, and the standing of the pair derived from
it.**

*Context:* driven by FR5, FR13 and M5. It takes up "one vocabulary for how two commits relate"
of NG1 of `answer-git-questions-once`.

`P/CommitRelation.java` is an enum: `SAME`, `ANCESTOR`, `DESCENDANT`, `DIVERGED`. It reads "the
first commit is … of the second". It has two readers over `CommitGraph`: `between(a, b)`, which
asks at most two questions, and `reaches(a, b)`, which asks the one question "is `a` the same
as `b` or an ancestor of it". An unanswered question leaves both as the thrown refusal of
design D2 of `answer-git-questions-once`, so the enum needs no fifth member.

`P/PairStanding.java` is sealed: `AtRegister`, `AboveRegister`, `Diverged` and
`NoRegister(boolean tipCarriesMarker)`. It is derived by `reaches(register, tip)`, which is the
one question `G/PairRelation.java:45-56` asks today. The marker is a path whose presence in
the tip's tree says that the factory started the branch. Its name comes from the `PairLayout`
(D8). Today `G/PairRelation.java:60` takes it from `EnvelopePaths` of `domain`.

`DivergenceOutcome` is deleted from `application`:

| Use today | After |
|---|---|
| `A/port/git/TaskWorktreeGit.java:64`, the return type of `reconcile`. Its three callers drop the value (`A/TakeResumeBootstrap.java:95`, `A/AdmitCommand.java:78`, `G/ContainerResumeBranch.java:64`) | `reconcile` returns nothing |
| `G/ReplicaRelation.java:37-52`, called at `G/ReplicaPairReconciler.java:156` and `G/OriginReconciliation.java:71` | `CommitRelation.between`. `ReplicaRelation` is deleted |
| `NO_REMOTE_TRACKING_REF` at `G/ReplicaPairReconciler.java:151-153`, where the local branch is missing | The reconcile answers `Reconciliation.NothingToReconcile`, which is no relation |
| `NO_REMOTE_TRACKING_REF` at `G/ReplicaRelation.java:39-41`, where a tip is unknown, read at `G/OriginReconciliation.java:75-78` as "push" | `OriginReconciliation` has an arm of its own for "origin holds no such branch" |
| `G/FactoryRegister.java:137`, `G/OriginRegisterArms.java:73` | A parameter of `PairMove.movedToOrigin`, typed `CommitRelation` |
| `G/HarvestRefusedException.java:59-61`, a constant `DIVERGED` | The accessor is deleted if the task greps no reader, else it answers `CommitRelation.DIVERGED` |

`TipRelation` stays in `domain`. It is the factory's fact about a branch: `BranchTipFacts`
carries it and `BranchShapeClassifier` reads it, and "register" and "tip" are glossary terms
of the factory. The library stops using it. `PairReading.standing()` answers a `PairStanding`,
and one mapper builds the domain's fact: `G/RefTipSource.java:83` (`tipRelation()`), which
already stands between a reading and the classifier. The mapper is an exhaustive `switch` over
a sealed type, so a new standing does not compile until it has a fact.

The five library classes that leave `TipRelation`: `FactoryRegisterRead`, `FactoryRegister`,
`PairRelation`, `JudgedRange` and `HarvestAdmission`. The classes that keep it are the record
layer: `BranchTipSource`, `RefTipSource`, `TipEnvelopeReader`, `BranchTipFactsReader`,
`ForeignRangeRetreat` and `AdmissionTrailer`. The last two take a `PairReading` and map through
`RefTipSource`.

`G/RemoteBranchTip.java` keeps `Carriage`. It answers about origin with a third value for an
origin that did not answer, which is not a relation of two commits the clone holds.

*Alternatives rejected:* (0) No mechanism: both vocabularies stay and each caller maps by hand.
(1) Move `TipRelation` into the library and let `domain` import it. `domain` may reach only
JDK-only leafs (requirement "Enforced acyclic dependency direction", scenario "Domain reaches
only JDK-only leafs"), and the owner's constraint is that the core talks to the library through
ports. (2) Delete `TipRelation` and let the classifier take the standing as an opaque token.
The classifier names the commits in its diagnoses, so it needs the fact with its commits. This
is the strongest alternative, because it would leave one type. It is rejected because the
mapper costs one `switch` and the compiler keeps it complete.

**D6. One verdict of a range, an inspection that is a port, and a standing that takes no
commit is a refused transition.**

*Context:* driven by FR6, FR2 and FR12. It takes up "one verdict type for a judged range" of
NG1 of `answer-git-questions-once`.

`P/RangeVerdict.java` is sealed and generic in what a passed range yields: `Passed<T>(T
proof)`, `Violated<T>(UntrustedText reason)`, `CannotVerify<T>(UntrustedText evidence)`, with
`map`. The three stages answer with it:

| Stage | Today | After |
|---|---|---|
| The inspection of a range (`G/GnomeRangeInspection.java:71-165`) | `RangeVerdict` (`Clean`, `Violated`, `CannotVerify`) | `RangeVerdict<Inspected>` |
| The judgement of a reading (`G/JudgedRange.java:63-99`) | `JudgedRange.Judgement` (`Passed`, `Violated`, `CannotVerify`, `Unlandable`) | `RangeVerdict<JudgedRange>` |
| The admission (`G/HarvestAdmission.java:83-119`) | `AdmittedRange` (`Admitted(tip)`, `Refused`, `Unverified`) | `RangeVerdict<ObjectId>`, the proof being the tip that carries the range |

The signature of the judgement. Today it is `JudgedRange.over(GnomeRangeInspection inspection,
RegisterReading reading, String top, AdmissionRule rule)` (`G/JudgedRange.java:71`), and
`AdmissionRule` imports `AttemptKey`, `RoundToken` and `EnvelopePaths` of `domain`. After this
change:

- `P/RangeInspection.java` is an interface with one method, `RangeVerdict<Inspected>
  inspect(CommitRange range)`: "inspect the range from the register to the top". `Inspected` is
  a record of `P` that carries the range. Only an implementation of the port builds it.
- `JudgedRange.over(RangeInspection inspection, PairReading reading, ObjectId top)` judges the
  range for a commit `top` that is the tip or lies above it. `JudgedRange.over(RangeInspection,
  PairReading)` is the form for a commit on the tip. The judgement stays bound to the reading it
  was made for, as today: the proof holds the reading.
- The rule is bound before the call. `GnomeRangeInspection.under(AdmissionRule rule)` answers a
  `RangeInspection`. `G/LifecycleRange.java:90` and `G/SalvageImport.java:135` bind the gnome
  range rule.
- `HarvestAdmission` belongs to the pair layer and names no rule. `HarvestAdmission.admit`
  takes a finished `RangeInspection` and the fact whether the commit closes the round, in
  place of an `AdmissionRule` (`G/HarvestAdmission.java:83`, `:113`). Its callers in the record
  layer bind the rule and state the fact.
- The three classes that hold the rule stay what they are and belong to the record layer:
  `GnomeRangeInspection`, `AdmissionRule` and `PathPermit`. They know the envelope paths, the
  attempt key, the round token and the factory-owned paths, and their sentences name the
  gnome. The port exists so that the model does not know that rule, so its implementation
  lies on the factory's side. Their four imports of `domain` and their reference to
  `FactoryOwnedPaths` (`G/PathPermit.java:38`) need no resolution.

`Unlandable` is no verdict about a range. It says that the standing takes no commit, which the
state table of D2 says once. `JudgedRange.over` is asked only for a reading at or above its
register. For any other standing it throws `PairTransitionRefusedException`, as the factory
methods of `PairMove` do.

One translation serves the nine places that turn a verdict into a failure. A new
`G/RangeFailures.java`, in the record layer, has one method: it returns the proof of `Passed`,
throws `RoundBoundaryViolationException` for `Violated`, and throws what a function of the
caller builds for `CannotVerify` and for a refused transition. The callers:
`G/GitAttemptPersistence.java:174-182`, `G/InBoxPendingCommit.java:111-117`,
`G/SnapshotJudgement.java:52-58`, `G/LifecycleRange.java:90-102`, `G/SalvageImport.java:97-101`
and `:135-143`, and `G/HostRoundBoundary.java:56-62`. Three places keep a `switch` of their
own, each for a stated reason: `G/MidRoundHarvestListener.java:153-170` logs and never throws,
`G/LifecycleRange.java:76-77` turns a violated range into the refused judgement of an `Aborted`
outcome, and `G/RoundSnapshot.java:80-86` declines a snapshot on any verdict but `Passed`.
`G/GitOperatorAdmission.java:76-81` stops catching the exception that `LifecycleRange` built a
line above and reads the verdict.

`AdmittedRange` is deleted. Its callers are `G/InBoxSnapshot.java:97`,
`G/MidRoundHarvestListener.java:152-167`, `G/SnapshotJudgement.java:53-55`,
`G/InBoxPendingCommit.java:112-114` and `G/HarvestAdmission.java`. Its three duties have
carriers: the tip after the move is the proof of `Passed`, the reason of a refusal is
`Violated`, and "the move was refused by git" stays `CannotVerify` with git's words.

*Alternatives rejected:* (0) No mechanism: three types and two converters stay. (1) Three
types that share an interface. The converters would stay. (2) Keep `Unlandable` as a fourth
value. Every `switch` over a verdict would keep an arm that does what the `CannotVerify` arm
does, which is what the three callers do today (`G/LifecycleRange.java:99-101`,
`G/SalvageImport.java:141-142`, `G/HarvestAdmission.java:116`). (3) Let the caller of `over`
hand in a finished verdict in place of the port. The judgement would then no longer be made
for the reading: a caller could pass the verdict of another range.

**D7. One delivery service with one outcome, and the fence written once.**

*Context:* driven by FR7, FR8, FR9, FR19, FR24, NFR-P1, NFR-R4, NFR-O1, M3 and M4. It builds on
design D8 of `answer-git-questions-once`, which deletes `OriginRemote.isConfigured` and gives
origin three answers, and on designs D1, D4 and D15 of `refuse-task-with-gone-branch`, which
add the listing of origin's pair and the one push form with two leases.

`P/OriginLink.java` is the port to origin for one clone. It has five entries:

- `GitAnswer<String> url()`.
- Whether origin carries a commit on the pair's branch: `CARRIES`, `ABSENT`, `UNKNOWN`.
- `OriginPair pair(PairNames)`, the listing of the branch and the register in one request:
  `Carries(tip, register)`, `NoBranch(register)`, `Unanswered`. It is the answer of
  `OriginPairListing` in the library's own type. `NoBranch` is built by that one file.
- The plain push of the pair as one reading found it, answered as sent, refused with git's
  words, cut off by the deadline, interrupted, or not sent with the reason.
- The push over a left register, with the commit origin listed, answered the same way. It is
  `GitPush.overLeftRegister`, the one push form that may carry a lease.

One class of the pair layer, `GitOriginLink`, implements it over `OriginRemote`,
`RemoteBranchTip`, `OriginPairListing` and `ClosingPush`. `ClosingPush` stays the one plain
sender, and that class becomes its one holder. It is also the one caller of
`GitPush.overLeftRegister`. The rule of that form does not change here: what it may carry is
checked by `NoForcePushGuardSpec` on the text of `X/GitPush.java`, as design D15 of
`refuse-task-with-gone-branch` states. The exception to "the factory never forces a push"
is that change's, and it awaits the owner's confirmation (Q4 of the proposal).

`P/Delivery.java` is the one outcome: `Delivered`, `Behind`, `Unverified` and `NoOrigin`. The
first three carry the step that decided them: origin already carried the commit, the push was
sent, the second push was sent, origin confirmed after a push that did not report success, the
left register was replaced (with the commit origin listed), origin refused once or twice,
origin lists another tip, origin lists no branch and no register, the replacement was refused,
origin was silent after such a push, the push was interrupted, nothing was sent, the clone
holds no branch to deliver, or the question about origin was not answered. `Behind` and
`Unverified` carry git's words. The step is what lets the factory's side write the line it
writes today with the event code it has today.

`P/PairDelivery.java` asks `url()` once for one delivery. `toOrigin()` answers a `Delivery` of
`NoOrigin` or `Unverified`, or an `OriginRoute`, which holds the three protocols. A delivery
of one step calls `push` or `ensureCarried` on the service, which asks and then runs the
protocol. A delivery of several attempts asks once through `toOrigin()` and runs the protocol
once per attempt.

- `push(PairNames)`: one plain push, for a best-effort delivery and for an operator admission.
- `ensureCarried(PairNames, ObjectId commit)`, the delivery fence of the glossary: origin is
  asked whether it carries the commit. If not, the pair is pushed. A refused push is pushed
  once more. A push that was cut off by its deadline is followed by one question to origin. An
  interrupted push ends the fence.
- `pushOrReplace(PairNames)`, one attempt of the first push of a new task, as design D4 of
  `refuse-task-with-gone-branch` leaves it. One plain push. When it reported success,
  nothing more is asked. When it did not, whatever its ending, origin's pair is listed once:
  - `Carries`: the local tip is read now, and not before the push, as
    `G/FirstPush.java:155-158` reads it today. The attempt is delivered when origin's tip is
    the local tip, and behind otherwise.
  - `NoBranch` with a register: one push over the left register with the listed commit. It is
    delivered with the step "replaced" when it lands, and behind with git's words otherwise.
  - `NoBranch` with no register: behind, with the words of the first push.
  - `Unanswered`: unverified.

  The protocol asks nothing before its push and takes no commit as a parameter. So a take
  with no left register at origin makes no call to origin that it does not make today, which
  is NFR-P1 of `refuse-task-with-gone-branch`, and one attempt costs the processes it costs
  after that change.

The fence is today's protocol of `G/ParkDeliveryFence.java:94-180`. The second implementation,
`G/RemoteAttemptDelivery.java:82-119`, gets the one difference it lacks: the question after a
cut-off push.

Consumers. Each maps the one outcome to the answer of its own port, and each mapping is where
"no origin" gets its consequence (FR9):

| Consumer | Today | After |
|---|---|---|
| `G/ParkDeliveryFence.java` | Its own fence; "no origin" is `Delivered` (`:74-76`) | Reads the local tip, calls `ensureCarried`, maps to `ParkDeliveryVerdict` with the notes of `ParkDeliveryNotes`. `NoOrigin` is `Delivered`, stated in the mapping. The five `PARK_FENCE_*` events are chosen by the step. The INFO line between the two pushes is reported through `PairEvents` at the moment it is written today (D19) |
| `G/RemoteAttemptDelivery.java` | Its own fence; "no origin" is `Undeliverable` (`:74-80`) | Calls `ensureCarried` with the attempt commit, maps to `AttemptDelivery.Outcome` |
| `G/FirstPush.java:81`, `:84`, `:99-107`, `:155-173` | Asks once whether origin is configured, then three attempts under `GitInfrastructureRetry`. After `refuse-task-with-gone-branch` an attempt is one push and, when it failed, `LeftRegisterAtOrigin.replace` | Asks once through `toOrigin()`, then each attempt is `pushOrReplace`. `FirstPush.Attempt` is deleted. It writes the DEBUG line of a failed attempt and the INFO line of a replacement from the step, in the order of today. The budget, the suppressor and `FirstPushFailedException` stay |
| `G/OriginReconciliation.java:67-93` | After `refuse-task-with-gone-branch`: when origin does not carry the branch and the catch-up push did not succeed, `LeftRegisterAtOrigin.replace` | Its catch-up push to an origin without the branch is `pushOrReplace`. The steps "pushed" and "replaced" end the reconciliation, and every other step is the one WARN of today |
| `G/LeftRegisterAtOrigin.java` | The decision and the push of the replacement, with two consumers | Deleted. The decision is the body of `pushOrReplace`, and the push is an entry of `OriginLink`. Its sealed answer becomes steps of `Delivery` |
| `G/BestEffortClosingPush.java`, `G/BestEffortPush.java`, `G/LifecyclePush.java`, and the other pushes of `G/OriginReconciliation.java` | Ask origin, push, describe the result through `PushOutcome`, log a WARN with their own event code | Call `push`, and log through one helper of the record layer, `G/DeliveryLog.java`, that takes the event code and the outcome. `PushOutcome` is deleted. Its callers are these four, `G/HarvestAdmission.java:136` and `G/FirstPush.java:101` |
| `G/HarvestAdmission.java:130-144` (`pushAdmitted`) | Asks origin, pushes, logs `BRANCH_PUSH_FAILED` | The method is deleted. Its one caller, `G/MidRoundHarvestListener.java:157`, calls `push` and `DeliveryLog` itself, so the admission holds no event code |
| `G/OriginDelivery.java`, held by `G/GitOperatorAdmission.java:68` | Asks origin, pushes, answers `OperatorAdmission.Delivery` | Deleted. `GitOperatorAdmission` calls `push` and maps the outcome |

After `drive-task-run-over-medium` `OriginReconciliation` and `ParkDeliveryFence` have one
caller at the closing of a run, `RunCloser`, the closer of a run behind the task-git port; the
touchpoint has the type `Touchpoint`; `ContainerRunSupport` became `BoxMedium`, and
`ContainerTipReader` is deleted.

An unanswered question about origin is `Unverified` with git's words. The consumers that must
run (`FirstPush`, `RemoteAttemptDelivery`) throw the refusal they throw after
`answer-git-questions-once`, built from the unanswered answer the outcome carries. The fence
of a park answers `Undelivered`. A best-effort push skips with its one WARN.

Who may call `pushOrReplace`. Only a delivery at the start of a run, which are the two
consumers above. No mid-round push, no lifecycle push, no park fence and no operator admission
calls it, as design D4 of `refuse-task-with-gone-branch` requires. A list in
`GitLayerBoundarySpec` holds the two files that call it, with a seeded third.

Not merged, with the reason: "do not push what is not a fast-forward" is asked in the clone by
`G/BestEffortPush.java:95-132` and of origin by `G/OriginReconciliation.java:67-93`. They are
two questions with two sources, and each stays a precondition of its consumer. The two
decorators `G/PushBestEffortTaskRepository.java` and `G/PushBestEffortTaskLifecycleStore.java`
belong to the record layer and are not touched. The interrupted arm of the first push is not
brought in line with the fence, because it would change when a first push is tried again.

*Rationale:* the sender is already single. What is repeated is the protocol around it and the
reading of its result, and the two fences have drifted. The replacement of a left register is
a third reading of a push result, so it belongs where the other two are.

*Alternatives rejected:* (0) No mechanism: fix the drift in `RemoteAttemptDelivery` and leave
the push classes. The next rule of the fence is again two edits, and the question about origin
stays in nine places. (1) One class in the flat package, with the factory's event codes
inside. The delivery could then not leave the factory with the library. (2) Keep the answer
of an external check as it is after a cut-off push. It is the cautious choice, and the
strongest alternative for that one consumer. It is rejected because the glossary defines one
fence, and a commit that origin confirms is delivered. (3) Run the first push as
`ensureCarried`. Two protocols would do. Every first push would then cost one `ls-remote` more
and, on refusals, up to six pushes in place of three, for a question whose answer is known.
(4) Leave `LeftRegisterAtOrigin` beside the delivery, as a class of the pair layer with its own
call of `GitPush.overLeftRegister`. Nothing of that change would be rewritten. The rule "one
sender" would then be true for the plain push alone, and the gate "`new ClosingPush(` is
spelled in one file" would hold while a second sender exists. (5) Give the first-push protocol
the commit as a parameter and the question about origin inside each attempt. The local tip
would be read before every push and origin's URL asked three times, which is more than a take
costs today.

**D8. The namespaces of the factory and the names of one pair are values, and `gittransfer`
loses its literals.**

*Context:* driven by FR14, FR15, NFR-S1, NFR-S3 and M7. It takes up "one value for the names
of a task" of NG1 of `answer-git-questions-once`.

In `gittransfer`:

- A new `X/RefNamespace.java` is a checked prefix of ref names. It starts with `refs/` and ends
  with `/`.
- `RegisterRef` and `QuarantineRef` lose `NAMESPACE` (`X/RegisterRef.java:25`,
  `X/QuarantineRef.java:27`) and `TRACKING_NAMESPACE` (`X/RegisterRef.java:31`). Each is built
  from a namespace and a task key. They keep their checks of the key: one level, no `:`, no
  leading `-`. They refuse a namespace under `refs/heads/`, `refs/tags/` or `refs/remotes/`.
  The fetched copy of a register is the one name that must lie under `refs/remotes/`.
- `GitTransfer.harvest(Container, String boxBranch, QuarantineRef)` keeps its signature
  (`X/GitTransfer.java:166`), so a harvest still names no destination but a quarantine.

In `P`:

- `PairLayout` holds the branch prefix, the three namespaces and the marker path of D5. It is
  the one value the factory hands over.
- `PairNames` is built by `PairLayout.namesOf(String key)`: the `BranchName`, the head
  `RefName`, the tracking `RefName`, the `RegisterRef` and the `QuarantineRef`. The key is
  already ref-safe when it arrives.

In the record layer, `G/FactoryRegisterRefs.java` holds the one `PairLayout` of the factory and
the one spelling of `refs/gnomish-factory/`, `refs/remotes/origin/gnomish-factory/` and
`refs/gnomish-quarantine/`. It gains `PairNames names(String taskId)`, which sanitizes the task
id through `TaskIdSanitizer` and asks the layout. Its methods `of`, `quarantine`,
`fetchedInPlace` and `fetchedTracking`, and `TaskBranchRefs.head` and `tracking`, answer from
those names. They stay as the door for the callers of the record layer: 25 call sites of the
first and 31 of the second, which keep a task id (NG2 of `answer-git-questions-once` owns the
remaining `String` parameters).

Every entry of a class of the two library layers takes `PairNames`, a `RefName` or a
`BranchName`, and never a task id. The record layer derives the names and hands them in. An
entry of a process class of the pair takes a `PairSite`: the directory of the clone or the
worktree, the `PairNames` and the `PairEvents` of the task (D19). This
is what removes `TaskIdSanitizer` and `InvalidTaskIdException` from `ClosingPush`,
`HarvestAdmission`, `TaskBranchLocator` and `UndeliveredFetchClassifier`, and the calls of
`TaskBranchRefs` from `LocalBranchTip` and `RemoteBranchTip`.

The name of the remote, `origin`, stays a constant of the library (`X/GitPush.java:98`,
`X/GitTransfer.java:184`, `G/OriginRemote.java:27`). It is no name of the factory.

*Alternatives rejected:* (0) No mechanism: `gittransfer` keeps the factory's names. The library
could then serve one product. (1) Delete `RegisterRef` and `QuarantineRef` and let the transfer
take a `RefName`. `gittransfer` cannot reach `gitobjects`, and the typed destination of a
harvest is a security property of the registry row "The harvest admission". (2) Pass the
namespaces through `GitInvocation` or a static setter. A value in a parameter is visible in the
signature, a static is not.

**D9. The layers are an assignment in a gate, and the gate is a ratchet that ends at zero.**

*Context:* driven by FR11, FR12, FR23, G3, M6 and M9.

A new architecture spec `BT/GitLayerBoundarySpec.groovy` reads the production sources of the
git code with comments stripped, through the owner of the roots of D21. It is written in
phase 2, before any code of the model, and it stays green through every phase.

It holds three committed lists, each a text file under
`bootstrap/src/test/resources/git-layers/`, one entry per line, sorted:

1. `layers.txt`: the layer of every production class of the git adapter that still lies in the
   flat package: `git`, `pair` or `record`. The subpackage `state` is `record` as a whole. The
   packages `gitpair` and `gitrun` are `pair` and `git` as a whole and need no line.
2. `factory-imports.txt`: every pair of a class of layer `git` or `pair` and one import it has
   from the factory. An import is from the factory when it names a type under
   `com.github.oinsio.gnomish` that is not of `gitrun`, `gitpair`, `gitobjects`, `gittransfer`,
   `subprocess` or `untrustedtext`, and that is not a class of layer `git` or `pair` which
   still lies in the flat package. So `logtext` and the annotation `DoNotMutate` of the module
   `domain` are lines of this list, and the import of a nested type of another library class
   is not.
3. `upward-references.txt`: every pair of a class and a class of a higher layer whose simple
   name its code holds as a token.

The spec compares each list with the code for equality. A stale line fails as a missing line
does.

"Only down" without the history of commits. For list 2 and for list 3 a committed record
holds the lengths the list had: `factory-imports.lengths.txt` and
`upward-references.lengths.txt`. Each line is a length and the task that reached it. The spec
asserts two things of each record: no line holds a higher number than the line before it, and
the last number is the length of the list. So an added import fails the build twice: the list
no longer equals the code, and after the line is added the length no longer equals the last
recorded one. The only edits that let an import in are a line with a higher number, which the
spec refuses, or a rewritten earlier line, which is an edit of a file whose lines are only ever
appended. A removed import fails the build until its line is deleted and a lower length is
appended. Task 14.2 reads the two files, and nothing reads `git log`. The spec carries a seeded
intruder for each list and for a rising line of each record.

More scans of the same spec, each added by the task that makes it true: no file of
`gittransfer`, `gitrun` or `gitpair` holds the literal `gnomish-factory` or
`gnomish-quarantine`; no file of `gitrun` or `gitpair` writes a WARN or ERROR line (D19); no
file of the git code declares a constant named `PASSES` or `MAX_PASSES` (D4); the two files
that call `pushOrReplace` (D7); the files that construct `OriginRemote` (D16); the files that
construct each mapped port type (D18).

The lengths are recorded by tasks. Tasks 2.7 and 2.8 write the lists from the code and record
both lengths as the first lines. Every task that removes a line appends the lower length in the
same task. Phase 10 ends with an empty `factory-imports.txt`, phase 11 with an empty
`upward-references.txt` and no line of layer `git` or `pair` in `layers.txt`. After the module
split of D17 the module graph holds what the lists held, the two lists stay empty as the
record of it, and the spec keeps asserting that the two library modules import no package of
the factory.

The assignment. A class is generic when it would make sense in a clone that holds no task
branch. It is of the pair layer when it reads, moves, compares, judges or delivers the two refs
and knows nothing of what the branch records. It is of the record layer when it knows a task's
outcome, a round, the envelope, a claim, a lifecycle event, a rule of the factory about what a
gnome may write, a port of the factory, or an earlier version of the factory.

- The generic layer, which becomes the package `gitrun`: `GitRunner`, `GitProcessRunner`,
  `GitCommandResult`, `GitNetworkCommands`, `GitReadGate`, `RepositoryConfigWrites`,
  `RepositoryConfigWriteException`, `CloneMutationLock`, `CredentialScrub`, `RefLookup`,
  `HeadRead`, `ShownRef`, `VerifiedTip`, `LsRemote`, `OriginRemote`, `OriginProbe`,
  `RemoteBranchTip`, `LocalBranchTip`, `HostBranchProbe`, `HeadPosition`, `TipAdvance`,
  `RemoteDefaultBranch`, `RemoteBaseRef`, `FetchReport`, `FetchRefusal`, `BaseRefresh`,
  `TagBaseFetch`, `CommitBaseFetch`, `RefreshedTip`, `UndeliveredBase`, `SalvageMerge`,
  `WorktreeResync`, `GitResyncFailedException`, `RepositoryInit`, `GitVersionCheck`,
  `GitVersionVerdict`, `GitBinaryNotFoundException`, `UnownedTransferException`,
  `FactoryCloneRefFormat`, `GitInfrastructureRetry`, and the owners
  `answer-git-questions-once` adds (`RefWrite`, `RunnerGitSeam`, `WorkingTreeStatus`).
  `HeadRead` and `ShownRef` are of `fix-torn-pair-read`: the generic `RefLookup` is built over
  both (`G/RefLookup.java:43-47`), so they cannot lie above it.
- The pair layer, which becomes the package `gitpair`: the model types of D1, the process
  classes D1 names, and the three new classes `RunnerPairRefStore`, `ObjectsPairRefStore` and
  `GitOriginLink`.
- The record layer, which stays the package `adapter.git`: everything else. Named here because
  an earlier draft placed them otherwise: `TaskWorktreeCleanup` (it decides by a `TaskOutcome`),
  `ForeignRangeRetreat` (it runs the `BranchShapeClassifier` and holds a claim; its answer
  reaches the model through `DiscardGrant`), `RegisteredCommitWrite` (it writes a round's record
  with the claim epoch), `HooksPathLeftover` with `HooksPathVerdict` (they know a line that
  earlier versions of the factory wrote), `AdmissionTrailer` (it writes the text of the
  operator's admission commit), `TaskBranchCreator` with `BranchCreationResult` (D3),
  `GnomeRangeInspection`, `AdmissionRule` and `PathPermit` (they hold the factory's rule of a
  gnome range and implement the port `RangeInspection`, D6), `GitRefusal` of
  `answer-git-questions-once` (it builds an exception of `application`), and the new classes
  `RangeFailures`, `DeliveryLog`, `PairEventLog`, `GitRunEventLog`, `GitRefusals`,
  `TenureDiscardGrant`, `GitVersionGate` and the mappers of D18.

The task that writes `layers.txt` reads each class it places and reports every class whose
layer differs from this decision, with the reason. A difference that changes a resolution of
D10 stops the task until the design is corrected through `/opsx:update`.

Gates that select by the package of the adapter are extended in the task that creates the two
packages: `BT/LayerReachSpec.groovy` (its `VERTICAL_PACKAGES` and its rules over
`..adapter..`). How the other architecture specs keep seeing a moved class is D21.

*Rationale:* a list that must be equal to the code is how this project already holds an owner
in place. A record whose numbers may not rise makes "only down" a property of the build. The
lists are also the plan: each line is one piece of work of phases 4 to 11.

*Alternatives rejected:* (0) No gate: the layers stay a paragraph of an audit, and a phase can
add back what an earlier phase removed. (1) Equality of the lists alone, with no record of
lengths. An import and its line can then be added in one commit with a green build, so the
direction is held by the care of a reviewer. (2) ArchUnit rules over packages alone. Until
phase 11 there is one flat package and nothing for them to select. (3) Compare the lists with
their state on the main branch. It would hold the direction with nothing to append. It needs
the history of git inside a unit spec, which no gate of this project does, and a task-by-task
implementation makes no commit between its tasks. (4) One recorded number in the spec, which
a task lowers. It was the first form of this decision. A raise of the number is then seen
only in a diff, and a report of the numbers "after every phase" needs the history of the file.

**D10. The direction of the dependency is turned completely for the two library layers.**

*Context:* driven by FR12, FR13, FR21, FR22, G2, G4 and G5. It answers design D9 of
`single-entry-task-run`.

The rule: a type that answers a question about git is declared where the question is answered.
`domain` and `application` hold ports and answer types in their own words. A mapper in the
record layer of the adapter stands between the two, and it is the only place that knows both.
What the library needs from the factory it takes as a parameter of a type it declares itself.

The measure. A review of 2026-12-23 counted 80 imports of the factory in the classes of the two
library layers under the first assignment. Under the assignment of D9 the working copy of
2026-12-24 holds 75, in 34 classes: 56 of `application`, 9 of `domain`, 5 of `operatorevent`,
2 of `baseref`, 2 of `logtext` and the annotation `DoNotMutate`, which lies in the module
`domain`. The second review counted 77 under the assignment it read: its 74, two imports of
`BranchTipUnavailableException` in `HeadRead` and `ShownRef`, and `DoNotMutate`. Of those 77,
four left with the three classes of the rule of a gnome range, which D9 now places in the
record layer, and the two imports of `logtext` are counted in the list and no longer beside
it. Every one of the 75 has a resolution in this change. Task 2.7 counts again on the code as
the siblings left it, and a line of `factory-imports.txt` that this table does not resolve
stops the task until the table is corrected through `/opsx:update`.

Five kinds of resolution:

- **Model**: the library's own type of D1 to D8 takes the place of the factory's type.
- **Refusal function**: the failure is built by a function the adapter passes (D19).
- **Answer**: the library answers a value of its own, and one mapper of the adapter builds the
  port's word or throws the port's exception (D18).
- **Observer**: the fact is reported to an observer the library declares, and the adapter
  writes the line (D19).
- **Parameter**: the class takes a plain value or a function in place of the factory's type.

| Imported type | Importing classes of the two library layers | Count | Resolution |
|---|---|---|---|
| `app.port.git.DivergenceOutcome` | `FactoryRegister`, `OriginRegisterArms`, `ReplicaPairReconciler`, `ReplicaRelation` | 4 | Model: `CommitRelation` (D5). The type is deleted |
| `domain.branch.TipRelation` | `FactoryRegister`, `FactoryRegisterRead`, `HarvestAdmission`, `JudgedRange`, `PairRelation` | 5 | Model: `PairStanding` (D5) |
| `app.port.git.BranchLocation` | `FactoryRegister`, `FactoryRegisterRead` | 2 | Model: `ObservedPair`. `FactoryRegisterRead.observed` and `PairMove.headCreated` take it |
| `app.port.git.BranchLocation` | `TaskBranchAdoption`, `TaskBranchLocator`, `UndeliveredFetchClassifier` | 3 | Answer: `BranchSighting` (D18) |
| `app.port.git.BranchAdoption`, `BranchLocationRefusedException`, `BranchLocationUnavailableException`, `BranchUndeliveredException` | `TaskBranchAdoption` | 4 | Answer: `HeadAdoption` (D18) |
| `app.port.git.DivergedBranchException` | `ReplicaPairReconciler` | 1 | Answer: `Reconciliation` (D18) |
| `app.port.tracker.ClaimEpochSource`, `domain.branch.ClaimEpoch` | `ReplicaPairReconciler` | 2 | Parameter: `DiscardGrant`, a port of `P` with two questions: the token of the grant under which a local line may be given up, if one is held, and whether a foreign range leaves the clone. `G/TenureDiscardGrant.java` implements it over `ClaimEpochSource` and `ForeignRangeRetreat` |
| `app.port.git.ClosedRound` | `FactoryRegisterRead` | 1 | Parameter: `snapshotOf` (`G/FactoryRegisterRead.java:173`) moves to its one caller, `G/GitAttemptChanges.java:79` |
| `domain.branch.EnvelopePaths` | `FactoryRegisterRead` | 1 | Parameter: `envelopeRevision` (`G/FactoryRegisterRead.java:153-164`) moves to the record layer beside `G/GitShowTip.java`. Its callers are `G/DeliveredBranchReader.java:169` and `G/TaskBase.java:51` |
| `domain.branch.EnvelopePaths` | `PairRelation` | 1 | Model: the marker path of `PairLayout` (D5) |
| `app.git.TaskIdSanitizer`, `app.port.git.InvalidTaskIdException` | `ClosingPush`, `HarvestAdmission`, `TaskBranchLocator`, `UndeliveredFetchClassifier` | 5 | Model: the entries take `PairNames` (D8) |
| `app.port.git.BranchTipUnavailableException` | `GitReadGate`, `HeadRead`, `HostBranchProbe`, `RefLookup`, `RefreshedTip`, `ShownRef`, `TagBaseFetch`, `VerifiedTip`, `FactoryRegisterRead`, `HarvestAdmission`, `PairAnswer`, `PairRelation`, `ShownPair`, `TaskBranchLocator`, `UndeliveredFetchClassifier`, `WorktreeClosingCommit` | 16 | Refusal function (D19) |
| `app.port.git.CloneRefFormatRefusedException` | `FactoryCloneRefFormat` | 1 | Refusal function (D19) |
| `app.port.git.GitVersionRefusedException`, `operatorevent.OperatorEvent` | `GitVersionCheck` | 2 | Answer: `assess()` and `GitVersionVerdict` stay. The refusing form `verify()` (`G/GitVersionCheck.java:89-120`) moves to a new `G/GitVersionGate.java` of the record layer |
| `app.port.git.BaseRefKind`, `BaseRefreshOutcome`, `BaseRefusal`, `BaseRemedy`, `OriginContact` | `BaseRefresh`, `CommitBaseFetch`, `RefreshedTip`, `RemoteBaseRef`, `TagBaseFetch`, `FetchRefusal`, `UndeliveredBase` | 16 | Answer: `BaseKind`, `BaseFetch`, `OriginReach` (D18) |
| `baseref.CheckoutName` | `BaseRefresh` | 1 | Parameter: the check of the name (`G/BaseRefresh.java:91`) moves to the record layer, in front of the call |
| `app.port.git.DefaultBranchDiscovery`, `baseref.DefaultBranch` | `RemoteDefaultBranch` | 2 | Answer: `DefaultBranchRead` (D18) |
| `operatorevent.OperatorEvent` | `GitProcessRunner`, `ReplicaPairReconciler`, `OriginRegisterArms` | 3 | Observer: `GitRunEvents` and `PairEvents` (D19). `OriginRegisterArms` is dissolved (D3) |
| `operatorevent.OperatorEvent` | `HarvestAdmission` | 1 | Model: `pushAdmitted` is deleted (D7) |
| `domain.engine.time.TimeEquipment` | `GitInfrastructureRetry` | 1 | Parameter: a `Pause` function of `R`, `void pause(Duration) throws InterruptedException`. The adapter passes the sleeper of the factory's `TimeEquipment` |
| `com.github.oinsio.gnomish.DoNotMutate`, declared in the module `domain` | `GitNetworkCommands` (`G/GitNetworkCommands.java:3`, `:121`) | 1 | Parameter of the build: `gitrun` declares its own annotation `R/DoNotMutate.java`, as `gitobjects` does (`O/DoNotMutate.java`), and the mutation convention of the module names it |
| `logtext.ShutdownPhase`, `logtext.LogText` | `GitProcessRunner` (`:401`), `RemoteDefaultBranch` (`:97`) | 2 | Observer and model: the phase is read by the adapter's implementation of `GitRunEvents` (D19), and `LogText.forLog` is replaced by the same method of `UntrustedText` |

The rows sum to 75. No import stays.

Two leaf modules that the two library layers import are no part of the factory's core and
stay: `subprocess` (21 imports, 17 of them `Termination`) and `untrustedtext` (41 imports).
Both are JDK-only, hold no concept of the factory, and are the library's own leaves from now
on (D17).

The record of a launch. The active change `add-subprocess-access-log` wires an emitter of
`logtext` inside `GitProcessRunner.execute`. `gitrun` may not depend on `logtext`. If that
change lands first, its line is one more import of `logtext` in the list of task 2.7, and it
is resolved as the phase is: `GitRunEvents` gains a method for the record of a launch, and
`GitRunEventLog` calls the emitter, as `gitobjects` already reports its launches to an observer
(scenario "Access-log emission adds no edge to gitobjects"). If it lands after this change, it
adds that method and that call, and its task 3.1 is written against the observer.

Upward references. A class of the generic layer that names a class of the other two, and a
class of the pair layer that names a class of the record layer, is a line of list 3. Task 2.8
measures the list. The rules that empty it are those above: a name comes in as `PairNames` or a
`RefName` (the calls of `TaskBranchRefs` and `FactoryRegisterRefs`), a rule or a grant comes in
through a port, and a method that serves the record moves up to it. The reference of
`PathPermit` to `FactoryOwnedPaths` is none, since both lie in the record layer (D6). A line
that none of these rules resolves stops the task until the design is corrected.

The line with `single-entry-task-run`, in both directions:

- From that change to this one. It expects this change to model the pair, to split the package
  into the three layers and to leave its two port methods, the four members of `ResumeOpening`
  and the table of its design D5 alone. This change does. `ResumeOpener` belongs to the record
  layer and keeps calling the locator, the adoption, the reconciler and the best-effort push.
  It now maps their answers through the mappers of D18.
- From this change to that one. Its design D9 agrees: `LocalTaskBranch`, `BranchAdoption` and
  `BranchLocation` stay in `application` as the port's own words, the library declares its own
  answers (`BranchSighting`, `HeadAdoption`, `CommitRelation`), and `DivergenceOutcome` is
  deleted.

No accepted ADR is contradicted. `docs/adr/0008-git-transfer-policy.md` says that the transfer
leaf "imports the JDK and nothing else" and holds the one owner of every transfer argv. Both
stay true (D11). A note is added to it, so that a reader of the leaf's decision learns that it
holds no name of the factory. The rule of this decision applies beyond this change, so it is
written as a new ADR on the layers of the git code and the direction of its dependencies (a
task). The stable requirements this change modifies are named in D17.

*Alternatives rejected:* (0) No rule: move types when a change happens to touch them. That is
how 308 imports of `application` came to be. (1) Turn the direction in a series of changes,
with a listed remainder after each. It was the first plan of this change and is the strongest
alternative, because each step would be a change of ordinary size. The owner rejected it on
2026-12-24: the work would stretch over months, and every change in between would be written
against a boundary that is half drawn. (2) Let `application` import the library's types, since
it already depends on `gitobjects`. The owner's constraint is that the core talks to the
library through ports. (3) Move the factory's types into the library unchanged. The library
would then hold `BaseRemedy`, which is advice to the operator of the factory, and
`BranchTipUnavailableException`, by which the application decides how a claimed run ends.

**D11. No leaf of names below `gittransfer`. The decision is final for this module tree.**

*Context:* driven by G4 and FR20. It answers design D10 of `answer-git-questions-once`, which
put the name types into `gitobjects` and called a leaf below `gittransfer` "the right end
state", and NG3 of that change, whose pickup is that leaf.

The leaf would hold `ObjectId`, `RefName`, `BranchName`, `CommitRange` and `Revision`. It would
let `gittransfer` drop its own check of an object id and of a branch name
(`X/GitPush.java:41`, `:102-117`) and let `RegisterRef` be a `RefName`.

It is not created, and the module tree of D17 is drawn without it. `gittransfer` is a
dependency-free leaf by a stated security property: the scenarios "The gittransfer leaf stays
empty of dependencies" and "The dependency-free leafs depend on nothing internal", the second
with the words "now or in any later change", and ADR 0008. A leaf below it would make both
scenarios false, and a `MODIFIED` delta cannot rename or drop a scenario. `gitobjects` keeps
the name types and its two edges, so the scenario "The git-object library depends only on
subprocess and gittransfer" stays true as well.

What stays double is the shape of an object id and of a branch name, checked by `gitobjects`
and by `X/GitPush.java`. The two are declared as a pair in `docs/sync-pair-registry.md`, with
`Kept in sync with` comments at both ends and one spec in `bootstrap` that feeds the same
accepted and refused strings to both checks. This closes NG3 of `answer-git-questions-once`:
its pickup named a leaf that will not exist.

*Alternatives rejected:* (0) No decision: leave the question to the change that moves the
library to its own repository. The module tree is drawn in this change, so it is decided here.
(1) Create the leaf now. Every module would build on one type for a commit id, and it is the
strongest alternative. It is rejected for the two scenarios above, and because the edge would
be pushed into `sandbox:docker`, which renders the seed script from `gittransfer`. (2) Let
`gittransfer` depend on `gitobjects`. It reverses the edge that exists and makes the transfer
policy reach a module that starts processes.

**D12. The task branch is fetched by its full name, after a measurement.**

*Context:* driven by FR10 and Q1 of the proposal.

`G/TouchpointFetch.java:92` builds the refspec `+<branch>:<tracking ref>` with the short branch
name as its source. Git resolves a short source among the refs origin advertises by its lookup
order, in which `refs/tags/` stands before `refs/heads/`. `G/BaseRefresh.java:130-134` names
`refs/heads/<name>` for that reason. The harvest and the push name the full ref
(`X/QuarantineRef.java:59`, `X/GitPush.java:85`).

Task 1.1 measures on macOS and Linux what a fetch lands for a short source that is a tag and a
branch on origin, and for one that is a tag alone. If the tag is landed, the refspec takes its
source from `PairNames.head()`. The recognition of "origin carries no register" in the same
method (`:104`) reads git's message about the register's full name and does not change. The
message about a missing branch then names the full ref, and `G/UndeliveredFetchClassifier.java`
is checked against it in the same task. If git lands the branch, the decision and FR10 are
dropped.

*Alternative rejected:* (0) No change: a tag of that name can be pushed by whoever can push to
origin, and the observation of origin's pair is what every later decision stands on.

**D13. The git directory has one owner, in `gitobjects`.**

*Context:* driven by FR16 and Q2 of the proposal. It takes up "one value for the clone's git
directory" of NG1 of `answer-git-questions-once`.

The owner must be reachable by every opener of `GitObjects`. One of them is
`adapters/…/law/LawSources.java:90`, in the module `:adapters`, which declares `:gitobjects`
(`adapters/build.gradle:48`) and has no edge to `:adapters:git`, by the scenario "Adapter
importing a sibling adapter's internals fails the build". `gitobjects` lies below `:adapters`,
`:adapters:git` and `:bootstrap`. So the owner is declared there, and no module edge is added.

A new `O/GitDirectory.java` is a checked absolute path with one way to get it:
`GitDirectory.of(Path workingDirectory)`. It runs `git rev-parse --path-format=absolute
--git-common-dir` in that directory, with the command line and the stripped environment of
`GitInvocation`, as `O/GitExec.java:107-120` builds them, and reads the answer through
`GitQuestion.PRINTS`. So the question runs under the factory's one invocation policy, also
outside `GitRunner`. `GitObjects.open` takes a `GitDirectory` in place of a `Path`.

| Site today | Form | After |
|---|---|---|
| `G/GitTaskRepository.java:108-109`, `G/GitAttemptChanges.java:54-55`, `G/GitOperatorAdmission.java:145-147` | `cloneDir.resolve(".git")`, wrong when the path is a worktree | The owner |
| `G/HostPendingCommit.java:92-116` | Asks git | The owner |
| `bootstrap/…/app/ContainerRunSupport.java:70`, `adapters/…/law/LawSources.java:90` | Their own path | The owner |
| `G/GitProcessRunner.java:295-303` | Asks git and resolves by hand, with a fallback | Exempt: it is the key of an in-process lock, and its comment says why the fallback is safe |

The cost: an opener that resolved a path by hand now runs one git process. Three openers are
built in a constructor (`GitTaskRepository`, `GitAttemptChanges`, and the supplier in
`GitOperatorAdmission`). Each asks at its first read and not at construction, so wiring starts
no process.

Task 1.5 traces whether the first form is reached with a worktree. If it is, a red spec shows
the failure. If it is not, the owner is introduced without one.

*Alternatives rejected:* (0) No owner: the next opener of `GitObjects` copies the nearest form,
and three of five are the wrong one for a worktree. (1) An owner in the git adapter, with
`LawSources` as a second exemption. One opener would keep its own form for a reason of module
layout alone.

**D14. One parser of a `show-ref` line.**

*Context:* driven by FR17. It takes up "the third parser of a `git show-ref` line" of NG1 of
`answer-git-questions-once`.

A new `O/ShowRefLine.java` parses one line `<id> <ref>` and answers the id only when the ref
equals the name asked for. Its three callers are `G/RefLookup.java:189-197`,
`O/RefRead.java:110-120` and `G/ShownPair.java:53-65`. `ShownPair` matches a printed name by
its tail today (`:83-85`) and then compares it. The one parser compares for equality.

`RefLookup` and `RefRead` stay a declared pair for their flow (NG9 of the proposal). Their row
loses "the parse of a line" from what is kept by hand.

*Alternative rejected:* (0) Add `ShownPair` to the registry row as a third end. Three ends of
one parser on one classpath is what `manual-sync-pairs.md` asks to extract.

**D15. Sync surfaces.**

The change collapses two parallel implementations, touches six declared pairs and declares one.

- Collapsed: the two texts of the ref transaction (D3) and the two delivery fences (D7). Both
  were undeclared. The decision for each is the shared abstraction.
- New, by a shared abstraction: `PairRefStore` and `OriginLink` each have implementations per
  process seam. The rule lives once, in `P`. An implementation only runs a process. The
  rejected alternative is a declared pair per seam.
- New, by the compiler: each answer type of the library and the port's word it is mapped to
  (D18). The mapper is an exhaustive `switch` over a sealed type or an enum, so a new member on
  the library's side does not compile until it has a word. A new member on the port's side that
  no library answer produces is caught by the round-trip spec of the mapper. No marker is
  needed.
- Declared: the shape of an object id and of a branch name in `gitobjects` and in
  `X/GitPush.java` (D11), with markers, a registry row and an identity spec.
- `RefLookup` and `RefRead`: both ends change (D14), a mirrored edit. The row is corrected.
- `GitTaskRepository` and `GitObjectsTaskRepository`: both ends reach the one writer (D3). The
  pair stays declared for the rest of its invariant. The words "already exists" and "base
  commit is not in this clone" are spelled at both ends (`G/GitTaskRepository.java:126-138`,
  `G/GitObjectsTaskRepository.java:145-160`). Unifying them is out of scope, and the row says
  so.
- `GitAttemptPersistence` and `EnvironmentAttemptPersistence`: the host end pushes from inside
  the persistence (`G/GitAttemptPersistence.java:138`, `:155-158`), and the container end is
  pushed by a decorator (`G/PushBestEffortAttemptPersistence.java:42-56`). Both reach
  `PairDelivery.push` after D7. The row names `BestEffortPush.closing`, which does not exist.
  It is corrected.
- `WorktreeSalvage` and `EnvironmentSalvage`: both read the verdict of D6. Their markers state
  two invariants, and the ends differ in more: the host restores from the register and lands
  unjudged, the box restores from its `HEAD` and lands through `SalvageImport`. The markers
  and the row say what each end does.
- `MidRoundPushListener` and `MidRoundHarvestListener`: the marker says both "poll the tip
  once per progress event". The harvest listener skips events inside 30 seconds
  (`G/MidRoundHarvestListener.java:124-126`). The marker and the row are corrected. No code of
  the listeners changes beyond D6 and D7.
- `TerminalWriteMarker.clearPending` and `GitObjectsTerminalCommits.clearPending`: not touched.

Each corrected row is a task with the row's text checked against the code as built.

**D16. Single-owner mechanisms.**

| Owner | Value (type) | Requires | Consumers | Old way removed | Enforced by |
|---|---|---|---|---|---|
| `P/FactoryRegister.java` (`apply`), reached only through `P/PairRetry.java` | The outcome of one move of the pair, `RefWriteOutcome` | A `.git` on the reftable backend. No index, no working copy, no network. | `G/WorktreeClosingCommit.java`, `G/HarvestAdmission.java`, `G/ReplicaPairReconciler.java`, `G/TaskBranchAdoption.java`, `G/TouchpointFetch.java`, `G/TaskBranchCreator.java`, `G/LeftRegister.java`, `G/UndeliveredFetchClassifier.java`, `G/PairCommitWrite.java`, and through the last: `G/RegisteredCommitWrite.java`, `G/TaskLifecycleCommitWriter.java`, `G/SalvageCommit.java`, `G/GitOperatorAdmission.java`. | The eight methods of the old `FactoryRegister` that take a task id and loose values, `CommitBuilder.advanceRef` with its transaction text, the ref fields of `CommitRequest`, and `git branch` in `TaskBranchCreator`. Exemptions: the five writes of the exemption table of D2, each with its reason. | `PairMove` has no public constructor, `FactoryRegister.apply` is package-private, and `BT/FactoryRegisterOwnerSpec.groovy` with `BT/BranchAloneWriteBoundarySpec.groovy` hold that `"update-ref"` and `new RefTransaction(` are each spelled in one production file and that no production file runs `git branch`. |
| `O/RefTransaction.java` (`script`) | The text of a ref transaction, `byte[]` | Nothing. | `P/FactoryRegister.java`, `O/GitObjects.java` (`write`), `G/RefWrite.java`, and the fixture `FixtureCommits.groovy`. | `CommitBuilder.transaction` and `line`. No exemption. | `GitAnswerBoundarySpec`, list 2 (`"update-ref"`), which this change narrows to one file. |
| `P/PairRetry.java` (`fixed`, `rebuilt`) | Whether and how a refused move is tried again, as `RefWriteOutcome` or a result that carries the last outcome | What `FactoryRegister.apply` requires. | The twelve writers of the table of D4. | The four constants `MAX_PASSES` and `PASSES`, the four loops, and the missing repeat of eight writers. No exemption. | The parameter type: a writer holds a `PairRetry` and cannot reach `FactoryRegister`. A scan in `GitLayerBoundarySpec` holds that no file of the git code declares a constant named `PASSES` or `MAX_PASSES`. |
| `P/CommitRelation.java` (`between`, `reaches`) and `P/PairStanding.java` | How two commits relate, and where the tip stands against the register | `CommitGraph` of `gitobjects`: a `.git` that holds both commits. | `G/PairRelation.java`, `G/ReplicaPairReconciler.java`, `G/OriginReconciliation.java`, `G/HarvestAdmission.java`, `P/JudgedRange.java`, `P/PairMove.java`, and the mapper `G/RefTipSource.java`, through which `G/ForeignRangeRetreat.java` and `G/AdmissionTrailer.java` read. | `DivergenceOutcome`, `ReplicaRelation`, and `TipRelation` in the five classes named in D5. Exemption: `Carriage` of `G/RemoteBranchTip.java`, an answer about origin. | `DivergenceOutcome` no longer exists, and the two library modules cannot import `TipRelation`. |
| `P/RangeVerdict.java` over `P/RangeInspection.java`, translated by `G/RangeFailures.java` | The verdict of a range, `RangeVerdict<T>` | Nothing. | The six callers and the four that keep a `switch`, named in D6. | `JudgedRange.Judgement`, `AdmittedRange`, the two converters, six copies of the translation, and the rule as a parameter of `JudgedRange.over`. Exemptions: the three places of D6 that keep a `switch`, each with its reason. | The return types. `AdmittedRange` and `Judgement` no longer exist, and `Inspected` is built only by an implementation of the port. |
| `P/PairDelivery.java` (`toOrigin`, `push`, `ensureCarried`, `pushOrReplace`) over `P/OriginLink.java` | The outcome of a delivery, `Delivery` | The network and a clone. | `G/ParkDeliveryFence.java`, `G/RemoteAttemptDelivery.java`, `G/FirstPush.java`, `G/BestEffortClosingPush.java`, `G/BestEffortPush.java`, `G/LifecyclePush.java`, `G/OriginReconciliation.java`, `G/MidRoundHarvestListener.java`, `G/GitOperatorAdmission.java`. | The question about origin in nine classes, the reading of a push result by termination and exit code in three, `PushOutcome`, `FirstPush.Attempt`, `OriginDelivery`, `HarvestAdmission.pushAdmitted`, `LeftRegisterAtOrigin`, and the second fence. Exemptions: the readers of origin's URL outside a delivery (`RemoteBaseRef`, `RemoteDefaultBranch`, `ResumeBaseResolution`, `UndeliveredFetchClassifier`, and three files of `bootstrap`). | `BT/FactoryRegisterOwnerSpec.groovy` holds that `new ClosingPush(` is spelled in `GitOriginLink` alone. `BT/GitTransferConstructionBoundarySpec.groovy` holds that `GitOriginLink` is the one caller of `GitPush.overLeftRegister`. Lists in `GitLayerBoundarySpec` hold the files that construct `OriginRemote` and the two files that call `pushOrReplace`. |
| `P/PairLayout.java` (`namesOf`), held for the factory by `G/FactoryRegisterRefs.java` | The names of one pair, `PairNames` | Nothing. | Every class of the two library layers that names a ref of a task, `G/TaskBranchRefs.java`, and through `FactoryRegisterRefs` and `TaskBranchRefs` their 56 call sites of the record layer. | `RegisterRef.NAMESPACE`, `RegisterRef.TRACKING_NAMESPACE`, `QuarantineRef.NAMESPACE`, `RegisterRef.forTask`, `QuarantineRef.forTask`, and a task id as a parameter of a library class. Exemption: the `String` task id of the callers of the record layer (NG2 of `answer-git-questions-once`). | The parameter type `PairNames`, the literal scan of `GitLayerBoundarySpec`, and `TaskBranchRefsGateSpec`. |
| `O/GitDirectory.java` (`of`) | The git directory of a clone or a worktree | A working directory git can read. | The six sites of D13. | `cloneDir.resolve(".git")` at five sites and the private resolver of `HostPendingCommit`. Exemption: `G/GitProcessRunner.java:295-303`, the key of a lock. | The parameter type of `GitObjects.open`. |
| `O/ShowRefLine.java` | The id one line of `show-ref` holds for the asked name | Nothing. | `G/RefLookup.java`, `O/RefRead.java`, `G/ShownPair.java`. | The three private parsers. No exemption. | `RefReadBoundarySpec`, whose list of the files that spell `"show-ref"` this change keeps in step. |
| `G/GitRefusals.java`, the adapter's one implementation of `R/Refusals.java` | The failure for a question git did not answer and for a clone on another ref backend, as the exception of the port | Nothing. | Every class of the two library modules that refuses, through the seam it is built over. | The 17 imports of `BranchTipUnavailableException` and `CloneRefFormatRefusedException` in library classes, and the five `catch` clauses of the first in them. No exemption. | The module graph: `:gitrun` and `:gitpair` cannot name the exceptions. One spec holds that `new BranchTipUnavailableException(` is spelled in `GitRefusals` and in the files of the record layer the gate lists. |
| `G/PairEventLog.java` and `G/GitRunEventLog.java`, the adapter's implementations of the two observers | Every WARN and ERROR line about the pair and about a git process, with its event code | A logger. | The process classes of the pair layer and `GitProcessRunner`, through the observer they are built with. | Seven WARN call sites in library classes, and every line of a library class that names a task id. No exemption. | The scan of `GitLayerBoundarySpec` for a WARN or ERROR call in the two library modules, and the module graph, which keeps `operatorevent` out of them. |
| The mappers of D18, one file each in the record layer | The port's word for an answer of the library | Nothing. | The classes of the record layer that implement a port of `application`. | The construction of a port type inside a library class. No exemption. | The module graph, and a list in `GitLayerBoundarySpec` of the files that construct each mapped port type. |

| `GitSourceRoots` in the test sources of `bootstrap` (D21) | The directories that hold the production classes and the tests of the three layers of the git code | The repository root. | Every architecture spec that walks the sources of the git code: 42 today. | The path of a source directory of the git adapter spelled in a spec. Exemptions: the specs about the record layer alone, each listed with its reason in `scan-inventory.txt`. | `BT/GitScanCoverageSpec.groovy`: a class outside the roots, a spec with a path of its own, and a path to a file that is gone each fail the build. |

Identity. The claim "both process seams write the same transaction for the same move" is one
renderer by construction. `PairMoveSeamIdentitySpec` asserts it on real git: the same move is
applied through both stores to two copies of one repository, and the refs of both are
compared, for a move that lands and for one whose precondition fails.

**D17. The library is four modules, and the factory's adapter is a fifth over them.**

*Context:* driven by FR20, G4 and G5.

| Module | Package | Holds | Internal edges |
|---|---|---|---|
| `:gittransfer` | `gittransfer` | The transfer argv and the invocation policy, as values | None, as today |
| `:gitobjects` | `gitobjects` | The reader and writer over the object store, the name types, `RefTransaction`, `GitDirectory`, `ShowRefLine` | `:subprocess`, `:gittransfer`, as today |
| `:gitrun` (new) | `gitrun` | The generic layer of D9: the runner, the questions, the fetches of a base, the checks of a clone | `:gitobjects`, `:gittransfer`, `:subprocess`, `:untrustedtext` |
| `:gitpair` (new) | `gitpair` | The pair layer of D9: the model and its process classes | `:gitrun`, `:gitobjects`, `:gittransfer`, `:subprocess`, `:untrustedtext` |
| `:adapters:git` | `adapter.git` | The record layer: the factory's record of a task on a branch, the ports of `application` and `domain`, the mappers, the observers | Its edges of today, and `:gitrun` and `:gitpair` |

The leaves. `subprocess` and `untrustedtext` are the library's leaves: both are JDK-only, both
have an empty allowlist by a stable scenario, and neither names a concept of the factory. They
leave with the library when it leaves. `logtext` and `operatorevent` are the factory's: the
first carries the factory's log conventions, the second is the catalog of the factory's event
codes. Neither is on the allowlist of a library module. The two library modules may declare the
external `slf4j-api` for lines at DEBUG and INFO, and `jspecify` (D19).

The two new modules follow the convention of `gitobjects`: a `layering { allowedProjects }`
block with exactly the edges of the table, the PIT and verification conventions of
`build-logic`, a committed `gradle.lockfile` each, and `testImplementation
project(':test-fixtures')`, as `gitobjects/build.gradle:41` has it.

Which tests move. Mutation testing runs by module: the mutants of a module are killed only by
the tests of that module (`build-logic/src/main/groovy/pitest-conventions.gradle:47`). Today a
class of the library is killed by any of the 270 test files of `adapters/git`. So the rule is:

- A spec that names a class of the record layer stays in `:adapters:git`, whatever its
  subject.
- A spec that names only classes of the library, and types of the factory only through
  `test-fixtures`, moves to the module of its subject.
- The shared helpers of the git specs that are no spec (`ScriptedGit`, `ActsAfterGitCall`, and
  each fixture a moving spec uses) move to `test-fixtures`, in the batch that moves the class
  they stand in for. `test-fixtures` declares `:gitrun` and `:gitpair` for them. It is no
  production module, so the scenario "Only the git adapter and the composition root declare
  the two library modules" holds.
- The specs of the model types of D1 are written in the package of their subject from the
  first task and name no class of the record layer, so they move with no edit.

When the two modules are first built. The classes are compiled and tested inside
`:adapters:git` until phase 12. Task 12.1 creates `:gitrun`, and is the first compile and the
first test run of the module. Task 12.2 is its first mutation run:
`:gitrun:pitestVerifyAllKilled` over the module's package, with the tests of the module alone.
Tasks 12.3 and 12.4 do the same for `:gitpair`. A surviving mutant there is a class whose
killing spec stayed in `:adapters:git`. Each move task of phase 11 reports the specs that
stay behind although their subject moved, so the size of that risk is known before the split.
The missing specs are written by tasks of phase 12 (task 12.6), before the records of phase
13, and never in the last task of the change. Every module whose production classpath
reaches them lists them in its allowlist with a comment that names the edge, by the scenario "A
reach entry names the edge it arrives through": `:adapters:git` directly, `:bootstrap` directly
where its composition names a library class (`bootstrap/…/app/ContainerTipReader.java:67`), and
whatever the gate reports at the task.

The stable requirements this change modifies, in `build-system/module-layering`:

- "Layered Gradle module tree": the list of modules and the scenario "Modules resolve as
  distinct Gradle projects" gain `gitrun` and `gitpair`.
- "Enforced acyclic dependency direction": two scenarios are added, for the edges of each new
  module. The scenarios "The gittransfer leaf stays empty of dependencies", "The git-object
  library depends only on subprocess and gittransfer" and "The dependency-free leafs depend on
  nothing internal" stay as they are and stay true. The scenario "An adapter module declares
  only its permitted edges" gains the two modules for the git adapter. A third new scenario
  says that only the git adapter and the composition root declare the two modules. The note
  about extracting the git-object library is replaced by one that names the four modules and
  the two leaves.

`:application` gains no edge. It keeps `:gitobjects`, which it has today for `GitObjects` and
`ObjectId` (NG3 of the proposal), and it cannot name `:gitrun` or `:gitpair`: its allowlist
does not hold them, and a scenario of `git/git-library-boundary` says so. Whether another
production module than `:adapters:git` and `:bootstrap` must declare them is checked at task
12.5: if the gate reports one, the third scenario is corrected through `/opsx:update`.

The ADRs. A new ADR records the layers, the modules, the leaves and the rule of D10.
`docs/adr/0008-git-transfer-policy.md` gets a note that the leaf holds no name of the factory
and that no leaf of names is put below it (D11). `docs/adr/0012-git-invocation-policy.md` gets a
note that `GitDirectory.of` is a third launcher of git under the one policy.

*Rationale:* a module is the only gate the compiler runs. Two modules, and not one, make the
compiler hold "the generic layer names no class of the pair layer" as well.

*Alternatives rejected:* (0) No module: three packages in `adapters:git`, held by the gate of
D9. The library would stay a part of the factory's adapter, with `application` and `domain` on
its compile classpath, and a new import of the factory would be stopped by a spec in another
module and not by the compiler. (1) One module `:gitlib` with the two packages. It is one
build file less. The rule between the generic layer and the pair layer would then stay a spec.
(2) Move the generic layer into `gitobjects`. `gitobjects` is reached by `application`, so the
runner and every network command would land on the application's classpath.

**D18. The library's answers and the mappers of the adapter.**

*Context:* driven by FR13 and G2. The types of `application` and `domain` named here stay where
they are, with their names and their members, as the words of the ports. No file of
`application` or `domain` that uses them changes for this decision.

| The port's word (stays) | Using files today | The library's answer (new) | Mapper in the record layer |
|---|---|---|---|
| `domain.branch.TipRelation` | 14 | `P/PairStanding.java` | `G/RefTipSource.java` (D5) |
| `A/port/git/BranchLocation.java` (`Local`, `RemoteTracking` with `OriginRead.Observed`, `Unobserved`, `Undelivered`, `NotFound`, `Unavailable`, `Undelivered`, `Refused`) | 25 | `P/BranchSighting.java`, sealed with the same cases in the library's words. `TaskBranchLocator` and `UndeliveredFetchClassifier` answer it, `TaskBranchAdoption` takes it | `G/BranchLocations.java`, both ways, because the port hands a location back to the adoption |
| `A/port/git/BranchAdoption.java` with `LocalTaskBranch` (`Adopted`, `AlreadyLocal`, `Nowhere`), and the exceptions `BranchLocationRefusedException`, `BranchLocationUnavailableException`, `BranchUndeliveredException` | 12, 17 | `P/HeadAdoption.java`: `Adopted`, `AlreadyLocal`, `Nowhere`, `Unavailable(why)`, `Undelivered(why)`, `Refused(report)`. `TaskBranchAdoption` throws none of the three any more | `G/BranchAdoptions.java`: the first three are the port's values, the last three are the port's exceptions |
| `A/port/git/DivergedBranchException.java`, and the lines `ReplicaPairReconciler` logs | 11 | `P/Reconciliation.java`: `Unobserved(why)`, `NothingToReconcile`, `Kept`, `RegisterFollowed`, `MovedToOrigin`, `DivergedWithoutGrant(localTip, originTip)` | `G/Reconciliations.java`, called by `G/GitTaskWorktrees.java:63` and `G/ContainerResumeBranch.java:63`. It throws the exception for the last case |
| `A/port/git/BaseRefKind.java` (`BRANCH`, `TAG`, `COMMIT`) | 15 | `R/BaseKind.java` | `G/BaseAnswers.java` |
| `A/port/git/BaseRefreshOutcome.java` and `ResumeBaseOutcome.java` (`Refreshed` or `Bound`, `Refused`, `Unavailable`), `BaseRefusal` with `BaseRemedy`, `OriginContact` | 14, 7, 16, 7 | `R/BaseFetch.java`, one type for both: `Fetched(name, commit, kind, reach)`, `Refused(cause)`, `Unavailable(reason)`. `R/BaseRefusalCause.java` is a sealed type with one record for each cause, and each record carries the facts its report prints. `R/OriginReach.java` says whether origin was contacted | `G/BaseAnswers.java`. It builds both port outcomes from the one answer, and it is the one place that turns a cause into the report and the remedy for the operator. `G/GitBaseRefs.java` and `G/ResumeBaseResolution.java` call it |
| `A/port/git/DefaultBranchDiscovery.java` with `baseref.DefaultBranch` | 7 | `R/DefaultBranchRead.java`: `Named(name)`, `NoRemote`, `Undetermined(reason)`, `Unavailable(reason)` | `G/BaseAnswers.java`. It applies the rules of `DefaultBranch` and is the one place a `DefaultBranch` is built |
| `A/port/git/GitVersionRefusedException.java` | | `R/GitVersionVerdict.java`, which exists | `G/GitVersionGate.java` |
| `A/port/git/BranchTipUnavailableException.java`, `CloneRefFormatRefusedException.java` | 56 | `R/Unread.java`, the value of a read that gave no usable answer. The library builds no exception of its own (D19) | `G/GitRefusals.java` |
| `LeftRegisterException` (`NO_ORIGIN`, `BRANCH_AT_ORIGIN`), `BranchLocationUnavailableException` and `GitTaskRepositoryException`, as `LeftRegister.clear` of `refuse-task-with-gone-branch` throws them | | `P/LeftRegisterClearing.java`: `NothingLeft`, `HeadPresent`, `Removed(held)`, `NoOrigin`, `BranchAtOrigin`, `Unanswered(why)`, `Refused(outcome)`. `LeftRegister` throws none of the three any more | `G/LeftRegisterClearings.java`, called by the two creations. The first three cases let the creation go on, and the last four are the port's exceptions |

The reports of a refused base. Today the text and the remedy are composed where git answers:
`new BaseRefusal(` in `G/BaseRefresh.java`, `G/FetchRefusal.java`, `G/TagBaseFetch.java` and
`G/UndeliveredBase.java`. The reports put different facts into their text: the two commits of
a name that is a branch and a tag at origin (`G/BaseRefresh.java:152-159`), the local and the
remote commit of a tag that moved (`G/TagBaseFetch.java`), the kind a pinned base has
(`G/BaseRefresh.java:171-183`), the object and the check of a refused transfer (`FetchRefusal`),
and the two phrases of its caller (`G/UndeliveredBase.java`). An enum cannot carry them, and a
text built in the library would be advice to the factory's operator written by the library.
So each cause is a record with its facts, in git's words and ids, and `BaseAnswers` builds the
text and the remedy from the record in one exhaustive `switch`. Task 1.7 lists the sites and
snapshots every report. Task 10.5 gives each site a record with exactly the facts its text
uses, and task 10.6 moves the text and the remedy to `BaseAnswers` word for word. The snapshot
spec compares the report of every cause with the report before the move.

Each mapper has a spec that maps every member and compares the fields. `BranchLocations` has a
round-trip spec for both directions.

*Rationale:* the port's words keep their 180 using files untouched. The library gets a
vocabulary that names nothing of the factory. The price is one sealed type and one `switch` per
answer.

*Alternatives rejected:* (0) No twin types: leave the answers in `application` and let the
library import them. That is today's direction. (1) Move the types into the library and delete
the application's. It leaves one type per answer and is the strongest alternative. `application`
would then name the library in about 180 files, against the owner's constraint, and the
sibling `single-entry-task-run` builds on these types as words of the port. (2) Give the port
an opaque handle of the library's answer. The application reads the cases of a location to
route a take, so it needs the cases and not a handle. (3) `BaseRefusalCause` as an enum with
git's words beside it. The report of a name that is a branch and a tag names two commits, and
the words of git do not hold them in a form a mapper could read.

**D19. What the library reports, refuses and waits with comes in as parameters.**

*Context:* driven by FR21, FR22, NFR-O1, NFR-R6 and UX4.

Refusals. The exception of an unread ref is `BranchTipUnavailableException` of `application`.
Its two constructors take the name of what was read, the command, and either the ending of a
command that was cut off or the exit code with git's words
(`A/port/git/BranchTipUnavailableException.java:56`, `:69`). Its message holds the name, and
its two accessors `reason()` and `cutOff()` are read by library classes today. Five places of
the library catch it by its class: `G/HostBranchProbe.java:67`, `G/FactoryRegisterRead.java:89`,
`G/WorktreeClosingCommit.java:94`, `G/HarvestAdmission.java:87`, and the holder
`G/PairAnswer.java:25-30`, which keeps the caught exception and reads `cutOff()`. A library
that may not name the class can neither build it nor catch it. So the failure has two forms.

- Inside the library it is a value. `R/Unread.java` is a record of what was read, the command,
  and an ending: cut off with its `Termination`, or exited with its code and git's words. It
  extends the `Unanswered` of `answer-git-questions-once` (its design D2) by the name of what
  was read, and it also serves the reads that ran and found nothing usable: a ref that does
  not exist (`G/VerifiedTip.java:151`, `:163`), an answer of the wrong shape
  (`VerifiedTip.shaped`), a store that cannot be read (`RefLookup.requireReadStore`). A read
  between two library classes answers `Read<T>`, which is the value or an `Unread`.
- At the edge of the library it is the exception of today. `R/Refusals.java` is an interface
  with three methods:
  - `RuntimeException unread(Unread unread)` builds the failure.
  - `String reasonOf(Unread unread)` gives the words of the same failure without the name of
    what was read. It exists for `HeadPosition.Unread`, whose text is `reason()` today
    (`G/HostBranchProbe.java:68`) and stays word for word.
  - `RuntimeException wrongRefBackend(Path clone, String required, UntrustedText reported)`
    builds the failure for a clone on another ref backend. The third parameter is the text git
    printed, of the type the exception takes (`G/FactoryCloneRefFormat.java:64-65`).

  The adapter's one implementation is `G/GitRefusals.java`. It calls the two constructors of
  `BranchTipUnavailableException` with the fields of the `Unread`, and the constructor of
  `CloneRefFormatRefusedException`, exactly as the library classes call them today. So the
  exception that reaches `ClaimedRunFailureDispatch` has the type, the message, the `reason()`
  and the `cutOff()` it has today, and no port method translates anything.

The five catching places stop catching, each by the task that owns it:

| Place | Today | After |
|---|---|---|
| `G/FactoryRegisterRead.java:84-91` | Catches the exception of `shown`, wraps it in `PairAnswer.Unread` | `ShownPair` answers `Read<ShownPair>`. `PairAnswer.Unread` holds the `Unread`, and its `Termination` is read from the ending |
| `G/PairAnswer.java:25-30` | Holds the exception and reads `cutOff()` | Holds the `Unread`. A consumer of the record layer that throws from it asks `GitRefusals` |
| `G/HostBranchProbe.java:67-68` | Catches, builds `HeadPosition.Unread` from `reason()` | Reads the head as `Read<T>` and builds `HeadPosition.Unread` from `reasonOf` |
| `G/WorktreeClosingCommit.java:92-98` | Catches, builds `Outcome.Failed` with `getMessage()` | Reads the pair as `PairAnswer` and builds the evidence from `unread(...).getMessage()` |
| `G/HarvestAdmission.java:85-89` | Catches, answers "unresolved" with `getMessage()` | The same, through `PairAnswer` |

Every other library class that throws the exception today (`GitReadGate`, `RefLookup`,
`HeadRead`, `ShownRef`, `VerifiedTip`, `TagBaseFetch`, `RefreshedTip`, `PairRelation`,
`TaskBranchLocator`, `UndeliveredFetchClassifier`) throws what `Refusals.unread` builds, at
an entry that the record layer calls. The runner seam is built with the `Refusals`, and every
class of the two library layers that refuses asks the seam it is built over. This extends
design D2 of `answer-git-questions-once`, which already hands the first function to the seam.

Observers. A library module writes no line at WARN or ERROR, names no event code, and writes
no line that names a task.

- `R/GitRunEvents.java` has one method per line `GitProcessRunner` writes today with a code: a
  network command timed out, a command was killed, a capture was cut
  (`G/GitProcessRunner.java:387`, `:399`, `:433`). It follows the observer hook of `gitobjects`
  (scenario "The gitobjects observer hook defaults to a no-op"): the default does nothing.
  `G/GitRunEventLog.java` writes the three lines with the codes and facts of today, and reads
  `ShutdownPhase` there.
- `P/PairEvents.java` has one method per line the pair's process classes write with a code,
  with a task id, or that an operator reads: origin's pair was not observed, a move was
  repeated (with the pass and git's words), origin's register is not ahead of the clone's, a
  local line was given up, the register was brought forward, the head was adopted, origin
  carries no register and the branch is fetched alone, the fetched copy was not removed, a
  push of the fence was refused and is sent once more, a left register was removed, the
  tracking ref of a gone branch was removed. `G/PairEventLog.java` writes each with the code,
  the level and the facts of today (`ORIGIN_NOT_OBSERVED`, `REPLICA_RESET_LOST_CAS`,
  `ORIGIN_REGISTER_BELOW_CLONE`, `REPLICA_LOCAL_BRANCH_DISCARDED`, and the lines without a
  code).
- The observer is called at the moment the line is written today, so the order of the lines in
  a log does not change.

Where the task id comes from. The library takes `PairNames`, whose key is the sanitized task
id, and the sanitizing cannot be undone: the branch `gnomish/github-oinsio-gnomish-factory-155`
does not hold the id it was derived from. The lines of today carry the fact `taskId=` with the
id as the tracker gave it (`G/ReplicaPairReconciler.java:138`, `:184`, `:274`,
`G/OriginRegisterArms.java:108`, `G/ParkDeliveryFence.java:104`, `G/TouchpointFetch.java:113`,
`:123`). So the id stays with the adapter:

- `PairEventLog` and `TenureDiscardGrant` are built for one task. They are small values of
  the task id and what they write with, built at the call.
- The adapter passes them into every entry of a process class of the pair, together with the
  names: an entry takes a `PairSite` (the directory, the `PairNames`, the `PairEvents`), and
  the reconcile takes the `DiscardGrant` beside it. This serves the classes that are built per
  call (`ReplicaPairReconciler`) and the classes that live in a holder for the life of the
  process (`TaskBranchLocator` and `TaskBranchAdoption`, each in five holders) alike. No
  library class keeps an observer in a field.
- `FactoryRegisterRefs.site(Path, String taskId)` builds the `PairSite` of the factory, beside
  `names(String taskId)` (D8).

Lines at DEBUG and INFO that carry no code and name no task may stay in the library, through
`slf4j-api`.

Time. `GitInfrastructureRetry` takes a `Pause` in place of `TimeEquipment` (D10).

*Rationale:* a parameter of a type the library declares is visible in a signature, and it is
the one form of dependency a library may have on its user.

*Alternatives rejected:* (0) No mechanism: the library keeps importing the event catalog and the
port's exceptions. (1) A family of exceptions of the library, translated at each port method.
It is what a library usually does, and it is the strongest alternative. Every method of every
port implementation would need the translation, about ten classes, and one missed method ends a
claimed run in the crash arm in place of returning the claim. The function gives the same
result with no place to miss. (2) Let the library write its WARN lines without codes. Every
production WARN of the factory has a code by its log contract, and seven lines would lose
theirs. (3) Two methods of `Refusals` that take a command, an ending and git's words alone,
as the first form of this decision had them. The name of what was read is the first argument
of both constructors and part of the message, and three kinds of refusal are no unanswered
question at all, so the exception of today could not be built. (4) Let the library catch a
`RuntimeException` and ask the function whether it is a refusal. The five places would keep
their shape. A read whose failure is caught by its own caller is a value by its use, and
`answer-git-questions-once` already made it one below these places. (5) Print the key of the
refs in place of the task id. Two lines of one task would then name it differently, and a
search of the log by the tracker's id would miss the lines of the library (UX4).

**D20. The order of the tasks follows the types, and every task leaves the build green.**

*Context:* driven by NFR-R5, G6 and the owner's decision of 2026-12-24. A review of the first
task list found that an implementer who sees one task stops at the first task that writes
code of the model: the tasks followed the order of the sections of this design, and a type was
moved into the clean package before the types it is made of existed.

The order is derived from what each new type needs:

- `CommitRelation` and `PairStanding` need only `CommitGraph`. They come first.
- `PairReading` holds a `PairStanding`, so the reading moves into `P` together with the change
  of its third field from `TipRelation`, in one task.
- `RangeVerdict`, `RangeInspection` and `Inspected` need nothing of the pair. `JudgedRange`
  needs them and the reading.
- `PairMove` needs the standing, the relation and `JudgedRange`. The writer needs `PairMove`
  and `RefTransaction` in `gitobjects`. `PairRetry` needs the writer.
- Each writer of today is then moved onto the model once, by a task of its own, to the one
  writer and to its way of repetition at the same time.
- The delivery needs `PairNames` and nothing of the writer.
- The refusals, the observers and the answers need the model to be in place, because they
  empty classes the earlier phases reshaped.
- The package moves need an empty list of factory imports. The modules need the packages.

| Phase | Task group | What it does | The gate at its end |
|---|---|---|---|
| 0 | 0 | Reads the code the earlier changes left and corrects these artifacts | A report, the delta of `git/git-answers` written, and both validations of the artifacts green |
| 1 | 1 | Measurements and red specs | Every spec of the group is green, or pending with the task that makes it pass named. No production file changed |
| 2 | 2 | The gates: the inventory of the architecture specs, the owner of the roots, `GitScanCoverageSpec`, `GitLayerBoundarySpec` with its lists and records | Both new specs are green on unchanged production code, and every spec that walks the git code reads as many files as before |
| 3 | 3 | The two packages, the namespaces and the names | `gittransfer` holds no namespace of the factory |
| 4 | 4 | One relation and one standing | No class of a library layer imports `TipRelation`, and `DivergenceOutcome` is gone |
| 5 | 5 | One verdict of a range | `AdmittedRange` and `JudgedRange.Judgement` are gone |
| 6 | 6 | One writer and one rule of repetition | `"update-ref"` is spelled in one production file, the old `FactoryRegister` is gone, and the pending specs of the writer and of the repetition pass |
| 7 | 7 | The delivery | `new ClosingPush(` is spelled in one file, and the pending spec of the fence passes |
| 8 | 8 | The small owners and the two conditional fixes | Each pending spec of phase 1 that is left passes, or its part of the work is recorded as refuted |
| 9 | 9 | The refusals, the observers, the parameters | No class of a library layer imports the two exceptions, the event catalog or `logtext` |
| 10 | 10 | The library's answers and the mappers | `factory-imports.txt` is empty |
| 11 | 11 | The package moves, layer by layer | `upward-references.txt` is empty, the flat package holds the record layer alone, and `GitScanCoverageSpec` is green |
| 12 | 12 | The module split | The layering gate and `pitestVerifyAllKilled` are green for `:gitrun` and for `:gitpair` |
| 13 | 13 | The records: registry, glossary, ADRs, guide | The registry spec is green |
| 14 | 14 | Integration | The root `check` |

Rules of the tasks:

- After every task every touched module compiles, the specs the task names are green, and
  Spotless is clean. Every task names the specs that prove it.
- The gate of a phase is its last task. It runs the compile of every module, the specs the
  phase changed, `:bootstrap:test --tests '*architecture*'`, and states the condition of the
  table above with the grep or the spec that shows it. The root `check` with mutation testing
  of the branch runs once, in phase 14, by `.claude/rules/verification-scope.md`.
- A task that removes a member, a class or an old form is placed after the task that moves its
  last caller, and it starts with the grep that shows that no caller is left.
- A red spec that is written before its fix carries `@PendingFeature`, with a comment that
  names the task that makes it pass. That task removes the mark. A pending feature that passes
  fails the build, so a mark cannot stay by accident.
- No task makes a list longer. A task that cannot finish without a new factory import or a new
  upward reference stops, and the design is corrected through `/opsx:update`.
- Phases 3 to 10 change behaviour and keep every process class of today in its package. The
  only files that enter `P` or `gitobjects` in those phases are the value types the model is
  made of, each in the task that gives it its new shape: the reading with the registered
  commit (task 4.2), the judged range (task 5.2) and `RefTransaction` (task 6.1). Phases 11
  and 12 move files and change no behaviour: a task of those phases edits a package line,
  imports, visibility, build files and the paths in the architecture specs, and nothing else.
- A move task takes a batch of classes, moves the tests that follow the rule of D17 with them,
  brings the architecture specs that name a file of the batch to the new path in the same
  task (D21), and ends with its grep: no file of the batch remains under the old path, and no
  import of the old name remains in any module.
- Phases 11 and 12 run without interruption by another change that edits `adapters/git`.

*Rationale:* a task that an implementer can finish alone needs every type it names to exist
and every caller it leaves to compile. The gate exists before the first import is removed, so
no phase can pay back what an earlier one earned. Behaviour changes and moves are apart, so
each can be reviewed.

*Alternatives rejected:* (0) No phases: one list of tasks. A red build in the middle of 170
moved classes cannot be traced to a task. (1) Moves first, then the model. The model's types
would be written into packages that still import the factory, and the gate would have nothing
to hold. (2) Module split before the package moves. A module cannot be cut out of a package
whose classes still name each other across the cut. (3) The order of the sections of this
design: the writer, the repetition, the relation, the verdict. It was the first order. The
reading cannot enter the clean package before the standing exists, and the move cannot be
written before the judged range lies beside it. (4) Wrappers: the old methods of
`FactoryRegister` stay as wrappers over the new writer, and are deleted when the callers
moved. The old methods take a task id, a `RegisterReading` and types of `application`, which
the clean package may not name, so the wrappers could not lie beside the new writer. The old
class stays whole in its place until its last caller left, which needs no wrapper.

**D21. The architecture specs see the git code wherever it lies.**

*Context:* driven by FR26, G3, M13 and NFR-R5. The worst outcome of the moves is a gate that
stays green and checks less.

The measure, on the working copy of 2026-12-24. Of the 194 files in `BT`, 59 name the git
adapter by a path or by its package. 21 of them name files of the two library layers by name,
for example the owner lists of `FactoryRegisterOwnerSpec`, `PairReadBoundarySpec` and
`GitLaunchBoundarySpec`. 42 spell a source directory and walk it: 19 times the package
directory `adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git/`, 8 times
`adapters/git/src/main/`, and the test directory. A spec that walks the package directory
stops seeing a class at the moment the class gets another package, which is phase 3 for the
new types and phase 11 for the moved ones. A spec that walks the module stops seeing it at
the module split. Neither turns red.

The mechanism has three parts, all written in phase 2, before any class exists outside the
flat package.

- An inventory. `bootstrap/src/test/resources/git-layers/scan-inventory.txt` has one line for
  every file of `BT` that names the git adapter: the spec, what it scans today (named files,
  the package directory, the module's main sources, the test sources), and what it must scan
  after the moves (the whole git code, or the record layer alone with the reason).
- One owner of the roots. `GitSourceRoots`, a helper in the test sources of `bootstrap` beside
  `RepoSourceTree`, answers the production files and the test files of the git code. Its roots
  are the source directories of `adapters/git` now, and of `gitrun` and `gitpair` from the
  tasks that create the modules. Every spec that the inventory marks "the whole git code"
  takes its files from it. A spec about the record layer alone takes them from its second
  method, which answers the files of the package `adapter.git`.
- A gate over the gates. `BT/GitScanCoverageSpec.groovy` fails the build in four cases:
  1. A production class or a test whose package is `adapter.git`, `gitrun` or `gitpair`, found
     by a walk of the whole repository through `RepoSourceTree`, lies outside the roots. The
     failure names the file. This is what shows a module the owner does not know yet.
  2. A file of `BT` other than the owner spells the path of a source directory of the git
     code, and the inventory does not list it as a spec that names files. The failure names
     the spec and the path. This is what shows a new spec that walks on its own.
  3. A file of `BT` names a source file of the git code by a path where no file lies. The
     failure names the spec and the path. This is what shows a list that was not brought to
     a moved file. The seeded paths of the specs' own intruders are listed in the inventory.
  4. The inventory and the files of `BT` that name the git adapter are not the same set.

  It carries a seeded intruder for each case.

What a move task does. It reads the inventory, brings each spec that names a file of its batch
to the new path, and runs `:bootstrap:test --tests '*architecture*'`. Case 3 fails for a path
it missed. It reports the number of files `GitSourceRoots` answers before and after the task:
a move changes neither number. The tasks that create a module add its two directories to the
owner, and case 1 is red until they do. They also place one seeded offender in the new module
for the walking specs, through the fixture each spec already uses for its intruder, and report
that every spec of the inventory read it.

Three specs are named beside the inventory because the moves change what they hold and not
only where it lies: `GitLaunchBoundarySpec` gains `O/GitDirectory.java` as a launcher of git
(D13), `LayerReachSpec` gains the two packages (D9), and `GitTransferConstructionBoundarySpec`
gains `GitOriginLink` as the one caller of the push with a lease (D7).

*Rationale:* the specs differ in what they check and agree in where they look. One owner of
"where" turns 42 edits per move into none, and a gate over the gates makes a forgotten root a
red build with a file name in it.

*Alternatives rejected:* (0) No mechanism: each move task edits the paths of the specs it
knows. A spec nobody thought of stays green and reads fewer files, which no build shows. (1)
A committed count of the files each spec reads, compared for equality. It shows a fall. It
also fails on every class any change adds to the git adapter, in 42 places. It is the
strongest alternative, because it needs no helper. (2) Replace the walking specs by ArchUnit
rules over packages. They read comments, literals and the text of sources, which ArchUnit
does not see. (3) Edit all paths once, at the end of each move phase. The specs are red or
blind between the first move and that edit, and the task in between is told to run only one
spec.

**D22. No fetch writes the register of a clone, if the measurement confirms the roll-back.**

*Context:* driven by FR25, FR2, NFR-S2 and Q3 of the proposal. The decision is conditional:
task 1.6 measures first, and a refuted measurement removes this decision, its requirement and
tasks 8.5 and 8.6.

What the code does. `G/TaskBranchLocator.java:111` asks whether the clone holds a head of the
task. When it holds none, `:119` runs the touchpoint fetch with `Landing.IN_PLACE`, whose
refspec is forced onto the register itself (`G/FactoryRegisterRefs.java:49-52`,
`G/TouchpointFetch.java:93-95`). The two are separate git commands. `CloneMutationLock` is a
lock of one process and does not span them, and a ref transaction takes no lock of the
factory. The locator runs without a claim from `G/BranchStateReader.java:85` (`status`), from
`G/UsageHistoryWalker.java:96` (`usage`) and from `G/DeliveredBranchReader.java:137` (the
claimless cleanup). A take of the same task by another process creates the head
(`FactoryRegister.createHead`) and at once writes a lifecycle commit, which moves the
register. If both fall between the check and the end of the fetch, the fetch sets the register
back to origin's value. The factory's own commit then lies above the register, and in the
container tier the next close inspects it as a gnome range.

The fix:

- `TouchpointFetch` always lands origin's register in its tracking copy. `Landing` and
  `FactoryRegisterRefs.fetchedInPlace` are deleted.
- The locator then brings the register of a clone without a head to the observed one by a
  transition of the state table, `PairMove.registerCopied`: verify that the head is absent, and
  set the register to the observed commit under the value the locator read, or create it when
  the clone holds none. When the clone's register already is the observed one, no transaction
  is sent. When origin carried no register, nothing is written, as today.
- The move is applied through `PairRetry.rebuilt`, whose pass is the locate. A head that
  appeared makes the verification fail, the move answers a lost race, and the next pass finds
  the head and answers `Local`.
- The row joins the state table of D2: "Absent | Register copied from origin | The clone holds
  no head, and origin's pair was observed with a register | Verify the head absent, set the
  register to the observed one under the value read | Absent". The exemption "The register
  landed in place by the touchpoint fetch" is deleted, so every write of a register in a clone
  is then a transition of the one writer.

What stays. After a touchpoint the clone holds what it holds today: the register in place and
its copy in the tracking name. So the readers that take the register of a clone without a head
with no fetch (`G/TaskBranchLister.java`), the adoption, which verifies that the clone's
register is the observed one (requirement "An adoption holds the register it observed" of
`fix-torn-pair-read`), and the stable scenario "A third party's fetch brings the branch
without its register" all stand as they are written.

The rule "the register moves forward". A clone without a head holds a copy of origin's
register, and a copy follows origin whatever the relation of the two commits: after a restart
on another instance origin's new register does not descend from the old copy. The forced fetch
does that today outside the rule, as git's own write. As a ref transaction of the factory it
is a named exception. So when task 1.6 is red, the same `/opsx:update` that confirms this
decision adds the third exception to the sentence of the requirement "The register moves
forward under its own expected value", in these words: "and the copy of origin's observed
register into a clone that holds no local branch of the task". Until then the delta of this
change keeps the sentence of the two exceptions as `refuse-task-with-gone-branch` wrote it.

The cost: one `update-ref` more for a touchpoint of a clone without a head whose register
differs from origin's (NFR-P1). The read of the clone's pair that the move stands on replaces
the presence check of `:111`, so no read is added.

*Alternatives rejected:* (0) No fix: leave the exemption and record the measurement. A
`gnomish status` at the wrong moment would then make a factory commit look like the gnome's,
in the tier where the register is the trust anchor. (1) Land only the tracking copy, and let
the adoption bring the register forward in its own transaction. It adds no process, and it is
the strongest alternative. A clone without a head would then hold no register in place at all,
so `TaskBranchLister`, which reads with no fetch, would classify every branch it lists as
unregistered, the adoption's requirement and the scenario of the third party's fetch would
both need a new text, and every reader in a clone without a head would have to take the
register from the tracking copy. (2) One lock of the factory around the check and the fetch.
The other process is another `gnomish` and may be on another machine's working copy of the
same clone only by a shared file system, and a lock file adds a durable step. (3) Fetch
unforced in place. A register that origin replaced after a restart would then never reach the
clone.

## Risks / Trade-offs

- [The change is far larger than one initiative.] The owner decided it on 2026-12-24. → D20:
  fifteen phases, each with a gate, each task sized for one implementer who sees that task
  alone. The lists of D9 hold the direction from phase 2.
- [The branch lives long.] Every change that lands on `main` in the meantime and edits
  `adapters/git` conflicts with the moves. → The order below. Phases 11 and 12 come last and
  run without interruption. A change that lands in between is absorbed by a rebase before
  phase 11, and the three lists fail on whatever it added.
- [Other changes edit the same classes.] → This change starts after `fix-torn-pair-read`,
  `answer-git-questions-once`, `refuse-task-with-gone-branch`, `own-sandbox-box`,
  `answer-tracker-calls-once`, `unify-run-ending`, `single-entry-task-run` and
  `drive-task-run-over-medium` are archived. Task 0.4 stops the work only for one of these
  eight that is not archived. `model-task-coordination` and `unify-reports` are written and
  start after this change is archived.
- [Eight more active changes edit a file under `adapters/git`.] They are
  `add-subprocess-access-log`, `rename-tracker-token`, `add-claim-return`,
  `add-signal-transitions`, `add-stage-iteration`, `add-vault-secrets-provider`,
  `parallelize-nightly-mutation-run` and `require-operator-grant-for-law-secrets`. None names
  this change. → None blocks the start. Each lands before phase 11 starts or after this change
  is archived. Task 0.4 lists them, and task 11.1 checks again that none is in flight. One
  that lands in between is caught by the lists: a new class without a layer and a new factory
  import in a library class both fail `GitLayerBoundarySpec`.
- [`add-subprocess-access-log` brings `logtext` into `GitProcessRunner`.] The library may not
  depend on `logtext`. → D10: the record of a launch is reported through `GitRunEvents`,
  whichever of the two changes lands first.
- [The consequences are derived from the code and were not reproduced.] → Task group 1 writes
  a red spec for each before its fix. A consequence the spec refutes ends that part of the
  work, and the task records the measurement.
- [The artifacts are written against code that eight changes edit first, one of them not yet
  written.] → Task group 0 reads the files of D16 again, compares the signatures quoted in D3,
  and corrects the artifacts through `/opsx:update` before any code is written. Task 2.7 counts
  the imports again.
- [A requirement of a sibling is modified, and its capability does not exist yet.] → D4 holds
  the text of the delta, and task 0.5 writes it before any code.
- [The size of list 3 is not known.] The imports were counted. The upward references were not.
  → Task 2.8 measures them before any code is written. A reference no rule of D10 resolves
  stops the work.
- [An architecture spec keeps its green and loses its sight.] → D21: one owner of the roots and
  a spec that fails on a class outside them.
- [A mutant of a moved class survives because its killing spec stayed behind.] → D17: the rule
  of which specs move, a report of the specs that stay in every move task, the first mutation
  run by module in tasks 12.2 and 12.4, and task 12.6 for what survives.
- [The reports of a refused base are rebuilt from causes.] A text may change by accident. → A
  spec compares every report with the report before the move.
- [111 package-private types become public where they cross a package.] The surface of the
  library grows. → Phase 11 makes public only what the compiler asks for, and each task reports
  the count.
- [A lifecycle write is now tried up to three times on a ref store that stays locked.] → Each
  try is one `update-ref` with git's own wait. The failure after the third carries git's words.
- [An external check polls after a cut-off push that origin confirms.] This changes what the
  operator sees. → It is the fence the glossary defines, and the park already behaves so.
- [The record layer gains mappers and observers: about twelve small classes.] → Each mapper is
  an exhaustive `switch` over a sealed type. That is the price of the boundary.
- [Two files build a ref transaction over a task branch between two tasks of phase 6.] → The
  list of the owner gate holds both, each line with the task that removes it, and the gate of
  phase 6 asserts one file.
- [The push form with two leases awaits the owner's confirmation in
  `refuse-task-with-gone-branch`.] → This change gives it one sender and decides nothing of
  it. If the owner refuses, that change drops the form, and the replacing step of D7 is
  removed through `/opsx:update` in task 0.3.
- [The fix of D22 adds a named exception to "the register moves forward".] → It is written
  only when task 1.6 is red, and D22 holds the sentence.

## Migration Plan

No data, file or wire format changes. The refs of every task keep their names. The change
lands in the order of the phases of D20, and each task leaves the modules compiling and its
specs green. Rollback is a revert of the change. A revert of phases 11 and 12 alone is
possible, because they change no behaviour.

## Open Questions

None beyond Q1, Q2 and Q3 of the proposal, which task group 1 answers by measurement.
