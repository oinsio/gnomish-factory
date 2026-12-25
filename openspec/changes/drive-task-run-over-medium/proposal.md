# Proposal: drive-task-run-over-medium

## Why

A task run is driven from an opened state to its terminal boundary by six sequences. Each one
describes the law, assembles the engine, runs it, records how the run ended and settles what
the run leaves. Four of them live in `application` and differ by the execution mode (host or
container) and by the command (`run` or `take`). The fifth is the box form of the manual run.
The sixth lives in `bootstrap` and drives the in-place run. The sibling
`single-entry-task-run` cut this work out as its non-goal NG1, and this change takes up every
point of that non-goal by name.

The whole-codebase audit of 2026-12-23 found the copies by reading. This change re-read each
one on 2026-12-24:

- `GitModeRunner.java:130-172` and `GitResumeContinuation.java:149-193` have the same body.
  The law binding is the only difference.
- `ContainerTerminalDrive.java:67-121` is that body over the box bundle (`SandboxRunSupport`).
- `TakeEngineExecution.java:118-199` and `TakeContainerEngineExecution.java:123-181` are the
  claimed forms, and each carries a marker "Kept in sync with" that names the other.
- `ManualRunDrive.java:122-163` in `bootstrap` runs the in-place form and holds the rule "a
  run that did not complete is a parked run".

The copies have drifted. Reading them side by side shows differences that no comment and no
requirement explains:

- A park of a manual run in a box is recorded while the box still runs, and the box is
  stopped afterwards (`ContainerTerminalDrive.java:131-137`). A park of a `take` in a box
  stops the box first (`TakeContainerEngineExecution.java:161`, `:189-198`). The comment of
  the record says "the box is stopped by the time this runs"
  (`ContainerRunTermination.java:101-110`).
- A park of a manual run reconciles origin in a box and not on the host, because the box's
  "keep" carries the reconcile for every caller (`ContainerRunTermination.java:194-197`).
- A park of a `take` is fenced on the host and assumed delivered in a box
  (`TakeContainerEngineExecution.java:172-176`).
- A completed manual run reads the progress back from the branch before it records the
  completion. A completed `take` records the progress the engine ended with.
- A failure out of the engine reconciles origin in a box and does nothing on the host.

The same drift exists around the copies. What is written when a run ends has a host writer
(`GitOutcomeRecorder`) and a box writer (`ContainerRunTermination` in `bootstrap`). A revoked
claim is ended by `RevocationHandler` on the host and by fifteen inline lines in a box. "Record
the ending, reconcile with origin unless it is a park, fence a park" is written at five sites
of `application` and `bootstrap`, and the name of the touchpoint is a text literal at each.
"Which medium does this run use" is a pair of nullable fields tested at eleven places of
`bootstrap`. Rules of the run sit in the composition root, where no spec of `application` can
reach them.

One more finding belongs to the medium. Task 7.3 of `fix-torn-pair-read` measured a loss and
recorded it as its NG13, with this change as the pickup. A host write builds its tree from the
worktree's index after `git add -A`, and nothing checks that the worktree stands on the commit
the write reads. When a writer on bare objects added a commit with a new file, the next host
write stages the removal of that file, and it leaves the branch without a word. A host
worktree is a medium of this change's port. So the port must guarantee that a worktree holds
what the record holds, or refuse. A re-reading on 2026-12-24 narrowed the fault. The host's own
writers on bare objects (`HostPendingCommit`, called by `GitAttemptPersistence.java:153-160`,
and the host cleanup, `GitTaskRepository.java:210-221`) move the branch past the worktree in
ordinary rounds. They change only paths the factory owns, and every host write restores those
paths from the registered commit before it stages (`EnvelopeRestore.java:72-86`). What can be
lost is content outside the factory-owned paths that reached the record past the worktree,
which a harvested commit of a box is.

A step added at the terminal boundary is today an edit in six places on two reporting forms,
and a place that is missed compiles. The owner's two goals are that the application does what
its specifications require and that the code is easy to change, to check and to extend. This
change gives the drive one owner and gives the execution medium a port, so the next rule of a
run has one place.

Order: this change starts after `fix-torn-pair-read`, `answer-git-questions-once`,
`refuse-task-with-gone-branch`, `own-sandbox-box`, `answer-tracker-calls-once`,
`unify-run-ending` and `single-entry-task-run` are archived. `model-branch-register-pair`
comes after this change, as its proposal states. `model-task-coordination` edits the release
of a revoked claim at both ends of the pair this change collapses. Whichever of the two is
applied second starts with `/opsx:update`. `unify-reports` and the two planned changes
`own-ledger-and-snapshot-formats` and `model-daemon-conditions` do not depend on the order
with this change.

Scope: the scope rule of `.claude/rules/process-invariants.md` (one initiative of one to four
weeks) does not hold the whole of NG1. This change is the run: the drive, the medium, the
closing and the result. The round half is cut out as NG1 of this proposal: the round of a
check, of a consultation and of a stage as an application service, the retry owner's move, the
environment factory and the wait on a launched program. The seam is the one the code has: the
drive calls the engine once, and everything of the cut half happens inside that one call.

Behaviour: this series of changes alters no exit code, no arm of a failure and no output
unless a proposal declares the alteration by name with its reason. The table "What an operator
sees change" below is that declaration for this change. It alters no exit code of an ending
that exists, and it adds one refusal, row 7.

## What Changes

- **ADDED** one application service that drives a task run from an opened run to its recorded
  ending. `run`, `run --resume`, `take` and the `serve` slot call it. The six sequences are
  deleted.
- **ADDED** the execution medium as a port with three implementations: in place, a host
  worktree, a box. It carries only what differs between the three.
- **MODIFIED** the steps at the terminal boundary have one order for every medium and every
  caller: what executes is stopped, the ending is recorded, origin is reconciled or the park
  is fenced, the tracker is written when a claim is held, and the medium is released last.
- **MODIFIED** the terminal write has one writer. `GitOutcomeRecorder` and
  `ContainerRunTermination` are deleted.
- **MODIFIED** a revoked claim has one handler for every medium. What the handler does is not
  changed: the box of a revoked run is left as the claim loss found it, and the lifecycle sweep
  stops it, as the stable scenarios say.
- **KEPT** a failure out of the engine under a claim stops nothing and asks origin nothing. It
  is a term of the claim, with the reason the stable scenario gives.
- **ADDED** one operation of the task-git port closes a run. The application names the ending
  and whether a claim is held. The order of the git steps is the adapter's.
- **MODIFIED** the touchpoint is a closed type of the adapter. The text parameter of
  `TaskBranchGit.reconcileRemote` goes, and so do `fenceParkDelivery` and
  `pushClosingBestEffort` as methods of that port.
- **MODIFIED** a park under a claim is fenced in container mode as it is in host mode.
  **BREAKING** for the park report of a container-mode `take`, row 1 below.
- **MODIFIED** a park of a manual run in a box calls the keep of the box before the park is
  recorded, and does not reconcile origin after it. Rows 2 and 3 below.
- **MODIFIED** an abort in a box stops the box before the abort is recorded. Row 4 below.
- **MODIFIED** a completed manual run records the progress the engine ended with, and a fresh
  claim of `take` continues with the run it created. The two reads of the branch go, and with
  each one failure arm. Row 5 below.
- **MODIFIED** a manual run in a box that fails out of the engine, and a run in a box whose law
  cannot be described, keep the box stopped as today and reconcile nothing. Row 6 below.
- **REMOVED** from `bootstrap`: the in-place drive of `ManualRunDrive`, the order at the end
  of a box run, the steps of `KeptGuardDenialsStep` and of `ContainerLeftovers`, the reader
  `ContainerTipReader`, and the eleven tests of "which medium".
- **REMOVED** the per-medium twins of the fresh run, the resume and the resume mechanics.
  Each caller has one class.
- **ADDED** the result of a run as one value built on the run ending. The run results of a
  take are built from it by one function.
- **MODIFIED** the three result types of the base and law bindings become one type.
- **ADDED** the commit a task worktree stands on is a known value, written in the same ref
  transaction as the task branch and the register. A host write stages only from a worktree
  that holds what the record holds outside the factory-owned paths. A worktree that lacks
  content of the record and holds nothing the branch history lacks is brought up. One that
  holds anything else is refused. Row 7 below.
- **ADDED** glossary entries: execution medium, terminal boundary, run closing, run result,
  worktree stand. The entry "Touchpoint" is corrected.

What an operator sees change. No exit code changes in rows 1 to 6.

| # | Situation | Today | After | Reason |
|---|---|---|---|---|
| 1 | `take` or `serve` in container mode parks a task and origin does not hold the park commit | the park is written to the tracker with no note; origin is asked once before the park is recorded | the delivery fence runs after the park is recorded: one question to origin, a push, one more push; a fence that fails adds the note "origin is behind" to the park report and writes the fence's WARN | the reason for the fence holds in both modes: a reader on another machine must see the commit the park refers to |
| 2 | `run` in container mode parks. The box is already stopped by the closing harvest of its last round. | the park is recorded, and then the keep of the box runs, which stops nothing more | the keep runs first and the park is recorded after it. No state an operator can see differs. A kill between the two leaves the stable window "killed between the round commit and the park record", and the resume reproduces the park. | one order for every caller: nothing is recorded before the keep, as `take` already does |
| 3 | `run` in container mode parks and origin is behind the local tip | one extra question to origin after the park, and a catch-up push | none, as in host mode; the recording push is the delivery, and the next run's boundary catches up | one rule for a park without a claim |
| 4 | a run in a box aborts; the process is killed between the two steps | the abort is on the branch and the box still runs | the box is stopped and the branch records no abort; the next pickup resumes the interrupted run | the same rule as row 2 |
| 5 | (a) `run` completes and the progress file is absent at the tip. (b) A fresh claim of `take` created the task and the record it just wrote is absent in the worktree. | (a) exit 1, an internal error "state is absent". (b) the same internal error for the task record, which the slot reports as a failure of the claimed run. | cannot arise: nothing is read back | the engine's outcome carries the run it ended with, and the creation answers what it created |
| 6 | With origin behind: (a) `run` in a box fails out of the engine; (b) the law of `run` in a box cannot be described; (c) the law of `take` in a box cannot be described, before its park. | the box is stopped and kept, then a question to origin and a catch-up push, with their WARN on a failure | the box is stopped and kept, and origin is not asked. In (c) the park that follows is fenced by row 1. | a run that records no ending is no terminal boundary, and the host asks nothing there |
| 7 | (a) A host run or resume finds that the record holds content its worktree lacks, and the worktree holds files that the branch history does not. (b) A host run or resume finds a worktree made by an older build that holds uncommitted files. | (a) the next host write commits the reverse of the other writer's commit, or the resume commits it as a salvage. (b) the files are leftovers, and when the worktree is stale as in (a) the same loss follows. | nothing is staged and nothing is written. `take` parks the task as `INFRA` (exit 13) with a report that names the worktree and the two commits. `run --resume` prints the same sentence and exits 7. `--discard-work` brings the worktree to the record. In (b), committing the files in the worktree also lets the run go on. | work of another writer must not leave the branch without a word, and a worktree with no recorded stand cannot prove that it is not stale |

## Capabilities

### New Capabilities

- `lifecycle/task-run-drive`: how one task run is driven to its terminal boundary: the one
  order of the boundary's steps, the execution medium and what it answers, the claim terms, the
  one handler of a revoked claim, and the result of a run.

### Modified Capabilities

- `git/git-task-persistence`: the closing of a run is one operation; the delivery fence of a
  park runs in every execution mode; the terminal-boundary reconciliation has one rule for a
  park without a claim; a host write stages only from a worktree that holds what the record
  holds.
- `tracker/tracker-take`: the stable requirement "Revocation detected at round boundaries"
  gains two scenarios for the one handler. Its text and its four scenarios are not changed.
- `cli/manual-run`: a manual run ends through the one drive in all three media, and a
  completed run records the progress the engine ended with.
- `build-system/module-layering`: `bootstrap` holds no step of a run's end and no test of the
  medium.

## Goals

- G1: one sequence drives a task run to its terminal boundary. The six copies do not exist.
- G2: the execution medium is one port. No production code outside its factory tests which
  medium a run uses.
- G3: the terminal write and the revocation each have one writer.
- G4: `application` and `bootstrap` hold no order of git steps for closing a run and no
  touchpoint name.
- G5: `bootstrap` holds assembly and no rule of a run's end.
- G6: every difference between the six copies is an operation of the port, a term of the
  claim, or gone, and each one that changes behaviour is declared.
- G7: every kill window the move crosses is unchanged with the spec that proves it, or
  declared.
- G8: the git modules gain no dependency on the core, and no git concept gains a type in
  `domain` or `application`.
- G9: the cut half is described so that it can be proposed without this conversation.
- G10: no host write removes from a task branch what another writer of the factory added.

## Non-Goals

- NG1: the rounds of a run as an application service over the execution medium. This is the
  cut half, to be proposed as `run-rounds-over-medium`. Its content:
  - One application service "issue a request in an environment of the medium" for the three
    kinds of round: a stage round, the round of a check and the round of a consultation. Its
    steps today are in `bootstrap`: `CheckRound.java:138-171`, `ConsultRound.java:123-158`,
    `CheckDispatch`, `ExecutorDispatch.java:57-59`, `VerdictInput.java:94-108`.
  - `BoundTry.java:91-170` ("a throw after the environment was bound is an infrastructure
    failure with no result, and its denials are still read") and
    `InfrastructureRetry.java:46`, `:79-110` (the one retry owner). After `own-sandbox-box`
    the owner has three consumers, asks the runtime before a repeat (`RuntimeReturn`) and
    settles the box of a lost round (`IssuedRound.settleLost`). The class and its role
    interfaces move to `application` together. This change moves the implementer of
    `LostRoundSettlement` only (design D6).
  - The factory that opens an environment, seals the law and disposes the environment when
    either fails, written five times (`RoundBox.java:81-82`, `CheckBoxMaterializer.java:43-56`,
    `HostCheckEnvironmentSource.java:50-52`, `HostRoundEnvironmentSource.java:95-97`,
    `AgentCheckBinding.java:111-113`).
  - `ExecHandle.Wait`, the answer of a wait on a launched program in the port of the task
    environment, replaced by the program ending of `subprocess`. This is NG6 of
    `unify-run-ending` and NG2 of `own-sandbox-box`.
  - One rule for the reason of a box that could not be created, which is NG16 of
    `own-sandbox-box`.
  - The members of the round equipment this change introduces (design D3) as operations the
    round service asks for, in place of values `bootstrap` reads.
  What is lost until then: the rules of a round stay out of reach of a spec of `application`,
  and a second composition of rounds would copy them. Pickup: the change that adds a fourth
  consumer to the retry owner, a kind of round, a reason to the vocabulary of infrastructure
  reasons, a second composition of rounds, a fourth execution medium, or that replaces
  `ExecHandle.Wait`. A fourth medium would write the environment factory a sixth time and its
  own round equipment in `bootstrap`.
- NG2: the six places that run "start the drains, wait, join, sweep the group, judge a cut".
  This is NG7 of `unify-run-ending`. This change touches none of them. Pickup, restated: the
  change that next changes what a cut capture means.
- NG3: one write path for the lifecycle commits of the two task repositories. This is NG8 of
  `model-task-run-aggregate`, NG6 of `fix-torn-pair-read` and NG10 of
  `model-branch-register-pair`. This change gives the lifecycle write one caller. The host
  repository and the bare-object repository stay two writers behind one port. It adds no
  medium and no durable step to a lifecycle write. Pickup, restated: the change that adds a
  third repository, or a durable step to a lifecycle write.
- NG4: the round persistence of the two media (`GitAttemptPersistence` and
  `EnvironmentAttemptPersistence`) and the round environment sources
  (`HostRoundEnvironmentSource` and `SandboxRoundEnvironmentSource`). Both are rows of
  `docs/sync-pair-registry.md` and stay declared pairs (design D11). Pickup: the change of
  NG1 for the sources, and the change that lands a round and a lifecycle event in one commit
  for the persistence, which is NG3 of `single-entry-task-run`.
- NG5: replacing `TakeResult`. It stays the result of a take, which may run no task. Its
  members that are results of a run are built by one function (design D8). Pickup: the change
  that adds a result of a run, or `unify-reports` when it gives the reports one value.
- NG6: the assembly that the composition roots repeat for reasons outside the run: the
  provider conditions built at four sites, the box ownership at three, the startup of a
  tracker command at two (`TakeCommand.java:114-130`, `ServeCommand.java:103-131`). Pickup:
  the sibling `model-task-coordination` and the planned `model-daemon-conditions`, or the
  change that adds a collaborator to a slot.
- NG7: the double locate of a claimed take, which is NG7 of `single-entry-task-run`. This
  change does not touch `TakeWorkRouter`'s locate and adds no parameter to the resume opening.
  The deferral stands with its condition.
- NG8: the outcome loop of `run` (`RunnerOutcomeLoop`) and the engine call of `take` as one
  loop. The drive takes the loop from its caller. The stable requirement "Outcome loop with
  in-process resume" belongs to `run`. Pickup: the change that gives `take` a step of that
  loop.
- NG9: the type `GitObjects` in the box's round equipment (`SandboxRunPieces.attemptReader`).
  It is a type of the git library in a port of `application`. This change moves the record
  and does not add a second such member. Pickup: the sibling `model-branch-register-pair`,
  whose direction gate holds the list of such imports.
- NG10: a count of lost rounds that survives a run, a daemon condition for a refused version
  probe, and the abort record's retry. They are NG13 and NG15 of `own-sandbox-box` and NG3 of
  `unify-run-ending`, each with `model-task-coordination` as its pickup. This change edits
  none of their code.
- NG11: carrying the unrecorded work of a stale worktree onto the tip. Row 7 refuses such a
  worktree. The complete answer is a salvage by content: the difference between the worktree
  stand and the files, applied onto the tip by a three-way merge, as the box salvage lands
  its work. It needs the worktree stand of design D13 as its merge base, so it builds on this
  change. Pickup: the first report of a resume refused by row 7 whose work the operator did
  not want to discard, or the change that takes up NG3.
- NG12: stopping the box of a claimed run at once at a revocation or at a failure out of the
  engine. Today the run leaves the box and the lifecycle sweep stops it, and two stable
  scenarios say so. This change keeps that. What is lost: the box runs until the next sweep
  pass. Pickup: the change that gives a claimed run a stop that cannot change the class of the
  failure it reports, or a report of a box that ran on after a revocation and did harm.

Deferrals of earlier proposals and of siblings that this change meets:

- NG13 of `fix-torn-pair-read` (a task worktree that stands behind the tip it writes on):
  taken up (design D13, FR22, FR23, task groups 1 and 8). Its last case, work on an old base
  that should be kept, is deferred as NG11.

- NG1 of `single-entry-task-run`: taken up, point by point (design D12). Its items on the
  rounds, `BoundTry`, `InfrastructureRetry`, `ExecHandle.Wait` and the environment factory are
  deferred again as NG1.
- NG1 of `own-sandbox-box`: the execution medium as a port, the eleven tests of the medium and
  the order at the end of a box run are taken up. The round of a check as a service,
  `BoundTry`, `InfrastructureRetry` and the environment factory are deferred again as NG1.
- NG16 of `own-sandbox-box`: deferred again as part of NG1.
- NG1 of `unify-run-ending`: the service, the carrier of a take's result and the three
  binding results are taken up (design D8, D9).
- NG2 of `unify-run-ending` (the twins `BaseRefreshOutcome` and `ResumeBaseOutcome`): not
  met. They are answers of git, and `model-branch-register-pair` holds them.
- NG6 and NG7 of `unify-run-ending`: deferred again as NG1 and NG2.
- NG13 of `unify-run-ending`: the split of `DockerCli` and the rule for a runtime that dies
  in a round are `own-sandbox-box`'s. This change edits no docker class.
- NG4 of `model-task-run-aggregate` (the host and container twins of the resume path): taken
  up for the runners and the mechanics (design D7).
- NG7 of `make-checkpoint-gate-durable` (the static recipes `ContainerRunTermination`,
  `ContainerTipReader`, `RunAssembler`): the first two are deleted with their duties carried
  (design D4, D6). `RunAssembler` loses its three tests of the medium and stays a recipe.
- NG1 of `fix-envelope-medium` and NG8 of `model-task-run-aggregate`: deferred again as NG3.
- NG5 of `introduce-slot-wiring` (merging `SlotWiring` with `RunAssembly`): not met. The
  drive takes both as they are.
- `docs/refactoring-register.md`, entry "model-task-run-aggregate O1": this change deletes two
  callers of `RunCommand.End` and adds neither a `RunCommand` variant nor a lifecycle event.
  The entry stands with its pickup.
- `docs/refactoring-register.md`, entry "model-task-run-aggregate O3": this change adds no
  outcome kind and no reader of the recorded outcome outside `TaskRun`. The entry stands.

## Users & Scenarios

- U1: a maintainer adds a step at the terminal boundary and edits one class. The step runs for
  `run`, `take` and `serve`, in place, on the host and in a box.
- U2: an operator of a container-mode daemon reads a park report. When origin does not hold
  the park commit, the report says so, as it does in host mode.
- U3: a maintainer writes a spec of a rule of a run's end in `application`, with an in-memory
  medium and no docker.
- U4: a maintainer who adds a fourth medium implements one port and edits one factory.
- U5: a maintainer of the git library changes how a closing is delivered and edits one class
  of the adapter. No class of `application` names the steps.
- U6: an implementer of `run-rounds-over-medium` starts from one medium port that already
  answers the round equipment.

## Requirements

### Functional

- FR1: a task run SHALL be driven from an opened run to its recorded ending by one sequence.
  `run`, `run --resume`, `take` and the `serve` slot SHALL call it and SHALL hold no copy.
- FR2: the steps at the terminal boundary SHALL run in one order for every medium and every
  caller: stop what executes, record the ending, reconcile origin or fence the park, write the
  tracker when a claim is held and confirm it, and after a completion write the cleanup commit
  and release the medium last. The medium SHALL be released only behind the ending the tracker
  step produced, and under a claim by one owner.
- FR3: the execution medium SHALL be one port with three implementations: in place, a host
  worktree and a box. Its operations SHALL be the ones of the table of design D2.
- FR4: a caller SHALL differ from another caller by its claim terms and by how it reports the
  result, and by nothing else.
- FR5: the ending of a run SHALL be recorded by one writer. A park of a run without a claim
  SHALL record no owed tracker write, and every other ending SHALL record one.
- FR6: a revoked claim SHALL be ended by one handler in every medium: the leftovers are
  settled, the branch is pushed best effort, one stop note is posted and the claim is
  released. It SHALL never park, record an abort or finish, and it SHALL neither stop nor
  dispose what the medium holds.
- FR7: the closing of a run SHALL be one operation of the task-git port. The application SHALL
  name the ending and whether a claim is held, and SHALL hold no order of git steps.
- FR8: the touchpoint SHALL be a closed type of the adapter, and no port SHALL take its name
  as text.
- FR9: a park under a claim SHALL be fenced before its tracker write in every medium that has
  a task branch.
- FR10: a park of a run without a claim SHALL be recorded and SHALL NOT be followed by a
  terminal-boundary reconciliation, in every medium.
- FR11: no ending SHALL be recorded while a box of the task runs. The box SHALL be disposed
  before a completion is recorded, and stopped and kept before any other ending is recorded.
- FR12: a completed run SHALL record the progress the engine ended with. A fresh claim SHALL
  continue with the run it created. Neither SHALL read the task's documents back.
- FR13: a failure out of the engine, and a refused description of the law, SHALL record no
  ending and SHALL run no terminal-boundary reconciliation. A refused description, and a
  failure of a run without a claim, SHALL keep what the medium holds. A failure of a run under
  a claim SHALL leave the medium as it is.
- FR14: `bootstrap` SHALL hold no step of a run's end, no step of the settlement of kept
  denials or leftovers, and no rule "a run that did not complete is parked".
- FR15: which medium a run uses SHALL be decided in one place, and the round equipment SHALL
  be answered by the medium.
- FR16: the drive SHALL answer one run result built on the run ending. The results of a take
  that are results of a run SHALL be built from it by one function.
- FR17: the base binding of a fresh claim, the law binding of a resume and the law of the
  task tier SHALL answer with one result type.
- FR18: the fresh run, the fresh claim, the manual resume and the resume of a take SHALL each
  have one implementation for all media.
- FR19: `docs/glossary.md` SHALL define execution medium, terminal boundary, run closing and
  run result, and SHALL correct the entry "Touchpoint".
- FR20: no exit code, no arm of a failure and no output SHALL change beside the seven rows of
  "What an operator sees change".
- FR22: a host write SHALL stage only from a worktree that holds what the record holds: the
  tree of the registered commit the write reads and the tree of the commit the worktree stands
  on are equal outside the factory-owned paths. The commit a worktree stands on SHALL move in
  the same ref transaction as the task branch and the register, or not at all.
- FR23: a worktree that does not hold what the record holds SHALL be brought to the tip only
  when it holds nothing that the history of the tip lacks. Otherwise the write or the opening
  SHALL be refused, with nothing staged and nothing written. A worktree with no recorded stand
  SHALL gain one only from a proof that it holds exactly the tip, and SHALL be refused
  otherwise.
- FR21: every pair "Kept in sync with" of this area SHALL be collapsed or stay declared with
  its reason, row by row, and `docs/sync-pair-registry.md` SHALL say so.

### Non-Functional: Reliability

- NFR-R1: every kill window of the terminal boundary, of the revocation and of the settlement
  of kept denials SHALL be unchanged, with the spec that proves it, except the windows of rows
  1, 2 with 3, and 4, which are declared in design D10. The windows of a host write that row 7
  adds are the table of design D13.
- NFR-R2: each of the six paths SHALL be pinned by a characterisation spec before it is
  replaced, and the spec SHALL pass unchanged after the replacement, except for the features
  that the seven rows turn.
- NFR-R3: a second pass of every recovery this change touches SHALL change nothing.
- NFR-R4: a round lost to its environment SHALL be repeated as `own-sandbox-box` specifies,
  with the settlement of the lost box reached through the box medium.

### Non-Functional: Observability

- NFR-O1: every log line and event code of the terminal boundary, of the revocation and of the
  settlement of kept denials SHALL be written as today, with the same code and level, except
  in rows 1, 3 and 6.
- NFR-O2: the tracker SHALL receive the same writes in the same order as today for every
  ending, except the note of row 1.

### Non-Functional: Performance

- NFR-P1: no path SHALL make a call to origin that it does not make today, except the fence
  of row 1. The paths of rows 1, 3 and 6 SHALL make one call fewer for the reconciliation.

### Non-Functional: Security

- NFR-S1: push credentials SHALL stay with the factory. The execution medium SHALL expose no
  remote address and no credential to a caller.
- NFR-S2: the text of a task branch that the drive passes on SHALL keep its minted type, as
  today.

### Non-Functional: Cost

Considered and not applicable: the change adds no model call and no round.

## Operator Experience Criteria

- UX1: an operator sees no new key, flag, status or exit code. Row 7 adds one sentence and
  one coded log line for the refusal.
- UX2: the park report of a container-mode task names an origin that is behind with the
  sentence a host-mode park uses.
- UX3: `docs/guides/operator-guide-run.md` and the guide of `take` say that a park is fenced
  in both execution modes.
- UX4: the release notes of the version that carries this change list the seven rows.

## Success Metrics

- M1: the files `GitModeRunner.java`, `GitResumeContinuation.java`,
  `ContainerTerminalDrive.java`, `ContainerGitModeRunner.java`, `ContainerResumeOutcomes.java`,
  `TakeEngineExecution.java`, `TakeContainerEngineExecution.java`, `GitOutcomeRecorder.java`,
  `ContainerRunTermination.java`, `ContainerTipReader.java`, `KeptGuardDenialsStep.java`,
  `ContainerLeftovers.java`, `SandboxRunSupport.java`, `TakeContainerFreshClaim.java`,
  `TakeContainerResumeRunner.java`, `HostResumeMechanics.java` and
  `ContainerResumeMechanics.java` do not exist.
- M2: `grep -rn "new RunCommand.End(" --include='*.java' . | grep /src/main/` names one file
  of `application` and the adapters that implement the lifecycle port.
- M3: `grep -rn '"terminal-boundary"\|"resume-start"' --include='*.java' . | grep /src/main/`
  names one file, in `adapters/git`.
- M4: `grep -rn "reconcileRemote\|fenceParkDelivery\|pushClosingBestEffort" --include='*.java' application/src/main bootstrap/src/main`
  returns no line.
- M5: `grep -rn "Kept in sync with" --include='*.java' application/src/main | grep -c "Runner\|EngineExecution\|FreshClaim\|ResumeContinuation\|ResumeOutcomes\|RevocationHandler"`
  is 0.
- M6: `grep -rnE "sandbox (==|!=) null|hostRun (==|!=) null|freshBoxes == null" --include='*.java' bootstrap/src/main`
  returns no line.
- M7: `grep -rn "postNote" --include='*.java' application/src/main | grep -i revoc` names one
  file.
- M8: every feature of the characterisation specs of group 1 of `tasks.md` is green, and none
  was deleted. A feature that one of the seven rows turns names its row.
- M9: `grep -rn "TakeResult\.\(Delivered\|AwaitingHuman\|Aborted\|Revoked\|ParkOwed\)(" --include='*.java' application/src/main | grep "new "`
  names the mapping of design D8, the guarded park, the abort fuse and the take results that
  ran no task, as listed in design D14.
- M10: the root `./gradlew check` is green with no scenario removed from `openspec/specs/`.
- M12: `WorktreeStandIdentitySpec` passes on a real clone: after every host write the
  worktree stand is the registered commit; after a pending commit and after a lifecycle commit
  on bare objects the stand has not moved and the next host write is admitted; after a
  harvested commit that adds a work file the next host write is brought up or refused. The
  spec of task 1.10 that reproduces the loss is green with its expectation turned, and its two
  features of an ordinary host round with a pending commit pass before and after.
- M11: the measured table of differences (task 1.9) has no row marked "unexplained".

## Open Questions

- Q1: should a park under a claim be fenced in container mode? A container-mode daemon parks
  a task while origin is unreachable. Today the tracker shows the park at once, with no note,
  and a second machine that resumes the task after a human's answer reads a branch without the
  park commit. In host mode the same park carries the note "origin is behind". The options
  are: (a) fence in both modes, which is row 1; (b) keep the difference and make "a park is
  not fenced in a box" an operation of the port, with no reason to give for it; (c) remove
  the fence from host mode, against a stable requirement. The artifacts carry (a). It is
  advised because the reason for the fence does not depend on where the stages execute, and
  because the fence needs only the factory clone, which both modes have. The owner confirms or
  chooses (b). Task 1.7 measures that the fence runs over the clone of a box run before any
  code depends on it.
- Q3: what a stale worktree with work of its own ends as. A task ran on the host and parked,
  ran one pickup in a box in the same clone, and is resumed on the host. The worktree of the
  first run still holds files the gnome left uncommitted. Today the resume commits the
  difference to the new tip as a salvage, which removes what the box run added. The options
  are: (a) refuse, park as `INFRA` under a claim and exit 7 from `run --resume`, with
  `--discard-work` as the way on, which is row 7; (b) discard the old work without a word and
  go on; (c) carry the work onto the tip by a merge, which is NG11. The artifacts carry (a).
  It is advised because it loses nothing and decides nothing for the human, and because (c)
  builds on it. Task 1.11 first measures whether the state can be reached under the stable
  requirements. If it cannot, rows 7, FR22, FR23 and task group 8 end there.
- Q2: the name of the cut change, `run-rounds-over-medium`. The owner may rename it.
- Q4: when the cut change `run-rounds-over-medium` (NG1) is written. The cut stays. The owner
  has said that he dislikes work spread over many changes. The options are: (a) write its
  artifacts now, with the other planned changes, so that the series is whole on paper and is
  reviewed together; (b) write it when one of its pickup conditions arrives. The artifacts
  carry (b), because the round service is designed on the medium port, and that port is only a
  plan until group 3 of this change is built. The owner decides.
- Q5: what the first run of the new build does with a host worktree of an older build that
  holds uncommitted files. An operator replaced the build while a host round of a task was cut
  by a kill. The worktree has no recorded stand, so nothing proves that a box did not write to
  the branch in between. The options are: (a) refuse once, as row 7 (b) says, with two ways
  on: commit the files in the worktree, or `--discard-work`; (b) pass, as today, and accept
  that a stale worktree of an older build loses the other writer's file once. The artifacts
  carry (a). It is advised because (b) is the loss this part of the change exists to end, and
  because the refusal costs one operator action on a rare path.

## Impact

- Modules: `:application` (the drive, the medium port, the host and in-place media, the run
  callers of `run` and `take`, the settlement of leftovers and of kept denials),
  `:adapters:git` (the closing operation, the touchpoint type, the reader of an interrupted
  verification), `:bootstrap` (the box medium, the factory of media, the classes that lose
  their rules, architecture specs), `docs/`.
- `:domain` is not changed. `RunEnding` of `unify-run-ending` is used as it is.
- The plugin API: `TaskBranchGit` and `TaskGit` are ports of `application` and no part of
  `gnomish-plugin-api`. Task 0.3 confirms that no type this change edits is exposed, and stops
  if one is.
- The task branch format does not change. No commit is added or removed. Rows 2 and 4 change
  the order of one commit and one docker stop.
- No new dependency. No configuration key.
- `model-branch-register-pair` names `OriginReconciliation` and `ParkDeliveryFence` as
  consumers of its delivery service (its design D7). This change keeps both classes and their
  entry points and gives them one caller in the adapter, so that sibling's table stays true.
  That sibling starts with a reading of the code this change leaves (its task 0.1).
  The worktree stand is a third ref in the ref transaction of a host closing commit, outside
  the pair. That sibling needs this sentence in its design D3: "A host closing commit lands
  through a move that carries one companion line outside the pair,
  `refs/worktree/gnomish/stand` set to the commit that lands, with no expected value.
  `FactoryRegister.apply` writes it in the same `update-ref --stdin` transaction and runs that
  transaction in the task worktree, because the ref resolves nowhere else. The pair stays two
  refs: the stand is not shared, is never pushed, and no reader of the pair reads it. A move
  made on bare objects carries no such line."
- `model-task-coordination` keeps the pair of `RevocationHandler` and
  `TakeContainerEngineExecution` declared and names the salvage as the difference that
  belongs to this change. This change collapses the pair (design D5). The release it models
  stays one line of the one handler. That sibling needs this sentence in its section on sync
  surfaces: "After `drive-task-run-over-medium` the stop of a revoked run has one handler,
  `A/take/RevocationHandler`, for both execution modes. The release is one line there, and the
  pair with `A/TakeContainerEngineExecution` no longer exists."
- `single-entry-task-run` names the pickup of its NG1 as this change. It needs this sentence
  there: "`drive-task-run-over-medium` takes up the drive, the medium, the closing and the
  result, and defers the rounds again to `run-rounds-over-medium` (its NG1)."
- `own-sandbox-box` names `B/ContainerLeftovers.java` as the implementer of
  `LostRoundSettlement` and the one caller in `BoxDisposalOwnerSpec`. It needs this sentence
  in its design D16: "`drive-task-run-over-medium` moves the implementer to
  `A/run/BoxLeftovers.java` and the name in `BoxDisposalOwnerSpec` with it. The steps and their
  order stay." Its NG1 and NG16 need the pickup "`run-rounds-over-medium`" for the round of a
  check, `BoundTry`, `InfrastructureRetry` and the environment factory.
- `unify-run-ending` names this change as the pickup of its NG1, NG6 and NG7. It needs this
  sentence in NG6 and NG7: "`drive-task-run-over-medium` does not take this up. The pickup is
  `run-rounds-over-medium` for `ExecHandle.Wait`, and the change that next changes what a cut
  capture means for the six capture sites."
- `add-signal-transitions`, `add-stage-iteration` and `add-claim-return` edit the take routes.
  Each starts with `/opsx:update` after the siblings before it are archived, and task 0.4
  lists the files they share with this change.
