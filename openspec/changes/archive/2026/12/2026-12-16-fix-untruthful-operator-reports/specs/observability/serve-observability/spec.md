# Spec Delta

## MODIFIED Requirements

### Requirement: taskOutcome lines for terminal results carrying a final state
A `taskOutcome` line SHALL be appended for each terminal slot result with a
final state — `outcome` ∈ `delivered | awaitingHuman | aborted | revoked`,
`parkReason` only with `awaitingHuman` — with `taskId`, `stage`, `stageAttempts`,
`startedAt`, `finishedAt`, `wallMillis`, and the usage of the line. A slot ended by an
unclassified throwable SHALL append its line with `outcome: aborted` at the slot
boundary. `EmptyQueue`, `Skipped` and precondition-released results SHALL
NOT produce lines.
**Implements**: FR11 of add-serve-observability; FR18 of add-sandbox-base-image; FR1, FR2 of split-long-spec-requirements; FR6 of fix-untruthful-operator-reports
**Notes**: A released task writes no line for the reason a `Skipped` one writes none: no engine ran and nothing was spent; its episode is the `daemonCondition` line's (design D20).
**Notes**: `stage` is null at the pipeline end.
**Notes**: The usage fields are stated by the requirement "A taskOutcome line separates the pickup from the task".

#### Scenario: Delivered task leaves one line
- **WHEN** a slot delivers a task
- **THEN** one `taskOutcome` line with `outcome: delivered` and its token
  totals is appended

#### Scenario: Lost claim race leaves no line
- **WHEN** a slot ends with `Skipped`
- **THEN** no ledger line is written (no engine run — no spend)

#### Scenario: A crashed slot leaves one line
- **WHEN** a slot's run dies with a throwable no arm classifies
- **THEN** one `taskOutcome` line with `outcome: aborted`, a null `stage`, zero tokens and the slot's wall time is appended before the uncaught-crash event is logged, and the dashboard counts the slot among the aborted

### Requirement: runSummary only for drain runs
A drain run SHALL append one `runSummary` line (counters by outcome, summed
`pickupTokensByModel`, duration), aggregated in memory at the `taskOutcome` write
point — never by reading the ledger back. The tokens SHALL be the sum of the
`pickupTokensByModel` of the run's `taskOutcome` lines; the line SHALL NOT carry
`tokensByModel`. Standing mode SHALL NOT write `runSummary` on any stop; readers
aggregate `taskOutcome` lines themselves.
**Implements**: FR13 of add-serve-observability; FR15 of fix-untruthful-operator-reports

#### Scenario: Drain boundary gets a summary
- **WHEN** a `--drain` run finishes its last slot
- **THEN** exactly one `runSummary` line follows the outcome lines

#### Scenario: Rounds recorded before the run are not the run's
- **WHEN** a drain run delivers a task that recorded two rounds in an earlier pickup and three in this one
- **THEN** the `runSummary` line's `pickupTokensByModel` holds the tokens of the three rounds

#### Scenario: A task taken twice in one run is counted once
- **WHEN** a drain run parks a task that had recorded no round before it, the task is returned, and the same run delivers it
- **THEN** the `runSummary` line's `pickupTokensByModel` equals the task's tokens, which is the sum of the `pickupTokensByModel` of the run's two `taskOutcome` lines

## ADDED Requirements

### Requirement: A taskOutcome line separates the pickup from the task
A `taskOutcome` line SHALL carry `pickupRounds` and `pickupTokensByModel`, the rounds and
tokens of the pickup the line closes, and `taskRounds` and `taskTokensByModel`, those of the
whole task at that moment. It SHALL NOT carry `attemptsUsed` or `tokensByModel`.
**Implements**: FR5, FR6 of fix-untruthful-operator-reports
**Notes**: `stageAttempts` is the attempts used in the stage the line names, never the task's.

#### Scenario: Two pickups of one task add up to the task
- **WHEN** a task is parked after two rounds and delivered by a later pickup after three more
- **THEN** the two lines carry `pickupRounds` 2 and 3, the second carries `taskRounds` 5, and the two `pickupTokensByModel` add up to the second line's `taskTokensByModel`

#### Scenario: The retired fields are not written
- **WHEN** any `taskOutcome` line is appended
- **THEN** it carries neither `attemptsUsed` nor `tokensByModel`

#### Scenario: A crashed slot has spent nothing it can name
- **WHEN** a slot's run dies with a throwable no arm classifies
- **THEN** its line carries `pickupRounds` 0, an empty `pickupTokensByModel`, and task fields of zero rounds and no tokens

#### Scenario: A pickup after a killed one does not claim its rounds
- **WHEN** a pickup is killed after recording one round, and a later pickup records two more and parks
- **THEN** the later line carries `pickupRounds` 2 and `taskRounds` 3

### Requirement: A taskOutcome line of a pickup ended outside the engine
The `taskOutcome` line of a slot result ended outside the engine, by a runner crash the abort
protocol ends or by a quarantine, SHALL take its `stage`, `stageAttempts` and usage from the
state the task branch records. Where that state cannot be read, the line SHALL still be
appended, with a null `stage` and zero usage.
**Implements**: FR16 of fix-untruthful-operator-reports

#### Scenario: A crash the abort protocol ends keeps the recorded rounds
- **WHEN** a slot's run records two rounds and then dies with an uncaught failure that the abort protocol ends, and a later pickup records one more round and parks
- **THEN** the first line carries `outcome: aborted`, the stage the branch records and `pickupRounds` 2, the later line carries `pickupRounds` 1 and `taskRounds` 3, and the two `pickupTokensByModel` add up to the later line's `taskTokensByModel`

#### Scenario: A result with no readable state still leaves a line
- **WHEN** a slot's run ends in a runner crash the abort protocol ends, and the read of the task's recorded state does not run to its own exit
- **THEN** one `taskOutcome` line with `outcome: aborted`, a null `stage`, zero usage and the slot's wall time is appended
