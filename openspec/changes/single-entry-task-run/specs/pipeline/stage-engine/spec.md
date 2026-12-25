# Spec Delta: pipeline/stage-engine

## ADDED Requirements

### Requirement: A round event changes a task run only through the task run
When a round has ended, the engine SHALL hand the round to the task run as a round event, and SHALL continue from the task run that event answers. The round events are: the round passed, the round failed verification, the round stopped, the round was consulted, the pipeline ended, and the pending work of the open round changed. No code outside the task run SHALL change a progress.
**Implements**: FR1, FR4, FR21 of single-entry-task-run
**Notes**: Before single-entry-task-run the engine recorded a round into the progress itself and never held a task run.

#### Scenario: A passed round is recorded by the task run
- **WHEN** a round of an `auto` stage that is not the last passes
- **THEN** the task run records the round and opens a visit of the next stage, and the engine runs that stage from the run the event answered

#### Scenario: A failed round burns an attempt through the task run
- **WHEN** a round fails verification with attempts left
- **THEN** the task run records the round with one more attempt used, and the next round's feedback reads that run

#### Scenario: A progress method called beside the task run fails the build
- **WHEN** a production class other than the task run and the progress itself, an engine class included, calls a method of the progress that records a round, ends the pipeline or changes the pending work
- **THEN** the architecture spec fails and names the class and the line

#### Scenario: The engine ends with the run it ended with
- **WHEN** the engine ends a run with any outcome
- **THEN** the outcome carries the task run as the last round event left it, and that run records no outcome yet

### Requirement: A round event on a run that records an outcome is refused
The task run SHALL refuse a round event while it records an outcome. The refusal SHALL be raised as a broken invariant that names the event and the recorded outcome, and the run SHALL stay as it was.
**Implements**: FR2 of single-entry-task-run
**Notes**: A parked or aborted run is continued by the lifecycle event that clears its outcome, and only then does a round run.

#### Scenario: A round is not recorded on a parked run
- **WHEN** a round event is handed to a task run whose recorded outcome is an escalation
- **THEN** the event is refused as a broken invariant, and the run is unchanged

#### Scenario: The engine does not start on a run that records an outcome
- **WHEN** the engine is given a task run whose recorded outcome is an abort
- **THEN** no executor is invoked and the fault names the recorded outcome

### Requirement: A task run is started or rebuilt, never assembled
A task run SHALL come into being in two ways only: a task is started at the start position of its pipeline, or a run is rebuilt from what a task branch records. A rebuild SHALL refuse a record whose outcome is an escalation with no last escalation, and a record whose owed mark stands beside no outcome or beside an abort.
**Implements**: FR3, FR21 of single-entry-task-run

#### Scenario: A started run stands at the start position
- **WHEN** a task is started under a pipeline
- **THEN** its run stands at the first stage in visit 1, opened `started`, with no round, no outcome and no owed mark

#### Scenario: An escalated outcome without a last escalation is refused
- **WHEN** a run is rebuilt from a record whose outcome is an escalation and whose last escalation is absent
- **THEN** the rebuild is refused with a sentence that names the broken rule

#### Scenario: An owed mark without a park is refused
- **WHEN** a run is rebuilt from a record whose owed mark is set and whose outcome is absent or an abort
- **THEN** the rebuild is refused with a sentence that names the broken rule

#### Scenario: A rebuild outside the listed files fails the build
- **WHEN** a production class outside the listed files calls the rebuild factory of the task run, or rebuilds a run from a task record
- **THEN** the architecture spec fails and names the class

#### Scenario: Every run a lifecycle event produces can be rebuilt
- **WHEN** any lifecycle event is applied to any run that was itself started or rebuilt
- **THEN** the run the event answers passes both checks of a rebuild

### Requirement: The task run answers the view of its current visit
The task run SHALL answer the rounds of the current stage visit, with the pending work of the open round kept, and the number of the next round. The engine SHALL ask the task run for both and SHALL NOT work either out from the recorded progress.
**Implements**: FR5 of single-entry-task-run

#### Scenario: A run that just advanced shows no round of the closed visit
- **WHEN** the last recorded round passed and opened a visit of the next stage
- **THEN** the view of the current visit holds no round, and the number of the next round is the first

#### Scenario: Pending work survives the view
- **WHEN** the recorded progress carries pending work of an open round whose commit also records the previous stage's pass
- **THEN** the view of the current visit holds that pending work

### Requirement: A position names its stage in one place
A position SHALL answer two questions: the stage it names, which is the stage of a position at a stage, the gate's stage of a position awaiting approval, and none at the pipeline end; and the stage that is running, which is the stage of a position at a stage and none otherwise. A progress SHALL answer whether it stands at a gate.
**Implements**: FR14, FR15 of single-entry-task-run

#### Scenario: A gate names the stage that passed
- **WHEN** a position awaits approval after stage `build`
- **THEN** the stage it names is `build`, and no stage is running

#### Scenario: The pipeline end names no stage
- **WHEN** a position is the pipeline end
- **THEN** it names no stage, and no stage is running
