# Design: drive-task-run-over-medium

Path prefixes: `D` = `domain/src/main/java/com/github/oinsio/gnomish/domain`,
`A` = `application/src/main/java/com/github/oinsio/gnomish/app`,
`AG` = `adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git`,
`AD` = `adapters/src/main/java/com/github/oinsio/gnomish/adapter`,
`AA` = `adapters/agent/src/main/java/com/github/oinsio/gnomish/adapter/agent`,
`SD` = `sandbox/docker/src/main/java/com/github/oinsio/gnomish/sandbox`,
`B` = `bootstrap/src/main/java/com/github/oinsio/gnomish/app`,
`BT` = `bootstrap/src/test/groovy/com/github/oinsio/gnomish`.

Line numbers are those of the working copy of 2026-12-24, before the seven siblings this change
follows. Task group 0 reads the code again and corrects this design through `/opsx:update`.
The places that name `HostResumeMechanics`, `ContainerRunSupport`, `SandboxRunSupport`,
`ContainerTipReader` and `TakeFreshClaim` were read again on 2026-12-24 after task 7.4a of
`fix-torn-pair-read`, which gave both media one read of `task.json` and `state.json`
(`readRecordedTask`, which answers a `RecordedTask`).

## Context

See `proposal.md`, "Why", for the fault. This change is the second half of
`single-entry-task-run`, cut there as its non-goal NG1. That sibling did the opening of a run:
one loading, one operation that opens a branch for a resume, one value for an opened run
(`OpenedRun<M>`, its design D7 and D8). This change is the drive and the closing. It replaces
the type parameter `M` by a port.

### The six sequences, read line by line

All six do the same nine things: describe the law in the medium, assemble the engine's ports,
wrap the round persistence, run the engine, look for a revoked claim, stop what executes,
record the ending, write the tracker, and settle what the medium holds. The table lists where
they differ. "Read" means by reading the code. Task 1.9 replaces this table by a measured one.

| # | Step | `run` host fresh and resume (`A/GitModeRunner.java:130-172`, `A/GitResumeContinuation.java:149-193`) | `run` box (`A/ContainerTerminalDrive.java:67-121`) | `take` host (`A/TakeEngineExecution.java:118-199`) | `take` box (`A/TakeContainerEngineExecution.java:123-181`) | `run` in place (`B/ManualRunDrive.java:122-163`) |
|---|---|---|---|---|---|---|
| 1 | Where the law is described | the worktree | the box of the stage, or no stage | the worktree | the box of the stage, or no stage | the `--dir` workspace |
| 2 | A refused description | throws | stops the box, reconciles origin, throws (`:80-85`) | parks the task (`:147-149`) | stops the box, reconciles origin, parks (`:138-141`) | throws |
| 3 | Round equipment | the host push decoration and a round cell (`:140`) | the sandbox pieces (`:87`) | as the host `run` | as the box `run` | none |
| 4 | Decision log | the repository, no advisory note | the repository, no note | the repository, the tracker note | the repository, the tracker note | lifecycle events in memory |
| 5 | Round persistence | plain | plain | wrapped by the revocation check (`:134-135`) | wrapped (`:131-132`) | the in-place persistence |
| 6 | How the engine runs | the outcome loop | the outcome loop | the engine | the engine | the outcome loop |
| 7 | A revoked claim | none | none | `RevocationHandler` (`:154-164`) | inline (`:150-159`) | none |
| 8 | Abort | record, reconcile, worktree disposal by outcome, rethrow (`:147-155`) | record, then stop the box, reconcile, rethrow (`:98-110`) | record, reconcile, disposal by outcome, then the abort protocol (`:170-172`) | record, then stop, reconcile, then the abort protocol (`:192-195`) | nothing recorded, rethrow |
| 9 | Park | record with no owed write, no reconcile, no fence, throw (`:171-172`) | record with no owed write, then stop the box, reconcile, throw (`:112-114`, `:131-137`) | record with an owed write, fence, tracker, receipt (`:180-187`) | stop the box, reconcile, then record with an owed write, no fence, tracker, receipt (`:161`, `:171-176`) | nothing recorded, throw |
| 10 | Completion | read the progress back, record, reconcile, cleanup commit, worktree disposal (`:158-167`) | read the progress back, dispose the box, record, reconcile, cleanup commit (`:116-120`) | record the engine's progress, reconcile, tracker, cleanup behind the receipt (`:192-195`) | dispose the box, record the engine's progress, reconcile, tracker, cleanup behind the receipt (`:161`, `:177-179`) | nothing recorded |
| 11 | A failure out of the engine | nothing | stop the box, reconcile (`:105-109`) | nothing | nothing in this class; the failure dispatch of the slot handles it | nothing |

### The writers around them

- The terminal write: `A/GitOutcomeRecorder.java:77-82`, `:112-115` on the host, with ten call
  sites (`A/HostResumeMechanics.java:79-80`, `A/TakeEngineExecution.java:171`, `:182`, `:193`,
  `A/GitModeRunner.java:152`, `:166`, `:171`, `A/GitResumeContinuation.java:175`, `:187`,
  `:191`). `B/ContainerRunTermination.java:92-150` in a box, reached through eight methods of
  `B/ContainerRunSupport.java:149-181`.
- The revocation: `A/take/RevocationHandler.java:78-90`, built at
  `A/TakeEngineExecution.java:157`, and `A/TakeContainerEngineExecution.java:150-159`.
- The closing order of git steps: `A/GitOutcomeRecorder.java:112-115`,
  `A/TakeEngineExecution.java:181-183`, `A/HostResumeMechanics.java:78-81`,
  `A/TakeLoadedBranchRoutes.java:129`, and `B/ContainerRunTermination.java:96-97`, `:163-177`.
- The touchpoint name: `"terminal-boundary"` at `A/GitOutcomeRecorder.java:114` and
  `B/ContainerRunTermination.java:38`. The three literals `"resume-start"` are gone after
  `single-entry-task-run`.

### One finding of `fix-torn-pair-read` that belongs to the medium

Task 7.3 of `fix-torn-pair-read` measured a loss and recorded it as its NG13, with this change
as the pickup. A host write builds its tree from the worktree's index after `git add -A`
(`AG/GitTaskRepository.java`, `AG/GitAttemptPersistence.java`, `AG/WorktreeSnapshot.java`,
`AG/WorktreeSalvage.java`). The worktree's `HEAD` is the task branch by name. When a writer on
bare objects moves the branch, `HEAD` follows the name and the files and the index stay. The
next host write then stages the reverse of the foreign commit, and a file that commit added
leaves the branch without a word. `AG/WorktreeSalvage.java:79-82` reads the same difference as
"leftovers" and would commit it as a salvage. Only `ReplicaPairReconciler` brings a worktree to
a moved tip, through `AG/WorktreeResync.java`. Whether two media can run one task in one clone
under the stable requirements was not verified. Decision D13 takes it up.

A second reading on 2026-12-24 corrected that picture. The host itself moves the pair past its
worktree in every round with a pending verification (`AG/GitAttemptPersistence.java:153-160`
through `AG/HostPendingCommit.java`), and at the cleanup (`AG/GitTaskRepository.java:210-221`).
Those writers change only paths the factory owns, and every host write restores those paths
from the registered commit before it stages (`AG/EnvelopeRestore.java:72-86`). So "the branch
moved past the worktree" is not the fault. The fault is content outside the factory-owned paths
that reached the record past the worktree. D13 is stated in those terms.

## Goals / Non-Goals

Goals and non-goals are those of the proposal. Two boundaries of this design: it moves an
order of steps only where the proposal declares it, and it adds no type of git to `domain` or
`application`.

## Domain model

The bounded context is the task run. The drive is an application service: it orders the calls
of ports around the one call of the engine, and it decides no transition of the task run. The
task run aggregate (`D/engine/TaskRun.java`) and the run ending (`D/engine/RunEnding.java`)
keep their rules.

| Concept | Pattern | Why | Type |
|---|---|---|---|
| Task run drive | Application service | The order from an opened run to its recorded ending belongs to no single object. | new `A/run/TaskRunDrive.java` |
| Execution medium | Port | Where a run lives and executes. The three media differ in mechanics and share every rule. | new `A/port/run/ExecutionMedium.java` |
| Claim terms | Value object | Whether the run holds a claim, and what follows from it. Two runs with the same terms are driven alike. | new `A/run/ClaimTerms.java` |
| Run closing | Port | "Close the run with this ending." The order of git steps is the adapter's. | new `A/port/git/RunClosing.java` |
| Touchpoint | Value object | The two points where replication is reconciled. A closed set. | new `AG/Touchpoint.java` |
| Round equipment | Value object | What a medium gives the rounds of a run. | new `A/port/run/RoundEquipment.java` |
| Run result | Value object | How a driven run ended, with what a report needs. Built on `RunEnding`. | new `A/run/RunResult.java` |
| Binding result | Value object | A base or a law was bound, or the take ended before a run. | new `A/take/Binding.java` |
| Revocation | Application service | Ending a claim another instance took. It belongs to no medium. | `A/take/RevocationHandler.java`, exists |
| Worktree stand | Value object | The registered commit whose content outside the factory-owned paths a worktree is known to hold. | new `AG/WorktreeStand.java` |

Events and commands, in the words the scenarios use: "the run was driven", "the run ended"
(with its ending), "the ending was recorded", "the park was fenced", "the claim was revoked",
"the medium was released", "close the run" (the command).

The drive has no states of its own. Its order is the table of D1. The box keeps its state
table (ADR 0021, and the rows of `own-sandbox-box`). The worktree stand has one question with
four answers in a fixed order, and D13 holds its table.

Every new term goes into `docs/glossary.md` (D15, task 10.1).

## Decisions

**D1. One service holds the order from an opened run to its recorded ending.**

*Context:* driven by FR1, FR2, FR4, FR11, FR13, G1 and U1.

`A/run/TaskRunDrive.java` has one entry:
`RunResult drive(DriveRequest request)`. `DriveRequest` is a record of five parts: the run
order (`RunOrder`), the task run to continue (`TaskRun`), the opened law (`OpenedLaw`), the
medium (`ExecutionMedium`) and the claim terms (`ClaimTerms`). The interrupted verification a
resume found travels inside the medium, which was opened with it (D2).

The order, with the owner of each step:

| # | Step | Owner | What differs |
|---|---|---|---|
| 1 | Describe the law in the medium | `RunAssembly.describe` over `medium.describePlace(position)` | the place (D2) |
| 2 | A refused description: `medium.keep()`, answer `RunResult.Undescribed` | the drive | nothing. The caller reports it. |
| 3 | Assemble the engine's ports over `medium.rounds()`, `medium.lifecycle()` and `claim.guard(medium.persistence())` | the drive | the equipment (D3), the claim (D1) |
| 4 | Run the engine once through `claim.loop()` | the caller's loop | NG8 of the proposal |
| 5 | Any failure out of step 4: `claim.onEngineFailure(medium)`, rethrow | the claim terms | without a claim the medium is kept; under a claim it is left as it is (the table of claim terms) |
| 6 | A revoked claim: the one handler (D5), answer `RunResult` with the ending `Revoked`. The medium is neither stopped nor released. | the drive | the salvage (D2) |
| 7 | `medium.quiesce(ending)`: nothing of the task executes any more | the medium | D2 |
| 8 | `medium.closing().close(run, claim.kind())`: the ending is recorded and delivered | the task-git adapter (D4) | nothing |
| 9 | The tracker protocol of the claim, with its receipt | `claim.protocol()` | the claim |
| 10 | After a completion only, and last: the cleanup commit, then `medium.release()` | the protocol of step 9 | without a claim the protocol does both at once; under a claim `DeliveredCleanup.over(medium)` does both behind the confirmed finish |

Step 10 is no call of the drive. The drive ends with step 9, and the protocol of the claim
reaches the cleanup with the ending that step 9 produced, never with the ending of the engine.
So a finish that did not land releases nothing, and a park that became an owed park keeps the
worktree. Under a claim the removal of the workspace has one owner, `A/DeliveredCleanup.java`,
which today is reached from `A/TakeEngineExecution.java:192-195` and holds the order "the
cleanup commit, then the disposal" (`A/DeliveredCleanup.java:46-48`, `:128-145`). No other
class calls `release()` for a claimed run. Without a claim the protocol keeps the two steps of
`A/GitOutcomeRecorder.java:76-82`: the cleanup commit and the removal, at once. It does not go
through `DeliveredCleanup`, because that class reads the shape of the tip first and writes an
INFO line of its own, and a manual run has neither today. No ending but a completion removes a
worktree today, and none does after this change.

An abort that the outcome loop throws (`AbortedException` with its outcome) and an abort the
engine returns are one ending. The drive catches the exception at step 4, takes the outcome
and goes on at step 6. The caller of `run` throws the same exception again from the result,
so its exit code and its line do not change.

`ClaimTerms` is a sealed type with two members. It carries every difference between callers
that is a rule:

| Term | `Unclaimed` (`run`, `run --resume`) | `Claimed` (`take`, the `serve` slot) |
|---|---|---|
| The loop | the outcome loop, with the console and the return path | the engine |
| The guard of the round persistence | none | `RevocationCheckingAttemptPersistence` with the order, the loss flag and the tenure book |
| The advisory note of the decision log | none | the tracker's note |
| The credential names to scrub | none | the tracker adapter's |
| The kind of the closing | a park owes no tracker write and is not fenced | every ending owes a tracker write, and a park is fenced |
| The protocol of step 9 | a completion is cleaned up at once; nothing else | the slot's outcome dispatch: the guarded park, the finish, the abort protocol, each with its receipt; the cleanup behind the confirmed finish |
| A failure out of the engine (`onEngineFailure`) | `medium.keep()`: a box is stopped and kept, as `A/ContainerTerminalDrive.java:105-109` does today | nothing: the box is left as the failure found it, and the lifecycle sweep stops it once the tenure has ended |
| A revoked claim | not reachable | the one handler; the box is left as the claim loss found it |

The last two rows are today's behaviour, kept. They are stable scenarios: "Revoked sandboxed
task keeps a stopped environment" of `tracker/tracker-take` says the environment is "neither
stopped nor disposed by the run", and "A run that ends without settling its box" of
`sandbox/sandbox-lifecycle` names an exception and a revocation as the cases the sweep settles.
The reason holds. A manual run has no tenure and no sweep, so nobody else would stop its box.
A claimed run has both, and a stop in its failure arm would call docker where docker may be
the failure, and could change the class of the failure the slot reports. The first draft of
this design stopped the box in both cases without declaring it. That is withdrawn: this change
alters neither scenario.

A refused description (step 2) keeps the medium under both claim terms, as today
(`A/ContainerTerminalDrive.java:80-85`, `A/TakeContainerEngineExecution.java:138-141`). What
goes is the reconcile that today's keep carries (row 6 of the proposal).

The transitions the dispatch takes (`A/take/ParkTransition.java`,
`A/take/FinishTransition.java`, `A/take/TerminalTransitions.java`) keep their types. The drive
builds them once, from `RunClosing` and the one delivered cleanup, where
`A/TakeEngineExecution.java:180-195` and `A/TakeContainerEngineExecution.java:171-179` each
build them today.

How a caller reports is no part of the drive. `run` turns the result into its exceptions
(`RunParkedException`, `AbortedException`, `PipelineLoadFailedException`), which carry the
exit codes of `unify-run-ending`. `take` turns it into a `TakeResult` (D8). The refused
description is the one place where the two do different work: `run` fails as an invalid law
fails, and `take` parks through `TaskTierLaw.parkUndescribed`.

Callers after this change:

| Caller | Class | Medium |
|---|---|---|
| `run`, a new task | `A/ManualFreshRun.java` (new, replaces `GitModeRunner` and `ContainerGitModeRunner`) | host worktree or box |
| `run --resume` | `A/ManualResume.java` (new, replaces `GitResumeContinuation` and `ContainerResumeOutcomes`) | host worktree or box |
| `run` in place | `A/ManualFreshRun.java`, with the in-place medium | in place |
| `take`, a fresh claim | `A/TakeFreshClaim.java` | host worktree or box |
| `take`, a resume | `A/TakeResumeRunner.java` | host worktree or box |
| the `serve` slot | through the two classes of `take` | host worktree or box |

*Rationale:* the six sequences agree on the nine steps and disagree only where the tables of
this design say. One class with the order makes a missed place impossible.

*Alternatives rejected:* (0) No service: keep the six and declare them pairs. The differences
of the proposal's table arose under exactly that rule, with markers at both ends. (1) One
template class with a subclass for each medium and each command. It is the strongest
alternative, because each subclass is small and nothing is passed in. It is rejected because
the two axes multiply: three media and two claims give six subclasses again, and a hook that
one subclass overrides is a difference nobody lists. (2) Two services, one for `run` and one
for `take`, over the medium. The boundary order would exist twice, and the difference of row 9
of the context table (a fence or none) would be free to drift again. (3) The drive in
`domain`. It calls ports of `application` (the task-git port, the tracker), and the order is
about durable steps, not about a transition of the task run.

**D2. The execution medium is a port with three implementations, and it carries only what
differs.**

*Context:* driven by FR3, FR11, FR13, FR15, G2 and U4.

`A/port/run/ExecutionMedium.java`. Every row of the context table that is "the place" or "the
mechanics" becomes an operation. Every other row is a claim term (D1) or is removed (D9).

| Operation | In place | Host worktree | Box | Why it differs |
|---|---|---|---|---|
| `lifecycle()` | lifecycle events in memory | the repository over the registered clone | the bare-object repository, pushed best effort | where the record of the run lives |
| `persistence()` | the in-place persistence | the attempt persistence at the worktree | the persistence of the box rounds | where a round is committed |
| `workspace()` | the `--dir` directory | the worktree | the workspace of the recorded attempt commit | where the gnome works |
| `describePlace(Position)` | the `--dir` directory | the worktree | the box of the stage, or no stage | where the executors are asked |
| `rounds()` | no equipment | the host push decoration and the round cell | the sandbox pieces | D3 |
| `closing()` | a closing that records nothing | the closing over the clone | the closing over the clone | an in-place run has no branch |
| `quiesce(RunEnding)` | nothing | nothing | a completion disposes the round box; every other ending stops it and keeps it | only a box executes after the engine returned |
| `keep()` | nothing | nothing | stop the box and keep it | the same |
| `settleRevoked()` | not reachable: no claim | the leftovers of the worktree, by `NoSalvageOverVerification.onHost`, then the best-effort push | the leftovers of the live box, by `NoSalvageOverVerification.inLiveBox`, then the best-effort push. The box is not stopped. | the salvage mechanics |
| `release()` | nothing | the worktree is removed | what the box run still holds for the task is disposed, as `DeliveredCleanup.container` does today (`A/DeliveredCleanup.java:99`) | what a delivered task leaves behind |

`keep()` has two callers: the drive at a refused description, and the claim terms of a run
without a claim at a failure out of the engine (D1). `release()` runs only after a completion,
behind the cleanup commit. Its caller under a claim is the delivered cleanup alone, and without
a claim the protocol of the claim terms alone (D1, step 10). The drive calls neither.

`quiesce` comes before the record and `release` after it. The two moments are both needed. A
box may not run beside a factory commit, so it is stopped first (FR17 of
`harden-task-branch-contract`, and design D19 of `add-sandbox-core` for the completion). A
worktree is removed only behind every constructive receipt (`.claude/rules/crash-consistency.md`,
item 5).

The medium of a resume holds what the opening found. `OpenedRun<M>` of `single-entry-task-run`
becomes `OpenedRun` with the component `ExecutionMedium medium`, and `ResumeMechanics<M>`
loses its type parameter and its two implementations (D7).

The three implementations:

- `A/run/InPlaceMedium.java`, in `application`. It is built from the `--dir` directory, the
  in-place persistence and a `LifecycleEvents` that `bootstrap` hands in
  (`AD/engine/InMemoryLifecycleEvents.java`).
- `A/run/WorktreeMedium.java`, in `application`, over `TaskGit` and the registered clone.
- `B/BoxMedium.java`, which is `B/ContainerRunSupport.java` renamed. It stays in `bootstrap`,
  because it composes `adapters/git` and `sandbox/docker`, which `application` cannot name. It
  holds no order after this change: every method is one call of a collaborator.

`A/port/run/SandboxRunSupport.java` is deleted. Its 19 methods and their carriers:

| Methods | Carrier |
|---|---|
| `taskRepository`, `persistence`, `workspace`, `pieces` | `lifecycle`, `persistence`, `workspace`, `rounds` of the port |
| `completeAndDispose`, `keepStopped`, `recordAborted`, `recordPark`, `confirmTerminalWrite`, `finishCleanup` | `quiesce`, `keep` and `closing()` (D4). The order they held is the drive's. |
| `revocationSalvageAndPush` | `settleRevoked` |
| `readFinalState`, `readRecordedTask` | deleted. The second goes with `single-entry-task-run`; task 7.4a of `fix-torn-pair-read` put it in place of `readStateOrInitial` and `readTaskJson`. The first loses its one caller by D9. |
| `pendingVerification`, `firstBox`, `salvageLeftovers`, `releaseLeftovers`, `disposeExistingEnvironment`, `sweepOrphans` | a role of the box medium for the opening of a box run, new `A/port/run/BoxOpening.java`. Its callers are `A/ContainerResumePreparation.java:61`, `:69`, `:76`, `A/FirstBoxStep.java:45`, `A/NoSalvageOverVerification.java:87`, `:92`, `A/DeliveredCleanup.java:99`, `B/RunDescribe.java:95` and the two sweeps of `A/ContainerTerminalDrive.java:45`, `:62`. |

One place decides which medium a run uses: new `A/port/run/ExecutionMedia.java`, with
`ExecutionMedium open(RunOrder order, String taskId, MediumNeed need)`. `bootstrap` implements
it in `B/ExecutionMediaFactory.java`, from the execution-mode selector
(`B/ContainerSupports.java`) and the run mode. The switches over the mode at
`A/TakeWorkRouter.java:78-81`, `:93-97`, `B/ManualRunners.java:47-50`, `:63-66`,
`A/ClaimlessDeliveredCleanup.java:205-213` and the two factories of `A/DeliveredCleanup.java:82-100`
ask it and switch no more.

*Rationale:* `SandboxRunSupport` is this port for the box in all but name, and the host has no
counterpart, so every host call site spells its steps through `TaskGit`.

*Alternatives rejected:* (0) No port: the drive takes a sealed type of three records and
switches inside. The switch would be the eleven tests of `bootstrap` again, moved. (1) Give
the port one operation `settle(ending)` and let each medium order its own steps. It is the
strongest alternative, because the port is smaller. It is rejected because the order of "stop,
record, release" would then be the medium's, written three times, and that order is the rule
this change exists to hold once. (2) Put the box medium into `application` over new ports for
the sandbox. That is the cut half (NG1 of the proposal): the round box, the harvest and the
salvage are behind `ContainerRounds`, and their ports are the round service's.

**D3. The round equipment is answered by the medium, and the eleven tests go.**

*Context:* driven by FR15, M6 and U6.

`A/port/run/RoundEquipment.java` is an interface with seven answers. Each replaces one test of
the nullable pair `assembly.sandbox` and `assembly.hostRun`:

| Answer | In place | Host worktree | Box | Replaces |
|---|---|---|---|---|
| `roundSource(host)` | the host source | the host source, decorated by the mid-round push | the box's own source | `B/ExecutorAdapterSelector.java:98-105` |
| `registered()` | none | the round cell | the round cell | `:109-110` |
| `attemptChanges()` | none | the changes of the host clone | the changes of the box clone | `:113-117` |
| `freshBoxes()` | none | none | the box source | `:129`, `B/ClaudeEntry.java:71-73`, `B/ExecutorRegistry.java:102` |
| `resuming(dispatch)` | the dispatch | the pending verification restored, the dispatch snapshotting | the pending verification restored | `:135-147` |
| `delivery()`, `checkEnvironments()`, `diskProbe()` | assumed delivered, unscoped, no runtime | the same | the box's | `B/RunAssembler.java:111`, `:123`, `:126` |
| `builtInChecks(...)` | host | host | box | `B/CheckEquipment.java:74-78`, `:86-90` |

`RunAssembly.withSandbox(SandboxRunPieces)` and `RunAssembly.withHostGitPush(HostGitRounds,
RunRound)` (`A/RunAssembly.java`) become one method, `over(RoundEquipment)`.
`B/ManualRunAssembly.java` loses the fields `sandbox` and `hostRun` and two of its seven
`with` methods. `A/port/run/SandboxRunPieces.java` stays the record the box medium builds its
equipment from. The typed `DescribeMedium` (`A/DescribeMedium.java`) stays: it is what
`describePlace` returns.

The types the equipment names are types of `application` and `domain` already
(`RoundEnvironmentSource`, `LastRegisteredCommit`, `AttemptChangesSource`, `FreshBoxSource`,
`AttemptDelivery`, `CheckEnvironmentSource`, `RuntimeDiskProbe`). `resuming` needs
`ResumeVerificationStageExecutor`, which is a class of `adapters/agent`. So the three
implementations of the equipment are built in `bootstrap`, by `B/ExecutionMediaFactory.java`,
and `application` sees the interface.

*Alternatives rejected:* (0) No equipment: leave the tests and wait for the round service. The
port of D2 would then be tested by `instanceof` in `bootstrap` at the same eleven places. (1)
Move `ExecutorAdapterSelector` into `application`. It names the executor registry and the
agent adapters. That is the cut half.

**D4. The closing of a run is one operation of the task-git port, and the touchpoint is the
adapter's type.**

*Context:* driven by FR5, FR7, FR8, FR9, FR10, G4, G8 and U5.

`A/port/git/RunClosing.java` is the port, in the words of the factory:

- `Closed close(TaskRun run, ClosingKind kind)`. `ClosingKind` is `CLAIMED` or `UNCLAIMED`.
  `Closed` is a sealed answer: `Recorded()` for an ending that is no park, and
  `ParkRecorded(ParkDeliveryVerdict verdict)` for a park.
- `ParkDeliveryVerdict deliverRecordedPark()`: a park that an earlier pickup recorded is
  fenced again. Its one caller is `A/TakeLoadedBranchRoutes.java:129`.
- `void confirmTrackerWrite()`: the receipt of the tracker write.
- `boolean recordDenials(List<Denial> denials)`: the denials of an interrupted round are
  appended to the record and pushed best effort (D6).

`TaskGit` gains `RunClosing closing(RegisteredClone clone, String taskId, LifecycleEvents
events)`, and `AG/GitTaskBranches.java` implements it through one new class,
`AG/RunCloser.java`, of the record layer. The order inside `close`:

| # | Step | Today |
|---|---|---|
| 1 | Apply `RunCommand.End` with the ending and the mark: owed, or none for a park without a claim | `A/GitOutcomeRecorder.java:112`, `B/ContainerRunTermination.java:149` |
| 2 | Not a park: reconcile origin at `Touchpoint.TERMINAL_BOUNDARY` | `A/GitOutcomeRecorder.java:113-115`, `B/ContainerRunTermination.java:97` |
| 3 | A park with the kind `CLAIMED`: the delivery fence | `A/TakeEngineExecution.java:183`, `A/HostResumeMechanics.java:81` |
| 4 | A park with the kind `UNCLAIMED`: nothing more | `A/GitOutcomeRecorder.java:77` |

The lifecycle port the closer applies the command through is the medium's: the host
repository or the bare-object repository with its push decorator. The two stay two writers
(NG3 of the proposal). The local tip the reconcile compares is read by the adapter's one
reader of a ref, where `B/ContainerRunTermination.java:163-177` reads it through
`ContainerTipReader`. A tip that git did not answer skips the reconcile with the DEBUG line of
today.

`AG/Touchpoint.java` is an enum with `RESUME_START("resume-start")` and
`TERMINAL_BOUNDARY("terminal-boundary")`. `AG/OriginReconciliation.java` and
`AG/ResumeOpener.java` take it. `TaskBranchGit` loses `reconcileRemote(Path, String, String)`,
`fenceParkDelivery(Path, String)` and `pushClosingBestEffort(Path, String)`
(`A/port/git/TaskBranchGit.java:190`, `:204`, `:218`), and
`A/serve/RemoteOutageSignalingTaskBranchGit.java:117-128` loses its three pass-through
methods. The best-effort push of a revocation is inside `settleRevoked` of the medium (D2).

The line with `model-branch-register-pair`, which comes after this change. That sibling makes
`AG/OriginReconciliation.java` and `AG/ParkDeliveryFence.java` consumers of its delivery
service (`PairDelivery.push`, `ensureCarried`, `pushOrReplace`, its design D7). This change
keeps both classes with their entry points and gives them one caller, `RunCloser`. So the
application names what it wants done at the closing, the record layer holds the order, and the
library holds the protocols. That sibling changes neither `RunClosing` nor `Closed`.

*Rationale:* "record, reconcile unless a park, fence a park" is the factory's record on a
branch. `single-entry-task-run` put the opening's order behind the port for the same reason.

*Alternatives rejected:* (0) No operation: one helper in `application` that the drive calls.
The order of git steps and the touchpoint word stay in `application`, against G4. (1) Three
operations, one for each ending. The caller would choose the operation by the ending, which
is the rule the adapter should hold. (2) Put the tracker write inside the closing. The
adapter of git would call the tracker, and the receipt order is the crash-consistency rule of
the claim, which the application owns. (3) A `Touchpoint` type in `application`. The owner's
constraint puts the words of git's protocol in the git modules.

**D5. One handler ends a revoked claim, for every medium.**

*Context:* driven by FR6, M7 and NFR-R1.

`A/take/RevocationHandler.java` keeps its name and takes the medium:
`TakeResult.Revoked handle(TakeOrder order, ExecutionMedium medium, TaskRun run, String
reason)`. Its steps do not change: `medium.settleRevoked()` answers the `RevocationLeftovers`,
the one `RevocationStopNote` is posted, and the claim is released. The handler stops nothing
and disposes nothing: the worktree is kept, and the box is left as the claim loss found it
(D1). The stable requirement "Revocation detected at round boundaries" already states the
steps for both modes. The delta adds no requirement beside it. It modifies that requirement
with one note and two scenarios, and every scenario it has stays as it is. The inline copy at
`A/TakeContainerEngineExecution.java:150-159` is deleted, and so are the two markers "Kept in
sync with". The third wording of the note, a salvage that the gnome range rule refused, is
answered only by the box medium, as today: the host salvage raises no violation.

`A/NoSalvageOverVerification.java` keeps its two entries. `B/ContainerLeftovers.java:84` loses
the call to the box medium.

The handler takes the medium before the drive exists (task 3.5). Until the drive is its one
caller, `A/TakeEngineExecution.java:157` hands it the worktree medium, and
`A/TakeContainerEngineExecution.java:150-159` calls it with the box medium in place of its
inline lines. So no task needs a signature that a later task builds.

*Alternative rejected:* (0) No change: the pair stays declared. `model-task-coordination`
already has to edit both ends for one line. (1) Put the note and the release into the medium.
The tracker protocol of a revocation is not a property of where the stages run.

**D6. What `bootstrap` held, and where each rule goes.**

*Context:* driven by FR14, G5 and U3.

| Class | The rule it holds | Where the rule goes | What stays in `bootstrap` |
|---|---|---|---|
| `B/ManualRunDrive.java:122-163` | the in-place sequence, and "a run that did not complete is a parked run" (`:152-162`) | the drive (D1) with the in-place medium. The rule is the drive's mapping of an ending that is no completion. | the entry of the command: parse the arguments, load the pipeline, choose the caller class |
| `B/ContainerRunTermination.java:92-98`, `:194-197` | the order at the end of a box run; "the keep carries the reconcile" | the drive's steps 7 to 10 and `RunCloser` (D4) | nothing. The class is deleted. |
| `B/ContainerRunTermination.java:75` | "the sweep of a manual run judges with no ownership" | the caller of `run` in `application` passes `SweepOwnership.NONE` to `BoxOpening.sweepOrphans` | nothing |
| `B/KeptGuardDenialsStep.java:84-108` | the steps "ask the fate, write, push, report, dispose". The fate itself is in `A/KeptDenialsFate.java` after `own-sandbox-box`. | new `A/run/KeptDenialsSettlement.java`. The write and the push are `RunClosing.recordDenials`. The coded line stays one line with the same code. | nothing. The class is deleted. |
| `B/ContainerLeftovers.java:55-87` | "a salvage is followed by a best-effort push", the three settlements of kept boxes, the settlement of a revocation, and after `own-sandbox-box` the settlement of a lost round | new `A/run/BoxLeftovers.java`, over a role of the sandbox, new `A/port/run/KeptBoxes.java` with five operations (`salvage`, `release`, `disposeAll`, `lost`, and `salvageLive`), over `TaskStoreGit.pendingVerification` for the read of the pending verification, and over `RunClosing` for the push | the implementation of `KeptBoxes` over `SD/environment/ContainerEnvironments.java` and `B/ContainerSalvage.java`, which is one call each |
| `B/ContainerTipReader.java` | after `single-entry-task-run`, which deletes its `readRecordedTask` with the rule about an unreadable `state.json`: three reads and no rule | `readFinalState` is deleted (D9). `localTip` goes into `RunCloser`. `pendingVerification` becomes a method of `TaskStoreGit` over the clone, next to `TaskWorktreeGit.interruptedVerification` (`A/port/git/TaskWorktreeGit.java:84`), which reads the same fact from a worktree. | nothing. The class is deleted. |
| `B/BoundTry.java`, `B/InfrastructureRetry.java`, `B/CheckRound.java`, `B/ConsultRound.java` | the rules of a round | NG1 of the proposal | as today |

The settlement at a revocation (`B/ContainerLeftovers.java:82-87`) uses two things the other
four settlements do not: a salvage in the live box (`salvage.live()`) and the read of the
pending verification (`reader.pendingVerification()`). The role carries the first as its fifth
operation, `Optional<EnvironmentSalvage> salvageLive()`, which answers empty when no box of the
task runs. The second is the method of `TaskStoreGit` that the row of `ContainerTipReader`
below introduces. `BoxLeftovers.settleRevocation` hands both to
`NoSalvageOverVerification.inLiveBox` and then pushes, in the order of today. So the rule "a
salvage in the live box, then the push" is in `application`, and the gate of D14 sees it.

`LostRoundSettlement` of `own-sandbox-box` (its design D16) is implemented by
`A/run/BoxLeftovers.java` after this change, where that design names `B/ContainerLeftovers.java`.
The steps and their order are the ones that design states. The retry owner still reaches it
through the role interface, so `own-sandbox-box`'s rule is not changed (NFR-R4). The scan that
sibling adds to `BT/architecture/BoxDisposalOwnerSpec.groovy` names `ContainerLeftovers.settleLost`
as the one caller. Task 7.1 moves that name to `BoxLeftovers` (D17).

The two readers of an interrupted verification read one fact through two routes: the worktree
route asks git in the worktree, the clone route reads bare objects. Task 7.4 quotes both
signatures and makes the clone route the one reader when the worktree route needs nothing the
clone lacks. If it does need the worktree, the two stay, declared as a pair with that reason
(D11).

A build gate holds the result (D14): no class of `bootstrap` calls `RunClosing`,
`ExecutionMedium.quiesce`, `release`, `keep` or `settleRevoked`, no class of `bootstrap` calls
`KeptBoxes.salvageLive`, and no class of `bootstrap` constructs a `RunCommand.End`.

What the composition roots still repeat after this change is listed in NG6 of the proposal.
What goes: the four runner beans of `B/ManualRunners.java`, the two constructions of each
engine execution (`A/TakeResumeExecution.java:53`, `A/TakeFreshClaim.java:123`,
`A/TakeContainerResumeRunner.java:149`, `A/TakeContainerFreshClaim.java:111`), the two
factories of the delivered cleanup, and two `with` methods of `ManualRunAssembly`.

*Alternative rejected:* (0) Leave the steps and move only the decisions, as `own-sandbox-box`
did for the fate. A step order in the composition root is a rule no spec below it reaches,
which is the finding.

**D7. Each caller has one class, and the resume mechanics has one implementation.**

*Context:* driven by FR18, M1 and M5.

| Today | After | What the twin held that differed | Its carrier |
|---|---|---|---|
| `A/GitModeRunner.java`, `A/ContainerGitModeRunner.java` | `A/ManualFreshRun.java` | the worktree prune and the banner on the host; the two lines and the first box in a box | `ExecutionMedia.open` prunes the worktrees or makes the first box live; the lines are one method of the medium, `banner()` |
| `A/GitResumeContinuation.java`, `A/ContainerResumeOutcomes.java` | `A/ManualResume.java` | the preparation of leftovers: the host salvage or discard, the box's kept environments | `medium.prepareResume(discardWork, position)`, which answers the interrupted verification to resume |
| `A/TakeFreshClaim.java`, `A/TakeContainerFreshClaim.java` | `A/TakeFreshClaim.java` | the same two as the manual fresh run | the same |
| `A/TakeResumeRunner.java`, `A/TakeContainerResumeRunner.java` | `A/TakeResumeRunner.java` | the source of the repository in `appendDecision`; the preparation of leftovers | `medium.lifecycle()`; `medium.prepareResume` |
| `A/HostResumeMechanics.java`, `A/ContainerResumeMechanics.java` | `A/ResumeMechanics.java` becomes a class | the repository, the delivered cleanup, the park record | `medium.lifecycle()`, `DeliveredCleanup.over(medium)` (added in task 3.6, before its first caller), `RunClosing.close` |
| `A/TakeEngineExecution.java`, `A/TakeContainerEngineExecution.java`, `A/TakeResumeExecution.java` | deleted | the drive | D1 |
| `A/ContainerTerminalDrive.java` | deleted | the drive | D1 |

So the port of D2 has two more operations, which belong to the opening of a run and not to
its drive: `banner()` and `prepareResume(boolean discardWork, Position position)`. In place
answers no line and no verification.

`A/GitResumeRunner.java` and `A/ContainerResumeRunner.java` route a manual resume by the run
state after `single-entry-task-run`. They become one class, `A/ManualResumeRouter.java`, by
the same carriers.

The fresh claim no longer reads back the record it just wrote (`A/TakeFreshClaim.java:115-116`,
a call of `TaskStoreGit.readRecordedTask` since `fix-torn-pair-read`).
The creation answers what it created (`TaskCreation.Created` of `unify-run-ending`, design
D8), and the claim builds its opened run from the started run. Row 5 of the proposal names
this situation beside the completed `run`: the arm "the record is absent" of a fresh claim
(`AbsentEnvelope.task` at `A/TakeFreshClaim.java:116`) goes with the read.

*Alternative rejected:* (0) Keep the twins as callers of the one drive. Each pair then differs
only in the two operations above, and the marker costs a mirrored edit forever. (1) Collapse
them in a later change. `single-entry-task-run` already deferred them once to this one.

**D8. The result of a run is one value on the run ending, and a take's result is built from
it.**

*Context:* driven by FR16, M9 and NG5.

`A/run/RunResult.java` is a record: the ending (`RunEnding`), the task run the drive ended
with, and a detail that is a sealed type of four: `Summary(String)` for a delivery,
`Report(String)` for a park and an owed park, `Cause(UntrustedText)` for an abort, and
`Note(UntrustedText)` for a revocation. `Undescribed(List<ConfigError>)` is a fifth result,
with no ending: the run did not start.

| Type | Judgement | Reason |
|---|---|---|
| `RunEnding` (`D/engine`) | used as it is | It is the rule. The result adds what a report prints. |
| `TakeResult` | kept, and its five run members mapped | A take may run no task: `EmptyQueue`, `Skipped`, `InfrastructureUnavailable`, `OperatorPreconditionUnmet` and `ProviderHeld` are results of a pickup that never reached a run. `Delivered`, `AwaitingHuman`, `ParkOwed`, `Aborted` and `Revoked` are results of a run, and `TakeResult.of(RunResult)` builds them. |
| The exceptions of `run` | mapped | `RunParkedException`, `AbortedException` and a normal return are built from the same result by `A/ManualRunReport.java`. |
| `FreshClaimBaseBinding.Outcome`, `ResumeLawBinding.Outcome`, `TaskTierLaw.Outcome` | merged (D9a below) | No reader tells `Parked` from `Released`. |

`TakeResult` is not replaced by a member `Ran(RunResult)`. The five run members are read in
21 production files and 53 spec files, and the reports are redesigned by `unify-reports`.

The members of `TakeResult` that are built outside the mapping stay listed (D14): the guarded
park and the abort protocol build theirs inside the claim's protocol, and the routes that run
no engine build theirs from a recorded outcome.

**D9a. The three binding results are one type.**

`A/take/Binding.java` is `sealed interface Binding<B>` with `Bound<B>(B value)` and
`Ended<B>(TakeResult result)`. `A/FreshClaimBaseBinding.java:57-84`,
`A/ResumeLawBinding.java:67-92` and `A/TaskTierLaw.java:57-88` return it. Their switches at
`A/FreshClaimBaseBinding.java:142-144` and `A/ResumeLawBinding.java:173-175` return the same
value for `Parked` and `Released`, and the two tests at `A/TakeFreshClaim.java:92` and
`A/TakeContainerFreshClaim.java:80` read `Parked` only to return it. So one member carries
both. Which of the two happened is in the `TakeResult` it carries.

*Alternatives rejected for D8 and D9a:* (0) No result type: the drive returns a `TakeResult`
and `run` maps it. `run` would depend on the result of a command it is not. (1) Merge
`TakeResult` into the run result. Rejected above, with the count. (2) Keep three binding
types. Each then keeps its own switch that does nothing.

**D9. The differences that are removed, and what each removal changes.**

*Context:* driven by FR9 to FR13, FR20 and G6.

| # | Difference | Kind | After | Row of the proposal |
|---|---|---|---|---|
| A1 | A completed `run` reads the progress back; `take` does not | accidental: the outcome carries the run since `single-entry-task-run` | no read. The reads at `A/GitModeRunner.java:161-165`, `A/GitResumeContinuation.java:182-186`, `A/ContainerTerminalDrive.java:116` go, with `AbsentEnvelope.state`. | 5 |
| A2 | A park of `run` in a box is recorded before the keep is called; `take` calls the keep first. The box is already stopped at that point in both: the round's closing harvest stops it (`BT/app/RunParkKillPointContainerE2ESpec.groovy:99-104`). | accidental: the record's own comment says the box is stopped | keep, then record. Only the order of two calls changes. | 2 |
| A3 | A park of `run` reconciles origin in a box and not on the host | accidental: the box's keep carries the reconcile for every caller | no reconcile, by design D8 of `make-run-headless` | 3 |
| A4 | A park of `take` is fenced on the host and not in a box | specified ("In host mode"), with no reason that holds | fenced in both. The reconcile before the record goes. | 1, Q1 |
| A5 | An abort in a box is recorded before the box is stopped | accidental | stop, then record | 4 |
| A6 | The keep of a box carries a reconcile with origin for every caller. So three paths that record no ending ask origin: a failure out of the engine of `run` (`A/ContainerTerminalDrive.java:105-109`), a refused description of `run` (`:80-85`), and a refused description of `take` before its park (`A/TakeContainerEngineExecution.java:138-141`) | accidental, as A3 | the box is stopped and kept as today; no reconcile. A failure out of the engine of `take` stops nothing and asks nothing, today and after. | 6 |
| A7 | The local tip of the reconcile has a reader in each mode | accidental | one reader in the adapter | none: no behaviour changes |
| A8 | The fresh claim of `take` reads back the record it wrote, with a failure arm for an absent record (`A/TakeFreshClaim.java:116`) | accidental | no read (D7), and the arm goes | 5 |

Intended differences, which stay: everything in the two tables of D1 and D2, the order
"dispose the box, then record the completion", which is design D19 of `add-sandbox-core`, and
what a claimed run does with its box at a revocation and at a failure out of the engine: it
leaves it to the sweep (D1).

Task 1.9 measures every row. A row that the measurement refutes is removed from the proposal
through `/opsx:update` before the task that would implement it.

The proof of "the seven declared rows and nothing more" (FR20) is the six characterisation
specs of tasks 1.2 to 1.7 over the trace of task 1.1. Each feature asserts the whole trace of
one path and one ending: the commits, the moves of the register, the tracker calls, the calls
to origin, the coded log lines with their levels, the stops and disposals of a box, and the
exit code. A feature may change in tasks 4.2 to 4.7 only when it names the row that turns it.
Every other feature passes unchanged, and task 11.1 counts them. The same traces prove NFR-O1,
NFR-O2 and NFR-P1, which are statements about the log lines, the tracker calls and the calls to
origin.

**D10. The kill windows the move crosses.**

*Context:* driven by NFR-R1, NFR-R3, ADR 0003 and `.claude/rules/crash-consistency.md`.

The durable steps of each boundary, in order, and each gap between two of them. "Unchanged"
means that the steps and their order are the same after this change. Task 1.8 maps every row
to the feature that proves it and adds a feature where none exists.

| Boundary | Window | After | Shape the pickup sees | Recovery owner | Spec |
|---|---|---|---|---|---|
| Park under a claim, host | outcome commit, before its push | unchanged | parked, tracker write owed | the resume-start reconciliation, then the park reconcile | `BT/app/killpoint/TransitionKillPointSpec.groovy` |
| | after the fence, before the tracker park | unchanged | the same | the park reconcile of `take` | the same |
| | after the tracker park, before the receipt | unchanged | the same, park found in the tracker | the landing probe, then the receipt | the same |
| Park under a claim, box | after the stop, before the outcome commit | unchanged | interrupted run, kept box | the resume | `BT/app/BoxLifecycleKillPointSpec.groovy` |
| | after the outcome commit, before the fence ends | **declared (row 1)**: the fence is new here | parked, tracker write owed | as the host | new feature, task 1.8 |
| Park of `run`, host | before the outcome commit | unchanged | interrupted run | the resume reproduces the park | `BT/app/RunParkKillPointSpec.groovy` |
| | outcome commit, before its push | unchanged | parked | the resume-start reconciliation | the same |
| Park of `run`, box | outcome commit, before its push | unchanged | parked | the resume-start reconciliation | `BT/app/RunParkKillPointContainerE2ESpec.groovy` |
| | after the push, before the keep | **declared (rows 2 and 3)**: the window is gone, because the keep runs before the record and carries no reconcile | was: parked, the box already stopped by its closing harvest | was: the next keep, which stopped nothing more and reconciled. After: the resume-start reconciliation, as on the host. | the feature "killed after its push, before the box keep" is rewritten to the window before it and names rows 2 and 3 |
| | after the keep, before the outcome commit | unchanged as a shape: it is the stable window "Kill between the round commit and the park record of an exhausted stage" of `cli/manual-run`, with the box stopped | interrupted run, kept box | the resume settles the box and reproduces the park | the existing feature of that scenario, confirmed in task 1.8. No feature is added. |
| Abort, box | after the box stop, before the abort commit | **declared (row 4)**: new, replaces "abort recorded, box running" | interrupted run, kept box | the resume | new feature, task 1.8 |
| Abort, host | outcome commit, before the reconcile | unchanged | aborted | the next pickup's touchpoint | `TransitionKillPointSpec` |
| Completion under a claim | outcome commit, before the tracker finish | unchanged | completed, finish owed | the finish reconcile | `TransitionKillPointSpec` |
| | after the finish, before the cleanup commit | unchanged | the same | the delivered cleanup | the same |
| | after the cleanup commit, before the worktree disposal | unchanged | delivered | the worktree janitor | the same |
| Completion, box | after the box disposal, before the outcome commit | unchanged | run at the pipeline's end, no box | the resume completes | `BT/app/killpoint/ContainerStateCommitKillPointSpec.groovy`, to confirm in task 1.8 |
| Revocation | after the salvage, before the push; after the push, before the note; after the note, before the release | unchanged, the box included: it is left as the claim loss found it | the tracker's shapes of the claim-heartbeat capability | the new holder, and the lifecycle sweep for the box | `BoxLifecycleKillPointSpec`, `BT/app/killpoint/ReclaimKillPoints.groovy` |
| A failure out of the engine under a claim | the whole arm | unchanged: nothing is stopped and nothing is asked | a box of an ended tenure | the lifecycle sweep | the spec of "A run that ends without settling its box", named in task 1.8 |
| Host write, the worktree stand | the windows of the table of D13 | new, with group 8 | as that table states | the next admission | `AGT/WorktreeStandSpec.groovy`, task 8.1 |
| Kept denials | after each of the five steps | unchanged | kept box with a guard | the next resume | `BT/app/KeptGuardDenialsKillPointSpec.groovy` |
| Lost round | the windows of design D16 of `own-sandbox-box` | unchanged | as that design states | the resume | that change's specs |

Every new window classifies to a shape that exists (the interrupted run, the parked run with
an owed write), and each has one recovery owner that exists. No shape is added. The second
pass of each recovery is asserted to be a no-op by the same features (NFR-R3).

**D11. Sync surfaces.**

This change adds three implementations of one port, which is a shared abstraction by
preference 1 of `.claude/rules/manual-sync-pairs.md`. It touches these pairs:

| Pair | Where declared | Decision | Reason |
|---|---|---|---|
| `GitModeRunner` and `ContainerGitModeRunner` | markers | collapsed (D7) | one caller over the port |
| `GitResumeRunner` and `ContainerResumeRunner` | markers | collapsed (D7) | the same |
| `GitResumeContinuation` and `ContainerResumeOutcomes` | markers | collapsed (D7) | the same |
| `TakeFreshClaim` and `TakeContainerFreshClaim` | markers | collapsed (D7) | the same |
| `TakeResumeRunner` and `TakeContainerResumeRunner` | markers | collapsed (D7) | the same |
| `TakeEngineExecution` and `TakeContainerEngineExecution` | markers | collapsed (D1) | the drive |
| `RevocationHandler` and `TakeContainerEngineExecution` | markers | collapsed (D5) | one handler |
| `ContainerTipReader#readRecordedTask` and `GitTaskStore#readRecordedTask`, which replaced `ContainerTipReader#readStateOrInitial` and `HostResumeMechanics#readFinalState` in `fix-torn-pair-read` | a comment at the box end, no marker | gone | `single-entry-task-run` deletes the box end, and this change deletes `ContainerTipReader`. The host end has no twin left |
| `GitAttemptPersistence` and `EnvironmentAttemptPersistence` | registry row | stays declared | It is the write sequence of a round commit, inside `adapters/git`. This change edits the host end for D13 and states in task 8.5 why the box end needs no mirrored edit: the box end stages nothing from a worktree. NG4 of the proposal. |
| `HostRoundEnvironmentSource` and `SandboxRoundEnvironmentSource` | registry row | stays declared | `adapters/agent` and `adapters/git` share no compile edge. The round service of NG1 is its pickup. |
| `GitTaskRepository` and `GitObjectsTaskRepository` (the lifecycle write) | NG8 of `model-task-run-aggregate` | stays two writers behind one port | NG3 of the proposal |
| `TaskSummaryAssembler` and `SummaryAccumulatorListener` | markers | not touched | `unify-reports` |

The two readers of an interrupted verification (D6) become one or are declared in task 7.4.
Tasks 9.3 and 10.2 remove the markers of the collapsed pairs and add a paragraph to
`docs/sync-pair-registry.md` that records the seven pairs as dissolved.

**D12. Every point of NG1 of `single-entry-task-run`, by name.**

| Point of that NG1 | Here |
|---|---|
| One application service, six sequences replaced | D1 |
| A port of the execution medium with three implementations; the eleven tests | D2, D3 |
| One writer of the terminal boundary and one handler of a revoked claim | D4, D5 |
| The order of the git steps that close a run behind the port; the touchpoint as a type; the `String` parameter | D4 |
| The rules of the run in `bootstrap`: `ManualRunDrive`, `ContainerRunTermination`, `KeptGuardDenialsStep`, `ContainerLeftovers` | D6 |
| `BoundTry`, `InfrastructureRetry` with three consumers, `RuntimeReturn`, `LostRoundSettlement` | deferred as NG1 of the proposal. The implementer of `LostRoundSettlement` moves (D6). |
| The second read of the progress; the read of the record a fresh claim wrote | D9, rows A1 and A8 |
| The fresh claim and the resume runners of the two media | D7 |
| The result of a run as one carrier; `TakeResult`; the three binding results | D8, D9a |
| `ExecHandle.Wait` | deferred as NG1 of the proposal |
| The round of a check and of a consultation as a service | deferred as NG1 of the proposal |
| The factory that opens an environment and seals the law | deferred as NG1 of the proposal |

**D13. A host write stages only from a worktree that holds what the record holds.**

*Context:* driven by FR22, FR23, NFR-R1 and the finding of `fix-torn-pair-read` (its NG13).

What can be lost. A host write stages the whole worktree and commits it on the tip its reading
named. Before it stages, it restores the factory-owned paths from the registered commit
(`AG/EnvelopeRestore.java:72-86`, over `AG/FactoryOwnedPaths.java:54-56`: the state directory
without `decisions/`). So a difference between the worktree and the record inside the
factory-owned paths is repaired by every host write. A difference outside them is not, and the
staging commits its reverse. That is the loss.

Who moves the record past the worktree. Reading on 2026-12-24 found three kinds of writer on
bare objects:

| Writer | Runs in host mode | What its commit changes | Makes the worktree stale |
|---|---|---|---|
| The pending commit, `AG/HostPendingCommit.java:78-91`, called by `AG/GitAttemptPersistence.java:153-160` | in every round with a pending verification or a poll | `state.json` alone, on the tree of the registered commit | no |
| The lifecycle commits of the bare-object repository, and the host cleanup (`AG/GitTaskRepository.java:210-221`) | the cleanup, after a completion | paths under the state directory | no for a lifecycle commit. The cleanup also removes `decisions/`, and the worktree is removed behind it. |
| The commits of a box: a harvested round commit and the salvage commit | only when the same task ran in a box in the same clone | the work files | yes |

So the first draft of this decision was wrong in two places. It said that only writers through
the worktree move the pair in host mode. And it compared commits by ancestry, which makes every
round with a pending commit look stale.

The invariant, in the terms of what can be lost: **the tree of the registered commit the write
reads and the tree of the commit the worktree stands on are equal outside the factory-owned
paths.** A pending commit and a lifecycle commit keep it. A harvested commit of a box breaks it.

The value. `AG/WorktreeStand.java` owns one ref of the worktree,
`refs/worktree/gnomish/stand`: the registered commit whose content outside the factory-owned
paths the worktree is known to hold. Git keeps a ref under `refs/worktree/` for each worktree
apart and removes it with the worktree. It is written in two ways:

- By each of the four host writers, as a third line of the ref transaction that moves the task
  branch and the register (`AG/WorktreeClosingCommit.java:131-139`, through
  `FactoryRegister.close`, which already runs in the worktree). The stand, the branch and the
  register move to the new commit together, or none moves. A refused transaction never leaves a
  stand that names a commit that did not land.
- By the owner itself, alone, after it proved that the worktree holds what the tip holds (rule
  2 below), or after it brought the files to the tip (rule 3, and `--discard-work`).

Gnome commits move the branch above the register and are made in this worktree. They move
neither the register nor the stand, so they do not touch the invariant.

The admission. A host writer asks the owner before `git add -A`, with the reading it will land
under: the registered commit `R` and the tip `T`. The opening of a worktree medium asks the
same question before it judges leftovers. `S` is the stand. "Outside the factory-owned paths"
is two questions to git, because a pathspec exclusion wins over every inclusion: one over
`. ':(exclude)<state directory>'` and one over `<state directory>/decisions`. "Clean against
`T`" is three questions: the index equals the tree of `T`, the files equal the index, and no
file is untracked. It is asked against `T` by name and never against `HEAD`, because a host
gnome may have switched `HEAD` to another branch. A reading with no register has no record to
stand behind: the write creates the register and the stand together.

| # | Asked in this order | Condition | Action | Answer |
|---|---|---|---|---|
| 1 | Does the worktree hold what the record holds? | `S` exists, and the trees of `S` and `R` are equal outside the factory-owned paths; or `S` exists and `T` is an ancestor of `S` (the stand is ahead: see the kill windows) | none | Standing |
| 2 | Does the worktree hold exactly the tip? | the worktree is clean against `T` outside the factory-owned paths | write `S := R` | Standing |
| 3 | Does the worktree hold only what history holds? | `S` exists, `S` is an ancestor of `T`, and the worktree is clean against `S` outside the factory-owned paths | bring the files to `T` (`AG/WorktreeResync.java`), then write `S := R` | Standing |
| 4 | Otherwise | none | nothing is staged and nothing is written | Refused, with the worktree, `S` or "no stand", and `R` |

A question git did not answer is no "equal" and no "clean". The write fails as an unread pair
fails today, and nothing is staged.

Why each rule is safe:

- Rule 1 is the invariant. Staging then commits `T` plus the work of this worktree.
- Rule 2 needs no stand. A worktree that is clean against `T` stages the tree of `T`, so the
  write removes nothing. A stale worktree is never clean against `T`: its files lack what the
  other writer added, and that shows as a change. The one exception is a commit somebody made
  in the worktree by hand. That commit is on the branch above the register, and what it removes
  it removes by a commit a reader sees.
- Rule 3 is the only rule that changes files. It requires that the files are exactly the tree
  of `S` and that `S` is in the history of the tip. So the worktree holds nothing the branch
  lacks. `S` always names a commit that landed as a registered commit, because the stand moves
  only inside a transaction that also moved the register, or by rules 2 and 3. A worktree that
  holds anything else is not brought up.
- Rule 4 has three ways on, and each is the operator's. `--discard-work` brings the files to
  the tip and writes the stand. Removing the worktree makes the next run create it again. For a
  worktree that is not stale, committing the files in the worktree makes rule 2 hold.

What a round and a run see:

| Situation | `S` and `R` | Rule | Result |
|---|---|---|---|
| A fresh worktree, created at the tip | no `S` | 2 | the stand is written at the first question |
| A host round, and its closing write | `S = R` | 1 | staged; the transaction moves `S`, the branch and the register |
| A round with a pending commit, then its close; a polled round | `R` is `S` plus `state.json` | 1 | staged, as today |
| The gnome committed in the worktree | `S = R`, `T` above `R` | 1 | staged, as today |
| A box wrote a round of the same task; the host worktree holds no change | trees differ; files equal the tree of `S` | 3 | brought up, then staged |
| A box wrote a round; the host worktree holds changes of its own | trees differ; the files are neither | 4 | refused (row 7 of the proposal) |
| A worktree of an older build, no uncommitted change | no `S` | 2 | the stand is written |
| A worktree of an older build with uncommitted changes | no `S` | 4 | refused once (row 7 of the proposal). It cannot be told from a stale one: the worktree passes the rule of today, and when it is stale it loses the file. |
| The worktree was removed and added again | git removed `S` with it | 2 | as a fresh worktree |
| The operator edited or added files | `S = R` | 1 | the edits are leftovers, as today |
| The operator deleted the stand | no `S` | 2 or 4 | as a worktree of an older build |
| After the host cleanup | the worktree is removed behind the cleanup, and nothing stages after it | not asked | if it were asked, rule 3 would bring it up |

Kill windows. The steps of a host write are: admit, restore the owned paths, stage, build the
commit object, run the ref transaction.

| Window | What the next question sees | Rule | Recovery |
|---|---|---|---|
| `git worktree add` ran, nothing asked yet | no `S`, clean against `T` | 2 | the stand is written |
| After the admission, before the transaction | `S` and `R` as before; the files hold the staged work | 1 | the write is made again and builds the same tree |
| The transaction was refused: another writer moved the pair, and changed owned paths only | `S` did not move | 1 | the write is made again on the new reading |
| The transaction was refused, and that writer changed work files | trees differ, and the files hold this worktree's unlanded work | 4 | refused. The work is not staged over the other writer's commit, and it is not erased: rule 3 does not hold, because the files are not the tree of `S`. |
| Killed inside the transaction's write phase: the stand moved, the pair did not | `S` is the unlanded commit, whose parent is `T` | 1, second condition | the write is made again and builds the same tree |
| Killed there: the pair moved, the stand did not | trees differ; the worktree is clean against `T`, which is the commit just built from it | 2 | the stand is written |
| Killed there: the branch moved, the register did not | a torn pair | none here | the pair reading of `fix-torn-pair-read` owns it |
| Rule 3 or `--discard-work` reset the files, the stand is not written | the worktree is clean against `T` | 2 | the stand is written |
| Rule 2 or 3 wrote the stand, killed before the staging | `S = R` | 1 | the write is made |

One residue is stated and not closed: the pair moved, the stand did not, and files were edited
before the next question. Rule 2 then fails and rule 4 refuses a worktree that is sound. The
window is inside one `update-ref` process, and committing the edit in the worktree makes rule 2
hold.

So no stale worktree passes: rules 1 to 3 each require a proof that the staging removes
nothing. And no sound worktree is refused without a way on that keeps its files, except the
older-build row, where the files cannot prove which of the two the worktree is.

The transaction does not need to be atomic against a kill. A kill inside it is three rows of
the table. What the design needs is that a refused transaction moves nothing, the stand
included.

Measured on 2026-12-24, on macOS, git 2.56.1, on a clone with a second worktree, once on the
files backend and once on reftable:

- One `git update-ref --stdin` transaction, run in the worktree, with the three lines for
  `refs/worktree/gnomish/stand`, the task branch and the register: `prepare` and `commit`
  answered ok, exit 0, and all three named the new commit.
- The same transaction with a wrong old value for the branch: exit 128, `cannot lock ref`, and
  none of the three moved.
- The stand is not visible from the main clone, nor through `GIT_DIR` set to the common
  directory. A write through the common directory creates a different ref, the main
  worktree's own. So a writer on bare objects cannot write the stand, and a host writer must
  run its transaction in the worktree. From the main clone the ref is readable as
  `worktrees/<id>/refs/worktree/gnomish/stand`.
- After `git worktree remove` and `git worktree add` at the same path the ref is absent.
- `git diff-tree -r --quiet <S> <R> -- . ':(exclude).gnomish-task'` exits 0 when the trees are
  equal outside the state directory and 1 when a work file differs, in both orders of the two
  trees, and 128 for an object it cannot read. A change of `state.json` alone gives 0. Without
  `-r` it gives 1 for that change, because the directory entry differs. The second question,
  `-- .gnomish-task/decisions`, gives 1 for an added answer file and 0 otherwise. No single
  pathspec gave both answers.
- `git diff-index --quiet --cached <tree>`, `git diff-files --quiet` after an index refresh,
  and `git ls-files --others --exclude-standard`, each with the same pathspec, answer the three
  parts of "clean".

The trees of the measurement were written with `git write-tree`. No commit was made, so the
ancestry question was not measured in this session. The adapter asks it today
(`AG/SalvageImport.java:90`, `AG/RemoteBranchTip.java:86`). Task 1.12 repeats every
measurement in a spec, with commits, and on Linux.

The refusal is a new arm of a failure, so the proposal declares it (row 7). Under a claim the
task is parked as `INFRA` by the quarantine, with a report that names the worktree and the two
commits. A manual resume prints the same sentence and exits 7.

The line with `model-branch-register-pair`, which comes after this change. Its one writer of
the pair moves two shared refs. The stand is a third ref in the transaction of a host closing
commit. It is no part of the pair: it is not shared, not pushed, and no reader of the pair reads
it. That sibling's writer takes it as a companion line of the move and runs the transaction in
the worktree. The proposal's Impact holds the sentence for that sibling.

*Rationale:* the worktree medium must either guarantee that it holds what the record holds, or
the write must not depend on the worktree. A round commit is the content of the worktree by
definition, so the guarantee is the one that can be given. Stating it over trees outside the
factory-owned paths makes it true for every writer the host has, and checks exactly what the
staging can lose.

*Alternatives rejected:* (0) No mechanism: rule that one task uses one medium in one clone. It
is the strongest alternative when the measurement of task 1.11 shows that no stable
requirement lets a task change its medium. It is still rejected, because the execution mode
is selected for each pickup from the operator's settings, a rule would need a check to hold,
and the check is this value. If task 1.11 shows that the loss cannot be reached at all, this
decision and its tasks end there, and the proposal says so through `/opsx:update`. (1) Resync
the worktree whenever it is behind. It erases the unrecorded work of a round without a word,
which is the loss in another place. (2) A write path with no worktree in it. For the lifecycle
commits that is NG3 of the proposal, and the bare-object writer exists. For a round commit, a
snapshot and a salvage the content is the worktree's, so the writer still needs the commit
those files were based on, which is this value. (3) A detached `HEAD` as the value. Git would
then keep it. The gnome would work on a detached head, and the stable scenario "A host
mid-round push checks the branch first" requires `HEAD` on the task branch. (4) Carry the
unrecorded work of a stale worktree onto the tip by a three-way merge, as the box salvage
does. It is the complete answer for the refused rows. It is deferred as NG11 of the proposal:
it needs the stand as its merge base, so it builds on this decision. (5) Compare by ancestry:
the registered commit is the stand or an ancestor of it. This was the first draft. The pending
commit of every host round with a verification moves the register past the stand, so a sound
worktree would be refused at every round close. (6) Write the stand by a command of its own
before the pair moves. This was the first draft too. A transaction that then loses its race
leaves a stand that names a commit that never landed, with files equal to its tree, and the
rule that brings a clean worktree up would erase them. (7) Pass a worktree with no stand, as
today. A worktree of an older build that is stale would lose the file at its first write.

**D14. Single-owner mechanisms.**

| Owner | Value (type) | Requires | Consumers | Old way removed | Enforced by |
|---|---|---|---|---|---|
| `A/run/TaskRunDrive.java` | the result of a driven run (`RunResult`) | an opened run, an execution medium, claim terms. No network of its own. | `A/ManualFreshRun.java`, `A/ManualResume.java`, `A/TakeFreshClaim.java`, `A/TakeResumeRunner.java` | the six sequences of the context table, deleted | `TaskRunDriveBoundarySpec` in `:bootstrap`: `new Engine(` and `RunnerOutcomeLoop` are called from the claim terms alone; `ExecutionMedium.quiesce` from the drive alone; `keep` from the drive and the claim terms; `release` from `A/DeliveredCleanup.java` and the claim terms; `settleRevoked` from `A/take/RevocationHandler.java` alone. The same spec asserts that no method of `ExecutionMedium`, `RoundEquipment` or `RunClosing` returns or takes a remote address or a credential (NFR-S1). |
| `AG/RunCloser.java`, behind `A/port/git/RunClosing.java` | that an ending is recorded and delivered (`Closed`) | a `.git` and the medium's lifecycle port. A worktree only when the lifecycle port is the host repository. The network for the reconcile and the fence, best effort. | `A/run/TaskRunDrive.java`, `A/ResumeMechanics.java` (the park at a gate), `A/TakeLoadedBranchRoutes.java` (`deliverRecordedPark`), `A/run/KeptDenialsSettlement.java` (`recordDenials`) | `A/GitOutcomeRecorder.java` and `B/ContainerRunTermination.java`, deleted; `reconcileRemote`, `fenceParkDelivery`, `pushClosingBestEffort` leave `TaskBranchGit` | the port has no such method; `RunClosingBoundarySpec`: `new RunCommand.End(` appears in `RunCloser` alone among the files outside the lifecycle adapters |
| `AG/Touchpoint.java` | the name of a touchpoint (`Touchpoint`) | none | `AG/RunCloser.java`, `AG/ResumeOpener.java`, `AG/OriginReconciliation.java` | the `String` parameter and the two literals | the parameter type; `TouchpointLiteralSpec`: each literal appears in `Touchpoint.java` alone |
| `A/take/RevocationHandler.java` | the end of a revoked claim (`TakeResult.Revoked`) | a claim that was lost, the tracker, a medium | `A/run/TaskRunDrive.java` | the inline copy of `A/TakeContainerEngineExecution.java:150-159`, deleted | `RevocationOwnerSpec`: `RevocationStopNote.of(` is called from one file |
| `B/ExecutionMediaFactory.java`, behind `A/port/run/ExecutionMedia.java` | the medium of a run (`ExecutionMedium`) | the execution-mode selector; a reachable runtime for a box | `A/ManualFreshRun.java`, `A/ManualResumeRouter.java`, `A/TakeWorkRouter.java`, `A/ClaimlessDeliveredCleanup.java`, `A/DeliveredCleanup.java` | the five switches over the mode of D2, and the eleven tests of D3 | the parameter type; `MediumChoiceBoundarySpec`: no file but the factory switches over the execution mode or tests the old nullable fields |
| `TakeResult.of(RunResult)` | the result of a take that ran a task (`TakeResult`) | none | `A/TakeFreshClaim.java`, `A/TakeResumeRunner.java` | the mapping inside each engine execution | `TakeResultOwnerSpec`: the five run members are constructed in the listed files only: the mapping, `A/take/ParkResult.java`, `A/take/AbortFuse.java`, `A/take/RevocationHandler.java`, and the routes that run no engine, listed by task 9.1 from a grep |
| `AG/WorktreeStand.java` | whether a worktree holds what the record holds (a sealed answer: standing, or refused with its evidence), and the stand itself (an `ObjectId` of the git modules, never outside them) | a worktree, run in that worktree: the ref resolves nowhere else. The reading of the pair the write will land under. No network. | The four writers that stage: `AG/GitTaskRepository.java`, `AG/GitAttemptPersistence.java`, `AG/WorktreeSnapshot.java`, `AG/WorktreeSalvage.java`. The one transaction that moves the stand with the pair: `AG/WorktreeClosingCommit.java`. The opening: `AG/ResumeOpener.java`. Not consumers, and named so that nobody adds them: `AG/HostPendingCommit.java` and `AG/GitObjectsTerminalCommits.java` write past the worktree and never write the stand, and `AG/PendingStateLag.java` keeps its own rule for `state.json`, a factory-owned path the admission does not look at. `AG/WorktreeResync.java` is called by the owner for rule 3. | `git add -A` with no check before it, at the four writers | `WorktreeStandBoundarySpec`: every file of `adapters/git` that runs `add -A` in a worktree is on the list and calls the owner before it; the ref name appears in `WorktreeStand.java` alone; no file that writes through `GitObjects` names it. Identity spec `WorktreeStandIdentitySpec` on a real clone: after every host write the stand is the registered commit; after a pending commit and after a lifecycle commit on bare objects the stand has not moved and the next host write is admitted; after a harvested commit that adds a work file the next host write is brought up or refused, and the file stays on the branch. |

**D15. Glossary text.**

- **Execution medium**: where a task run lives and executes. One of three: in place (no task
  branch, the operator's directory), a host worktree (a task branch, stages on the host), a
  box (a task branch, stages in boxes). It is what the run mode and the **execution mode**
  select together. *Not:* the execution mode, which says only where stages execute.
  *Never:* run medium, backend.
- **Terminal boundary**: the end of one run of a task, from the engine's outcome to the
  released medium: what executes is stopped, the ending is recorded, origin is reconciled or
  the park is fenced, the tracker is written, the medium is released. It is one of the two
  **touchpoints**.
- **Run closing**: the record of how a run ended on the task branch, with its delivery: the
  outcome commit, then the reconciliation with origin, or the **delivery fence** for a park
  under a claim.
- **Run result**: how one driven run ended, as the **run ending** plus what a report prints.
  *Not:* the result of a take, which may have run no task.
- **Worktree stand**: the registered commit whose content outside the **factory-owned paths**
  a task worktree is known to hold. A host write stages only from a worktree whose stand and
  the registered commit have equal trees outside those paths. *Not:* the worktree's `HEAD`,
  which follows the task branch by name when another writer moves it.
- **Touchpoint**, corrected: the entry names its two members as a closed set and its type.

**D16. Rule edits.**

`.claude/rules/manual-sync-pairs.md`, section "Preference order", item 1, names
"`ResumeMechanics<M>`" as the in-repo model of a shared abstraction after
`single-entry-task-run`. After this change that type has no parameter and one
implementation. The edit replaces "`ResumeMechanics<M>`" by "`ExecutionMedium`" in that one
place. The branch verifies it by the type: `A/port/run/ExecutionMedium.java` exists with three
implementations. `tasks.md` lists the edit under "Operator follow-up".

**D17. The architecture specs that exist and name the files this change moves.**

*Context:* driven by FR14, M10 and `.claude/rules/verification-scope.md`.

Seventeen specs under `BT/architecture/` hold a list of file names, and this change deletes,
renames or unwires a file on each list. A task verifies only the specs it names. So each spec
is edited and run in the task that moves its file, and never left for the root check.

| Spec | Files of this change on its list | Task |
|---|---|---|
| `DecisionLogWiringSpec` | `ManualRunDrive`, `ContainerTerminalDrive`, `TakeEngineExecution`, `TakeContainerEngineExecution`, `GitModeRunner`, `GitResumeContinuation` | 4.2, 4.8, 6.1, 6.2 |
| `ReceiptProbeGateSpec` | `ContainerRunSupport`, `ContainerTerminalDrive`, `GitOutcomeRecorder`, `ContainerRunTermination` | 3.2, 4.8, 5.2, 5.3 |
| `AttemptChangesBoundarySpec` | `ContainerRunSupport`, `GitResumeContinuation`, `ContainerResumeOutcomes`, `TakeContainerResumeRunner` | 3.2, 6.2, 6.4 |
| `NoSalvageOwnerSpec` | `ContainerRunSupport`, `GitResumeContinuation` | 3.2, 6.2 |
| `KeptBoxSettlementBoundarySpec` | `ContainerRunSupport`, `SandboxRunSupport` | 3.2, 6.6 |
| `GitRunnerBoundarySpec` | `ContainerRunSupport`, `ContainerTipReader` | 3.2, 7.4 |
| `ContainerEquipmentSplitSpec`, `CurrentRoundWriterSpec`, `RuntimeDiskProbeOwnerSpec` | `ContainerRunSupport` | 3.2 |
| `ForeignRangeGateBoundarySpec` | `GitOutcomeRecorder`, `ContainerResumeRunner` | 5.2, 6.2 |
| `UseCasePortSpec` | `TaskBranchGit` | 5.4 |
| `ManualRunOfflineBoundarySpec` | `GitModeRunner`, `ContainerGitModeRunner` | 6.1 |
| `BaseHeadDefaultBoundarySpec` | `TakeContainerFreshClaim` | 6.3 |
| `InventedStateBoundarySpec` | `TakeContainerFreshClaim`. `HostResumeMechanics` and `ContainerTipReader` left its list in `fix-torn-pair-read`, so tasks 6.5 and 7.4 only verify that | 6.3 |
| `DecisionOwnerSpec` | `TakeContainerResumeRunner` | 6.4 |
| `PairReadBoundarySpec` | `ContainerTipReader` | 7.4 |
| `BoxDisposalOwnerSpec` | `ContainerLeftovers.settleLost`, the scan `own-sandbox-box` adds | 7.1 |

The list was made on 2026-12-24 by a search of each file name of M1 over `BT/architecture/`.
The seven siblings before this change edit these specs too, so task 0.2 makes the search again
and corrects the table.

`ReceiptProbeGateSpec` is more than a rename. It exempts by name the places that call
`finishCleanup` without a receipt probe: `GitOutcomeRecorder`, `ContainerTerminalDrive`,
`ContainerRunSupport` and `ContainerRunTermination`. After this change the one such place is
the protocol of a run without a claim (D1, step 10). Task 5.2 puts that class on the list with
the reason the old entries had: a manual run has no tracker write to wait for.

The four host writers of D13 are on the lists of `HostUndefendedRangeBoundarySpec`,
`EnvelopeRegisterOwnerSpec`, `AtomicWriteBoundarySpec` and `ClaimlessGitBoundarySpec`. Group 8
deletes none of them. Task 8.3 runs those four specs, because it adds a call to each writer.

*Alternative rejected:* (0) No table: let the root check of group 11 find them. Seventeen red
specs then arrive at once, with no task that knows why each list changed.

## Risks / Trade-offs

- [The change sits on seven siblings that are not applied, so its line numbers and some of
  its signatures will be stale] → Group 0 reads the code again and corrects this design before
  any other group. Every task that changes a signature quotes it.
- [Row 1 adds calls to origin to every park of a container-mode daemon] → One question to
  origin when it already holds the commit, which is the normal case after the recording push.
  The reconcile before the record goes, so the count of calls is the same in that case.
- [Row 4 moves a window from "abort recorded, box running" to "box stopped, not recorded"] →
  The new window is the interrupted run, which the resume already recovers. Task 1.8 adds the
  feature before the order changes. Row 2 moves no state: the box of a parking run is already
  stopped.
- [A claimed run and a manual run differ in what a failure does to the box] → The difference
  is one named term of the claim (D1), with the reason the stable scenarios give.
- [The box medium stays in `bootstrap`] → It holds no order after D6, and the gate of D14
  keeps that true. Moving it needs the ports of the cut half.
- [D13 adds a refusal where a resume went on] → It went on by losing a file or by committing
  the reverse of another writer's commit. Task 1.11 measures how the state is reached first,
  and the decision ends there if it is not reachable.
- [D13 refuses a worktree of an older build that holds uncommitted files, once] → Such a
  worktree exists only when the build was replaced while a host round was cut by a kill. The
  refusal names two ways on, and one of them keeps the files. Q5 of the proposal asks the
  owner.
- [D13 asks git up to seven questions before a host write] → The normal case is rule 1: one
  read of the stand and two tree comparisons, all local. Task 8.3 measures the time of a host
  round close before and after.
- [D13 may be more than this initiative holds] → Group 8 depends on no other group after
  group 1. It can be cut into a change of its own after task 1.12 with no edit to the rest.
- [Two axes in one service make the request wide] → Five parts, each a value. The claim terms
  are sealed, so a third kind of caller does not compile without its terms.
- [The characterisation specs pin behaviour the siblings will change first] → They are
  written in group 1 of this change, after the siblings are archived, on the code they left.

## Migration Plan

No data is migrated and no format changes. A worktree of an older build has no stand ref. The
first question to it writes the stand when the worktree is clean against the tip, and refuses
it otherwise (D13, the two rows "a worktree of an older build"). The release notes say so with
row 7. The tasks keep the build green after each
one: the port and the drive are added beside the six sequences, each sequence is replaced
behind its characterisation spec, and a class is deleted after its last caller moved. The
change can stop after any of groups 4, 5, 6, 7 or 8.

## Open Questions

Q1 of the proposal (the fence of a park in container mode), Q3 (what a stale worktree with
work of its own ends as) and Q5 (a worktree of an older build with uncommitted files) wait for
the owner. The artifacts carry the advised answer to each. Q1 is confirmed before group 4
starts, and Q3 and Q5 before group 8. Q4 (when the cut change is written) blocks no task.
