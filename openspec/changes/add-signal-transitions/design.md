# Design: add-signal-transitions

## Context

See `proposal.md`, "Why", and `docs/adr/0024-stage-transitions-by-signal.md`. This design stands
on `model-task-run-aggregate`: the task run changes through named transitions, `Advancement` is
the one chooser of a position, and every stage visit has a number and a recorded opening.

Facts read in the code on 2026-12-17 and 2026-12-18:

- A stage round's answer has three kinds: `verdict`, `select`, `decision-request`
  (`executor-contract/.../Answer.java`). A transform round of the Claude dialect knows `done` and
  `decision_request` only (`ClaudeAnswerSchema`). Twelve places switch over the kinds.
- A verdict answer is already SARIF 2.1.0 (ADR 0020, decision 4). No field of fingerprint is read.
- The arbiter decides only when `chosen` equals one of the request's option texts (design D4 of
  the archived `add-decision-arbiter`).
- A human reply's first non-blank line `Supersedes: #<n>` is read by `SupersedeLine`, with a
  mistyped form reported and the reply kept as an ordinary decision.
- A return from a gate reads no reply (`add-decision-arbiter` NG8). Since `model-task-run-aggregate`
  the task run refuses one (`TaskRun.returnWithReply`, `RunRefusal.REPLY_AT_GATE`), and
  `ResumeDecisionGuard` refuses `run --resume --decision` at a gate (D12).
- `ArtifactGraphRule` requires an input's producer to stand earlier in the list, and
  `StageConsistency` requires every stage directory to be named in `pipeline.yaml`.
- A recorded position the law no longer knows already parks as `PipelineMismatch`.

## Domain model

| Pattern        | Here                                                                                      |
|----------------|-------------------------------------------------------------------------------------------|
| Aggregate      | The task run, as in `model-task-run-aggregate`. It gains the transition counts and, at a gate, the pending signal. |
| Entity         | Stage visit: its opening may now be `signalled`, carrying the reason.                     |
| Value object   | Signal (a name); transition rule; signal source (`stage`, `arbiter`, `human`); transition counts; entry reason; finding with its fingerprint. |
| Domain service | `Advancement` chooses the position for a stage, an event and a signal, or refuses with the limit that stopped it. `TransitionGraphRule` judges the law. |
| Domain event   | `TransitionTaken`, `TransitionRefused` (engine events, with operator lines).              |
| Repository     | Unchanged: the state file carries the new facts.                                          |

### State table of the task run

Rows 1 to 15 of `model-task-run-aggregate` stand. This change replaces row 2's condition and adds
the rows below. The rows below are this change's own; a citation names the change, as in "row 13
of add-signal-transitions". "The rule holds" means: the law has a rule for the stage and the signal, the source
is allowed, and neither limit nor the no-progress exit stops it (D6, D10).

| #   | From                | Event                                              | Condition                         | Action                                                        | To                  |
|-----|---------------------|----------------------------------------------------|-----------------------------------|---------------------------------------------------------------|---------------------|
| 2   | at stage S          | round passed, no signal                            | `auto`, S has an exit             | record round; open a visit, `advanced`                        | at S's exit         |
| 13  | at stage S          | round passed with a signal                         | `auto`; the rule holds            | record round; open a visit, `signalled`; raise the counts     | at the rule's target |
| 14  | at stage S          | round passed with a signal                         | `auto`; a limit or no progress stops it | record round; escalate, transition stopped              | parked at S         |
| 15  | at stage S          | round passed with a signal                         | `manual`                          | record round and the pending signal                           | awaiting approval of S |
| 16  | at stage S          | round failed verification                          | none                                 | rows 5 and 6; the round's signal is ignored                   | as rows 5 and 6     |
| 17  | at stage S          | round stopped, arbiter chose an option of a rule   | the rule holds                    | record round and decision; open a visit, `signalled`; raise the counts | at the rule's target |
| 18  | at stage S          | round stopped, arbiter chose an option of a rule   | a limit stops it                  | record round and decision; escalate, transition stopped       | parked at S         |
| 19  | parked at S         | human replied, first line `Signal: <name>`         | a rule for S and the signal allows `human` | record decision, clear outcome, reset the counts; open a visit, `signalled`; raise the counts | at the rule's target |
| 20  | parked at S         | human replied, first line begins `signal` otherwise | none                                | row 9; one warning naming the line                            | at stage S          |
| 21  | awaiting approval of S | approval with no reply, or a reply with no signal line | none                           | record the reply as a decision when there is one; reset the counts; follow the pending signal's rule, else S's exit | at that target |
| 22  | awaiting approval of S | reply, first line `Signal: <name>`              | a rule for S and the signal allows `human` | record decision, clear outcome, reset the counts; open a visit, `signalled`; raise the counts | at the rule's target |
| 23  | awaiting approval of S | reply, first line begins `signal` otherwise     | none                                 | write nothing; one warning naming the line                    | awaiting approval of S |

Checks of the rule: every state has an entering and a leaving row. Pairs with no row: a signal the
law does not list for the round's stage is **forbidden** (the answer is refused as malformed, row
5 or 6 applies); a signal in a reply at the pipeline end is **forbidden** (no decision is
admissible there); a transition whose rule left the law between the record and the pickup is
**forbidden** and parks as a pipeline mismatch (FR15).

## Decisions

**D1. The law declares rules; agents name signals.** A stage manifest gains `on:`, a map from a
signal name to `goto` (a stage), `by` (a non-empty subset of `stage`, `arbiter`, `human`), an
optional `limit`, and `option` (the text offered to the arbiter, required when `by` holds
`arbiter`). *Rationale:* G2 and NFR-S1: an injected instruction can at worst give a declared
signal from an allowed source. *Alternative rejected:* the agent names the target stage. It turns
any text the agent reads into a way to skip verification.

**D2. A general `goto`, checked for structure and never for intent.** A target may be any stage,
earlier, later or a side stage. `pipeline.yaml` keeps `stages:` as the main line and gains
`side:`, a list of stages entered only by a rule; a side stage declares `exit:`, the stage a pass
with no signal leads to, or `exit: end`. A main-line stage's exit is the next in the list, or the
end. *Rationale:* the operator's decision of 2026-12-17: the team owns the process.
*Alternative rejected:* backward transitions only. It forbids the side stage for plan revision and
every deliberate skip.

**D3. Five load checks, each a refusal with a cause and a hint.** `TransitionGraphRule` joins the
pipeline validator. It refuses: a stage no path from the start reaches; a stage from which no path
reaches the end; a signal the law lets a stage's executor give with no rule, or a rule whose
target does not exist; a cycle with no counted transition on it; a required input of a stage with
no producer on some path to it (D4). Every check is a graph search, linear in stages plus rules.
The error has three parts: what, where, how to fix. *Rationale:* a hand-written process graph is
where dead ends come from (Jira workflows; Airflow rejects a cycle at parse). *Alternative
rejected:* warn and stop the task at run time. The stage could never run, and the stop would come
hours into a task.

**D4. Inputs are required or optional, and availability is checked on every path.** An `internal`
input gains `optional: true`. The rule walks the graph from the start with the set of outputs
produced for certain: at a stage it checks the required inputs against the set, adds the stage's
outputs, and follows every exit and every rule; where paths meet it keeps the intersection, and it
repeats until the sets stop changing. The "earlier in the list" test is removed. *Rationale:* a
review's report is produced after the stage that reads it on re-entry, which the old test rejects.
*Alternative rejected:* keep the positional test and exempt re-entry inputs by name. It is a
second, hand-kept list of the same graph.

**D5. A stage gives a signal through a new answer kind.** The executor contract's answer gains
`signal`: a `name` and optional `findings`, a SARIF document. For a transform round the dialect
renders the names the law allows that stage (`by` holds `stage`) as a closed enumeration in the
answer schema. A name outside it is a malformed answer. The engine honours the signal only after
the round's verify chain passes. *Rationale:* the review's report must be judged before its
verdict moves the task. *Alternative rejected:* a verify check emits the signal. The review is a
stage here, and a check that both judges the report and routes on it would be two owners of one
verdict.

**D6. Two limits and a lifetime count.** `TaskState` holds, per rule and for the task, the number
of signalled transitions since the last human act, and a lifetime total. Defaults: rule 5, task
15, from `autonomy.transitionRuleLimit` and `autonomy.transitionTaskLimit` in `config.yaml`; a
rule's `limit` overrides the first. A transition that would exceed either is not taken: the task
parks with the report kind `TransitionStopped` (D11). A human reply, a bare return and an approval
set both working counts to zero and leave the lifetime total. An arbiter's decision resets
nothing. *Rationale:* the rule limit stops one loop; the task limit stops several loops taking
turns. *Alternative rejected:* one budget of steps for the run (LangGraph's recursion limit). It
cannot say which loop ran away.

**D7. One write per transition.** The transition method of `TaskState` returns the state with the
new position, the opened visit (`signalled`, with the rule, the source and the findings) and the
raised counts. It is persisted by the commit that already records the cause: the round commit for
rows 13 and 15, the decision commit for rows 17 and 19, the approval commit for rows 21 and 22.
Rows 17 to 23 are answers of `TaskRun.handle`, the one place a lifecycle event is decided (design
D17 of `model-task-run-aggregate`); no caller calls a visit-opening method of `TaskState` itself.
`RunCommand.ReturnWithReply` and `RunCommand.ArbiterDecided` gain the pipeline definition, as
`RunCommand.Approve` carries it, so `handle` can look up the rule and its limit; the signal a reply
or a consult names travels in the `Decision`. A reply at a gate is a `ReturnWithReply` (rows 21 to
23), a bare approval stays `Approve` (row 21). Row 23 answers `Refused` with
`RunRefusal.REPLY_AT_GATE`, narrowed to a reply whose signal line the gate cannot follow (D12).
For row 18 `handle` records the decision and opens no `signalled` visit, and the engine ends the
run with `TransitionStopped`. *Rationale:* crash-consistency items 4 and 12. *Alternative rejected:* a transition commit of its
own after the round commit. A kill between them freezes "passed with a signal, position
unchanged", which a pickup would read as an ordinary pass.

**D8. The arbiter is offered the law's options.** For a stage with rules whose `by` holds
`arbiter`, the consult's option list is the gnome's options followed by each such rule's `option`
text. The arbiter still answers `select`. A `chosen` equal to a rule's option gives that rule's
signal; any other is an ordinary decision. The decision records which options the law added.
*Rationale:* it keeps D4 of `add-decision-arbiter`: nothing but an enumerated option is recorded.
It also covers the case the escalation data shows most: none of the gnome's options was right.
*Alternative rejected:* an arbiter answer that names a signal directly. That is a second answer
vocabulary for one role.

**D9. A human gives a signal by the reply's first line.** `SignalLine` reads the first non-blank
line `Signal: <name>`, the form `SupersedeLine` set. One reply carries one directive line (NG3). A
line that begins with the word in any letter case and is not that form, or names a signal with no
rule for the stage and `human`, is reported with one warning. At a park the reply is then an
ordinary decision (row 20). At a gate nothing is written (row 23). *Rationale:* at a gate a
mistyped signal must not count as approval. This amends D6 of `add-stage-engine`, which rejected
directives in reply text; `Supersedes` was its first exception. *Alternative rejected:* a tracker
label per signal. Labels are the tracker adapter's vocabulary and would need provisioning per
pipeline.

**D10. Findings carry a fingerprint the factory computes.** For each SARIF result of a signal the
factory computes a fingerprint from the result's `ruleId`, the artifact URI of its first location
and the first logical location's name, empty when absent. A result with no `ruleId` gets none and
takes no part in the exit. A result is blocking at level `error`. When a rule fires and one
fingerprint has been blocking in each of its last three firings, the transition is not taken and
the task parks (`TransitionStopped`, reason no progress, naming the findings). The count per
fingerprint lives beside the rule's count and is reset with it. *Rationale:* a count of
transitions cannot tell five different defects from one defect five times. *Alternative
rejected:* compare the working tree between firings. It shows that something changed, never that
the finding was addressed. The field names of SARIF are checked against the standard in task 8.1
before any code reads them.

**D11. A seventh escalation kind.** `TransitionStopped` carries the rule, the reason (rule limit,
task limit, no progress), the limit, and the transitions since the last human act. It joins
`EscalationKind` (the one owner of the words) and both wire forms. A human must decide what
follows it, so the two owners of design D8 of `model-task-run-aggregate` answer for it:
`TaskRun.replyRequired` answers yes, which makes a bare return leave the question open, and
`TakeOutcomeMapper.parkReason` answers `ESCALATION`. Today `replyRequired` is true only for an
`EscalationReport.DecisionNeeded`, and `RunChange.StillAsked` carries that type, so the answer
widens: `StillAsked` carries the escalation report that asks, `DecisionNeeded` or
`TransitionStopped`. Its two readers, `EscalationResume` (`run --resume`) and `TakeDecisionResume`
(`take`), print for `TransitionStopped` the transition-stopped report: the rule, the reason, the
limit and the `Signal:` lines a human may give at that stage; for `DecisionNeeded` they print the
question and its options as today. *Alternative rejected:* reuse `AttemptsExhausted`. Its report promises a stage's rounds
and findings, which is another history.

**D12. A gate records the pending signal.** At a `manual` stage a passing round's signal is
recorded with the round and the position stays at the gate. The approval write applies it (row
21). A return from a gate reads the reply through the one decision builder, so a reply is recorded
as a decision, `Supersedes: #<n>` works there, and a signal line routes (rows 21 to 23). This
takes up NG8 of `add-decision-arbiter`, whose pickup condition this change meets. It reverses the
note of 2026-12-19 of `model-task-run-aggregate` (archived `design.md:79-91`), which refused every
reply at a gate with `RunRefusal.REPLY_AT_GATE` because a gate asked no question, and keeps that
note's ground: the admission of a reply at a gate is decided in `TaskRun.returnWithReply`, in
`:domain`, and `ResumeDecisionGuard` follows it, so `run --resume --decision` at a gate is read and
no longer a usage error. The stable scenarios "A reply at a gate is refused"
(`pipeline/stage-engine`) and "Decision without a question is a usage error" (`cli/manual-run`)
are narrowed by this change's MODIFIED blocks. On `take`, a gate parks as `CHECKPOINT`, and
today only `TakeDecisionResume.resume` collects a reply, for an `ESCALATION` park. The return of a
`CHECKPOINT` park therefore collects the decisions posted after the last ack in
`TakeLoadedBranchRoutes.resumeAtGate`, through `order.tracker().collectDecisions`. With a reply,
the approval commit carrying the last reply lands first, through
`ResumeMechanics.approveCheckpoint`, and the "acting on decision" ack follows it, through
`DecisionAck.appendThenAcknowledge` as on the `ESCALATION` path (`TakeDecisionResume.ackAndResume`):
the decision is durable on the branch before its acknowledge ("Kill-safe ordering of tracker write
sequences" of `tracker/github-tracker`), and the ack still precedes any stage run. With no reply
the approval is bare, as today. A reply the task run refuses (row 23) keeps the one refusal
mapping of `model-task-run-aggregate`: the write throws the `Refused(RunRefusal.REPLY_AT_GATE)`
answer through `LifecycleRefusal.of`, unchanged, as a `ResumedWriteRefusedException` naming the
recorded `paused` outcome, so `approveCheckpoint` still never returns `Refused`. The one WARN
naming the line is written by `CheckpointApproval`, the one owner of the approval both media and
both commands pass, when it sees that exception for an approval that carried a reply, before it
rethrows, as the branch writer writes the WARN of a refused approval before it throws. On `take`
the exception is raised inside the intent of `DecisionAck.appendThenAcknowledge`, so no ack
posts; `resumeAtGate` catches it and parks the task again as `CHECKPOINT` through
`order.tracker().park`, with a report naming the line, as `TakeDecisionResume` re-parks a
question still open: no commit, no stage, and the next reply the human posts is the last one
collected. On `run --resume --decision` the resume router (`GitResumeRunner`,
`ContainerResumeRunner`) catches it, prints the line and that nothing was written, and exits 2 as
for a usage error. `resumeAtGate` already holds the order, so its signature is unchanged (NG10).
The stable requirement "Escalation parks and exits" of `tracker/tracker-take` approves every
returned checkpoint, so this change narrows its scenario "Returned checkpoint is approved before
the run continues" and adds the re-park of row 23 in a MODIFIED block. Its requirement "Decision
consumption always leaves an ack" covers the ack as written, and its scenario "The routing of a
returned park reads the park reason from its one owner" concerns the kinds of escalation, which a
gate is not. *Alternative rejected:* a target field on the gate
position. The position would then carry a fact about a
signal, and the status contract's position tokens would change.

**D13. The target stage is told why it runs.** The one briefing renderer gains a section for a
visit opened by a signal: the signal, the source, the stage it came from, the decision text when
the source was the arbiter or a human, and the findings. The engine copies the entry reason of
the current visit into `StageExecutor.Request` as a value of its own; the renderer reads that
value and nothing else of the visit. The
rework preamble that tests "attempt greater than zero" is unchanged for retries within a visit.
*Alternative rejected:* the stage's instructions tell it to look for a report file. A file from an
earlier visit is still on the branch (crash-consistency item 13).

**D14. Alternative zero.** Delete the mechanism: what is left is the park for a human on every
wrong plan, at the measured cost of a 13-hour median wait per question, and a fix stage with no
second review. Delete only the limits: what is left is an unbounded loop. Delete only the load
checks: what is left is a dead end found during a task. Nothing here is produced per run that
could be prepared once; the graph checks run once per law load.

**D15. Sync surfaces.**
- The answer kinds are spelled in `AnswerKind`, the answer JSON schema and `ClaudeAnswerSchema`.
  They share no declaration today. This change adds a constant to all three, so it declares them:
  `WireVocabularyRoundTripSpec` already iterates the enum, and a new spec asserts that the schema's
  enumeration and the Claude schema's kinds equal the enum's words. One owner is not possible: the
  JSON schema is a published resource of the contract module.
- `KitCase` ↔ the stand-in `steps/executor-run.sh` (registry row "the thirteen case names"): a
  fourteenth case `signal` is added at both ends and the row is edited.
- `EscalationReportDto` and the status `EscalationDto` (registry row of the stop and verdict
  words covers stops, not these): the new kind is added to both through `EscalationKind`, whose
  owner spec already binds them.
- `GitAttemptPersistence` ↔ `EnvironmentAttemptPersistence`, `GitTaskRepository` ↔
  `GitObjectsTaskRepository`: both ends write the state a transition computed, through one mapper.
  No mirrored edit.
- The approval is `RunCommand.Approve`, applied in `CheckpointApproval.approve`, which has four
  call paths. Reading the reply at a gate is added once, in `CheckpointApproval.approve` and, on
  its gate branch only, `CheckpointApproval.continuePause` (its legacy `paused` branch, which no
  gate holds, is unchanged). The mirrored edit is the reply argument at all four callers, in one
  task: `GitResumeContinuation` ↔ `ContainerResumeOutcomes` (the `run --resume` pair, through
  `continuePause`) and `HostResumeMechanics` ↔ `ContainerResumeMechanics` (the `take` pair,
  through the port method `ResumeMechanics.approveCheckpoint`). On `take` the reply passed there
  is collected at the `CHECKPOINT` return in `TakeLoadedBranchRoutes.resumeAtGate` and
  acknowledged after the approval commit lands, through `DecisionAck.appendThenAcknowledge`; a
  refused reply (row 23) arrives as the `ResumedWriteRefusedException` the write throws, is
  acknowledged never and parks the task again as `CHECKPOINT` (D12); on `run --resume` it is the
  `--decision` text, and the same exception ends the run with exit 2 in both resume routers.
- New parallel implementation: none.

**D16. Single-owner mechanisms.**

| Owner | Value (type) | Requires | Consumers | Old way removed | Enforced by |
|---|---|---|---|---|---|
| `Advancement`, position on a signal | a chosen position or a refusal (sealed type) | the pipeline definition, the counts | the pass transition of `TaskState` and `TaskRun.handle` | none: no other code chooses a position after `model-task-run-aggregate` | `PositionOwnerBoundarySpec` of that change, unchanged |
| `TaskState`, transition counts | counts (value type) | none | `Advancement`; the state mapper; the status mapper; the escalation report | none (new) | the counts have no public constructor outside `TaskState` and the mapper; `TransitionCountIdentitySpec` on a real origin asserts a recovered transition counts once |
| `SignalLine`, a human's signal | a parsed line (sealed: names, mistyped, absent) | none | `DecisionBuilder.answering`, the one builder every reply passes | none (new) | `DecisionOwnerSpec` already bans a second builder; the spec gains a ban on the literal `Signal:` outside `SignalLine` |
| The consult's option list | options with their origin (gnome or law) | the stage definition | `DecisionTransition` (the consult request); `DecisionNeededRender` (the park report); the consult result mapping | none (new) | the consult request takes the typed list, never a `List<String>` |
| `FindingFingerprint` | fingerprint (value type) | none | the no-progress check in `Advancement`; the briefing renderer | none (new) | the type's one factory method |
| `TransitionGraphRule`, the law's graph | config errors | the pipeline definition | `PipelineValidator` | the positional test of `ArtifactGraphRule`; the "every directory is in the list" test of `StageConsistency` becomes "in the main line or in `side:`" | `PipelineValidatorRulesSpec` lists the rules the validator runs |
| The briefing's entry section | rendered text | the entry reason the engine copies into `StageExecutor.Request` | `ExecutorPromptBuilder` through `BriefingSections` (the judge and decision prompts render only the task goal and the decisions) | none (new) | the one briefing renderer (`BriefingSections`) is the only reader of the request's entry reason |

**D17. Deferrals of archived proposals.**
- `add-stage-engine` NG5 (no backtracking) and design D6 (no directives): reversed and amended,
  proposal NG7 and D9.
- `add-decision-arbiter` NG8 (no veto at a checkpoint): taken up, D12.
- `model-task-run-aggregate`, the note of 2026-12-19 on a reply at a gate, and the stable
  scenarios "A reply at a gate is refused" (`pipeline/stage-engine`, requirement "A returned task
  continues by one rule") and "Decision without a question is a usage error" (`cli/manual-run`,
  requirement "Resume invocation"): narrowed by D12, through this change's MODIFIED blocks of both
  requirements; with them the stable scenario "Returned checkpoint is approved before the run
  continues" (`tracker/tracker-take`, requirement "Escalation parks and exits"), narrowed by D12
  through this change's MODIFIED block of that requirement.
- `add-decision-arbiter` NG4 (the human protocol changes only by `Supersedes:`): amended by D9.
- `make-checkpoint-gate-durable` Q1 (approval keyed by stage name, "revisit with
  `add-stage-iteration`"): met here, since a gate stage can now be entered twice. The approval
  names the gate and is refused away from it, as today; the visit number on the state makes two
  gates of one stage distinct records. No change to the approval's key.
- `make-checkpoint-gate-durable` NG6 (the trace path): re-deferred. A re-entered stage reads no
  trace at the tip. Condition restated: the change that adds a reader of a round trace at the tip.
- `extract-agent-round-runner` NG13 (a decision request with fewer than two options): not met.
  The `signal` answer is another kind and carries no options.
- `harden-verification-integrity` NG4 (baseline comparisons): partly met by D10, for findings of a
  signal only. Baselines of check findings stay deferred under that proposal.
- `harden-verification-integrity` NG11: kept (proposal NG8).
- `fix-untruthful-operator-reports` NG11 (the stop and verdict words): not met; no stop or result
  word is added.

**D18. Texts outside the branch's reach.** Two rule files need a sentence each, and the operator
applies them after the merge (`rule-edits.md`):
- `.claude/rules/stage-description.md`, item 8 "Advancement": add "A stage may also declare
  transition rules: on a named signal the task goes to the rule's target in place of the exit
  (capability `pipeline/stage-transitions`)."
- `.claude/rules/crash-consistency.md`, item 13: add to the list of identities "the visit number:
  minted at each visit-opening commit".
The branch verifies in their place: the capability spec and `TaskStateVisitSpec`.

**D19. Glossary text.** `docs/glossary.md` gains, in its "Pipeline" context:
- **Signal**: a name from a closed set the law declares, by which a stage, the arbiter or a human
  says how a stage ended. *Not:* a stage name; *not:* an engine event.
- **Transition rule**: one line of the law: a stage, a signal, the sources allowed to give it, the
  target stage, a limit. *Never:* route, edge.
- **Signal transition**: a change of position by a transition rule. *Not:* an **advancement**,
  which takes the stage's exit.
- **Signal source**: who gave a signal: `stage`, `arbiter` or `human`.
- **Side stage**: a stage off the main line, entered only by a transition rule.
- **Exit**: where a pass with no signal leads: the next stage of the main line, a side stage's
  declared stage, or the end.
- **Rule limit**, **task limit**: how many signal transitions one rule, and the task, may take
  between two human acts. **Lifetime count**: the total for the task, never reset.
- **Pending signal**: the signal of a round that passed at a gate, applied by the approval.
- **Entry reason**: what a visit opened by a signal records for the stage it reaches.
- **Finding fingerprint**: the factory's stable name for a finding across firings of a rule.

**D20. A breaking bump of the plugin API.** `:gnomish-plugin-api` publishes `:domain`, and
`japicmpApiGate` compares it with `compat-baseline/`. This change adds components to public records
(`TaskState`, `StageDefinition`, `PipelineDefinition`, `StageExecutor.Request`, `RunCommand`
variants) and widens `RunChange.StillAsked`, which removes their current constructors. By the
module's policy (`gnomish-plugin-api/build.gradle`: pre-1.0, a breaking change is a MINOR bump),
the change takes the next MINOR version, regenerates `compat-baseline/` with
`updateApiCompatibilityBaseline` and adds the row to `gnomish-plugin-api/README.md`, "Versioning",
in one task before the root `check`. *Alternative rejected:* none; the gate admits no other way.

## Risks / Trade-offs

- Review loops may not converge → the rule limit, the task limit and D10 bound them; the operator
  guide tells authors to block only on findings that break something written down.
- Twelve places switch over answer kinds → every one is listed in task 5.2 and compiled against a
  sealed type, so a missed arm fails compilation.
- A forward jump can skip a stage the team meant to keep → D3 reports only what is provably
  broken; the guide shows the rendered graph.
- The change is large → the cut line in `proposal.md`, "Impact".

## Migration Plan

A law with no `on:`, `side:` or `optional:` loads as before. A state file with no counts reads as
zero counts. A previous-release instance that picks up a task with a pending signal at a gate
ignores the field and approves to the stage's exit; the operator guide says to upgrade every
instance before a pipeline declares a rule.

**Requirement map.** D1: FR1. D2: FR2. D3: FR3. D4: FR4. D5: FR5, FR17. D6: FR7, FR8. D7: FR6,
NFR-R1, NFR-R2. D8: FR9. D9: FR10. D10: FR13, FR14. D11: FR7. D12: FR11. D13: FR12.
