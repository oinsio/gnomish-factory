# Proposal: harden-verification-integrity

## Why

The law commit protects `.gnomish/` — manifests, instructions, judge criteria — and threat
#22 of `docs/sandbox-threat-registry.md` is recorded as closed by it. The code check of
2026-09-27 showed the closure is partial: a `shell` check (legacy manifest token `command`) is
law, but it runs `sh -c` over
the gnome's tree, so everything it invokes — `gradlew`, build scripts, tests, coverage
thresholds, mutation config, snapshots — is gnome-editable, and `gradlew → exit 0` passes.
Running the check in a fresh box does not help: the fresh box is built from the attempt
commit the gnome wrote. Repo-local agent policy (`.claude/settings.json` and its equivalents
in Cursor, OpenCode, Amp, Gemini, Codex) can widen the gnome's own permissions from attempt 1
onward. And every finding is blocking, so a pipeline cannot report without failing. This
change seals verification against the tree it verifies, in three mechanisms and one attribute.

Task 1.1 of this change (2026-11-28) showed the same hole one level down, in the box itself. A
sealed directory under the gnome-owned scratch root is replaced by a rename of its parent's
entry. A process the gnome leaves running outlives its exec and acts while the checks run: it
rewrote a check's result file and read the check's environment (measured in the base image).
The box is reused for a whole segment of stages and found again by a name derived from the
task, so a volume that survived an interrupted run is entered again without the commits made
since. And the sweep that removes abandoned boxes judges ownership from a listing another loop
published up to an interval earlier, so it stopped the box of a task its own daemon was running
— twice on the reference project. Sealing files does not help while the verified and the
verifier share a box, a user and a process table; the change therefore also gives every
attempt its own box and the checks a box of their own (`docs/adr/0021-one-box-per-attempt.md`).

## What Changes

- **ADDED**: **sealed verification assets**: the frozen law tree is materialized read-only into
  the box at a factory-owned path outside the task user's space (`GNOMISH_LAW_DIR`) for every
  round and check; a verdict
  check's scripts, thresholds and hidden tests referenced from there come from the law commit,
  never from the working copy.
- **ADDED**: a **`protected:` section** in the law (globs: tests, build scripts, thresholds,
  snapshots, spec files) and a built-in verdict executor **`diff-scope`** that fails an attempt
  touching a protected path unless the stage declares it may, caps the diff size and refuses
  deletions of protected files; the list of protected files an attempt changed is handed to
  every `verdict` request as delimited data.
- **ADDED**: **repo-local policy isolation** for agent executors: the runner points the
  executor's declared config-directory variable at a factory-owned directory and passes its
  declared repo-policy-disabling flags on every round; an agent executor whose describe declares
  neither runs no round, and the build refuses a shipped dialect that declares neither.
- **ADDED**: a `severity: blocking | advisory` attribute on checks; advisory findings reach the
  tracker and the attempt record, burn no attempt and never fail the stage.
- **MODIFIED**: the finish report and the checkpoint report list the rounds of every stage, read
  from the task branch's history; until now a finish report listed no round at all.
- **ADDED**: **one box per attempt**: the gnome's round runs in a box created for that attempt
  from the branch tip, the attempt's command checks in a second box created from the attempt
  commit; a box is never entered again, and each object takes a name minted at its creation.
- **REMOVED**: the manifest keys `requires-fresh` and `verify-in`, and segment reuse of a box:
  nothing selects a longer box life.
- **MODIFIED**: **sweep ownership**: every object of a box is stamped with its role, the creating
  instance and the claim epoch; the sweep derives ownership on every pass from this instance's
  live tenures (its tenure book), the stamp and one tracker listing taken after the object
  listing — no remembered listing, no latch, no list of box names; the claim-loss record is
  keyed by tenure.
- **MODIFIED**: **the task branch and its register are written as one pair**: one owner writes
  both under both expected values and moves the register only forward; origin's pair is acted
  on only as the touchpoint's own fetch observed it; every push carries both refs; and every
  commit that moves the register over a range holds the proof that the range was judged.
- **ADDED**: a **free-space precondition**: too little free space in the container runtime is a
  daemon condition, and a failure obtained under it is an infrastructure failure, not a verdict.
- **MODIFIED**: threat registry: #22 reworded to its real closure; new rows for gnome-writable
  verification assets and repo-local policy widening; host mode's shared-`.git` exposure (#6)
  recorded as an explicit host-mode limitation.

## Goals

- G1: a check's scripts and thresholds cannot be edited by the gnome whose work they grade.
- G2: an attempt that edits a protected path is caught by a deterministic check before any judge.
- G3: no repo-local file read by an agent CLI can widen the gnome's policy.
- G4: a pipeline can report observations without failing the stage.
- G5: an attempt and its verification share nothing but the attempt commit: no process, file or
  volume of one box reaches another.
- G6: the sweep never stops or removes an object of a task a live instance is running.
- G7: a full disk stops new work instead of failing checks.
- G8: in container mode the register never moves backwards and never over a range nobody
  inspected, whatever put the range on the branch.

## Non-Goals

- NG1: sealing the build tool itself (`gradlew` as a binary) — the law may ship its own wrapper
  under `GNOMISH_LAW_DIR` and protect the repo's; replacing the build system is out of scope.
  Pickup: the first pipeline that can neither ship its own wrapper under the law tree nor
  protect the repository's.
- NG2: hidden tests as a factory feature beyond "a path under the law tree" — a test runner
  that reads them is pipeline content.
- NG3: host-mode isolation of refs (shared `.git`) — recorded as a limitation, not fixed.
  Pickup: the change that gives host mode a per-task clone.
- NG4: baseline comparisons (`baseline: <law commit>` for perf or coverage deltas).
- NG5: judge reducers beyond majority and the `abstain` state.
- NG6: getting the dependency install back — a trusted setup snapshot or a dependency cache the
  gnome reads and cannot write. Until then every box installs cold, and an operator bakes
  dependencies into the image. Pickup: the change that adds the provisioning snapshot
  (`add-sandbox-hardening`, its setup-snapshot requirements) or the artifact depot.
- NG7: a checker user distinct from the code under test inside the verification box. A check
  that runs repository code (tests, build scripts) runs it as itself; `protected:` and
  `diff-scope` are what bound that code. Pickup: the first check whose verdict must be withheld
  from the code it executes.
- NG8: a per-box disk quota on storage drivers without project quotas (Docker Desktop). The
  precondition of FR14 bounds the whole runtime, not one box. Pickup: the first runtime binding
  whose driver enforces `--storage-opt size`.
- NG9: a brake on the sweep (a dry-run mode, a cap on disposals per pass). Pickup: the first
  ownership source added to the sweep beyond the three of FR12.
- NG10: host mode. It has no box, declares no isolation, and its checks keep running in the task
  worktree. Its closing commits go through the pair's one owner (FR19) and are exempt by name
  from the judgement of FR18: the gnome shares the ref store there. Pickup: as NG3.
- NG11: keeping the factory's records out of the task branch — a record chain on a ref of its
  own, one pointer instead of the branch and its register — so that no box ever stands behind
  the branch and no pair exists to diverge. FR17–FR21 repair the pair in place; they do not
  remove it. Deferred a second time on 2026-12-02, after the decision review of the task 4.2c
  blocker mapped seven defects to the pair. Pickup: a third decision review whose cause is the
  two pointers into one branch, or the change that gives host mode a per-task clone (NG3),
  whichever comes first; until then no new branch shape is added to the pair.
- NG12: reading the branch tip and the register in one git process. `FactoryRegisterRead.at`
  reads them in two, so a closing commit landing between the reads classifies a sound branch
  `Unknown` for that read. The salvage of FR18 reads again on a lost race and is not exposed.
  Pickup: the first task quarantined as `Unknown` whose pair reads consistent on the next read.
- NG13: an exemption that lets an agent executor with no repo-policy isolation run, and a
  load-time refusal of one. A law cannot name an agent executor (the only one is the built-in
  `claude`, and a law may not declare a built-in's name), every shipped dialect is factory code
  the build checks, and an exemption written in the law would be a repo-side declaration that
  weakens isolation, which `pipeline-config` forbids. Pickup: the change that lets an operator
  declare an agent executor the agent round runner runs (`externalize-claude-executor`, NG1 of
  `extract-agent-round-runner`), or the first shipped dialect whose CLI offers neither
  mechanism, whichever comes first; the exemption then belongs to factory installation config,
  and the refusal to the step that reads that executor's describe.

Deferrals taken up: NG7 of `add-sandbox-base-image` (the agent CLI's configuration carried into
later rounds of one box) and its NG8 (a reset of the box at the round boundary: tool
directories, leftover processes) are closed by FR8 — no box has a later round. Option B of the
2026-10-25 sweep review (tenure identity on the object), deferred until a box is recreated
rather than reattached, is FR11.

## Users & Scenarios

- U1 — Pipeline author: moves `verify/coverage-threshold.txt` and `verify/run-tests.sh` under
  `.gnomish/verify/`; the check runs `$GNOMISH_LAW_DIR/verify/run-tests.sh`; the gnome's edits
  to its copy change nothing.
- U2 — Pipeline author: declares `protected: [src/test/**, build.gradle, gradle/**]`; an attempt
  that relaxes a test fails `diff-scope` with the path list before the judge runs.
- U3 — Operator: sees advisory findings (lint warnings) on the task without a burned attempt.
- U4 — Security reviewer: reads threat #22 and sees exactly what the law closes and what the
  protected list and sealed assets close.
- U5 — Operator: a task escalates after a failed check; the round's box is stopped and kept, the
  operator copies the agent's transcript out of it a week later, answers, and the resumed
  attempt starts in a new box.
- U6 — Operator: runs `serve` for a day; no box of a task the daemon is running is stopped by
  the daemon's own sweep, and a box left by a crashed instance is stopped once its claim is
  removed.
- U8 — Operator: a task escalates because its plan is wrong; the operator fixes the plan,
  pushes the commit onto the task branch, runs `gnomish admit`, answers the escalation, and the
  resumed attempt starts from a branch whose register names the admission commit. An operator
  who forgets the command finds the task parked again with the command named, and nothing lost.
- U7 — Operator: the runtime's disk fills; `serve` reports the condition and takes no new task
  until space is back, and no attempt is charged for it.

## Requirements

### Functional

- FR1: For every round and every check the factory SHALL materialize the frozen law tree into
  the environment at a factory-owned, read-only path exposed as `GNOMISH_LAW_DIR`; content
  comes from the law commit through the law source, never from the working copy.
- FR2: The law MAY declare `protected:` globs; the loader SHALL validate them lexically.
- FR3: The built-in `diff-scope` verdict executor SHALL compare the attempt commit with the task
  base (the task record's `baseCommit`: the commit the task branch was created from), SHALL fail with one finding per protected path touched unless the stage declares
  `allows-protected`, SHALL fail on deletion of a protected file, and SHALL fail when the diff
  exceeds the declared size cap.
- FR4: Every `verdict` request SHALL carry, as delimited data, the list of protected paths the
  attempt changed, so a judge grades with that knowledge.
- FR5: For an agent executor the runner SHALL set the describe-declared config-directory variable
  to a factory-owned directory and pass the declared repo-policy-disabling flags on every round;
  a round of an agent executor declaring neither SHALL be refused before any process starts,
  as `failed` with class `infrastructure` naming the executor, and the build SHALL fail on a
  dialect the factory ships that declares neither. No exemption exists (NG13).
- FR6: A check MAY declare `severity: advisory`; its findings SHALL be recorded and published but
  SHALL NOT fail the stage nor burn an attempt; `blocking` is the default.
- FR7: `docs/sandbox-threat-registry.md` SHALL reword #22, add rows for gnome-writable
  verification assets and repo-local policy widening, and record the host-mode limitation on #6. It SHALL
  also record the remainders of rows 5 and 39 (state carried between rounds of one box) as closed
  by FR8, and name the two boundaries that stay open: repository code a check executes, and host
  mode.
- FR8: In container mode every attempt SHALL run its round in a box created for that attempt
  from the task branch's tip (a round restored from its pending record: from its last registered
  commit), and its `shell` and `command` checks in one further box created from the attempt
  commit; a `judge` or `program` request keeps a box of its own. Once a round's closing commit is
  harvested nothing SHALL be written into its box: the round's record is built in the factory
  clone.
- FR9: A box SHALL never be entered again: the factory obtains a box to run in only by creating
  one, names every object of it with a suffix minted at creation, and reads an existing box
  (salvage, guard log) only to dispose it afterwards, without starting it — its un-harvested
  work is salvaged through a helper container over its volume.
- FR10: The manifest keys `requires-fresh` and `verify-in` SHALL be removed; a manifest that
  declares either is a located load error naming the removal.
- FR11: Every object of a box SHALL carry, fixed at creation, its role, the creating instance,
  the claim epoch of the tenure and the round token or attempt commit it serves. The instance
  SHALL be one identity per process, the one its claims are issued under; a `tracked` object
  SHALL NOT be created without the epoch of its task's tenure; what the object serves is
  descriptive and decides nothing.
- FR12: The sweep SHALL derive ownership on every pass: an object stamped by this instance with
  the epoch of a tenure its tenure book holds for the object's task is owned; otherwise one
  tracker listing taken after the object listing and the stamp decide, the task's state first:
  an object whose task awaits a human, or is in a shape the claim reaper repairs, or that
  carries no stamp, is not judged by ownership — whichever instance stamped it.
- FR13: The record that a claim was lost SHALL be keyed by tenure (task and claim epoch), so a
  later tenure of the same task by the same instance does not read it.
- FR14: Free space of the container runtime below a configured threshold SHALL be a daemon
  condition: the daemon first disposes its own unowned leftovers, takes no new task while the
  condition holds, and charges no attempt. Met in mid-run it SHALL end the run as an unmet
  operator precondition with the registered round left to be re-verified; `take` and `run` SHALL
  report it as they report the other operator preconditions.
- FR15: A round or check failure obtained while the free-space condition holds SHALL NOT be
  recorded as a result of any class: the run SHALL end as the unmet operator precondition of
  FR14, with no attempt burned and the round left to be verified or run again.
- FR16: `docs/adr/0021-one-box-per-attempt.md` SHALL state the box states and transitions; the
  operator guide and the glossary follow it.
- FR17: The work salvaged from a box SHALL reach the task branch as a commit the factory writes
  on the branch tip, merged from the box's content, whether or not the branch moved since the
  box's last commit; no commit made in a box by a salvage enters the branch. The tip is the
  registered commit whenever the round is closed; above it stands the open round's admitted
  range, which the salvage commit closes and never drops. When the branch and the box changed
  the same path the box is superseded: nothing of it is admitted, the operator is warned, the
  box is kept until its retention age, and the resume continues.
- FR18: A salvage SHALL judge the whole range above the register before its commit moves the
  register over it, and SHALL land only on a tip that is the registered commit or descends from
  it, read together with the register; on any other pair nothing lands. In container mode every other
  commit that moves the register over a non-empty range — a lifecycle commit as much as a
  closing admission — SHALL judge that range in the same step, and a range the clone took from
  origin SHALL be reported as not admitted by this clone.
- FR19: Every write of a task's register in a clone SHALL be one ref transaction naming the
  expected value of the branch and of the register, both from one reading of the pair, and SHALL
  move the register only to a descendant of the commit it named; the discard of a diverged local
  line under a tenure is the one named exception. One class SHALL own every ref transaction over
  a task branch, and no commit request SHALL leave the register out.
- FR20: A decision that writes a task's branch or register from origin's state SHALL use only
  what that touchpoint's own fetch landed: a fetch that did not deliver moves neither ref,
  adopts no branch and parks no task, and says that origin was not observed; a register origin
  answered it does not carry leaves no fetched copy in the clone.
- FR21: Every push of a task SHALL carry the branch and the register in one atomic, unforced
  push; a mid-round push moves no register and delivers the one the clone holds.
- FR22: An operator SHALL be able to add their own edits to a parked task's branch by pushing
  them onto it and running a factory command that judges the pushed range and closes it with one
  commit the factory writes, with the register, under the rules of FR18 and FR19; the command
  SHALL refuse a task with no such range and a range that fails the judgement, and SHALL change
  no record of the task.
- FR23: A range above the register of a task that awaits a human — parked, or at a gate — SHALL
  be a named branch shape with one recovery owner: a pickup that meets it after its reconcile
  with origin SHALL park the task for a human on that first classification, with no lifecycle commit and no abort counted, naming the range and the admitting
  command. A range refused at a resume while a round was open SHALL park the same way.
  A container clone SHALL keep such a range only while origin holds it.
- FR24: The finish report and the checkpoint report SHALL list the task's rounds, stage by stage,
  as the task branch records them up to its registered commit, never from the state a run holds
  in memory, so a recovering pickup posts the same report; a history that cannot be read SHALL
  be named in the report, which is still posted; a listing over the tracker comment budget SHALL
  be shortened from its oldest round, and the report SHALL say so.

### Non-Functional Reliability

- NFR-R1: Materialization is idempotent per environment; a re-run finds the same content.
- NFR-R2: `diff-scope` reads the factory clone's objects, not the box; it needs no box at all.
- NFR-R3: The epoch that owns an object is issued before the object is created and ends at one
  place, the end of its tenure, however the run ends; the sweep reads the tenure book after it
  has listed the objects.
- NFR-R4: A failed disposal leaves objects that no later box can use and that the sweep judges
  by their stamp; a second disposal of the same box is a no-op.
- NFR-R5: A kept box is retained for the configured age from its stop, and for as long as its
  task awaits a human.
- NFR-R6: A salvage is convergent: a kill after any of its steps leaves a box the next resume
  salvages to the same result, and a second pass over a salvaged box changes nothing.

### Non-Functional Observability

- NFR-O1: `diff-scope` findings name the path, the glob that protected it and the change kind;
  advisory findings are tagged `advisory` in the ledger and the tracker.

### Non-Functional Security

- NFR-S1: `GNOMISH_LAW_DIR` is outside the working copy and read-only for the task user; a write
  attempt fails, and so does an attempt to rename or replace the directory: in a box no
  directory on its path is writable by the task user. In host mode it is a separate directory
  outside the worktree; host mode declares no isolation from the task user.
- NFR-S3: A factory process running as root in a box writes only under directories the task user
  cannot write.
- NFR-S2: No working-copy file is read as agent policy: the factory-owned agent config
  directory starts each round with factory-written content only (the CLI may add its own state
  files during the round; they die with it), and a round's agent credentials reach it only
  through the describe-declared credential variables, never from a login under the operator's
  home.

### Non-Functional Performance

- NFR-P1: The box overhead of an attempt — two creations and their disposal, dependency install
  excluded — stays under 30 seconds on the reference project's image.

### Non-Functional Cost

- NFR-C1: Materialization copies only the law tree's entries, each under the law source's
  per-file read cap; `diff-scope` adds no model call.

- NFR-C2: A sweep pass costs at most one tracker listing, and none when every listed tracked
  object carries the epoch of a live tenure of this instance.

## Operator Experience Criteria

- UX1: A `diff-scope` failure reads "protected path changed: <path> (by <glob>)" per path.
- UX2: An advisory check's result shows as a note on the task, visibly distinct from a failure.

- UX3: The free-space condition reads as one line naming the free and the required space and the
  command that shows what holds it.
- UX4: A sweep action on an object names the object, its role, the stamp it carried and the
  reason.
- UX5: A pickup stopped by a foreign range parks the task once and names the register, the
  tip and the `gnomish admit` invocation; `gnomish admit` says
  in one line what it landed, or what it refused and why.
- UX6: An operator who has never used `gnomish admit` finds it from the README's command table
  and from the operator guide's section on answering an escalation, with a worked example and
  the fix for each refusal.

## Success Metrics

- M1: A `gradlew → exit 0` attempt fails `diff-scope` when `gradlew` is protected (spec).
- M2: An attempt that edits `.claude/settings.json` runs with the same effective policy as one
  that does not (spec with the fake agent recording its argv and config dir).
- M3: The threat registry's #22 row names the three closing mechanisms.

- M4: A process left running by a round cannot change the result of the attempt's check (spec on
  a real daemon: the check box holds no process of the round box).
- M5: A task claimed between two sweep passes keeps its box through the next pass, at every
  phase of the two loops (spec on virtual time).
- M6: No production path enters an existing box to run in it (architecture spec).
- M7: A tracking branch moved by a plain `git fetch` plus a failed touchpoint fetch moves neither
  the branch nor the register; a merge commit pushed to origin's task branch is refused by the
  resume's first closing commit; after a lost closing push and a mid-round push origin's register
  names the closing commit (specs on a real bare origin).
- M8: A range admitted by `gnomish admit` passes the next resume; the same range left
  unadmitted parks the task on its first pickup with neither ref moved and no abort recorded; a
  merge commit pushed to origin parks it once instead of once per pickup (specs on a real bare
  origin).

## Open Questions

- Q1: Default `protected:` set when the law declares none (none, or a conservative default).

## Capabilities

### New Capabilities
- `verification/sealed-assets`: law-tree materialization, protected paths, `diff-scope`.

### Modified Capabilities
- `sandbox/execution-environment`: one box per attempt, no reuse, names minted at creation.
- `sandbox/sandbox-lifecycle`: ownership stamp, derived ownership, retention.
- `sandbox/sandbox-egress`, `tracker/tracker-take`, `observability/factory-logging`,
  `executor/wire-contract`: wording that named a reattached or same-box environment.
- `tracker/tracker-take`: the finish and checkpoint reports list the rounds the branch records.
- `git/git-task-persistence`: the sandboxed round protocol (the state commit is built in the
  factory clone), the salvage (through a helper over the volume, landed as a commit the factory
  writes on the branch tip), the denial cursor of a new box; the pair's writes ("Factory
  register ref", "Best-effort push" and "Push safety rules" restated for the push of both refs;
  three added requirements for the register's forward move, origin's observation and the
  judgement of a range; the operator's admission of a foreign range).
- `lifecycle/task-branch-contract`: a thirteenth shape, `ForeignRange`, for a range above a
  parked register, with its recovery owner; "Total branch-shape classification" and
  "Classification reads the factory register" restated for it.
- `verification/verdict-executors`, `pipeline/pipeline-config`: the removed keys; "Repo
  declarations can only tighten" is restated as "Repo declarations cannot weaken isolation".
- `lifecycle/claim-heartbeat`: the claim-loss record keyed by tenure.
- `serve/factory-serve`: the free-space condition.
- `verification/verification-hardening`: repo-local policy isolation; judge receives the
  protected-change list.
- `pipeline-config`: `protected:`, `allows-protected`, `severity`.
- `stage-engine`: advisory severity handling.
- `executor/wire-contract`: an optional protected-change list in a `verdict` request's role
  inputs.

## Impact

- `adapters/law` + a new sealed-tree operation on the `sandbox/core` environment port (host and
  container implementations) for materialization; `executor-contract` (`RoleInputs`, request
  schema); new `diff-scope` built-in
  over `gitobjects`; agent round runner (config dir and flags); `docs/sandbox-threat-registry.md`.
- The pair in `adapters/git` and `gittransfer`: `FactoryRegister`, `FactoryRegisterRead`,
  `ReplicaPairReconciler`, `TouchpointFetch`, `TaskBranchLocator`, `TaskBranchAdoption`,
  `TaskLifecycleCommitWriter`, `WorktreeClosingCommit`, `GnomeRangeInspection`, `GitPush`
  (`RefspecPush` deleted), and `CommitRequest` / `CommitBuilder` in `gitobjects`; both media go
  through the same owner.
- A new subcommand, `gnomish admit`, and its user documentation: the README command table, the
  operator guide (answering an escalation; resuming a task), the glossary and the CLI's usage
  text.
- The container persistence in `adapters/git` (`EnvironmentAttemptPersistence`, the pending
  commit, `EnvironmentSalvage`) and the container run support in `:bootstrap`: the state commit
  moves to the factory clone, the salvage to a helper container, and the salvage commit to the
  factory clone.
- Sequencing: after `extract-agent-round-runner` (describe fields, runner) and
  `migrate-verify-to-executor-contract` (verdict executors).
- This change is in implementation and syncs **before** three active changes that build on what
  it removes or changes; each is updated at its own next revision, with a `Layered on ... as
  modified by harden-verification-integrity (sequenced before this change)` preamble where it
  modifies the same requirement:
  - `add-sandbox-hardening` modifies "Repo declarations can only tighten" (`pipeline-config`),
    which this change removes and restates as "Repo declarations cannot weaken isolation", and
    "Mandatory fail-closed self-check" (`sandbox-egress`), which this change modifies; its
    scenarios naming `requires-fresh` and `verify-in: fresh-box` must be rewritten over this
    change's text.
  - `add-sandbox-gha-executor` builds a scenario and a decision on `requires-fresh` and
    `verify-in` (its `gha-environment` delta and design); both keys are gone.
  - `add-claim-return` changes the signatures of `ClaimLossFlag` that FR13 re-keys by tenure; it
    takes the epoch-keyed signatures as its base.
- Sequenced after `tighten-spec-contract`: its deltas carry the `**Implements**:` lines and the
  500-character requirement bodies that change introduces; it has no MODIFIED block to layer.
