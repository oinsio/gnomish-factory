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
