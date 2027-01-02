# status-report

## Purpose

Define `StatusReport`, a single pure model of a task's progress built from `(TaskContext, TaskState, live activity)`, and its versioned JSON contract — so text and JSON renders, in-dialog `status` queries, and future external consumers all agree on one source of truth instead of parsing logs or console output.

## Requirements

### Requirement: Single report model behind every render
`StatusReport` SHALL be built by a pure function of `(TaskContext, TaskState)`, the outcome and last escalation recorded beside them, and a reading of the task's law that the caller supplies; the text and the JSON document SHALL both be renders of that one model. Every fact about the task is read from the persisted task state, and no field is live-only. The reading supplies only limits and the stage an approval leads to. Consumers SHALL never parse logs or console output to obtain status.
**Implements**: FR11 of add-manual-run; FR6 of make-run-headless; FR16 of add-signal-transitions

#### Scenario: Text and JSON agree
- **WHEN** `gnomish status <task>` and `gnomish status <task> --json` read the same branch tip
- **THEN** both outputs derive from the same `StatusReport` built from that tip

#### Scenario: The same record and the same law give the same report
- **WHEN** the report is built twice from one task state and one reading of the law
- **THEN** the two reports are equal

#### Scenario: A report with no reading of the law keeps every recorded fact
- **WHEN** the report of a task with transitions is built from a reading that says the law was not read
- **THEN** the position, the rounds, the decisions, the visit and the counts equal those of the report built with the law read

### Requirement: JSON contract v1, state-derived
The JSON document SHALL carry `"version": 1` and use camelCase names, ISO-8601 UTC timestamps, millisecond durations, and a lowerCamel `"type"` discriminator for sealed variants, with the sections `task`, `position`, `outcome`, `currentStage`, `totals`, `lastEscalation` and `lastDecision`, and the section `interruptedRoundDenials`, omitted when empty. The sections `law`, `transitions` and `pendingSignal` SHALL appear only when they hold a value.
**Implements**: FR11 of add-manual-run; FR6 of make-run-headless; FR10, FR12, UX1 of make-checkpoint-gate-durable; FR15, FR16, FR17, UX4 of define-executor-contract; FR4 of extract-agent-round-runner; FR19 of fix-egress-denial-channel; FR16, UX4 of add-signal-transitions
**Notes**: The withdrawn live-only fields — the `activity` section (`executing`, `verifying`, `awaitingInput`) and `currentStage.attemptLimit` — were never filled by any producer outside a test fixture, and `attemptLimit` was emitted as `0` by every production render.
**Notes**: `interruptedRoundDenials` is additive under contract v1: a list of findings in the denial shape, the last top-level entry, absent from a document whose task holds none. The example below shows the shape of the sections; the reference file is the byte-exact pin and carries more fields per entry.
**Notes**: `currentStage.visit`, `law`, `transitions` and `pendingSignal` are additive under contract v1. The requirements "The status document shows the visit and the transitions" and "The limits and the approval's stage are read from the task's law" own their content. The example below shows a task that took no transition.
**Notes**: The withdrawal, the `awaitingApproval` position, the attempt `stop`, the attempt identity, the participant list and the snapshot are pre-release amendments: no release has shipped contract v1, so the version stays 1.

#### Scenario: Canonical document
- **WHEN** a task's branch records one failed round of `implement` after an earlier decision escalation
- **THEN** the JSON matches the shape of the canonical example, pinned byte-exactly by `status-report-v1.reference.json` in test resources (the "Reference anchor and versioning policy" requirement):

```json
{
  "version": 1,
  "task":     { "id": "manual-20260716-143502-x7", "title": "Fix flaky OrderServiceSpec" },
  "position": { "type": "atStage", "stage": "implement" },
  "outcome":  null,
  "currentStage": {
    "visit": { "number": 3, "opening": "decided" },
    "attemptsUsed": 1,
    "attempts": [
      { "taskId": "manual-20260716-143502-x7",
        "stage": "implement",
        "roundToken": "9f1c2b7a4e6d8c0b1a2f3e4d5c6b7a8f9e0d1c2b",
        "round": 1,
        "result": "qualityFailure",
        "stop": { "type": "none" },
        "startedAt": "2026-07-16T14:35:10Z",
        "checks": [
          { "ref": "builtin:files_exist", "verdict": "pass", "findings": [], "durationMillis": 3 },
          { "ref": "command:./gradlew test", "verdict": "fail",
            "findings": [ { "message": "command exited with 1", "location": null,
                            "details": "…output tail…" } ],
            "durationMillis": 41250 } ],
        "denials": [],
        "usage": [
          { "role": "transform", "executor": "claude", "provenance": "reported",
            "wallMillis": 183000,
            "byTool": [ { "name": "Edit", "calls": 4, "totalMillis": 2100 } ],
            "byModel": {
              "claude-sonnet-5": { "input": 1200, "output": 5400,
                                   "cacheCreation": 30000, "cacheRead": 410000,
                                   "costUsd": 0.1607 } } } ] } ]
  },
  "totals": {
    "byRole": {
      "transform": {
        "claude-sonnet-5": { "input": 1450, "output": 6100,
                             "cacheCreation": 30000, "cacheRead": 512000 } } },
    "cost": { "priced": 0.1922, "unpricedTokens": {}, "complete": true },
    "rounds": 2,
    "through": "9f1c2b7a4e6d8c0b1a2f3e4d5c6b7a8f9e0d1c2b"
  },
  "lastEscalation": { "type": "decisionNeeded", "stage": "plan", "at": "2026-07-16T14:20:44Z",
                      "question": "Refactor the retry helper or patch in place?",
                      "options": ["refactor", "patch"] },
  "lastDecision":   { "text": "patch in place", "author": "operator", "stage": "plan",
                      "at": "2026-07-16T14:21:30Z" },
  "interruptedRoundDenials": [
    { "message": "egress denied: registry.npmjs.org:443",
      "location": "registry.npmjs.org:443/left-pad", "details": "kind=http method=GET" } ]
}
```

#### Scenario: The sections read from the law appear only with a value
- **WHEN** the status of a task that took no transition and waits at no gate is rendered
- **THEN** the document carries `currentStage.visit` and no `law`, `transitions` or `pendingSignal` key

#### Scenario: Withdrawn live fields are absent
- **WHEN** any status document is rendered
- **THEN** it carries no `activity` key and its `currentStage` carries no `attemptLimit` key

#### Scenario: A decision round carries its stop
- **WHEN** `status` reads a tip whose current stage's last round is recorded as `decisionNeeded`
- **THEN** that attempt carries `"stop": { "type": "decisionNeeded", "question": …, "options": […] }` with the question and options the round recorded

#### Scenario: The law's options and a decision's signal are shown
- **WHEN** `status` reads a tip whose last round stopped on a request the law added an option to, and whose last decision gave a signal
- **THEN** the stop and `lastEscalation` carry `lawOptions`, each entry with `text` and `signal`, beside `options`, and `lastDecision` carries `signal`; each is absent when the record has none

#### Scenario: A gate renders as awaiting approval
- **WHEN** `status` reads a tip whose position is `awaitingApproval("release")`
- **THEN** the JSON `position` is `{ "type": "awaitingApproval", "stage": "release" }`, `currentStage` describes `release` with its passing round last, and the text render says "awaiting approval after 'release'"

#### Scenario: A consumed park is not shown
- **WHEN** `status` reads a tip whose last park was consumed by an approval or a resumed write and whose process then died mid-stage
- **THEN** `outcome` is null and the position is the one the continuation advanced to

#### Scenario: The task and position sections
- **WHEN** any status document is rendered
- **THEN** `task` carries the id and title, and `position` is one of `atStage(stage)`, `awaitingApproval(stage)` or `pipelineEnd`

#### Scenario: The outcome is null mid-run and after a consumed park
- **WHEN** `status` reads a tip mid-run, or one whose last park was consumed by a decision, an approval or a resumed write
- **THEN** `outcome` is null; otherwise it is one of `completed`, `paused(passedStage)`, `escalated(report)` or `aborted(failedAt, cause)`

#### Scenario: No current stage at the pipeline end
- **WHEN** `status` reads a tip whose position is `pipelineEnd`
- **THEN** `currentStage` is null, because advancement has reset the attempt history

#### Scenario: An attempt carries its round record
- **WHEN** `status` reads a tip whose current stage recorded rounds
- **THEN** `currentStage` carries `attemptsUsed` and `attempts`, each with `taskId`, `stage`, `roundToken`, `round`, `result` (`passed` | `qualityFailure` | `cannotVerify` | `decisionNeeded`), `stop` (`none` | `decisionNeeded(question, options)` | `cannotVerify(check, reason, details)`), `startedAt`, checks with ref, verdict, findings and duration, `denials` with the finding shape, and `usage` — a list of participant entries

#### Scenario: Totals carry the task's executor usage
- **WHEN** any status document is rendered
- **THEN** `totals` is the usage snapshot for the whole task: `byRole` → resolved model id → the four counts, `cost` with `priced`, `unpricedTokens` and `complete`, `rounds` and `through`

#### Scenario: The last escalation and the last decision
- **WHEN** `status` reads a tip that recorded an escalation and a decision
- **THEN** `lastEscalation` is one of the seven report kinds (`attemptsExhausted`, `decisionNeeded`, `cannotVerify`, `pipelineMismatch`, `cannotExecute`, `budgetExhausted`, `transitionStopped`), carrying the question and options for `decisionNeeded`, `denials` for `cannotExecute` and the bound for `budgetExhausted`, the rule and the reason for `transitionStopped`, and for `pipelineMismatch` the stale stage or, for an executor version mismatch, `executorVersion {executor, recorded, current}`, or, for a recorded signal whose rule left the law, `goneRule {stage, signal}`, and `lastDecision` carries text, author, stage and time; each is null when none was recorded

#### Scenario: A usage object carries wall time, tools and tokens by model
- **WHEN** a participant entry is rendered
- **THEN** it carries `role` (`transform` | `verdict` | `decision` | `effect`), `executor`, `vote` (for `verdict`, else absent), `provenance` (`reported` | `absent`), optional `wallMillis` and `byTool`, and `byModel` — a map from resolved model id to an object with `input`, `output`, `cacheCreation`, `cacheRead` and optional `costUsd` — and an `absent` entry carries an empty map
- **AND** no `judgeUsage` or role-named usage field exists

#### Scenario: Findings are carried in full
- **WHEN** a check finding longer than the text render shows is rendered to JSON
- **THEN** the document carries the finding in full; truncation is a text-render concern

#### Scenario: Judge votes are participants
- **WHEN** a round ran two judge checks
- **THEN** the attempt's `usage` carries two `verdict` entries with `vote` 0 and 1, each with its own `byModel`

#### Scenario: Text render names the snapshot's position
- **WHEN** `gnomish status <task>` reads a tip whose snapshot is incomplete
- **THEN** the text shows the rounds folded and "cost incomplete: N tokens unpriced"

### Requirement: Attempt denials in the report
Each attempt in the JSON document SHALL carry a `denials` array of finding objects (same shape as check findings: `message`, `location`, `details`), holding the egress denials recorded during that attempt's round. Denials SHALL NOT influence the attempt's `result` or any other derived field.
**Implements**: FR4, NFR-O1, NFR-S1, UX1, UX2 of fix-denial-report-attachment

#### Scenario: Passing attempt shows its denial
- **WHEN** a reviewer reads `status.json` for a task whose passing attempt recorded a denied egress request
- **THEN** that attempt carries `"result": "passed"` and a `denials` entry naming the denied host, path, and method

#### Scenario: Quiet task reports no noise
- **WHEN** a task ran with zero guard denials
- **THEN** every attempt's `denials` array is empty

#### Scenario: An attempt without the denials field reads as empty
- **WHEN** a consumer reads an older document whose attempts carry no `denials` field
- **THEN** it reads each attempt's denials as empty — the field is additive under contract v1

#### Scenario: An attempt denial carries no request body
- **WHEN** an attempt recorded a denied egress request
- **THEN** its `denials` entry carries only structured metadata, never the request body

#### Scenario: The text render shows attempt denials
- **WHEN** the text render shows an attempt that recorded denials
- **THEN** the denials appear alongside the attempt's findings

### Requirement: Escalation denials in the report
A `cannotExecute` escalation in the JSON document SHALL carry a `denials` array of finding objects — same shape as check findings and attempt denials — holding the egress denials of the round that could not execute. It SHALL NOT influence the outcome kind, `attemptsUsed`, the attempt history, or any other derived field.
**Implements**: FR1, FR2, NFR-O1, NFR-S1, UX1, UX2 of fix-denial-attribution-durability
**Notes**: The round left no attempt behind, so the escalation is that round's only place in the report.

#### Scenario: A hung round's blocked exfiltration is visible
- **WHEN** a reviewer reads `status.json` for a task parked after a round was killed on its round timeout having attempted a denied egress request
- **THEN** `lastEscalation` is of kind `cannotExecute` and carries a `denials` entry naming the denied host, path, and method, while `attemptsUsed` and `attempts` are unchanged

#### Scenario: Escalations without denials stay quiet
- **WHEN** a task is parked with a `cannotExecute` escalation and the failed round recorded no denial
- **THEN** the escalation's `denials` array is empty and the text render shows no denial line

#### Scenario: State and live renders agree
- **WHEN** the same task history is rendered from live events and from the persisted files
- **THEN** both carry the same escalation denials, per the reference equivalence contract

#### Scenario: An escalation without the denials field reads as empty
- **WHEN** a consumer reads a document written before the escalation `denials` field was added
- **THEN** it reads the `cannotExecute` escalation's denials as empty — the field is additive under contract v1

#### Scenario: An escalation denial carries no request body
- **WHEN** a `cannotExecute` escalation recorded a denied egress request
- **THEN** its `denials` entry carries only structured metadata, never the request body

#### Scenario: The text render lists escalation denials beside the reason
- **WHEN** the text render shows a `cannotExecute` escalation that recorded denials
- **THEN** the denials are listed beside the escalation reason, through the same findings funnel the attempt denials pass

### Requirement: Optional usage
Cost and tool-aggregate fields SHALL be optional everywhere in the contract: a participant entry's `costUsd` may be absent (unpriced — never a fabricated zero), `byTool` may be empty, and an entry with provenance `absent` carries an empty `byModel` map. Token counts in a present model entry and in the snapshot SHALL never be null. Wall-clock fields are always present on the attempt; `wallMillis` on an entry is optional.
**Implements**: NFR-C1 of add-manual-run; FR9, NFR-C1 of add-agent-executor; NFR-O3 of define-executor-contract

#### Scenario: Human-only run validates
- **WHEN** a manual run with zero token usage renders JSON
- **THEN** the document is contract-valid with one `absent` entry per round, empty `byModel` maps and a snapshot with `rounds` counted and no model entries

#### Scenario: Unpriced entry validates
- **WHEN** a judge vote reports tokens without `costUsd`
- **THEN** the document is contract-valid, the entry carries no `costUsd` key and the snapshot's `complete` is false

Layered on `Reference anchor and versioning policy` as it stands in the stable text: this text
adds the sixth escalation kind, `budgetExhausted`, to the corpus count and keeps every other
scenario verbatim.

### Requirement: Reference anchor and versioning policy
The contract SHALL be anchored by three reference documents in test resources, and serializing the deterministic samples (built with an injected clock) SHALL be byte-identical to each: `status-report-v1.reference.json`, a canonical mid-run document; `status-report-v1.gate.reference.json`, a task at a gate with a pending signal; and `status-report-v1.escalations.reference.jsonl`, one compact line per `lastEscalation` kind.
**Implements**: FR11 of add-manual-run; FR5 of add-agent-executor; FR2 of fix-denial-attribution-durability; FR7 of define-executor-contract; FR7, FR16 of add-signal-transitions
**Notes**: The canonical document pins the envelope and every section of a mid-run report, and each line of the escalation corpus pins one sealed variant's own serialized form.
**Notes**: The corpus stands beside the canonical document because the canonical document's `lastEscalation` slot holds exactly one kind: a variant absent from it has nowhere else to be pinned byte-exactly, and replacing that kind would move the pin rather than add one.

**Notes**: The gate document exists because the canonical document shows a task at a stage, and a pending signal is held only at a gate: the `pendingSignal` section has nowhere else to be pinned byte-exactly.

#### Scenario: Contract drift caught
- **WHEN** a field is renamed in the serializer
- **THEN** the reference comparison fails showing the exact JSON diff

#### Scenario: Pre-release amendment stays v1
- **WHEN** this change reshapes usage fields and regenerates the reference file
- **THEN** the document still carries `"version": 1` and the reference test passes against the regenerated file

#### Scenario: Every escalation kind is pinned byte-exactly
- **WHEN** the escalation corpus is serialized
- **THEN** each of the seven `EscalationReport` kinds has its own committed line, the `cannotExecute` line carries a populated `denials` array, the `budgetExhausted` line carries the bound and the `transitionStopped` line carries the rule and the reason

#### Scenario: A new escalation kind cannot ship unpinned
- **WHEN** an eighth `EscalationReport` variant is added without a corpus line
- **THEN** the completeness check fails, naming the count mismatch

#### Scenario: An additive field keeps the version
- **WHEN** a field is added to the contract
- **THEN** the document's `version` is unchanged

#### Scenario: A breaking change to a released contract bumps the version
- **WHEN** a field of a released contract version is renamed, removed, or changes meaning
- **THEN** the document's `version` is bumped; only a contract whose only consumer ships in this repository and which no archived change has published may instead be amended in place, with its reference file regenerated

#### Scenario: Future consumers verify against the same reference files
- **WHEN** a future consumer of the contract — the external `gnomish status` of the git-workflow change — is built
- **THEN** it verifies against the same reference files

#### Scenario: The gate document pins the pending signal
- **WHEN** the deterministic sample of a task at a gate with a pending signal is serialized
- **THEN** it is byte-identical to `status-report-v1.gate.reference.json`, which carries `law`, `transitions` and `pendingSignal`

### Requirement: The status text numbers the task's decisions
The text render of the status report SHALL open each decision's line with the record's number,
its position in the task's decision list counted from one, and SHALL mark a superseded record
with the number of the record that supersedes it. The JSON render is unchanged: its decisions
array is in list order, so an entry's position is its number.
**Implements**: FR8, FR9 of add-decision-arbiter

#### Scenario: Decisions are listed with their numbers
- **WHEN** the status of a task with three decisions is rendered as text
- **THEN** the three lines open with `#1`, `#2` and `#3` in list order

#### Scenario: A superseded decision names the record that overrules it
- **WHEN** the status of a task whose fourth decision supersedes its third is rendered as text
- **THEN** the third line says it is superseded by `#4`

#### Scenario: The earliest superseding record is named
- **WHEN** the status of a task whose fourth and fifth decisions both supersede its third is rendered as text
- **THEN** the third line says it is superseded by `#4`

### Requirement: A decision's text takes the report plane's exit
The text of a decision in the status render SHALL leave through the render's report plane, as
the report's other untrusted fields do: shown with hostile characters visible on the
operator's terminal, neutralized in the report published to the tracker.
**Implements**: FR9 of add-decision-arbiter

#### Scenario: A decision's text is neutralized in the tracker report
- **WHEN** a tracker report is rendered for a task whose arbiter decision's text carries a mention and a control character
- **THEN** the published decision line carries neither as written

#### Scenario: A decision's text cannot forge a report line
- **WHEN** a tracker report is rendered for a task whose decision's text has a second line written like a decision line of the report
- **THEN** that line is published inside the decision's fenced block, and the report lists exactly the task's decisions

### Requirement: No tracker publication exceeds the comment budget
Every text the factory publishes to the tracker SHALL be no longer than the comment budget. A
text that would exceed it SHALL be published with its head and its tail kept around one line
naming how much was removed, and one operator warning SHALL be raised.
**Implements**: NFR-R3 of add-decision-arbiter

#### Scenario: An oversized park comment is published cut
- **WHEN** a task parks with a question longer than the comment budget
- **THEN** the tracker receives a comment within the budget that keeps the question's head and tail around one line naming the removed length, and one operator warning names the task

### Requirement: A report is fitted to the budget by a drop order
A finish report, a checkpoint report and an escalation park comment SHALL be fitted to the
comment budget by one drop order: the round list collapses first, then the texts that repeat
decision records (the newest decision, the consult history), then the decision list shortens
to its newest records under one line naming how many are not listed and where to read them,
then a long decision text is cut; the question and its options SHALL be the last to lose
anything.
**Implements**: FR8, NFR-R3 of add-decision-arbiter

#### Scenario: A long decision list is shortened before the question
- **WHEN** an escalation park comment whose decision list alone exceeds the budget is composed
- **THEN** the comment carries the whole question and its options, the newest decisions, and one line naming how many decisions are not listed

#### Scenario: Rounds collapse before decisions
- **WHEN** a finish report whose round list and decision list together exceed the budget is composed and the decision list alone fits
- **THEN** the report lists every decision and collapses its oldest rounds

#### Scenario: The repeat of the newest decision collapses before the list shortens
- **WHEN** a finish report that exceeds the budget with its rounds collapsed is composed and would fit without the repeated text of the newest decision
- **THEN** the report lists every decision and keeps only the head line of the repeat

#### Scenario: A delivery note does not push a fitted comment over the budget
- **WHEN** an escalation park comment that fills the budget is published after the park's push to origin failed
- **THEN** the published comment is within the budget, carries the delivery note whole, and no cut warning is raised

#### Scenario: The consult history collapses before the list shortens
- **WHEN** an escalation park comment of a task whose decision cap is exhausted exceeds the budget and would fit without the consult history
- **THEN** the comment lists every decision and replaces the consult history with one line

### Requirement: The status text says why a decision request parked
The status text SHALL state, under its escalation line, which case parked a task that waits
for a human decision: no arbiter was configured, the arbiter could not decide, the arbiter
could not be consulted, or the decision cap was exhausted.
**Implements**: NFR-O1, UX2 of add-decision-arbiter

#### Scenario: The status names an arbiter that could not decide
- **WHEN** the status of a task parked after its arbiter answered that it could not decide is rendered
- **THEN** the status text names the arbiter and states that it could not decide

#### Scenario: The status names a missing arbiter
- **WHEN** the status of a task parked by a decision request on a stage with no arbiter is rendered
- **THEN** the status text states that no arbiter was configured

### Requirement: A manual run ends with the task's decisions
The text a manual `run` ends with SHALL list the task's decisions with their numbers and
authors, whether the run finished, stopped at a checkpoint or parked for a human.
**Implements**: FR8, FR9 of add-decision-arbiter

#### Scenario: A decision made in a manual run is on its terminal text
- **WHEN** an arbiter decides during a manual `run` and the run finishes
- **THEN** the text the run ends with lists the arbiter's decision with its number and author

### Requirement: Check and interrupted-round denials in the report
`status.json` and the text render SHALL show a check's denials under that check, and the task's interrupted-round denials as a top-level section of the document, each denial without its identity.
**Implements**: FR19, UX5, UX6 of fix-egress-denial-channel

#### Scenario: A check's denial is shown under the check
- **WHEN** the recorded state holds a check result with a denial
- **THEN** both renders show the denied destination under that check, apart from the round's denials

#### Scenario: Interrupted-round denials are shown for the task
- **WHEN** `task.json` holds interrupted-round denials
- **THEN** both renders show them as denials of a round that was not finished

#### Scenario: A task with neither shows neither
- **WHEN** no check result holds a denial and the task holds no interrupted-round denial
- **THEN** neither render shows a section for them

### Requirement: Consult denials in the report
`status.json` and the text render SHALL show a consult's denials with the decision request the consult answered, each denial without its identity, apart from the round's denials.
**Implements**: FR22, UX7 of fix-egress-denial-channel

#### Scenario: A consult's denial is shown with its decision request
- **WHEN** the recorded state holds a decision request whose consult carries a denial
- **THEN** both renders show the denied destination with that request, apart from the round's denials

#### Scenario: A consult refused nothing shows no section
- **WHEN** a recorded consult carries no denial
- **THEN** neither render shows a section for its denials

### Requirement: The text render states the totals in the summary's words
The text render of `gnomish status` SHALL state the task's totals as rounds, tokens by model
and cost, in the words and figures the canonical task summary uses for the task's usage. No
human render SHALL print a value in a programming language's own notation.
**Implements**: FR13 of fix-untruthful-operator-reports
**Notes**: The JSON document is unchanged; it is the machine plane.

#### Scenario: Tokens by model read as one compact entry per model
- **WHEN** the text render shows a task whose snapshot holds two models
- **THEN** each model is shown once with its input, output, cache write and cache read, and the text holds no `TokenUsage[`

#### Scenario: A task that reported nothing says so
- **WHEN** the snapshot holds no tokens
- **THEN** the render says the usage is unreported, in the word the summary line uses

#### Scenario: The summary and the status agree
- **WHEN** a pickup ends and `gnomish status` then reads the same tip
- **THEN** the task's rounds and tokens in the summary line equal those of the text render

### Requirement: The status document shows the visit and the transitions
The status JSON and the status text SHALL show the current visit's number and opening, and, when
any transition was taken, each rule's count against its limit, the task count against its limit
and the lifetime total. A task with no transition SHALL show the visit alone.
**Implements**: FR16, UX4 of add-signal-transitions

#### Scenario: A task after two transitions shows its counts
- **WHEN** a task took two transitions of one rule since the last human act
- **THEN** the status text shows that rule as 2 of its limit, the task count as 2 of its limit, and the visit as opened `signalled`

#### Scenario: A task with no transition shows no counts
- **WHEN** a task took no transition
- **THEN** the status shows the visit and no transition section

#### Scenario: A parked task shows the pending signal of its gate
- **WHEN** a task waits at a gate with a pending signal
- **THEN** the status shows the signal and the stage an approval leads to

### Requirement: The limits and the approval's stage are read from the task's law
The visit, the counts, the lifetime total and a gate's pending signal SHALL be read from the
task's record. A limit and the stage an approval leads to SHALL be read from the task's law, and
`gnomish status` SHALL name the commit it read that law at. When the law cannot be read, the report
SHALL show the counts and the pending signal, mark each limit and that stage as unknown, and say
why in one line. A counted rule the law no longer holds SHALL be marked as gone.
**Implements**: FR16, UX4 of add-signal-transitions

#### Scenario: The limits name the law they were read at
- **WHEN** the status of a task with one transition is rendered and its law is read
- **THEN** the text and the JSON name the law commit beside the limits

#### Scenario: A first gate with no transition still names the law
- **WHEN** a task that took no transition waits at a gate with a pending signal and its law is read
- **THEN** the status shows no transition section and names the law commit beside the stage an approval leads to

#### Scenario: An unreadable law leaves the counts and hides no fact
- **WHEN** the status of a task with two transitions of one rule is rendered and the ref its law is pinned to resolves nowhere in the clone
- **THEN** the status shows the rule's count 2 with the limit marked unknown, one line saying why the law was not read, and the command ends as for a readable law

#### Scenario: A gate whose law is unreadable shows the signal alone
- **WHEN** a task waits at a gate with a pending signal and its law fails to load
- **THEN** the status shows the pending signal, marks the stage an approval leads to as unknown, and says in one line why the law was not read

#### Scenario: A counted rule the law dropped is marked as gone
- **WHEN** a task took one transition of a rule and the law read for the status has no such rule
- **THEN** the status shows that rule's count 1 and marks the rule as gone from the law
