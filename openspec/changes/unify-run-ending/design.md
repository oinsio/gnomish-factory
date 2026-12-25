# Design: unify-run-ending

Path prefixes used below: `D` = `domain/src/main/java/com/github/oinsio/gnomish/domain`,
`PA` = `gnomish-plugin-api/src/main/java/com/github/oinsio/gnomish/app/port/tracker`,
`A` = `application/src/main/java/com/github/oinsio/gnomish/app`,
`AS` = `application/src/main/java/com/github/oinsio/gnomish/status`,
`AG` = `adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git`,
`AD` = `adapters/src/main/java/com/github/oinsio/gnomish/adapter`,
`AA` = `adapters/agent/src/main/java/com/github/oinsio/gnomish/adapter/agent`,
`SP` = `subprocess/src/main/java/com/github/oinsio/gnomish/subprocess`,
`OE` = `operatorevent/src/main/java/com/github/oinsio/gnomish/operatorevent`,
`AE` = `A/ending`, a new package of `application`,
`DT` = `domain/src/test/groovy/com/github/oinsio/gnomish/domain`,
`AT` = `application/src/test/groovy/com/github/oinsio/gnomish/app`,
`BT` = `bootstrap/src/test/groovy/com/github/oinsio/gnomish`.

## Context

The motivation is in `proposal.md`, section "Why". This section holds what the code does today,
re-read on 2026-12-23 in the working copy of `fix-torn-pair-read`, and the facts about the
park reason again on 2026-12-24. Nothing was run.

### How a run ends today

| Question | Where it is answered | Evidence |
|---|---|---|
| What does this failure do to a claimed run? | `A/ClaimedRunFailureDispatch.java:126-143` | A switch over exception types. |
| Which exit code does this failure give? | `A/RunExitCodeMapper.java:97-121` | A second switch over the same types. |
| Does this failure print its own message? | `A/RunExceptionReporting.java:55-78`, `:164-176` | Two lists of classes. |
| Is this failure an operator precondition? | `A/OperatorPreconditionRefusals.java:39-49` | One owner, asked at eleven places. |
| Which exit code does a failed ref of a batch give? | `A/TakeBatchOutcome.java:101-106` | Builds a new `RunExitCodeMapper`. |
| Which recovery cause does this crash spend? | `A/take/TakeCrashAbort.java:101-108` | Walks the cause chain. |
| Which exit code does this take result give? | `A/take/TakeExitCodeMapper.java:47-64` | Literals 0 to 17. |
| Which park reason does this escalation have? | `A/take/TakeOutcomeMapper.java:98-107` and `AS/SummaryAccumulatorListener.java:109-116` | Two answers. |

The exit codes are literals in `A/RunExitCodeMapper.java:99-120`,
`A/take/TakeExitCodeMapper.java:49-62`, `A/ServeStartupGates.java:79`, `:107`, `:133`,
`A/BoxesLeftException.java:19`, `A/ConfigurationViolationsException.java:27`, and at the
places that build an `AdmissionStoppedException`.

### How a park is written today

| Place | Call | Claim check | Retry | Result when the tracker is down |
|---|---|---|---|---|
| `A/take/AbortHandler.java:157-167` | `tracker.park` in a `try` | no | no | `AwaitingHuman(INFRA)`, event GF081 |
| `A/take/TakeQuarantinePark.java:110-120` | the same | no | no | `AwaitingHuman(INFRA)`, event GF094 |
| `A/FreshClaimBaseFailures.java:66-77` | the same, for two results (`:51`, `:64`) | no | no | `AwaitingHuman(INFRA)`, event GF141 |
| `A/ResumeLawBinding.java:190-201` | the same | no | no | `AwaitingHuman(INFRA)`, event GF136 |
| `A/TaskTierLaw.java:165-176` | the same, for two results (`:132`, `:162`) | no | no | `AwaitingHuman(INFRA)`, event GF133 |
| `A/TakeDecisionResume.java:136` | `tracker.park`, no `try` | no | no | the tracker's failure escapes into the crash arm |
| `A/take/GuardedPark.java:143-166` | through `TerminalWriteRetry` | yes | yes | the report text is returned, and the callers (`A/TakeEscalationExit.java:126`, `A/TakePauseExit.java:137`) build `AwaitingHuman` |

So seven places park, and all of them report "awaiting a human" for a park the tracker did
not take. For the last row the outcome is on the task branch, and the reconcile of the next
pickup delivers the park. For the first six nothing is on the branch.

### What `answer-tracker-calls-once` leaves this change

Design D12 of that change makes the guard read and the final write one operation of
`A/take/TerminalWriteRetry.java`:
`Result guarded(Tracker tracker, TaskRef ref, InstanceId instanceId, Runnable write)`, with the
sealed result `Confirmed`, `ClaimLost`, `Deferred`, `Refused(TrackerRefusedException cause)`.
`confirm(Runnable)` and the public `ClaimGuard` are gone. Its two callers are `GuardedPark`
and `FinishEffect`. This change adds no caller and changes neither the operation nor its
result. It makes `GuardedPark` the only way to park.

### The place of an abort today

`D/engine/RecordedOutcome.java:42` writes `aborted.failedAt().toString()` into a `String`
field. `AG/state/TaskJsonMapper.java:178-180` writes that text into `task.json`.
`AG/BranchStateReader.java:168-172` builds `new AttemptKey(taskId, thatText, 0)`.
`AS/json/StatusReportJsonMapper.java:104-108` calls `toString` on that key. The comment
at `AG/BranchStateReader.java:150-157` says that the key "was never durable". The version of
the two state files is 2 (`AG/state/StateFileVersionGate.java`, constant `VERSION`).

Version 2 was never released. `git tag -l` shows `v0.1.0` alone. The constant became 2 in the
commit that implements `model-task-run-aggregate`, on the branch this change is written on,
and `docs/releases/v0.2.0.md` describes a release that is not made yet. The stable requirement
"State-file JSON contract v1" already records a precedent: `awaitingApproval` and the attempt
`stop` were "pre-release amendments under version 1".

### How a launched program's ending travels today

`SP/Termination.java` (`EXITED`, `TIMED_OUT`, `INTERRUPTED`) is what a supervised invocation
returns. `sandbox/core/.../ExecHandle.java:92-111` has its own `Wait` (`Exited`, `TimedOut`,
`Interrupted`), without an exit code. `AD/command/CommandRun.java:92-99` turns a `Wait` into
`AD/command/CommandRunOutcome.java` (`Exited`, `TimedOut`, `Interrupted`, `NotStarted`).
`AD/check/CommandProcessRunner.java:116-139` turns that back into a `CommandOutcome` that holds
a `Wait`, an exit code of `-1` for "unknown", and `null` for "not started".
`AD/check/ShellOutcome.java:57-62` and `AA/command/CommandRoundReport.java:111-119` then
compare the exit code with 126 and 127. `SP/HostLauncher.java:116-121` owns the launcher's
rule, and its two callers are `SP/CaptureRunner.java:110` and
`gitobjects/.../GitExec.java:173`.

The stable requirements "Exit-code contract" (`executor/command-executor`) and "The shell
executor runs the command in the task environment" (`verification/verdict-executors`) state
that 126 and 127 are `failed`/`infrastructure`. So reading the code alone is the specified
behaviour for a command that runs through `sh -c`, and not a defect of the two readers. What
is wrong is that the rule has two copies with two sentences, and that neither reader can see a
launcher's refusal.

### One finding the code does not confirm as stated

The review said that the two readers conclude "could not be started" from an exit code that
the launcher's rule says is not enough. The launcher's rule is about the launcher. The two
readers judge the shell, and the stable requirements ask for exactly their reading. The copy
and the two sentences are confirmed. The claim that the reading contradicts a rule of the
project is not, and the owner decided that the reading itself stays (Q1 of the proposal).

### The first write of a task today

`A/GitFreshTaskSupport.java:68-88` catches every `GitTaskRepositoryException` of
`TaskRepository.createTask` and throws a `UsageException`. Its four callers are
`A/GitModeRunner.java:120`, `A/ContainerGitModeRunner.java:77`, `A/TakeFreshClaim.java:106` and
`A/TakeContainerFreshClaim.java:97`. `AG/GitTaskRepository.java:120-137` throws that exception
for a taken branch name and for a missing base commit, and `AG/TaskBranchCreator.java:85`,
`AG/GitTaskRepository.java:313` and the lifecycle commit writer throw it for a refused
`git branch`, a failed `git add -A` and a failed commit. The container implementation,
`AG/GitObjectsTaskRepository.java:145-160`, throws the same exception for the same two
mistakes. The two classes are a declared pair: each carries a `Kept in sync with` marker
(`AG/GitTaskRepository.java:55`, `AG/GitObjectsTaskRepository.java:63`).

### What an earlier decision says about the park reason

Design D8 part 2 of the archived change `model-task-run-aggregate` (archived 2026-12-22) says:
"The park reason keeps its owner, `TakeOutcomeMapper.parkReason(EscalationReport)`. It stays in
`:application`: `ParkReason` is a type of `:gnomish-plugin-api`, which depends on `:domain`, and
the rule is the tracker protocol's ('`take` reads a reply only for this park'), which `run`
does not share." Its single-owner table names two enforcements,
`BT/architecture/EscalationClassificationBoundarySpec.groovy` and
`AT/take/ReturnRuleParkReasonSpec.groovy`. The last revision of this change kept that decision
and kept the whole ending of a run in `application`. D4 below reverses part 2, by the owner's
decision of 2026-12-24.

What the code shows, re-read on 2026-12-24:

- `A/take/TakeOutcomeMapper.java:98-107` is a static method with one exhaustive switch. Its
  parameter is `EscalationReport`, a sealed type of `domain.engine`. Its result is one of
  three constants. It reads nothing else: no tracker, no claim, no state.
- `PA/ParkReason.java` is an enum of three constants with no member.
  `gnomish-plugin-api/build.gradle:48` declares `api project(':domain')`, so every type of
  `domain` reaches an adapter through the one dependency it declares.
- `AS/SummaryAccumulatorListener.java:109` and `:113` write the literals `"CHECKPOINT"` and
  `"ESCALATION"`. `A/RunParkedException.java` carries a boolean `checkpoint()`. These are the
  rule restated for `run`, and both are wrong for "cannot execute" and "cannot verify".
- 162 files name `ParkReason`: 51 in main sources (the type itself among them) and 111 in
  test sources. D14 lists the main sources by file.
- The README of the plugin API records a removed constant of `OperatorEvent` as a break of
  the published surface (its table "Versioning", rows 0.11.0 and 0.13.0). So the ten codes
  that D12 retires are a break of the plugin API by themselves. The last revision said that
  the plugin API was not changed, and that was wrong.

### The line of an unclassified failure today

Every command runs inside `RunExceptionReporting.run(ThrowingAction action, Logger log)`
(`A/RunExceptionReporting.java:115`), called once, at
`bootstrap/src/main/java/com/github/oinsio/gnomish/app/ManualRunRunner.java:115`. For a
failure with no line of its own it prints the literal `gnomish run failed: ` and logs
`gnomish run terminated with an unhandled exception` (`:139-143`). `A/Subcommand.java:85`
answers which of the twelve commands the arguments name, and the reporter is not told. The
stable scenario "An unclassified fault keeps its trace" of `cli/cli-arguments` pins the
words `gnomish run failed: <message>` for "a command", and
`BT/app/BoardCommandOutageSpec.groovy:99` pins them for `gnomish board`.

## Goals / Non-Goals

**Goals:** one value for how a run ended, one classification of a failure, one way to park,
one durable form of the place of an abort, and one value for how a launched program ended.

**Non-Goals:** NG1 to NG15 of the proposal. This design adds no retry loop, no option, no
module and no module dependency. It changes no rule of the engine and no rule that decides
which task is parked.

## Domain model

How a run ended is split between the core and the application, by one rule: a rule about a
type of the core lives in the core, and what belongs to a command lives in `application`.
The engine's outcome and the escalation are types of `domain.engine`. So the ending of a run,
its answers about the task and the park reason live in `domain.engine`, and the escalation
answers its own park reason. An exit code is a number a process returns, a run failure class
is named by exception types, a tracker write is a call of a port, and an operator's line is
text for a console. Those four live in `application`. The ending of a launched program is a
concept of supervision, so it lives in `subprocess`. The park is an operation of a claimed
run, so its owner lives in `application`. The place of an abort is a fact of the task run,
and its type is in `domain` already.

| Concept | Pattern | Why | Type |
|---|---|---|---|
| Run ending | Value object | How one run of a task ended. Two endings with the same members are the same ending. | new `D/engine/RunEnding.java` |
| Park reason | Value object | Why a parked task waits for a human. Exists in the glossary. | `D/engine/ParkReason.java`, moved from `PA/ParkReason.java` |
| Park reason of an escalation | Behaviour of a value object | The escalation answers it from its kind. It needs nothing but the report. | `D/engine/EscalationReport.java`, new method `parkReason()` |
| Place of an abort | Value object | The stage and the attempt of the round whose record could not be written. | `D/engine/AttemptKey.java`, exists |
| Exit code | Value object | The named set of codes a command returns, and the table from a decided ending to its code. | new `AE/ExitCode.java` |
| Run failure class | Value object | The closed set of failures that end a run without an outcome. | new `AE/RunFailureClass.java` |
| Run failure | Value object | One failure, classified: its class, its exit code, the form of its line, and the failure itself, typed for the arm that handles it. | new `A/RunFailure.java` |
| Failure classification | Domain service | From a thrown failure to a run failure. It belongs to no single failure type. | new `A/RunFailureClassifier.java` |
| Guarded park | Domain service | "Park this task if the claim is still ours." Exists. | `A/take/GuardedPark.java` |
| Park result | Value object | Written, claim lost, or owed. | new `A/take/ParkResult.java` |
| Task creation | Value object | Created, task id taken, base unavailable. | new `A/port/TaskCreation.java` |
| Program ending | Value object | Ran to its own exit, not started, cut off, interrupted. | new `SP/ProgramEnding.java` |
| Shell exit convention | Domain service | What 126 and 127 mean after `sh -c`. | new `AD/command/ShellExitConvention.java` |

The name "failure class" is taken. The glossary uses it for the three classes of an executor's
failure (`docs/glossary.md:1043`, `:1298`), and two types carry it:
`FailureClass` of the module `executor-contract` and `D/engine/ExecutionResult.FailureClass`. The new
concept is the **run failure class**, and its type is `RunFailureClass`. Neither name occurs
in the glossary or in the code today.

The run ending is a value with no states, so it has no state table. The park is an operation
with three results, and its table is in D6. Every new term goes into `docs/glossary.md` as
task 9.1: run ending, with its two groups (a decided ending and a stopped run), run failure
class, park owed, program ending, shell exit convention. The entries "Park"
and "Escalation" are corrected there, because both say which exit code `run` returns. The
entry "Park reason" is corrected too: it names the type's new place, and it says "why a
parked task waits for a human", which is true for `run` as well.

Events and commands, in the words the scenarios use: "the run ended" (with its ending), "the
task was parked", "the park is owed", "the claim was lost", "park the task" (the command), "the
program ran to its own exit", "the launcher refused".

## Decisions

**D1. One run ending in the core, which answers for itself. The application holds its tables.**

*Context:* driven by FR1, FR2, G1 and G7. This is the owner's decision of 2026-12-24, and it
replaces the last revision of this decision, which kept the ending in `application`.

`RunEnding` is a sealed interface in `domain` (`D/engine/RunEnding.java`) with eight members
in two groups. `RunEnding.Decided` is a sealed sub-interface for the seven endings the
factory decided by its own rules. `RunEnding.Stopped` is the eighth: the run ended on a
failure that is not the task's, and nothing is recorded against the task.

| Member | Group | The task waits for a human | Taken again by itself | Charges the fuse | Park reason |
|---|---|---|---|---|---|
| `Delivered` | decided | no | no | no | none |
| `Parked(ParkReason)` | decided | yes | no | no | the reason |
| `ParkOwed(ParkReason)` | decided | no | yes | no | the reason |
| `Aborted` | decided | no | yes, after the backoff | yes | none |
| `Revoked` | decided | no | by the new holder | no | none |
| `Skipped` | decided | no | no | no | none |
| `NothingToDo` | decided | no | no | no | none |
| `Stopped` | stopped | no | yes, when what stopped the run is gone | no | none |

The four answers are four methods of the interface: `humanNeeded()`, `takenAgain()`,
`chargesFuse()` and `parkReason()`, which returns an `Optional<ParkReason>`.

`Stopped` has no component. What stopped the run is a run failure class, and that set is
named by exception types of `application` and of the ports (D5). The three answers of a
stopped run are the same for every class, so the core needs none of them.

The application holds the table from an ending to its exit code, in `AE`. It is one
exhaustive switch with no `default` arm:

| Ending | `ExitCode.of(RunEnding.Decided)` |
|---|---|
| `Delivered` | 0 |
| `Parked(ESCALATION)`, `Parked(CHECKPOINT)`, `Parked(INFRA)` | 10, 11, 13 |
| `ParkOwed` | 16 |
| `Aborted` | 12 |
| `Revoked` | 14 |
| `Skipped` | 15 |
| `NothingToDo` | 0 |
| `Stopped` | no row: the code of its run failure (D5) |

The last revision gave the ending a fifth answer, "what the tracker is told", as an enum of
five words. It is dropped. It had no reader: the tracker is written by the owners of the
finish, of the park (D6), of the abort record and of the release, and the ending is the
result of their write, not an instruction to them. `Parked` already says that the tracker
took a park, and `ParkOwed` that it did not.

The exit code of a stopped run is not a function of the ending. The second table of D5 gives
a code to each failure type, and two types of one class may differ (a usage error exits 2 and
a diverged branch exits 5). So `ExitCode.of` takes a `Decided`, and the compiler refuses a
`Stopped` there. No arm guesses and no arm throws.

Three things name their ending:

- The engine's outcome: the factory `RunEnding.of(TaskOutcome)`, in `domain`, returns a
  `Decided`: `Delivered`, `Parked(CHECKPOINT)`, `Parked(report.parkReason())` (D4) or
  `Aborted`.
- The result of a take: `TakeResult.ending()` and `TakeResult.exitCode()`. Each of the ten
  records of `TakeResult` answers both, so a new result does not compile without them. The
  seven results with a decided ending return `ExitCode.of(ending())`. The three stopped
  results return the constant of their class under a claim, as the first table of D5 gives
  it and as `A/take/TakeExitCodeMapper.java:60-62` maps them today: `OperatorPreconditionUnmet`
  is 8, `ProviderHeld` is 17 and `InfrastructureUnavailable` is 16. `TakeResult` keeps its
  payloads (the state, the report text, the condition) and stays the carrier (NG1 of the
  proposal).
- A failure of a command that holds no claim: the run is `Stopped`, and the command reads
  the class, the exit code and the line from the run failure (D5). Nothing asks that ending
  for a code.

`A/take/TakeExitCodeMapper.java` is deleted. Its two callers, `A/TakeRefDispatch.java:81` and
`A/TakeBatchOutcome.java:75`, read `result.exitCode()`.

*Rationale:* the answers above exist today as five switches in three modules, and the two
rows that differ between `run` and `take` differ because no switch could see the other. The
answers about the task are rules about `TaskOutcome` and `EscalationReport`, which are types
of the core. With the ending in the core, the task run aggregate of the sibling
`single-entry-task-run` can ask it without a port.

*Alternatives rejected:* (0) No type: correct the two differences in place and leave the
switches. The next ending is then added to five switches again, and the summary of `run`
keeps its own literal. (1) Keep the whole ending in `application`, with the exit code as a
member, as the last revision of this decision did. It is the strongest alternative. Its
steelman: every reader of the ending is in `application` or above it, so the type loses no
reader there. A member cannot be forgotten, where a table can. The plugin API stays
unbroken. It is rejected for three reasons. The ending carries a `ParkReason`, and the
reason is decided from a type of the core, so the rule stayed outside the core and `run`
restated it (D4). The table of this decision is an exhaustive switch over a sealed type, so
a new ending does not compile without a code, which is the property the member gave. And the
owner decided on 2026-12-24 that the layout between the core and the application comes
before a decision of the day before and before the stability of the plugin API. (2) The
exit code as a member of the ending in `domain`. The core would name the numbers a process
returns, and `ExitCode` would have to move with it. (3) Replace `TakeResult` by `RunEnding`.
The payloads would need a second carrier, and the change
`drive-task-run-over-medium`, which is written, redesigns the result of a run as a whole. (4) `Stopped` carries
the run failure class, with the class in `domain`. The exit code would still not follow from
the ending, and the core would hold a set whose members are told apart by exception types
it cannot see (NG14 of the proposal).

**D2. Exit codes are one enum, and the carriers hold it.**

*Context:* driven by FR4 and M3.

`ExitCode` is an enum in `application` (`AE`) with one constant for each number of the stable
requirements, and the factory `ExitCode.of(RunEnding.Decided)` of D1. The constants are
declared in the order of the numbers: `SUCCESS(0)`, `INTERNAL_ERROR(1)`,
`USAGE(2)`, `PIPELINE_LOAD(3)`, `BOXES_LEFT(4)`, `DIVERGED_BRANCH(5)`, `TASK_NOT_FOUND(6)`,
`SHAPE_REFUSED(7)`, `OPERATOR_PRECONDITION(8)`, `FOREIGN_RANGE(9)`, `PARKED_ESCALATION(10)`,
`PARKED_CHECKPOINT(11)`, `ABORTED(12)`, `PARKED_INFRA(13)`, `REVOKED(14)`,
`REFUSED_OR_SKIPPED(15)`, `DEPENDENCY_UNREACHABLE(16)`, `PROVIDER_HELD(17)`.

The three exceptions that carry a code take the enum and not an `int`. Their constructors
today: `TakeExitCodeException(int exitCode)`, `ServeExitCodeException(int exitCode)`, and
`AdmissionStoppedException`, whose accessor is `int exitCode()`. After: each takes and returns
`ExitCode`. `BoxesLeftException.EXIT_CODE` and `ConfigurationViolationsException.
USAGE_EXIT_CODE` become the enum constants.

Three places turn the enum into a number, each for a reason that the type cannot remove:

| Place | Why it needs the number |
|---|---|
| `A/RunExitCodeMapper.java`, `getExitCode` | Spring's `ExitCodeExceptionMapper` returns an `int`. It returns `classifier.classify(exception).exitCode().number()`. |
| `A/ConfigurationViolationsException.java:47`, `getExitCode` | Spring's `ExitCodeGenerator` returns an `int`. The exception is raised before the application context exists, so no mapper sees it. |
| `A/TakeBatchOutcome.java:109`, `describe` | The batch summary prints "tool failure (exit N)" for the operator. |

`A/TakeBatchExitCode.java:34-43` picks the smallest code that is not zero by comparing
numbers. After: it compares `ExitCode` values in their declared order, which is the order of
the numbers, and returns an `ExitCode`. It calls no `number()`.

*Rationale:* a number that travels as `int` can be written anywhere. With the enum as the
parameter type, a new code is a new constant in one file.

*Alternatives rejected:* (0) No type: named `int` constants in one class. A caller can still
pass `1`. (1) One enum for each command. `run` and `take` share thirteen of their codes, and
the requirement "Shared codes mean the same in run" already asks for one meaning.

**D3. Two differences are removed, and three are stated.**

*Context:* driven by FR5, FR6 and FR7. The owner accepted both removed differences (Q4 and
Q5 of the proposal).

- A park exits by its reason in every command. `RunParkedException.checkpoint()` (a boolean,
  read at `A/RunExitCodeMapper.java:108`) is replaced by the `RunEnding.Parked` the exception
  carries, and the mapper returns `ExitCode.of` of it. So `gnomish run` exits 13 for "cannot
  execute" and for "cannot verify". The owner accepted both this and the next item.
- An unmet operator precondition exits 8 at the startup of `serve`:
  `A/ServeStartupGates.java:107` throws `ServeExitCodeException(ExitCode.OPERATOR_PRECONDITION)`.
  The two other startup failures of that class (`:79`, a default branch that cannot be
  bound, and `:133`, a tracker that cannot be provisioned) keep `INTERNAL_ERROR`, which is
  what `take` returns for a failure before a claim.
- Stated: an unexpected failure is 1 without a claim and the abort protocol under one. The
  abort record and the fuse are comments in the tracker thread of the task, and `run` has no
  such thread.
- Stated: a foreign range is 9 from `run --resume` and a park (13) under a claim, because
  `run` has no tracker to park in.
- Stated: a pipeline mismatch is an internal error of `run` with exit code 1, and a park as
  `INFRA` with exit code 13 under `take`. `A/RunnerOutcomeLoop.java:129` throws
  `InternalErrorException` for it, and the stable requirement "Outcome loop with in-process
  resume" calls it "unreachable in-process". `run` loads the pipeline and runs the engine in
  one process, so the pipeline cannot change under the run. Design D8 of
  `model-task-run-aggregate` names this as "a rule of the command". This change keeps the
  rule and edits neither `RunnerOutcomeLoop` nor `EscalationResume`.

*Rationale:* a script that drives `run` and one that drives `take` should branch on the same
numbers. Code 8 means "the operator fixes it, a retry will not", which is as true for a
daemon as for a single run, and a supervisor needs a code to not restart on.

*Alternatives rejected:* (0) Keep both differences and write their reasons down. No reason
could be found: the comment at `A/ServeStartupGates.java:99-107` gives none, and
`RunExitCodeMapper` simply never asks for the park reason. (1) Make `take` exit 10 for every
escalation, as `run` does. It is the strongest alternative, since it breaks no script of
`run`. It is rejected because the requirement "Infra park exit" of `tracker/tracker-take` and
the operator guide have told operators of `take` since the first release that 13 means "fix
the environment, then return the task", and because the reason is the more useful fact.
(2) Make `run` exit 13 for a pipeline mismatch too. It would contradict a stable requirement
for a case that cannot arise, and an internal error is the truthful report of a state the
process should never reach.

**D4. The park reason moves to the core, and the escalation answers it.**

*Context:* driven by FR3, UX3, G1 and G7. This decision reverses design D8 part 2 of the
archived change `model-task-run-aggregate`, quoted in the Context. The owner decided it on
2026-12-24. Parts 1 and 3 of that decision stand.

The archived decision gives two reasons for keeping the rule in `application`. Each was
checked against the code.

- "`ParkReason` is a type of `:gnomish-plugin-api`, which depends on `:domain`." This says
  where the type was put. It is no constraint on where the type can be:
  `gnomish-plugin-api/build.gradle:48` declares `api project(':domain')`, so a type of
  `domain` reaches every adapter through the one dependency it declares. The port already
  names types of `domain` in its signatures. The move keeps the direction of the
  dependency, and it costs an adapter one import.
- "The rule is the tracker protocol's, which `run` does not share." What `run` does not
  share is the reading of a reply: `take` reads a reply only for an `ESCALATION` park, and
  `run` asks `TaskRun.replyRequired`. That part holds, and it stays where it is. The rule
  from the kind of an escalation to its reason is another rule, and `run` did share it:
  `AS/SummaryAccumulatorListener.java:113` and `A/RunParkedException.java` restate it, each
  by its own literal, and both are wrong for three kinds. That divergence is the defect
  this change exists to end. The owner decided that `run` answers as `take` does (D3). A
  rule that both commands apply to a type of the core is a rule of the core. So the second
  reason no longer holds.

The steelman of the archived decision, and of the last revision of this change, which kept
it. The park reason is defined as "why the tracker shows a task as awaiting a human"
(`docs/glossary.md:817`). It is a word of the tracker's vocabulary and a parameter of the
port every tracker adapter implements. Kept beside the port, the port is complete in one
package and the published API does not break. The defect of `run` can be cured without a
move: `run` becomes a reader of the owner in `application`, since both readers are in
`application` already. The decision was one day old, and nothing had shown it wrong.

Why it is reversed all the same. Making `run` a reader cures the literal and leaves the
cause: a rule about `EscalationReport` that the core cannot ask. The run ending carries the
reason, so the ending had to stay outside the core with it (D1), and the engine's outcome
could not name its own ending. The sibling `single-entry-task-run` models the task run in
the core and would have reached the reason through `application` again. The owner weighed
that against the break and decided for the layout: the two governing goals are that the
application does what its specifications require and that the code is easy to maintain,
and a decision of the day before and the interface of the pluggable trackers may change
for them.

What changes:

| What | Today | After |
|---|---|---|
| The type | `PA/ParkReason.java`, package `app.port.tracker` | `D/engine/ParkReason.java`, package `domain.engine`. The same three constants in the same order. Its comment says why a parked task waits for a human. |
| The rule | `TakeOutcomeMapper.parkReason(EscalationReport)`, a static method with one switch (`A/take/TakeOutcomeMapper.java:98-107`) | `EscalationReport.parkReason()`, an abstract method of the sealed interface. Each of the six records answers with a constant. There is no switch, and a seventh kind does not compile until it answers. |
| The callers of the rule | `A/TakeEscalationExit.java:112`, `A/TakeLoadedBranchRoutes.java:218`, `A/TakeDecisionResume.java:78`, `A/EscalationParkComment.java:104` | Each calls `report.parkReason()`. New callers: `RunEnding.of(TaskOutcome)` (D1) and, through it, `AS/SummaryAccumulatorListener.java` and `A/RunParkedException.java`. |
| `TakeOutcomeMapper.map(TaskOutcome)` and its private `mapEscalated` | No caller in main sources. The comments of `A/TakeFinishReport.java:18-19`, `A/TakePauseExit.java:19-20`, `A/TakeEscalationExit.java:17-18` and `A/take/TakeExitCodeMapper.java` point at it. | Deleted with the class. It is a placeholder mapping that the three exits bypass, as its own comment says. `RunEnding.of` is the mapping in use. |
| `TaskRun.replyRequired` (`D/engine/TaskRun.java:154`) | A static method of the task run | Not changed (NG14 of the proposal). |

The two specs that guarded the archived decision:

| Spec | Its duty | After |
|---|---|---|
| `BT/architecture/EscalationClassificationBoundarySpec.groovy` | No file but the listed ones tells the kinds of an escalation apart. | Rewritten in its list and its comment. The row of `TakeOutcomeMapper.java` is removed, because the file is gone. No row replaces it: `EscalationReport.java` holds no `case` and no `instanceof`, since each record answers by a constant. The duty stays and grows: a file that decides a park reason by a switch over the kinds is refused, the summary of `run` included. |
| `AT/take/ReturnRuleParkReasonSpec.groovy` | A kind that needs a reply parks as `ESCALATION`. | Deleted in `application` and rewritten as `DT/engine/ReturnRuleParkReasonSpec.groovy`, with the same samples. It asks `report.parkReason()` and `TaskRun.replyRequired`. Its duty stays, because the two rules stay two methods. It keeps the marker of the stable scenario "A kind that needs a reply parks as an escalation". |

Three more specs name the old owner. `AT/take/TakeOutcomeMapperSpec.groovy` is deleted, and
its feature for `parkReason` (`:77`) becomes `DT/engine/EscalationParkReasonSpec.groovy`.
`AT/EscalationAsksHumanCharacterisationSpec.groovy` and
`AT/TakeLoadedBranchRoutesSpec.groovy:220-246` ask the report.

The note of the stable requirement "A returned task continues by one rule"
(`pipeline/stage-engine`) says that `take` reads a reply only for an `ESCALATION` park, and
that this is the tracker protocol's rule. It speaks of the reading of a reply, so it stays
true and the requirement is not modified. The delta of `pipeline/stage-engine` adds one
requirement: an escalation answers its own park reason.

The two assemblers of a task summary take the reason from the same answer.
`AS/TaskSummary.java:28` carries the reason as a `String` today, and it becomes a
`ParkReason`. `AS/SummaryAccumulatorListener.java:109`, `:113` lose their literals and ask
`RunEnding.of(outcome).parkReason()`. `A/take/TaskSummaryAssembler.java:79` passes the reason
of the result and no longer calls `name()` on it. The renderer of the summary line prints the
name of the reason, as it does today, so the printed line of `take` does not change, and the
line of `run` changes only where the reason was wrong.

The words a park reason is printed with elsewhere are not changed:
`application/.../board/BoardLabels.java:69-75` and
`application/.../serveobservability/json/LedgerJsonMapper.java:218-225` keep their tables
(NG14 of the proposal).

The plugin API takes one breaking version. Its published surface is the module together
with the types of `domain` and of `operatorevent` it exposes, and this change alters it in
these groups of `tasks.md`:

| Group | Changed or removed | Added |
|---|---|---|
| 2 and 3 | `app.port.tracker.ParkReason` is removed. The parameter of `Tracker.park`, the component of `TrackerTaskState.AwaitingHuman` and the parameter of `TrackerHealthTracker.park` name the type of `domain`. | `domain.engine.ParkReason`, `domain.engine.RunEnding`, `EscalationReport.parkReason()` |
| 5 | Ten constants of `OperatorEvent` (D12) | `OperatorEvent.CLAIM_RELEASE_FAILED` |
| 6 | The component `failedAt` of `RecordedOutcome.Aborted` changes its type (D7), where the type is exported | `AttemptKey.label()` |
| 8 | None | None: the words of `RunState` and `BranchShape` do not change (D11) |

The stable requirement "Surface growth is additive and re-baselined" of
`plugin/plugin-api-contract` asks for a MINOR bump before 1.0, with the break named in the
build script and the baseline regenerated in the same change. So one task, 9.5, runs after
the last change of the surface, as design D24 of `model-task-run-aggregate` did. The version
follows the one-version rule of the series (design D16 of `model-task-coordination`): the
published interface breaks once for the series, and its version is raised once. The first
change of the series that reaches its task of closing the published interface raises the
version and writes the row in the table "Versioning" of `gnomish-plugin-api/README.md`. A
later change of the series reads the newest row of that table. When the row names a change
of this series, it raises nothing and adds its breaks to that row and to the comment of the
build script. Task 9.5 does the one or the other, corrects the surface table of that file
(`gnomish-plugin-api/README.md:36` lists `ParkReason` in the family of the tracker port),
corrects the import of the sample plugin
(`gnomish-plugin-api/sample/src/main/java/com/github/oinsio/gnomish/sample/SampleTracker.java:15`),
and regenerates the baseline. Until that task the compatibility gate is red on purpose, and
no per-task verification of the earlier groups runs it.

*Rationale:* the defect is a rule about a type of the core that lived outside the core, so
the command that could not see it wrote it again. The cure is to put the rule where its
type is. A sealed type that answers for itself needs no switch and no gate against a
second one.

*Alternatives rejected:* (0) No mechanism: correct the literal of
`AS/SummaryAccumulatorListener.java:113` into a second switch over the kinds. It is a second
owner, and `EscalationClassificationBoundarySpec` would refuse the file. (1) Keep the owner
in `application` and make `run` its reader, as the last revision did. It is the strongest
alternative, and its steelman is above. It is rejected because it leaves the rule outside
the core and the ending with it. (2) Move the rule and leave `ParkReason` in the plugin
API. It cannot be built: `domain` cannot name a type of a module that depends on it. (3) A
second enum in `domain` with a converter to the port's enum. It is a new pair of twins,
which is the defect this change removes. (4) A static `TaskRun.parkReason(EscalationReport)`
beside `replyRequired`. It keeps a switch where a method of the report needs none, and it
keeps `TaskRun.java` an owner of two rules about another type.

**D5. A failure is classified once, by one function, and nothing else changes.**

*Context:* driven by FR8, FR9, NFR-O3 and M2.

The rule of this decision: the classification gives the fate of a failure one owner. It does
not change which exit code a failure gets or what a claimed run does with it. The only
exceptions are the four alterations the proposal lists in "What Changes". The table below was
rebuilt from `A/RunExitCodeMapper.java:97-121`, `A/RunExceptionReporting.java:55-78`, `:164-176`
and `A/ClaimedRunFailureDispatch.java:126-143`. Every row is equal before and after, or it
names its alteration.

`RunFailureClass` is an enum in `application` (`AE`). It stays there, because its members
are told apart by exception types of `application` and of the ports. The class says what a
claimed run does:

| Class | Under a claim | Charges the fuse |
|---|---|---|
| `OPERATOR_PRECONDITION` | the claim is released, the run ends `Stopped` with exit 8 | no |
| `PROVIDER_HOLD` | the hold is recorded, the claim is released, exit 17 | no |
| `DEPENDENCY_UNREACHABLE` | the claim is released, exit 16 | no |
| `REFUSED_REQUEST` | the claim is released, the failure is thrown on with its own code | no |
| `QUARANTINE` | the task is parked as `INFRA` through D6 | no |
| `PERSISTENCE` | the abort protocol | yes |
| `CRASH` | the abort protocol | yes |

`CRASH` is every failure that has no arm of its own under a claim. That is the `default` arm
of the dispatch today, and it stays the default.

The line forms below: "own" is the failure's own message with no stack trace, "reported" is
no line because the command already printed its report, "generic" is the line `gnomish run
failed: …` with the stack trace in the log, "hold" is the line of a provider hold.

| Failure type | Class | Today without a claim: code, line | Today under a claim | After |
|---|---|---|---|---|
| the six types of `OperatorPreconditionRefusals.kindOf` | `OPERATOR_PRECONDITION` | 8, own | released, exit 8 | equal |
| `ProviderHoldRefusal` | `PROVIDER_HOLD` | 17, hold | recorded, released, exit 17 | equal |
| `BranchLocationUnavailableException` | `DEPENDENCY_UNREACHABLE` | 1, generic | released, exit 16 | equal |
| `UsageException` | `REFUSED_REQUEST` | 2, own | released, thrown on, exit 2 | equal |
| `DivergedBranchException` | `REFUSED_REQUEST` | 5, generic | released, thrown on, exit 5 | equal |
| `BranchQuarantineException` | `QUARANTINE` | 9, own | parked as `INFRA`, exit 13 | equal in its arm. The park is guarded: alteration 3 |
| `BoundaryViolationException` | `QUARANTINE` | 1, generic | parked as `INFRA`, exit 13 | equal in its arm. The park is guarded: alteration 3 |
| `FirstWriteFailedException` (new, D8) | `PERSISTENCE` | the failure is a `UsageException` today: 2, own | released, exit 2 | 12, own. Under a claim the abort protocol: alteration 4 |
| `PipelineLoadFailedException` | `CRASH` | 3, own | the abort protocol | equal |
| `BoxesLeftException` | `CRASH` | 4, reported | the abort protocol | equal |
| `TaskNotFoundException` | `CRASH` | 6, reported | the abort protocol | equal |
| `BranchShapeRefusedException` | `CRASH` | 7, reported | the abort protocol | equal |
| `ConfigurationViolationsException` | `CRASH` | 2, own, from its own `getExitCode` (D2) | the abort protocol | equal |
| `InternalErrorException`, `UsageTotalsMismatchException`, `DefaultBranchUnboundException`, `GitVersionRefusedException`, `UnsupportedStateFileVersionException` | `CRASH` | 1, own | the abort protocol | equal |
| `DashboardDisabledException`, `DoctorFailedException`, `ExecutorVerifyFailedException` | `CRASH` | 1, reported | the abort protocol | equal |
| `GitTaskRepositoryException` and every type not named here | `CRASH` | 1, generic | the abort protocol | equal |
| carrier `TakeExitCodeException`, `AdmissionStoppedException` | none: the ending was decided | the code carried, reported | the abort protocol | equal |
| carrier `ServeExitCodeException` | none | the code carried, reported | the abort protocol | equal. The startup gate carries 8 where it carried 1: alteration 2 |
| carrier `RunParkedException` | none | 10 or 11, reported | the abort protocol | 10, 11 or 13 by the park reason: alteration 1 |
| carrier `DecisionRequiredException` | none | 10, reported | the abort protocol | equal |
| carrier `AbortedException` | none | 12, generic | the abort protocol | equal |

After the sibling `single-entry-task-run` a manual `run --resume` no longer ends with
`UnsupportedStateFileVersionException` or a parse fault for a task branch. It prints the shape
report and ends with `BranchShapeRefusedException`, exit code 7, by the owner's decision of
2026-12-24 that a task record that cannot be read has one exit code. `gnomish usage` still ends
with the exception and exit code 1. That sibling declares the change; the rows above describe the
exception types, which keep their codes.

Four of these rows were missing from the first form of the table:
`DefaultBranchUnboundException`, `GitVersionRefusedException`,
`UnsupportedStateFileVersionException` and `ConfigurationViolationsException`. Each prints its
own message today (`A/RunExceptionReporting.java:59-62`) and keeps doing so. So `gnomish usage`
on a branch of an older version still prints `task.json: unsupported version …` with no stack
trace and exits 1.

Three rows would have changed in the first form and do not: a `GitTaskRepositoryException`
outside the first write stays 1 (it reaches `status`, `usage` and `run --resume`), a
`BranchLocationUnavailableException` without a claim stays 1, and a
`BoundaryViolationException` without a claim stays 1. A pipeline that does not load keeps the
abort protocol under a claim: it fails every pickup, and the fuse is what ends the retries.

`RunFailureClassifier.classify(Throwable)` in `application` returns a `RunFailure`. It is a
sealed type with one member for each arm of the claimed dispatch. Each member carries the
failure typed as its arm needs it, so the dispatch names no failure type:

| Member of `RunFailure` | Class | What the arm of `A/ClaimedRunFailureDispatch.java` receives |
|---|---|---|
| `PreconditionUnmet(DaemonConditionKind kind, RuntimeException refused)` | `OPERATOR_PRECONDITION` | `preconditionUnmet(order, kind, refused)`, as at `:149` |
| `ProviderHeld(ProviderHoldRefusal held)` | `PROVIDER_HOLD` | `providerHeld(order, held)`, as at `:173` |
| `OriginUnreachable(BranchLocationUnavailableException outage)` | `DEPENDENCY_UNREACHABLE` | `TaskBranchLookupOutage.release(tracker, ref, outage)`, as at `:138` |
| `RequestRefused(RuntimeException deliberate)` | `REFUSED_REQUEST` | `releaseBestEffort(order, deliberate)`, as at `:212` |
| `BranchQuarantined(BranchQuarantineException quarantine)` | `QUARANTINE` | `quarantinePark.onQuarantine(order, quarantine)` |
| `BoundaryViolated(BoundaryViolationException violation)` | `QUARANTINE` | `quarantinePark.onViolation(order, violation)` |
| `Unhandled(RuntimeException asArrived, RecoveryCause cause)` | `PERSISTENCE` or `CRASH` | `crashAbort.onCrash(order, run failure)` |

Every member answers `failureClass()`, `exitCode()` (the code without a claim) and `line()`
(the form of the operator's line: `OWN_MESSAGE`, `ALREADY_REPORTED`, `GENERIC_WITH_STACK`,
`HOLD_LINE`). A run that a failure ends without a claim is `RunEnding.Stopped` (D1), and
nothing reads that ending, so no member builds it. A carrier of a decided ending classifies
to `Unhandled` with the code it carries. The dispatch switches over the seven members, and the compiler names a
member it does not handle.

`OperatorPreconditionRefusals` stays the owner of "which precondition", because the daemon
conditions need the kind. The classifier is its caller for the class. Its callers in `serve`
(`A/ServePreconditions.java:100`, `:123`, `:165`, `A/serve/DaemonConditions.java:90`,
`A/serve/FeedOutageRetry.java:91`, `A/serve/DeliveredBranchPass.java:183`) ask for the kind
and are not changed (NG3 of the proposal).

The two lists of `A/RunExceptionReporting.java:55-78` are deleted, and `calmLine` (`:164`)
switches over the form of the line. Its private `heldBy` (`:190-195`) reads the hold from the
member `ProviderHeld`. `A/take/TakeCrashAbort.java:101-108` reads the recovery cause from the
run failure it is handed. `A/TakeBatchOutcome.java:101-106` asks the classifier, and no longer
builds a mapper. `A/FirstBoxStep.java:44` asks the classifier.

`BranchRecoveryFailedException` wraps the failure of a repair. The dispatch unwraps it today
(`A/ClaimedRunFailureDispatch.java:127`) and the crash arm reads the wrapper for the recovery
cause. The classifier does both: it classifies the wrapped failure and sets the recovery
cause from the wrapper. `Unhandled` keeps the failure as it arrived, the wrapper included,
which is what the crash arm is handed today (`:141`).

One place keeps naming two carriers after this change, as a listed exemption of the gate of
D14: `A/RunExceptionReporting.java:121-125` logs the stop record that `RunParkedException` and
`DecisionRequiredException` carry. It reads a payload and classifies nothing.

*Rationale:* the lists are four readings of one fact, and a type missing from one of them is
a silent change of behaviour. One function with one table can be read in one screen and
tested with one data table. The table is also the proof that the move changes nothing: each
row is a row of the classifier's spec.

*Alternatives rejected:* (0) No classifier: keep the four lists and add a gate that compares
them. The gate would need to know that the lists should agree, which is the table again. (1)
Each failure type answers its own class, through an interface the exceptions implement. It is
the strongest alternative, since the compiler would then ask every new failure for a class.
It is rejected because six of the types are declared in `domain` and in the port modules,
which must not know exit codes of a command or the form of a console line, and because a
third-party exception would still need the fallback. (2) Let the class alone decide the exit
code without a claim, as the first form did. It moved three failure types to other codes and
four to another arm, none of which the proposal declared. (3) A `RunFailure` that carries
only the class, the code and the line. The arms of the dispatch take typed failures, so the
dispatch would test the type again, and the gate of D14 could not hold.

**D6. One guarded park, with three results.**

*Context:* driven by FR10, FR11, FR12, NFR-R1, NFR-R2, NFR-O1 and G2. It builds on design D5
and D12 of `answer-tracker-calls-once`, which must be archived first.

`A/take/GuardedPark.java` becomes the only place that calls `Tracker.park`, and the only
place from which a `TakeResult.AwaitingHuman` can come. Its entry today:

`static String attempt(TakeOrder order, ParkReason reason, ParkText text, TerminalWriteRetry
retry, ParkTransition transition, Logger log, String kind)`

After: the same seven parameters, with `kind` typed as a new enum `ParkPlace`, and the return
type `ParkResult`:

| What the guarded write returns | `ParkResult` | Result of the run | Event |
|---|---|---|---|
| `Confirmed` | `Written(report)` | `AwaitingHuman(state, reason, report)` | none |
| `ClaimLost` | `ClaimLost()` | `Revoked` | `PARK_SKIPPED_CLAIM_LOST` (GF089), WARN |
| `Deferred` | `Owed(report, GIVEN_UP)` | `ParkOwed` | `PARK_UNWRITTEN_AFTER_RETRIES` (GF090), ERROR |
| `Refused(cause)` | `Owed(report, REFUSED)` with the tracker's words | `ParkOwed` | the code `answer-tracker-calls-once` adds for a refused park, ERROR |
| no write is made: the landing probe found the park in the tracker already (a recovered park, `A/take/GuardedPark.java:129-141`) | `Written(report)` | `AwaitingHuman(state, reason, report)` | none |

`ParkResult.result(TaskState finalState, ParkReason reason)` is the one function that builds
the three results. `TakeResult` gains
`ParkOwed(@Nullable TaskState finalState, ParkReason reason, String report, UntrustedText cause)`.
`TakeResult.Revoked` takes a nullable state, as `AwaitingHuman` and `Aborted` already do,
because three of the places below have none.

`ParkPlace` names who asked: `ESCALATION`, `CHECKPOINT`, `RECONCILE`, `ABORT_FUSE`,
`QUARANTINE`, `FRESH_BASE`, `RESUME_BASE`, `BASE_LAW`, `RESTATED_QUESTION`. Its word is a
field of the three log lines.

A park that has no step on the branch uses a named factory, `ParkTransition.unrecorded()`. It
is the form `A/TakeEscalationExit.java:82` and `A/TakePauseExit.java:87` already write inline:
a fresh transition whose intent is "delivered" and whose receipt does nothing. No new variant
of `ParkTransition` is added. For such a park the landing probe answers "absent", because no
earlier process can have written it.

A run that owes a park and recorded its outcome on the branch is covered by what exists: the
branch keeps the outcome as "tracker-write pending", and `A/TakeReconcile.java:118` delivers
the park at the next pickup. A run that owes a park and recorded nothing leaves the claim to
expire. The reaper returns the task, the next pickup meets the same failure, and that pickup
parks. For a tripped fuse this holds because the trip itself writes no abort record
(`A/take/AbortHandler.java:139-143`), so the count is still one short of the threshold and the
next crash trips it again.

The operator's line of a park owed is written by the command the result ends, as for the
other results (`A/TakeRefDispatch.java`), and by the slot's outcome log under `serve`
(`A/serve/SlotOutcomeLog.java`).

*Rationale:* the guard and the retry already exist and are correct. The defect is that six
places do not use them, and that the seventh throws its answer away.

*Alternatives rejected:* (0) No mechanism: keep the six calls and only change their result
to "park owed" when the call throws. The park would still be tried once, and a zombie whose
claim was taken over would still write over the new holder's state. (1) Record the owed park
on the task branch, so that the reconcile makes it up without waiting for the lease. It is
the strongest alternative, because the task would be parked sooner. It is rejected because
four of the six places run before the branch can carry a record (the base or the law could
not be bound, or the branch is quarantined), and a state made up for the occasion is what
design D14 of `fix-untruthful-operator-reports` removed. (2) Release the claim when the park
is owed. The tracker is the thing that did not answer, so the release would fail too, and
the release does not shorten the wait (the reaper returns the task after the claim's time to
live either way). (3) A new class beside `GuardedPark` for parks without a branch step. Two
owners of one rule.

**D7. The place of an abort is a typed value with two fields in `task.json`, under version 2.**

*Context:* driven by FR13, FR14, FR15, NFR-R3 and G3.

`RecordedOutcome.Aborted` is `Aborted(String failedAt, UntrustedText cause)` today. After:
`Aborted(AttemptKey failedAt, UntrustedText cause)`. `RecordedOutcome.of` passes the key and
calls no `toString`. No new type is added: `AttemptKey(taskId, stage, attempt)` is the value.

In `task.json` the field `outcome.failedAt` becomes the object
`{"stage": "<stage>", "attempt": <n>}`. The task id is not repeated: the reader takes it from
the record's own task id, as it does for the context. `AG/state/TaskOutcomeDto.java:62`
changes from `Aborted(String type, String failedAt, String cause)` to a nested record for the
place. A text in that field is refused as malformed, by the DTO, with the file and the field
named, as `MalformedStateFileException` does for an absent required field.

The version of the task branch format stays 2. Version 2 was never released (Context: one
tag, `v0.1.0`), so the field is corrected before the release, as `awaitingApproval` and the
attempt `stop` were corrected under version 1. `docs/adr/0025-breaking-changes-below-1-0.md`,
item 3, asks for a raised number when "a format changes incompatibly". Its purpose is that a
released build never guesses at a file of another release. No released build reads or writes
version 2, so no such build can meet the new field.

What a branch written by an unreleased build of version 2 gets, said plainly. Only a branch
whose recorded outcome is `aborted` holds the old text. Such a branch exists only where a
build of this branch ran, which is the project's own runner. The new reader refuses the file
as malformed. A malformed state file is an unreadable envelope
(`AG/BranchTipFactsReader.java:144-146`), and the branch classifies as `Corrupt`
(`D/branch/BranchShapeClassifier.java:153`). A pickup parks the task once with the diagnosis,
which names the file and the field, and runs no round. `gnomish status <task>` prints the
shape and exits 7. The operator restarts the task by the steps `docs/releases/v0.2.0.md`
already gives for a refused branch. Every other branch of version 2 is read as before.

In the other direction, an older unreleased build that meets the new object fails to bind
the file and refuses the branch the same way. It fails closed.

The owner stated on 2026-12-24 that the tag `v0.2.0` is not set until this work is done and
tested. So the correction under version 2 is decided, and nothing is asked of the owner.
Task 6.1 still runs `git tag -l v0.2.0` first, as a guard that costs one command. If the tag
exists by then, version 2 is released, this decision no longer holds, and the group stops
and returns to `/opsx:update` for the bump to version 3.

In the status report `AS/Outcome.java:67` keeps `Aborted(AttemptKey failedAt, …)`.
`AG/BranchStateReader.java:168-172` passes the key it read. `AttemptKey` gains `label()`,
which returns `<stage>#<attempt>`, and `AS/json/StatusReportJsonMapper.java:107` writes
`label()` into `failedAt` and the two parts into `failedStage` and `failedAttempt`.
`OutcomeDto.Aborted` gains the two fields. The status contract stays version 1:
`docs/adr/0016-json-contract-versioning.md` calls a change breaking when a reader of the
released version could misread the new document. `failedAt` was and stays a text, described
as "human-readable identity of the round", and the two fields are additions. Task 6.4 checks
whether the reference files carry an aborted outcome and regenerates them if they do.

*Rationale:* a format must be written by code that someone decided on. The generated
`toString` of a record changes when a component is added.

*Alternatives rejected:* (0) No format change: keep the text and parse it on read. A reader
would then depend on the printed form of a record for ever, which is the defect. (1) Raise
the format to version 3, as the first form of this decision did. It is the strongest
alternative, because it is what ADR 0025 asks for a released format, and the gate would
refuse an old branch by its number with one sentence. It is rejected because it would refuse
every task in flight, also the ones that hold no aborted outcome, for a version no operator
ever received, and because release 0.2.0 would then ship version 3 with notes that explain a
version 2 nobody saw. (2) A new field `failedRound` beside the old text, with the old field
no longer written. ADR 0025 rules out an additive-only form kept for the sake of an earlier
build. (3) A new value type `AbortPlace(stage, attempt)`: `AttemptKey` already is that value,
and the task id it adds is known to every reader.

**D8. The first write of a task returns what happened, in both implementations.**

*Context:* driven by FR16, UX6 and G5. This takes up NG6 of `answer-git-questions-once`.

The port method today: `void createTask(TaskContext context, ObjectId lawCommit, BasePin pin,
TaskState initialState)` (`A/port/TaskRepository.java:71`). After: it returns `TaskCreation`,
a sealed type in the port's package with three members: `Created()`, `TaskIdTaken(String
taskId)` and `BaseUnavailable(String baseCommit)`. The names say what the core knows. They
do not say "branch", so no git concept gets a type in `application`.

Its implementations are `AG/GitTaskRepository.java:120`, `AG/GitObjectsTaskRepository.java:142`
and the two decorators `AG/PushBestEffortTaskLifecycleStore.java:70` and
`AG/PushBestEffortTaskRepository.java:75`. The two repositories are a declared pair (Context),
and both get the same change:

| Implementation | Today | After |
|---|---|---|
| `AG/GitTaskRepository.java:124-137`, the host | throws `GitTaskRepositoryException` for `BranchCreationResult.AlreadyExists` and `BaseCommitMissing` | returns `TaskIdTaken` and `BaseUnavailable` |
| `AG/GitObjectsTaskRepository.java:145-160`, the container | throws `GitTaskRepositoryException` when the ref is present and when the base does not resolve | returns `TaskIdTaken` and `BaseUnavailable` |

Every other failure of either stays a `GitTaskRepositoryException`. The two decorators pass
the result on.

`A/GitFreshTaskSupport.java:68-88` turns the two refusals into a `UsageException`, each with
its own sentence and its own advice. Its catch of `GitTaskRepositoryException` stays and
changes what it throws: a new `A/FirstWriteFailedException`, which carries the cause and its
message. The classifier of D5 gives that type the class `PERSISTENCE` and the code 12. So a
`GitTaskRepositoryException` raised anywhere else keeps the code it has today, 1, and only
the first write of a task moves from 2 to 12.

*Rationale:* the catch could not tell the operator's two mistakes from git's failures,
because all of them arrived as one exception. Its message lists three cases and asks the
operator to guess.

*Alternatives rejected:* (0) No result type: two new exception types for the two mistakes,
and the catch narrowed to them. It works, and it keeps a normal answer of the port in an
exception, which the question owners of `answer-git-questions-once` just moved away from.
(1) Classify by the message of the exception. It is a reading of text. (2) Delete the catch
and give every `GitTaskRepositoryException` the code 12, as the first form did. It is the
strongest alternative, because it needs no wrapper. It is rejected because the same exception
ends `gnomish status`, `gnomish usage` and `run --resume` with 1 today, and code 12 is in the
family "the factory reached a legitimate outcome", while the stable scenario "Each tool
failure has its exit code below 10" puts a tool's own failure below 10. (3) Change one
implementation only. The container path would then report a taken task id as a failed write,
with exit 12 from `run` and a charged fuse under a claim, which is the opposite of FR16.

**D9. How a launched program ended is one value in `subprocess`.**

*Context:* driven by FR17, FR18 and G4. Consistent with design D1 and D2 of
`answer-git-questions-once` (an unanswered question carries the `Termination`) and design D12
of `own-sandbox-box` (`Termination.ranToOwnExit()` in `subprocess`).

`SP/ProgramEnding.java` is a sealed interface with four members: `Exited(int exitCode)`,
`NotStarted(String why)`, `CutOff()` and `Interrupted()`. It has one query,
`ranToOwnExit()`, true for `Exited` alone, and two factories:

- `ProgramEnding.of(Termination ending, int exitCode, String output)`: for `EXITED` it asks
  the launcher's rule (`HostLauncher.couldNotExec`) and returns `NotStarted` with the
  launcher's line, or `Exited` with the code. For `TIMED_OUT` and `INTERRUPTED` it returns
  `CutOff` and `Interrupted`. It asks `Termination.ranToOwnExit()`, which `own-sandbox-box`
  adds, so the three changes share one test.
- `ProgramEnding.notStarted(String why)`: for a start the environment refused.

The launcher's rule keeps its owner, `SP/HostLauncher.java:116-121`. Its callers become
three: `SP/CaptureRunner.java:110`, `gitobjects/.../GitExec.java:173` (both unchanged) and
the factory above.

`AD/command/CommandRunOutcome.java` changes from a sealed interface with four records to one
record: `CommandRunOutcome(ProgramEnding ending, String outputTail, Duration elapsed)`.
`AD/command/CommandRun.java:92-99` builds the ending once, from the handle's `Wait`, its exit
code and the output tail, which holds the launcher's line when the launcher refused (the
streaming waiter carries it there, as the comment of `SP/ProcessLaunch.java:49-58` says).
`CommandProcessRunner.CommandOutcome` is deleted. Its readers are
`AD/check/ShellOutcome.java:43` and `AD/check/ShellCommandCheckRunner.java:178`, and both
take the `CommandRunOutcome`. The `-1` for an unknown exit code and the `null` for "not
started" (`AD/check/CommandProcessRunner.java:113-139`) go with it. The two WARN lines of that
method (`COMMAND_CHECK_TIMED_OUT`, `COMMAND_CHECK_INTERRUPTED`) stay where they are.

`ExecHandle.Wait` and the agent's `ProgramEnd` are not changed (NG6 of the proposal).

*Rationale:* the ending is converted three times between the handle and the two readers, and
one conversion goes back to the type it came from. One value in the module both readers
already depend on ends that.

*Alternatives rejected:* (0) No type: delete `CommandOutcome` and let `ShellOutcome` read
`CommandRunOutcome` as it is. It removes one conversion, and the launcher's refusal still has
no value, so both readers would keep reading a code. (1) Replace `ExecHandle.Wait` by
`ProgramEnding` in the port of the task environment. It is the strongest alternative, because
it is the only one that leaves one type. It is rejected for this change because the handle
has implementations in three media and readers in the agent and program executors, and the
port of the execution medium is redesigned by the change `drive-task-run-over-medium`. That
change does not take up `ExecHandle.Wait`. The pickup is `run-rounds-over-medium` (the NG1 of
`drive-task-run-over-medium`), as NG6 names it.
(2) Put the type in `sandbox/core`. `gitobjects` and the capture runner could not reach it.

**D10. The shell's 126 and 127 have one owner.**

*Context:* driven by FR19. The owner decided Q1 of the proposal: exit 126 and 127 of the
command itself stay an infrastructure failure.

`AD/command/ShellExitConvention.java` has one method,
`Optional<Refusal> refusalOf(ProgramEnding ending)`. For `Exited(126)` it returns "not
executable", for `Exited(127)` "not found", each with the code, and nothing for every other
ending. It lives beside `CommandRun`, which is the one place that puts `sh -c` in front of a
command. `AD/check/ShellOutcome.java:57-62` and `AA/command/CommandRoundReport.java:111-119`
ask it and build their own result type from its words. The constants
`CommandRoundReport.NOT_EXECUTABLE` and `NOT_FOUND` are deleted.

What the reading means is not changed: both stay `failed`/`infrastructure`, as the stable
requirements say. A deadline that expires stays a failed check for the command check and an
infrastructure failure for the command stage. That difference is intended (design D4 of
`add-command-executor`), and the delta of `executor/command-executor` now says so in one
place.

Task 1.8 measures, on Linux and on macOS, what `sh -c` prints and returns for a command that
is missing, for one that is not executable, and for a script that itself exits 127. The
design rests on no result of that measurement. It is recorded with the task.

*Rationale:* one rule, written twice with two sentences, is the smallest form of the defect
the review found in every module.

*Alternatives rejected:* (0) No owner: make the two sentences equal. They drift again at the
next edit. (1) Apply the launcher's rule to the shell: a 127 with no line of the shell is the
program's own exit, so a quality failure. It is the strongest alternative, and it is what
the review suggested. It is rejected here because it changes two stable requirements whose
scenario titles ("A missing binary is an infrastructure failure", "Unrunnable command is
infrastructure") would have to be removed and added again, because the shell's line differs
between `dash`, `bash` and `busybox` and was measured on no platform, and because a missing
tool in the box would then burn the attempts of a stage. The owner decided against it
(Q1 of the proposal, NG10).

**D11. A shape and a run state carry a written word.**

*Context:* driven by FR20 and G3.

`RunState.label()` (`D/engine/RunState.java:46-48`) and `BranchShape.label()`
(`D/branch/BranchShape.java:168-170`) return `getClass().getSimpleName()`. Each becomes an
exhaustive switch that returns a literal, equal to today's name. The readers of `label()`
are `A/TaskListRenderer.java:62` (the text column) and `:143` (the JSON field),
`A/StatusCommand.java:166`, `A/AdmissionLine.java:79-80`, `A/BranchShapeReportRenderer.java:33`,
`:50` and `A/BranchRepairLog.java:74`. The words do not change, so no reader is changed. A
spec pins the words.

Four other places print the simple name of a class inside a sentence:
`A/port/ResumedWriteRefusedException.java:38-39`, `AS/OutcomeLines.java:53`,
`AS/LoggingEventListener.java:94` and `A/RunParkedException.java:70`. They are sentences for a
reader of a log or a message and not fields of a document, and they are left as they are.

*Alternatives rejected:* (0) No change: a spec that pins the printed names would catch a
rename. It would, and it would be the only wire token of the reports with no written form,
so a rename would be answered by editing the spec. (1) Lower-case words, as the other tokens
use. It changes the JSON of `gnomish list`, which this change has no reason to break.

**D12. The event catalogue after the copies are gone.**

*Context:* driven by FR21, NFR-O1, NFR-O2 and G6.

Retired, with the comment the catalogue's rule asks for and no number reused:

| Code | Constant | Replaced by |
|---|---|---|
| GF081 | `ABORT_PARK_FAILED` | GF089, GF090 or the refused-park code, with `place=abort-fuse` |
| GF094 | `QUARANTINE_PARK_FAILED` | the same, with `place=quarantine` |
| GF133 | `BASE_LAW_PARK_FAILED` | the same, with `place=base-law` |
| GF136 | `RESUME_BASE_PARK_FAILED` | the same, with `place=resume-base` |
| GF141 | `FRESH_CLAIM_BASE_PARK_FAILED` | the same, with `place=fresh-base` |
| GF138 | `RESUME_BASE_RELEASE_FAILED` | the new `CLAIM_RELEASE_FAILED` |
| GF143 | `FRESH_CLAIM_BASE_RELEASE_FAILED` | the same |
| GF159 | `TASK_BRANCH_LOOKUP_RELEASE_FAILED` | the same |
| GF170 | `PRECONDITION_CLAIM_RELEASE_FAILED` | the same |
| GF205 | `PROVIDER_HOLD_CLAIM_RELEASE_FAILED` | the same |

Added: `CLAIM_RELEASE_FAILED`, with the next free number at the time of the task (GF226 as
the catalogue stands). It is written by `A/ClaimOutageRelease.java:140-146`, which loses its
callback parameter: its three entries (`release`, `refused`, `held`) pass a word for why the
claim was being released, and the owner logs the one line.

These stay, because each names a place that remains one place:

- `PARK_LANDING_UNVERIFIED` (GF088), `PARK_SKIPPED_CLAIM_LOST` (GF089),
  `PARK_UNWRITTEN_AFTER_RETRIES` (GF090) and the refused-park code of
  `answer-tracker-calls-once`: the four lines of the one guarded park.
- `FINISH_LANDING_UNVERIFIED`, `FINISH_SKIPPED_CLAIM_LOST`, `FINISH_UNWRITTEN_AFTER_RETRIES`:
  the finish is another step (NG9).
- `TAKE_OPERATOR_PRECONDITION_UNMET`, `COMMAND_OPERATOR_PRECONDITION_REFUSED` (GF172),
  `SERVE_OPERATOR_PRECONDITION_REFUSED` (GF173), `TAKE_PROVIDER_HELD` (GF206),
  `RUN_PROVIDER_HELD` (GF207): each is the line of the command that ended (NG11).
- `ABORT_RECORD_FAILED`, `ABORT_FACTS_UNREADABLE`: the abort record (NG3).
- The pairs `FRESH_CLAIM_BASE_REFRESH_UNAVAILABLE` and `RESUME_BASE_REFRESH_UNAVAILABLE`:
  the twins of NG1 and NG2.
- `COMMAND_CHECK_TIMED_OUT`, `COMMAND_CHECK_INTERRUPTED`, `COMMAND_CHECK_NO_ENVIRONMENT`,
  `COMMAND_CHECK_PROCESS_START_FAILED`: the command check's own lines.

*Alternatives rejected:* (0) Keep the ten codes and pass the caller's code into the owner.
The owner would then log under ten codes, and the catalogue's rule "one code, one call site"
would be broken by the one site. (1) Collapse the three codes of a refused precondition as
well: the three lines are written by three commands, and this change does not give them one
reporter.

**D13. Sync surfaces.**

The change touches four declared pairs and declares one more.

- `AG/GitTaskRepository.java` and `AG/GitObjectsTaskRepository.java` carry `Kept in sync with`
  markers (`:55`, `:63`): both media run the same task-lifecycle write. D8 changes
  `createTask` at both ends, in one task (7.1), and the scenarios of the first write run in
  host mode and in container mode (7.2). The markers' sentences are checked against the code
  in task 7.1.
- `AS/SummaryAccumulatorListener.java` and `A/take/TaskSummaryAssembler.java` carry
  `Kept in sync with` markers: both map an ending to the summary's vocabulary. The pair
  stays (NG4). What it keeps in step shrinks: the park reason is no longer written at the
  `run` end, because both take it from the one owner. Both ends are edited in this change,
  and the markers' sentences are corrected in task 3.5.
- `LedgerJsonMapper` and `LedgerAggregator` (row of `docs/sync-pair-registry.md`): the ledger
  gains the outcome word of a park owed. The writer and the reader are edited together, and
  the row is checked in task 5.8. The ledger's reader skips a word it does not know, so the
  addition is not a break of that contract.
- `StateJsonMapper` and `StatusReportJsonMapper` (row of the registry, the position tokens):
  read, not touched.
- Declared by this change: the outcome tokens of `TaskJsonMapper` and
  `StatusReportJsonMapper` are the same four words at two ends with no marker today. This
  change edits the `aborted` arm of both. The two modules share no compile edge that would
  let one own the words (`application` does not depend on `adapters/git`), so the pair is
  declared: task 6.5 adds the markers and the registry row, naming the barrier.

New parallel implementations: none. The two readings of an ending (`RunEnding.of(TaskOutcome)`
and `TakeResult.ending()`) are two sources of one value, and the rules live in the value.
The table of `application` over the ending (`ExitCode.of`) is an exhaustive switch over the
sealed type, so the compiler keeps it complete. The
host and the box run through the same `CommandRun`, so the program ending has one producer
for both media.

**D14. Single-owner mechanisms.**

| Owner | Value (type) | Requires | Consumers | Old way removed | Enforced by |
|---|---|---|---|---|---|
| `RunEnding`, in `domain` (D1) | whether the task waits for a human, the fuse charge, whether the task is taken again, the park reason (`boolean`, `Optional<ParkReason>`) | nothing | `A/take/TakeResult.java`, `A/RunParkedException.java`, `AS/SummaryAccumulatorListener.java`, `A/take/TaskSummaryAssembler.java`, `A/serve/SlotOutcomeLog.java`, `AE/ExitCode.java` | the boolean `RunParkedException.checkpoint()`; the literals of `AS/SummaryAccumulatorListener.java:109`, `:113` | The sealed type and the return type of `TakeResult.ending()`; `DT/engine/RunEndingSpec`, the data table of D1 |
| `ExitCode.of` and `TakeResult.exitCode()`, in `application` (D1) | the exit code of an ending (`ExitCode`) | nothing | `A/TakeRefDispatch.java`, `A/TakeBatchOutcome.java`, `A/TakeBatchExitCode.java`, `A/RunExitCodeMapper.java` | `A/take/TakeExitCodeMapper.java` deleted | The parameter type `RunEnding.Decided`: a stopped run cannot be asked. The switch has no `default` arm. `AT/take/TakeResultEndingSpec`, the data table of D1 for the ten results |
| `ExitCode` (D2) | a code (`ExitCode`) | nothing | `A/TakeExitCodeException.java`, `A/ServeExitCodeException.java`, `A/AdmissionStoppedException.java` and its builders, `A/ServeStartupGates.java`, `A/BoxesLeftException.java`, `A/ConfigurationViolationsException.java`, `A/TakeBatchExitCode.java` | the `int` constructors and the `int` constants | the parameter type of the three carriers; `ExitCodeMapperOwnerSpec` extended: no integer literal is passed to a carrier, and `number()` is called in exactly the three files of D2 (`RunExitCodeMapper`, `ConfigurationViolationsException`, `TakeBatchOutcome`), each listed with its reason and asserted reached |
| `EscalationReport.parkReason()`, in `domain` (D4) | the park reason of an escalation (`ParkReason`) | nothing | `A/TakeEscalationExit.java`, `A/TakeLoadedBranchRoutes.java`, `A/TakeDecisionResume.java`, `A/EscalationParkComment.java`, `D/engine/RunEnding.java`; through `RunEnding.of`: `AS/SummaryAccumulatorListener.java`, `A/RunParkedException.java` | `A/take/TakeOutcomeMapper.java` deleted; the literals at `AS/SummaryAccumulatorListener.java:109`, `:113`; the `String` of `AS/TaskSummary.java:28`; the boolean `RunParkedException.checkpoint()` | The abstract method: a kind does not compile without its reason. The type of `TaskSummary`'s component. `EscalationClassificationBoundarySpec`, with its list one row shorter, which refuses a file that tells the kinds apart. `DT/engine/ReturnRuleParkReasonSpec`, moved. The identity spec of task 3.5 (the same engine outcome gives the same reason in `run` and `take`) |
| `RunFailureClassifier` (D5) | a classified failure (`RunFailure`, sealed) | nothing | `A/ClaimedRunFailureDispatch.java`, `A/RunExitCodeMapper.java`, `A/RunExceptionReporting.java`, `A/TakeBatchOutcome.java`, `A/take/TakeCrashAbort.java`, `A/FirstBoxStep.java` | the two lists of `A/RunExceptionReporting.java:55-78`; the switch of `A/RunExitCodeMapper.java:97-121`; the switch of `A/ClaimedRunFailureDispatch.java:132-142`; `categoryOf` of `A/take/TakeCrashAbort.java:101-108` | the sealed type: the dispatch does not compile until it handles every member, and each arm receives its failure typed. `OperatorPreconditionOwnerSpec` in `:bootstrap`, widened: a failure type of the table of D5 appears in a `case` or an `instanceof` in `RunFailureClassifier` and `OperatorPreconditionRefusals` alone. One exemption, listed with its reason and asserted reached: `A/RunExceptionReporting.java`, for the stop record of `RunParkedException` and `DecisionRequiredException` |
| `GuardedPark` (D6) | the result of a park (`ParkResult`) | the tracker, a held claim, the time equipment | `A/TakeEscalationExit.java`, `A/TakePauseExit.java`, `A/take/AbortHandler.java`, `A/take/TakeQuarantinePark.java`, `A/FreshClaimBaseFailures.java`, `A/ResumeLawBinding.java`, `A/TaskTierLaw.java`, `A/TakeDecisionResume.java` | the five `parkBestEffort` methods and the bare call of `A/TakeDecisionResume.java:136` | a new `ParkOwnerSpec` in `:bootstrap`: `Tracker.park` is called in `GuardedPark` and in the port's decorators alone, and `TakeResult.AwaitingHuman` is built in `ParkResult` alone |
| `TaskJsonMapper` (D7) | the place of an abort in `task.json` (`AttemptKey`) | nothing | `D/engine/RecordedOutcome.java`, `AG/BranchStateReader.java`, `AS/json/StatusReportJsonMapper.java` | `toString` at `D/engine/RecordedOutcome.java:42` and at `AS/json/StatusReportJsonMapper.java:107`; the placeholder key of `AG/BranchStateReader.java:168-172` | the type of `RecordedOutcome.Aborted`'s component; the identity spec of task 6.3 (the place written is the place `gnomish status --json` prints) |
| `TaskRepository.createTask` (D8) | what the first write did (`TaskCreation`) | a clone | `A/GitFreshTaskSupport.java`, reached from `A/GitModeRunner.java`, `A/ContainerGitModeRunner.java`, `A/TakeFreshClaim.java`, `A/TakeContainerFreshClaim.java` | the two throws of `AG/GitTaskRepository.java:124-137` and of `AG/GitObjectsTaskRepository.java:145-160`; the `UsageException` of the catch at `A/GitFreshTaskSupport.java:77` | the return type, in both implementations; the scenarios of the first write in both modes |
| `ProgramEnding.of` (D9) | how a program ended (`ProgramEnding`) | nothing | `AD/command/CommandRun.java`; readers `AD/check/ShellOutcome.java`, `AD/check/ShellCommandCheckRunner.java`, `AD/check/CommandProcessRunner.java`, `AA/command/CommandRoundReport.java` | the four records of `CommandRunOutcome`; `CommandProcessRunner.CommandOutcome`; the `-1` and the `null` | the component type of `CommandRunOutcome` |
| `ShellExitConvention` (D10) | whether the shell could not run the command (`Optional<Refusal>`) | nothing | `AD/check/ShellOutcome.java`, `AA/command/CommandRoundReport.java` | the comparisons at `AD/check/ShellOutcome.java:57` and `AA/command/CommandRoundReport.java:113`; the two constants | a new `ProgramExitCodeOwnerSpec` in `:bootstrap`: the literals 126 and 127 appear in `HostLauncher` and `ShellExitConvention` alone, over `subprocess`, `adapters` and `adapters/agent` |
| `ClaimOutageRelease` (D12) | the one line of a failed release | the tracker | `A/FreshClaimBaseFailures.java`, `A/ResumeLawBinding.java`, `A/TaskBranchLookupOutage.java`, `A/ClaimedRunFailureDispatch.java` (two calls) | the five callbacks and their five codes | the signature: the callback parameter is gone |

The consumers of `ParkReason`, counted on 2026-12-24 with `grep -rlw ParkReason` over the
Java and Groovy sources outside the build directories: 162 files. 142 import the type, six
test files import the whole package `app.port.tracker`, five name it in a comment alone, and
nine are in its own package and need no import today. The move changes that one line in
each. The main sources, by module:

| Module | Files | Which |
|---|---|---|
| `gnomish-plugin-api`, main | 5 | `ParkReason.java` (the type, which leaves), `Tracker.java`, `TrackerHealthTracker.java`, `TrackerTaskState.java`, `package-info.java`. The four that stay gain an import, because the type leaves their package. |
| `gnomish-plugin-api`, sample plugin | 1 | `SampleTracker.java` |
| `application`, main | 25 | In `app`: `CommentBudgetTracker`, `EscalationParkComment`, `FreshClaimBaseFailures`, `ResumeLawBinding`, `TakeDecisionResume`, `TakeDisposition`, `TakeEscalationExit`, `TakeLoadedBranchRoutes`, `TakePauseExit`, `TaskTierLaw`. In `app.lease`: `EpochRecordingTracker`. In `app.take`: `AbortHandler`, `GuardedPark`, `TakeCrashAbort`, `TakeOutcomeMapper` (deleted), `TakeQuarantinePark`, `TakeResult`. In `board`: `AwaitingHumanRow`, `BoardLabels`, `BoardJsonMapper`. In `dashboard`: `DashboardIcons`. In `serveobservability`: `LedgerJsonMapper`, `SweepActionLine`, `TaskOutcomeLine`, `TaskOutcomeLineAssembler`. |
| `adapters`, main (the in-memory tracker) | 4 | `ClaimLeases`, `InMemoryTracker`, `InMemoryWriteOps`, `TrackedTask` |
| `adapters/github`, main | 8 | `GithubMarker`, `GithubMarkerKind`, `GithubOpenQuery`, `GithubParkReason`, `GithubStateWrites`, `GithubTaskFetcher`, `GithubTracker`, `ParsedMarker` |
| `test-fixtures`, main | 8 | `DelegatingTracker`, `OwnershipFixture`, and the six tracker contracts `TrackerCirculationContract`, `TrackerContract`, `TrackerFetchContract`, `TrackerLeaseContract`, `TrackerReturnedFactContract`, `TrackerTenureBoundaryContract` |
| `domain`, `bootstrap`, `sandbox`, the git modules, main | 0 | None |

The test sources: `application` 66, `bootstrap` 26, `adapters/github` 9, `adapters` 6,
`gnomish-plugin-api` 4 (`ParkReasonSpec` moves to `DT/engine` with the type). That is 111.
The documents that name the type: `docs/glossary.md:821`,
`docs/guides/adapter-author-guide.md` (`:143`, `:177`, `:208`, `:476`) and
`gnomish-plugin-api/README.md:36`. After the move `AS/TaskSummary.java`,
`AS/SummaryAccumulatorListener.java`, `A/RunParkedException.java` and `D/engine/RunEnding.java`
name it too. The compiler is the enforcement of the move: no file compiles with the old
import.

**D15. Rule edits.**

No file under `.claude/` or `.gnomish/` needs an edit. The glossary, the pair registry, the
operator guides and the release notes are under `docs/` and are ordinary tasks.

**D16. The line of an unclassified failure names the command.**

*Context:* driven by FR22, UX8 and NFR-O3. Found during `fix-torn-pair-read`, task 1.30:
`gnomish status` printed "gnomish run failed".

The entry of the reporter today: `void run(ThrowingAction action, Logger log)`
(`A/RunExceptionReporting.java:115`). After: `void run(Subcommand command, ThrowingAction
action, Logger log)`. `A/Subcommand.java` gains `word()`, which returns the token of the
member (the private constants at `:65-76`), and `reportedAs(args)`, which answers as `parse`
does and answers `RUN` where `parse` throws. The one caller of the reporter,
`bootstrap/src/main/java/com/github/oinsio/gnomish/app/ManualRunRunner.java:115`, passes what
`reportedAs` answers. The generic line becomes
`gnomish <word> failed: <message>`, and the WARN beside it becomes `gnomish <word>
terminated with an unhandled exception`. The event code `RUN_UNHANDLED_EXCEPTION` (GF054)
is one step in one place and keeps its name and its number.

A command line with no command word is `run` (`A/Subcommand.java:86-89`), so the line of
`gnomish run` is equal byte for byte. A command line whose first word names no command
fails inside the reported action, where `Subcommand.parse` throws a usage error. That
error has its own line, so the reporter is given `RUN` for it and never prints the generic
line.

The other forms of a line do not name a command and do not change: the failure's own
message, the line of a hold, and no line. The form is still chosen at the classification
(D5). The command word is the only thing the reporter adds.

The second sentence that task 1.30 met, "refusing to record or compare it as a tip", is the
message of `A/port/git/BranchTipUnavailableException.java:70`. It is not changed here (NG15
of the proposal).

*Rationale:* one reporter serves twelve commands, so its one literal is wrong for eleven.

*Alternatives rejected:* (0) No mechanism: a literal that names no command, `gnomish failed:
`. It changes the line of `run`, which a script may match, and it tells the reader of a
supervisor's log less than today. (1) Each command catches its own failure and words it. It
is the strongest alternative, because a command knows what it was doing. It is rejected
because it makes twelve reporters of one rule, and the classification of D5 would be asked
in twelve places. (2) Read the command word from the logging context. No command sets it
before the failure can happen, and a printed line would then depend on the logging setup.

## Risks / Trade-offs

- [The consequences were derived from the code and not reproduced.] → Task group 1 writes a
  red spec for each before its fix. A consequence the spec refutes ends that part of the
  work, and the task records the measurement.
- [`gnomish run` exits 13 where it exited 10, for "cannot execute" and "cannot verify".] A
  script that tests for exactly 10 misses an infrastructure escalation. → The family test `$? -ge 10` holds. The release notes and the
  operator guide name the change (UX5).
- [`gnomish serve` exits 8 where it exited 1.] A supervisor that restarts on every non-zero
  code is not affected. One that restarts on 1 alone now stops restarting, which is the
  intent.
- [A branch of an unreleased build that holds an aborted outcome is refused as corrupt.] →
  Only the project's own runner can hold one. The refusal names the file and the field, and
  the restart steps of the release notes are proved by a spec for such a branch (task 6.6).
- [Release 0.2.0 may be tagged before group 6 lands.] The correction under version 2 would
  then change a released format without a new number. → The owner stated that the tag waits
  for this work. Task 6.1 checks the tag all the same and stops the group when it exists
  (D7).
- [The plugin API breaks.] A third-party tracker adapter does not compile against the new
  version until it changes the import of `ParkReason`. → The compiler names every place,
  the README row names the old and the new package, and the sample plugin shows the new
  import. The break shares one version with the retired event codes.
- [162 files change one import.] The diff of group 3 is wide. → It is mechanical, the
  compiler is its gate, and task 2.1 does it as one step with a sweep.
- [The exit code is no longer a member of the ending.] A table can drift from its type. →
  The table is one exhaustive switch with no `default` arm over a sealed type, so a new
  ending does not compile without a code.
- [A reversed decision is one day old.] Design D8 part 2 of `model-task-run-aggregate` was
  archived on 2026-12-22. → D4 names it, gives its steelman and says which of its reasons no
  longer holds. Parts 1 and 3 stand, and the stable requirement of the return rule is not
  modified.
- [A script may match the words `gnomish run failed` for another command.] → Those words
  were wrong for it. The release notes name the change (task 9.3).
- [A park that waits holds a slot for up to ten minutes at six places that returned at
  once.] → The slot would otherwise report a park that does not exist. The heartbeat keeps
  the claim during the wait, and an interrupt ends the wait at once (NFR-R4).
- [A park owed with nothing on the branch waits for the claim to expire.] The task is not
  parked until a later pickup meets the same failure. → The failure is deterministic, so the
  next pickup parks. The result and the exit code say that the park is owed, so nobody is
  told that a human was asked.
- [A tripped fuse whose park is owed costs one more crash.] The next pickup must crash again
  to trip the fuse again. → The count stays one short of the threshold, so exactly one crash
  is needed. NG3 names the abort record's own durability.
- [A park at a place that parked with one try, and a park at the fuse, now end as a park
  owed with exit 16 when the tracker is down.] A script that reads 13 as "parked" sees 16. →
  16 already means "a dependency did not answer", and the release notes name the change.
- [A first write that fails for git's reasons now charges the fuse under a claim.] Three
  such failures park the task. → That is the point of the fuse: a clone that cannot be
  written is not fixed by releasing the claim, which is what happens today.
- [`ProgramEnding` adds a fourth type beside `Termination`, `ExecHandle.Wait` and
  `ProgramEnd`.] → It removes two (`CommandRunOutcome`'s records and `CommandOutcome`), and
  NG6 names the change that removes `Wait`.
- [The launcher's line is looked for in the merged output of a streaming run.] A command
  that prints the launcher's exact line and exits 127 would be read as "not started". → Both
  readings are infrastructure failures, so only the sentence differs.

## Migration Plan

1. `answer-git-questions-once`, `own-sandbox-box` and `answer-tracker-calls-once` are
   archived first. This change uses `Termination.ranToOwnExit()` of the second and
   `TerminalWriteRetry.guarded` of the third.
2. The task groups land in their order. Each leaves its modules compiling and their specs
   green. The compatibility gate of the plugin API is the exception: it is red from the
   move of `ParkReason` in task 2.1 until task 9.5 raises the version and regenerates the
   baseline. Groups 2 to 5 change no file format. Group 6 changes one field of `task.json`
   under version 2, after it has checked that `v0.2.0` is not tagged, and it lands together
   with the paragraph of the release notes and the spec of the restart steps.
3. The project's own runner is the one place that can hold a version 2 branch. Before it
   moves to a build with group 6, its aborted tasks are returned and finished, or restarted
   afterwards by the steps of the release notes.
4. Rollback is a revert of the change. A branch whose aborted outcome was written with the
   two fields is then refused by the older build as a file it cannot bind.

## Open Questions

None. The owner decided Q1 to Q6 of the proposal on 2026-12-23 and 2026-12-24: exit 126 and
127 of the command stay an infrastructure failure, the place of an abort is corrected under
version 2 while `v0.2.0` is not tagged, a park owed exits 16, `gnomish run` exits 13 for an
infrastructure escalation, `gnomish serve` exits 8 on an unmet operator precondition at its
startup, and the ending of a run is split between `domain` and `application`.
