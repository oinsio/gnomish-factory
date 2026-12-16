# Proposal: fix-untruthful-operator-reports

## Why

The operator reads the factory through four planes: the text log, the `serve` ledger and the
dashboard built on it, the tracker comments, and `gnomish status`. A run in the `time-zones`
project (2026-10-28, findings 1, 2, 4, 6, 7 and 21 of that run) and the tracker threads of its
later tasks showed lines on all four that are not missing but untrue: each states something its
source does not hold. One cause has four shapes.

- **A number named by another scope.** A task has three scopes: one visit of a stage, one
  **pickup** (one handling of the task by one factory process, from taking it to the terminal
  result), and the whole task. The canonical task summary takes `outcome`, `stage` and `wall`
  from the pickup, `attempts` from the last stage visit and `tokens` from the whole task, and
  names none of them. A delivered task reads `attempts=0`. The ledger's `taskOutcome` line
  carries the same mix, and the dashboard sums its task-wide token snapshots, so a task that
  left the factory six times is counted up to six times over.
- **A label chosen by the caller.** The cleanup commit is logged as `event=COMPLETED` and the
  tracker-write confirmation as `event=RESUMED`, while `git log` says `gnomish: cleanup` and
  `gnomish: task write-confirmed`. The same borrowed label reaches the failure message.
- **A level chosen by the line's family.** An escalation is logged as `awaitingHuman
  (ESCALATION)`; which of the six escalation kinds it is, and the question asked, are at DEBUG.
- **Two owners of one rendering.** The finish comment prints the task's usage as a Java record
  (`TokenUsage[input=446, …]`) and carries no time, although the capability promises wall time.
  A project worked around it with a pipeline stage that recounts the usage from `state.json` in
  `jq`; that script reads fields a later state format replaced, without a version change, and
  will report zeros with no error on the next release it runs under.

`attempt finished: attemptsUsed=0` after a pass belongs to the first shape: the line prints a
state counter instead of the attempt that finished.

## What Changes

- **MODIFIED**: the canonical task summary names the scope of every number: the stage's
  attempts, the pickup's rounds, wall time and tokens, and the task's rounds and tokens.
- **MODIFIED (BREAKING)**: the ledger's `taskOutcome` line carries `stageAttempts`,
  `pickupRounds`, `pickupTokensByModel`, `taskRounds` and `taskTokensByModel`; `attemptsUsed`
  and `tokensByModel` are no longer written. The `runSummary` line of a drain run carries
  `pickupTokensByModel`, the pickups' tokens, in place of `tokensByModel`, which added whole
  tasks.
- **MODIFIED (BREAKING)**: the plugin contract surface (`gnomish-plugin-api`, which exposes
  `:domain`): `EngineEvent.RunStarted` gains the starting totals as a component, so its
  three-argument constructor is gone. The contract's version goes from 0.20.0 to 0.21.0.
- **MODIFIED**: a pickup ended by a runner crash or a quarantine reports the stage and the usage
  the task branch records, where it reported an invented first stage and no usage.
- **MODIFIED**: the dashboard history sums pickup tokens, and says how many lines of the older
  format it could not add.
- **ADDED**: three lifecycle events, cleanup, write-confirmed and interrupted-denials; a lifecycle commit's subject,
  its anchor line, its failure label and its push label come from the one event.
- **MODIFIED**: the attempt line names the stage, the attempt, its result and the position after.
- **ADDED**: the escalation kind in the summary and the run's closing line, and the question of
  a `decisionNeeded` escalation as one INFO line.
- **ADDED**: the finish report carries the task's usage as tables, rendered by the owner of
  `gnomish usage --markdown`; the checkpoint and escalation reports carry none.
- **MODIFIED**: `gnomish status` text prints the totals in the same words as the summary line.
- **ADDED**: glossary term **Pickup**; a section of the logging rule on naming a line's subject
  and the scope of its numbers; release notes for the ledger format and the usage report.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `observability/factory-logging`: summary line fields; lifecycle anchor word; attempt line;
  escalation kind and question.
- `observability/serve-observability`: fields of the `taskOutcome` line; the tokens of the
  `runSummary` line.
- `observability/dashboard-page`: token history from pickup usage; older-format lines.
- `observability/status-report`: text form of the totals.
- `tracker/tracker-take`: usage in the finish report; none in the other reports.
- `git/git-task-persistence`: the lifecycle event vocabulary.

## Goals

- **G1**: every number on the summary line, the ledger line and the dashboard history has one
  scope, named where it is shown, and lines of one scope add up to the next one.
- **G2**: a lifecycle commit is named by one word in `git log`, in the log and in a failure.
- **G3**: an operator learns from the log alone why a task went to a human.
- **G4**: the factory itself publishes what a delivered task cost, readable by a human, with the
  figures `gnomish usage` gives for the same branch.
- **G5**: each of these stays true after the change: the mechanism is one owner behind a type or
  a build gate, and one spec compares the log with the task branch on a real flow.

## Non-Goals

- **NG1**: a report in the project's language, or a project-supplied template. The report is
  English, tables and figures with units. Pickup condition: the first project that asks for
  labels in its own language; the template then receives computed values and never recounts.
- **NG2**: usage in the escalation, infrastructure and checkpoint comments (decided 2026-12-13:
  the full table once, at delivery). Pickup condition: the change that lets a human or the
  factory decide a park by what the task has spent.
- **NG3**: cost in the ledger line and on the dashboard. This re-defers NG1 of
  `redesign-dashboard` ("cost estimation for token spend"), which named no condition. Pickup
  condition: the change that shows a cost figure on the dashboard.
- **NG4**: stage and escalation reason in the dashboard's waiting-for-a-human block. This
  re-defers NG5 of `supervise-daemon-loops-and-embed-dashboard`, which named a change, not a
  condition. Pickup condition: the change that extends the tracker port's task listing with a
  parked task's stage and reason.
- **NG5**: the `StagePassed` event and the webhook notifier of `add-stage-finished-event`. Its
  design D5 says no listener mis-infers from `AttemptFinished`; FR3 here corrects the one that
  did. Pickup condition: that change is updated against this one before it is applied.
- **NG6**: a project's own `usage-report` stage and its script, in this repository's `.gnomish/`
  and elsewhere. They are project configuration; `gnomish usage --markdown` stays for a project
  that posts the report to a pull request.
- **NG7**: rewriting ledger files already on disk.
- **NG8**: attributing the rounds of a pickup that was killed before its terminal result to a
  ledger line. Such a pickup writes no line; its rounds are in every later `taskRounds`. Pickup
  condition: the change that makes the ledger a billing record rather than an operator's view.
- **NG9**: raising a park's summary to WARN. A park is a designed outcome the tracker announces.
- **NG10**: the `ATTEMPTS` column of `gnomish tasks`, `currentStage.attemptsUsed` of the status
  document and the abort message of `run`: each already stands beside its stage.
- **NG11**: one owner for the words of a round's stop and of a check verdict, which the state
  file, the status document and the usage report each spell by hand, as they spelled the
  escalation kinds until this change. This change adds no reader of those words; the pair is
  registered. Pickup condition: the change that adds a constant to one of the two sets or a
  further place that prints their words; it gives that set an owner as the escalation kinds
  have. The attempt result was the third such set and met this condition inside this change:
  the attempt line of FR3 prints its words, so it has its owner (design D15).
- **NG12**: telling a git read that ended in a fatal exit from an absent register.
  `VerifiedTip.answered` reads every non-zero exit of `rev-parse --verify --quiet` as "no such
  ref" (git exits 1 for an absent ref and 128 for a directory that is no repository), and
  `GitShowTip.readAtRegister` reads every non-zero exit of `show` as an absent file. The reader
  FR16 adds therefore reports a damaged or missing clone as "no recorded state" with no warning;
  its warning covers a read that did not run to its own exit and a record that does not parse.
  The gap predates this change and belongs to every reader of the register
  (`FactoryRegisterRead`, `FactoryRegister`, `TouchpointFetch`), whose callers classify
  branches and write on the answer. Pickup condition: the change that next touches
  `VerifiedTip.answered`, `GitReadGate` or `GitShowTip.readAtRegister`, or adds a reader of the
  register whose "absent" answer leads to a write; it separates the exit codes in that one
  owner and the WARN of FR16 then covers the fatal exit with no edit here.

Judged and not deferrals of a gap this change meets: NG2 of `add-git-workflow` (final summaries
in tickets, since built by `add-tracker-port`), NG6 of `harden-task-branch-contract` and NG4 of
`polish-sandbox-forensics` (scope statements of those changes). NG1 of `cap-abort-cause-length`
(bounding other tracker reports "if an unbounded producer appears") is met and taken up by FR12.

## Users & Scenarios

- **U1, operator reading a log after the fact**: greps one task id and reads, in order, which
  attempt finished how, which commits were written under the names `git log` shows, why the task
  went to a human, and what this pickup and the whole task cost.
- **U2, operator watching the dashboard**: reads tokens per day that are the tokens spent on
  that day.
- **U3, human who receives a delivered task**: opens the task and reads how long it took, how
  the time and tokens split by stage, and the cost, without running a command.
- **U4, operator upgrading the factory**: reads in the release notes what changed in the ledger
  line and that a project's usage stage is now optional.

## Requirements

### Functional

- **FR1**: every lifecycle write the task repository commits has its own lifecycle event; the
  cleanup commit, the tracker-write confirmation and the denials commit each get one. The commit subject, the anchor
  line's word, the label of a failure and the label of the push are derived from that event, and
  no writer supplies a subject and an event separately.
- **FR2**: the lifecycle anchor line names the commit by the word its subject carries.
- **FR3**: the line that closes an attempt names the stage, the attempt number, the attempt's
  result, the position the task is at afterwards and the stage's attempts used.
- **FR4**: the canonical task summary carries the outcome, the stage and its attempts used, the
  pickup's rounds, wall time and tokens by model, and the task's rounds and tokens by model,
  each under a name that states its scope.
- **FR5**: a pickup's usage is the task's usage snapshot at the terminal result less the
  snapshot the pickup's first engine run started from; a pickup in which no engine ran has spent
  nothing.
- **FR6**: the `taskOutcome` ledger line carries `stageAttempts`, `pickupRounds`,
  `pickupTokensByModel`, `taskRounds` and `taskTokensByModel`, and no longer carries
  `attemptsUsed` or `tokensByModel`.
- **FR7**: the dashboard history adds `pickupTokensByModel`. A `taskOutcome` line without that
  field counts in the outcomes, adds no tokens, and the history names how many such lines the
  window holds.
- **FR8**: when a pickup ends in an escalation, the summary and the run's closing line name the
  escalation kind in the words the status document uses.
- **FR9**: a `decisionNeeded` escalation logs one INFO line with the question, capped at 512
  characters.
- **FR10**: the finish report carries the task's usage: elapsed, agent and checks time; rounds,
  tokens and cost; a table per stage; and tables per role and per model. The figures are those
  `gnomish usage --markdown` renders for the same branch; where that command refuses to render,
  because the recorded rounds and the recorded totals disagree, the report says so and carries
  no figure.
- **FR11**: the checkpoint report and the escalation report carry no usage.
- **FR12**: the usage in the finish report is bounded by the comment budget: the role and model
  tables are dropped first, then the stage table, and the two lines of totals are kept.
- **FR13**: the text render of `gnomish status` prints the totals in the words and figures of
  the summary line, never as a Java record.
- **FR14**: the glossary defines **Pickup** and restates **Canonical task summary**; the logging
  rule gains the section on a line's subject and scope; the operator guide and the reference
  pipelines say the factory posts the usage at delivery and the project stage is optional; the
  release notes name the removed and added ledger fields.
- **FR15**: the `runSummary` line of a drain run carries `pickupTokensByModel`, the sum of the
  pickup tokens of the task outcomes the run wrote, and no longer carries `tokensByModel`.
- **FR16**: a pickup ended outside the engine, by a runner crash or a quarantine, reports the
  state the task branch records: its stage, the stage's attempts, the pickup's usage and the
  task's. Where no recorded state can be read, its summary and its ledger line carry the outcome
  and the wall time, no stage and zero usage, and a failed read is logged at WARN.

### Non-Functional: Performance

- **NFR-P1**: the finish reads the task's history once; the usage block is rendered from the
  rounds the report already read.

### Non-Functional: Reliability

- **NFR-R1**: a finish recovered by a later pickup posts the same usage block as the finish of a
  run that was not killed; no figure in it depends on the clock at posting.
- **NFR-R2**: the pickup's usage is never negative and never exceeds the task's; the usage of
  a task's pickups never adds up to more than the task's.
- **NFR-R3**: no transition, commit or tracker write changes order or content beyond the report
  text; the kill windows of the finish and of every lifecycle write are as they were.

### Non-Functional: Observability

- **NFR-O1**: one spec drives a task through a failed attempt, a pass, an escalation, a return,
  a delivery and the cleanup on the real medium, and compares every anchor, attempt and summary
  line with the commits and the rounds the branch records.
- **NFR-O2**: the sum of `pickupRounds` and of `pickupTokensByModel` over a task's ledger lines
  equals its last `taskRounds` and `taskTokensByModel` when no pickup was killed.

### Non-Functional: Security

- **NFR-S1**: a stage name, a model id and a question are untrusted text: each leaves through
  the exit of the plane it is written to, and none can add a row, a heading or a line.

### Non-Functional: Cost

- **NFR-C1**: publishing the usage spends no agent round and no model call.

## Operator Experience Criteria

- **UX1**: the summary of a parked pickup reads, in one line: `task summary: outcome=awaitingHuman
  (ESCALATION: attemptsExhausted), stage=implement, stageAttempts=6, pickup: rounds=6, wall=1 h 2 min,
  tokens=…; task: rounds=27, tokens=…`.
- **UX2**: after a delivery, `grep` of the task id shows `event=completed` once and
  `event=cleanup` once.
- **UX3**: the finish comment opens the usage with two lines a human reads without the tables:
  the three times, then rounds, tokens and cost.
- **UX4**: a figure of 1000 and above is shown rounded with a unit (`141.2M`), a duration in
  hours, minutes and seconds; the exact figures stay in `gnomish usage --json`.
- **UX5**: the release notes tell an operator which ledger fields to read instead of the two
  removed ones.

## Success Metrics

- **M1**: for a task parked twice and delivered, the dashboard's token total equals the task's
  recorded total (today: up to three times it).
- **M2**: zero occurrences of `TokenUsage[` and of `tokensByModel=` in the output of the summary
  line, the status text and the tracker reports, asserted by spec.
- **M3**: for each of the eleven lifecycle events, the anchor's word equals the subject's word.
- **M4**: the usage figures of a finish report equal those of `gnomish usage --markdown` on the
  same tip, for a task of at least three stages with a failed round.
- **M5**: the truth spec of NFR-O1 fails when any one of FR1 to FR5 is reverted.

## Open Questions

None. The word for the middle scope, **pickup**, was confirmed on 2026-12-13: "visit" already
means a visit of a stage, "run" names the `run` command and the ledger's drain run, "tenure" is
defined by a claim, which `run` does not hold, and the crash consistency rule already says "the
next pickup".

## Impact

- `application`: `status` (summary, anchors, listeners, text and tracker renders), `app` (usage
  renderers, finish and pause exits, take dispatch), `app/serve`, `serveobservability`,
  `dashboard`, `app/port/git` (the lifecycle event enum).
- `adapters/git`: lifecycle commit writers, service commit messages, best-effort push decorators;
  the state file's escalation mapper and DTO take the kind's word from its owner, the format
  unchanged.
- `domain`: the usage fold gains a difference; the run-start event carries the starting snapshot;
  the escalation kinds and the attempt result get the owner of their words.
- `gnomish-plugin-api`: version 0.21.0, a row of its README's "Versioning" table and a
  regenerated `compat-baseline/`, for the run-start event's new component.
- `bootstrap`: architecture specs. `docs/`: glossary, operator guide, reference pipelines,
  release notes. `docs/sync-pair-registry.md`. `.claude/rules/logging.md` is edited by
  the operator on `main` after the merge (design D13).
- No new dependency. One breaking change: the ledger's `taskOutcome` fields.
