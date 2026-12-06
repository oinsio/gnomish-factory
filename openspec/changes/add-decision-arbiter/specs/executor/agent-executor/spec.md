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
