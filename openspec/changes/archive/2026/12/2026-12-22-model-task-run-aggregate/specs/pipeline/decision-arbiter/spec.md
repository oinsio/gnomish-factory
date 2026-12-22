# Spec Delta: pipeline/decision-arbiter

## ADDED Requirements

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
