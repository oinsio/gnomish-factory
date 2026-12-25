# Proposal: single-entry-task-run

## Why

The run of a task has an aggregate in `domain`, the task run (`TaskRun`), since the change
`model-task-run-aggregate` was archived on 2026-12-22. That change gave the lifecycle events one
owner. It left three things as they were, and each now costs an operator or the next change.

The first is that the task run has two entrances. A return, an approval, an arbiter's decision and
an outcome go through `TaskRun.handle`. A round is recorded straight into the progress
(`TaskState`) through six public methods, by an engine that never holds a task run. A round can
therefore be recorded on a run that is parked, and only the order of the callers prevents it. The
whole-codebase audit of 2026-12-23 names this finding "the task run has two entrances". The pair
"context and progress" travels as a type of its own in eight places, and anyone can build a task
run from any five values.

The second is that a task run is loaded in pieces, by three sequences that answer the same
question differently. This was found by reading the code on 2026-12-23 and nothing was run:

- A branch that carries the task record (`task.json`) with no outcome and no progress
  (`state.json`) got four answers on that day. `take` on the host starts the pipeline from its
  first stage. A manual resume in a box does the same. A manual resume on the host ends with an
  internal error. `take` in a box threw an error that was then counted as a crash towards the
  abort fuse of the task. Task 7.4a of `fix-torn-pair-read` closed that last answer: both media
  now read the two files as one value (`RecordedTask`), and a box take starts the first stage.
  So two answers are left, and the manual resume on the host is the one that differs. The
  stable requirement says that this branch is legal and starts from the first stage.
- The same record with an outcome is no run by the stable requirement. A manual resume on the
  host ends with an internal error. A manual resume in a box answers by the recorded outcome: a
  failed write for an escalation or a pause, a usage error for an abort, and a cleanup commit
  with exit code 0 for a completion.
- A branch with no task record gets three answers, by the path that met it.
- A run that recorded an abort is continued by `take` and refused by a manual resume.

The third is that the order of the git steps that open a branch for a resume is written three
times in `application`, with the name of the touchpoint as a text literal in each copy. The
owner wants the git code to stay a library, so that order belongs behind the port.

This change gives the task run one entrance, one way to be built, one loading with one answer for
every path, and one operation that opens a branch for a resume. It is the first half of the
planned change 5. The second half, one service that drives a run to its terminal boundary over a
port of the execution medium, is cut out and described in NG1 so that it can be proposed from
that text alone. The scope rule of `.claude/rules/process-invariants.md` (one initiative of one
to four weeks) cannot hold both halves: this half touches about 60 production files in four
modules.

Order: this change starts after `fix-torn-pair-read`, `answer-git-questions-once`,
`own-sandbox-box`, `answer-tracker-calls-once` and `unify-run-ending` are archived. The cut
follow-up `drive-task-run-over-medium` (NG1) comes after it, and `model-branch-register-pair`
after that.

Order with `add-signal-transitions`: both changes edit `TaskState`, `TaskRun` and the engine.
The owner decided the order on 2026-12-23. This change goes first, and these artifacts are
written against the code without `add-signal-transitions`. That change starts with
`/opsx:update` of its own artifacts after this one is archived. Its update moves the pass
transition it extends behind the round events of the task run (the consumer row of its design
D16), and it names `EscalationReport.parkReason()` where its design D11 names
`TakeOutcomeMapper.parkReason`, which `unify-run-ending` deletes.

Exit codes: this series of changes does not alter which exit code a failure gets, except where
a proposal declares the alteration by name with its reason. The table "What an operator sees
change" below is that declaration for this change, and design D5 holds the full table of the
manual resume, row by row against design D5 of `unify-run-ending`. This change declares two
alterations, both accepted by the owner. A manual resume of a branch whose files read and make
no run exits 7 in place of 1 (decided 2026-12-23). A task record that cannot be read has one
exit code, 7, where a manual resume gave it 7 behind a delivered tip and 1 on an undelivered
branch (decided 2026-12-24).

## What Changes

- **MODIFIED** every change of a task run goes through the task run. A round that passed, failed,
  stopped or was consulted is an event the task run records, as a lifecycle event already is. The
  progress type is no longer changed from outside.
- **ADDED** a round event on a run that records an outcome is refused as a broken invariant, and
  nothing is recorded.
- **MODIFIED** a task run is built in two ways only: a task is started, or a run is rebuilt from
  what a branch records. The rebuild checks two invariants. A record that breaks one is an
  unreadable branch, classified `Corrupt`, and no longer a run.
- **REMOVED** the eight types that pair a task context with a progress. The engine works on the
  task run, and its outcome carries the run it ended with.
- **ADDED** the loaded task run: one value that holds the task run, the birth facts of the task
  and the denials of interrupted rounds, read from one registered commit by one parse.
- **MODIFIED** a branch with a task record and no progress has one answer on every path. With no
  outcome recorded it is a run at the start of the pipeline. With an outcome recorded it is no
  readable run. **BREAKING** for the paths that failed and the paths that guessed, listed below.
  One of them, the box take of situation 2, has this answer already since task 7.4a of
  `fix-torn-pair-read`.
- **MODIFIED** a branch with no task record is a delivered task only when its branch shape says
  so. Otherwise it is no readable run.
- **MODIFIED** a manual resume routes by the run state, as `take` does. **BREAKING**: a manual
  resume of an aborted run continues it, where it was refused with exit code 2. The owner
  accepted this on 2026-12-23.
- **MODIFIED** a manual resume of a branch whose files read and make no run is refused as
  `gnomish status` refuses it: the report of the branch shape and exit code 7. It ended with an
  internal error and exit code 1. A foreign range keeps exit code 9.
- **MODIFIED** a task record that cannot be read has one exit code. **BREAKING**: a manual
  resume of a branch whose state file has an unsupported version, does not parse or breaks an
  invariant of the task run prints the shape report and exits 7, where it exited 1. That is
  the code `gnomish status` gives the same branch, and the code a manual resume gives the same
  fault behind a delivered tip.
- **ADDED** one operation of the task-git port opens a branch for a resume and returns the loaded
  task run. The three sequences in `application` are deleted.
- **REMOVED** the two resume bundles (`ResumeBootstrap`, `ContainerResumeBootstrap`) and their
  interface. The `take` routes receive the order and the resumed run.
- **ADDED** two queries of a position: the stage it names, and the stage that is running. Nine
  copies of the same switch are replaced.
- **ADDED** glossary entries: loaded task run, round event, birth facts, resume opening. The
  entry "Task run" is corrected.

What an operator sees change. Exit codes come first in each cell. "Shape report" is the text
`gnomish status` prints for the same branch.

| # | Situation | Today | After |
|---|---|---|---|
| 1 | `run --resume` on the host, record with no progress and no outcome | exit 1, internal error | resumes from the first stage |
| 2 | `take` in a box, the same branch | resumes from the first stage, since task 7.4a of `fix-torn-pair-read`. Before it: a crash, counted towards the abort fuse | equal. The answer comes from the one loading |
| 3a | `run --resume` on the host, record with an outcome and no progress | exit 1, internal error | exit 7, the shape report, nothing written |
| 3b | `run --resume` in a box, the same record, outcome `Escalated` or `Paused` | exit 1: the lifecycle write fails on "reading state.json" | exit 7, the shape report, nothing written |
| 3c | `run --resume` in a box, the same record, outcome `Aborted` | exit 2, usage error | exit 7, the shape report, nothing written |
| 3d | `run --resume` in a box, the same record, outcome `Completed` | exit 0: the cleanup commit lands and "done" is printed | exit 7, the shape report, nothing written |
| 4 | `run --resume` of a run that recorded an abort | exit 2, usage error | the run continues from the recorded state |
| 5 | A branch with no task record that is not delivered | `take`: a finish is attempted. `run --resume`: exit 1, an internal error on the host and an uncaught read error in a box | `take`: the task is parked as `INFRA` by the quarantine. `run --resume`: exit 7, the shape report |
| 6 | `run --resume` in a box, no branch anywhere | exit 2, a sentence of its own | exit 2, the sentence of the host path |
| 7 | A `task.json` whose outcome is an escalation with no last escalation, or whose owed mark has no park beside it | `status`: exit 1, an uncaught fault. `run --resume`: exit 1 with an internal error for the escalation, and a run for the owed mark | the branch is `Corrupt` on every path. `status`: exit 7 with the diagnosis. `take`: the quarantine park. `run --resume`: exit 7, the shape report |
| 8 | `run --resume` of an undelivered branch whose `task.json` or `state.json` has an unsupported version or does not parse | exit 1: the file and both versions for a version, the generic line for a parse fault. `status` of the same branch exits 7, and so does `run --resume` of the same fault behind a delivered tip | exit 7, the shape report, nothing written |

Exit codes of a manual resume that do not change: 9 for a foreign range, 7 for a delivered
task whose `Completed` commit cannot be read (design D3 of `model-task-run-aggregate` as
amended 2026-12-20), 2 for a branch that exists nowhere and 5 for a diverged branch. Exit code
9 gains no second meaning. `gnomish status` changes its code in situation 7 alone. `gnomish
usage` keeps its codes (NG13).

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `pipeline/stage-engine`: the task run is the one entry for round events; a run is built by a
  start or by a checked rebuild; the task run answers the view of the current visit; a position
  names its stage in one place.
- `git/git-task-persistence`: a task run is loaded whole from one registered commit; the two
  absent files each have one answer; a branch is opened for a resume by one operation with one
  order of steps.
- `tracker/tracker-take`: `take` resumes through the one loading on the host and in a box.
- `cli/manual-run`: a manual resume routes by the run state, continues an aborted run, and
  refuses a branch whose files read and make no run, and a branch whose record cannot be read,
  as `status` does, with exit 7. The requirement "Exit codes by outcome family" gains that
  meaning of code 7 in its list.

## Goals

- G1: the task run has one entrance. No production code outside `TaskRun` changes a progress.
- G2: a task run exists only as a started run or as a rebuild that passed the invariants.
- G3: no production type pairs a task context with a progress beside the task run.
- G4: one loading answers for `take` and for the manual resume, on the host and in a box, and each
  of today's divergent answers is either a stated rule or gone.
- G5: `application` and `bootstrap` hold no order of git steps for opening a branch for a resume.
- G6: the git modules gain no dependency on the core, and no git concept gains a type in `domain`
  or `application`.
- G7: the cut half is described so that it can be proposed without this conversation.

## Non-Goals

- NG1: one service that drives a task run to its terminal boundary over a port of the execution
  medium. This is the cut half, to be proposed as `drive-task-run-over-medium`.
  `drive-task-run-over-medium` is written. It takes up the drive, the medium, the closing and
  the result, and defers the rounds again to `run-rounds-over-medium` (its NG1). Its content:
  - One application service "drive a task run to the terminal boundary". Its callers are `run`,
    `run --resume`, `take` and the `serve` slot. They differ by their reporting plane (an
    exception and an exit code, or a `TakeResult`) and by their claim, and by nothing else. It
    replaces six sequences: `GitModeRunner.java:130-172`, `GitResumeContinuation.java:149-193`,
    `ContainerTerminalDrive.java:67-121`, `TakeEngineExecution.java:118-199`,
    `TakeContainerEngineExecution.java:123-181` and `ManualRunDrive.java:122-163` in `bootstrap`.
  - A port of the execution medium with three implementations: in place, host worktree, box. It
    carries what differs: the round source, the last registered commit, the changes of an
    attempt, the delivery, the disk probe, the check environments, the leftovers of an earlier
    pickup, the settlement at the end and the cleanup. `SandboxRunSupport` is the box
    implementation in all but name. It replaces the type parameter of the resumed run that this
    change leaves (design D7), and the eleven tests of "which medium" in `bootstrap`
    (`ExecutorAdapterSelector.java:98-147`, `RunAssembler.java:111-126`,
    `CheckEquipment.java:74-90`, `ClaudeEntry.java:71-73`, `ExecutorRegistry.java:102`).
  - One writer of the terminal boundary and one handler of a revoked claim, where each has a
    host form and a box form today (`GitOutcomeRecorder` and `ContainerRunTermination`;
    `RevocationHandler` and `TakeContainerEngineExecution.java:150-159`).
  - The order of the git steps that close a run ("record the outcome, reconcile with origin
    unless it is a park, fence the delivery of a park") behind the task-git port, with the
    touchpoint as a closed type of the adapter. The `String` parameter of
    `TaskBranchGit.reconcileRemote` goes with it.
  - The rules of the run that sit in `bootstrap`: `ManualRunDrive` ("a run that did not complete
    is parked"), `ContainerRunTermination` (the order at the end of a box run), the fate of the
    denials of a kept guard (`KeptGuardDenialsStep`, and design D9 of `own-sandbox-box`),
    `ContainerLeftovers`, `BoundTry` and `InfrastructureRetry`. After `own-sandbox-box` as
    revised 2026-12-24 the retry owner has three consumers (a check, a consultation and a stage
    round lost to its environment, its design D14), asks the runtime before a repeat
    (`RuntimeReturn`, its D15) and settles the box of a lost round (`LostRoundSettlement`, its
    D16). All of that goes with the class.
  - The second read of the progress before a `Completed` outcome is recorded
    (`GitModeRunner.java:161-165`, `GitResumeContinuation.java:182-186`,
    `ContainerTerminalDrive.java:116`), and the read of the record a fresh claim just wrote
    (`TakeFreshClaim.java:116`). They are the last readers of the task's documents outside the
    loading, and this change lists them (FR17).
  - The fresh claim and the resume runners of the two media (`TakeFreshClaim` and
    `TakeContainerFreshClaim`, `TakeResumeRunner` and `TakeContainerResumeRunner`,
    `GitResumeContinuation` and `ContainerResumeOutcomes`), which stay declared pairs here.
  - The result of a run as one carrier. `TakeResult` stays the carrier of a take's result. The
    three result types of the base and law bindings (`FreshClaimBaseBinding`,
    `ResumeLawBinding`, `TaskTierLaw`, each with `Bound`, `Parked` and `Released`) stay three
    types. This is the part of NG1 of `unify-run-ending` that this change does not take.
  - `ExecHandle.Wait`, the answer of a wait on a launched program in the port of the task
    environment. It has implementations in three media and readers in the agent and program
    executors. This is NG6 of `unify-run-ending`, whose design D9 leaves `ProgramEnding` in
    `subprocess` and says the wait belongs with the port of the execution medium.
  - The round of a check and the round of a consultation as one application service over the
    port of the execution medium. This is the second half of NG1 of `own-sandbox-box`.
  - The factory that opens an environment and seals the law, which each medium builds for
    itself today. This is the last item of NG1 of `own-sandbox-box`.
  Pickup: the change that adds a fourth execution medium, a second composition of a run, a
  step at the terminal boundary, or a seventh sequence of the drive.
- NG2: the git library as a whole. That is the pair of a task branch and its register as a
  model, the split of `adapters/git` into three layers, the two new modules `gitrun` and
  `gitpair`, and answer types of the library's own (`BranchSighting`, `HeadAdoption`,
  `CommitRelation`) with mappers in the adapter. The git-shaped types of the port
  (`LocalTaskBranch`, `BranchAdoption`, `BranchLocation`) are not moved by either change: they
  stay in `application` as the port's words. `DivergenceOutcome` is deleted by the sibling.
  Pickup: the sibling change `model-branch-register-pair`, which holds the whole library in
  one change by the owner's decision of 2026-12-24. Design D9 draws the line in both
  directions.
- NG3: one type for the round port and the lifecycle port. `AttemptPersistence` keeps taking the
  progress it stores, because a round commit lands the progress file alone (design D18 of
  `model-task-run-aggregate`). Pickup: the change that lands a round and a lifecycle event in
  one commit, or that adds a third medium.
- NG4: the named case "no outcome is recorded". This is the entry "model-task-run-aggregate O3: A
  null outcome of `TaskRun` means 'no outcome is recorded'" of `docs/refactoring-register.md`.
  This change edits `TaskRun` and adds one reader of the null, inside the task run. It adds no
  outcome kind and no reader outside. Pickup, restated: the change that adds a recorded outcome
  kind, or a reader of the recorded outcome outside `TaskRun`.
- NG5: the entry "model-task-run-aggregate O1: 'This write is an outcome's, and maybe an abort's'
  is worked out again at each step of a lifecycle write" of `docs/refactoring-register.md`. This
  change edits `createTask` of both task repositories and adds neither a `RunCommand` variant
  nor a lifecycle event. The entry stands with its pickup.
- NG6: the properties of a run state that the branch shape holds (`BranchShape.java:154`,
  `:173-188`, `BranchShapeClassifier.java:181-186`). Pickup: the change that adds a run state.
- NG7: the double locate of a claimed take. This is NG7 of `fix-terminal-receipt-convergence`,
  whose pickup names "the change that next touches the claimed take's routing or its resume
  bootstrap". This change deletes the resume bootstrap and is that change. It is deferred again,
  because handing the routing's location to the opening changes when the touchpoint fetch of a
  box take runs, and the opening first gets one sequence for both media. Pickup, restated: the
  change that next touches `TakeWorkRouter`, or that adds a parameter to the resume opening.
- NG8: one write path for the lifecycle commits of the two media. This is NG8 of
  `model-task-run-aggregate` and NG6 of `fix-torn-pair-read`. This change adds no medium and no
  durable step. The deferral stands with its condition.
- NG9: a size cap on every read of the task's documents. The loading reads through the reader
  the classification uses, which has none. Pickup: the change that adds a second version of a
  state file, or a size rule for a document of the task branch.
- NG10: what the reports print. `status`, `usage` and the tracker reports keep their own
  assembly. Pickup: the sibling change `unify-reports`.
- NG11: the sequence of `gnomish admit`, which requires the ref format, reconciles a worktree
  and ensures a local branch (`AdmitCommand.java:75-81`). It opens a branch for an admission
  and loads no run. Pickup: the change that gives `admit` a step of the resume opening.
- NG12: typed names of the factory (task id, stage name). The two queries of a position return
  the stage name as the text it is today. Pickup: the sibling `model-task-coordination`.
- NG13: the exit code of `gnomish usage` for a record it cannot read. `usage` walks the
  history and classifies no shape. It exits 1 for a state file of an unsupported version and
  for one that does not parse, today and after this change (design D5 of `unify-run-ending`
  says so for the version). The one code of FR22 binds `status` and the manual resume, which
  share the classification. Pickup: the sibling `unify-reports`, or the change that makes
  `usage` read through the classification. `unify-reports` takes this up in its design D9:
  `gnomish usage` exits 7 with the shape report for a task record that cannot be read.

Deferrals of earlier proposals and of siblings that this change meets:

- NG2 of `model-task-run-aggregate` (the engine passes the context and the progress as two
  values; `TaskRecord` keeps flat fields): taken up for the engine, ahead of its condition. Its
  pickup, "an engine step that must read the recorded outcome", is not met by any change. The
  ground is maintenance, as the owner confirmed on 2026-12-24 after a check in the code: the
  eight twin types go, one value passes through the layers, and a new rule of the run lands in
  one place (design D1, which reverses the alternative that design D17 of that change rejected
  and says what the reversal costs). `TaskRecord` stays the adapter's document.
- NG4 of `model-task-run-aggregate` (the host and container twins of the resume path, with no
  condition): taken up for the loading and the bundles, and deferred again for the runners in
  NG1.
- NG1 of `unify-run-ending`: the one entrance is taken up. The service, `TakeResult` as the
  carrier and the three result types of the base and law bindings are deferred again in NG1.
- NG6 of `unify-run-ending` (`ExecHandle.Wait`, "its change belongs with the port of the
  execution medium"): deferred again in NG1. Pickup, restated: the change that replaces
  `ExecHandle.Wait`, or the first report of an outage that ended a file channel call as a plain
  I/O failure.
- NG1 of `own-sandbox-box` (the execution medium as a port, the round of a check as a service,
  the end of a box run, `BoundTry`, `InfrastructureRetry` with the stage round as its third
  consumer, the environment factory): deferred again in NG1. One item of it is taken up: the
  rule "an absent state file means the start state". Task 7.4a of `fix-torn-pair-read` moved
  it out of `ContainerTipReader` into `RecordedTask.stateOrStart`, one place for both media.
  This change moves it from there into the loading and deletes `stateOrStart`.
- NG7 of `make-checkpoint-gate-durable` (the static recipes `ContainerRunTermination`,
  `ContainerTipReader`, `RunAssembler`, with no condition): `ContainerTipReader` is an instance
  today and loses one method here, `readRecordedTask`. The other two belong to NG1.
- `docs/refactoring-register.md`, "model-task-run-aggregate O2: The take order, the loaded
  branch and its state travel together through the resume routes": taken up (FR13).
- `docs/refactoring-register.md`, "model-task-run-aggregate O4: 'The position is a gate' is
  tested again in the run and in four application classes": taken up (FR14).
- `docs/refactoring-register.md`, O1 and O3: deferred again (NG5, NG4).

## Users & Scenarios

- U1: an operator runs `gnomish run --resume` on a branch that `take` would continue, and it
  continues. The two commands no longer disagree about what the branch is.
- U2: an operator whose box task has a branch with no progress file sees it resume from the
  first stage, and the abort fuse of the task is not charged. `fix-torn-pair-read` gave this
  answer. This change keeps it, by the loading the host uses.
- U3: a maintainer who adds a transition of the progress finds one class that may change it.
  A direct call of a progress method from an engine class fails the build.
- U4: an implementer of `drive-task-run-over-medium` starts from one resumed run value with one
  type parameter for the medium, and replaces that parameter by the port.
- U5: a maintainer of the git library changes how a branch is brought up to date and edits one
  class of the adapter. No class of `application` names the steps.

## Requirements

### Functional

- FR1: a round event SHALL change a task run only through the task run. The round events are:
  a round passed, a round failed verification, a round stopped, a round was consulted, the
  pipeline ended, and the pending work of the open round changed.
- FR2: a round event on a run that records an outcome SHALL be refused as a broken invariant,
  and nothing SHALL be recorded.
- FR3: a task run SHALL come into being only as a started run or as a rebuild from a record. A
  rebuild SHALL refuse a record whose outcome is an escalation with no last escalation, and a
  record whose owed mark stands beside no outcome or beside an abort. A refused record SHALL
  read as an unreadable `task.json`.
- FR4: the engine SHALL take a task run and SHALL answer with an outcome that carries the run it
  ended with. No production type SHALL pair a task context with a progress beside the task run.
- FR5: the task run SHALL answer the rounds of the current visit and the number of the next
  round. No other class SHALL work them out.
- FR6: a task run SHALL be loaded whole: the record and the progress from one registered commit,
  by the parse the branch classification uses, on the host and for a box.
- FR7: a branch whose registered commit carries a record with no outcome and no progress SHALL
  load as a run at the start of the pipeline, on every path.
- FR8: a branch whose registered commit carries a record with an outcome and no progress SHALL
  load as no readable run, with the diagnosis of its branch shape. No round SHALL run and
  nothing SHALL be written, whatever the recorded outcome is.
- FR9: a branch whose registered commit carries no record SHALL load as delivered only when its
  branch shape is `Delivered`, and as no readable run otherwise.
- FR10: a manual resume SHALL route by the run state. A run that recorded an abort SHALL be
  continued by a return without a reply, with the recorded state kept.
- FR11: a branch SHALL be opened for a resume by one operation of the task-git port, in one
  order: the ref format is required, the branch is located and adopted, the worktree is
  materialized when the medium is a host worktree, the branch is reconciled, a foreign range is
  refused, origin is brought up to the local tip, and the run is loaded.
- FR12: a branch that exists nowhere SHALL be reported with one sentence and exit code 2 by every
  resume.
- FR13: the resume routes of `take` SHALL receive the order and the resumed run, and no progress
  beside it.
- FR14: "the position is a gate" SHALL be answered by one query, and code that needs no name of
  the gate SHALL ask the run state.
- FR15: a position SHALL answer the stage it names and the stage that is running, and no code
  outside the wire mappers and the renderers SHALL switch over a position to obtain one.
- FR16: `docs/glossary.md` SHALL define loaded task run, round event, birth facts and resume
  opening, and SHALL correct the entry "Task run".
- FR17: the reads of `task.json` and `state.json` that stay outside the loading SHALL be a
  listed set, each with its reason, checked by the build.
- FR18: a loading or a classification that meets a refused rebuild SHALL NOT throw. It SHALL
  answer the shape `Corrupt` with a diagnosis that names the file and the broken rule.
- FR19: a manual resume of a branch that loads as no readable run SHALL end by the kind of the
  branch, and one kind SHALL have one exit code in host mode and in container mode. A foreign
  range SHALL exit 9. Every other such branch SHALL be refused as `gnomish status` refuses it,
  with the shape report and exit 7.
- FR20: no exit code SHALL change beside the rows of "What an operator sees change". The
  requirement "Exit codes by outcome family" of `cli/manual-run` SHALL list the meaning that
  code 7 gains.
- FR21: the six progress methods a round event delegates to SHALL be called by the task run
  alone, and the build SHALL fail on a call from any other class, the engine's own classes
  included. The rebuild factory of the task run SHALL be called by a listed set of files.
- FR22: a task record that cannot be read SHALL have one exit code, 7, in `gnomish status` and
  in a manual resume, on an undelivered branch and behind a delivered tip. A record cannot be
  read when a state file has an unsupported version, when it does not parse, and when
  `task.json` breaks an invariant of the task run.

### Non-Functional: Reliability

- NFR-R1: the kill-point matrix SHALL pass with no row changed. The opening SHALL make the
  durable steps a resume makes today, in the order it makes them today.
- NFR-R2: a read that git did not answer SHALL never load as an absent file. It SHALL end the
  loading with git's words, as FR5 of `answer-git-questions-once` states for each read.
- NFR-R3: for every branch, the run state of the loaded run SHALL equal the run state the
  classification names.
- NFR-R4: a remote outage met while a branch is opened SHALL open the daemon's remote-outage
  condition exactly as the lookups do today.

### Non-Functional: Observability

- NFR-O1: `gnomish status`, `gnomish usage` and the tracker reports SHALL print what they print
  today for the same branch, and every command SHALL exit with the code it exits with today,
  except in the eight situations of "What an operator sees change".
- NFR-O2: the log context SHALL carry the task id the record names from the moment the run is
  loaded, on every path.

### Non-Functional: Performance

- NFR-P1: a resume opening SHALL read and parse `task.json` and `state.json` once each. Today a
  resume parses them once to classify and once more to load.

### Non-Functional: Security

- NFR-S1: the documents a loading reads SHALL be minted as branch documents, as today, so that
  no text of a task branch enters a log or a report as trusted text.

### Non-Functional: Cost

Considered and not applicable: the change adds no model call. The paid crash retries of
situation 2, for a task that could resume, ended with `fix-torn-pair-read`.

## Operator Experience Criteria

- UX1: an operator sees no new key, flag, status, log code or exit code. The only changes are
  the eight situations listed in "What Changes", and no exit code gains a second meaning that
  the stable list of `cli/manual-run` does not name.
- UX2: `run --resume` of a branch whose files read and make no run, or whose record cannot be
  read, prints the shape report, the same words `gnomish status` prints for it, and exits 7.
  `docs/guides/operator-guide-run.md` says so in its table of exit codes.
- UX3: `run --resume` of an aborted run prints no question and no warning of its own. It
  continues as a resumed interrupted run does. `docs/guides/operator-guide-run.md` says so in
  the two places that say today that resuming refuses: the list of recorded outcomes of
  `--resume` and the row of exit code 12 in the table of next commands.
- UX4: the release notes of the version that carries this change list the eight situations,
  each with its exit code before and after.

## Success Metrics

- M1: `grep -rnE "\.(recordUnburnedRound|recordConsultedRound|recordQualityFailure|recordPassAndAdvance|withPendingPolls)\(" --include='*.java' . | grep /src/main/`
  names lines of `TaskRun.java` and `TaskState.java` alone. `TaskRunEntryBoundarySpec` keeps
  that true after the change is archived (FR21).
- M2: `grep -rn "new TaskRun(" --include='*.java' . | grep /src/main/` names lines of
  `TaskRun.java` alone, and `grep -rn "TaskRun.recorded(" --include='*.java' . | grep /src/main/`
  names `TaskRecord.java` and `InMemoryLifecycleEvents.java` alone.
- M3: `grep -rn "readRecordedTask()\|stateOrStart(" --include='*.java' . | grep /src/main/`
  returns no line. The first pattern is the box read of the two files, which has no argument
  (`SandboxRunSupport.readRecordedTask()`). The host read `TaskStoreGit.readRecordedTask(Path,
  String)` stays for the fresh claim and does not match. The second pattern is the rule "an
  absent state file means the start state" of `RecordedTask`. `AbsentEnvelope.state` keeps the
  two callers that NG1 keeps (`GitModeRunner.java`, `GitResumeContinuation.java`).
- M4: `grep -rn '"resume-start"' --include='*.java' . | grep /src/main/` names one file, in
  `adapters/git`.
- M5: the files `ResumeBootstrap.java`, `ContainerResumeBootstrap.java`, `ResumedBranch.java`,
  `TakeResumeBootstrap.java`, `TakeContainerResumeBootstrap.java` and `ForeignRangeGate.java` do
  not exist.
- M6: each red spec of group 1 of `tasks.md` is green with its expectation turned to the answer
  of FR7 to FR10, and none was deleted.
- M7: `grep -rn "instanceof Position.AwaitingApproval" --include='*.java' application/src/main bootstrap/src/main`
  names `CheckpointApproval.java:46` and `ResumeDecisionGuard.java` alone.
- M8: `grep -rln "readRecordedState(\|readRecordedTask(\|readFinalState(" --include='*.java' application/src/main bootstrap/src/main`
  names exactly the files `TaskDocumentReadBoundarySpec` lists: the five readers of design D14,
  and the four files that declare or implement the port methods, each listed with the reason
  "declaration" (`TaskStoreGit.java`, `SandboxRunSupport.java`, `ContainerRunSupport.java`,
  `ContainerTipReader.java`).
- M9: `grep -rn "resumedFrom(" --include='*.java' . | grep /src/main/` names lines of
  `TaskRun.java` alone.
- M10: the root `./gradlew check` is green with no scenario removed from `openspec/specs/`.
- M11: for each row of the table of exit codes of design D5, a feature of
  `ManualResumeExitCodeSpec` asserts the code in host mode and in container mode.

## Open Questions

None is open. Three questions were decided by the owner, and the artifacts carry the answers.

- Q1, decided 2026-12-23: a manual resume continues a run that recorded an abort (design D6).
  The facts behind the decision, read in the code on 2026-12-23:
  - The refusal stands in two places, `GitResumeRunner.java:188-194` and
    `ContainerResumeRunner.java:161-164`. Its reason is in the comment of the first: an abort
    means that the durability guarantee of an earlier visit broke, so the state may be
    inconsistent.
  - No stable requirement asks for the refusal. The requirement "Resume invocation" of
    `cli/manual-run` has no scenario about an aborted run.
  - The reason no longer holds. The abort commit carries both files of the registered commit,
    "so a later pickup resumes from the factory's record" (requirement text of
    `git/git-task-persistence`), and `take` continues such a branch
    (`TakeLoadedBranchRoutes.java:89`).
  - One difference stays. The daemon has a backoff and the abort fuse. The manual path has
    neither, and a person decides each retry.
- Q2, decided 2026-12-23: a manual resume of a branch whose files read and make no run exits
  7 in place of 1 (design D5, situations 3a to 3d and 5).
- Q3, decided 2026-12-24: a task record that cannot be read has one exit code, 7 (FR22,
  design D5, situations 7 and 8). The owner's sentence names `gnomish status` with the codes
  "7 and 1". The code was read again on 2026-12-24 and places the two codes elsewhere:
  - `gnomish status` already exits 7 for a state file of an unsupported version and for one
    that does not parse, because both are quarantine shapes (`StatusCommand.java:142-144`).
    On a delivered branch `status` prints the shape `Delivered`, exits 0 and reads no record.
  - `gnomish status` exits 1 for one record only: a `task.json` whose outcome is an escalation
    with no last escalation (`BranchStateReader.java:181-188`). Situation 7 turns it to 7.
  - The pair "7 and 1" is the manual resume's: 7 behind a delivered tip
    (`CompletedResume.java:63-67`), 1 on an undelivered branch
    (`RunExceptionReporting.java:61`, and the `default` arm of `RunExitCodeMapper.java:120`).
    Situation 8 turns the 1 to 7.

  So the decision is carried as "one code for one fault, the code `status` gives". `gnomish
  usage` is left at 1 (NG13).

## Impact

- Modules: `:domain` (engine), `:application` (the resume routes of `take`, the manual resume,
  the synthesizers, the ports), `:adapters:git` (the opening, the loading, both task
  repositories), `:adapters` (the lifecycle events in memory), `:bootstrap`
  (`ContainerTipReader`, `ContainerRunSupport`, architecture specs), `docs/`.
- The `:domain` types the plugin API exposes change incompatibly (`TaskRun`, `TaskState`,
  `TaskOutcome`, `Engine`) and gain members (`TaskRun`, `Position`, `TaskState`). The API takes
  a breaking version and a regenerated `compat-baseline/`, by the policy of
  `docs/adr/0025-breaking-changes-below-1-0.md` (design D11).
- The task branch format does not change. No commit is added, removed or reordered.
- No new dependency. No configuration key.
- `add-signal-transitions` names "the pass, decision and approval transitions of `TaskState`" as
  the consumers of its position chooser. After this change the pass transition is reached
  through the task run. This change goes first, and `add-signal-transitions` starts with
  `/opsx:update` (the owner's decision, stated in "Why").
- The siblings `unify-run-ending` and `own-sandbox-box` named this change as the owner of work
  that the cut moved to `drive-task-run-over-medium`. Their revisions of 2026-12-24 name
  `drive-task-run-over-medium` in all five places (NG1 of both proposals, design D1 and D9 of
  `unify-run-ending`, design D9 of `own-sandbox-box`). Nothing is left to correct there.
- `unify-run-ending`, as revised 2026-12-24, moves the park reason and the run ending into
  `domain` and deletes `TakeOutcomeMapper` and `TakeExitCodeMapper`. This change is written
  over that result: it names `EscalationReport.parkReason()` as the owner of the reason, and
  no class of `application` (design D7).
- The table of design D5 of `unify-run-ending` gives each failure type its code. No type
  changes its code here. What changes is which type a manual resume ends with for a record
  it cannot read: `BranchShapeRefusedException` (7, reported), where it was
  `UnsupportedStateFileVersionException` (1, own) or a parse fault (1, generic). The sentence
  under that table about `gnomish usage` stays true. The sibling may add a note by its own
  `/opsx:update`. This change edits no sibling.
- `model-branch-register-pair`, as rewritten 2026-12-24, holds the whole git library and
  answers design D9 of this change in its design D10. NG2 and design D9 agree with it.
- `unify-run-ending` changes the return type of `createTask`. This change changes its parameters
  and is written over that result (design D4).
- Change scope: groups 1 to 5 of `tasks.md` are the entrance and the loading. Groups 6 to 8 each
  leave the build green, so the change can be cut after any of them.
