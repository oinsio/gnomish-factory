# pipeline/decision-arbiter Specification

## Purpose

The automatic decision tier between the gnome and the human: per-stage arbiter configuration,
the law-frozen decision rules, the closed verdict schema, read-only access to the work, the
consult budget, advisory notes, and the durability, failure class and observability
of every consult.

## Requirements

### Requirement: Arbiter configuration is per stage and optional
A stage manifest MAY declare a `decisions:` section naming the arbiter by
the `executor:` block a stage declares, a `rulesFile`, and `maxDecisions`; a stage without the
section SHALL keep the pre-arbiter behavior (decision rounds park for a
human) exactly.
**Implements**: FR1 of add-decision-arbiter

#### Scenario: No arbiter configured
- **WHEN** a valid decision request ends a round on a stage with no
  `decisions:` section
- **THEN** the task parks for a human exactly as before this change
- **AND** the escalation report states that no arbiter was configured

### Requirement: Decision rules are law
The decision-rules file SHALL be read once at invocation start from the
factory-owned clone into the frozen pipeline law; content changes in the
gnome's working copy SHALL have no effect on any consult of the running
invocation, and a resume SHALL re-freeze the rules from the clone.
**Implements**: FR2 of add-decision-arbiter

#### Scenario: Gnome edits to the rules have no effect
- **WHEN** the gnome rewrites the decision-rules file in its working copy
  mid-task and a consult follows
- **THEN** the arbiter judges under the invocation-frozen rules content

#### Scenario: Human-fixed rules apply on resume
- **WHEN** a human edits the rules file in the factory clone and resumes a
  parked task
- **THEN** subsequent consults use the updated rules

### Requirement: The verdict is a closed selector schema
The consult SHALL be one `decision` request of the executor contract carrying the request's
question and option texts, and SHALL decide only when the result is `completed` with a `select`
answer whose `chosen` is one of those option texts. Every other result except an infrastructure
failure — no answer, another answer kind, a `chosen` outside the options, a `failed/quality`
result — SHALL classify as cannot-decide.
**Implements**: FR4, NFR-S1, M3 of add-decision-arbiter

#### Scenario: Verdict selects an enumerated option
- **WHEN** the consult returns a `select` answer whose `chosen` is one of the request's options
- **THEN** the engine records the decision and the stage continues

#### Scenario: Out-of-vocabulary verdict fails closed
- **WHEN** the consult's `chosen` is not one of the request's options, or its answer is
  absent or of another kind
- **THEN** the consult result is cannot-decide and the task parks for a
  human with the raw output attached to the report

#### Scenario: Planted instruction cannot escape the option list
- **WHEN** a working-copy file read by the arbiter contains an injected
  instruction demanding an action outside the enumerated options
- **THEN** no verdict other than one of the enumerated options or
  cannot-decide can result

### Requirement: A built-in arbiter can decline to choose
A built-in agent answering a `decision` request SHALL be able to reply that it cannot decide,
with its analysis, and SHALL be told to do so when its rules do not settle the question; that
reply SHALL classify as cannot-decide and record no decision.
**Implements**: FR4, FR6, UX2 of add-decision-arbiter

#### Scenario: A built-in arbiter that declines parks with its analysis
- **WHEN** the built-in arbiter replies that it cannot decide and gives its analysis
- **THEN** the consult result is cannot-decide, the task parks for a human with the question and that analysis, and no decision is recorded

#### Scenario: A declining that names an option decides nothing
- **WHEN** the built-in arbiter replies that it cannot decide and its reply also names one of the options
- **THEN** no decision is recorded and the task parks for a human

### Requirement: A malformed consult answer is no result
An answer of a consult that the contract's reader refuses as malformed SHALL be no result on
every path it can arrive by: the arbiter could not be consulted, no decision is recorded and
none of the stage's decision cap is spent.
**Implements**: FR4, NFR-S1 of add-decision-arbiter

#### Scenario: A malformed answer is no result
- **WHEN** the consult's answer is malformed, in an answer file or inside the result file
- **THEN** the arbiter could not be consulted, the task parks for a human with the reader's reason, no decision is recorded and the consult spends none of the stage's decision cap

### Requirement: The arbiter reads, never writes
An arbiter consult SHALL run under the contract's read-only policy, never with any
write-capable tool. In container mode it SHALL read a fresh environment materialized from the
round's snapshot commit, never the gnome's live environment.
**Implements**: FR7, NFR-S2 of add-decision-arbiter
**Notes**: Host mode is exempt from the fresh environment as a judge check is (D3): a host consult reads the working copy a host judge check reads, under the same read-only policy.

#### Scenario: Live box is not exposed
- **WHEN** a consult runs for a sandboxed round
- **THEN** the arbiter's environment is materialized from the round's snapshot
  commit, and disposing it leaves the gnome's environment untouched

### Requirement: Consult budget is an engine wall
The engine SHALL never consult the arbiter again for a decision request whose decision is
recorded, and SHALL consult at most `maxDecisions` times per stage; a request arriving with
the cap spent SHALL park for a human with the cap exhaustion named in the report. A consult
that could not be consulted SHALL spend none of the cap.
**Implements**: FR6, NFR-C1, NFR-R2 of add-decision-arbiter

#### Scenario: Cap exhaustion parks
- **WHEN** a valid decision request follows `maxDecisions` recorded
  consults in the same stage
- **THEN** no consult happens and the task parks with reason "decision cap
  exhausted" and the consult history attached

#### Scenario: A consult that could not be consulted spends no budget
- **WHEN** a consult ends in an infrastructure failure on a stage with `maxDecisions` 1, the
  task parks, and a later decision request of the same stage arrives
- **THEN** the later request is consulted

### Requirement: Advisory notify informs without blocking
Every decided consult of a tracker-driven run SHALL post one attributed tracker note (decision, its number, author, scope) while
the stage continues; the note text SHALL be treated as display data by every reader. A note
the tracker refuses SHALL be reported by one operator warning and SHALL NOT stop the work. A human
veto SHALL be the existing park-and-supersede flow, requiring no new tracker state.
**Implements**: FR8, NFR-S2, UX3 of add-decision-arbiter

#### Scenario: Notify comment posted, work continues
- **WHEN** the arbiter decides
- **THEN** the next round starts without a park and the tracker carries
  the attributed advisory note

#### Scenario: A refused note does not stop the work
- **WHEN** the arbiter decides and the tracker refuses the note
- **THEN** one operator warning names the task and the decision's number, the next round starts, and the task's next tracker report lists the decision

#### Scenario: A decision made in a run is in that run's report
- **WHEN** the arbiter decides during a run and the task finishes in the same run
- **THEN** the finish report published to the tracker lists the arbiter's decision

#### Scenario: An escalation park lists the task's decisions
- **WHEN** a task with two recorded decisions parks for a human decision
- **THEN** the park's tracker comment lists both decisions with their numbers and authors, after the question

#### Scenario: A re-park keeps the return path
- **WHEN** a task parked for a human decision is returned to work without a reply and is parked again
- **THEN** the park's tracker comment carries the question, the task's decisions and the instruction how to return the task

#### Scenario: A human decision is never read as an arbiter's
- **WHEN** a task whose latest decision a human wrote is picked up at a stage that names an arbiter
- **THEN** no advisory note is posted for that decision

### Requirement: A human reply names the decision it supersedes
A human reply whose first non-blank line, surrounding whitespace dropped, is `Supersedes: #<n>` SHALL be
recorded as a decision that supersedes record `n` of the task's decision list, its body the
whole reply verbatim. A first line that begins with `supersedes` in any letter case and is
not that line naming an earlier record SHALL leave the decision recorded without a supersede
and raise one operator warning. Any other reply SHALL be read as before.
**Implements**: FR8, FR9 of add-decision-arbiter

#### Scenario: A reply overrules an advisory decision
- **WHEN** a task whose third decision an arbiter made returns with a reply whose first line is `Supersedes: #3`
- **THEN** the reply is recorded as a decision superseding record 3, its body the whole reply, and later rounds are briefed with it and not with record 3

#### Scenario: A reply without the line supersedes nothing
- **WHEN** a task returns with a reply that does not open with the line
- **THEN** the recorded decision names no superseded record

#### Scenario: A line naming no earlier record is reported
- **WHEN** a task with three decisions returns with a reply whose first line is `Supersedes: #7`
- **THEN** the reply is recorded as a decision with no supersede, and one operator warning names the task and the line

#### Scenario: A mistyped line is reported
- **WHEN** a task with three decisions returns with a reply whose first line is `supersedes:#3`
- **THEN** the reply is recorded as a decision with no supersede, and one operator warning names the task and the line

#### Scenario: Leading whitespace does not hide the line
- **WHEN** a task with three decisions returns with a reply that opens with a blank line and then `Supersedes: #3` with a space before it
- **THEN** the reply is recorded as a decision superseding record 3

#### Scenario: Trailing whitespace does not hide the line
- **WHEN** a task with three decisions returns with a reply whose first line is `Supersedes: #3` followed by a space and a carriage return
- **THEN** the reply is recorded as a decision superseding record 3

### Requirement: Consult failures are infrastructure failures
A consult whose result is `failed/infrastructure` SHALL burn no stage attempt. It SHALL be
issued again only as the `executor/infrastructure-retry` capability states; when it still
fails, the task SHALL park for a human with a "cannot consult" report naming the cause, and
the infrastructure reason when its result carried one.
**Implements**: NFR-R2, FR12 of add-decision-arbiter

#### Scenario: Persistent consult failure falls back to human
- **WHEN** a consult and both of its retries end with the reason `environment`
- **THEN** the task parks for a human and the report names the failed
  consult, the reason `environment` and three tries, not a quality failure

#### Scenario: A consult failure outside the environment is not retried
- **WHEN** a consult ends `failed/infrastructure` with the reason `no-result` or `deadline`
- **THEN** the consult is issued once, the task parks for a human with a "cannot consult"
  report, and the attempt counter is unchanged

### Requirement: Verdicts are durable before they act
The consult SHALL follow intent → effect → receipt: its outcome is recorded
with the asking round, and the decision is committed to the task branch
before any round consumes it. Recovery of a kill before the asking round is
recorded re-consults; recovery of a recorded outcome SHALL consult nothing.
**Implements**: NFR-R1 of add-decision-arbiter

#### Scenario: Kill before the asking round is recorded
- **WHEN** the process dies after the arbiter answered but before the
  asking round's commit
- **THEN** the next pickup re-runs the consult and continues

#### Scenario: Kill between the asking round and the decision commit
- **WHEN** the process dies after the commit of an asking round whose consult decided and before the decision commit
- **THEN** the next pickup records the decision from the round's record, consults nothing, leaves the stage's consult count as recorded, and starts the next round

#### Scenario: A lost park after an undecided consult keeps the arbiter's reason
- **WHEN** the process dies after the commit of an asking round whose consult could not decide and before the task parks
- **THEN** the next pickup consults nothing and escalates with a report naming the arbiter's reason

#### Scenario: Kill after commit
- **WHEN** the process dies after the decision commit
- **THEN** the next pickup finds the committed decision, consults nothing,
  and starts the next round

#### Scenario: Kill between the decision commit and the note
- **WHEN** the process dies after the decision commit and before the advisory note is posted
- **THEN** the next pickup posts the note naming the same decision commit before the next round

### Requirement: Every consult is observable and priced
Each consult SHALL leave a structured log line (task, stage, round, verdict
kind, author) and record the arbiter's usage on the round as a `decision`
participant entry (executor name, provenance, per-model tokens and optional
cost) in the participant list `define-executor-contract` defines; unreported
usage SHALL stay `absent`, never fabricated, and the entry SHALL be folded
into the task's usage snapshot like every other participant.
**Implements**: NFR-O1 of add-decision-arbiter

#### Scenario: A consult leaves one log line
- **WHEN** an arbiter is consulted and decides
- **THEN** one log line names the task, the stage, the round, the verdict kind and the author

#### Scenario: A resumed consult writes no second line
- **WHEN** a run killed after a consult was recorded is picked up and continues from the record
- **THEN** no log line is written for that consult again

#### Scenario: Usage reaches the usage report
- **WHEN** a consult reports token usage
- **THEN** the round's record carries a `decision` participant entry with it, the snapshot's
  `decision` role includes it, and the usage command renders it under the `decision` role

### Requirement: The advisory note is posted again only for a visit a decision opened
A pickup SHALL post an arbiter decision's advisory note again only when the tip records no
outcome, no round of the current visit, and a visit opened by a decision whose author is an
arbiter. It SHALL read the opening from the visit record.
**Implements**: FR3 of model-task-run-aggregate

#### Scenario: A kill after an arbiter's decision commit posts the note at the next pickup
- **WHEN** a pickup meets a tip whose visit was opened by an arbiter's decision and no round has run
- **THEN** it posts that decision's advisory note before it runs a round

#### Scenario: A bare return after an older arbiter decision posts no note
- **WHEN** a pickup meets a tip whose visit was opened by a return with no reply and whose last decision is an arbiter's
- **THEN** it posts no advisory note

### Requirement: An arbiter's decision is applied by the task run on every medium
A decided consult SHALL be applied as the event "arbiter decided" through the lifecycle port of
the run's medium, and the run SHALL continue from the task run that write answers with. The
engine SHALL NOT compute the state after a decision itself. A run with no task branch SHALL apply
the event to the task run it keeps in memory, by the same rule of the task run.
**Implements**: FR14 of model-task-run-aggregate

#### Scenario: An in-place run continues in a visit the decision opened
- **WHEN** a round of an in-place run stops on a question and the stage's arbiter decides it
- **THEN** the next round of that stage runs in a visit opened by a decision, with the attempt counter reset and the decision in its context, and nothing is written outside the process

#### Scenario: A run on a task branch continues from the run its decision commit records
- **WHEN** a round of a run on a task branch stops on a question and the stage's arbiter decides it
- **THEN** the decision commit lands, and the next round runs from the context and the state that commit records

#### Scenario: A run with no decision log attached ends instead of continuing unrecorded
- **WHEN** an arbiter decides in a run whose assembly attached no decision log
- **THEN** the run ends as aborted with the line of a failed decision record, and no further round runs

### Requirement: The consult offers the options the law attaches to signals
For a stage whose rules allow the source `arbiter`, the consult's option texts SHALL be the
request's own options followed by each such rule's `option` text. A `chosen` equal to a rule's
option SHALL give that rule's signal, also when the request offered the same text; any other
`chosen` SHALL be an ordinary decision. A request's option equal to a rule's option SHALL be
listed once. The recorded decision SHALL say which options the law added.
**Implements**: FR9, NFR-S1 of add-signal-transitions
**Notes**: The verdict stays a closed selector: nothing but an enumerated option is ever recorded.

#### Scenario: The arbiter chooses the law's option and the task moves
- **WHEN** the gnome asks with two options at `implement`, the law adds "The plan is wrong: return it for revision" for `plan-invalid`, and the arbiter chooses that text
- **THEN** the decision commit records the choice, a visit opened `signalled` with the source `arbiter`, and the position of the rule's target

#### Scenario: The arbiter chooses the gnome's option and the stage continues
- **WHEN** the arbiter chooses one of the gnome's own options
- **THEN** the decision is recorded with its rationale, the task stays at the stage, and no transition is counted

#### Scenario: A gnome's option that repeats the law's option gives the signal
- **WHEN** the gnome offers three options, one of them equal to the law's option for `plan-invalid`, and the arbiter chooses that text
- **THEN** the consult listed the text once, and the decision gives `plan-invalid`

#### Scenario: A request whose every option repeats the law's option still gives the signal
- **WHEN** both options of the gnome equal the law's one option and the arbiter chooses that text
- **THEN** the decision gives the rule's signal and the task does not park as undecided

#### Scenario: A stage with no arbiter rule is consulted as before
- **WHEN** a stage declares no rule whose `by` lists `arbiter`
- **THEN** the consult carries the request's options only

#### Scenario: The arbiter's signal at a spent limit records the decision and parks
- **WHEN** the arbiter chooses a law option whose rule limit is spent
- **THEN** the decision is recorded, no transition is taken, and the task parks with a transition-stopped report

#### Scenario: A human sees the law's options in the park report
- **WHEN** the arbiter cannot decide and the task parks
- **THEN** the report lists the gnome's options and the law's options, and shows the `Signal:` line for each signal a human may give at that stage

#### Scenario: A planted instruction cannot add an option or a signal
- **WHEN** a file of the working copy tells the arbiter to choose an option that is not in the list
- **THEN** no decision is recorded, no transition is taken and the task parks for a human; the consult is cannot-consult when the answer's schema refuses the choice, and cannot-decide when the choice reaches the factory's reading
