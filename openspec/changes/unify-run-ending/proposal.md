# Proposal: unify-run-ending

## Why

A run of a task ends in one of a few ways: the task was delivered, it stopped for a human, the
run failed, the claim was lost, or the run could not start. The factory says how a run ended in
five vocabularies (the outcome, the park reason, the kind of failure, the exit code and the report
to the tracker). Each vocabulary is decided in its own place, and the places disagree. The
facts below were read from the code on 2026-12-23. None of them was reproduced, so the tasks
begin with a measurement of each.

**The same failure is classified in six places.** `ClaimedRunFailureDispatch.java:126-143` maps
an exception to "release", "park", "rethrow" or "abort". `RunExitCodeMapper.java:97-121` maps
it to an exit code. `RunExceptionReporting.java:55-78` holds two more lists of exception classes
("prints its own message", "already reported"). `TakeBatchOutcome.java:101-106` builds a new
exit code mapper for one call. `TakeCrashAbort.java:101-108` walks the cause chain for a
recovery cause. A new failure type is added to up to four lists. One that is left out of the
dispatch becomes a crash and counts towards the abort fuse.

**Exit codes are bare numbers in six files, and two differences have no stated reason.**
The numbers stand in `RunExitCodeMapper.java:99-120`, `TakeExitCodeMapper.java:49-62`,
`ServeStartupGates.java:79`, `:107`, `:133`, `BoxesLeftException.java:19`,
`ConfigurationViolationsException.java:27` and in the callers of `AdmissionStoppedException`.
An unmet operator precondition exits 8 from `run` and `take` and 1 from the startup of `serve`
(`ServeStartupGates.java:107`). An escalation that asks no question exits 10 from `run`
(`RunExitCodeMapper.java:108`) and 13 from `take` (`TakeExitCodeMapper.java:52-55`).

**The reason a task stopped is decided twice, with two answers.**
`TakeOutcomeMapper.java:98-107` says that "cannot execute", "cannot verify" and "pipeline
mismatch" park the task with the reason `INFRA`. `SummaryAccumulatorListener.java:109-116`
writes the literal `"ESCALATION"` for every escalation of `run`. The comment beside it
(`:97-100`) says that the two word an identical situation identically. So the summary line of
`run` reports a broken environment as a question to the operator.

**The rule about an escalation lives outside the core, so `run` could not ask it.** The rule
at `TakeOutcomeMapper.java:98-107` is a pure function from `EscalationReport`, a type of
`domain.engine`, to an enum of three values. It lives in the package of `take`, and its
result type `ParkReason` lives in `gnomish-plugin-api`, in the package of the tracker port.
Design D8 part 2 of the archived change `model-task-run-aggregate` placed it there, with
the reason that the rule is the tracker protocol's and that `run` does not share it. `run`
then restated the rule by a literal of its own. The owner decided on 2026-12-24 that `run`
answers as `take` does, so that reason no longer holds, and this change reverses that part
of the decision (design D4).

**A failure line names the wrong command.** Every command of the factory passes through one
reporter, and its line for an unclassified failure is the literal `gnomish run failed: `
(`RunExceptionReporting.java:143`). `gnomish status` on a clone that git cannot read prints
"gnomish run failed", which was found during `fix-torn-pair-read` (task 1.30).

**A park can be lost while the result says that a human was asked.** "Park for a human" is
written five times as a call that is tried once, with no check of the claim and no retry
(`AbortHandler.java:157-167`, `TakeQuarantinePark.java:110-120`,
`FreshClaimBaseFailures.java:66-77`, `ResumeLawBinding.java:190-201`,
`TaskTierLaw.java:165-176`). `TakeDecisionResume.java:136` parks with no protection at all.
Only `GuardedPark` checks the claim and retries. When the tracker is down at one of the five,
the park is lost with one log line, the result is `AwaitingHuman`, and the process exits 13.
The task stays claimed until the lease expires and is then taken again. `GuardedPark` itself
returns the report text "whether the write landed or not" (`GuardedPark.java:85-87`), so its
callers also report `AwaitingHuman` for a park the tracker never took.

**A durable file format depends on a generated method.** `RecordedOutcome.java:42` stores the
place of an engine abort as `aborted.failedAt().toString()`. So `task.json` carries the text
`AttemptKey[taskId=…, stage=…, attempt=…]`. `BranchStateReader.java:168-172` puts that whole
text into the stage field of a new key, and `StatusReportJsonMapper.java:107` calls `toString`
on it again. `gnomish status --json` of such a task prints a key nested in a key. A new
component of `AttemptKey` would change `task.json`.

**Two readers judge a launched program by its exit code alone.** `ShellOutcome.java:57-62` and
`CommandRoundReport.java:111-119` read exit 126 and 127 as "the command could not run", with two
different sentences. `HostLauncher.java:111-121` states the opposite rule for the launcher: the
code together with the launcher's own line, never the code alone. How a program ended travels
through four types (`Termination`, `ExecHandle.Wait`, `CommandRunOutcome` and
`CommandProcessRunner.CommandOutcome`), and one conversion goes back to the type it came from
(`CommandProcessRunner.java:116-139`).

**A git failure is reported as the operator's mistake.** `GitFreshTaskSupport.java:77-88`
turns every failure of the first write of a task into a usage error with exit code 2. A task
id that is taken and a base that is missing are mistakes of the operator. A `git branch` that
was cut off, a `git add` that failed and a commit that could not be written are not. Under a
claim the usage error releases the claim and no abort is recorded, so the failure is never
counted.

**The catalogue of operator events repeats the copies.** Five codes mean "the park could not
be written" and five mean "the claim could not be released". An alert on either must list five
codes, and a sixth copy would add a sixth.

This change is number 4 of the series that follows the review of 2026-12-23. It starts after
`answer-git-questions-once`, `own-sandbox-box` and `answer-tracker-calls-once` are archived. It
builds on the guarded final write of `answer-tracker-calls-once` (design D5 and D12 there).

## What Changes

- A run of a task ends in one value, the **run ending**, with one closed set of members for
  `run`, `take` and `serve`. The value answers the questions about itself: whether the task
  waits for a human, whether the factory will take the task again by itself, whether the
  ending counts towards the abort fuse, and the park reason.
- How a run ended is split between the core and the application. The run ending, its
  answers and the **park reason** are types of `domain`. The escalation answers its own park
  reason there, and `run` and `take` both ask it. The exit codes, the table from an ending
  to its exit code, the classification of a failure from exception types, the tracker write
  and the operator's lines are in `application`. This reverses design D8 part 2 of
  `model-task-run-aggregate`.
- **BREAKING** for a plugin author: `ParkReason` moves from `gnomish-plugin-api` (package
  `app.port.tracker`) to `domain` (package `domain.engine`). `gnomish-plugin-api` exposes
  `:domain`, so an adapter changes one import and declares no new dependency. The plugin API
  takes one breaking version for this move and for the ten retired event codes below.
- A failure that ends a run without an outcome is classified once, into a closed **run failure
  class**. The classification fixes the exit code of a command that holds no claim and the form
  of the operator's line, and a claimed run reads what it does from the class.
- Exit codes become one named set, with one table from a run ending to its exit code.
- The change gives the ending of a run one vocabulary and one owner. It changes which exit
  code a failure gets, or what a claimed run does with it, in four places only. Each is
  listed here with its reason, and design D5 holds the table of every failure type before and
  after.
  - **BREAKING**: `gnomish run` exits 13, not 10, when it stops on "cannot execute" or on
    "cannot verify". Reason: `take` exits 13 for the same escalation, and a script should
    branch on the same number in both. A pipeline mismatch stays an internal error of `run`
    with exit code 1, as the stable requirement "Outcome loop with in-process resume" says.
  - **BREAKING**: `gnomish serve` exits 8, not 1, when an operator precondition refuses its
    startup. Reason: `run` and `take` exit 8 for the same refusal, and a supervisor needs a
    code it does not restart on.
  - **BREAKING**: a park that the tracker did not take ends the run as a **park owed** with
    exit code 16, where it ended as "awaiting a human" with 10, 11 or 13. A park skipped
    because the claim was lost ends the run as revoked with 14. A restated question whose
    park the tracker did not take ends as a park owed, where the tracker's failure went
    through the abort protocol and charged the fuse. Reason: the result must not say that a
    human was asked when the tracker shows no park.
  - **BREAKING**: a first write of a task that failed through no mistake of the operator
    exits 12 from `run`, not 2, and under a claim it goes through the abort protocol, where
    it released the claim. Reason: the failure must not advise another task id, and it must
    be counted.
- Every park of a claimed run goes through one guarded park. The six places that parked with
  one try now repeat the write under the bound of a final write.
- The place of an engine abort is stored in `task.json` as two fields, the stage and the
  attempt. The task branch format stays version 2: no released build wrote version 2, so the
  field is corrected before the release. A branch that an unreleased build wrote with the
  old text in that field is refused as corrupt, and the release notes of 0.2.0 say so.
- `gnomish status --json` prints the place of an abort as the label `<stage>#<attempt>` and
  adds the two fields `failedStage` and `failedAttempt`. The status contract stays version 1.
- How a launched program ended becomes one value in `subprocess`: it ran to its own exit with
  a code, it could not be started, it was cut off by a deadline, or it was interrupted. The
  command check and the command stage read it. The rule for exit 126 and 127 of a shell gets
  one owner and one sentence.
- The first write of a task returns what happened, in both implementations of the task
  repository (the host one and the container one). A taken task id and a missing base commit
  stay refused requests with exit code 2.
- The words a listing prints for a run state and a branch shape are written out, and no
  longer taken from class names.
- Ten codes of the operator event catalogue are retired and one is added.
- The class `TakeOutcomeMapper` is deleted. Its method `map` has no caller in main sources,
  and its method `parkReason` becomes `EscalationReport.parkReason()` in `domain`.
- The line of an unclassified failure names the command that ended:
  `gnomish <command> failed: <message>`. The line of `gnomish run` does not change.

## Capabilities

### New Capabilities

- `lifecycle/run-ending`: the closed set of ways a run of a task ends, the questions each
  ending answers, the run failure classes, and the one table of exit codes.

### Modified Capabilities

- `cli/manual-run`: the requirement "Exit codes by outcome family" gains code 13 for `run`,
  and the requirement "Outcome loop with in-process resume" names 10 or 13 for an escalation.
- `tracker/tracker-take`: the requirement "Exit codes by take result" names the park owed and
  its code. The requirement "Terminal tracker writes retry against an outage" says that every
  park is retried and that a park given up is a park owed. New requirements state the guarded
  park, its three results, and that `run` and `take` report the same park reason. The
  requirement "Terminal tracker writes retry against an outage" is also modified by
  `model-task-coordination`, which is synced after this change and writes its delta over this
  change's text.
- `pipeline/stage-engine`: a new requirement states that an escalation answers its own park
  reason, from its kind alone.
- `cli/cli-arguments`: the requirement "A reported failure is printed once" names the command
  in the line of an unclassified failure.
- `serve/factory-serve`: the requirement "Serve assesses operator preconditions at startup"
  names exit code 8.
- `git/git-task-persistence`: new requirements state the place of an abort and the result of
  a first write. The requirement "State-file JSON contract v1" is not changed.
- `observability/status-report`: a new requirement states how the place of an abort is
  printed.
- `lifecycle/subprocess-supervision`: new requirements state the ending of a launched program
  and the rule of a launcher's refusal.
- `executor/command-executor`: a new requirement states the one reading of the shell's exit
  codes for the command check and the command stage.
- `cli/task-inspection`: a new requirement fixes the words of a branch shape and a run state.
- `observability/factory-logging`: a new requirement states one event per step for an
  unwritten park and for a failed release.

## Impact

- `domain`: new `RunEnding`. `ParkReason` arrives from `gnomish-plugin-api`.
  `EscalationReport` gains `parkReason()`. `RecordedOutcome.Aborted` carries an `AttemptKey`.
  `RunState` and `BranchShape` gain a word for each member.
- `gnomish-plugin-api`: `ParkReason` leaves the package `app.port.tracker`. `Tracker.park`,
  `TrackerTaskState.AwaitingHuman` and `TrackerHealthTracker` name the type of `domain`. The
  module takes one breaking version, with its README row, its sample plugin and its
  compatibility baseline. 162 files name `ParkReason` today, 50 of them in main sources
  beside the type itself (design D14 lists them), and each changes one import.
- `application`: new `RunFailureClass`, `ExitCode`, and one classifier of a
  run's failure. `TakeResult` gains `ParkOwed` and the queries `ending()` and `exitCode()`.
  `GuardedPark` becomes the only caller of `Tracker.park`. `TaskRepository.createTask`
  returns a result. `TakeExitCodeMapper` and `TakeOutcomeMapper` are deleted.
  `RunExceptionReporting` is told which command it reports for.
- `adapters/git`: the mapper of `task.json`, the reader of the status report, and the two
  implementations of `createTask` with their two decorators.
- `subprocess`: new `ProgramEnding`. `adapters` and `adapters/agent`: the command core, the
  shell check and the command stage read it.
- `operatorevent`: ten constants deleted, one added.
- `docs`: the glossary, the three operator guides that carry a table of exit codes, the
  release notes of 0.2.0, the pair registry, the adapter author guide.
- No new dependency between modules. No module of the git library gains a dependency on the
  core, and no git concept gets a type in `domain` or `application`.

## Goals

- G1: `run`, `take` and `serve` use one vocabulary for how a run ended. A member of that
  vocabulary has one exit code and one park reason in every command, or the difference is
  written down with its reason.
- G2: the tracker and the result of a run never disagree about a park. A run reports
  "awaiting a human" only for a park the tracker took.
- G3: no durable file and no printed report depends on a generated `toString` or on a class
  name.
- G4: the command check and the command stage read the ending of their program from one
  value and one rule.
- G5: a failure of git that the operator did not cause is never reported as a usage error.
- G6: one step of the factory has one event code.
- G7: a rule about a type of the core lives in the core. The application holds what belongs
  to a command: exit codes, exception types, tracker writes and printed lines.

## Non-Goals

- NG1: the task run aggregate with one entrance, and one service that runs a task to its
  terminal boundary. `TakeResult` stays the carrier of a take's result and gains two queries.
  The three result types of the base and law bindings (`FreshClaimBaseBinding`,
  `ResumeLawBinding`, `TaskTierLaw`, each with `Bound`, `Parked` and `Released`) stay three
  types. Pickup: the change `drive-task-run-over-medium`, which is written and which the sibling `single-entry-task-run` cut out as its NG1; the single entrance to the task run stays with `single-entry-task-run`. The condition is the change that
  adds a fourth binding of a base or a law, or a second composition of a run.
- NG2: the twins `BaseRefreshOutcome` and `ResumeBaseOutcome` at the git port, and the four
  switches that turn them into the same three fates. They are answers of git and belong to the
  git library. The sibling change `model-branch-register-pair` takes the half that is git's:
  its library answers both with one type, and the adapter builds both application types from
  it. The two types of `application` and their four switches stay, and that change defers
  them again as its own NG2. Pickup, as that change restates it: the change that adds a
  third outcome type of a base refresh or a fifth switch over the two.
- NG3: the thread of a task and the tenure of a claim. This covers the abort record, which
  `AbortHandler.recordAbortBestEffort` writes once with no retry, so a lost record leaves the
  fuse uncounted. It also covers the three releases beside `ClaimOutageRelease`
  (`ClaimedRunFailureDispatch.java:212-219`, `RevocationHandler.java:87`,
  `TakeContainerEngineExecution.java:157`) and the four verdict types of an operator
  precondition. Pickup: the sibling change `model-task-coordination`. The condition is the
  change that adds a marker kind to the thread of a task, or the first task whose fuse did not
  trip because abort records were lost.
- NG4: the report value. The four outcome words of a pickup stay in `TaskSummary.Outcome` and
  in the ledger's `TaskOutcome`, and the two assemblers of a summary stay a declared pair.
  This change gives both the same park reason and one new word. Pickup: the sibling change
  `unify-reports`, or the change that adds a third assembler of a summary.
- NG5: one vocabulary for how a round ended. `Stop`, `EscalationReport`,
  `AttemptRecord.Result` and `EscalationKind` stay four types, and the exhaustive switches
  over `EscalationReport` outside the park reason stay where they are. Pickup: the change that
  adds a seventh kind of escalation or a new way for a round to stop.
- NG6: `ExecHandle.Wait` and the agent's `ProgramEnd`. The handle of the task environment
  keeps its own three results, and the command core converts them once. `InBoxExec`,
  `CapturedExec`, `HostExecHandle` and `OomAnnotatedExecHandle` are not changed, and a docker
  daemon that dies under a `docker exec` is still seen as a program that exited non-zero.
  This is NG2 of `own-sandbox-box`, whose condition ("the change that gives `subprocess` one
  value for an ended child") this change meets. It is deferred again, because the handle is
  the port of three media and its change belongs with the port of the execution medium.
  Pickup, restated: the change that replaces `ExecHandle.Wait`, or the first report of an
  outage that ended a file channel call as a plain I/O failure. The change that replaces
  `ExecHandle.Wait` is `run-rounds-over-medium` (the NG1 of `drive-task-run-over-medium`).
  `drive-task-run-over-medium` does not take this up.
- NG7: the six places that run "start the drains, wait, join, sweep the group, judge a cut".
  Pickup: the change that next changes what a cut capture means.
  `drive-task-run-over-medium` does not take this up (its NG2).
- NG8: named constructors for an executor's result and one base for the built-in executors.
  The reason token of a wrong role stays `REFUSED` in four executors and `NO_RESULT` in three.
  Pickup: the change that adds a field to the executor's result or a ninth built-in executor.
- NG9: the result of a finish that the tracker did not take. A delivered task is reported as
  delivered, because the delivery is the branch on origin, and the reconcile completes the
  write. Pickup: the first report of a task shown as working after its run reported delivery.
- NG10: telling a program's own exit 126 or 127 from the shell's. The stable requirements
  read both as "could not run", and the owner decided that this stays (Q1). Pickup: the
  first report of a command whose own exit 127 was read as a broken environment.
- NG11: the three event codes of a refused operator precondition and the two of a provider
  hold. Each is written by the command that ended, and the three commands stay three places.
  Pickup: `unify-reports`, or the change that gives the commands one reporter of an ending.
- NG12: renumbering exit codes. No number is moved to another meaning and no code is
  retired. Four endings change the code they return, and "What Changes" lists each. This is
  how NG4 of `make-run-headless` and NG3 of `remove-interactive-console` ("renumbering exit
  codes") are judged against this change: they stand.
- NG13: two things the sibling `own-sandbox-box` hands to this change, which this change does
  not take. The first is the split of `DockerCli`, so that its question half is private to the
  owner of the docker questions (design D11 there). The second is the rule for a container
  runtime that dies inside a round (Q1 there). The owner decided that rule on 2026-12-24:
  the runtime is started again and the round is repeated once on the same task, and a
  second failure escalates. It lands in `own-sandbox-box`. This change classifies every
  failure as it is classified today and edits no docker class. Pickup for the split: the
  change that replaces `ExecHandle.Wait` (NG6). Pickup for the rule: `own-sandbox-box`
  itself, by the owner's decision.
- NG14: three things beside the move of the park reason into `domain` (design D4). The
  first is one printed word for a park reason: the board and the ledger keep their tables of
  words, and the summary line keeps the name it prints. Pickup: the sibling `unify-reports`,
  or the change that adds a fourth park reason. The second is the place of
  `TaskRun.replyRequired`: it stays a static method of the task run, beside the park reason
  that the escalation now answers itself. Pickup: the change that adds a seventh kind of
  escalation. The third is the run failure class in the core: the classes are named by
  exception types of `application` and of the ports, so the set stays in `application`.
  Pickup: the sibling `model-task-coordination`, when it models the daemon conditions in the
  core.
- NG15: the words of a failed read of git inside an inspection command. `gnomish status` on a
  clone that git cannot read prints "refusing to record or compare it as a tip", which is
  the sentence of a writer (`BranchTipUnavailableException.java:70`). This change makes the
  line name the command (FR22) and does not reword the failure: the sentence belongs to the
  git port, and the sibling `model-branch-register-pair` makes one class the builder of that
  exception (`GitRefusals`, its design D19). Pickup: that change, or the first report of an
  operator who read the sentence as a refused write.

Deferrals of earlier proposals that this change meets:

- NG3 of `answer-tracker-calls-once` (how a run ends, the guarded park as a whole, the table
  of exit codes) is taken up.
- NG6 of `answer-git-questions-once`, which is the second half of NG9 of `fix-torn-pair-read`
  (a git failure reported as a usage error), is taken up as FR16.
- NG5 of `answer-git-questions-once` (the answers of launched programs) is taken up for the
  command check and the command stage, and deferred again for the rest as NG6.
- NG5 of `fix-terminal-receipt-convergence` (the drain of a local head without its register)
  names "the change that next touches the quarantine park". This change routes that park
  through the guard and does not change what is parked. The deferral stands. Pickup,
  restated: the change that next touches the local arm of the task-branch locate, or that
  changes which shapes the quarantine park receives.
- `docs/refactoring-register.md`, entry "model-task-run-aggregate O3: A null outcome of
  `TaskRun` means 'no outcome is recorded'": this change edits `TaskJsonMapper` and
  `RecordedOutcome` and adds no outcome kind. The entry stands with its pickup.
- `docs/refactoring-register.md`, entry "model-task-run-aggregate O1": this change edits
  `GitTaskRepository.createTask` and adds neither a `RunCommand` nor a lifecycle event. The
  entry stands with its pickup.
- `docs/refactoring-register.md`, entry "model-task-run-aggregate O2: The take order, the
  loaded branch and its state travel together through the resume routes": its pickup is the
  change that adds a parameter to one of the signatures it lists. This change routes the park
  of `TakeDecisionResume` through the guard, which needs the retry of a final write. The
  retry becomes a second component of the record `TakeDecisionResume`, supplied where
  `TakeLoadedBranchRoutes` already holds it. No listed signature gains a parameter and
  `ResumeMechanics` gains no method. The entry stands with its pickup.

## Users & Scenarios

- U1: an operator's script runs `gnomish run` or `gnomish take` and branches on the exit
  code. It learns from the code whether a decision is wanted (10), a gate is open (11), the
  environment must be fixed (13), or the tracker does not show the result yet (16).
- U2: an operator starts `gnomish serve` under a supervisor that restarts on failure. An
  unmet precondition exits 8, which the supervisor is told not to restart on.
- U3: the tracker is down while a task must be parked. The run waits under the bound of a
  final write. When it gives up, it says that the park is owed, and nobody is told that a
  human was asked.
- U4: an operator runs `gnomish status --json` on a task whose run was aborted and reads the
  stage and the attempt as two fields.
- U5: the project's own runner moves to a build with this change while an aborted task is in
  flight. Its branch is refused as corrupt, with the file and the field named, and the
  release notes give the steps to restart it.
- U6: a developer adds a failure type. It is added in one place, and the compiler names
  every switch that must learn it.
- U7: the author of a tracker adapter moves to the new version of the plugin API. The
  compiler names every use of `ParkReason`, the author changes the import, and the README
  row of the version says so.
- U8: an operator runs `gnomish status` on a clone that git cannot read. The failure line
  begins with `gnomish status failed`.

## Requirements

### Functional

- FR1: every run of a task, under `run`, `take` or a slot of `serve`, SHALL end in exactly
  one member of one closed set: delivered, parked with a park reason, park owed, aborted,
  revoked, stopped with a run failure class, skipped, nothing to do.
- FR2: a run ending SHALL answer four questions about itself: whether the task waits for a
  human, whether the factory takes the task again by itself, whether it counts towards the
  abort fuse, and the park reason. The exit code of the command SHALL be read from the
  ending by one table. No caller SHALL work an answer out from another fact.
- FR3: the park reason of an escalation SHALL be answered by the escalation itself, from its
  kind alone.
  A question, a spent attempt limit and a spent budget give `ESCALATION`. "Cannot verify",
  "cannot execute" and "pipeline mismatch" give `INFRA`. A pause at a gate gives
  `CHECKPOINT`. `run` and `take` SHALL report the same park reason for the same engine
  outcome. A pipeline mismatch SHALL stay an internal error of `run`.
- FR4: every exit code SHALL be a member of one named set, and a number SHALL mean the same
  in every command.
- FR5: a run that parked SHALL exit 10 for the reason `escalation`, 11 for `checkpoint` and
  13 for `infra`, in `run` as in `take`.
- FR6: an unmet operator precondition SHALL exit 8 from `run`, from `take` and from the
  startup of `serve`.
- FR7: two differences between the commands SHALL remain, each stated with its reason. An
  unexpected failure exits 1 where no claim is held and goes through the abort protocol (12,
  or 13 at the fuse) under a claim, because the abort record and the fuse live in the
  tracker. A foreign range exits 9 from `run --resume` and parks the task (13) under a claim,
  because `run` has no tracker to park in.
- FR8: a failure that ends a run without an engine outcome SHALL be classified once into one
  closed set of run failure classes: operator precondition, provider hold, dependency
  unreachable, refused request, quarantine, persistence failure, crash.
- FR9: the classification SHALL fix, together with the class, the exit code of a command
  that holds no claim and the form of the operator's line. A claimed run SHALL read what it
  does, and the count towards the fuse, from the class. No second list of failure types SHALL
  exist. No exit code and no arm of a claimed run SHALL change but the four "What Changes"
  lists.
- FR10: every park of a claimed run SHALL check that the claim is still held, and SHALL
  repeat the write over a tracker outage under the bound of a final write.
- FR11: a park SHALL have three results. The tracker took it: the run ends parked. The claim
  was lost: the run ends revoked and nothing is written. The tracker did not take it within
  the bound, or refused it: the run ends with a park owed.
- FR12: a run SHALL report "awaiting a human" only when the tracker took the park.
- FR13: an aborted outcome SHALL record the place of the abort in `task.json` as the stage
  and the attempt, in two fields. A reader SHALL read back the place that was written.
- FR14: the task branch format SHALL stay version 2, because no released build wrote it. A
  `task.json` that holds a text in the place of an abort SHALL be refused as malformed, with
  the file and the field named, and its branch SHALL classify as `Corrupt`.
- FR15: `gnomish status --json` SHALL print the place of an abort as the label
  `<stage>#<attempt>` in `failedAt`, and SHALL add the fields `failedStage` and
  `failedAttempt`.
- FR16: the first write of a task SHALL have three results, on the host and in a container
  alike. A task id that is taken and a base commit that the clone does not hold are refused
  requests (exit 2), each named. Every other failure is a persistence failure (exit 12 from
  `run`, the abort protocol under a claim) and is never reported as a usage error.
- FR17: how a launched program ended SHALL be one of four values: it ran to its own exit
  with a code, it could not be started, it was cut off by a deadline, it was interrupted.
- FR18: "the launcher could not start the program" SHALL be concluded only from the
  launcher's exit code together with the launcher's own line, and in one place.
- FR19: the command check and the command stage SHALL read exit 126 and 127 of the shell by
  one rule, and SHALL name the cause in the same words.
- FR20: a listing SHALL print a branch shape and a run state by words written beside the
  type. A renamed class SHALL NOT change a printed or serialized word.
- FR21: a park the tracker did not take SHALL be logged under one event code for each of its
  three causes, whichever place asked for the park. A release that failed SHALL be logged
  under one event code.
- FR22: the line of an unclassified failure SHALL name the command that ended, as
  `gnomish <command> failed: <message>`, on the error stream and in the log record.

### Non-Functional: Performance

- NFR-P1: the guard SHALL cost one conditional read of the task for each attempt of a park,
  as it does for the guarded park of today.
- NFR-P2: a park that meets a tracker outage SHALL hold its slot for at most the bound of a
  final write (10 minutes by default). This is new for the six places that parked without a
  retry.

### Non-Functional: Reliability

- NFR-R1: a park owed by a run whose outcome is on the branch SHALL be made up by the
  reconcile of the next pickup, as a deferred park is today.
- NFR-R2: a park owed by a run that recorded nothing on the branch SHALL leave the claim to
  expire. The next pickup meets the same failure and parks again. No state is made up for
  the occasion.
- NFR-R3: a text in the place of an abort SHALL never be parsed. No reader guesses what an
  old file means.
- NFR-R4: an interrupted wait of a park SHALL end the retry at once and leave the interrupt
  set, as the retry of a final write does.

### Non-Functional: Observability

- NFR-O1: a park owed SHALL log one ERROR that names the task, the place that asked for the
  park and the cause.
- NFR-O2: the release notes SHALL list every retired event code with the code that replaces
  it.
- NFR-O3: the operator's line of a failure SHALL be chosen at the classification, together
  with the class: the failure's own message, nothing when the command already reported it, or
  the generic line with a stack trace in the log. A failure that prints its own message today
  SHALL keep doing so.

### Non-Functional: Security

- NFR-S1: the report of a park SHALL reach the tracker through the comment plane's exit and
  the comment budget, as today. The guard adds no sink for untrusted text.

### Non-Functional: Cost

- No requirement. The change calls no model.

## Operator Experience Criteria

- UX1: the operator guide carries one table of exit codes. Each row names the code, the
  ending, who must act and whether the factory retries.
- UX2: a run that owes a park prints one line: the task, that the tracker does not show the
  park, the cause, and that the next pickup parks it.
- UX3: the summary line of `gnomish run` names the park reason `INFRA` for a task that
  could not execute, as `take` does.
- UX4: `gnomish status --json` of an aborted task shows `"failedAt": "implement#2"`,
  `"failedStage": "implement"` and `"failedAttempt": 2`.
- UX5: the release notes of 0.2.0 say that `run` may exit 13, that `serve` exits 8 on an
  unmet precondition, that a park the tracker did not take exits 16, that a failed first
  write exits 12, which event codes were retired, and what a branch of an unreleased build
  with an aborted outcome gets.
- UX6: a `git add` that fails on a full disk during `gnomish run` prints the failure and
  exits 12. It does not advise another task id.
- UX7: the README of the plugin API names the version that moved `ParkReason`, the old and
  the new package, and the ten retired event codes.
- UX8: an unclassified failure of `gnomish status` prints `gnomish status failed: <message>`.

## Success Metrics

- M1: the red specs of task group 1 are green: six consequences, each shown before its fix.
- M2: the number of places that map a failure type to a fate is 1 (6 today).
- M3: the number of integer literals that are exit codes outside the named set is 0 in main
  sources (about 30 today, in 8 files).
- M4: the number of call sites of `Tracker.park` in `application` outside the port's
  decorators is 1 (7 today).
- M5: the number of places that build `TakeResult.AwaitingHuman` is 1 (12 today, two of them in the dead mapper).
- M6: `task.json` and the status report carry no text produced by `toString` of a record.
- M7: the number of places that compare an exit code with 126 or 127 is 2, the launcher's
  rule and the shell's rule (4 today).
- M8: the operator event catalogue has 10 constants fewer and 1 more.
- M9: the number of files outside `domain` that decide the park reason of an escalation is 0
  (2 today: `TakeOutcomeMapper.java` and `SummaryAccumulatorListener.java`).
- M10: `grep -rn "app.port.tracker.ParkReason"` over the sources and the documents is empty.

## Open Questions

None. The owner answered the questions of the earlier revision on 2026-12-23 and
2026-12-24. They are kept here as decided.

- Q1, decided: a command whose own exit code is 126 or 127 stays an infrastructure failure,
  as the stable requirements "Exit-code contract" and "The shell executor runs the command in
  the task environment" say. This change keeps the rule and gives it one owner (design D10).
  Task 1.8 records what `sh` prints in each case on Linux and macOS.
- Q2, decided: the tag `v0.2.0` is not set until this work is done and tested. `git tag -l`
  shows `v0.1.0` alone, and version 2 of the task branch format exists only on the branch
  that carries `model-task-run-aggregate`. So the place of an abort is corrected under
  version 2, with no bump (design D7). Task 6.1 still checks the tag before group 6. A tag
  that exists by then sends the group back to `/opsx:update` for version 3
  (`docs/adr/0025-breaking-changes-below-1-0.md`, item 3).
- Q3, decided: a park the tracker did not take exits 16, the existing code of "a dependency
  did not answer". No new code is added.
- Q4, decided: `gnomish run` exits 13, not 10, for "cannot execute" and "cannot verify". A
  script that tests `$? -eq 10` for "the task escalated" no longer matches an infrastructure
  escalation. The family test `$? -ge 10` still holds. The release notes say so (UX5).
- Q5, decided: `gnomish serve` exits 8, not 1, when an operator precondition refuses its
  startup.
- Q6, decided: how a run ended is split between `domain` and `application`, and `ParkReason`
  moves to `domain`. The plugin API takes a breaking version (design D4).
