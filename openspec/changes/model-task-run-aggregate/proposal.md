# Proposal: model-task-run-aggregate

## Why

The code that moves a task between stages decides the same things in several places and infers
facts it never recorded. The next position is chosen twice per pass. A new stage visit is inferred
from "the last round passed". The branch shape `Answered` is inferred from "no rounds and some
decision exists". Every component is correct in isolation and every spec is green, so nothing
shows the scatter. `add-signal-transitions` is next and will let a task enter a stage more than
once and jump between stages; built on the present code, each of its rules would be written in
seven places and the `Answered` inference would misfire on the first jump. The audit that found
this is recorded in `docs/adr/0024-stage-transitions-by-signal.md`, written by this change.

This change puts the area in order first, by `.claude/rules/domain-driven-design.md`. An operator
sees three things change, each named below: one corrected classification, one corrected sentence
in the park comment, and a new version of the task branch format.

The implementation found one more scatter (task 2.3, 2026-12-18). "Does this escalation ask a
human" was planned as one rule with three callers. The three callers answer two questions. Which
park reason the tracker gets is one. Whether a return with no reply may continue is the other.
Application code combined them with "is a reply present" and then chose the transition itself.
The rule of `domain-driven-design.md` calls that a finding: the caller holds the rule.

The review of that finding read the neighbouring code and found the same shape twice more. The
git adapter decides what each lifecycle event changes, because the port hands it a state the
caller computed from an earlier read; one of those rules is written in both task repositories.
And the classification of a branch works out where a readable task stands a second time, from
its own extract of the two state files and under its own names. This change puts the three in
order together, since each is the same rule kept outside the task run.

## What Changes

- **ADDED** a recorded **stage visit**: each visit of a stage has a number the engine mints and a
  recorded opening (started, advanced, approved, decided, resumed), written in the commit that
  opens the visit. Each round record names the visit it ran in.
- **MODIFIED** readers that inferred a visit from the shape of the state now read the record: the
  engine's start-of-stage normalisation, the branch-shape classifier's `Answered` arm, and the
  advisory-note re-post.
- **MODIFIED** the run state changes only through transitions named after domain events. The
  method that accepted an arbitrary position is removed.
- **MODIFIED** one owner each for: the next position, the start position and attempt exhaustion.
- **MODIFIED** what a returned task does is decided once, in `:domain`: a decision recorded, a
  continuation with no reply, a continuation with the state kept, or the question still open.
  Application code no longer chooses the transition. The park reason of an escalation keeps its
  one owner in the `take` path, and the two copies of its rule are removed.
- **MODIFIED** the task run is one value in `:domain`, and it decides what each lifecycle event
  changes. The task repository port takes the event; the git adapter lands the answer and holds
  no rule of its own.
- **MODIFIED** in the container medium the kept box of a parked task is settled after the commit
  that continues the task, by the preparation every resume already runs. A return that changes
  nothing, or that is refused, leaves the box in place. The requirement that put the disposal
  before the commit rested on a premise that no longer holds, and it is removed.
- **ADDED** `gnomish boxes`: it lists every box the factory left on a Docker host, of every
  project, and `gnomish boxes rm` removes whole boxes of the scope the operator names. Both have
  a machine-readable form. A project in
  which the factory never runs again no longer keeps its boxes for good.
- **MODIFIED** a disposal answers whether every object of the box is gone. A box is reported
  disposed only then, and what was left is named in one warning.
- **MODIFIED** a branch shape says whether a branch can be read as a task run. Where a readable
  run stands is its run state, answered by the run through the parse a resume uses.
- **One more observable correction.** A task whose run was aborted is shown as `Aborted`, and no
  longer as `Parked`.
- **MODIFIED** the park comment says whether a reply is required. A task parked on a spent attempt
  limit or a spent budget no longer tells the operator to reply.
- **MODIFIED** the task branch format is version 2. A branch written by release 0.1.0 is refused
  by its version and is not read by an older rule.
- **ADDED** the compatibility policy below 1.0.0, as `docs/adr/0025-breaking-changes-below-1-0.md`,
  and the release notes that say how to move a task from 0.1.0.
- **MODIFIED** the recorded outcome type moves from an application port into `:domain`.
- **ADDED** glossary entries: position, stage visit, visit opening, task run, checkpoint; the
  entries for round and attempt are corrected and list the legacy names the code still carries.
- **One observable correction.** A branch whose current visit was opened by a return without a
  reply, on a task that holds an older decision, is classified `Created` and no longer `Answered`.
  Both shapes resume the same way; the advisory note is no longer posted again in that state.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `git/git-task-persistence`: the state file records the stage visit and each round's visit; the
  two state files carry version 2; a lifecycle write asks the task run what its event changes.
- `lifecycle/task-branch-contract`: a resumable run state is judged from the recorded visit
  opening; a shape is a reason a branch is no readable run, `Delivered`, or a run with its state;
  `Aborted` is a run state of its own.
- `pipeline/stage-engine`: one chooser of the next position; one rule of attempt exhaustion; one
  rule of what a returned task does.
- `tracker/tracker-take`: the return path of a park says whether a reply is required.
- `pipeline/decision-arbiter`: the advisory note is re-posted only for a visit a decision opened.
- `sandbox/execution-environment`: "Kept box excludes factory-side branch commits" is removed, and
  a kept box is settled after the lifecycle write that continues its task.
- `sandbox/sandbox-lifecycle`: the box inventory and the operator's removal, with their JSON
  form; a disposal that answers what it left.
- `sandbox/sandbox-egress`: the denials of a kept guard are recorded before the box is removed
  and before the first round of the continuation, above the commit that records the resume.

## Goals

- G1: every fact a reader needs about a stage visit is recorded by the writer that opens the
  visit, and no production reader infers it.
- G2: each decision of this area has one owner in `:domain`, named in the single-owner table.
- G3: the run state has no method that accepts an arbitrary position.
- G4: the glossary defines every term the next change needs, with one meaning each.
- G5: no application class chooses between the decision transition and the resume transition.
- G6: no code reads a task branch by a rule kept only for branches of an earlier release.
- G7: the git adapter holds no rule of what a lifecycle event changes.
- G8: where a readable run stands is computed in one place, from the parse a resume uses.
- G10: every box the factory creates has an actor that can always remove it, and a removal never
  reports more than it did.
- G9: no step that cannot be undone runs before the write that decides whether it is wanted.

## Non-Goals

- NG1: transitions by signal, transition rules, counters and load checks. They are
  `add-signal-transitions`, sequenced after this change.
- NG2: the engine keeps passing the task context and the progress as two values inside one run,
  and `TaskRecord`, the adapter's model of `task.json`, keeps its flat fields beside the birth
  facts. The task run is one value at every lifecycle write and at every load (FR14). Pickup
  condition: the change that adds a field to `task.json` which a lifecycle event changes, or an
  engine step that must read the recorded outcome.
- NG7: landing a round and its outcome in one commit. Rejected, not deferred: design D18.
- NG3: renaming `AttemptRecord`, `AttemptKey` and the `attempts` field, which name rounds. The
  glossary lists them as legacy names. Pickup condition: the change that next changes the wire
  name `attempts` or adds a field to `AttemptKey`.
- NG4: the five parallel vocabularies of escalation kinds and the host and container twins of the
  resume path. Pickup condition for the vocabularies: NG11 of `fix-untruthful-operator-reports`
  stands, the change that adds a constant to one of the two word sets.
- NG5: giving the round trace path a visit or a round identity. NG6 of
  `make-checkpoint-gate-durable` deferred it "if a tip reader ever appears"; no reader of a trace
  at the tip exists after this change either. Pickup condition restated: the change that adds a
  reader of `attempts/<stage>/<round>/trace.jsonl` at the tip.
- NG8: one write path for the lifecycle commits of the two task repositories. NG1 of
  `fix-envelope-medium` deferred it with no condition. This change moves the rule of each event
  into the task run (FR14); the steps of each medium stay a declared pair. Pickup condition: the
  change that adds a third medium, or a durable step to a lifecycle write.
- NG9: a factory process reaping the boxes of another project. Rejected, not deferred: design D21.
- NG10: letting an in-place run consult an arbiter, or ask a judge, in a workspace that is not a
  git repository. The check that a read-only round left the working copy unchanged
  (`WorkingCopyCheck`, for the `verdict` and `decision` roles) reads `git status` and refuses a
  round outside a git working copy, so such a consult ends as "cannot consult". That contradicts
  the scenario "In-place mode needs no git" of `cli/manual-run` for a stage with an arbiter or a
  judge. The defect predates this change and the lifecycle port in memory (D23) neither causes
  nor cures it. Pickup condition: the change that next touches `WorkingCopyCheck`, or the
  requirements of the in-place mode in `cli/manual-run`.
- NG11: a bound on a command the factory runs inside a box. `InBoxExec.run` waits for its
  `docker exec` with no deadline (`ProcessSupervisor.await(process, null)`), so a Docker client
  that hangs holds the caller for good. A test run of this change stood for 17 hours in
  `ContainerAttemptBoxSpec` that way, on the path `RoundBox.forRound`, `ContainerSealedTree.seal`,
  `InBoxExec.run`, and passed three times of three once the hung client was ended. The defect
  predates this change, which adds no call on that path. Two more production callers pass no
  deadline, `GitExec` and `HostExecHandle`, and were not audited here. Pickup condition: the
  change that next touches `InBoxExec` or the deadline parameter of `ProcessSupervisor.await`.
- NG6: a round sequence number in the state file. NG5 of `make-checkpoint-gate-durable` rejected
  it and this change keeps that: the visit number counts visits, never rounds.

## Users & Scenarios

- U1: an implementer of `add-signal-transitions` adds a transition rule and finds one place that
  chooses the next position and one record that says how a visit began.
- U2: an operator upgrades with a task in flight. The task's branch is refused with a diagnosis
  that names the file and its version, and the release notes say what to do with it.
- U4: an operator reads the park comment of a task whose attempt limit is spent and learns that
  moving the task back is enough.
- U5: an operator tried the factory in a copy of a project and deleted the copy. One command
  shows the boxes that copy left on the host, and one removes them whole.
- U6: an operator schedules `gnomish boxes rm --all --older-than=30d --json` on a build host and
  reads from its report what was removed and what was left.
- U3: a reviewer reads the glossary and tells a round from an attempt and a visit from a pickup.

## Requirements

### Functional

- FR1: the engine SHALL mint a visit number for a task at each commit that opens a stage visit,
  and SHALL record with it which of five openings began the visit.
- FR2: each round record SHALL name the visit it ran in.
- FR3: the start-of-stage normalisation, the `Answered` classification and the advisory-note
  re-post SHALL read the recorded visit and its opening.
- FR4: `task.json` and `state.json` SHALL carry version 2. A file of another version SHALL be
  refused, and a version 2 `state.json` with no visit record SHALL be a read error.
- FR5: the next position after a pass SHALL be chosen once, and the run SHALL continue from the
  position the pass commit recorded.
- FR6: the run state SHALL change only through transitions named after the events of the state
  table in `design.md`.
- FR7: attempt exhaustion SHALL be judged by one rule, on entry and after a round.
- FR8: the start position of a task SHALL have one owner.
- FR9: the recorded outcome type SHALL live in `:domain`. One rule in `:domain` SHALL decide what
  a returned task does, and no code outside `:domain` SHALL call the decision transition or the
  resume transition.
- FR10: `docs/glossary.md` SHALL define position, stage visit, visit opening, task run,
  checkpoint, park reason, return and run state, and SHALL list the legacy names of round.
- FR11: the park reason of an escalation SHALL have one owner, and the routing of a returned park
  SHALL read it from that owner.
- FR12: the return path of an escalation park SHALL say that a reply is required when the
  escalation asks a question, and that a reply is optional otherwise.
- FR13: `docs/adr/0025-breaking-changes-below-1-0.md` SHALL record the compatibility policy, and
  `docs/releases/v0.2.0.md` SHALL say what changed in the task branch format and how to move a
  task from 0.1.0.
- FR14: a lifecycle write SHALL read the task run at the registered commit, SHALL ask the run
  what its event changes, and SHALL land that answer over the same commit. The port SHALL take
  no state a caller computed, but for the creation of a task. A caller SHALL learn what an event
  changed from the answer of the write, and no code outside the write SHALL ask the run. A run
  with no task branch SHALL keep its task run in memory, and an event of that run SHALL be
  applied there by the same rule, through the same port.
- FR15: a branch shape SHALL be one of the reasons a branch is no readable task run, `Delivered`,
  or a readable run with exactly one run state. The run state SHALL be answered by the task run.
- FR16: an aborted run SHALL have the run state `Aborted`.
- FR18: `gnomish boxes` SHALL list every Docker object that carries the factory's ownership label,
  of every project on the host, grouped into boxes, with the project identity, the task key, the
  mode, the role, the condition, the objects present and the age. It SHALL need no project
  directory and SHALL change nothing.
- FR19: `gnomish boxes rm` SHALL remove whole boxes of exactly one scope: a task, a project, or
  the whole host written out. `--older-than` SHALL narrow the scope by age and `--dry-run` SHALL
  show what the call would remove and remove nothing. It SHALL skip a box with a running
  container unless running boxes are included, and SHALL then stop the container before it
  removes the box.
- FR22: with `--json` the box inventory and the removal report SHALL each be one versioned JSON
  document on standard output, a JSON contract with a reference file.
- FR20: before the operator's removal removes a guard it SHALL read the guard and report what it held, by the
  rule the sweep follows.
- FR21: a disposal SHALL answer whether every object of the box is gone. A box SHALL be reported
  disposed only when it is, and the objects a disposal left SHALL be named once.
- FR17: in the container medium no step SHALL remove a kept box before a lifecycle write. The
  boxes an earlier tenure left SHALL be settled by one preparation, which every continuation of a
  write that changed the run starts with. A write that changed nothing, or that refused, SHALL
  leave the kept box as it was.

### Non-Functional: Reliability

- NFR-R1: the kill-point matrix SHALL pass unchanged but for the one step FR17 moves, and a kill
  between any two existing durable steps SHALL classify to the shape it classified to before.
- NFR-R3: a kill between a container lifecycle write and the settlement of the kept box SHALL
  converge at the next pickup: the box is settled once, each denial of its guard is recorded
  exactly once, and a second pass changes nothing. A denial a closed round already reported
  SHALL NOT be recorded again after the write emptied the round list.
- NFR-R2: a branch written by release 0.1.0 SHALL classify as an unsupported version, SHALL park
  once with that diagnosis and SHALL never be resumed, whatever its content.

### Non-Functional: Observability

- NFR-O1: `gnomish status`, `gnomish usage` and the tracker reports SHALL print what they printed
  before for the same branch, except the return-path sentence of UX3 and the word of UX4. A
  branch of version 1 is outside this requirement: NFR-R2 and UX2 state what it gets.

### Non-Functional: Performance, Security, Cost

Considered and not applicable: the change adds no I/O, no credential path and no model call.

## Operator Experience Criteria

- UX1: an operator sees no new key or status, and no new output but UX3, the command of UX5 and
  the warning of FR21.
- UX2: at upgrade an operator finishes the tasks in flight first, or restarts them by the steps of
  the release notes. A task left on a version 1 branch parks once with a diagnosis that names the
  file and the version. A task delivered under 0.1.0 stays `Delivered`, and one whose finish reached the
  tracker is never touched. One whose finish never reached the tracker parks once, with a report
  that says the task was delivered and names the file and the version, and the release notes say
  to close it by hand (amended 2026-12-20, design D3). The release notes say what
  `gnomish status` and `gnomish usage` print for a delivered task.
- UX3: the park comment of an escalation ends with one of two sentences. A question ends with
  "Reply in the tracker and move the task back to ready to continue." Any other escalation parked
  for the task itself ends with "Move the task back to ready to continue. A reply in the tracker
  is optional and is recorded as a decision."

- UX4: `gnomish status`, with a task and without one, and `gnomish admit` name an aborted run `Aborted`.
- UX5: an operator sees what the factory left on a host with one command and removes it with one
  command, without `docker`. The flags are the ones comparable tools use: `rm`, `--all`,
  `--dry-run`, `--json`. No flag answers a prompt, since the command has none. A removal that did
  not take everything says what is left and exits with 4.

## Success Metrics

- M1: `grep -rn "advanceTo(" --include='*.java' --exclude-dir=build . | grep /src/main/` returns no line.
- M2: `stages().getFirst()` appears in one production file.
- M3: the next position is chosen by `Advancement.positionAfter` and `Advancement.afterGate`, and
  `grep -rnE "Advancement\.(positionAfter|afterGate)\(" --include='*.java' --exclude-dir=build . | grep /src/main/ | grep -v /Advancement.java`
  names calls in `TaskState` alone.
- M4: attempt exhaustion is compared in one production method:
  `grep -rnE "attemptsUsed *(>=|>|<=|<|==)" --include='*.java' --exclude-dir=build . | grep /src/main/`
  names one line, in `TaskState`.
- M5: no production file tests "the last round is PASSED" or "the round list is empty and a
  decision exists" to learn how a visit began. `VisitRecordBoundarySpec` in `:bootstrap` is the
  check, run by name.
- M6: the root `./gradlew check` is green with no scenario removed from `openspec/specs/`.
- M7: `grep -rnE "\.(resumed|decided)\(\)" --include='*.java' application/src/main bootstrap/src/main adapters`
  returns no call of a `TaskState` transition.
- M8: `grep -rn "legacy" adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git/state/StateJsonMapper.java`
  returns no line.
- M9: `TaskRepository` has two methods: it declares `createTask` and inherits `apply` from
  `LifecycleEvents`, which declares that one method alone.
- M10: `OutcomeClearingTaskJson` and `RecordedTerminal` do not exist, and
  `grep -rn "lastEscalation()" adapters/git/src/main/java --include='*TaskRepository.java'` returns no line.
- M11: `grep -rln "disposeExistingEnvironment()" --include='*.java' application/src/main bootstrap/src/main`
  names four files: `ContainerResumePreparation`, `DeliveredCleanup`, `SandboxRunSupport` and
  `ContainerRunSupport`.
- M12: `grep -rn "\.handle(" --include='*.java' application/src/main bootstrap/src/main` returns no
  call on a `TaskRun`, and `grep -rn "\.handle(" --include='*.java' adapters domain/src/main`
  names a call on a `TaskRun` in `LifecycleWrite` and `InMemoryLifecycleEvents` alone.

- M13: `grep -rln "removeContainer(\|removeVolume(\|removeNetwork(" --include='*.java' sandbox/docker/src/main`
  names `DockerCommands`, `ContainerEnvironmentDisposal` and the files `BoxDisposalOwnerSpec` lists.

## Open Questions

None.

## Impact

- Modules: `:domain` (engine, branch), `:application` (take and resume routes, the container
  resume preparation, the task repository port, the park comment, the `boxes` command and its
  port), `:sandbox:docker` (the box inventory, the disposal's answer), `:adapters:git` (state mapper, both task repositories, the
  facts reader), `:gnomish-plugin-api` (one javadoc, the version 0.22.0, its
  compatibility baseline and the README row of the break), `:bootstrap` (architecture specs), `docs/`.
- No new dependency and no configuration key. No port of the plugin API changes its signature.
  The `:domain` types the API exposes change incompatibly, so the API takes the breaking bump
  0.21.0 to 0.22.0 (design D24).
- The task branch format changes incompatibly, under the policy of FR13.
- Change scope: groups 1 to 6 of `tasks.md` are what `add-signal-transitions` needs. Group 7 is
  done. Groups 8 to 13 each leave the build green, so the change can be cut after any of them.
- `add-signal-transitions` named the rule this change no longer has ("asks a human"). Its D11 and
  its task 3.3 were reworded on 2026-12-18 to the two owners of design D8.
- Every edit of `docs/` this change needs was made on 2026-12-18 with the artifacts, but for one
  sentence of the release notes about tasks delivered under 0.1.0, which task 11.3 replaces with
  what its spec proves. The tasks that remain change code and tests.
