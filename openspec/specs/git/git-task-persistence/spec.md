# git-task-persistence

## Purpose

Persist a manual-run task's full history — gnome changes, engine state, and audit trail — as commits on a dedicated git branch, so any factory instance can resume a task from the branch alone, with git as the sole source of durable state.

## Requirements

### Requirement: Host envelope reads resolve at the branch tip
In host mode, every read of a factory-owned `.gnomish-task/` file that a decision rests on — the resume bootstrap's `task.json`, the recorded `state.json` a resume or a completion reads back, and the current content a lifecycle rewrite carries forward (the pending-write marker clear, the decision append) — SHALL resolve at the branch tip the task worktree has checked out, never at the working-tree file.
**Implements**: FR1, FR2, FR5, FR9, NFR-R2 of fix-envelope-medium; FR10 of fix-egress-denial-channel
**Notes**: The working tree is where the next envelope version is staged for its commit; it is not a medium any reader consults for the current one.
**Notes**: The one spelling of the envelope's path names (the state directory, its two files, the decisions subdirectory) is `EnvelopePaths` in `:domain`, the lowest module every reader depends on.

#### Scenario: A stale worktree does not change what resume reads
- **WHEN** a previous process left the worktree without `.gnomish-task/` (a staged removal it
  never committed) while the branch tip still carries a `Completed` envelope
- **THEN** resume reads the `Completed` envelope from the tip, classifies the branch as a
  finished task awaiting cleanup, and routes to the completion finish — not to the delivered
  path

#### Scenario: A half-written worktree file is never carried forward
- **WHEN** a lifecycle rewrite runs over a worktree whose `state.json` differs from the tip's
- **THEN** the rewrite takes no field from the working-tree file, and the commit that lands is
  what the tip plus the rewrite imply

#### Scenario: Absence and unavailability are distinct answers
- **WHEN** the tip carries no `task.json`
- **THEN** the reader reports absence and the caller routes to the delivered recovery
- **WHEN** the read is cut off before git exits
- **THEN** the reader reports unavailability and no route is taken on that answer

#### Scenario: Every medium addresses the envelope by one spelling
- **WHEN** the host tip reader, the container tip reader and the shape classifier name the
  envelope's files
- **THEN** all three resolve the same path constants, so a renamed envelope file changes one
  declaration and every reader follows

#### Scenario: A hand-typed envelope path fails the build
- **WHEN** a production source outside the owner spells `.gnomish-task`, `task.json` or
  `state.json` as a literal
- **THEN** the build fails naming the file and the owner to use instead

### Requirement: Task lifecycle port
A `TaskRepository` application-layer port SHALL own task-scoped lifecycle writes: create the task branch and record the task context at start, append a `Decision` on resume, **approve a checkpoint**, **record a resume that consumed an outcome**, and record the `TaskOutcome`/escalation at completion or parking. The engine's `AttemptPersistence` port SHALL remain unchanged; the git adapter SHALL implement both ports over the same task branch.
**Implements**: FR3, FR7, FR8, NFR-R2 of make-checkpoint-gate-durable; FR1, FR2 of add-git-workflow; FR25 of add-sandbox-core; FR3 of harden-task-branch-contract

#### Scenario: Start creates the branch with the task context
- **WHEN** a git-mode run starts for a new task
- **THEN** the task branch is created and its first commit adds both `.gnomish-task/task.json` with the task context and an initial `.gnomish-task/state.json` at the first stage with zero attempts

#### Scenario: Approval is one commit past the gate
- **WHEN** the approval write is called for a tip whose position is `AwaitingApproval(stage)`
- **THEN** one commit lands whose `state.json` position is the stage after it (or the pipeline end), whose `task.json` outcome is null and marker false, and whose attempt history equals the tip's

#### Scenario: Approval of a non-gate tip refuses
- **WHEN** the approval write is called for a tip whose position is `AtStage`, the pipeline end, or a gate of another stage
- **THEN** no commit lands and the refusal names the tip's actual position

#### Scenario: Resumed write clears the outcome with the reset
- **WHEN** a continuation consumes a recorded `escalated` outcome without a decision
- **THEN** one commit lands carrying the reset `state.json` and `task.json` with `outcome` null and marker false, and no tip exists with one but not the other

#### Scenario: A first-round crash resumes from the initial state
- **WHEN** a run dies infrastructurally before any round completes and the task is resumed
- **THEN** resume reads the initial `state.json` from the STARTED commit and continues the first stage, with no crash loop and no unreturnable park

#### Scenario: A pre-contract tip is a legal shape
- **WHEN** resume finds a branch tip holding `task.json` but no `state.json`
- **THEN** the tip classifies as a legal pre-contract shape and the run resumes the first stage from scratch

#### Scenario: Parking records the outcome
- **WHEN** a run ends with `Escalated`
- **THEN** the outcome and escalation report are committed to `task.json` before the process exits

#### Scenario: Decision commit precedes materialization
- **WHEN** a sandboxed task is resumed with a human decision, an approval, or a consumed outcome
- **THEN** the lifecycle commit is created factory-side on the harvested tip and the environment is materialized after it, so the in-box clone already contains it

#### Scenario: Abort outcome needs no environment
- **WHEN** a sandboxed task aborts after a boundary violation
- **THEN** the aborted outcome is committed factory-side on the last harvested tip and the kept environment is not touched

#### Scenario: Concurrent tip movement fails the write
- **WHEN** another factory instance moves the task branch between the tip read and the ref update
- **THEN** the lifecycle write fails without force and no existing commit is lost

#### Scenario: Resumed write on a cleared outcome refuses
- **WHEN** the resumed write is called for a tip whose `task.json` outcome is already null
- **THEN** no commit lands and the write refuses

#### Scenario: Sandboxed lifecycle commits run on bare objects
- **WHEN** a lifecycle write runs for a sandboxed task
- **THEN** its commit is created factory-side over bare git objects in the factory clone, with no working copy, no checkout and no hook executed
- **WHEN** a lifecycle write runs for a host-mode task
- **THEN** its commit is made in the task worktree

### Requirement: Round commit of the whole working tree
In host mode a round SHALL be persisted as one commit of the entire working tree — gnome changes,
`state.json` and the round trace — except a completed git-mode round, which SHALL first close the
gnome's changes in a registered snapshot commit before verification, its round commit then
carrying `state.json` and the trace on top. In sandboxed mode a round SHALL close snapshot first:
a snapshot commit inside the environment, then, after verification, a state commit with
`state.json` and the trace.
**Implements**: FR2, NFR-R1 of add-git-workflow; FR21 of add-sandbox-core; FR19 of migrate-verify-to-executor-contract
**Notes**: A completed round is one whose stage executor answered `completed`; a failed round and one that asked a decision get no snapshot.

#### Scenario: Host round atomicity
- **WHEN** a host-mode round finishes and persist runs
- **THEN** a round that was not snapshotted lands exactly one new commit containing the gnome's file changes, `state.json`, and `attempts/<stage>/<round>/trace.jsonl`; a snapshotted round lands exactly one round commit with `state.json` and the trace, on top of the one snapshot commit with the gnome's file changes and the round's pending commits, if any, and no `state.json` of the round lands without its snapshot below it

#### Scenario: Sandboxed round closes as snapshot plus state
- **WHEN** a sandboxed round finishes and verification completes
- **THEN** the branch gains a snapshot commit with the gnome's file changes and a separate state commit with `state.json` and the round trace

#### Scenario: A persist failure aborts the task
- **WHEN** persisting a round fails, in host or sandboxed mode
- **THEN** the task aborts through the strict port instead of continuing past an unrecorded round

#### Scenario: A completed host round is verified at its snapshot
- **WHEN** the checks of a completed git-mode host round run
- **THEN** the task's register names the round's snapshot commit, whose tree holds the gnome's changes and the factory-owned paths of the commit registered before it

#### Scenario: A boundary violation of a completed host round takes no snapshot
- **WHEN** a completed git-mode host round's gnome range or uncommitted envelope edit is a violation, or cannot be judged
- **THEN** no snapshot commit lands, the register does not move, and the round's persist reports the violation and the task aborts, as for a round with no snapshot

### Requirement: Task branch naming and base
The task branch SHALL be named `gnomish/` + the sanitized taskId: every character outside `[A-Za-z0-9._-]` replaced by `-`, consecutive `-` collapsed, leading/trailing `.`/`-` stripped; an empty result or `.lock` suffix rejects the taskId. The authoritative taskId lives inside `task.json` — never parsed back from the ref name. The branch SHALL be created from the base ref the resolution decision names (see base-ref-resolution).
**Implements**: FR2, FR7 of add-git-workflow; FR4, FR6, FR8, FR10, FR15 of add-base-ref-resolution; UX3 of add-base-ref-resolution; FR15 of add-base-ref-resolution; FR15 of add-base-ref-resolution; FR15, NFR-S1 of add-base-ref-resolution

#### Scenario: Unsafe characters sanitized deterministically
- **WHEN** the taskId is `PROJ 42: fix/it`
- **THEN** the branch is `gnomish/PROJ-42-fix-it` while `task.json` keeps the original id

#### Scenario: Manual run stays offline
- **WHEN** `gnomish run` starts a task without `--base` in a clone with no
  reachable remote
- **THEN** the branch is created from the local HEAD with no fetch, no
  remote query, and no new failure mode

#### Scenario: One start-point owner
- **WHEN** any of the four fresh-start paths (host/container × run/take)
  creates a task branch
- **THEN** the start point comes from the shared resolution decision, and no
  path-local default substitutes for it

#### Scenario: A stale local branch does not redirect the base
- **WHEN** the clone's local `main` is behind origin's `main` and a task
  resolving to `main` is claimed
- **THEN** the task branch's first parent, the law commit, and the pinned
  SHA are all origin's refreshed `main` tip, and the local `main` is neither
  read nor moved

#### Scenario: An origin-only branch starts the task
- **WHEN** the resolved base is a branch that exists on origin and under no
  local ref of the clone
- **THEN** the refresh delivers it and the task branch is created from the
  delivered commit — no "base ref did not resolve" failure follows a
  successful fetch

#### Scenario: A planted local tag does not redirect the base
- **WHEN** the clone holds a local tag carrying the base branch's name and
  pointing elsewhere, and a task resolving to that branch is claimed
- **THEN** the task branch starts from origin's refreshed branch tip, not
  from the tag's commit

#### Scenario: An explicit base overrides the resolution
- **WHEN** a path that accepts `--base <ref>` is started with it
- **THEN** the resolution decision names that ref and the task branch starts from its commit

#### Scenario: No path pulls
- **WHEN** any run or take path creates, resumes or finishes a task branch
- **THEN** the runner issues no `git pull`

### Requirement: State directory with one writer per file
`.gnomish-task/` at the working-copy root SHALL hold exactly `task.json`, `state.json`, the round traces `attempts/<stage>/<round>/trace.jsonl` and — in git modes — the decision requests `decisions/<stage>-a<attempt>-<token>.json`. `task.json` SHALL be written only by `TaskRepository` and `state.json` only by factory-side components; a decision request, named by the round token per the decision-file protocol, is the single gnome-writable path. The gnome writes `state.json` never.
**Implements**: FR13 of make-checkpoint-gate-durable; FR3 of add-git-workflow; FR23 of add-sandbox-core; FR4 of fix-denial-report-attachment; FR3 of harden-task-branch-contract; FR2 of fix-denial-attribution-durability; FR15, FR17 of define-executor-contract

#### Scenario: History of past stages lives in git
- **WHEN** the task advances to the next stage
- **THEN** `state.json` contains only the current stage's attempts; earlier rounds remain in the file's git history

#### Scenario: Decision file keeps the one-writer rule
- **WHEN** a round leaves a decision request in `.gnomish-task/decisions/`
- **THEN** the gnome is that file's only writer and every other `.gnomish-task/` path keeps its single factory-side writer

#### Scenario: The request is named by its round
- **WHEN** two rounds of the same stage and attempt number run in one task — an answered question restarts the stage, or a killed round is retried
- **THEN** their decision paths differ by the round token, and the later round's path is not present on the tip it opens on

#### Scenario: task.json carries the task context and the outcome
- **WHEN** `TaskRepository` writes `task.json`
- **THEN** the file carries version, taskId, title, body, createdAt, baseCommit, decisions[] {text, author?, stage?, at?}, outcome — null | completed | paused{passedStage} | escalated{report} | aborted{failedAt, cause} — and lastEscalation, whose `cannotExecute` kind additionally carries the denials of the round that could not execute

#### Scenario: state.json has two writers in disjoint windows
- **WHEN** `state.json` is written after the STARTED commit
- **THEN** the writer is either the git `AttemptPersistence`, for a round write, or `TaskRepository`, for a lifecycle transition (the decision commit replacing the state with the reset one beside the appended decision, the approval write moving the position past the gate, the resumed write replacing the state with the reset one) in its own commit outside any round

#### Scenario: state.json carries the position and the current attempts
- **WHEN** `state.json` is written
- **THEN** it carries version, position, attemptsUsed, attempts[] {taskId, stage, roundToken, round, result, startedAt, stop, checks[], denials[], usage[]}, totals as the usage snapshot, and executorVersions {executor name → describe version}, the inner forms as in status-report v1

#### Scenario: A repeated stage visit overwrites the round trace at the tip
- **WHEN** a stage is visited again and a round of the new visit writes `attempts/<stage>/<round>/trace.jsonl`
- **THEN** the file holds one JSON line per tool call of that round, the tip carries the latest visit's version, and git history keeps every earlier version

Layered on `State-file JSON contract v1` as modified by `tighten-spec-contract` (archived; its
text is the stable text): that delta cut the body and added the notes and the scenarios "An attempt
without a stop reads as none" and "Unknown version refuses the inspection commands"; this text
adds the participant-usage round-trips (the record's fields are the ADDED requirement "Attempt
records carry identity and participant usage"), and both must survive the later sync.

### Requirement: Attempt denials in the state file
Each attempt record in `state.json` SHALL carry a denials list — structured findings recorded by the environment's egress guard during that attempt's round — separate from check results. The list SHALL NOT participate in the attempt's result, the stage's overall verdict, or the prior-failure feedback of a retry.
**Implements**: FR2, FR4 of fix-denial-report-attachment; FR7 of fix-denial-attribution-durability; FR3 of fix-egress-denial-channel

#### Scenario: Denials persist with the attempt
- **WHEN** a round with a guard denial is committed to the task branch
- **THEN** the attempt's entry in `state.json` carries the denial finding and its identity, and the attempt's result is unchanged by its presence

#### Scenario: Pre-existing state files stay readable
- **WHEN** a state file written before this contract addition is read
- **THEN** it parses under contract v1 with every attempt's denials read as empty

#### Scenario: Denials never feed retries
- **WHEN** an attempt with denials fails on a check and the stage retries
- **THEN** the feedback context of the retry contains only the check findings, not the denials

#### Scenario: A denial's identity is kept when known and when unknown
- **WHEN** a denial entry is recorded in an attempt's denials list
- **THEN** it carries the id of the guard start that recorded it paired with the record's sequence number when the source assigned one, and an entry without an identity is kept, its identity read as unknown

### Requirement: Escalation denials in task.json
A `cannotExecute` escalation recorded in `task.json` SHALL carry the denials read from the environment of the round that could not execute, using the same finding shape as check findings and attempt denials. The denials SHALL NOT appear in the attempt history — the round they belong to was never recorded as an attempt — and SHALL influence no derived field.
**Implements**: FR2, NFR-S1 of fix-denial-attribution-durability

#### Scenario: A parked task keeps the hung round's denial
- **WHEN** a task is parked after a round was killed on its round timeout having attempted a denied egress request
- **THEN** `task.json` carries that denial under `lastEscalation`, while `state.json`'s attempt history and `attemptsUsed` are unchanged

#### Scenario: Pre-existing task files stay readable
- **WHEN** a `task.json` written before this contract addition is read
- **THEN** it parses under contract v1 with the escalation's denials read as empty

#### Scenario: Escalation denials survive the resume
- **WHEN** the parked task is resumed and the escalation is superseded by later work
- **THEN** the recorded escalation and its denials remain readable in the file's git history

#### Scenario: An escalation denial carries its identity when known
- **WHEN** a `cannotExecute` escalation records a denial
- **THEN** the entry carries its source-assigned identity when the source assigned one, and an entry without one is kept, its identity read as unknown

#### Scenario: A round with no denial records an empty list
- **WHEN** a `cannotExecute` escalation is recorded for a round that produced no denial
- **THEN** `task.json` carries the escalation's denials as an empty array

### Requirement: State-file JSON contract v1
`task.json` and `state.json` SHALL carry `"version": 2` and follow status-report v1 conventions (camelCase, ISO-8601 UTC, millisecond durations, sealed types via `"type"`). Readers SHALL ignore unknown fields; an unknown version SHALL refuse resume and the inspection commands (`status`/`usage`) alike, with a clear error naming the file and the unsupported version. Status-report DTOs SHALL NOT be reused.
**Implements**: FR10 of make-checkpoint-gate-durable; FR4 of add-git-workflow; FR14, FR15, FR16, FR17 of define-executor-contract; FR4, NFR-R2 of model-task-run-aggregate
**Notes**: `awaitingApproval` and the attempt `stop` are pre-release amendments under version 1: no released branch carries either token, and an older build reading a newer tip fails closed as an unreadable envelope.
**Notes**: The equivalence with the live report is anchored by `status-report-v1.reference.json`.
**Notes**: Version 2 is the format of release 0.2.0, in which `state.json` records the stage visit. The heading keeps its first name; `docs/adr/0025-breaking-changes-below-1-0.md` gives the policy and `docs/releases/v0.2.0.md` the steps for a version 1 branch.

#### Scenario: Unknown version refuses resume
- **WHEN** `state.json` carries a version other than 2
- **THEN** resume stops with an error naming the file and the unsupported version

#### Scenario: Every position and stop variant round-trips
- **WHEN** each `Position` variant and each attempt stop variant is written to `state.json` and read back
- **THEN** the value read equals the value written, for every variant the sealed hierarchies permit, with no hand-listed subset

#### Scenario: Equivalence with the live report
- **WHEN** the same task history is rendered from events and from the persisted files
- **THEN** the two StatusReports are equivalent per the reference contract

#### Scenario: An attempt without a stop reads as none
- **WHEN** an attempt record in `state.json` has no `stop` field
- **THEN** it reads with stop `none`

#### Scenario: Unknown version refuses the inspection commands
- **WHEN** `status` or `usage` reads a `task.json` or `state.json` carrying an unsupported version
- **THEN** the command refuses with an error naming the file and the unsupported version

#### Scenario: Every participant entry round-trips
- **WHEN** a round with a `transform` entry carrying cost, a `verdict` entry without cost and an `ABSENT` entry is written and read back
- **THEN** the read record equals the written one, the absent cost stays absent and the `ABSENT` entry's model map stays empty

#### Scenario: The snapshot round-trips with its position
- **WHEN** a state whose `totals` carries `rounds`, `through` and an incomplete cost is written and read back
- **THEN** the read snapshot equals the written one

#### Scenario: A branch of release 0.1.0 is refused by its version
- **WHEN** a pickup meets a task branch whose `state.json` and `task.json` carry `"version": 1`
- **THEN** the branch classifies as `UnsupportedVersion`, the task parks once with a diagnosis naming the file and the version, and no round runs

#### Scenario: A delivered branch of release 0.1.0 stays Delivered
- **WHEN** a branch written by release 0.1.0 whose register names its cleanup commit is classified, by a pickup or by `gnomish status`
- **THEN** the shape is `Delivered`, and no commit lands

#### Scenario: A delivered task whose record cannot be read parks once
- **WHEN** a pickup claims a task whose branch is `Delivered`, whose finish never reached the tracker, and whose completed commit carries a state file of an unsupported version or one that cannot be read
- **THEN** the task parks once with a report that says it was delivered and names the file and the fault, no abort is counted, no round runs and no commit lands

#### Scenario: The steps of the release notes restart a refused task
- **WHEN** an operator applies to a refused version 1 branch the steps `docs/releases/v0.2.0.md` gives, and a pickup claims the task
- **THEN** the task starts at its first stage in visit 1 on a version 2 branch

### Requirement: Outcome protocol in task.json
`outcome` SHALL be null while a visit is in progress and SHALL be reset to null by the commit that begins each resumed visit — the decision commit, the approval commit, or the resumed commit — never by a later round's commit and never left to the next terminal write. These three SHALL be the only writers of `outcome: null`.
**Implements**: FR7, FR8, FR14 of make-checkpoint-gate-durable; FR5 of add-git-workflow
**Notes**: Removing the consumed requests is hygiene: a request is live only under its round's token (the decision-file protocol), so no reader depends on the removal.

#### Scenario: Parked and interrupted are distinguishable
- **WHEN** a resumed task's process dies mid-stage
- **THEN** `task.json` shows outcome null (interrupted) while a parked task shows its recorded outcome

#### Scenario: A checkpoint continuation clears the park
- **WHEN** a `paused` task is approved and the process dies before the next round commits
- **THEN** the tip's `task.json` outcome is null and its position is past the gate

#### Scenario: A reply-less return clears the park
- **WHEN** a task parked as `escalated(AttemptsExhausted)` is returned without a reply, picked up, and the process dies before the next round commits
- **THEN** the tip's `task.json` outcome is null and `state.json` carries the reset attempt counter, so the next pickup resets nothing a second time

#### Scenario: The consumed request leaves with the answer
- **WHEN** a container-mode task parked on a decision request is answered
- **THEN** the decision commit carries the answer, the reset state and no `.gnomish-task/decisions/` entry, and the tip before it still carries the request

#### Scenario: Every visit-opening commit removes the decision requests
- **WHEN** the decision, approval or resumed commit lands, on a tip with or without `.gnomish-task/decisions/`
- **THEN** that commit leaves no `.gnomish-task/decisions/` entry, and on a tip without the directory the removal changes nothing

#### Scenario: The last escalation outlives the visit and drives no recovery
- **WHEN** a task parked with an escalation is resumed and its outcome is reset to null
- **THEN** `lastEscalation`, kept apart from `outcome`, still carries the last question and answer, and no recovery decision reads it

### Requirement: Worktree lifecycle
In host mode, task worktrees SHALL live in `GNOMISH_HOME/projects/<name>/worktrees/<clone>/<sanitized-task-id>/`, outside the clone, where `<name>` is the registered project and `<clone>` the registered clone name of the `--dir` clone; two clones of one project SHALL never share a worktree folder. In sandboxed mode, the working copy SHALL be materialized and owned by the bound task environment; its location is a private adapter detail.
**Implements**: FR6 of add-git-workflow; FR1, FR2 of add-sandbox-core; FR9, NFR-R2 of add-project-registry

#### Scenario: Aborted keeps the evidence
- **WHEN** a task aborts after a persist failure
- **THEN** the working copy (worktree or environment) is left in place — it may hold the only copy of unrecorded work

#### Scenario: Kept environment is stopped, not running
- **WHEN** a sandboxed task escalates
- **THEN** its container is stopped with volume and network retained, and no gnome process keeps executing

#### Scenario: Same-named clones of different projects do not collide
- **WHEN** `~/work/api` is registered to project `billing` and `~/oss/api` to project `gateway`, and both work a task with the same id
- **THEN** their worktrees live under `projects/billing/worktrees/api/` and `projects/gateway/worktrees/api/` respectively

#### Scenario: Janitor stays in its clone
- **WHEN** the janitor runs for clone `widgets` of a project that also registers `widgets-demo`
- **THEN** it inspects only `projects/widgets/worktrees/widgets/` and leaves `widgets-demo`'s folder untouched

#### Scenario: The worktree path is shown to the operator
- **WHEN** a host-mode task starts
- **THEN** its worktree path is printed at start and `status` shows it

#### Scenario: Completion removes the working copy and keeps the branch
- **WHEN** a task ends `Completed`
- **THEN** its working copy is removed (host: `git worktree remove`; sandboxed: environment dispose) and the task branch stays

#### Scenario: A parked task keeps its working copy
- **WHEN** a task ends `Escalated` or `Paused`
- **THEN** its working copy (worktree or environment) is kept

#### Scenario: Runner start prunes worktrees and sweeps orphans
- **WHEN** the runner starts
- **THEN** it runs `git worktree prune` and the environment orphan sweep

### Requirement: Resume from the recorded branch
`--resume <task>` SHALL locate the branch — the local branch, else the touchpoint fetch of exactly `gnomish/<task>` and its register, else, only when origin cannot deliver, a tracking ref already present — then continue by `task.json` outcome: escalated → decision dialog; paused → confirmation; null → continue from the recorded position; completed → report "task done" and exit. A missing task working copy SHALL be materialized through the bound task environment from the branch state alone.
**Implements**: FR10 of fix-terminal-receipt-convergence; FR8 of add-git-workflow; FR6 of add-sandbox-core; FR7, FR12 of add-base-ref-resolution; FR13 of tighten-spec-contract
**Notes**: `git clone` brings a task branch as a remote-tracking ref without its register, so a present tracking ref does not end the locate (design D13 of tighten-spec-contract, amended 2026-10-13).

#### Scenario: Another instance resumes from origin
- **WHEN** the branch exists only on origin
- **THEN** resume fetches that single ref and materializes an environment that continues from the recorded position

#### Scenario: A tracking ref without a local branch still fetches the register
- **WHEN** no local task branch exists and a remote-tracking ref of it is already present, as a `git clone` leaves it
- **THEN** the locate runs the touchpoint fetch, and origin's register lands in the clone's register beside the refreshed tracking ref

#### Scenario: An unreachable origin falls back to the tracking ref
- **WHEN** no local task branch exists, a remote-tracking ref of it is present, and origin cannot deliver
- **THEN** the locate answers with that tracking ref, the clone's register stays as an earlier touchpoint fetch left it, and a branch with no register in the clone classifies `Unregistered` — the honest answer offline, never `Unknown`

#### Scenario: Autonomous resume refreshes the pinned base for the law
- **WHEN** a tracker-driven resume finds the task branch and a pinned base ref name
- **THEN** it narrow-fetches exactly that ref name as well, binds the law from its tip (pipeline-config), and treats an unreachable remote as an infrastructure failure like the base refresh; manual resume without a reachable remote binds from the local ref tip

### Requirement: Salvage of interrupted rounds
Uncommitted leftovers of an interrupted round SHALL be salvaged by default, through the port: if the environment or its volume still exists, the factory SHALL commit them there as a service commit that is not a round in `state.json` — in container mode in a helper container over the volume, never in the old box — and harvest them; if it is gone, resume SHALL continue from the last harvested branch state, losing at most the uncommitted tail, never corrupting recorded rounds.
**Implements**: FR10 of add-git-workflow; FR6 of add-sandbox-core; FR5 of harden-task-branch-contract; FR9 of harden-verification-integrity
**Notes**: Which files are gnome-owned is the shared factory-owned-paths policy (see execution-environment).
**Notes**: A kept box is never started again, so its volume is reached through a salvage helper (`sandbox/execution-environment`, "A box is never entered again"; design D20).
**Notes**: How a container salvage lands on the branch is the requirement "A container salvage lands as a commit the factory writes".

#### Scenario: Salvage feeds the QC loop
- **WHEN** resume finds uncommitted changes from a dead process
- **THEN** they are committed as a salvage commit and the next round starts with them in the working copy

#### Scenario: Factory files come from the tip, not the worktree
- **WHEN** the dirty worktree of a dead process holds a modified `.gnomish-task/state.json`
- **THEN** salvage commits only the gnome-owned work files, and the run continues from the `state.json` recorded at the branch tip

#### Scenario: Volume survives a dead container
- **WHEN** a factory instance dies mid-round but the task volume remains
- **THEN** a resuming instance salvages the leftovers from the volume as a salvage commit and continues

#### Scenario: Environment lost entirely
- **WHEN** both container and volume are gone
- **THEN** resume materializes a fresh environment from the branch and continues from the last recorded round without error

#### Scenario: Deliberate discard
- **WHEN** resume runs with `--discard-work` in sandboxed mode
- **THEN** the old environment is disposed and a fresh one materialized at the last round commit, with `state.json` unchanged

#### Scenario: Discard replays only the interrupted round
- **WHEN** resume runs with `--discard-work` in host mode
- **THEN** the working copy is reset to the last recorded round and the interrupted round is replayed, never the task from its start

### Requirement: Best-effort push
After every round commit, and after every task lifecycle commit a mode records, the adapter SHALL push the task branch best-effort: durability is the recorded branch state, and a failed push logs WARN and work continues. The first push of a newly created task branch is the one exception: it is load-bearing.
**Implements**: FR11 of add-git-workflow; FR5, FR21 of add-sandbox-core; FR1, FR2, FR6, NFR-O1 of fix-lifecycle-push; FR7 of harden-task-branch-contract; FR21 of harden-verification-integrity
**Notes**: The first push's retries are an infrastructure budget, not the bounded re-attempt that bound-subprocess-commands forbids spending on an interrupted or timed-out invocation.

#### Scenario: First push of a new branch is load-bearing
- **WHEN** the first push of a newly created task branch fails and its bounded retries are exhausted
- **THEN** the take aborts before any round starts, and no work executes on a branch origin has never seen

#### Scenario: Push failure does not stop work
- **WHEN** origin is unreachable after a round commit
- **THEN** a WARN is logged and the next round starts normally

#### Scenario: Gnome commit triggers a push
- **WHEN** the gnome commits mid-round in host mode and the next tool event is observed
- **THEN** the adapter pushes the task branch best-effort

#### Scenario: Mid-round tip movement in a box is pushed
- **WHEN** the gnome commits mid-round inside the environment and the rate-limited poll observes the moved tip
- **THEN** the adapter harvests the branch through the admission gate and pushes what it admitted best-effort, in the atomic push that carries the register unmoved

#### Scenario: Completion reaches origin without human involvement
- **WHEN** a task ends `Completed` with an origin remote configured, in host or sandboxed mode
- **THEN** after the outcome and cleanup commits are created the branch is pushed, and the origin tip equals the local tip with no manual push

#### Scenario: Park commit is pushed before the tracker signal
- **WHEN** a host-mode task parks (Escalated or Paused) and its outcome commit with the pending marker is recorded
- **THEN** the push attempt for that commit completes before the terminal tracker write is issued

#### Scenario: Lifecycle push failure stays best-effort
- **WHEN** origin is unreachable while a lifecycle commit after the first push is recorded
- **THEN** one WARN names the task, branch, and lifecycle event, the lifecycle operation still succeeds, and the run continues

#### Scenario: Local-only runs stay silent
- **WHEN** a task runs its whole lifecycle in a clone with no origin remote
- **THEN** no push is attempted at any lifecycle commit and no warning is logged

#### Scenario: A failed harvest skips the push
- **WHEN** a sandboxed harvest that precedes a push fails
- **THEN** the push is skipped with a WARN and work continues

#### Scenario: An undeliverable attempt commit fails an external check as infrastructure
- **WHEN** a stage declaring external checks cannot deliver its attempt commit to origin
- **THEN** delivery, a verified precondition of the poll loop (see stage-engine), fails and the check classifies as an infrastructure failure instead of expiring as a poll timeout

#### Scenario: Each lifecycle operation pushes once
- **WHEN** a mode records an appended resume decision, a terminal outcome, the `Completed` cleanup commit, or the tracker-write-confirmed commit, in host or sandboxed mode
- **THEN** exactly one best-effort push follows that lifecycle operation

#### Scenario: Completion pushes around the tracker write
- **WHEN** a task ends `Completed`
- **THEN** the outcome commit is pushed before the terminal tracker write and the cleanup commit is pushed after it — two lifecycle operations, two pushes

#### Scenario: A timed-out first push that landed counts as success
- **WHEN** the first push of a new task branch times out and the ref did land on origin
- **THEN** before any re-push the retry loop re-checks the remote tip within its own bound and treats the confirmed ref as success

#### Scenario: One owner pushes after lifecycle commits
- **WHEN** a caller records a lifecycle commit
- **THEN** the push comes from the lifecycle operation itself, and no caller issues a lifecycle push of its own

### Requirement: Origin reconciliation at task touchpoints
At resume start and at a run's terminal boundary, the factory SHALL compare the local task-branch tip with the origin branch tip (one remote-refs read) and, when origin is missing the branch or holds a strict ancestor of the local tip, push best-effort — so a push missed by an earlier crash or outage is delivered by the next instance that touches the task, whichever machine it runs on. No periodic or background reconciliation is introduced.
**Implements**: FR3, NFR-R1, NFR-O1, NFR-C1 of fix-lifecycle-push

#### Scenario: A missed terminal push is healed on resume
- **WHEN** an instance crashed after committing a terminal outcome but before its push landed, and any instance later resumes the task
- **THEN** the resume's touchpoint check finds origin behind and pushes the branch best-effort before the run proceeds

#### Scenario: Reconciliation never blocks the run
- **WHEN** the touchpoint check cannot reach origin
- **THEN** one WARN is logged and the resume or terminal path continues unchanged

#### Scenario: Up-to-date origin costs one read
- **WHEN** a touchpoint check runs and origin already holds the local tip
- **THEN** no push is attempted and the check's only remote interaction was the single refs read

#### Scenario: A parking terminal boundary spends no second read
- **WHEN** a run's terminal outcome is a park (Escalated or Paused), so the delivery fence runs over the same branch tip immediately afterwards
- **THEN** the terminal-boundary reconciliation is skipped and the fence's refs read is the boundary's only one; a `Completed` or `Aborted` boundary, which runs no fence, still reconciles

#### Scenario: Each touchpoint compares its own mode's tip
- **WHEN** the touchpoint check runs in host mode or in sandboxed mode
- **THEN** the local tip it compares is the one the touchpoint supplies from its own execution mode's reader

#### Scenario: A failed catch-up push degrades to a warning
- **WHEN** the touchpoint check finds origin behind and the catch-up push fails
- **THEN** one WARN is logged and the resume or terminal path continues unchanged

#### Scenario: A catch-up push says origin was behind
- **WHEN** the touchpoint check finds origin behind and pushes
- **THEN** the log says that origin was behind

#### Scenario: No origin remote makes the check a no-op
- **WHEN** the clone has no origin remote
- **THEN** the touchpoint check reads nothing, pushes nothing and logs nothing

### Requirement: Remote credentials are scrubbed from git's captured output
Every git command's captured stderr SHALL have URL userinfo — the `user:password@` or bare `token@` prefix a remote URL may carry — replaced by a fixed mask at the subprocess seam, before any caller can log it, attach it to an exception, or place it in a report detail the tracker publishes. The scrub SHALL be structural (any `scheme://userinfo@host` occurrence, any credential format), not a guess at particular token shapes.
**Implements**: NFR-S2 of fix-lifecycle-push

#### Scenario: A token-in-URL origin cannot leak through a push failure
- **WHEN** a push, fetch, or refs read fails in a clone whose origin URL embeds a credential, and git's stderr echoes that credential
- **THEN** the stderr the caller receives carries the mask in its place, and no WARN or report detail contains the credential

#### Scenario: Scrubbing keeps the failure diagnosable
- **WHEN** a failed git command's stderr is scrubbed
- **THEN** everything but the userinfo survives — the host, the path, and git's own message — and a URL without credentials is passed through unchanged

#### Scenario: Captured stdout is not scrubbed
- **WHEN** a git command's stdout carries a URL with userinfo, such as the configured origin URL
- **THEN** the caller receives stdout unchanged, so the adapter can read the origin URL itself

### Requirement: Delivery fence before a park's tracker write
In host mode, before the terminal tracker write of a park (Escalated or Paused), the factory SHALL verify the task branch tip is delivered to origin using the same delivery protocol external checks apply to attempt commits: a remote-tip ancestry check first, then a push with one bounded re-attempt on failure.
**Implements**: FR4, FR5, NFR-R2, NFR-O1, UX2 of fix-lifecycle-push

#### Scenario: Fence delivers before the park lands
- **WHEN** a host-mode park's first push attempt failed transiently and the fence's re-attempt succeeds
- **THEN** origin holds the park commit before the tracker's terminal write is issued and the park report carries no replication note

#### Scenario: Fence exhaustion surfaces instead of blocking
- **WHEN** every fence attempt fails against an unreachable origin
- **THEN** the park's tracker write still proceeds, the park report notes that origin is behind, and a WARN records the exhaustion

#### Scenario: No origin, no fence
- **WHEN** a host-mode task parks in a clone with no origin remote
- **THEN** the fence performs no remote interaction and the park proceeds exactly as before

#### Scenario: Fence exhaustion leaves the marker to the confirm protocol
- **WHEN** the fence exhausts its bounded attempts during a park
- **THEN** the fence neither blocks, fails nor delays the park beyond those attempts, and the pending-write marker stays governed by the existing confirm protocol alone

#### Scenario: Completed and Aborted outcomes run no fence
- **WHEN** a host-mode task ends `Completed` or `Aborted`
- **THEN** no delivery fence runs and the outcome's push stays purely best-effort

### Requirement: Push safety rules
Push SHALL be the adapter's monopoly, coded in factory logic — never expressed as rules for the gnome: credentials are not exposed to the agent and prompts contain nothing about push.
**Implements**: NFR-S1 of add-git-workflow; FR5, NFR-S1 of add-sandbox-core; FR21 of harden-verification-integrity

#### Scenario: Non-fast-forward never escalates to force
- **WHEN** a push is rejected as non-fast-forward
- **THEN** the adapter logs WARN and does not retry with `--force`

#### Scenario: No push machinery inside the box
- **WHEN** a sandboxed round runs
- **THEN** the environment holds no push credentials and no remote address, and the only path to origin is the factory-side push after harvest

#### Scenario: Push names exactly the task branch
- **WHEN** the adapter pushes a task branch
- **THEN** it pushes exactly the task branch `gnomish/<task>` and the task's register to `origin`, in one atomic push, never with `--force`

#### Scenario: A host mid-round push checks the branch first
- **WHEN** a host-mode mid-round push is about to run
- **THEN** it runs only if HEAD is on the task branch and the old tip is an ancestor of it

#### Scenario: A refused mid-round harvest leaves the verdict to the round boundary
- **WHEN** a sandboxed mid-round harvest is refused — not fast-forward, or the admission inspection rejects a commit in the fetched range
- **THEN** the push is skipped with a WARN, the branch tip is unchanged, nothing refused becomes durable, and the authoritative verdict is the boundary violation the round close reports

### Requirement: Gnome commits within a round
Gnome commits inside a round SHALL be allowed; the adapter's commit closes the round. Every admission of gnome commits — the harvest in sandboxed mode, the round close in host mode — SHALL run one inspection of the range above the register (the previous tip an ancestor, no second parent, `.gnomish-task/` untouched but for the round's decision request, no `gnomish: ` subject) with three outcomes: clean, violated or cannot-verify. A violation SHALL abort the task.
**Implements**: FR13, FR16 of make-checkpoint-gate-durable; FR12 of add-git-workflow; FR21, FR23 of add-sandbox-core; FR13 of harden-logging-observability; FR13, NFR-S2 of tighten-spec-contract
**Notes**: Stage instructions encourage the gnome to commit with plain git as it works.
**Notes**: A boundary violation breaks durability, which is why it aborts the task instead of failing the round.
**Notes**: The one inspection replaces the host and container twins of the check (design D18 of tighten-spec-contract); the harvest runs it before the branch moves, the host round close over `previousTip..HEAD`.

#### Scenario: Fine-grained gnome history is preserved
- **WHEN** the gnome makes three commits during a round
- **THEN** the round-closing commit builds on them and all four commits reach the branch

#### Scenario: History rewrite aborts
- **WHEN** at the round boundary the previous tip is no longer an ancestor of the branch
- **THEN** persist throws (host) or the ff-only harvest refuses (sandboxed) and the task ends Aborted

#### Scenario: Decision request is the one permitted state-directory write
- **WHEN** a gnome commit adds the current round's token path under `.gnomish-task/decisions/` and touches nothing else under `.gnomish-task/`
- **THEN** boundary verification passes; any other `.gnomish-task/` change still aborts

#### Scenario: A failed boundary probe never passes as clean
- **WHEN** the git invocation backing the boundary check exits non-zero
  (damaged repo, bad rev) while its output stream is empty
- **THEN** the check reports cannot-verify, the round aborts as an
  infrastructure failure with the git failure as evidence, no stage attempt
  is burned, and no boundary violation is attributed to the gnome

#### Scenario: A request under another round's name is a violation
- **WHEN** a gnome commit adds a file under `.gnomish-task/decisions/` whose name is not the current round's token path
- **THEN** boundary verification fails as a `.gnomish-task/` modification

#### Scenario: A resumed round is checked against its recorded token
- **WHEN** an interrupted verification is resumed from a snapshot commit and the resuming instance lands the round's state commit
- **THEN** the boundary check's carve-out and diff base are the token the snapshot's subject records — not a re-read of the tip, which on this path is the snapshot itself — and a persist with no round identity in hand throws rather than falling back to the tip

#### Scenario: Sandboxed boundary verification runs on harvested refs
- **WHEN** a sandboxed round closes
- **THEN** boundary verification runs factory-side against the quarantine ref the harvest fetched, before the branch moves to it, and a history rewrite is refused by the fast-forward-only harvest itself

#### Scenario: A service subject in a gnome commit is a violation
- **WHEN** a commit in the inspected range carries a subject starting with `gnomish: ` — the cleanup, snapshot, round or task-event form — and the factory did not write it
- **THEN** the inspection reports a violation naming the commit and its subject, and the commit is not admitted

#### Scenario: An uncommitted envelope edit does not ride the host round commit
- **WHEN** at a host round close the working tree holds an uncommitted change under `.gnomish-task/` other than the current round's decision request
- **THEN** persist restores the factory-owned paths from the registered commit before staging, the round commit carries the factory's own envelope, and the edit is reported as a violation

#### Scenario: A violation's Aborted outcome is built from the registered envelope
- **WHEN** a boundary violation aborts the task
- **THEN** the Aborted outcome commit carries `task.json` and `state.json` derived from the registered commit's envelope, never from the tip's, so a later pickup resumes from the factory's record

#### Scenario: No in-box check decides the boundary
- **WHEN** a sandboxed round's snapshot commit is made inside the environment and the harvested refs show a boundary violation
- **THEN** the factory-side verification of the harvested refs reports the violation; it is the only boundary check — the in-box snapshot commit runs no check of its own

#### Scenario: A host round boundary checks the worktree
- **WHEN** a host-mode round closes
- **THEN** persist checks that HEAD is on the task branch, that the previous tip is an ancestor, and that `.gnomish-task/` is untouched apart from the current round's decision request — in the committed range and in the working tree alike

#### Scenario: A boundary violation keeps its evidence
- **WHEN** persist throws on a boundary violation
- **THEN** the task ends Aborted with the evidence kept on the branch and, in sandboxed mode, in the kept environment

#### Scenario: Both boundary media report cannot-verify
- **WHEN** the git invocation behind the worktree diff (host) or the harvested-ref check (sandboxed) fails while producing its evidence
- **THEN** each medium reports cannot-verify, never clean and never violated

### Requirement: Sandboxed working copy is an independent full clone
In sandboxed mode, materialize SHALL create the working copy as a clone from the factory's local clone into the environment, built by the one transfer owner (see `git-transfer`): through git's transport path, never its local-path mode, with no hardlinks, a single branch, no tags, and validated objects — no network, no credentials, no remote address inside; the clone SHALL set the agent identity and `gc.auto 0`.
**Implements**: FR3 of add-sandbox-core; FR7, NFR-S1 of own-git-transfer-argv

#### Scenario: The box holds no way to the server
- **WHEN** an environment is materialized in container mode
- **THEN** the in-box clone has no configured remote pointing at the real server and no credentials anywhere in the box

#### Scenario: No shared objects with the factory clone
- **WHEN** the clone is created from the local factory clone
- **THEN** it shares no hardlinked objects with it, so in-box corruption cannot reach the factory's repository

#### Scenario: Operator tags do not enter the box
- **WHEN** the factory clone holds local tags, lightweight or annotated, pointing into the task branch's history
- **THEN** the in-box clone holds no tag

#### Scenario: The seed clone takes the transport path
- **WHEN** the factory clone holds an object git's validation rejects on the task branch
- **THEN** the seed clone refuses it — the local-path shortcut that would have copied it unchecked is never taken

### Requirement: Harvest protocol
The factory SHALL collect results by fetching the task branch from the environment into the quarantine ref `refs/gnomish-quarantine/<task>` with a factory-fixed refspec; the task branch SHALL move to the fetched commit only after the admission inspection passed, fast-forward-only. A tag, a submodule reference or a configuration value authored in the box SHALL change nothing in the factory clone beyond those two refs. Harvest SHALL precede any push.
**Implements**: FR5 of add-sandbox-core; FR6, NFR-S1, UX3 of own-git-transfer-argv; FR13, NFR-S2 of tighten-spec-contract
**Notes**: The refspec never takes a name produced inside the box; rewritten or refused history is the subject of the scenarios below.
**Notes**: The harvest fetch is a transfer built by the one transfer owner (see `git-transfer`); pushes run outside the environment with factory credentials.
**Notes**: The quarantine ref is git's own receive-side shape — objects admitted to the branch only after the check passed (design D18 of tighten-spec-contract).

#### Scenario: Rewritten history is refused at the boundary
- **WHEN** the branch history inside the box was rewritten
- **THEN** the admission finds the fetched commit is not a descendant of the task branch, the branch does not move, and the factory treats it as the existing history-rewrite violation

#### Scenario: The branch moves only through the admission
- **WHEN** any harvest runs — mid-round, snapshot, state commit or salvage
- **THEN** the fetch writes the quarantine ref alone, and the task branch ref is updated by the admission owner after its inspection, never by the fetch

#### Scenario: Refused content is not durable
- **WHEN** the admission refuses the fetched range
- **THEN** the task branch and the register are unchanged locally and at origin, and the refused commits remain reachable only from the quarantine ref for the violation report

#### Scenario: Hooks do not cross the boundary
- **WHEN** the gnome installs git hooks in the in-box clone
- **THEN** harvest transfers branch content only; no hook becomes active in any factory-managed copy

#### Scenario: A box-authored tag does not cross the boundary
- **WHEN** the gnome creates a tag inside the box pointing into the task branch's history
- **THEN** after harvest the factory clone holds no such tag, and `FETCH_HEAD` in the factory clone is untouched

#### Scenario: A malformed object is refused with the rewrite's report shape
- **WHEN** the box's branch carries an object git's validation rejects
- **THEN** the harvest is refused, the task ends as a boundary violation, and the report names what was refused in the same shape as a history-rewrite refusal

#### Scenario: A box-authored submodule or configuration changes nothing
- **WHEN** the gnome adds a submodule reference or sets a configuration value inside the box
- **THEN** after harvest the factory clone differs only in the task branch ref: no submodule is recursed into and no configuration value is taken over

#### Scenario: The harvest admits only the container transport
- **WHEN** the harvest fetch runs
- **THEN** its protocol allowlist names the container transport alone

#### Scenario: The harvest reads no operator configuration
- **WHEN** the operator's git configuration widens transfers (submodule recursion, prune, a URL rewrite)
- **THEN** the harvest fetch reads none of it and transfers only the task branch

### Requirement: Factory git executes no untrusted content
The factory SHALL never check out gnome-branch content into its own filesystem namespace: reading gnome branches happens via bare git object access, and materialization of untrusted content happens only inside task environments. Every factory git invocation SHALL carry the invocation policy's hooks neutralization, so no hook runs for any factory git operation whatever the clone's own configuration names; the factory SHALL persist no setting into a clone to achieve this.
**Implements**: FR17 of add-sandbox-core; FR1, FR2, FR6, NFR-S1, UX1 of own-git-invocation-policy

#### Scenario: Reading a gnome branch runs nothing
- **WHEN** the factory reads state files or artifacts from a gnome branch
- **THEN** it reads git objects directly, no checkout occurs in factory-owned paths, and no hook executes

#### Scenario: A hook path set in the clone after startup runs nothing
- **WHEN** the clone's local configuration points `core.hooksPath` at a directory holding executable hooks — set by the operator's tooling or by anyone else, before or after the factory started — and the factory commits, updates a ref, or adds a worktree in that clone
- **THEN** no hook in that directory runs

#### Scenario: The clone's configuration is not written
- **WHEN** the factory claims, resumes, or runs a task in a clone
- **THEN** the clone's `.git/config` is byte-identical before and after

### Requirement: Bounded git network invocations
Every git invocation that talks to a remote — fetching, pushing, listing remote refs, cloning,
updating a remote — SHALL be bounded: it terminates within a configured deadline plus a small kill
margin no matter what the remote does, including a connection that is accepted and then never
answers.
**Implements**: FR1, FR2, FR3, FR5, NFR-R1, NFR-R2 of bound-subprocess-commands

#### Scenario: A silent remote does not hang the run
- **WHEN** a push is issued to a remote that accepts the connection and then sends nothing
- **THEN** the invocation ends within the configured deadline, is reported as timed out, and the run
  continues to its next step

#### Scenario: No process outlives the deadline
- **WHEN** an invocation is terminated on deadline expiry
- **THEN** neither it nor any process it spawned remains running

#### Scenario: Local commands are untouched
- **WHEN** a local command such as a commit or a ref read is issued
- **THEN** it is not bounded and its exit code, output, and error text are exactly as before

#### Scenario: A full output pipe does not hide the deadline
- **WHEN** a bounded invocation writes more output than a pipe buffer holds
- **THEN** the output is drained concurrently with the running process, so the wait neither deadlocks nor outlives the deadline

#### Scenario: A timed-out outcome carries the captured output
- **WHEN** an invocation is forcibly terminated on deadline expiry
- **THEN** its timed-out outcome carries whatever output was captured up to then

### Requirement: Stall detection governs a progressing transfer
The factory SHALL enable git's own no-progress detection for the transports it uses — an abort when
throughput stays below a floor for a sustained window over HTTP, and connect plus keepalive limits
over SSH — configured per invocation only. The deadline SHALL remain a hard wall-clock bound on
every network command, which progress does not extend.
**Implements**: FR4, NFR-S1, G3 of bound-subprocess-commands
**Notes**: Stall detection is the primary mechanism for a dead connection; the operator raises `factory.git-network-timeout` for transfers that need longer.

#### Scenario: A slow but progressing transfer completes
- **WHEN** a large fetch over a slow link keeps transferring data
- **THEN** it is allowed to finish if it ends within the configured deadline; one still progressing
  when the deadline expires is ended as timed out, and the operator raises
  `factory.git-network-timeout` for transfers that need longer

#### Scenario: Operator git configuration is not modified
- **WHEN** any bounded invocation runs
- **THEN** the settings it uses apply to that invocation alone and no file of the operator's git
  configuration is written

### Requirement: Interruption and timeout are named outcomes
An invocation that was interrupted (a shutdown, a revoked claim) and one that expired on its
deadline SHALL each be a distinct outcome, never reported as an ordinary non-zero git exit.
**Implements**: FR6, FR7, FR8, NFR-O1, NFR-O2, NFR-S2, UX2, UX3 of bound-subprocess-commands
**Notes**: A timed-out push is an unknown remote outcome: the transfer may have landed even though the local command was killed.

#### Scenario: An interrupted delivery check spends no re-attempt
- **WHEN** the park delivery check is interrupted mid-push
- **THEN** no second push is attempted and the park report carries no claim that the remote is behind

#### Scenario: A timed-out push reads as a dead remote
- **WHEN** a best-effort push expires on its deadline
- **THEN** one warning is logged naming the timeout, the elapsed time, and the configured deadline,
  distinct from the warning a rejected push produces, and the round continues

#### Scenario: A timed-out delivery push is re-verified before any claim
- **WHEN** the park delivery push expires on its deadline
- **THEN** no second push is attempted, the remote tip is re-checked once within its own bound, and
  the park report claims the remote is behind only if that check confirms the tip absent — an
  unanswerable check yields "delivery could not be verified" instead

#### Scenario: Partial output of a killed process is still scrubbed
- **WHEN** a terminated invocation captured error text containing remote-URL credentials
- **THEN** the credentials are removed before the text reaches any log or operator-visible report

#### Scenario: An interrupted push is not reported as failed
- **WHEN** a best-effort push is interrupted before it ran to a verdict
- **THEN** the operator is not told that the push failed

#### Scenario: An interrupted delivery check reports delivery unverified
- **WHEN** the park delivery check is interrupted
- **THEN** it reports that delivery could not be verified rather than asserting that the remote is behind

### Requirement: Automatic origin divergence resolution
On resume with both local and origin branches present, the runner SHALL reconcile automatically: equal → continue; local behind → fast-forward to origin, discarding uncommitted leftovers; local ahead → continue from local (push catches up); truly diverged under a live claim → discard the local branch and continue from origin.
**Implements**: FR9, NFR-R3 of add-git-workflow; FR8, NFR-R3 of harden-task-branch-contract
**Notes**: Origin wins because a transition is durable across instances only once its push succeeded; that reasoning holds only where the claim protocol is in force, hence the gate on a live claim.

#### Scenario: Diverged histories resolve automatically under the claim
- **WHEN** local and origin task branches have diverged and the resuming instance holds a live claim
- **THEN** the local ref is reset to the origin tip via compare-and-swap, local drafts are dropped, and the run continues from origin with no operator intervention

#### Scenario: A claimless resume refuses the discard
- **WHEN** local and origin have diverged during `gnomish run --resume`, which holds no claim on the task in either execution mode
- **THEN** the local ref and working tree are left exactly as they were and the run exits with the operator-facing divergence report naming both tips, since no lease arbitrated between the two lines

#### Scenario: The reset never touches origin
- **WHEN** the discard-local reset executes
- **THEN** origin history is unchanged — no force push, no rewrite — and only the local ref moves

#### Scenario: A moved tip fails the CAS reset
- **WHEN** the local tip changes between the discard decision and the reset
- **THEN** the compare-and-swap fails, no ref is overwritten blindly, and the branch is classified again

#### Scenario: The CAS reset is the only non-fast-forward write
- **WHEN** any automatic reconciliation path runs — equal, behind, ahead, or diverged
- **THEN** origin receives no force push and no history rewrite, and the local ref moves other than fast-forward only through the compare-and-swap reset of a diverged line

### Requirement: One logical transition, one commit
Every logical transition of a task SHALL become durable as exactly one commit on the task branch; mutually-implied fields SHALL never split across commits. A kill between any two commits therefore never freezes a half-applied transition, and never a tip that permits what no commit has yet allowed.
**Implements**: FR1, FR3, FR5, FR7 of make-checkpoint-gate-durable; FR4 of harden-task-branch-contract

#### Scenario: Decision and attempt reset are one commit
- **WHEN** a resume decision is recorded
- **THEN** the commit carrying the decision also carries the reset attempt counter, and no tip exists with one but not the other

#### Scenario: Pass and advancement are one commit
- **WHEN** a round's verification passes
- **THEN** the commit recording the passing round also records the position the pass leaves the task at — the following stage for `auto`, the gate for `manual` — so a kill after it never re-runs the green stage and never runs past an unopened gate

#### Scenario: Stop and round are one commit
- **WHEN** a round ends in `DecisionNeeded` or `CannotVerify`
- **THEN** the commit recording the round carries the stop's content, and a tip holding the round without its stop does not exist

#### Scenario: Park outcome and marker are one commit
- **WHEN** a container-mode task parks
- **THEN** its outcome and the pending marker land in one commit, and no tip shows the outcome without the marker or the marker without the outcome

### Requirement: Atomic state-file writes
No reader of `.gnomish-task/` state files — a salvaging resume included — SHALL ever observe a partially written `state.json` or `task.json`: host-worktree writers SHALL write a temp file and atomically rename it into place, and the container-side persisters SHALL be atomic at commit granularity.
**Implements**: FR5 of harden-task-branch-contract
**Notes**: Each write medium realizes the invariant per the crash-consistency ADR's durability table.

#### Scenario: A kill mid-write on the host leaves a whole file
- **WHEN** the process dies during a host-worktree state-file write
- **THEN** the path holds either the complete previous content or the complete new content, and the next reader parses it without error

#### Scenario: A kill mid-write in the box never surfaces a partial file
- **WHEN** the process dies during an in-box `state.json` write, leaving a partial file in the box worktree
- **THEN** no commit carries the partial file, and neither resume nor salvage reads it — factory-owned files are restored from the branch tip

### Requirement: Verified tip resolution on durable paths
Any branch-tip resolution whose result is recorded durably (an attempt
commit's tip, a snapshot record) or gates a recovery decision SHALL verify
the resolving invocation succeeded and produced a non-blank ref; on failure
the operation SHALL fail with the git evidence rather than record or compare
a blank value. Read-only polling probes MAY skip their observation on a
failed resolution, but SHALL never treat it as an observed change. Both
attempt-persistence media follow the same rule.
**Implements**: FR13 of harden-logging-observability

#### Scenario: A blank tip is never recorded
- **WHEN** the tip resolution behind an attempt or snapshot record fails
- **THEN** the persist operation fails with the git failure as evidence and
  no record carrying a blank tip is created

#### Scenario: A failed poll observation is not a change
- **WHEN** a mid-round polling probe cannot resolve the branch tip
- **THEN** the probe skips that observation without reporting the tip as
  moved or lost

### Requirement: Base refresh fetch before task creation
In autonomous fresh starts the factory SHALL refresh the resolved base with a
narrow fetch of exactly that ref, after the factory clone is hardened and
before the task is created, writing it to a destination fixed per kind. The
refresh is fail-closed: no task branch is created from a base whose
freshness could not be established.
**Implements**: FR6, FR9, NFR-P1, NFR-R1 of add-base-ref-resolution; FR1, FR4, NFR-R1, NFR-S1 of signal-outage-gate-on-origin-contact; FR5, NFR-R1 of own-git-transfer-argv
**Notes**: The fetch is a transfer built by the one transfer owner (see `git-transfer`). Whether origin was contacted has one reader, the remote outage gate (see factory-serve, "Remote outage gate holds the feed off the tracker").

#### Scenario: Fresh base at claim
- **WHEN** origin's `develop` has advanced past the factory clone's last
  fetch and a task resolving to `develop` is claimed
- **THEN** the task branch starts from origin's current `develop` tip, and
  the clone's own local branches and HEAD are unchanged

#### Scenario: A name origin holds as both a branch and a tag parks the task
- **WHEN** the resolution decision names `hotfix` and origin holds both
  `refs/heads/hotfix` and `refs/tags/hotfix`
- **THEN** the task parks with a report naming both commits, no fetch of
  either is attempted, and neither namespace is preferred over the other

#### Scenario: A ref origin holds in neither namespace parks the task
- **WHEN** the resolution decision names a ref origin answers about and
  holds under neither `refs/heads/` nor `refs/tags/`
- **THEN** the task parks with a report naming the ref, and absence is
  recorded only because origin answered — an unanswered remote stays an
  infrastructure failure

#### Scenario: Tag base lands in refs/tags without force
- **WHEN** the resolution decision names tag `v2.3.0` and the clone holds
  no such tag
- **THEN** the narrow fetch writes `refs/tags/v2.3.0`, no other tag
  appears, and the branch starts from the tagged commit

#### Scenario: Diverging local tag parks the task
- **WHEN** the clone already holds `v2.3.0` pointing at a commit other than
  origin's
- **THEN** the fetch refuses to move the tag, the task parks with a report
  naming the local and origin commits, and no branch is created

#### Scenario: SHA base already present needs no network
- **WHEN** the resolution decision names a commit SHA the clone already
  holds
- **THEN** no fetch runs, the object is verified as a commit, and the
  branch starts from it

#### Scenario: Absent SHA is fetched as objects only
- **WHEN** the resolution decision names a commit SHA the clone does not
  hold and origin serves it
- **THEN** the fetch brings the object with no ref written for it,
  `FETCH_HEAD` is never read, and the branch starts from the SHA

#### Scenario: Unreachable remote creates no branch
- **WHEN** the base fetch exhausts its bounded retries against a dead remote
- **THEN** no task branch exists, no stage attempt is burned, and the
  failure is reported as infrastructure, not as a gnome or quality failure

#### Scenario: A populated submodule does not widen the refresh
- **WHEN** the operator's clone has a submodule initialized and origin's
  new base commit references a newer submodule commit
- **THEN** the refresh contacts the submodule's remote not at all, updates
  no submodule ref, and the task branch starts from the delivered base

#### Scenario: A clone-served success says origin was not contacted
- **WHEN** the resolution decision names a commit SHA the clone already
  holds, or a resume rebinds a pinned ref from the local tip of a clone
  with no origin remote
- **THEN** the successful outcome states that origin was not contacted,
  and the commit it names is the same one the refresh named before this
  fact existed

#### Scenario: A fetched success says origin was contacted
- **WHEN** a branch, a tag, or an absent commit SHA is delivered by a
  narrow fetch, or a resume rebinds through a configured origin
- **THEN** the successful outcome states that origin was contacted, with no
  additional fetch, probe, or subprocess run to learn it

#### Scenario: A branch base force-updates its remote-tracking ref
- **WHEN** the resolution decision names a branch whose origin tip is not a
  descendant of the clone's `refs/remotes/origin/<name>`
- **THEN** the narrow fetch updates `refs/remotes/origin/<name>` to origin's
  tip by force, and the task branch starts from that tip

#### Scenario: The refresh writes no FETCH_HEAD
- **WHEN** a base of any kind is refreshed
- **THEN** no `FETCH_HEAD` is written, and the delivered SHA is read back
  from the destination ref or the object

#### Scenario: The refresh leaves the operator's checkout untouched
- **WHEN** a base of any kind is refreshed
- **THEN** the operator clone's working tree, index, HEAD, `refs/heads/*`,
  and every pre-existing `refs/tags/*` entry are unchanged

#### Scenario: A base object failing validation parks the task
- **WHEN** the refresh receives an object git's validation rejects
- **THEN** the fetch refuses it, the task parks as a task-level outcome,
  and no task branch is created

#### Scenario: A remote refusing fetch-by-SHA parks the task
- **WHEN** the resolution decision names a commit SHA the clone does not
  hold and origin refuses to serve it by SHA
- **THEN** the task parks as a task-level outcome and no task branch is
  created

#### Scenario: The refresh runs under the network bounds and the clone lock
- **WHEN** the base fetch runs
- **THEN** it is bounded by the git network deadline with stall detection
  and credential scrubbing, retried by the existing git infrastructure
  retry policy, and holds the clone's mutation lock like every other fetch

#### Scenario: The origin-contact fact decides nothing
- **WHEN** a refresh states whether origin was contacted
- **THEN** the fact is not persisted, and no binding, park, or release
  decision changes with it

### Requirement: Base pin in task.json
`task.json` SHALL carry the base pin — the resolved ref, its kind (branch,
tag, or commit, as origin classified it at refresh), the commit SHA the
branch was created from, and the source rule that produced the decision —
written in the task-creation commit. The pin extends the existing
`baseCommit` slot behind the wire version gate.
Resume SHALL read the pin at the registered commit and never re-derive the
base decision (see base-ref-resolution).
**Implements**: FR7 of add-base-ref-resolution; NFR-O2 of add-base-ref-resolution; NFR-S2 of tighten-spec-contract

#### Scenario: The pin is read at the register
- **WHEN** resume binds the law of a task whose tip is above its registered commit
- **THEN** the pin comes from the registered commit's `task.json`, and a pin on a commit above the register is never read

#### Scenario: Creation commit carries the pin
- **WHEN** the task-creation commit on a fresh branch is inspected
- **THEN** its `task.json` already names the resolved ref, its kind, the SHA,
  and the source rule, and the SHA equals the commit's own first parent

#### Scenario: Legacy task file reads as unpinned
- **WHEN** a pre-pin `task.json` carrying only `baseCommit` is read
- **THEN** it parses under the version gate with ref and rule absent, and
  resume proceeds exactly as before this change

#### Scenario: Resume re-resolves only the pinned ref
- **WHEN** a pinned task is resumed after its base designator, or the
  configured default, changed
- **THEN** resume fetches the pinned ref name to its current tip and never
  reads the designator, the configured default or default-branch discovery
  to derive the decision again

#### Scenario: Pin round-trips the wire
- **WHEN** a pinned task file is written and read back
- **THEN** ref, kind, SHA, and rule survive unchanged, covered by a
  data-driven round-trip spec over every rule constant and every kind
  constant

#### Scenario: A pin without a kind reads with the kind absent
- **WHEN** a legacy `task.json` carrying only `baseCommit`, or a pin written
  before the kind existed, is read
- **THEN** it stays readable and reports the kind absent

#### Scenario: An unknown pin token reads forward-compatibly
- **WHEN** a `task.json` pin carries a rule or kind token this build does
  not know
- **THEN** the read does not fail: an unknown rule reads as the unknown rule
  and an unknown kind reads as absent

#### Scenario: The law and the pin guard bind from the pinned SHA
- **WHEN** a fresh start pins a base whose SHA differs from the clone's
  `HEAD`
- **THEN** the law and the external-check pin guard bind from the pinned
  SHA, never from the clone's `HEAD`

### Requirement: Factory register ref
The factory SHALL keep, per task, the ref `refs/gnomish-factory/<task>` in origin and in its clone, naming its latest closing commit: STARTED, a round's state commit, a snapshot, an outcome, an approval, an appended decision, a salvage, an operator admission, the cleanup. Every push of a task SHALL carry the branch and the register in one atomic push; a mid-round push or harvest SHALL move no register. Every touchpoint fetch of the branch SHALL fetch the register with it, atomically.
**Implements**: FR10, FR11 of fix-terminal-receipt-convergence; FR13, NFR-S2 of tighten-spec-contract; FR21, FR22 of harden-verification-integrity
**Notes**: The register is the factory's trust anchor on the branch: a commit id is content-addressed, and only a factory closing push moves the ref (design D13 of tighten-spec-contract).
**Notes**: A mid-round push sends the register at the closing commit it already names, so origin's register is never behind a closing commit origin's branch contains (design D25 of harden-verification-integrity).
**Notes**: In host mode the gnome shares the clone and can move the ref; the host tier carries no integrity claim (design D19), and the register there is a detection.

#### Scenario: Branch and register land together
- **WHEN** a closing commit is pushed
- **THEN** origin's task branch and register both name the new commit, or neither moved — a refusal of either ref lands nothing

#### Scenario: A mid-round push leaves the register
- **WHEN** a mid-round push or an admitted harvest pushes the branch
- **THEN** the register at origin and in the clone still names the previous closing commit, and the same atomic push carried it

#### Scenario: The register follows every closing commit
- **WHEN** any factory closing commit lands — STARTED, state, snapshot, outcome, approval, decision, salvage or cleanup
- **THEN** after its push the register and the branch tip are the same commit, on a bare origin, for every closing path of both media

#### Scenario: Killed between admission and push
- **WHEN** an instance dies after the admission moved the branch locally and before its push
- **THEN** the next pickup fetches the register and the branch from origin, the register names the last closing commit, and the next harvest re-admits the range as an ordinary open round

#### Scenario: The touchpoint fetch carries the register
- **WHEN** a pickup, a status read or a reconcile fetches the task branch from origin
- **THEN** the same transfer fetches the register, and the branch is never guessed: a non-ancestor register classifies it `Unknown`, a register origin does not carry leaves it `Unregistered`

#### Scenario: A third party's fetch brings the branch without its register
- **WHEN** an operator's `git fetch`, a `git pull` or an IDE's periodic fetch lands a task branch as a remote-tracking ref in the factory clone
- **THEN** the clone holds no register for it, the branch classifies `Unregistered` on a local read, and the next factory touchpoint of that task — a locate, a `status <task>`, or the `serve` janitor's branch pass — fetches the register in place and classifies the branch by its content

#### Scenario: A rejected branch update leaves the register unmoved
- **WHEN** a touchpoint fetch cannot write the branch's remote-tracking ref in the clone (a ref stands under its name, or another writer moved it under the fetch)
- **THEN** neither the tracking ref nor the register moves, and the fetch reports the rejection

#### Scenario: The reconcile brings the register forward
- **WHEN** the clone's task branch equals or is ahead of origin's, and origin's register is on that line while the clone holds no register or an ancestor of origin's
- **THEN** the reconcile moves the clone's register to origin's in one ref transaction that verifies the branch unmoved

#### Scenario: A register ahead of origin's is never rolled back
- **WHEN** the clone's register is ahead of origin's on one line — a closing push that was lost, on a branch pushed before every push carried the pair
- **THEN** the reconcile leaves the clone's register naming its own closing commit

#### Scenario: A mid-round push delivers a lost closing commit with its register
- **WHEN** a closing push was lost and a mid-round push follows
- **THEN** origin's branch holds that closing commit and origin's register names it, on a bare origin, for both media

### Requirement: Factory-side branch-tip observation
In sandboxed mode the factory SHALL observe the task branch's tip in the environment by a poll, run and rate-limited on the factory side.
**Implements**: FR5 of add-sandbox-core; FR6, NFR-S1, UX3 of own-git-transfer-argv; FR4 of tighten-spec-contract
**Notes**: Split from "Harvest protocol".
**Notes**: No event-driven tip detection exists: the poll runs on the agent's progress events only. A future detection is constrained to only wake the rate-limited poll — the event itself triggers no harvest or push — and to watch the reflog (`.git/logs/HEAD`) rather than ref files, because refs may be silently packed into `packed-refs`.

#### Scenario: Tip observation is a rate-limited factory-side poll
- **WHEN** the gnome moves the branch tip inside the environment repeatedly within one poll interval
- **THEN** the factory observes the tip by its own poll, at most once per interval

### Requirement: Cleanup commit on completion
On `Completed` the outcome commit SHALL carry a pending-cleanup marker, and a cleanup commit removing `.gnomish-task/` from the branch tip SHALL follow as the destructive last step of the completion sequence, while every state file stays reachable in branch history as the audit trail. On both media the cleanup commit SHALL be built factory-side from the tip's tree objects, never from a working copy or its index.
**Implements**: FR15 of add-git-workflow; FR25 of add-sandbox-core; FR10 of harden-task-branch-contract; FR3, FR4, FR7, NFR-O1 of fix-envelope-medium; FR4, NFR-R1 of fix-terminal-receipt-convergence
**Notes**: The scenario title "The cleanup commit is built per mode" is kept from the replaced requirement so its markers stay valid; it now states one writer for every mode.

#### Scenario: Clean tip, full history
- **WHEN** a task completes
- **THEN** the branch tip contains no `.gnomish-task/` while every round commit remains in history

#### Scenario: Kill between outcome and cleanup does not re-run the final stage
- **WHEN** an instance dies after the `Completed` outcome commit (marker present) but before the cleanup commit
- **THEN** the next pickup finishes the cleanup, pushes, and delivers the tracker finish — without re-entering the engine or re-running any stage

#### Scenario: Cleanup works after dispose
- **WHEN** a sandboxed task completes and its environment is already disposed
- **THEN** the outcome and cleanup commits are still created factory-side and pushed, with no environment required

#### Scenario: Cleanup follows every constructive receipt
- **WHEN** a task completes
- **THEN** the cleanup commit is created only after the constructive steps have their receipts, and the terminal tracker finish is delivered only after the constructive receipts as well

#### Scenario: The cleanup commit is built per mode
- **WHEN** a task's cleanup commit is created, in host or sandboxed mode
- **THEN** it is built factory-side from the tip's bare tree objects in the clone's `.git`, with a private index, and lands with the factory register in one ref transaction under the tip's compare-and-swap
- **AND** no checkout of the branch occurs in factory-owned filesystem and no worktree index is touched — the host's task worktree included

#### Scenario: A tip without the state directory is a cleanup no-op
- **WHEN** the cleanup step runs, in host or sandboxed mode, on a branch tip that carries no `.gnomish-task/`
- **THEN** no commit is created, whatever the host working tree holds — the guard tests the branch tip, never the working tree

#### Scenario: A host worktree already missing .gnomish-task/ does not affect the cleanup
- **WHEN** a host task's tip is `CompletedUncleaned` while its worktree no longer holds `.gnomish-task/` (a killed predecessor removed it there), and the next pickup reuses that worktree
- **THEN** the cleanup commit is built from the tip, the tip ends without `.gnomish-task/`, the worktree is removed, and a second pickup changes nothing

### Requirement: Task branch adoption
A task branch a clone holds only as a remote-tracking ref SHALL become local through one owner, by one ref transaction that creates `refs/heads/gnomish/<task>` at the tracking tip under a compare-and-swap on absence — no checkout, no `git branch`, no name git resolves itself. Every path that writes the branch SHALL adopt before it writes; a head that adoption created whose closing push origin rejects SHALL stay as the clone holds it.
**Implements**: FR7, FR8, FR9, NFR-R1 of fix-terminal-receipt-convergence
**Notes**: The register is not moved by an adoption: the touchpoint fetch that refreshed the tracking ref already landed origin's register in the clone's register (design D9).
**Notes**: No adoption is undone, force-pushed or pushed again by a claimless path (design D12): a clone keeps every finished local branch, so the loser's line costs one ref, no more than a cleanup the clone had won; it has no recovery owner: the shape is terminal and inert, every reader judges it by its registered tip, and a claimless path fails closed on it (proposal NG4).

#### Scenario: A remote-tracking-only branch is adopted at its tracking tip
- **WHEN** a clone holds the branch only as `refs/remotes/origin/gnomish/<task>` and a write path runs
- **THEN** `refs/heads/gnomish/<task>` exists at that tip, the clone's register is unchanged, and no checkout occurred

#### Scenario: Two adopters land one head
- **WHEN** two processes adopt one branch of one clone at once
- **THEN** one create lands, the other reads the branch back as local at the same tip and proceeds, and neither fails

#### Scenario: The host worktree is added on an existing local branch
- **WHEN** a host bootstrap materializes a task worktree
- **THEN** the branch was adopted first and the worktree is added on that existing local branch, never on a name git had to resolve

#### Scenario: A lost cleanup race leaves the adopted head in place
- **WHEN** a head adoption created carries a cleanup commit whose push origin rejected because another clone delivered first
- **THEN** the head and the register stay at that cleanup commit, origin is untouched and holds the other clone's one cleanup commit, and the clone's next claimless pass reads the tip as `Delivered`, writes nothing and pushes nothing

#### Scenario: A diverged adopted head is left standing by every reader
- **WHEN** the clone holding that line later reconciles the task at a touchpoint, takes it under a claim after the tracker lost the finish, or runs a manual `run --resume` on it
- **THEN** the reconciliation declines the catch-up push and reports that origin's tip is not an ancestor of the local tip, the claimed take reads `Delivered` and reports the task done, and the manual resume fails closed on the divergence — no path deletes, moves or force-pushes the head

#### Scenario: A cleanup push that does not reach origin keeps the adopted head
- **WHEN** the cleanup commit's push on an adopted head does not run to its own exit
- **THEN** the head stays and the next touchpoint pushes it

#### Scenario: A branch that exists nowhere is not adopted
- **WHEN** neither the local branch nor a remote-tracking ref exists after the touchpoint fetch
- **THEN** the answer is "nowhere" and no ref is written

### Requirement: Round commit subject is rendered from the record
The subject of a round commit (`gnomish: round <stage>#<round>`) SHALL be rendered from the
recorded round — its `stage` and its `round` as recorded, the attempt key's non-negative number —
by the one service-message owner; no writer SHALL spell the stage or the round into the subject
from a second source.
**Implements**: FR14 of define-executor-contract

#### Scenario: Subject and record agree by construction
- **WHEN** a round is persisted
- **THEN** the commit subject's stage and round equal the recorded round's `stage` and `round`

### Requirement: Host rounds mint a round token
A host-mode round SHALL open with a round token minted from the task branch's tip at that
moment through the same parse container-mode rounds use; the run's `CurrentRound` SHALL hold it
and the round's record SHALL take it from there. No later round of the task repeats it: every
round lands at least its record commit and every reset rides a lifecycle commit of its own.
**Implements**: FR21 of define-executor-contract

#### Scenario: Two host rounds carry distinct tokens
- **WHEN** a host-mode task runs two rounds of one stage
- **THEN** each recorded round carries the tip it opened on and the two tokens differ

### Requirement: Attempt records carry identity and participant usage
Each recorded attempt in `state.json` SHALL carry its identity — `taskId`, `stage`,
`roundToken` — and one `usage` list of participant entries (`role`, `executor`, `vote` for
`verdict`, `provenance`, optional `wallMillis` and `byTool`, `byModel` keyed by resolved model
id with `input`, `output`, `cacheCreation`, `cacheRead` and optional `costUsd`). `totals` SHALL
be the usage snapshot (`byRole` → model → the four counts, `cost {priced, unpricedTokens,
complete}`, `rounds`, `through`).
**Implements**: FR14, FR15, FR16, FR17 of define-executor-contract; FR4 of tighten-spec-contract
**Notes**: The participant list and the snapshot are pre-release amendments under version 1, like the gate position and the stop; these are the `attempts[]` and `totals` inner forms the field list of "State directory with one writer per file" refers to.

#### Scenario: An attempt record carries its identity
- **WHEN** a round is recorded in `state.json`
- **THEN** its attempt carries the task's `taskId`, the round's `stage` and the `roundToken` the round opened on

#### Scenario: No per-kind usage field is written
- **WHEN** a round with an executor participant and judge votes is recorded
- **THEN** the attempt carries one `usage` list holding every participant, and no `executorUsage` or `judgeUsage` field

#### Scenario: State files and status share one usage vocabulary
- **WHEN** a usage entry is written to `state.json` and rendered in the status report
- **THEN** both spell it through the one shared usage wire vocabulary, and the git adapter uses no status-report DTO

### Requirement: Pending commits of an open round
A pending commit SHALL carry exactly `state.json`, SHALL have the round's last registered commit
as its only parent, SHALL carry the subject `gnomish: pending <stage>#<round> <token>`, and SHALL
land with its register in one ref transaction on both media. A pickup SHALL recognise a
registered pending commit through its first parents down to the snapshot of the same stage, round
and token.
**Implements**: FR2, FR10, FR20 of migrate-verify-to-executor-contract; FR10, FR11 of extract-agent-round-runner
**Notes**: The entries a pending commit's `state.json` carries are stated in verification/pending-poll.
**Notes**: The snapshot a chain ends on names its kind: a round's snapshot for a check's pending commits, a pending-round snapshot for a pending round ("Pending-round snapshot").

#### Scenario: A pending commit sits on the round's last registered commit
- **WHEN** the first check of a round to answer `pending` does so
- **THEN** the pending commit's only parent is the round's registered snapshot and the pending commit changes no path besides `state.json`

#### Scenario: A second pending check stacks on the first pending commit
- **WHEN** another check of the same round answers `pending` after a pending commit of the round was registered
- **THEN** its pending commit's only parent is the round's last pending commit, it changes no path besides `state.json`, and its state carries both entries

#### Scenario: A pending commit is built from the registered commit alone
- **WHEN** a pending check's run has staged or committed a change in the round's working copy before the pending commit is written
- **THEN** the pending commit's tree is the registered commit's tree with only `state.json` replaced, its parent is the registered commit, and on the host its ref transaction refuses a branch the run moved

#### Scenario: The factory's own pending commit is no envelope edit at the round close
- **WHEN** a host round with a pending commit closes and the worktree's `state.json` is the one a registered commit of the round carries
- **THEN** no boundary violation is reported for it and the round commit carries the factory's own `state.json`

#### Scenario: A key rotation stacks a pending commit
- **WHEN** a `poll` of a recorded key returns `pending` with another key
- **THEN** the next pending commit's only parent is the previous pending commit and its register moves in the same transaction

#### Scenario: Interrupted verification resumes through a pending commit
- **WHEN** a factory dies after a check's pending commit was registered above a round's snapshot and before the round's closing commit
- **THEN** a resuming instance re-runs verification against the snapshot below it, runs no stage executor, and the attempt counter is unchanged

#### Scenario: A harvested pending commit that changes another path is refused
- **WHEN** in sandboxed mode the harvested pending commit changes any path besides `state.json` or sits on another parent
- **THEN** the task aborts as a boundary violation and the register does not move

### Requirement: No salvage over an interrupted verification
When the registered commit is a snapshot or a pending commit, neither a resume nor a revocation
stop SHALL salvage the working copy's leftovers, on either medium, with or without
`--discard-work`: the host SHALL discard them, a resume before it re-verifies, and the container
SHALL keep them out of every commit.
**Implements**: FR19 of migrate-verify-to-executor-contract
**Notes**: Leftovers above a registered snapshot are what the killed verification wrote; the gnome's work is in the snapshot.

#### Scenario: Host residue above a snapshot is discarded
- **WHEN** a host task is resumed in the same clone, its register names a snapshot, and the killed verification left uncommitted files in the worktree
- **THEN** the files are discarded, no salvage commit lands, and verification runs on the snapshot's tree

#### Scenario: A resumed host verification runs no agent
- **WHEN** a git-mode host task is picked up and its register names a snapshot or pending commit
- **THEN** the resuming instance re-runs the round's verification, runs no stage executor, and the attempt counter is unchanged

#### Scenario: A revocation during a verification lands no salvage commit
- **WHEN** a claim is revoked while a round's verification runs above its registered snapshot or pending commit
- **THEN** no salvage commit lands, the register still names that commit, and the next pickup re-verifies the round without running its stage executor

### Requirement: An unverifiable round close is not an interrupted verification
A sandboxed round whose stage executor did not answer `completed` SHALL close under the subject
`gnomish: unverified-snapshot <stage>#<round> <token>`, and no pickup SHALL resume a registered
commit carrying it as an interrupted verification; it SHALL be resumed as a round killed during
its stage executor, with no attempt burned.
**Implements**: FR19, NFR-R1 of migrate-verify-to-executor-contract
**Notes**: The round close names its outcome because the container snapshot precedes the mapping of the executor's result (design D22).

#### Scenario: A failed program round is not resumed as completed
- **WHEN** a factory dies after the round close of a sandboxed round whose program answered `failed`, before the round's state commit or escalation lands
- **THEN** the registered commit carries the unverified-snapshot subject, the resuming instance re-runs the round's stage executor without burning an attempt, and no verification of the failed round runs

### Requirement: A decision records the question it answers
The decision commit that consumes an `escalated` outcome whose report is a decision request
SHALL record that report's question and options on the decision it appends, in the same commit
as the reply; a decision that consumes any other outcome SHALL record none. A `task.json` whose
decisions carry no question SHALL read as before.
**Implements**: FR9, NFR-R2 of extract-agent-round-runner

#### Scenario: The reply and its question land in one commit
- **WHEN** a task parked on a decision request is answered, on the host or in container mode
- **THEN** the decision the decision commit appends to `task.json` carries the reply, the question and the options of the consumed report

#### Scenario: A reply to another escalation records no question
- **WHEN** a task parked as `escalated(AttemptsExhausted)` is returned with a reply
- **THEN** the appended decision carries the reply and no question

#### Scenario: Decisions written before the question read as before
- **WHEN** a `task.json` whose decisions carry only body, stage, author and time is read
- **THEN** each decision reads with no question and is written back unchanged

### Requirement: Pending-round snapshot
The snapshot that registers a `transform` round's working copy when its `start` answers `pending`
SHALL carry the subject `gnomish: pending-snapshot <stage>#<round> <token>`, on both media. A
pickup SHALL read a registered pending commit above it as a pending round, never as an
interrupted verification, and SHALL read it with no pending commit above it as a round to
re-drive.
**Implements**: FR10, FR11, NFR-R3 of extract-agent-round-runner
**Notes**: What the pickup then does is stated in pipeline/stage-engine, "Any instance resumes a pending transform round".

#### Scenario: Only the start of a round registers a pending-round snapshot
- **WHEN** a round's `start` answers `pending` and two polls answer `pending` after it
- **THEN** the branch carries one pending-round snapshot of the round, below its pending round commit

#### Scenario: A pending commit above a pending-round snapshot is a pending round
- **WHEN** the register names a pending commit whose first parents reach a pending-round snapshot of the same stage, round and token
- **THEN** the pickup reads a pending round with that token and runs no verify check

#### Scenario: A pending-round snapshot alone is a round to re-drive
- **WHEN** the register names a pending-round snapshot with no pending commit above it
- **THEN** the pickup re-verifies nothing and the round is re-driven with a new `start`

### Requirement: The closing snapshot of a pending round
The snapshot that closes a round after its terminal `poll` SHALL have the round's last registered
commit as its only parent and SHALL carry the round's token, on both media. The gnome range it is
judged over SHALL start at that parent, and the factory's own `state.json` of a registered commit
of the round SHALL count as no edit.
**Implements**: FR10, NFR-R4 of extract-agent-round-runner

#### Scenario: The closing snapshot sits on the last pending round commit
- **WHEN** a pending round's terminal poll returns `completed`
- **THEN** the round's snapshot has the last pending round commit as its only parent and its subject names the token of the round's pending-round snapshot

#### Scenario: The factory's own commits of a pending round are no gnome commits
- **WHEN** a pending round closes after its executor committed in the working copy during a poll
- **THEN** the range judged holds the executor's commits and neither the pending-round snapshot nor a pending round commit, and no boundary violation is reported for the worktree's `state.json`

### Requirement: Sandboxed round protocol: a snapshot in the box, a state commit in the factory clone
In sandboxed mode a round SHALL close in two steps: a snapshot commit of the whole working tree, made inside the environment with hooks disabled at argv level and harvested, which verification judges as the attempt commit; then, after verification, a state commit of `state.json` and the trace, built from objects in the factory clone, whose only parent SHALL be the round's last registered commit and which SHALL land with its register in one ref transaction.
**Implements**: FR21, FR22 of add-sandbox-core; FR20 of migrate-verify-to-executor-contract; FR8 of harden-verification-integrity
**Notes**: The round box is stopped once its snapshot is harvested (`sandbox/execution-environment`, "Box states and transitions"), so nothing after the snapshot is written through it (design D19).

#### Scenario: Verification judges the attempt commit
- **WHEN** a sandboxed round closes and verification runs
- **THEN** builtin, fresh-box, and external checks all observe exactly the harvested snapshot commit, and uncommitted box residue influences none of them

#### Scenario: Interrupted verification resumes without burning an attempt
- **WHEN** a factory dies after the snapshot commit but before the state commit
- **THEN** a resuming instance finds the snapshot unrecorded in `state.json`, re-runs verification against it, and the attempt counter is unchanged

#### Scenario: The snapshot subject is read at the register only
- **WHEN** a resuming instance looks for a pending verification
- **THEN** it reads the stage, round and token from the subject of the registered commit, and a snapshot-shaped subject on a commit above the register is not a snapshot

#### Scenario: Every check reads the attempt commit its own way
- **WHEN** verification of a sandboxed round runs
- **THEN** builtin checks read the snapshot commit as bare git objects in the factory clone, fresh-box checks and judge votes materialize from it, and external checks poll CI runs of exactly that pushed commit

#### Scenario: task.json never crosses the environment channel
- **WHEN** a sandboxed task's `task.json` changes
- **THEN** it is committed factory-side as a bare-object commit (see "Task lifecycle port"), never written into the environment, and no read-back runs for it

#### Scenario: The state commit sits on the round's last pending commit
- **WHEN** a sandboxed round whose check went `pending` closes
- **THEN** the state commit's only parent is the round's last pending commit and its state carries no pending entry

#### Scenario: The round's record is built outside the box
- **WHEN** a sandboxed round's verification ends and its state commit is written
- **THEN** the commit's tree is the round's last registered commit's with `state.json` and the round trace replaced, and nothing is written into the round box or fetched from it for that commit

#### Scenario: A process left in the box cannot alter the round's record
- **WHEN** a process the round left behind changed files or made commits in the round box's working copy after the snapshot was harvested
- **THEN** the state commit carries exactly the bytes the factory wrote on the registered commit, and nothing of that change reaches the branch

#### Scenario: A check's pending commit is built outside the box
- **WHEN** a check of a sandboxed round answers `pending`
- **THEN** its pending commit is built from objects in the factory clone on the round's last registered commit, with no write into any box

#### Scenario: A pending round's own commit is made in its running box
- **WHEN** the stage executor of a sandboxed round answers `pending`
- **THEN** the round's pending commit is made in the round's box, which keeps running, so the round's closing snapshot descends from it

### Requirement: A container salvage lands as a commit the factory writes
In container mode the salvage commit on the task branch SHALL be written by the factory on the branch tip, merged from the content harvested from the box, whether or not the branch moved since the box's last commit. No commit made in a box by a salvage SHALL enter the branch. A box whose changes the merge cannot join with the branch SHALL be kept, and nothing of it admitted.
**Implements**: FR17, NFR-R6 of harden-verification-integrity
**Notes**: The merge is three-way, from the commit the box and the branch share; the commit made in the box is named by a trailer of the salvage commit and never becomes branch history (design D21).
**Notes**: The tip is the registered commit whenever the round is closed; what a tip above it owes is the requirement "A salvage closes the range above the register".

#### Scenario: A box behind the branch is salvaged onto it
- **WHEN** a kept box holds leftovers and the branch carries factory commits made since the box's last commit
- **THEN** the salvage commit's only parent is the branch tip, which the register names, its tree holds the leftovers and the tip's factory-owned files, and the resume continues

#### Scenario: Mid-round work the branch took stays under the salvage
- **WHEN** a mid-round admission moved the branch above the register, the instance died, and the kept box holds leftovers beyond that work
- **THEN** the salvage commit's only parent is that branch tip, the admitted commits stay in the branch's history, and the branch and the register both name the salvage commit

#### Scenario: A superseded box is kept and nothing of it is admitted
- **WHEN** a kept box changed a path the branch also changed since the commit they share
- **THEN** the branch and its register do not move, one warning names the task, the box and the paths, the box is kept until its retention age, and the resume continues from the branch

#### Scenario: A salvage killed before it landed is finished by the next resume
- **WHEN** a resume is killed after the leftovers were committed in the helper and before the salvage commit landed
- **THEN** the next resume lands the same content, and a further resume changes nothing

### Requirement: A salvage closes the range above the register
A container salvage SHALL read the branch tip and the register together and SHALL land only when the tip is the registered commit or descends from it. It SHALL judge the whole range above the register as a gnome range before its commit moves the register over it, and SHALL land through the one owner of the pair's writes.
**Implements**: FR18 of harden-verification-integrity
**Notes**: A tip above the register is the open round's range the mid-round admission took ("Factory register ref"); the salvage commit is the closing commit over it (design D22). The judgement every such commit owes is the requirement "A range above the register is judged by whoever closes it".

#### Scenario: The range above the register is judged before the register moves over it
- **WHEN** the branch tip stands above the register and a commit of that range breaks the gnome range rule
- **THEN** the salvage lands nothing and neither the branch nor the register moves; at a resume the task is parked once with the violation as its diagnosis and no abort is recorded, and inside a round the engine aborts it as for any boundary violation

#### Scenario: A violation at a revocation stop writes no park
- **WHEN** a container run lost its claim and the salvage of its revocation stop meets a range or box content that breaks the gnome range rule
- **THEN** nothing lands, the box is kept, the stop posts its one note naming the violation and releases the claim, and the task is neither parked nor counted as aborted by this instance

#### Scenario: A branch that left its register takes no salvage
- **WHEN** the registered commit is not an ancestor of the branch tip, or the clone holds no register for the task
- **THEN** the salvage lands nothing, neither ref moves, and the failure names the pair it read

### Requirement: The register moves forward under its own expected value
Every write of a task's register in a clone SHALL be one ref transaction naming the expected value of the branch and of the register, both from one reading of the pair, and SHALL set the register only to a descendant of the commit it named. The one exception SHALL be the discard of a diverged local line under a tenure, which sets the register to origin's observed one and names both values in its event.
**Implements**: FR19 of harden-verification-integrity
**Notes**: One class owns every ref transaction over a task branch; the branch moves without its register only at a mid-round admission and at the creation of an absent head (design D23).

#### Scenario: A register write that lost its reading lands nothing
- **WHEN** the register moved between a writer's reading of the pair and its ref transaction
- **THEN** neither the branch nor the register moves, and the writer reads the pair again

#### Scenario: A fetched register below the clone's is not written
- **WHEN** a reconcile observes origin's register as a strict ancestor of the clone's
- **THEN** the clone's register stays, and one warning names both values

#### Scenario: The branch moves alone in two named places
- **WHEN** the production sources are scanned for the callers of a move of a task branch that leaves its register out
- **THEN** the mid-round admission and the creation of an absent head are the only ones found, and one file builds every ref transaction over a task branch

### Requirement: Origin's pair is acted on only as observed
A decision that writes a task's branch or register from origin's state SHALL use only what that touchpoint's own fetch landed. When origin did not answer the fetch, the factory SHALL move neither ref, adopt no branch and park no task for it, and SHALL say that origin was not observed. The fetch SHALL land origin's branch whether or not it fast-forwards. When origin answered that it carries no register, the clone's fetched copy of one SHALL be removed in the same step.
**Implements**: FR20 of harden-verification-integrity; FR15 of fix-torn-pair-read
**Notes**: A remote-tracking ref is a copy with no date: a plain `git fetch` moves the tracking branch and never the fetched register (design D24).

#### Scenario: A tracking ref another fetch moved decides nothing
- **WHEN** a plain `git fetch` moved the tracking branch ahead of the local one and the reconcile's own fetch fails
- **THEN** neither the branch nor the register moves, one line says origin was not observed, and the run continues on the clone's pair

#### Scenario: A rewritten origin branch is observed
- **WHEN** origin's task branch no longer descends from the tip the clone's remote-tracking ref holds, and a touchpoint fetches it
- **THEN** the fetch lands origin's tip and answers it as observed, with a local branch and with none, and no pickup of that clone answers "not observed" for it

#### Scenario: A failed fetch parks no task
- **WHEN** a take finds a task branch only as a remote-tracking ref and its touchpoint fetch does not deliver because origin does not answer
- **THEN** no head is created, the task is not quarantined as `Unregistered`, and the claim returns to the pool

#### Scenario: A register origin no longer carries leaves no copy behind
- **WHEN** origin answers that it carries no register for the task and the clone holds a fetched copy of one
- **THEN** the fetched copy is removed and the clone's own register is unchanged

#### Scenario: A clone register survives an origin that lost its own
- **WHEN** the local branch is behind origin's, origin carries no register, and the clone's register is on origin's line
- **THEN** the branch moves to origin's tip, the clone's register stays, and the next push restores origin's register

### Requirement: An operator's edits land as a commit the factory writes
`gnomish admit <task>` SHALL close a foreign range — commits pushed onto a parked task's branch — with one commit the factory writes on the tip, with the register, after judging the range as a gnome range in both modes, and SHALL push the pair. It SHALL refuse a task with no foreign range and a range that fails the judgement, moving neither ref, and SHALL leave `task.json` and `state.json` as registered.
**Implements**: FR22 of harden-verification-integrity
**Notes**: The shape and the park of a pickup that meets it are the task-branch contract's ("A range above a parked register is a foreign range"); the command is the operator's way through it (design D27, D28).

#### Scenario: An admitted range passes the next resume
- **WHEN** an operator pushes commits that edit files of a parked task onto its branch, runs `gnomish admit` for it, and the task is resumed
- **THEN** the branch tip before the resume is a commit the factory wrote whose only parent is the tip it found and whose trailer names the registered commit the range stood on and the tip it ended at, the branch and the register both name it at origin, and the resume proceeds

#### Scenario: A task with no foreign range takes no admission
- **WHEN** `gnomish admit` is run for a task that is not parked, or for a parked task whose tip is its registered commit
- **THEN** neither ref moves and the command says which of the two it found

#### Scenario: A range that fails the judgement is refused
- **WHEN** the range holds a merge commit, a commit with a `gnomish: ` subject, or a change under `.gnomish-task/` outside `decisions/`
- **THEN** nothing lands, neither ref moves, and the command names the commit and says to remove it from origin's branch

#### Scenario: An admission run twice lands once
- **WHEN** `gnomish admit` is run again for a range it already closed, or is killed after its ref transaction and run again
- **THEN** no second commit is written, and the pair is pushed if origin lacks it

### Requirement: A range above the register is judged by whoever closes it
Every commit that moves a task's register over a non-empty range above it SHALL be preceded, in the same step, by one inspection of that whole range as a gnome range: a lifecycle commit and a salvage as much as a closing admission. A range that fails SHALL be a boundary violation with neither ref moved; a range the clone took from origin SHALL be reported as not admitted by this clone. Host mode is exempt by name.
**Implements**: FR18 of harden-verification-integrity
**Notes**: The judgement is a value only the range inspection produces, and every move of the register takes it (design D26); host mode's exemption is NG3 and NG10 of the proposal.
**Notes**: The one commit that closes a range that failed is the task's `Aborted` outcome, built from the registered envelope (design D18 of tighten-spec-contract).

#### Scenario: A foreign commit at origin is refused by the resume's first closing commit
- **WHEN** a merge commit is pushed to origin's task branch above the register of a task whose round a kill left open, and another instance resumes the task in container mode
- **THEN** the resume's lifecycle commit lands nothing, neither the branch nor the register moves, the boundary violation names the commit and says the range was not admitted by this clone, and the task is parked for a human once, with no abort recorded

#### Scenario: The abort of a refused range takes nothing from it
- **WHEN** a range above the register fails the inspection and the task is aborted for it
- **THEN** the `Aborted` outcome commit stands on the tip, its envelope is the registered one, and the branch and the register both name it

#### Scenario: A clean admitted range passes the resume
- **WHEN** the tip stands above the register by a range a mid-round admission took, and a resume writes its lifecycle commit
- **THEN** the commit lands on the tip, and the branch and the register both name it

#### Scenario: A closing commit on the register inspects nothing
- **WHEN** a closing commit is written while the tip is the registered commit
- **THEN** no range inspection runs

### Requirement: Decision records carry author and scope additively
The decision record wire shape SHALL gain `scope` (stage or task; absent
or unknown reads as task) and `supersedes` (optional: the number of an
earlier record, its position in the task's decision list counted from one) additively under contract v1; existing documents parse
unchanged. An arbiter decision's `author` SHALL be the registry name of the consult's
executor, beside `tracker` and `operator` for human decisions.
**Implements**: FR9 of add-decision-arbiter

#### Scenario: Old documents parse unchanged
- **WHEN** a task.json written before this change is read
- **THEN** its decisions read with scope task and no supersedes

#### Scenario: An unknown scope reads as task
- **WHEN** a decision record carrying a scope token this reader does not know is read
- **THEN** the decision reads with scope task

#### Scenario: A stage scope without a stage reads as task
- **WHEN** a decision record whose scope is stage and which names no stage is read
- **THEN** the decision reads with scope task

#### Scenario: Arbiter decision attributed
- **WHEN** an arbiter verdict is appended
- **THEN** the record's author is the consult executor's registry name, never `tracker`,
  `operator` or the word `arbiter`

### Requirement: Decision append has one owner
Every decision — tracker resume, escalation resume, arbiter verdict — SHALL be built by the
one decision builder, which stamps author and scope, and appended through the one repository
port, preserving the commit-before-acknowledge ordering; both persistence media SHALL receive
identical record content for the same append.
**Implements**: FR10 of add-decision-arbiter

#### Scenario: Both media write identical records
- **WHEN** the same decision is appended in host mode and in container
  mode
- **THEN** the serialized records are field-for-field identical

### Requirement: A recorded escalation keeps the consult it reports
The task record's last escalation SHALL keep, for a decision request, the arbiter's consults
and the spent decision cap the escalation report carries, as optional members; a document
without them SHALL read as a request with no consult and no spent cap.
**Implements**: NFR-O1, UX2 of add-decision-arbiter

#### Scenario: A parked decision request keeps its consult
- **WHEN** a task parks after its arbiter answered that it could not decide and the task record is read back
- **THEN** the last escalation carries the consult with its author, its outcome and its analysis

#### Scenario: A recorded escalation without a consult reads as before
- **WHEN** a task record written before this change holds a decision request as its last escalation
- **THEN** it reads as a decision request with no consult and no spent cap

#### Scenario: A spent cap names its decisions by number
- **WHEN** a task parks with its decision cap spent and the task record is read back
- **THEN** the last escalation's spent cap carries the same decision records the task's decision list holds under those numbers, the superseding links included

#### Scenario: A cap number without a record is left out
- **WHEN** a task record's spent cap names a decision number the document's decision list does not hold
- **THEN** the record reads, and the spent cap carries the decisions its other numbers name

### Requirement: A verifiable round close carries the round's decision request
A sandboxed round whose stage executor completed with a decision request SHALL close under the
verifiable snapshot subject only with that request at the round's answer path in the snapshot's
tree, whichever executor ran the round and however it stated the request. The
interrupted-verification resume SHALL raise from that file the question the live round raised.
**Implements**: FR17, NFR-R3 of add-subscription-limit-gate
**Notes**: An agent round's request is at that path already; a `program` or built-in round states it in its result or in a scratch file, so the factory writes it there before the close (design D13). The resume is the one of `lifecycle/task-branch-contract`, "An interrupted verification is InProgress with one recovery owner".

#### Scenario: A request stated in a result reaches the snapshot
- **WHEN** a sandboxed round's program completes with a decision request stated in its result
- **THEN** the registered snapshot carries the verifiable subject and its tree holds the request at the round's answer path

#### Scenario: A program round's question survives a kill before its record
- **WHEN** a factory dies after the round close of a sandboxed round whose program completed with a decision request, before the round's record lands
- **THEN** the resuming instance runs no stage executor and raises the question and options the live round raised

#### Scenario: A consult hold keeps the question it was asked
- **WHEN** the consult on a sandboxed program round's question ends on a `quota` hold and the task is picked up after the hold
- **THEN** the program is not run again for that question, the consult is asked the same question, and the decision count before it is unchanged

#### Scenario: A round with no question leaves no answer file
- **WHEN** a sandboxed round's program completes with no answer
- **THEN** the registered snapshot's tree holds no file at the round's answer path

#### Scenario: A held stage round closes unverifiable and records nothing
- **WHEN** a sandboxed stage round's executor result is a `quota` hold on two consecutive pickups
- **THEN** each pickup leaves the register on that round's unverified snapshot, and the state file at the register is unchanged: no attempt, no stop

### Requirement: A recorded read position is ignored
No document the factory writes SHALL carry a denial read position. A `state.json` or a `task.json` that carries one, written before this requirement, SHALL parse under contract v1 with the position ignored.
**Implements**: FR10, NFR-R2 of fix-egress-denial-channel
**Notes**: The field was `egressCursor`; a reader that meets it treats it as any unknown field.

#### Scenario: A state file carrying a read position stays readable
- **WHEN** a `state.json` with an `egressCursor` field is read
- **THEN** it parses under contract v1 and the position, attempts and usage a reader reconstructs equal those of the same file without the field

#### Scenario: A task file carrying a read position stays readable
- **WHEN** a `task.json` with an `egressCursor` field is read on resume
- **THEN** it parses under contract v1 and no behavior depends on the field

#### Scenario: No written document carries a read position
- **WHEN** a round commit, a lifecycle commit, a decision append or a pending commit rewrites `state.json` or `task.json`, in host mode or in container mode
- **THEN** the written document has no `egressCursor` field, whatever the tip's document carried

#### Scenario: An identity of the earlier shape stays readable
- **WHEN** a document records a denial whose identity pairs a container id with a daemon timestamp
- **THEN** it parses under contract v1 and the denial keeps that identity

### Requirement: Check denials in the state file
Each check result in `state.json` SHALL carry a denials list of the shape attempt denials have, additive under contract v1, and a pending poll entry SHALL carry the denials of the requests of its check that answered `pending`. The lists SHALL influence no derived field.
**Implements**: FR15 of fix-egress-denial-channel

#### Scenario: A check's denials persist with its result
- **WHEN** an attempt whose check was refused a destination is committed to the task branch
- **THEN** that check's entry in `state.json` carries the denial, and the attempt's own denials list does not

#### Scenario: A state file without check denials stays readable
- **WHEN** a state file whose check results and pending polls carry no denials field is read
- **THEN** it parses under contract v1 with those lists read as empty

#### Scenario: A pending poll keeps its requests' denials
- **WHEN** a check's request answers `pending` after a denial and the pending record is committed
- **THEN** the pending poll entry carries the denial, and the check's result carries it once the check is answered

### Requirement: Consult denials in the state file
A recorded consult in `state.json` SHALL carry a denials list of the shape attempt denials have, additive under contract v1. The list SHALL influence no derived field.
**Implements**: FR20 of fix-egress-denial-channel

#### Scenario: A consult's denials persist with its record
- **WHEN** an asking round whose consult was refused a destination is committed to the task branch
- **THEN** the consult's entry on that round's stop carries the denial, and the attempt's own denials list does not

#### Scenario: A state file without consult denials stays readable
- **WHEN** a state file whose recorded consult carries no denials field is read
- **THEN** it parses under contract v1 with that list read as empty

### Requirement: Interrupted-round denials in task.json
`task.json` SHALL carry the denials of rounds no record reports as a list of its own, each entry once by its identity. Every later rewrite of the document, in host and in container mode, SHALL keep the list. The list SHALL influence no derived field.
**Implements**: FR16, NFR-R4 of fix-egress-denial-channel

#### Scenario: An entry is held once
- **WHEN** a denial whose identity the list already holds is offered to it
- **THEN** the list is unchanged

#### Scenario: A later rewrite keeps the list
- **WHEN** a lifecycle commit of either mode rewrites a `task.json` that holds the list
- **THEN** the rewritten document holds the same list

#### Scenario: A task file without the list stays readable
- **WHEN** a `task.json` with no such field is read
- **THEN** it parses under contract v1 with the list read as empty

#### Scenario: The list changes no reconstructed field
- **WHEN** two `task.json` documents differ only in the list
- **THEN** the task state a reader reconstructs from them is equal

### Requirement: The denials commit
The interrupted-round denials SHALL be appended by a denials commit: a lifecycle commit of the factory's own that rewrites `task.json` and no other path, stands on the branch tip and lands with its register in one ref transaction, the register moving over a range above it only when that range passed its judgement. It SHALL record no outcome and move no position, and SHALL never be written on a registered commit that is an interrupted verification or holds no envelope.
**Implements**: FR16, FR17, NFR-R4 of fix-egress-denial-channel

#### Scenario: The denials commit appends the list
- **WHEN** a settlement read a kept guard holding a denial the registered commit does not report
- **THEN** the denials commit writes that denial into the list, with its identity, and changes no other path

#### Scenario: An entry is appended once
- **WHEN** a settlement reads a denial whose identity the list already holds
- **THEN** no commit is written

#### Scenario: The denials commit changes no shape
- **WHEN** a denials commit lands on a registered commit
- **THEN** the branch classifier answers for it the shape it answered for the commit below, and the next pickup acts as it would have on that commit

#### Scenario: A denials commit on a tip above its register
- **WHEN** the branch tip is above the register by a mid-round harvest and a kept guard holds a denial no record reports
- **THEN** the denials commit stands on the tip, keeps the harvested content, and the register names it

#### Scenario: No denials commit lands on a snapshot
- **WHEN** the registered commit is an interrupted verification and a kept guard holds a denial no record reports
- **THEN** the registered commit is unchanged and the verification is still recognised

### Requirement: A lifecycle commit is named by one event
Every commit the task repository writes for a lifecycle write SHALL be named by one lifecycle
event of a closed set, which includes the cleanup of a delivered task, the confirmation of a
terminal tracker write, and the denials a kept guard held. The commit's subject, the word that reports it and the label of its push
SHALL be derived from that event, on the host medium and the container medium alike.
**Implements**: FR1 of fix-untruthful-operator-reports
**Notes**: The subjects are unchanged: `gnomish: cleanup`, `gnomish: task write-confirmed` and `gnomish: task interrupted-denials` keep their text; what changes is that an event of their own names them. The denials commit exists on the container medium only.

#### Scenario: The cleanup has its own event
- **WHEN** the cleanup commit of a delivered task is written on either medium
- **THEN** its subject is `gnomish: cleanup` and the event that names it is the cleanup's, not the completion's

#### Scenario: The confirmation has its own event
- **WHEN** a park's tracker write is confirmed on either medium
- **THEN** the confirming commit's subject is `gnomish: task write-confirmed` and the event that names it is the confirmation's, not a resume's

#### Scenario: The denials commit has its own event
- **WHEN** a kept guard's denials are appended on the container medium
- **THEN** the commit's subject is `gnomish: task interrupted-denials` and the event that names it is the denials write's, not a resume's

#### Scenario: A push names the write it carries
- **WHEN** the cleanup commit or the confirming commit is pushed and the push fails
- **THEN** the warning names the write by its event's word

#### Scenario: No lifecycle event is left without a subject
- **WHEN** every lifecycle event is rendered to a commit subject
- **THEN** each has one subject and no two events share one

### Requirement: The state file records the stage visit
`state.json` SHALL carry the current stage visit as `visit` with a `number` and an `openedBy`
word, one of `started`, `advanced`, `approved`, `decided`, `resumed`. The number SHALL count the
task's visits from 1 and SHALL rise by one in each commit that opens a visit: the start commit, a
passing round commit of an `auto` stage that is not the last, the decision commit, the approval
commit and the resumed commit that consumes an escalation. No other commit SHALL change it.
**Implements**: FR1 of model-task-run-aggregate
**Notes**: The commits are the ones "Outcome protocol in task.json" names as beginning a visit, with the start and the advancement.

#### Scenario: The start commit opens visit one
- **WHEN** a task is started
- **THEN** `state.json` carries `visit` with number 1 and `openedBy` `started`

#### Scenario: An advancing pass opens the next visit in its own commit
- **WHEN** a round of an `auto` stage that is not the last passes during visit 3
- **THEN** that round's commit records the next stage as the position and `visit` with number 4 and `openedBy` `advanced`

#### Scenario: A decision opens a visit on the same stage
- **WHEN** a decision is appended for a task parked at a stage during visit 2
- **THEN** the decision commit records the same stage as the position and `visit` with number 3 and `openedBy` `decided`

#### Scenario: A return with no reply opens a visit
- **WHEN** a task parked by an escalation is returned with no reply and resumes
- **THEN** the resumed commit records `visit` with the next number and `openedBy` `resumed`

#### Scenario: A retried abort opens no visit
- **WHEN** a task whose recorded outcome is aborted is returned and resumes
- **THEN** the resumed commit records the same `visit` number and `openedBy` as the commit before it

#### Scenario: An approval opens a visit
- **WHEN** a gate is approved and a stage follows it
- **THEN** the approval commit records `visit` with the next number and `openedBy` `approved`

#### Scenario: A failed round opens no visit
- **WHEN** a round fails verification with attempts left
- **THEN** the round commit records the same `visit` number and `openedBy` as the commit before it

#### Scenario: Every opening word survives the wire
- **WHEN** a state carrying each `openedBy` word in turn is written and read back
- **THEN** the read state carries the same word, and an unknown word is a located read error

#### Scenario: A version 2 state file with no visit is unreadable
- **WHEN** a `state.json` that carries `"version": 2` and no `visit` field is read
- **THEN** the read fails with an error that names the file and the missing field, and the branch classifies as `Corrupt`

### Requirement: A round record names its visit
Each entry of `attempts[]` in `state.json` SHALL carry `visit`, the number of the stage visit the
round ran in. A passing round that advances the task SHALL be recorded under the visit it ran in,
in the commit that opens the next one.
**Implements**: FR2 of model-task-run-aggregate

#### Scenario: A passing round keeps the number of the visit it ran in
- **WHEN** a round passes during visit 3 and the task advances
- **THEN** the round's entry carries `visit` 3 while the state's `visit` number is 4

#### Scenario: A run that starts on such a state begins the new visit empty
- **WHEN** a run starts from a state whose `visit` number is 4 and whose every round entry carries `visit` 3
- **THEN** the stage runs its first round as round zero with no prior feedback

### Requirement: A lifecycle write asks the task run what its event changes
A lifecycle write SHALL read the task run at the registered commit, SHALL ask the run what the
event changes, and SHALL land that answer in one commit over the commit it read. The events are a
return with a reply, a return with none, an arbiter's decision, an approval and an outcome. The
port SHALL take the event and no state a caller computed, and the adapter SHALL hold no rule of
what an event changes.
**Implements**: FR14, G7 of model-task-run-aggregate
**Notes**: The creation of a task is no event of an existing run and keeps its own port method; the receipt of a tracker write and the cleanup are steps of the delivery sequence and keep theirs.

#### Scenario: Both media land the same documents for one event
- **WHEN** each lifecycle event is applied to the same recorded run through the worktree medium and through the object medium
- **THEN** the two commits carry the same `task.json` and the same `state.json`, under the same commit subject

#### Scenario: A refused event writes nothing
- **WHEN** an event the run refuses is applied: a return of a tip that records no outcome, an approval away from its gate, a reply on an outcome that is no escalation
- **THEN** no commit lands, neither ref moves, and the refusal names what the tip records

#### Scenario: An event is decided on the commit it replaces
- **WHEN** a caller read a run, another writer moved the branch, and the caller applies an event
- **THEN** the event is decided on the commit the write reads, and a write whose commit was replaced before its ref transaction lands nothing

#### Scenario: The last escalation is carried by the run on both media
- **WHEN** an outcome that is no escalation is recorded for a run that carries an earlier escalation report
- **THEN** the commit keeps that report as the last escalation, on both media, and an escalated outcome replaces it

#### Scenario: An outcome the run already records lands no commit
- **WHEN** an outcome event is applied to a run that records the same outcome with the same mark
- **THEN** no commit lands and the run is answered unchanged

### Requirement: The pair is read as one snapshot
A reading of a task's branch and its factory register SHALL return two values that the clone's ref store held at one moment. Every decision and every write that needs both values SHALL take them from one such reading. The reading SHALL answer that a ref is absent only when git said so, and SHALL answer that the read is unavailable when git could not answer.
**Implements**: FR1, FR2, NFR-P1, NFR-R1, NFR-R3 of fix-torn-pair-read
**Notes**: Git answers two separate ref lookups from two states of the store; one pass over the store sees one state (design D1).

#### Scenario: A closing commit landing during a reading splits no pair
- **WHEN** a ref transaction moves the branch and the register while another process reads the pair
- **THEN** the reading holds the two values from before the transaction or the two values from after it

#### Scenario: A sound task is not quarantined by a concurrent closing commit
- **WHEN** an operator's admission lands its commit while a pickup of the same task classifies the branch
- **THEN** the pickup parks the foreign range it read or resumes over the admission, and the task is not quarantined as `Unknown`

#### Scenario: A failed read of the pair is not an absent register
- **WHEN** git cannot answer the reading, as in a directory that is no repository
- **THEN** the reading is reported as unavailable and no branch is classified `Unregistered` or `Bare` from it

#### Scenario: A register that names a missing object is unavailable to every reader
- **WHEN** the clone's register names an object the clone does not hold
- **THEN** a reading of the register alone and a reading of the pair both report the read as unavailable, and neither reports the register as absent

#### Scenario: A ref store that cannot be read is not an absent register
- **WHEN** the clone's ref store is damaged so that a listing of the pair prints no register and reports no error
- **THEN** neither a reading of the register alone nor a reading of the pair reports the register as absent: each reports the read as unavailable or answers the commit the register names

#### Scenario: A register that exists and was not printed is not absent
- **WHEN** a reading of the pair prints the branch and no register, and git reports that the register exists
- **THEN** the pair is read once more, and a second reading without the register is reported as unavailable

#### Scenario: A ref whose name only ends like the task's is not read
- **WHEN** the clone holds another ref whose name ends with the task branch's full name
- **THEN** the reading takes the task branch's own value and ignores the other ref

### Requirement: A ref is absent only when git reports it missing
A read of one ref of the clone SHALL answer one of three things: the ref is present, the ref is absent, or the read is unavailable. It SHALL answer "absent" only after git reported the ref as missing. Every other failure SHALL be unavailability, and no caller SHALL derive absence from it.

**Implements**: FR2, FR12, FR14, FR15 of fix-torn-pair-read
**Notes**: Git documents the three answers for `git show-ref --exists` alone (design D11).

#### Scenario: A missing ref is absent
- **WHEN** the clone's ref store is sound and holds no ref of the name asked for
- **THEN** the read answers that the ref is absent

#### Scenario: A ref store that cannot be opened hides no ref
- **WHEN** the clone's ref store cannot be opened and the factory asks whether a task branch exists
- **THEN** the read is reported as unavailable, and the task is not taken for one without a branch

#### Scenario: A ref that exists and does not resolve is not absent
- **WHEN** a ref exists and names an object the clone does not hold
- **THEN** the read is reported as unavailable

#### Scenario: A tag of the same name does not stand in for a missing ref
- **WHEN** the clone holds no ref of the name asked for and holds a tag whose name ends with that full name
- **THEN** the read answers that the ref is absent, and the tag's commit is not taken

#### Scenario: A tag named HEAD does not stand in for a missing checkout
- **WHEN** the branch a worktree has checked out no longer exists and the clone holds a ref named `refs/tags/HEAD`
- **THEN** a reading of the worktree's `HEAD` answers that no commit is checked out, and never the tag's commit

#### Scenario: A tag does not stand in for the pinned branch of a task's law
- **WHEN** a task is resumed by hand, its pin names a base branch the clone does not hold, and the clone holds a tag whose name is that branch's full ref name
- **THEN** the resume is refused because the base resolves to no commit, and no law is read from the tag

#### Scenario: The word HEAD is no base on origin
- **WHEN** a task names `HEAD` as its base, with any kind, and origin holds a branch or a tag of that name
- **THEN** the base is refused before any git command runs, the tracking ref of the default branch does not move, and no tag `refs/tags/HEAD` appears in the clone

#### Scenario: A tag of the branch's name does not stand in for the branch of a box
- **WHEN** a box is prepared for a task whose branch is missing from the clone, and a tag of the branch's name exists
- **THEN** the clone step of the box fails with words that name the missing branch, and no box is handed out

#### Scenario: An unreadable ref of the clone is not an outage of origin
- **WHEN** a claimed take locates its task's branch or refreshes its base, the clone cannot read a ref of its own, and origin answers
- **THEN** the take ends as a crashed run that counts towards the fuse, no outage of origin is signalled, and other tasks are still taken

#### Scenario: A damaged ref of the clone that fails the fetch is not an outage of origin
- **WHEN** a claimed take fetches its task's branch, a ref of the clone names an object the clone does not hold, the fetch fails on every attempt, and origin answers
- **THEN** the take ends as a crashed run that counts towards the fuse and carries git's words, no outage of origin is signalled, and the claim is not released outside the abort accounting

#### Scenario: An inspection shows the earlier copy of a branch the fetch did not deliver
- **WHEN** `gnomish status` reads a task whose fetch fails while origin answers, and the clone holds an earlier tracking copy of the branch
- **THEN** it shows that copy and says that the copy was not refreshed and why

#### Scenario: A ref created during the read is read
- **WHEN** a ref is created between the failed read of its id and the question whether it exists
- **THEN** the read answers the id the ref holds

### Requirement: Origin's pair is the fetch's own report
What a touchpoint fetch answers about origin's branch and register SHALL be what that fetch itself reported: the value it wrote for each of the two refs, or the value it found unchanged. A fetch that did not exit zero SHALL answer that origin was not observed, whatever it printed.
**Implements**: FR3 of fix-torn-pair-read
**Notes**: Reading the two tracking refs back after the fetch can mix the results of two fetches (design D2).

#### Scenario: Another fetch between the transfer and its use changes no observation
- **WHEN** a second fetch of the same task moves the tracking refs after a touchpoint fetch finished and before its answer is used
- **THEN** the first fetch's answer still names the pair that the first fetch landed

#### Scenario: An unchanged pair is still reported
- **WHEN** a touchpoint fetch finds origin's branch and register equal to what the clone already holds
- **THEN** its answer names both values, and they are the values origin holds

#### Scenario: A fetch that printed its lines and then failed observed nothing
- **WHEN** a touchpoint fetch reports the values it meant to write and then exits non-zero because one ref could not be written
- **THEN** the answer is that origin was not observed, and neither ref moved

### Requirement: A branch located at origin is judged by the pair its fetch observed
When a touchpoint located a task branch only at origin and its fetch observed origin's pair, every classification and every decision over that location SHALL use the observed tip and register, and SHALL read no tracking ref of the clone for it again. When origin carried no register, the clone's own register SHALL stand in its place.
**Implements**: FR9 of fix-torn-pair-read
**Notes**: A plain `git fetch` moves the tracking branch and never the register, so a later read of the clone's refs need not be a pair of origin (design D8).

#### Scenario: A third party's fetch after the locate changes no shape
- **WHEN** a plain `git fetch` moves the task's tracking branch after a touchpoint's fetch observed a parked pair and before the branch is classified
- **THEN** the shape is the one of the observed pair, and the task is not classified as a foreign range

#### Scenario: The adopted head and the shape come from one observation
- **WHEN** a pickup classifies a branch located only at origin and then adopts it from the same location, and the create is not refused
- **THEN** the head is created at the tip the shape was read at

#### Scenario: A status read of an observed branch shows the observed pair
- **WHEN** `gnomish status` reads a task whose branch a touchpoint located only at origin and observed
- **THEN** the report is read at the observed register

#### Scenario: An origin that lost its register is read at the clone's register
- **WHEN** the observation carried no register and the clone holds one
- **THEN** the location is read at the clone's register, and it is not classified as a branch with no register

#### Scenario: A usage read of an observed branch walks from the observed register
- **WHEN** `gnomish usage` reads a task whose branch a touchpoint located only at origin and observed with its register
- **THEN** the walk starts at the observed register

### Requirement: A push sends one reading of the pair
Every push of a task SHALL send the commit ids of one reading of the pair, one id for the branch and one for the register, in one atomic push that forces neither ref. A clone that holds no register for the task SHALL push nothing for it and SHALL report the push as failed.
**Implements**: FR4, NFR-S1 of fix-torn-pair-read
**Notes**: A push that names two refs lets git resolve them one after the other (design D3).

#### Scenario: A closing commit landing during a push splits no pushed pair
- **WHEN** a ref transaction moves the branch and the register after a push read the pair and before git sent it
- **THEN** origin receives the pair that was read, the branch and the register of one moment

#### Scenario: A register that would move backwards rejects the whole push
- **WHEN** the read pair's register is not a descendant of origin's register
- **THEN** origin moves neither the branch nor the register

#### Scenario: A clone without a register pushes nothing
- **WHEN** a push runs for a task whose register the clone does not hold
- **THEN** nothing is sent to origin and the push is reported as failed

### Requirement: A hand push the factory advises carries the pair
A command the factory gives an operator to push a task by hand, or to check whether origin holds it, SHALL name the task branch and its register together, each in full, and the push SHALL be one atomic push.
**Implements**: FR10 of fix-torn-pair-read
**Notes**: A park's commit moves both refs, so a push of the branch alone leaves origin's register behind it (design D9).

#### Scenario: A park that origin lacks names an atomic push of both refs
- **WHEN** a park's delivery fence exhausted its attempts and the park report says that origin is behind
- **THEN** the command in the report is one atomic push that names the task branch and the register in full

#### Scenario: A park whose delivery is unverified names both refs to check
- **WHEN** a park's delivery push did not run to its own exit and the park report says the delivery could not be verified
- **THEN** the report names the task branch and the register to check at origin, and the same atomic push for both

#### Scenario: A refused admission names an atomic push of both refs
- **WHEN** `gnomish admit` refuses a range and tells the operator how to remove it from origin's branch
- **THEN** the command it prints is one atomic push that sets the task branch and the register to the registered commit, forcing the branch alone under a lease

### Requirement: An adoption holds the register it observed
The adoption of a task branch from origin SHALL create the local head in one ref transaction that also verifies that the clone's register is still the one the adoption stood on: the observed register when origin carried one, otherwise the clone's own, which may be absent. When the transaction is refused and no local head exists, the adoption SHALL locate the branch again and adopt what the new observation carries, a bounded number of times.
**Implements**: FR5, NFR-R2, NFR-O1 of fix-torn-pair-read
**Notes**: The adoption still moves no register; it only refuses to create a head beside a register it did not see (design D4).

#### Scenario: A register that moved before the create lands no head
- **WHEN** the clone's register changes between the observation and the create
- **THEN** no local head is created by that transaction

#### Scenario: The adoption follows the newer observation
- **WHEN** a create was refused because the register moved and the branch is located again
- **THEN** the local head is created at the newly observed tip beside the newly observed register

#### Scenario: An origin without a register is adopted only beside no register
- **WHEN** the observation carried no register and the clone holds none
- **THEN** the local head is created and the clone still holds no register

#### Scenario: A clone register survives an adoption from an origin that lost its own
- **WHEN** the observation carried no register and the clone holds one
- **THEN** the local head is created and the clone's register is unchanged

### Requirement: An admission reports the commit it wrote
`gnomish admit` SHALL name, in the line it prints, the commit its own ref transaction created, and SHALL not read the branch again to learn it.
**Implements**: FR6 of fix-torn-pair-read
**Notes**: The line is the operator's record of what the command did (UX1).

#### Scenario: A commit written above the admission does not change its line
- **WHEN** another instance writes a commit onto the branch right after the admission's ref transaction
- **THEN** the admission's line names the admission commit, not the later one

### Requirement: A write through the task worktree stands on one reading
A factory write through a task worktree SHALL read the pair before it reads anything at the register, SHALL read the register's files at the commit that reading named, and SHALL land its commit under that same reading. When the pair moved since the reading, the write SHALL land nothing and SHALL fail with the step named.
**Implements**: FR8 of fix-torn-pair-read
**Notes**: A version read after the work was done checks nothing; the container writes already read first (design D7).

#### Scenario: A commit landing during a host lifecycle write fails that write
- **WHEN** another writer lands a commit on the task branch after a host lifecycle write read the pair and before it lands its own commit
- **THEN** the lifecycle write lands nothing and fails, and the other writer's commit is the branch tip

#### Scenario: A host lifecycle write reads both documents at one registered commit
- **WHEN** the register moves between the host lifecycle write's read of `task.json` and its read of `state.json`
- **THEN** both documents are the ones of the registered commit the write read first

#### Scenario: A resume in a box reads both documents at one registered commit
- **WHEN** a closing commit lands between the read of `task.json` and the read of `state.json` of a resume in a box
- **THEN** both documents are those of the commit the register named at the first read, and no decision is made on documents of two commits

#### Scenario: A commit landing during a host round commit fails that round commit
- **WHEN** another writer lands a commit on the task branch after a host round commit read the pair and before it lands
- **THEN** the round commit lands nothing and the persist fails

#### Scenario: A commit landing during a host snapshot fails that snapshot
- **WHEN** another writer lands a commit on the task branch after a host round snapshot read the pair and before it lands
- **THEN** the snapshot lands nothing and the persist fails

#### Scenario: A commit landing during a host salvage fails that salvage
- **WHEN** another writer lands a commit on the task branch after a host salvage read the pair and before it lands
- **THEN** the salvage lands nothing and fails

### Requirement: The pair's refs are resolved only by listed owners
The production files that name a task's local branch head or its register in order to read or move them SHALL be listed in one architecture check, each with its reason. A production file outside the list that names either SHALL fail the build.
**Implements**: FR7 of fix-torn-pair-read
**Notes**: A separate lookup looks harmless on its own, so the list is what makes a new one visible (design D6).

#### Scenario: A new resolver of the task head fails the build
- **WHEN** a production file that is not listed names a task's local branch head or its register
- **THEN** the architecture check fails and names the file

### Requirement: The state file records transitions and their counts
`state.json` SHALL carry `transitions`: the count per rule and the task count since the last
human act, the lifetime total, and per rule the fingerprints carried at level `error` by its
recent firings. A visit opened `signalled` SHALL carry the rule's stage and signal, the source and
the findings. All of it SHALL be omitted by a writer that has none, and a file without it SHALL
read as zero counts.
**Implements**: FR6, FR7, FR13, NFR-R3 of add-signal-transitions

#### Scenario: A transition's record round-trips
- **WHEN** a state after a signalled transition with two findings is written and read back
- **THEN** the read state carries the same counts, the same lifetime total, and a visit naming the same rule, source and findings

#### Scenario: A state file with no transitions reads as zero counts
- **WHEN** a state written before this capability existed is read
- **THEN** every count is zero and the lifetime total is zero

#### Scenario: A run with no rule writes no transitions field
- **WHEN** a task runs on a pipeline that declares no transition rule
- **THEN** no commit's `state.json` carries `transitions`

#### Scenario: Every signal source word survives the wire
- **WHEN** a visit record carrying each source in turn is written and read back
- **THEN** it reads back as itself, and an unknown source word is a located read error

### Requirement: The visit records the decision that gave its signal
A visit whose reason names the source `arbiter` or `human` SHALL carry `decision`, the number of
the decision that gave the signal, counted from one in the task's decision list. Any other visit
SHALL carry none, and the field SHALL then be omitted. A state that breaks either SHALL be a
located read error.
**Implements**: FR12, NFR-R3 of add-signal-transitions

#### Scenario: The decision number round-trips
- **WHEN** a state whose visit a human's signal opened by the task's third decision is written and read back
- **THEN** the read visit carries the decision number 3

#### Scenario: A returned visit keeps the decision number
- **WHEN** a visit opened `resumed` or `decided` follows a visit that carries a decision number
- **THEN** the commit that opens it writes the same number beside the kept reason

#### Scenario: A reason of an arbiter with no decision number is a read error
- **WHEN** a state whose visit names the source `arbiter` and carries no `decision` is read
- **THEN** the read fails with an error that names the file and the field

### Requirement: The state file records a gate's pending signal
A passing round of a `manual` stage that carries a signal SHALL be recorded with `pendingSignal`
in `state.json`: the signal, its source and its findings. The approval commit and the decision
commit of a reply at the gate SHALL remove it. No other commit SHALL write or remove it. The
source SHALL be `stage`, and a file that holds another SHALL be a located read error.
**Implements**: FR11 of add-signal-transitions

#### Scenario: The pending signal rides the passing round's commit
- **WHEN** a `manual` stage passes with a signal
- **THEN** that round's commit records the gate position and the pending signal together

#### Scenario: Approval consumes the pending signal
- **WHEN** the gate is approved
- **THEN** the approval commit's `state.json` carries no `pendingSignal`

#### Scenario: A pending signal of a decision's source is a read error
- **WHEN** a state whose `pendingSignal` names the source `arbiter` or `human` is read
- **THEN** the read fails with an error that names the file and the field

### Requirement: The record names the law's options and a decision's signal
A recorded decision request SHALL carry `lawOptions` beside `options`, each entry the text and
the signal it gives: in the round's stop of `state.json`, and in the last escalation and the
decision's entry of `task.json`. A recorded decision and a recorded consult SHALL carry `signal` when the
choice gave one. A writer with none SHALL omit them, and a file without them SHALL read as a
request the law added nothing to.
**Implements**: FR9, FR10, NFR-R3 of add-signal-transitions

#### Scenario: The law's options round-trip
- **WHEN** a state whose last round stopped on a request with two options of the gnome and one of the law is written and read back
- **THEN** the read request carries the same three options, the law's one with its signal

#### Scenario: A request with no law option keeps its bytes
- **WHEN** a decision request at a stage with no rule for the arbiter is recorded
- **THEN** neither `state.json` nor `task.json` carries `lawOptions` or a decision's `signal`

### Requirement: The commit of a refused signal records the refusal
When a limit or the no-progress exit refuses the transition of a signal, the commit that records
the signal SHALL record `refusedTransition` in `state.json`: the stage, the signal, the source
and the findings the signal carried. That commit is the round's for a signal of a stage and the
decision's for a signal of a decision. Each later recorded round and every commit that opens a
visit SHALL remove it. No other commit SHALL write it.
**Implements**: FR7, FR9, NFR-R2 of add-signal-transitions

#### Scenario: The refusal rides the decision's commit
- **WHEN** the arbiter chooses a law option whose rule limit is spent
- **THEN** the decision's commit records the decision and `refusedTransition` together, and the position is unchanged

#### Scenario: A pickup after the decision's commit parks without a second consult
- **WHEN** the process is killed after the decision's commit and before the park, and the task is picked up under the same law
- **THEN** the task parks with the transition-stopped report, the arbiter is not consulted, and no second decision is recorded

#### Scenario: A limit raised before the pickup lets the stage run
- **WHEN** the law's limit is raised between the decision's commit and the pickup
- **THEN** the stage runs one more round with the recorded decision, and no transition is taken

#### Scenario: A human's reply removes the refusal
- **WHEN** a human replies to the transition-stopped park
- **THEN** the commit that opens the next visit carries no `refusedTransition`

#### Scenario: The refusal of a round's signal rides the round's commit
- **WHEN** a passing round's signal is refused by the no-progress exit
- **THEN** the round's commit records the round and `refusedTransition` with the signal's findings, and the position, the visit and the counts are unchanged

#### Scenario: A pickup after the round's commit parks with the same findings
- **WHEN** the process is killed after that round's commit and before the park, and the task is picked up under the same law
- **THEN** the task parks with the transition-stopped report whose reason is no progress, naming the same findings, and no round runs

#### Scenario: A refusal with findings round-trips
- **WHEN** a state whose `refusedTransition` carries two findings is written and read back
- **THEN** the read state carries the same rule, source and findings, each with its level and fingerprint
