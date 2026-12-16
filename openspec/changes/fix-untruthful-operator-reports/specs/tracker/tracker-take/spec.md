# Spec Delta

## ADDED Requirements

### Requirement: The finish report states what the task cost
The finish report SHALL carry the task's usage: the elapsed, agent and checks time; the rounds,
tokens and cost; a table per stage; and tables per role and per model. Every figure SHALL be
the one `gnomish usage --markdown` renders for the same branch, read from the rounds the report
already lists.
**Implements**: FR10, NFR-P1, NFR-C1 of fix-untruthful-operator-reports
**Notes**: The factory posts it in the write that marks the task delivered, so no pipeline stage and no agent round is spent on it.

#### Scenario: A delivered task carries its usage
- **WHEN** a task completes after three stages, one of them with a failed round
- **THEN** the finish report names the three times, the rounds, the tokens and the cost, and lists the three stages with their rounds, agent time, checks time and tokens

#### Scenario: The report and the usage command agree
- **WHEN** `gnomish usage --markdown` reads the delivered task's branch
- **THEN** its per-stage, per-role and per-model figures equal those of the finish report

#### Scenario: A large figure is shown with a unit
- **WHEN** a task spent 141,200,000 tokens and ran 1 hour, 2 minutes and 5 seconds
- **THEN** the report shows `141.2M` and the duration in hours, minutes and seconds
- **AND** `gnomish usage --json` on the same branch carries the exact figures

#### Scenario: The posting round is not missing
- **WHEN** the last stage of the pipeline has passed
- **THEN** the usage includes that stage's rounds

#### Scenario: A record that disagrees with itself is said
- **WHEN** the recorded rounds fold to other totals than the task records at the finish
- **THEN** the report's usage says it is unavailable and names `gnomish usage`, the usage carries no time, token or cost figure, the round listing is as in any finish report, and the task is finished on the tracker

#### Scenario: An incomplete cost is a lower bound
- **WHEN** a round reported tokens the executor did not price
- **THEN** the report states the cost as at least the priced sum and names what is missing

### Requirement: A recovered finish states the same usage
The usage of a finish report SHALL depend on the task branch's record only, so a finish posted
by a later pickup after a kill states the same times and figures.
**Implements**: NFR-R1 of fix-untruthful-operator-reports
**Notes**: The elapsed time runs from the first round's start to the end of the last recorded round.

#### Scenario: A recovered finish posts the same usage
- **WHEN** a run is killed after the completed outcome is recorded and before the tracker finish, and a later pickup finishes the task an hour later
- **THEN** the usage it posts equals, figure by figure, that of a run that was not killed

### Requirement: The usage of a finish report is bounded
The usage SHALL fit the comment budget with the rest of the report: the role and model tables
SHALL be dropped first, then the stage table, and the lines of totals SHALL be kept.
**Implements**: FR12 of fix-untruthful-operator-reports

#### Scenario: A long report keeps the totals
- **WHEN** the report with its usage and its round listing exceeds the budget
- **THEN** the posted text holds the lines of totals, drops the role and model tables before any other part of the usage, and says where the full usage is read

#### Scenario: An unreadable history is said
- **WHEN** the task's round history cannot be read at the finish
- **THEN** the report says the usage is unavailable and why, and the task is finished on the tracker

### Requirement: Only the finish report carries usage
The checkpoint report and the escalation report SHALL carry no usage.
**Implements**: FR11 of fix-untruthful-operator-reports

#### Scenario: A checkpoint report has no totals
- **WHEN** a stage passes at a manual gate and the task is parked
- **THEN** the checkpoint report lists the rounds as recorded and carries no usage of the task: no tokens, no cost, and no elapsed, agent or checks time

#### Scenario: An escalation report has no totals
- **WHEN** a stage exhausts its attempts and the task is parked
- **THEN** the report carries no tokens, no cost and no times

### Requirement: The usage quotes names inertly
A stage name and a model id in the usage of a finish report SHALL be unable to add a row, a
heading or a line to it.
**Implements**: NFR-S1 of fix-untruthful-operator-reports

#### Scenario: A stage name cannot break the table
- **WHEN** a stage name carries a pipe character and a line break
- **THEN** the stage table has one row for it and the same columns as every other row
