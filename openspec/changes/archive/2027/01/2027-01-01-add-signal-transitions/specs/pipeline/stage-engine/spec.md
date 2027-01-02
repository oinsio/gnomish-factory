# Spec Delta: pipeline/stage-engine

## MODIFIED Requirements

### Requirement: Advancement modes
After verification passes, `auto` SHALL proceed to the stage's exit (Completed when the exit is the end), or to the target of the transition rule when the round carries a signal whose rule holds (`pipeline/stage-transitions`); `manual` SHALL return Paused with the position **at the gate** — `AwaitingApproval(stage)`, naming the stage that passed — never past it.
**Implements**: FR1, FR2, FR4 of make-checkpoint-gate-durable; FR5, FR11 of add-signal-transitions
**Notes**: A run starting at the gate reproduces the stop from the record, not from the pipeline; the approval write of the task repository is what moves the position past the gate.

#### Scenario: Manual checkpoint
- **WHEN** a stage with `manual` advancement passes verification
- **THEN** the outcome is Paused naming that stage, the recorded position is `AwaitingApproval(stage)`, and a subsequent run with the returned state returns Paused again without invoking any port

#### Scenario: Manual pause on the last stage
- **WHEN** the final stage has `manual` advancement and passes verification
- **THEN** the recorded position is `AwaitingApproval(stage)`, not the pipeline end; a run from that state returns Paused, and only a state the approval advanced to the pipeline end returns Completed

#### Scenario: Approval opens the gate once
- **WHEN** the approval write moves the position from `AwaitingApproval(stage)` to the following stage and a run starts from the approved state
- **THEN** the engine starts the following stage at round zero with an empty attempt history and never re-invokes the passed stage's executor or checks

#### Scenario: The gate position rides the passing round's commit
- **WHEN** a stage with `manual` advancement passes verification
- **THEN** the single persist call for that round receives a state already positioned at `AwaitingApproval(stage)` (one durable transition, "One logical transition, one commit" of `git-task-persistence`), so no recorded tip says "continue" before the approval that allows it has been recorded

#### Scenario: A run at the gate emits only its bracket events
- **WHEN** a run starts from `AwaitingApproval(stage)`
- **THEN** it returns Paused(stage) immediately, emitting RunStarted and TaskFinished and no other event

#### Scenario: A signalled pass of an auto stage goes to the rule's target
- **WHEN** a stage with `auto` advancement passes verification with a signal whose rule holds
- **THEN** the recorded position is the rule's target stage and the engine starts it at round zero

#### Scenario: A signalled pass of a manual stage stops at the gate
- **WHEN** a stage with `manual` advancement passes verification with a signal
- **THEN** the recorded position is `AwaitingApproval(stage)`, the signal is recorded as pending, and the outcome is Paused

### Requirement: Outcome and report model
`TaskOutcome` SHALL be Completed | Paused(passedStage) | Escalated(report) | Aborted(failedAt, cause), each carrying the final TaskState. Escalation reports SHALL be data-only values of seven kinds: AttemptsExhausted, DecisionNeeded, CannotVerify, PipelineMismatch, CannotExecute (executor infrastructure failure — no attempt burned, no round recorded), BudgetExhausted (a `failed/limit` result — no attempt burned, the round recorded with its usage and the bound), TransitionStopped.
**Implements**: FR10, UX1 of add-stage-engine; FR1 of fix-denial-attribution-durability; FR7 of define-executor-contract; FR7, FR14 of add-signal-transitions
**Notes**: CannotExecute carries the denials drained from its round's environment because that round left no attempt record to hold them.
**Notes**: The BudgetExhausted accounting is stated by the scenario "Budget exhausted is its own escalation" of requirement "One failure-class mapping".

#### Scenario: Executor infrastructure failure
- **WHEN** the executor port throws after its own retries
- **THEN** the outcome is Escalated(CannotExecute), `attemptsUsed` is unchanged, and no round is appended

#### Scenario: Report is self-describing
- **WHEN** an Escalated(AttemptsExhausted) outcome is rendered using only the outcome value and its final state
- **THEN** the stage, the limit, and every recorded round's check results and findings are available without any other source

#### Scenario: A round killed before its close reports its denials
- **WHEN** a round is killed on its round timeout after the gnome attempted a denied egress request
- **THEN** the outcome is Escalated(CannotExecute) carrying that denial, `attemptsUsed` is unchanged, and the attempt history is unchanged

#### Scenario: Denials of a failed round gate nothing
- **WHEN** a CannotExecute escalation carries denials
- **THEN** the stage's recorded verdicts and the feedback context of any later retry are identical to those of the same failure with no denials

#### Scenario: An engine-internal error is thrown, not returned
- **WHEN** an error inside the engine's own logic, not a port failure, occurs during a run
- **THEN** it propagates to the caller as an exception and no `TaskOutcome` is returned

#### Scenario: A stopped transition is its own escalation
- **WHEN** a passing round's signal is refused by a spent limit
- **THEN** the outcome is Escalated(TransitionStopped) carrying the rule, the reason and the limit, `attemptsUsed` is unchanged, and the round is appended as passed

#### Scenario: Every escalation kind word survives the wire
- **WHEN** a report of each of the seven kinds is written to the state file and read back
- **THEN** each reads back as its own kind, and an unknown kind word is a located read error

### Requirement: A returned task continues by one rule
What a parked or aborted task does when it is returned SHALL be decided by one rule of the domain,
from the recorded outcome and from whether the return carries a reply. The rule SHALL answer with
exactly one of: a decision is recorded, the task resumes with no reply, the task continues with
its state kept, the question is still open, or the return is refused. No caller SHALL choose a
visit-opening transition itself.
**Implements**: FR9, G5 of model-task-run-aggregate; FR7, FR11 of add-signal-transitions
**Notes**: `run` and `take` ask the same rule. `take` reads a reply only for a park whose reason is `ESCALATION` or `CHECKPOINT`, which is the tracker protocol's rule and not this one.
**Notes**: A reply at a gate is read since add-signal-transitions (its design D12), which narrows the refusal of model-task-run-aggregate's note of 2026-12-19 to row 23 of its state table.

#### Scenario: A reply on an escalation opens a decided visit
- **WHEN** a task parked at a stage by an escalation of any kind is returned with a reply that carries no `Signal:` line the law gives a human at that stage (the signalled case is `pipeline/stage-transitions`)
- **THEN** the rule answers that a decision is recorded, with the attempt counter at zero in the next visit, opened `decided`

#### Scenario: A bare return of an escalation that asks no question resumes
- **WHEN** a task parked by an escalation that requires no reply is returned with no reply
- **THEN** the rule answers that the task resumes, with the attempt counter at zero in the next visit, opened `resumed`

#### Scenario: A bare return of a question leaves the question open
- **WHEN** a task parked by a question is returned with no reply
- **THEN** the rule answers that the question is still open, carrying the question, and names no new state

#### Scenario: A bare return of an abort keeps the state
- **WHEN** a task whose recorded outcome is aborted is returned with no reply
- **THEN** the rule answers that the task continues from the state as recorded, in the same visit

#### Scenario: A reply on an outcome that is no escalation is refused
- **WHEN** a task whose recorded outcome is aborted, paused away from a gate, or completed is returned with a reply
- **THEN** the rule refuses the return

#### Scenario: A reply at a gate is refused
- **WHEN** a task whose position is a gate is returned with a reply whose first line begins with the word `signal` and is not a `Signal:` line the law gives a human at that stage
- **THEN** the rule refuses the return and nothing is written

#### Scenario: A reply at a gate approves it as a decision
- **WHEN** a task whose position is a gate is returned with a reply that carries no signal line, or a `Signal:` line the law gives a human at that stage
- **THEN** the rule answers that a decision is recorded and the gate is left by the reply's signal, else the pending signal's rule, else the stage's exit

#### Scenario: A bare return of a stopped transition leaves the question open
- **WHEN** a task parked by a stopped transition is returned with no reply
- **THEN** the rule answers that the question is still open, carrying the transition-stopped report, and names no new state

#### Scenario: Every escalation kind has an answer to both returns
- **WHEN** the rule is asked about each kind of escalation the sealed report permits, with a reply and with none
- **THEN** each kind has exactly one answer to each, and a kind added later fails to compile until it has both

#### Scenario: A kind that needs a reply parks as an escalation
- **WHEN** each kind of escalation the sealed report permits is asked whether a bare return leaves its question open
- **THEN** every kind that answers yes has the park reason `ESCALATION`