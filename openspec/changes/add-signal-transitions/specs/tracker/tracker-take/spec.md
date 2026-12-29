# Spec Delta: tracker/tracker-take

## MODIFIED Requirements

### Requirement: Escalation parks and exits
An escalation SHALL end the take run identically with or without a TTY: park the task with its report, then exit telling the operator how to return the task and whether a reply is required. There is no in-run decision wait. A resume claim of a returned park SHALL write what the return decides before any stage runs: the approval of a checkpoint, the reset of an outcome continued without a reply, or the park it is still owed; a mistyped signal at a gate writes nothing.
**Implements**: FR4, FR7, FR11 of make-checkpoint-gate-durable; FR13 of add-tracker-port; FR11, FR12 of model-task-run-aggregate; FR11 of add-signal-transitions

#### Scenario: Escalation ends the run
- **WHEN** a take run escalates while a TTY is attached
- **THEN** the task is parked with the report and the run exits with the return-path message — no console prompt is opened

#### Scenario: Returned without an answer
- **WHEN** a human moves a `DecisionNeeded`-parked task back to ready without replying and a take run claims it
- **THEN** the task is parked again with the question restated

#### Scenario: Returned checkpoint is approved before the run continues
- **WHEN** a human moves a checkpoint-parked task back to ready with no reply, or with a last reply that carries no signal line, and a take run claims it
- **THEN** the branch gains the approval commit (outcome null, position the one the gate's approval gives: the pending signal's rule target, else past the gate) before the next stage's first round, and a kill right after the claim leaves the next pickup continuing from the approved position

#### Scenario: A returned checkpoint with a mistyped signal is parked again
- **WHEN** a human moves a checkpoint-parked task back to ready with a last reply whose first line begins with the word `signal` and is not a `Signal:` line the law gives a human at that stage, and a take run claims it
- **THEN** the branch gains no commit, no ack is posted, no stage runs, and the task is parked again as a checkpoint with a report naming the line

#### Scenario: Bare return of an exhausted stage resets once
- **WHEN** a human returns an `AttemptsExhausted`-parked task without a reply and the run is killed after its first round
- **THEN** the tip shows `outcome: null` with the reset counter from the resumed commit, and the next claim continues at the recorded attempt instead of resetting again

#### Scenario: A gate killed before its park is delivered, not run
- **WHEN** a `manual` stage passed, the process died before the park was recorded, and a take run claims the task
- **THEN** the claim records the `paused` outcome, parks the task as a checkpoint, and exits; no stage ran

#### Scenario: A returned infrastructure park is reset before any stage
- **WHEN** a human returns an infrastructure-parked task after fixing the cause, without a reply, and a take run claims it
- **THEN** the branch gains the resumed commit (`outcome: null`, reset state) before the first round of the resumed stage

#### Scenario: The return path of a question asks for a reply
- **WHEN** a take run parks a task on a question
- **THEN** the park comment ends with "Reply in the tracker and move the task back to ready to continue."

#### Scenario: The return path of a spent limit makes the reply optional
- **WHEN** a take run parks a task on a spent attempt limit or a spent budget
- **THEN** the park comment ends with "Move the task back to ready to continue. A reply in the tracker is optional and is recorded as a decision."

#### Scenario: The routing of a returned park reads the park reason from its one owner
- **WHEN** each kind of escalation the sealed report permits is recorded as the outcome of a returned task
- **THEN** the task enters the decision dialog exactly when that kind's park reason is `ESCALATION`

## ADDED Requirements

### Requirement: A tracker report shows the visit and the transitions
The checkpoint report and the finish report SHALL show the task's transitions as the status
text shows them, from the same report model: each rule's count against its limit, the task count
against its limit and the lifetime total. The checkpoint report SHALL also show the current visit
and, at a gate with a pending signal, the signal and the stage an approval leads to. The limits
and that stage SHALL be read from the law the reporting run is bound to.
**Implements**: FR16 of add-signal-transitions

#### Scenario: A checkpoint report names where an approval leads
- **WHEN** a round of a `manual` stage passes with a signal whose rule targets `fix-code`
- **THEN** the checkpoint report shows the pending signal and `fix-code` as the stage an approval leads to

#### Scenario: A checkpoint report shows the counts against their limits
- **WHEN** a task parks at a gate after two transitions of one rule whose limit is 5
- **THEN** the checkpoint report shows that rule as 2 of 5 and the task count as 2 of its limit

#### Scenario: A finish report shows the lifetime total
- **WHEN** a task that took three transitions over its life is delivered
- **THEN** the finish report shows the lifetime total 3

#### Scenario: A report of a task with no transition has no transition section
- **WHEN** a task that took no transition finishes
- **THEN** the finish report carries no transition section
