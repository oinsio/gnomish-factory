# pipeline/stage-engine

## ADDED Requirements

### Requirement: A provider hold is not a verdict
When a round's executor result is a provider hold — in the role `transform`, `verdict` or
`decision` — the round SHALL NOT be recorded: no stage attempt is burned, no decision budget is
spent, nothing escalates, and the run SHALL end on a typed result naming the hold. The next
pickup SHALL start that round again under the same attempt number.
**Implements**: FR4, G1, G2, NFR-R3 of add-subscription-limit-gate
**Notes**: The run ends by the road the free-space condition uses ("A failure under the free-space condition is not a verdict"); the hold is classified before the failure-class mapping sees the result (design D3).

#### Scenario: A stage round on a quota hold burns no attempt
- **WHEN** a stage round's executor result is a `quota` hold
- **THEN** the stage's attempt count is unchanged, no escalation is raised and the run ends on the provider-hold result

#### Scenario: A judge check on a quota hold records no cannot-verify
- **WHEN** a judge check's executor result is a `quota` hold
- **THEN** the round carries no cannot-verify stop and the next pickup verifies the same attempt commit again

#### Scenario: A consult on a quota hold spends no decision budget
- **WHEN** an arbiter consult's executor result is a `quota` hold
- **THEN** the task's decision count is unchanged and the task is not parked

#### Scenario: A credit hold ends the run the same way
- **WHEN** a stage round's executor result is a `credit` hold
- **THEN** the stage's attempt count is unchanged and the run ends on the provider-hold result

#### Scenario: Every attempt survives a hold on every round
- **WHEN** a stage with an attempt limit of 3 meets a quota hold on each of four consecutive pickups
- **THEN** zero attempts are burned and the task is never parked

#### Scenario: The resumed round keeps its attempt number
- **WHEN** a task stopped by a hold in attempt 2 of a stage is picked up after the hold ended
- **THEN** the next round runs as attempt 2 of that stage

### Requirement: A round a condition covers is not started
Before a stage round, an executor check or a consult starts in a run that consults provider
conditions, the engine SHALL ask whether a condition in force covers the round's executor, its
account and its configured model. When one does, the round SHALL NOT start: the run SHALL end as
a provider hold, and the task SHALL be marked as held by that condition. A round with no
configured model SHALL be covered only by a condition covering every model.
**Implements**: FR8, NFR-C1, U3 of add-subscription-limit-gate
**Notes**: Which runs consult conditions is stated by `tracker/tracker-take` and `serve/factory-serve`; an explicit `take <ref>` and `run` do not.

#### Scenario: A round on a held model is not started
- **WHEN** a condition covering the family `fable` is in force and the next round's executor is configured for a `fable` model
- **THEN** the executor is not started, the run ends as a provider hold and the task is marked as held by that condition

#### Scenario: A round on another model runs
- **WHEN** a condition covering the family `fable` is in force and the next round's executor is configured for another model
- **THEN** the round runs

#### Scenario: A round of another executor runs
- **WHEN** a condition of one executor is in force and the next round uses another executor
- **THEN** the round runs

#### Scenario: A round without a configured model runs under a family condition
- **WHEN** a condition covering one family is in force and the next round's executor declares no model
- **THEN** the round runs

#### Scenario: A resumed verification runs under a condition
- **WHEN** a condition covering the stage's model is in force and the pickup finds that stage's interrupted verification
- **THEN** the verification is resumed from the snapshot, no executor is started for the stage round and the task is not marked as held

#### Scenario: A judge check on a held model is not started
- **WHEN** a condition covering every model is in force and a stage's next check is a judge on that executor and account
- **THEN** the check is not started and the round carries no cannot-verify stop
