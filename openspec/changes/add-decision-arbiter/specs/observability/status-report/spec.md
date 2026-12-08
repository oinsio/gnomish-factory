# Delta: observability/status-report

## ADDED Requirements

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
