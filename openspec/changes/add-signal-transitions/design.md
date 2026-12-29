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
| Entity         | Stage visit: its opening may now be `signalled`, carrying the reason. A visit opened `resumed` or `decided` keeps the reason of the visit before it (D13). |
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

*Amended during task 5.3a.* A signal name has one grammar: lowercase letters, digits and hyphens,
the first character a letter or a digit, at most 64 characters. *Verified facts.* The load check
tested `goto`, `by` and `option` and never the key (`P/StructuralValidation.java:189-209`), and
`Signal` checked nothing, so `on: {"": ...}` loaded. Such a rule failed only when the request was
built, because `roleInputs.signals` refuses a blank name. A name with a space at an end or with a
line break loaded too, and no human could ever give it, because `SignalLine` drops the whitespace
around the line (D9). *Decision.* `SignalGrammar`, beside the record `Signal`, owns the grammar, and the record's
constructor asks it, so the rule is decided in `:domain`. The load check asks it too and reports a located error
before the mapper builds one. *Rationale:* every source the law allows must be able to give every
declared name, as one word of a reply line, as one value of a closed enumeration and as one field
path of an error. A closed grammar can be widened later without breaking a pipeline, and a loose
one cannot be narrowed. *Alternative zero:* no check. The rule then fails in the middle of a task
with an exception that names no file. *Alternative rejected:* refuse only a blank name, a space at
an end and a line break. Two names that differ in letter case or in an inner space would then
stand at one stage, and a human's typing mistake would give the other signal.

**D2. A general `goto`, checked for structure and never for intent.** A target may be any stage,
earlier, later or a side stage. `pipeline.yaml` keeps `stages:` as the main line and gains
`side:`, a list of stages entered by a rule or by the exit of another side stage, never by the pass of a main-line stage; a side stage declares `exit:`, the stage a pass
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
verdict. A `signal` answer to a `verdict` or a `decision` request is an answer of another kind, as
a `verdict` answer to a consult already is: the check resolves as cannot-verify and the consult
classifies as cannot-decide. The `pipeline/decision-arbiter` capability owns the consult's
classification, and its rule "another answer kind" covers the new kind unchanged. The arbiter
gives a signal only by choosing an option of a rule (D8).

**D6. Two limits and a lifetime count.** `TaskState` holds, per rule and for the task, the number
of signalled transitions since the last human act, and a lifetime total. Defaults: rule 5, task
15, from `autonomy.transitionRuleLimit` and `autonomy.transitionTaskLimit` in `config.yaml`; a
rule's `limit` overrides the first. A transition that would exceed either is not taken: the task
parks with the report kind `TransitionStopped` (D11). A human reply, a bare return and an approval
set both working counts to zero and leave the lifetime total. An arbiter's decision resets
nothing. *Rationale:* the rule limit stops one loop; the task limit stops several loops taking
turns. *Alternative rejected:* one budget of steps for the run (LangGraph's recursion limit). It
cannot say which loop ran away.

*Amended during task 7.6: the return of an aborted task resets nothing.* The working counts are
set to zero by the human acts that open a visit: a reply (`decided`, or `signalled` by a human),
a bare return of an escalation (`resumed`) and an approval (`approved`). A task whose recorded
outcome is an abort continues in the same visit (the stable scenario "A bare return of an abort
keeps the state" of `pipeline/stage-engine`), so its return resets neither the attempts nor the
counts. *Verified facts.* Below the abort fuse the factory itself returns the task to ready
(`A/app/AbortHandler.java`), and at the fuse it parks the task in the tracker only. The branch
records `Aborted` in both cases, so the task run cannot tell a human's return from the factory's
own (`D/engine/TaskRun.java`, `returnWithoutReply`). *Cost.* A human who repaired the environment
has said nothing about a loop of transitions. A limit that was nearly spent before the abort
stops the task one park earlier than after a reset would, as `TransitionStopped`, which a reply
clears. *Alternatives rejected.* Resetting on every return of an abort lets the factory's own
retries clear the limit, so a loop that also fails on infrastructure may never stop. Recording
on the branch that a human returned the fuse's park is right in both cases, but it adds a
recorded fact with a kill window of its own for a bounded and visible cost. It is deferred as
NG14.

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

*Amended during task 7.2.* Four cases the first text left open, each verified in the code.

- *A rule for the arbiter needs an arbiter.* A stage with no `decisions:` section never consults
  (`DecisionTransition` asks nobody when the section is absent), so a rule whose `by` lists
  `arbiter` could never fire there by that source. It is a load error at `on.<signal>.by`, a pure
  rule in `D/pipeline` beside `StageSignalExecutorRule`, by the reasoning of D24: what cannot fire
  is refused at load. The hint says to declare `decisions:` or to remove `arbiter` from `by`.
- *An option text names one rule.* Two rules of one stage with the same `option` would make a
  choice of that text name two signals. The second is a load error at `on.<signal>.option`. Two
  texts are the same when their console forms are equal, which is the form a choice is compared in.
- *A gnome's option that reads as a rule's option.* The text stands in the list once, as the law's,
  and a choice of it gives the rule's signal. `ConsultOptions` is the one place that says which
  option a chosen text names, and it looks among the law's options first. The consult result
  mapping asks it and compares nothing itself. When every option of the gnome repeats one rule's
  option, dropping the repeats would leave a single option, and a decision request holds at least
  two. The repeats then stay in the list, and the choice still gives the signal. A chosen
  text stays ambiguous, and the consult is "cannot decide", only where no rule resolves it: a
  record read back with two equal texts of the law, which a load now refuses, and two texts of
  the gnome that differ and share one console form.
  *Alternatives rejected:* a choice that matches both origins is "cannot decide". It parks the
  task for a human over a choice the law already resolves, and it contradicts the requirement
  that a chosen rule's option gives the signal. A list of one option would need a second form of
  the request for one rare case.
- *The record.* A recorded decision request carries `lawOptions` beside `options`: each entry is
  the text and the signal it gives. It is written wherever the request is: the round's stop in
  `state.json`, the last escalation and the decision's entry in `task.json`, the stop and the last
  escalation of the status document. A recorded decision and a recorded consult carry `signal`
  when the choice gave one. A writer with none omits both, so a request the law added nothing to
  keeps its bytes.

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

*Amended before task 8.2.* *Verified facts.* The Claude reply schema carried a signal's findings
as a list of texts, the form of a judge's verdict (`AG/claude/ClaudeAnswerSchema.java:128-132`).
`ReplyFindings.result` built each result with no rule and no place, and the signal's level was
always `warning` (`AG/ReplyFindings.java:38`, `AG/claude/ClaudeTransformAnswer.java:76`). So a
stage run by Claude could neither get a fingerprint nor block, and the exit could never fire
there. A `program` executor and an agent that writes its own answer file write whole SARIF and
are not affected. *Decision.* In the Claude reply of a `signal`, and only there, a finding is a
closed object: `rule`, `level` (`error`, `warning` or `note`), `message`, `file` and `symbol`.
All five are required, and an empty `file` or `symbol` says that the finding names none.
`ReplyFindings` maps the object to a SARIF result: the rule identifier, the level, the artifact
URI of the first location and the name of the first logical location. The contract's
`SarifResult` gains that name. The verdict schema of a judge and the transform schema of a stage
with no signal stay byte-identical. The dialect's instruction tells the agent to give one kind of
defect one identifier in every round. *Alternative zero:* keep the list of texts. The rule limit
still bounds the loop, and the no-progress exit silently never fires on the executor the review
stage runs on. *Alternative rejected:* compute the fingerprint from the message when no rule is
named. A model words one defect differently each round, so the fingerprints never meet. *Known
limit:* the exit is as sharp as the identifiers are stable, and the stage's instructions own that.
An identifier that drifts costs nothing but the exit: the rule limit stops the loop as before.

*Amended during task 8.1, after the standard was read (SARIF 2.1.0, Errata 01).* The sentences
above that name fields are replaced by these.

- *The rule.* The standard lets a producer name the rule in `ruleId`, in `rule.id` or in both
  (§3.27.5). The factory reads `ruleId`, and `rule.id` when `ruleId` is absent. A rule that is
  empty or blank counts as absent. A compound identifier such as `CA5350/md5` is compared whole.
- *The symbol.* `name` of a logical location is the last part of a name only, and the standard
  advises `fullyQualifiedName` for fingerprints (§3.33.4, §3.28.1). With `name`, two methods
  `load` of two classes in one file would share a fingerprint and park a task that made
  progress. The factory reads `locations[0].logicalLocations[0].fullyQualifiedName`, and `name`
  of that same logical location when the first is absent. The contract's `SarifResult` holds the
  one value, and the Claude `symbol` is written as `fullyQualifiedName`.
- *The artifact.* `locations[0].physicalLocation.artifactLocation.uri`, with segments `.`
  removed and nothing else changed. A segment `..` is kept, since the standard forbids resolving
  it (§3.10.2). Percent-encoding is compared as written. The Claude instruction asks for the path
  from the repository root with forward slashes, and it is written as given.
- *The computation.* `FindingFingerprint.of` in `:domain` is the one place. It takes the three
  texts and answers a fingerprint, or none when the rule is absent. The fingerprint is the
  SHA-256 of a record that carries a version number of the algorithm and each text with its
  length, so that `a` with `bc` and `ab` with `c` differ. A later algorithm takes a new version
  number, and fingerprints of the two versions never meet: across such an upgrade the exit
  counts from new.
- *The carrier.* *Verified fact:* `SarifResultReading.toDomain` drops the rule and joins the
  artifact with the line into one text, and `VerdictAnswer.Result` holds the level and the
  finding only (`A/app/port/check/SarifResultReading.java`, `D/engine/VerdictAnswer.java`). So
  no executor's result reached `:domain` with what a fingerprint needs, and the sentence above
  that a `program` executor is not affected was true of the answer file only. `toDomain` is the
  one mapping from a SARIF result to the domain. It hands the three texts to
  `FindingFingerprint.of`, and `VerdictAnswer.Result` carries the fingerprint, or none. The
  three texts do not travel further as a group. *Alternative rejected:* carry the rule, the
  artifact and the symbol on the result and compute later. Three values would pass together
  through every signature between the mapping and the check, and a reader could compute a
  second fingerprint its own way. Taking the artifact from `Finding.location` is wrong, since
  that text carries the line.
- *Counting.* One fingerprint carried twice by one firing counts once, and it blocks when any of
  its results is at level `error`.
- *An agent that writes its own answer file* is told what a finding of a signal owes: the rule,
  the level, the file and the symbol, and one rule identifier for one kind of defect in every
  round (`AG/runner/AnswerForm.java`). Without it such an agent may never name a rule, and the
  exit would silently never fire for it.
- *Known limits, stated in the description of the answer schema's findings.* `uriBaseId`, an
  artifact named by `index` only, the tool's name and every location after the first are not
  read. `partialFingerprints` is not read, though the standard's appendix B advises it: a tool
  may put a hash of the source text there, and then an edit of the line that fixes nothing
  would change the fingerprint and the exit would not fire. A result with no `level` reads as
  `warning`. The standard takes the level of the rule's configuration in the tool first, which
  the factory does not read, so a program that wants the exit writes `level` itself.

*Amended during task 9.1: what the exit counts, and what it reports.*

- *The series is derived, not stored.* The firings of a rule since the last human act are the
  visits in `transitions.sinceHumanAct` that the rule opened, each with its findings. The exit
  reads the last two of them and the findings of the firing in hand. So no count per
  fingerprint is recorded, and the reset of the counts resets the series with them.
- *A firing with no findings breaks the series.* A firing a decision of the arbiter gave carries
  no findings, so no fingerprint is carried by each of three firings that include it.
- *No progress is named first.* When the third firing also meets a spent limit, the report's
  reason is no progress. It names the defect, which tells the human more than a number does.
  A reply of the human resets the counts in either case.
- *Three is a constant of the domain*, held by `Advancement`. It is no setting of the law: a
  rule's limit already bounds the loop, and a second number per rule would have to be explained
  to every author of a pipeline.
- *The refused firing is recorded with its findings* (D11 as amended in the same task), since
  the exit cannot be asked again without them.
- *Known limit, deferred as NG16.* Every visit in `transitions.sinceHumanAct` keeps its findings
  whole, though a past firing needs only the fingerprint and the level of each. An answer is
  bounded at 1000 results and 4 MiB and the task limit is 15 by default, so the state file is
  bounded, at tens of megabytes in the worst case.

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

*Kill window, noted in task 6.2.* The round commit lands first and the escalation second, as for
spent attempts. A pickup between the two asks the limit again from the record and the law
(`RefusedTransition`). When the law's limit was raised in that window, the refusal no longer
holds, and the pickup runs the stage once more in place of taking the recorded signal's
transition. The cost is one round, nothing is lost, and a raised attempt limit behaves the same.
*Alternative rejected:* take the old signal's transition under the changed law. It would be a
second path into a transition, beside the one a passing round opens.

*Amended during task 7.2: the same window for a decision (row 18).* A refused signal of a passed
round is read back from the round itself. A refused signal of a decision has no such record: the
round stopped with a question, and the decision alone does not say that a limit refused it. So
the decision's commit records the fact: `refusedTransition` in `state.json`, the rule and the
source, written by `TaskState.refusing`. `RefusedTransition` is its one reader. A pickup that
finds the decision's commit and no park raises the same escalation, and neither asks the arbiter
again nor records the decision twice. The next recorded round and every transition that opens a
visit remove the field. The status document does not show it, because the escalation that follows
it shows the stop.

When the law's limit was raised in that window, the refusal no longer holds. The stage runs once
more with the recorded decision, and the transition is not taken. The gnome then reads a decision
that asks for a transition it cannot make itself. It can give the signal, when the rule allows
`stage`, or ask again, and the arbiter's same choice is then followed under the raised limit. The
cost is one round and at most one consult, and nothing is lost. The window needs a kill between
two commits of one step and a law edit before the pickup. *Alternative rejected:* the pickup
takes the transition from the recorded refusal. That is the second path into a transition this
decision already refused for row 14, now entered from a field instead of from a round.

*Amended during task 9.1: the refusal of a round's signal is recorded too (row 14).* Until this
task a refused signal of a passed round was read back by inference: the last round gave a signal
and the visit did not change. That was enough for a limit, whose inputs are the recorded counts.
It is not enough for the no-progress exit, which also needs the findings of the refused firing.
A refused firing opens no visit, and the round keeps only the signal's name, so those findings
were in no record. Verified in the code: the `Refused` branch of `TaskState.signalledPass` drops
the findings, `AttemptRecord` holds `Optional<Signal>`, and both `VerdictTransition` and
`EnginePreflight` read the refusal from the recorded state. So the exit could not fire even on
the live path.

So row 14 writes `refusedTransition` in the round's own commit, as row 18 writes it in the
decision's, and the field gains the findings the signal carried: the rule, the source and the
findings, empty for a decision. `RefusedTransition.unfollowed` reads that one field, and the
inference from the last round is deleted. The fact is recorded and no longer deduced
(`domain-driven-design.md`). No commit is added, and the same commits remove the field. The
limit and the exit are still asked again of `Advancement` at a pickup, with the recorded
findings, under the law of the run that asks. The field was never released, so no state file
needs migration.

`TransitionStopped` gains the findings that carry the repeated fingerprints, an empty list for
the two limit reasons. For no progress its `limit` is three, the number of firings in a row.

*Alternatives rejected.* Keep the findings beside the signal in the round record: every followed
transition would then hold them twice, in the round and in the visit, and every reader of the
round history would load them. Record nothing and hand the findings to the escalation in memory:
a pickup after the round's commit would see no refusal and run the stage again, and the live
path and the pickup would reach one answer by two routes (`crash-consistency.md`, item 14).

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
*Amended before task 7.7.* The entry reason answers "why does the task stand at this stage", so it
lives as long as the position. A visit opened `resumed` or `decided` stays at the stage of the
visit before it and keeps that visit's entry reason. A visit opened `started`, `advanced` or
`approved` carries none, and a visit opened `signalled` carries its own. `StageVisit.next` is the
one place that decides it, and the record's constructor refuses a reason on the three openings
that change the position. Without this the most common case loses the reason: `review` sends the
task to `implement` with two findings, the attempts of `implement` run out, a human returns the
task, and the new visit would start with neither the signal nor the findings. Readers that mean
"a signal opened this visit" test the opening: `RecordedRuleCheck` and the status line of the
visit's opening. *Alternative zero:* the reason stays with the signalled visit alone, and after
any return or decision at the stage the gnome is told only the human's or the arbiter's text.
*Alternative rejected:* a field of the task state beside the visit, set and cleared with the
position. It is the same fact with a second place to keep in step with the visit.
*Amended during task 7.7: the visit records which decision gave the signal.* *Verified facts.* The
entry reason holds the rule and the source only (`D/engine/EntryReason.java`). A decision whose
signal was followed and one whose signal a limit refused are appended to one list in the same way
(`D/engine/TaskRun.java`, `followed` and `stopped`), and a rule may lead back to its own stage.
So "the last decision at this stage with this signal" may be a refused one. Example: at `build`
the arbiter gives `needs-revision` with rationale A and the transition is taken, the next round
asks again, the arbiter gives the same signal with rationale B and the limit refuses it, and a
human replies "go on". The briefing owes A, and the search returns B without a word.
*Decision.* `StageVisit` gains `decision`, the number of the decision that gave the signal,
counted from one in the task's decision list, as `Supersedes: #n` counts. The constructor
requires it exactly when the visit carries a reason whose source is `arbiter` or `human`.
`TaskRun.followed` is the one writer: it appends the decision and opens the visit with that
decision's number, in the commit D7 already names, so no kill window is added. `StageVisit.next`
keeps the number with the reason. The entry reason itself stays the rule and the source, because
`Advancement`, `RefusedTransition` and `RecordedRuleCheck` build one where no decision was taken.
One reading in `:domain` joins the visit with the task's full decision list and answers what
the stage is told: the reason, and for the decision one of three cases, which are no decision
(the source is `stage`), the decision with its number, or the number of the later decision that
overruled it (`DecisionsInScope.supersededBy`). The engine puts that answer into
`StageExecutor.Request`, and the renderer prints it and looks nothing up. The reading takes the
decision from the full list and not through the scope filter, since a decision of scope `stage`
taken at the stage the task left would never reach the stage it opened. The filter still owns
the briefing's Decisions section. An overruled decision is not printed: the section says which
decision overruled it, and that one is in the Decisions section by its own scope. The Decisions
section prints no numbers today, so the gnome cannot match the number it is given to a line
there. Numbering that section changes the briefing of every stage and of the judge, and it is
deferred as NG15. The text is
printed inside the renderer's fence for text the factory did not write. A number that names no
decision cannot be written, since both files land in one commit. The reading refuses such a
record with an error that names the visit and the number, and guesses nothing. No state file
without the number is supported: no released factory wrote a signalled visit. A pending signal's
source is always `stage`, since a decision's signal is followed in the commit that records the
decision and never waits at a gate. `PendingSignal` refuses another source, and a state file
that holds one is a located read error. Without this an edited file would let an approval open a
visit that owes the number of a decision nobody recorded.
*Alternatives rejected.* The search by stage and signal: wrong in the example above, in
silence. A copy of the decision's text in the entry reason: the text is stored twice and the
copies can part. A mark on the decision that its signal was followed: the reader still infers
which followed decision opened this visit. *Alternative zero:* no decision text in the entry
section. FR12 promises it, and a decision of scope `stage` would then reach the target stage
nowhere.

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
- `KitCase` ↔ the stand-in `steps/executor-run.sh` (the registry row of the case names): the
  case `signal` is added at both ends, which makes fifteen cases, and the row is edited.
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
| `Advancement`, position on a signal | a chosen position or a refusal (sealed type) | the pipeline definition, the counts | the pass transition of `TaskState`; `TaskRun.handle`; `D/engine/RefusedTransition`, which reads `refusedTransition` from the recorded state and asks the limit and the no-progress exit again; the pass transition of `TaskState` writes the field in the round's commit (row 14) and `TaskState.refusing` in the decision's (row 18); `VerdictTransition` asks after the round commit, `DecisionTransition` after the decision's, and `EnginePreflight.atStage` at a pickup | none: no other code chooses a position after `model-task-run-aggregate` | `PositionOwnerBoundarySpec` of that change, unchanged |
| `TaskState`, transition counts | counts (value type) | none | `Advancement`; the state mapper; the status mapper; the escalation report | none (new) | the counts have no public constructor outside `TaskState` and the mapper; `TransitionCountIdentitySpec` on a real origin asserts a recovered transition counts once |
| `SignalLine`, a human's signal | a parsed line (sealed: names, mistyped, absent) | none | `DecisionBuilder.answering`, the one builder every reply passes | none (new) | `DecisionOwnerSpec` already bans a second builder; the spec gains a ban on the literal `Signal:` outside `SignalLine` |
| The consult's option list | options with their origin (gnome or law) | the stage definition | `DecisionTransition` (the consult request); `DecisionNeededRender` (the park report); the consult result mapping, which asks the list which option a chosen text names; the prompts that show the list (`DecisionPromptBuilder`, `BriefingSections`); the records that carry it (`ConsultRound`, `DecisionBuilder`); the reports that repeat the request (`DecisionCapReached`, `StopEscalation`); `RecordedRuleCheck`; the state and status mappers | none (new) | the consult request takes the typed list, never a `List<String>`; `ConsultOptionOwnerSpec` in `:bootstrap` asserts that every consumer takes the typed list and that no other code compares a chosen text with an option |
| `FindingFingerprint` | fingerprint (value type) | none | `SarifResultReading.toDomain` (the one caller of `FindingFingerprint.of`); `VerdictAnswer.Result` (carries the answer); the no-progress check in `Advancement`; the briefing renderer | none (new) | the type's one factory method; sweep `grep -rn "ruleId\|fullyQualifiedName" --include='*.java'` outside `executor-contract` and `SarifResultReading`: no other reader of the three texts; `ProjectIdentityDerivationGateSpec` in `:bootstrap` lists the type as the one digest beside `ProjectIdentity`, so a second place that hashes fails the build |
| `ReplyFindings`, a Claude reply's findings as SARIF | SARIF results | none | `JudgeVerdictExtractor` (texts of a verdict); `ClaudeTransformAnswer` (objects of a signal) | none | `ClaudeAnswerSchema` holds the two forms; `ClaudeSignalFindingsSpec` asserts that a signal's finding reaches `FindingFingerprint` with its rule and place |
| `TransitionGraphRule`, the law's graph | config errors | the pipeline definition | `PipelineValidator` | the positional test of `ArtifactGraphRule`; the "every directory is in the list" test of `StageConsistency` becomes "in the main line or in `side:`" | `PipelineValidatorRulesSpec` lists the rules the validator runs |
| The briefing's entry section | rendered text | the entry reason the engine copies into `StageExecutor.Request` | `ExecutorPromptBuilder` through `BriefingSections` (the judge and decision prompts render only the task goal and the decisions) | none (new) | the one briefing renderer (`BriefingSections`) is the only reader of the request's entry reason |
| `Advancement.afterApproval`, where an approval leads | a position, or "the pending signal's rule is gone" (sealed type) | the pipeline definition, the gate's stage, the pending signal | `TaskState.approved` (row 21); `TransitionStanding` | the direct call of `Advancement.afterGate` in `TaskState.approved` | `PositionOwnerBoundarySpec`, extended: `afterGate` has no caller outside `Advancement` |
| `TransitionStanding`, the counts against the law | the standing (value type): per counted rule its count and its limit or "gone", the task count and limit, the lifetime total, at a gate the pending signal and where an approval leads | the task state, the pipeline definition | `StatusReport.build`, and through it the status JSON, the status text and the tracker report's head | none (new) | `PositionOwnerBoundarySpec`, extended: `transitionLimits(` and `ruleLimitFor(` are spelled only under `D/engine`, `D/pipeline` and the pipeline loader |
| `StatusLawReading`, the law a status is read against | a reading (sealed: of the run, at a commit, not read with its reason) | the task's pinned base, the clone | `StatusReport.build`; its producers, all of them: `StatusCommand` (at a commit, or not read), and with the form "of the run" `TakePauseExit`, `TakeFinishReport`, `RunnerOutcomeLoop` and `CompletedResume` | none (new) | `StatusReport.build` takes the reading, never a nullable definition; `StatusLawReadingSpec` pins the three forms |
| `EnvelopePaths.answerFile`, the place of a round's answer in a branch mode | a path under the envelope, named by stage, attempt and round token | the open round's key and token | the host git-mode round (`G/MidRoundPushRounds`) and the container round (`G/SandboxRoundEnvironmentSource`) name it to the agent; `HostRoundBoundary` and the container's admission permit it as the one gnome-writable path of the round; `SnapshotTipCheck` reads it at the register for a resume | the host git-mode answer path in the scratch area under `java.io.tmpdir`; the `UNVERIFIABLE` close of a signalled host round in `SnapshottingStageExecutor` | `AdmissionRule.hostRound` takes the round's key and token, so no host boundary is built without the path; `SignalledRoundResumeSpec` runs one kill on both media |
| `RoundStaging`, a round's working copy past the ignore rules | three operations: stage everything with the state directory forced, tell whether anything is left over with the ignored files of the state directory counted, drop those leftovers | none | staging: `G/WorktreeSnapshot`, `G/GitAttemptPersistence`, `G/WorktreeSalvage`, `G/GitTaskRepository`, and `G/InBoxSnapshot` and `G/EnvironmentSalvage` through the owner's script fragment; the question of leftovers: `G/WorktreeSalvage` and `G/EnvironmentSalvage`; dropping: `G/WorktreeSalvage` and `G/WorktreeResync`. The box's round commit is built from objects over its own index and stages nothing. Exemption: `G/EnvelopeRestore` runs its own status over the state directory, because it needs the list of changed paths and not a yes or a no | `git add -A` at each site | `RoundStagingOwnerSpec` scans every production source set but the test fixtures, bans the spelling outside the owner and pins the list of consumers; `SignalledRoundResumeSpec` with an ignore rule over the state directory |
| `StageSignals.of(stage, SignalSource.STAGE)`, the signals a stage may give | a list of names from the frozen law | the stage's definition | `roleInputs.signals` of the `transform` request, built where the request is built; through the request: `ClaudeAnswerSchema` (the enumeration), the file-answer instruction, a `program` executor; `SignalAdmission` judges the answer against the same call | none (new) | `ClaudeAnswerSchema` reads the request and takes no other argument; `ClaudeSignalSchemaSpec`; the kit case `signal` |
| `SignalGrammar`, the grammar of a signal name | a name that every source can give | none | the record `Signal`, whose constructor asks it; the load check `P/StructuralValidation.checkTransitionRules` (asks before the mapper builds); `P/StageDefinitionMapper`; the state readers `StateJsonMapper`, `StateVisitMapper`, `TaskEscalationMapper`; `SignalLine` and `SignalAdmission` through the law's names | none (new) | the record's constructor refuses any other name; `SignalSpec`; sweep `grep -rnE "new Signal\(|Signal::new"` |
| `Capability.SIGNALS`, an executor can give a signal | a word of the describe; for `command`, one statement in `BuiltInExecutors` that its describe maps | none | `ConformanceKit` (the case `signal` applies); `DescribeAgreement` (a rule `by: stage` on a program needs it); the load rule in `D/pipeline` (a rule `by: stage` on a `command` stage is refused) | none (new) | `DescribeAgreementSpec`; the spec of the load rule; `ExecutorRegistryEntrySpec` pins the describe of `command` and of `claude` to the statement; the kit's own spec over `command` and the stand-in; the round-trip spec of `Capability` over `values()` |
| `RecordedRuleCheck.missing`, whether a recorded signal still has its rule and a gate still has its stage | a pipeline mismatch naming the stage and the signal, or the stale stage of a gate, or nothing | the pipeline definition, the recorded state | `EnginePreflight.admit` (before any port is called); `TaskRun` (an approval of such a gate, with a reply that gives no signal or with none, answers `RunChange.Mismatched` and writes nothing); `CheckpointApproval` (only the text of a refused reply, which names the gone rule); `TakeLoadedBranchRoutes.resumeAtGate` (on a return with no reply such a gate owes no checkpoint park; whether a reply is read is asked of `TaskRun.parkedAtGate`) | none (new) | the rule is looked up by `Advancement.holds` alone; `GoneRulePreflightSpec`; `RunResumeGoneRuleSpec` on both media |
| `StageVisit.next`, which visit carries an entry reason | the next visit, with the reason kept for `resumed` and `decided` and dropped otherwise | none | every visit-opening transition of `TaskState`; the state readers `StateVisitMapper` and `StateJsonMapper` build through the record's constructor, which refuses a reason on `started`, `advanced` and `approved` and a missing one on `signalled` | the invariant "a reason exactly when `signalled`" | the record's constructor; `StageVisitSpec` over the six openings; `StageVisit.openedBySignal` is the one test of "a signal opened this visit", asked by `RecordedRuleCheck`, `TransitionEvents.taken` and `TaskState.visitOpenedByDecision`; sweep `grep -rn "visit().reason()"`: the readers that take the kept reason are the briefing request and the status (`StandingLines`, `StandingMapper`), which shows the reason beside the opening as recorded |
| `StageVisit.decision`, which decision gave the signal that sent the task to the stage | the decision's number; the entry answer of the one domain reading (no decision, the decision, or the number of the decision that overruled it) | the task's decision list | `TaskRun.followed` (the one writer; rows 17, 19 and 22); `StageVisit.next` (keeps it with the reason); `EntryReading.of` in `:domain` (the one reading, which answers an `EntryExplanation` whose decision part is an `EntryDecision`: not given, standing or overruled); the engine's `StageExecutor.Request` (the component `entryExplanation`, required by every constructor); `EntrySection` of the briefing (prints the answer; the readers are pinned by `DecisionOwnerSpec`) | none (new) | the record's constructor (a number exactly when the reason's source is `arbiter` or `human`; the rules stand in `StageVisitChecks`, inside the mutation scope); `PendingSignal`'s constructor (the source is `stage`); `StateVisitMapper` and `StateJsonMapper` build through them; the identity spec `VisitDecisionFlowSpec` in `:bootstrap`, on the host and in a container; the spec of the reading with a refused later decision of the same signal; sweep `grep -rn "signal()" adapters/agent/src/main --include='*.java'`: no renderer searches the decision list by signal |
| `Tracker.collectDecisions`, which comment is a reply | the human comments after the first park that follows the last decision ack | the adapter's own park and ack records | `TakeCheckpointReturn` and `TakeDecisionResume` (the reply of a return); `AnsweredTipRedrive` and `DecisionAck` (compare with a recorded decision) | the read from the start of the thread when no ack exists | the port contract suite, run against the in-memory adapter and the GitHub adapter; sweep `grep -rn "postedAt" A/app`: no caller compares a reply's time |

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
- **Side stage**: a stage off the main line, entered by a transition rule or by the exit of
  another side stage, never by the pass of a main-line stage.
- **Exit**: where a pass with no signal leads: the next stage of the main line, a side stage's
  declared stage, or the end.
- **Rule limit**, **task limit**: how many signal transitions one rule, and the task, may take
  between two human acts. **Lifetime count**: the total for the task, never reset.
- **Pending signal**: the signal of a round that passed at a gate, applied by the approval.
- **Entry reason**: what a visit opened by a signal records for the stage it reaches, kept by the later visits at that stage until the task leaves it.
- **Finding fingerprint**: the factory's stable name for a finding across firings of a rule.
- **Transition standing**: a task's transition counts read against the limits of a law, and at a
  gate the stage an approval leads to. It is a reading for a report. *Not:* a record: nothing of
  it is written to the task branch.

**D20. A breaking bump of the plugin API.** `:gnomish-plugin-api` publishes `:domain`, and
`japicmpApiGate` compares it with `compat-baseline/`. This change adds components to public records
(`TaskState`, `AttemptRecord`, `StageExecutor.Request`, `VerdictAnswer.Result`, `RunCommand`
variants) and widens `RunChange.StillAsked`, which removes their current constructors.
*Corrected in task 12.3:* `StageDefinition` and `PipelineDefinition` gained components too and
keep their old constructors, so for a plugin they are additions. The row of version 0.23.0 in
the module's README lists every change. By the
module's policy (`gnomish-plugin-api/build.gradle`: pre-1.0, a breaking change is a MINOR bump),
the change takes the next MINOR version, regenerates `compat-baseline/` with
`updateApiCompatibilityBaseline` and adds the row to `gnomish-plugin-api/README.md`, "Versioning",
in one task before the root `check`. *Alternative rejected:* none; the gate admits no other way.

**D21. The status reads the record for facts and the law for limits.** Driven by FR16 and UX4.
Task 4.3 found that two scenarios of the status delta need values only the law holds: the limit a
count is shown against, and the stage an approval of a gate leads to. Verified in the code on
2026-12-26:

- `StatusCommand` holds no `PipelineSource` (`A/app/StatusCommand.java:76`), `BranchStateReader`
  builds the report from `task.json` and `state.json` alone (`G/BranchStateReader.java:125-136`),
  and `StatusReport.build` takes no definition (`A/status/StatusReport.java:118`).
- A returned task is not frozen to the law it started with. The stable requirement "Configuration binds in two tiers" of `pipeline/pipeline-config` binds its stages, instructions and
  the rest of `config.yaml` from the current tip of the ref it is pinned to (NG5 keeps it so).
- The code keeps half of that promise. A resume opens the law's files at the pinned ref's tip
  (`A/app/ResumeLawBinding.java`, `A/app/ManualResumeLawBinding.java`), and runs the engine under
  the definition its command loaded at startup: the default branch for `take` and `serve`
  (`A/app/TakeCommand.java:114-116`, `A/app/TakeEngineExecution.java:124`,
  `A/app/HostResumeMechanics.java:66-67`, `A/app/ContainerResumeMechanics.java:60-61`), the
  working tree for `run --resume` (`bootstrap/.../app/ManualRunDrive.java:80-90`). Only the two
  fresh claims call `TakeOrder.withDefinition`. This is NG4 of `introduce-take-order` and the open
  question "Resume rebinding of the definition" of `add-pipeline-routing`; see NG12.
- The state records the counts and the pending signal, and no limit and no target
  (`D/engine/TransitionCounts.java`, `D/engine/PendingSignal.java`). Only the stopped transition
  records a limit, as a fact of the refusal (`D/engine/TransitionStoppedReport.java`).
- Where an approval leads is decided at the approval, by the law bound to that pickup (row 21,
  FR15). No record can hold it.
- Two views already load the law: `board` and `dashboard` (`A/app/port/pipeline/PipelineSource.java`).
- The finish and checkpoint tracker reports are built by `TrackerReport.of` over the same report
  model, in `A/app/TakeFinishReport.java:106` and `A/app/TakePauseExit.java:125`, and both callers
  hold the run's definition.

The class of the question is "a report shows a recorded count beside a value of the law". Its
instances: the transition limits (this decision), the approval's stage (this decision) and the
attempt limit, which `make-run-headless` withdrew from the status because nothing filled it
(proposal NG11).

The decision has four parts.

1. *The record owns the facts.* The visit, the counts, the lifetime total and the pending signal
   come from `TaskState`, as every other field of the report does.
2. *The domain owns the reading.* `TransitionStanding.of(state, definition)` in `D/engine` answers
   what the counts stand at against a law. It takes each limit from `TransitionLimits` and the
   approval's stage from `Advancement.afterApproval`, the same function `TaskState.approved` takes
   its position from. The status never calls `ruleLimitFor` or chooses a position itself. A counted
   rule the law no longer holds is a case of the answer ("gone"), and so is a pending signal whose
   rule is gone, which is the state FR15 parks at the approval.
3. *The law reaches the report as a value.* `StatusReport.build` takes a `StatusLawReading`, a
   sealed type with three forms: the law of the run that reports, the law read at a commit
   (`gnomish status`), and not read, with the reason. A running command reports under the
   definition its engine ran with, so its report states what that run enforced: `TakePauseExit`
   and `TakeFinishReport` (the tracker reports), `RunnerOutcomeLoop` (the summary of a finished
   `run`) and `CompletedResume` (the summary of a task found already complete).
   `build` stays a pure function and performs no read.
4. *`gnomish status` reads the law as a manual resume would.* `StatusCommand` gains the
   `PipelineSource`. `BranchStateResult.Found` carries the task's pinned base, read at the
   registered commit with the record. The command binds through `ManualResumeLawBinding.of` and
   `PipelineSource.bindTaskTier`, with no fetch. A ref that resolves nowhere, a law that fails to
   load and an I/O fault each give the "not read" form with a one-line reason. The command's exit
   code does not change, and no WARN is logged: the report's own line is the trace.

*What the limit means.* `gnomish status` shows the limit of the law at the commit it names. A
`take` fetches the pinned ref first and may bind a newer law, so the commit is printed beside the
limits and carried in the JSON. A report of a running command names no commit: it prints no law
line, and its `law` renders as
`{"type":"ofRun"}`, which no `gnomish status` document carries. *Known divergence.* Until NG12 is
taken up, a returned task whose base is not the default branch is run under the default branch's
definition, while `gnomish status` reads the pinned ref as the stable spec says a resume does.
For such a task the two may show different limits and a different stage after an approval. The
status is not bent to the defect: it would have to read a definition chosen by whichever command
resumes the task next, which no reader can know. The operator guide names the case (task 10.2). *Forms.* JSON, additive under contract v1: `currentStage.visit` with
`number`, `opening` and, for a `signalled` visit, `rule` and `source`; a top-level `law`, placed
before `transitions`, which is `{"type":"atCommit","commit":…}` or `{"type":"notRead","reason":…}`,
and `{"type":"ofRun"}` in a running command's report; a top-level `transitions`, omitted when the
lifetime total is zero, with `rules` (each `stage`, `signal`, `count` and `limit`), `task`
(`count`, `limit`) and `lifetime`; a top-level `pendingSignal`, omitted when none, with `signal`,
`source` and `approvalLeadsTo`. The `law` section is omitted only when the document carries neither
`transitions` nor `pendingSignal`, because then no value of the document was read from the law. A
`limit` is `{"type":"known","value":n}`, `{"type":"unknown"}` or `{"type":"ruleGone"}`.
`approvalLeadsTo` is a position, `{"type":"unknown"}` or `{"type":"ruleGone"}`. Text: a visit
line; one law line, `law at <commit>` or `law not read: <reason>`, printed under the same
condition as the JSON section and absent from a running command's report; a block "transitions
since the last human act" with one line per rule as `<stage>/<signal>: <count> of <limit>`, a
`task:` line and a `lifetime:` line; and at a gate a line naming the pending signal and the stage
an approval leads to. An unknown limit prints `<count> (limit unknown)`, and the law line gives
the reason.

*Amended during task 4.4.* The first form kept `law` inside `transitions` and the commit in the
heading of the transition block. A task that waits at its first gate has a pending signal and no
transition. Its document then carried `approvalLeadsTo` read from the law and named no commit, and
with an unreadable law it marked the stage unknown and gave no reason. The reading belongs to the
report, since two sections take values from it, so it is a section of its own.

*Rationale:* the limits and the approval's stage are values of the law, and the law of a returned
task moves. A copy in the record would be a second owner of them. The record keeps what happened,
and the law says what is allowed next. This is the split of observed state and declared policy
that Kubernetes keeps between `status` and `spec`, joined by the reader. *Alternative zero:* show
the counts with no limit and the signal with no stage. The operator then learns a limit only from
the report of a stopped transition, and reads the stage manifest by hand before approving a gate.
*Alternative rejected:* record the limits in force and the gate's target in `state.json`. The
shown limit goes stale when the base moves, D12 already refused a target in the record, and FR15
decides the target at the approval. *Alternative rejected:* record with each transition the limit
it was judged against, as a workflow history records a retry policy. It is true as history, but
it answers "what was allowed then", and it cannot give the approval's stage. *Alternative
rejected:* narrow the delta to counts alone. It removes a promise of UX4 to make the code pass
(`spec-mismatch.md`). *Lock scope:* none; the read happens on the command's own thread.
*Crash consistency:* nothing is written.

**D22. A host round's answer file lives in the envelope.** Driven by FR5 and NFR-R1. Found in
task 5.2. *Verified facts.* A container round's answer file lives in the working copy at
`EnvelopePaths.answerFile`, rides the snapshot commit, and a resume reads it at the register
(`G/SnapshotTipCheck.java:142-171`), so a signal survives a kill. A host git-mode round's answer
file lives in the environment's scratch area (`AG/HostRoundEnvironmentSource.java:121-145`,
passed on unchanged by `G/MidRoundPushRounds.java:160`), so its snapshot holds no answer. Task 5.2
therefore closed a signalled host round as `UNVERIFIABLE`
(`G/SnapshottingStageExecutor.java:112-121`). A pending check's commit lands only on a
`VERIFIABLE` snapshot (`G/PendingWrite.java:74-89`), so a signalled host round whose verify chain
holds a polled check is refused on every run, and a kill before the round commit costs a second
run of the round. The stable requirement "The answer file is named by the round that wrote it" of
`executor/agent-executor` and the glossary entry "Answer file" already say that in a branch mode
the file lives under the envelope, and host git mode is a branch mode. The code is the one that
differs. Until now the difference was harmless: a host decision request is not verified, so no
snapshot and no resume read it.

*Decision.* In host git mode the round's answer path is `EnvelopePaths.answerFile(key, token)`,
relative to the worktree, as in a box. The in-place mode keeps its scratch path. The host round
boundary permits that one path under the state directory in both of its halves, the committed
range and the uncommitted edits, as the container's snapshot admission does; any other change
under the state directory stays a violation. A signalled host round closes `VERIFIABLE` like any
verifiable round, and the special case of task 5.2 is removed. Nothing new removes the file: a
round commit carries it, as in a box, and the outcome-clearing writes and the terminal cleanup
already drop the `decisions/` subtree on the worktree medium (`G/ConsumedRequestRemoval.stage`).
Liveness stays judged by the round token, never by presence.

*Kill windows of a signalled host round.* (1) After the agent's exit, before the snapshot: no
snapshot is registered, and the round is run again or salvaged as today. (2) After the snapshot,
before a pending commit or the round commit: the tip is the shape "interrupted verification", the
resume reads the answer at the register and verifies without a second agent run. (3) After a
pending commit: the same shape over the pending chain, whose tree is the snapshot's with only
`state.json` replaced. (4) After the round commit: rows 13 and 15, D7. No new shape and no new
recovery owner.

*Rationale:* one place and one reader of a round's answer for both media. The two media are a
declared pair, and a rule that holds on one end only is where they drift
(`manual-sync-pairs.md`). *Alternative zero:* keep the `UNVERIFIABLE` close. A signal with a
polled check never works on a host, and a kill costs a round. *Alternatives rejected:* refuse the
combination at load, because the host and the box would then accept different laws. The factory
copies the answer into the tree at the snapshot, because the snapshot step holds the engine's
result and not the file, and a second writer of the path would need its own parse and write.
Close `VERIFIABLE` without the answer, because a resume would read a pass and lose the signal.

*Amended during task 5.5.* *Verified facts.* Every staging of a round is `git add -A`: the host
snapshot, the host round commit, the host salvage, the lifecycle commit and the box snapshot
(`G/WorktreeSnapshot.java:79`, `G/GitAttemptPersistence.java:139`, `G/WorktreeSalvage.java:114`,
`G/GitTaskRepository.java:313`, `G/InBoxSnapshot.java:48`). `git add -A` skips an untracked path
that an ignore rule covers and says nothing. The answer file is new in every round, so a rule
over `.gnomish-task/` keeps it out of the snapshot. The read at the register then finds no
answer, and a resume or a polled check continues the round as completed with no signal. The rule
may come from the project, from the gnome's own edit of `.gitignore` in the round, or from the
operator's global ignore file. A box had the same defect for a decision request before this
change. *Decision.* Ignore rules never apply to the envelope. One owner stages a round's working
copy: it stages everything as today and then stages the state directory by force when it exists.
Every site that staged with `git add -A` goes through it, on the host as a call and in a box as
the one script fragment the owner gives. The boundary judges what was staged as before, so a
stray file that a rule used to hide is now a violation. The same owner tells what a round left
over and drops it, the ignored files of the state directory included. Without that, the ignored
answer file of an interrupted round stayed in the host's working copy and the next round was
refused at the boundary. *Alternative zero:* keep `git add -A`.
The signal is lost without a word after a kill and under a polled check, against NFR-R1.
*Alternative rejected:* refuse a round whose answer path is ignored. It is loud, and it stops
projects that run today for a rule they may not own.

**D23. The request names the signals a stage may give.** Driven by FR5, FR17 and NFR-S1. Found in
task 5.3. *Verified facts.* `ClaudeAnswerSchema.of(ExecutorRequest)` builds the schema from the
request alone (`AG/claude/ClaudeAnswerSchema.java:93-100`). `RoleInputs` carries instructions,
criteria, a question, options and protected changes, and no signal. A `program` executor and an
agent that writes its own answer file read nothing but the request. D5 said that the dialect
renders the names and did not say how they reach it.

*Decision.* `roleInputs` gains the optional `signals`, a list of names, on a `transform` request
only. It is `StageSignals.of(stage, SignalSource.STAGE)`, put where the request is built. An empty
list is not written and an absent one reads as empty, as `protectedChanges` does, so a request of
a pipeline with no rule stays byte-identical. The Claude answer schema takes its enumeration from
this field and offers no `signal` answer when the field is empty. The instruction of a file-answer
dialect names the `signal` form and the allowed names when the field is non-empty, and stays as it
is otherwise. The kit case `signal` sends the field with one name and expects that name back. The
engine still judges the answer through `SignalAdmission`: the field is a hint to the executor and
never the judge, so an executor that ignores it gains nothing.

*Rationale:* the request is the one channel of the contract, and options of a decision already
travel in it. *Alternative zero:* name the signals in the stage's instructions. No closed
enumeration exists then, NFR-S1 is unmet, and a wrong name costs an attempt. *Alternative
rejected:* hand the list to the dialect beside the request. A program and a file-answer agent
never learn it, and a second channel stands beside the contract.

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

**D24. An executor declares that it can give a signal.** Driven by FR5 and FR17. Found in task
5.4. *Verified facts.* The `command` built-in declares `transform` and never writes an answer
(`AG/command/CommandRoundReport.java:75`), and its capability promises that it passes the kit.
`Capability` held four words and none for an answer kind
(`C/Capability.java:16-22`). The kit already treats a `pending` case as not applicable when
`poll` is not declared (`B/conformance/ConformanceKit.java:110`). A stage on `command` with a
rule `by: [stage]` loaded, and the rule could never fire. A reader ignores an unknown capability
word, so a new word breaks no older factory.

*Decision.* The describe gains the capability `signals`: the executor can answer a `transform`
request with a `signal` answer. The Claude dialect declares it, and `command` does not. The kit
case `signal` is strict for an executor that declares it and not applicable for one that does
not. The describe preflight (`A/describe/DescribeAgreement`, beside the test of the `transform`
role) refuses a stage that holds a rule `by: stage` and names a program without the
capability, with a located error naming the executor, the stage and the rule. A built-in is
judged at the load of the law, as its roles are (`D/pipeline/ExecutorRoleRule`): the preflight
describes only the programs a law declares, and it does not run at all for a law that declares
none (*amended during task 5.4a*). `BuiltInExecutors` states once that `command` gives no
signal. A load rule in `:domain` reads that statement and refuses a `command` stage that holds a
rule `by: stage`, at `on.<signal>.by` of the manifest, and the built-in's own describe maps the
same statement. An `agent-cli` stage resolves to `claude`, which declares the capability. So each
executor has one judge, the error of a built-in comes before a task is claimed, and `doctor`
shows it. The capability gates the law and never the answer:
`SignalAdmission` reads no capability. A program that gives signals and does not declare the
word is refused by the preflight as soon as its stage holds such a rule, so its answer never
reaches the admission undeclared.

*Rationale:* one fact, "this executor can give a signal", has two readers, the kit and the law's
preflight, and the describe is where an executor states such facts. *Alternative zero:* no kit
case. FR17 is unmet and nothing tests that a candidate reads `roleInputs.signals`. *Alternatives
rejected:* count a missing answer as a pass, which reports a pass for a duty never done; count it
as a failure, which breaks the promise of `command` and refuses correct programs; count it as
not applicable with no declaration, which gives the same report to an executor that forgot the
signal and leaves the dead rule on `command`. Hand the describes of the built-ins to the
preflight, so that one check judges every executor: the preflight would have to run with no
declared executor and without opening an environment, the built-ins' answers would have to stay
out of the pinned versions, and the error would show only when a task is taken.

**D25. A law that changed under a recorded task parks the run, in `run` as in `take`.** Driven by
FR15. Found in task 6.4. *Verified facts.* A pickup may find that the law no longer matches the
record in three ways: the recorded stage left the pipeline, an executor's version differs from the
task's pin, or the rule of a recorded signal is gone. The engine answers each with
`Escalated(PipelineMismatch)` before any port is called (`D/engine/EnginePreflight.java`). `take`
parks such a task with the reason `INFRA`. `gnomish run` treated the same outcome as an internal
error with exit code 1 (`A/app/RunnerOutcomeLoop.java`, `A/app/EscalationResume.java`), because
the stable requirement "Outcome loop with in-process resume" of `cli/manual-run` called it
unreachable in-process. That premise is false. An operator who edits the law between two runs
reaches it by `run --resume`, and `RunResumeGoneRuleSpec` shows it on the host and in a container.
A task that `take` parked as a mismatch could also never be resumed by `run`, even after the fix,
because `EscalationResume` refused the recorded report whatever the law said.

*Decision.* `run` handles a mismatch as any other escalation, for all three causes.

- The outcome is rendered with the return-path line, recorded on the task branch as a park in git
  mode, and the process exits 10. The two refusals are removed, and with them the two rows of
  `EscalationClassificationBoundarySpec` that let those files tell the kind apart.
- A return is the bare return the task run already admits. `TaskRun.replyRequired` answers false
  for a mismatch, so `RunCommand.ReturnWithoutReply` clears the outcome and the engine judges the
  law again. The return is a human act like any other bare return (D6; row 10 of
  `model-task-run-aggregate`): it opens a visit `resumed`, sets the attempts and the working
  counts to zero and keeps the lifetime total. The position does not move.
- What the engine then finds depends on the cause. A stale stage, a differing executor version
  and a pending signal at a gate do not depend on the visit, so a law that still does not match
  parks the task again with the same report. A gone rule at a stage does depend on it: only a
  visit opened `signalled` rests on its rule, and the visit the return opened was opened by a
  human. So the stage runs. The human who returned the task under the law as it stands has said
  that the stage is to run, and this is also the only exit for an operator who removed the rule
  on purpose, since at a stage `take` reads no reply on an `INFRA` park.
- A `--decision` with the return of a mismatch at a stage is recorded as on any escalation that
  asks no question.
- At a gate whose pending signal lost its rule, a reply whose first line is a signal the law gives
  a human at that stage is followed (row 22). The reply replaces the pending signal, so the gone
  rule decides nothing any more and no mismatch is raised. A human need not repair the law for a
  decision already taken. The task run decides this, in `TaskRun.returnWithReply`: row 22 is
  tried before the rule of the pending signal is asked for, and the application never tests
  whether a reply carries a signal.
- At such a gate a reply with no signal line, and an approval with no reply, write nothing and
  the task parks as the mismatch. On `take` the reply stays in the tracker unacknowledged and the
  return that follows the fix collects it. On `run` the output says after the report that the
  `--decision` was not recorded and is to be given again.
- On `take` the reply at a gate is collected on a return from either park: the checkpoint park,
  and the mismatch park of that gate. A human who reads the mismatch report answers that report,
  so a reply read only after a checkpoint park would be followed only when the law changed
  between the park and the return. The mismatch report of a gate therefore shows the `Signal:`
  lines a human may give at that stage. `TakeLoadedBranchRoutes.resumeAtGate` collects the reply
  in both cases and hands it to the task run, which decides as above. A return with no reply
  goes to the engine as before. *Amended during task 7.5a.*
- On `take` a reply at such a gate whose first line begins with the word `signal` and gives no
  signal a human may give there is refused as at any gate (row 23): nothing is recorded and
  nothing is acknowledged. The task is parked again with the reason `INFRA`, as the mismatch, and
  not as a checkpoint. A checkpoint park would promise that a plain reply approves the gate, and
  at this gate no plain reply can. The report names the refused line, the gone rule and the
  `Signal:` lines of the stage. When the rule of the pending signal is in place, the same refusal
  parks the task as a checkpoint, as before. `TakeCheckpointReturn` takes the reason from the
  mismatch the refusal carries and decides nothing itself. *Amended during task 7.5a.*
- A gate whose stage left the pipeline is a mismatch whatever the reply says, since the law has
  no rule for a stage it does not declare. `RecordedRuleCheck.missing` judges it too, so the
  approval is never asked to open such a gate and `take` parks it as a mismatch, not as a
  checkpoint nobody could approve.
- A second park of an unchanged mismatch at a gate is the same task run, so the write answers
  "unchanged" and no commit lands.

*Kill windows.* The park is one commit. A kill before it leaves the branch as the pickup found it,
and the next pickup reproduces the mismatch and records the park it owed. A kill after the bare
return's commit and before the engine's judgement leaves the interrupted-run shape, which a pickup
continues from the recorded position.

*What the next step rests on* (`D/engine/RecordedRuleCheck.java`). At a gate only the pending
signal counts. A stage that passed and waits at a gate with no pending signal is approved even
when the rule that opened its visit is gone. That rule decides nothing any more, and the park
would have no exit but restoring a rule nobody follows. At a stage the signal that opened the
current visit counts, and so does a signal a limit refused. The test is the visit's opening,
`signalled`, and never the presence of an entry reason, which a later visit at the same stage
keeps (D13 as amended). The visit answers it itself: `StageVisit.openedBySignal` gives the reason
exactly when the opening is `signalled`, and the three readers that mean "a signal opened this
visit" ask it: this check, `TransitionEvents.taken`, which would otherwise report a bare return
as a second transition, and `TaskState.visitOpenedByDecision`, which would otherwise count a
visit a bare return opened as opened by a decision. A rule that is there but no longer allows the
source that gave the signal is gone. A rule that is there with another target is not gone: the
approval follows the target the law names at the approval, since no record holds a target (D21).

*Alternative zero:* keep exit code 1 and write nothing. No wrong step is taken, but an ordinary
act of a human is reported as a fault of the tool, the park FR15 promises is not on the branch,
and a mismatch that `take` recorded stalls under `run` for good. *Alternatives rejected:* record
the park and keep the refusal of its return, which is a permanent stall; handle only the gone rule
this way, which gives one event, a law changed under a recorded task, two outcomes in one command.
*Amended during task 6.4a.* The first text said that a return moves neither the position nor the
counts and that every mismatch repeats under an unchanged law. That contradicted D6 and the code
of the return (`D/engine/TaskState.java`, `resumed()`). *Alternative rejected:* a return of a
mismatch that keeps the visit and the counts. It would be an exception to FR8, and a gone rule at
a stage would then park for good on `take` until the rule is restored, which is the stall this
decision refuses at a passed gate.

**D26. A reply cannot precede the factory's question.** Driven by FR10 and FR11. Found in task
7.5. *Verified facts.* `collectDecisions` returns the human comments posted after the last
decision ack, and with no ack it returns every human comment from the start of the thread
(`GithubDecisions.collectDecisions`; the in-memory adapter keeps the same rule). Until this
change only the return of an escalation read replies. D12 makes the return of a gate read them
too (`TakeCheckpointReturn`), and it takes the last one. So a comment written before the factory
ever turned to a human, "this looks like a duplicate of #90", is recorded as the human's
decision when the gate is approved with no reply. A first line that reads as a signal line
refuses the approval or moves the task. `TakeDecisionResume` has had the same defect since
`add-tracker-port`: a bare return of an escalation takes an old comment for the answer, and the
gnome's question is not asked again. `AnsweredTipRedrive` and `DecisionAck` only compare what
they collect with a decision already recorded, and write nothing of their own.

*Decision.* The port owns the rule. `collectDecisions` returns the human comments posted after
the first park that follows the last decision ack, or after the first park of the task when no
ack exists. A task that was never parked has no reply. Every adapter writes its parks itself, so
it can find that park without a new record: the GitHub adapter reads its `park` marker, and the
in-memory adapter counts replies from its first park. The callers do not change, and none of
them compares times.

The first park is the anchor, not the last one. A reply the factory refused (row 23) and a reply
a mismatch at a gate left unacknowledged (D25) are followed by a second park. They must still be
collected by the next return, and they stand before that second park.

*Alternative zero:* read no reply at a gate. FR10 and rows 21 to 23 then do not work on `take`.
*Alternatives rejected:* the last park as the anchor. A bare return after a refused reply would
then approve the gate, and the unacknowledged reply of D25 would be lost. A filter by time in the
callers. It is a second owner of "which comment is a reply", and it would have three copies.
Describing the behaviour in the operator guide. A comment of a stranger stays recorded as a
decision without a word.

*What is left.* A bare approval writes no ack. A comment posted while the next stage runs
therefore stands after the first park and is collected at the next return. Closing that needs a
new tracker record, "the return with no reply was taken". The proposal defers it (NG13).

**Requirement map.** D1: FR1. D2: FR2. D3: FR3. D4: FR4. D5: FR5, FR17. D6: FR7, FR8. D7: FR6,
NFR-R1, NFR-R2. D8: FR9. D9: FR10. D10: FR13, FR14. D11: FR7. D12: FR11. D13: FR12. D21: FR16. D22: FR5, NFR-R1. D23: FR5, FR17, NFR-S1. D24: FR5, FR17. D25: FR15. D26: FR10, FR11.
