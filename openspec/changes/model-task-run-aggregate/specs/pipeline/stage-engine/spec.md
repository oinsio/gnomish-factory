# Spec Delta: pipeline/stage-engine

## ADDED Requirements

### Requirement: A run continues from the position the pass recorded
After a round passes, the engine SHALL continue with the stage named by the position that round's
commit recorded, and SHALL choose that position once.
**Implements**: FR5, FR6 of model-task-run-aggregate

#### Scenario: The stage run next is the stage the pass commit names
- **WHEN** a round of the first stage of a two-stage pipeline passes
- **THEN** the stage the engine runs next is the stage named by the position in that round's commit

#### Scenario: A pass on the last stage completes from the recorded position
- **WHEN** a round of the last `auto` stage passes
- **THEN** the round's commit records the pipeline end and the outcome is Completed

### Requirement: Attempt exhaustion has one rule on entry and after a round
The engine SHALL judge "the attempt limit is exhausted" by one rule, and SHALL raise the same
escalation report whether the limit is found exhausted on entry to a stage or after a failed round.
**Implements**: FR7 of model-task-run-aggregate

#### Scenario: Exhausted on entry and exhausted after a round report alike
- **WHEN** one task meets a spent limit on entry and another spends its limit in a failed round, with the same limit
- **THEN** both escalate with an attempts-exhausted report naming that limit

### Requirement: A task starts at one position
A task SHALL start at the first stage of its pipeline, or at the stage a manual run names, and
every way of starting a task SHALL take that position from one rule.
**Implements**: FR8 of model-task-run-aggregate

#### Scenario: A tracker task and a manual run start at the same stage
- **WHEN** a task is started by `take` and another by `run` with no stage named, on one pipeline
- **THEN** both start at the pipeline's first stage, in visit 1

#### Scenario: A manual run that names a stage starts there
- **WHEN** `run` names a stage of the pipeline as its start
- **THEN** the task starts at that stage, in visit 1

### Requirement: A returned task continues by one rule
What a parked or aborted task does when it is returned SHALL be decided by one rule of the domain,
from the recorded outcome and from whether the return carries a reply. The rule SHALL answer with
exactly one of: a decision is recorded, the task resumes with no reply, the task continues with
its state kept, the question is still open, or the return is refused. No caller SHALL choose a
visit-opening transition itself.
**Implements**: FR9, G5 of model-task-run-aggregate
**Notes**: `run` and `take` ask the same rule. `take` reads a reply only for a park whose reason is `ESCALATION`, which is the tracker protocol's rule and not this one.

#### Scenario: A reply on an escalation opens a decided visit
- **WHEN** a task parked at a stage by an escalation of any kind is returned with a reply
- **THEN** the rule answers that a decision is recorded, with the attempt counter at zero in the next visit, opened `decided`

#### Scenario: A bare return of an escalation that asks no question resumes
- **WHEN** a task parked by an escalation other than a question is returned with no reply
- **THEN** the rule answers that the task resumes, with the attempt counter at zero in the next visit, opened `resumed`

#### Scenario: A bare return of a question leaves the question open
- **WHEN** a task parked by a question is returned with no reply
- **THEN** the rule answers that the question is still open, carrying the question, and names no new state

#### Scenario: A bare return of an abort keeps the state
- **WHEN** a task whose recorded outcome is aborted is returned with no reply
- **THEN** the rule answers that the task continues from the state as recorded, in the same visit

#### Scenario: A reply on an outcome that is no escalation is refused
- **WHEN** a task whose recorded outcome is aborted, paused or completed is returned with a reply
- **THEN** the rule refuses the return

#### Scenario: A reply at a gate is refused
- **WHEN** a task whose position is a gate is returned with a reply, whatever outcome it records
- **THEN** the rule refuses the return

#### Scenario: Every escalation kind has an answer to both returns
- **WHEN** the rule is asked about each kind of escalation the sealed report permits, with a reply and with none
- **THEN** each kind has exactly one answer to each, and a kind added later fails to compile until it has both

#### Scenario: A kind that needs a reply parks as an escalation
- **WHEN** each kind of escalation the sealed report permits is asked whether a bare return leaves its question open
- **THEN** every kind that answers yes has the park reason `ESCALATION`
