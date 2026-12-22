# Spec Delta: tracker/tracker-take

## MODIFIED Requirements

### Requirement: Escalation parks and exits
An escalation SHALL end the take run identically with or without a TTY: park the task with its report, then exit telling the operator how to return the task and whether a reply is required. There is no in-run decision wait. A resume claim of a returned park SHALL write what the return decides before any stage runs: the approval of a checkpoint, the reset of an outcome continued without a reply, or the park it is still owed.
**Implements**: FR4, FR7, FR11 of make-checkpoint-gate-durable; FR13 of add-tracker-port; FR11, FR12 of model-task-run-aggregate

#### Scenario: Escalation ends the run
- **WHEN** a take run escalates while a TTY is attached
- **THEN** the task is parked with the report and the run exits with the return-path message — no console prompt is opened

#### Scenario: Returned without an answer
- **WHEN** a human moves a `DecisionNeeded`-parked task back to ready without replying and a take run claims it
- **THEN** the task is parked again with the question restated

#### Scenario: Returned checkpoint is approved before the run continues
- **WHEN** a human moves a checkpoint-parked task back to ready and a take run claims it
- **THEN** the branch gains the approval commit (position past the gate, outcome null) before the following stage's first round, and a kill right after the claim leaves the next pickup continuing from the approved position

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
