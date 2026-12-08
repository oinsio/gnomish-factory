# executor/agent-executor

## ADDED Requirements

### Requirement: Only a valid decision request is eligible for a consult
A decision request that is a valid `decision-request` answer — a question and at least two
options — SHALL be eligible for an arbiter consult. An answer that is not valid SHALL stay the
round's `failed/quality` result with one finding naming the validation error: never a consult,
never a decision request, never a park.
**Implements**: FR3 of add-decision-arbiter
**Notes**: The gate is decided with NG13 of extract-agent-round-runner (a request with fewer than two options stays refused); the no-arbiter case is the FR1 scenario "No arbiter configured".

#### Scenario: Well-formed request qualifies for consult
- **WHEN** the round's answer file holds a valid `decision-request` with a question and two options
- **THEN** the request is eligible for an arbiter consult

#### Scenario: Malformed request is a quality failure, never a consult or a park
- **WHEN** the round's answer file holds free text without options on an arbiter-enabled stage
- **THEN** no consult happens and no task parks, and the round fails with one quality finding
  naming the validation error

### Requirement: A stage round's instructions are the round prompt for every executor
The `instructions` of a `transform` request SHALL be the round prompt (task goal, input
artifacts, prior feedback, decisions in scope, control file, verify plan) built by one owner
for the built-in agent and for a `program` executor alike; a `program` executor's request
SHALL omit only the dialect's answer instruction.
**Implements**: FR9 of add-decision-arbiter

#### Scenario: A program executor is shown the decision it asked for
- **WHEN** a `program` executor's stage round asked a decision request, the decision was recorded, and the next round's request is built
- **THEN** the request's instructions carry the question, its options and the reply

#### Scenario: A program executor's instructions carry the task goal and the control file
- **WHEN** a `transform` request is built for a `program` executor
- **THEN** its instructions carry the task goal and the stage's control file content

## MODIFIED Requirements

### Requirement: Decision request is the answer file
The gnome's decision request SHALL be the `decision-request` answer at the round's answer file
path, read by the one answer read on the live path and at recovery alike; the decision file
SHALL have no transport of its own, and no reader SHALL turn content that is not a valid answer
into a decision request.
**Implements**: FR9, FR21, NFR-R5 of extract-agent-round-runner; FR4, NFR-R1 of add-decision-arbiter

#### Scenario: Pending decision survives factory death
- **WHEN** a factory dies after the snapshot commit carrying the answer file
- **THEN** a resuming instance finds the decision request in the branch and consults the stage's
  arbiter first when one is configured and its cap is unspent, and otherwise escalates it

#### Scenario: Answer file read is capped
- **WHEN** an answer file larger than the result cap is read
- **THEN** at most the cap is read and the answer is refused as over the cap, never read as a
  decision request

#### Scenario: Recovery reads a snapshot's answer as the live round does
- **WHEN** an interrupted verification resumes from a snapshot commit whose answer path holds
  the bytes a live round would have refused
- **THEN** the resumed round has the outcome the live round would have had, and no decision
  request is raised from them

#### Scenario: A salvage commit carries the request
- **WHEN** a round whose answer is a decision request ends in a salvage commit instead of a
  snapshot commit
- **THEN** the request is on the branch under its token, as it would be after a snapshot commit

#### Scenario: A snapshot without a request resumes as Completed
- **WHEN** an interrupted verification resumes from a snapshot commit whose tree holds nothing
  at the round's token path
- **THEN** the resumed round maps to `Completed`
