# Proposal: add-signal-transitions

## Why

A pipeline is a forward-only list of stages. When a stage finds that earlier work is wrong, the
only exit is to park the task for a human. On seven task branches of this repository the factory
parked 49 times; 32 of those were questions from the gnome, and 27 of the 32 were caused by a
plan that the implementation stage could not follow. Each answer was a manual revision of the plan
on the task branch, after a median wait of 13 hours. The same limit forced a separate "fix" stage
after every review, with no second review of the fix. The evidence and the decision to lift the
limit are in `docs/adr/0024-stage-transitions-by-signal.md`.

This change lets a pipeline declare transitions between stages. A stage, the arbiter or a human
gives a named signal, and the law says where the task goes on that signal. The team that owns the
pipeline designs the process; the factory follows it exactly and refuses a process it can show to
be broken.

Sequencing: after `model-task-run-aggregate`, which records the stage visit this change extends.
Before `add-stage-iteration`, `enforce-artifact-contracts` and `add-pipeline-routing`, whose deltas
touch requirements this change modifies and are layered on it (see "Impact").

## What Changes

- **ADDED** transition rules in the pipeline law: stage, signal, who may give it, target stage,
  limit, and for the arbiter the option text it is offered.
- **ADDED** side stages: stages off the main line, entered only by a transition, each with a
  declared exit.
- **ADDED** load checks that refuse a pipeline with an unreachable stage, a stage with no way to
  the end, a signal with no rule, an unbounded cycle, or a required input with no producer on some
  path. Each refusal says what is wrong and how to fix it.
- **ADDED** three sources of a signal: a stage round's answer, the arbiter's choice of an option
  the law attached to a signal, and the first line of a human reply, `Signal: <name>`.
- **ADDED** two limits, per rule (default 5) and per task (default 15), and an exit when the same
  finding survives repeated transitions. A spent limit parks the task for a human, whose answer
  resets both limits.
- **ADDED** review findings travel with a signal as SARIF; the factory gives each a fingerprint
  and hands them to the target stage as the reason it runs again.
- **MODIFIED** a gate records where the task goes after approval, and a reply at a gate is read.
- **MODIFIED** stage inputs are required or optional; an input's producer no longer has to stand
  earlier in the list.
- **MODIFIED** the executor contract gains the answer kind `signal`.
- **BREAKING** for pipeline authors: none. A pipeline with no transition rule loads and runs as
  before.

## Capabilities

### New Capabilities

- `pipeline/stage-transitions`: transition rules, signals and their sources, limits, the
  no-progress exit, the reason a stage runs again.

### Modified Capabilities

- `pipeline/pipeline-config`: stage order with side stages; inputs required or optional; the
  transition section and its load checks.
- `pipeline/stage-engine`: advancement on a pass that carries a signal; a seventh escalation kind;
  the return rule admits a reply at a gate.
- `cli/manual-run`: `run --resume --decision` is accepted at a gate.
- `tracker/tracker-take`: a returned checkpoint reads its reply, and one with a mistyped signal is
  parked again.
- `pipeline/decision-arbiter`: options the law attaches to a signal.
- `executor/wire-contract`: the answer kind `signal`.
- `executor/conformance-kit`: a case for the `signal` answer.
- `git/git-task-persistence`: the state file records transitions, limits and a gate's target.
- `observability/status-report`: transitions in the status document.

## Goals

- G1: a pipeline author can express "review sends the work back to its author" and "the
  implementer's stage sends a wrong plan to revision" in the law, with no code.
- G2: no agent names a stage. An agent names a signal from a closed set, and the law names the
  target.
- G3: no declared process can loop without a bound, and no task is approved or moved by a
  mistyped or undeclared signal.
- G4: a stage entered by a transition is told by the factory why it runs again.

## Non-Goals

- NG1: reshaping this repository's own pipeline. The files are under `.gnomish/`, which no stage
  may edit; the operator does it after this change merges, as the third step ADR 0024 names.
- NG2: a reply by the author stage that marks a finding as rejected in SARIF form. The author's
  resolution record stays a file the review stage reads. Pickup condition: the change that lets
  the factory, and not a stage's instructions, decide whether a finding was resolved.
- NG3: a signal and a `Supersedes:` line in one human reply. Pickup condition: the first report
  of an operator who had to send two replies to overrule a decision and route the task.
- NG4: the item cursor of `add-stage-iteration` on a transition out of an iterated stage. That
  change is sequenced after this one and owns the answer.
- NG5: pinning a task to the pipeline definition it started with. `add-pipeline-routing` owns the
  pin; until it lands, a recorded transition whose rule is gone parks the task (FR15).
- NG6: parallel stages. A task stands at one position.
- NG7: cross-stage backtracking was NG5 of `add-stage-engine` ("a review that demands rework is a
  verify check of the producing stage"). This change reverses it; ADR 0024 records why.
- NG8: records off the task branch (`harden-verification-integrity` NG11) stay deferred under its
  own condition. This change adds no branch shape.
- NG9: the refactoring-register entry "model-task-run-aggregate O3" (a null outcome of `TaskRun`
  means "no outcome is recorded"), met by file through `TaskRun.java`: re-deferred, since this
  change adds no recorded outcome kind and no engine step that reads the recorded outcome. Pickup
  condition, restated: the change that adds a recorded outcome kind, or an engine step that must
  read the recorded outcome.
- NG10: the refactoring-register entry "model-task-run-aggregate O2" (the take order, the loaded
  branch and its state travel together), met by file through `ResumeMechanics.java`: re-deferred,
  since this change adds a parameter to `ResumeMechanics.approveCheckpoint`, which is not one of
  the eight signatures the entry lists, and adds no method to the port. Pickup condition,
  restated: the change that adds a parameter to one of those signatures or a method to
  `ResumeMechanics`, or that takes up NG2 of `model-task-run-aggregate`. If the reply has to widen
  `TakeLoadedBranchRoutes.resumeAtGate`, the condition is met here and a preparatory task replaces
  this non-goal.

## Users & Scenarios

- U1: the review stage of a pipeline finds two blocking defects. It ends with the signal
  `needs-revision` and its findings. The task goes back to the implementing stage, whose briefing
  lists the two findings. The next review passes with no signal and the task moves on.
- U2: the implementing gnome finds that the plan cannot be met and asks. The arbiter is offered
  the gnome's options and the law's option "the plan is wrong". It checks the gnome's premises in
  the code and chooses that option. The task goes to the plan revision stage.
- U3: the arbiter chooses the gnome's option "continue by the plan" and says why. The gnome gets
  the rationale and continues. No transition happens.
- U4: an operator reads a plan at a gate, finds a gap, and replies with `Signal: needs-revision`
  and a description. The task goes to the authoring stage with that text.
- U5: a review and its author exchange the same finding three times. The task parks with the
  finding named, before the rule's limit is spent.
- U6: a team declares a jump that reaches a stage whose required input nothing on that path
  produces. The factory refuses to start and names the stage, the input and the path.

## Requirements

### Functional

- FR1: the law SHALL declare transition rules, each naming a stage, a signal, the sources allowed
  to give it, a target stage and optionally a limit.
- FR2: the law SHALL declare side stages apart from the main line, and every stage SHALL either
  be terminal or have an exit.
- FR3: the loader SHALL refuse a pipeline that fails any of five structural checks, with a located
  error that names the cause and a way to fix it.
- FR4: a stage input SHALL be required or optional, and a required input SHALL have a producer on
  every path that reaches the stage.
- FR5: a stage round SHALL be able to end with a signal the law allows that stage to give, and the
  signal SHALL take effect only when the round passes verification.
- FR6: a transition SHALL be one durable write that records the target position, the opened visit
  with its reason, and the raised counts.
- FR7: a rule limit and a task limit SHALL bound transitions, default 5 and 15, and a spent limit
  SHALL park the task with the history of its transitions.
- FR8: a human's reply, bare return or approval SHALL reset both working counts; a lifetime count
  SHALL never be reset.
- FR9: the arbiter SHALL be offered the options the law attaches to signals beside the gnome's
  options, and choosing one SHALL give that signal.
- FR10: the first non-blank line of a human reply, `Signal: <name>`, SHALL give that signal.
- FR11: a gate SHALL record the target of the passing round, an approval SHALL follow it, and a
  reply at a gate SHALL be read as a decision that may carry a signal.
- FR12: a stage entered by a transition SHALL be briefed with the signal, its source, the stage it
  came from, the decision text when there is one, and the findings.
- FR13: a signal MAY carry findings as SARIF, and the factory SHALL compute a fingerprint for each.
- FR14: the same blocking finding in three consecutive firings of one rule SHALL park the task.
- FR15: a recorded transition or gate target whose rule the law no longer holds SHALL park the
  task as a pipeline mismatch.
- FR16: the status document and the tracker reports SHALL show the visit, the transitions taken
  and the counts.
- FR17: the conformance kit SHALL exercise the `signal` answer.

### Non-Functional: Reliability

- NFR-R1: a kill between any two durable steps of a transition SHALL leave a tip that classifies
  to an existing branch shape, and its recovery SHALL reach the same target from the record alone.
- NFR-R2: a transition SHALL count once however many times its recovery runs.
- NFR-R3: a branch written before this change SHALL resume with zero counts.

### Non-Functional: Observability

- NFR-O1: each transition, each refusal by a limit and each mistyped signal SHALL write one
  operator line with a catalogued code.

### Non-Functional: Security

- NFR-S1: text the gnome or the working copy writes SHALL never add a signal, a rule or a target:
  the signals a round may give are a closed list the factory renders from the frozen law.
- NFR-S2: a rule's allowed sources SHALL be enforced by the engine, so a stage cannot give a
  signal reserved for the arbiter or a human.

### Non-Functional: Cost

- NFR-C1: with every limit at its default, the transitions of one task between two human answers
  SHALL not exceed 15.

### Non-Functional: Performance

- NFR-P1: the load checks SHALL run in time linear in stages plus rules.

## Operator Experience Criteria

- UX1: a load refusal reads as three parts: what is wrong, where, and what to change. Example:
  "stage `archive` requires input `code-fix`; on the path `review-code` → (ready) → `archive` no
  stage produces it. Make the input optional, or declare a producer on that path."
- UX2: a park report after a spent limit lists each transition since the last human answer: rule,
  source, visit.
- UX3: a park report with a question lists the law's options beside the gnome's and shows the
  `Signal:` line for each signal a human may give at that stage.
- UX4: `gnomish status` shows the current visit, how it was opened and the counts against their
  limits.

## Success Metrics

- M1: each of the five load checks has a scenario with its error text, and a 30-stage pipeline
  with 60 rules loads in under 50 ms on the reference machine.
- M2: every row of the state table in `design.md` has a scenario, and every forbidden pair has one.
- M3: the kill-point matrix gains one row per new kill window, each with a second recovery pass
  that changes nothing.
- M4: a pipeline with no transition rule produces state files byte-identical to those of
  `model-task-run-aggregate` for the reference run.
- M5: a planted instruction in the working copy that names an undeclared signal or a stage yields
  no transition in the adversarial spec.

## Open Questions

None.

## Impact

- Modules: `:domain` (pipeline rules, engine), `:executor-contract` (answer kind, schema),
  `:adapters` (pipeline loader), `:adapters:agent` (Claude answer schema, briefing),
  `:adapters:git` (state mapper), `:application` (resume routes, status), `:bootstrap`
  (conformance kit, architecture specs), `docs/`.
- The executor contract's answer vocabulary grows by one kind: a minor version of the contract.
- Layered deltas: `enforce-artifact-contracts` modifies "Outcome and report model" and "Artifact
  references by identifier"; `add-pipeline-routing` modifies "Artifact references by identifier"
  and "Semantic validation". Both are sequenced after this change and must open those blocks with
  a `Layered on … as modified by add-signal-transitions` preamble.
- Change scope: groups 1 to 7 of `tasks.md` are the mechanism. Groups 8 and 9 (findings as SARIF
  and the no-progress exit) are the cut line: if the change overruns, they leave as a change of
  their own and transitions carry no findings until it lands.
