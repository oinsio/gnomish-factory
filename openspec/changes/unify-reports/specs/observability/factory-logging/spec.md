# Spec Delta: observability/factory-logging

## MODIFIED Requirements

### Requirement: An escalation is named in the log
When a pickup ends in an escalation, the summary line and the run's closing line SHALL name the
escalation kind in the words the status document uses. A `decisionNeeded` escalation SHALL log
one INFO line carrying the question, capped at 512 characters.
**Implements**: FR8, FR9 of fix-untruthful-operator-reports; FR7 of unify-reports
**Notes**: The level of a park's summary stays INFO: a park is a designed outcome the tracker announces.
**Notes**: unify-reports changes the park reason in the summary from the upper-case name of the constant to the one word of the reason, as the board and the ledger print it.

#### Scenario: Exhausted attempts are named
- **WHEN** a stage's attempt limit is reached and the task is parked
- **THEN** the summary reads `awaitingHuman (escalation: attemptsExhausted)`

#### Scenario: The question is in the log
- **WHEN** a gnome's decision request parks the task
- **THEN** one INFO line under the task's id carries the question, on one line, cut at 512 characters

#### Scenario: A hostile question stays one line
- **WHEN** the question carries line breaks and control sequences
- **THEN** the line is one record with them neutralized

#### Scenario: A park outside the engine names no kind
- **WHEN** a pickup parks a task for an infrastructure reason before any engine run
- **THEN** the summary names the park reason and no escalation kind

## ADDED Requirements

### Requirement: A park reason is printed by one word
A park reason SHALL be printed by one word for each reason: `escalation`, `checkpoint` and `infra`. The summary line of a pickup, the result line of a take, the message of a revocation, the board in text and in JSON, the ledger line of the pickup and the dashboard SHALL print that word. None of these places SHALL print the name of a constant of the program in its place.
**Implements**: FR7, NFR-O1 of unify-reports
**Notes**: The result line of a take is the line of the batch summary of `gnomish take`, of the drain report of `gnomish serve` and of a slot's log line. The text a tracker adapter writes into its own tracker for a park is the adapter's, and this requirement does not bind it.

#### Scenario: The summary and the board name one park alike
- **WHEN** a pickup parks a task for a checkpoint and the board then lists the task
- **THEN** the summary line reads `awaitingHuman (checkpoint)` and the board's row shows the reason `checkpoint`

#### Scenario: Every park reason has a word
- **WHEN** each park reason is asked for its word
- **THEN** each answers with one word that is not blank, and no two reasons share a word

#### Scenario: An infrastructure park is named in lower case
- **WHEN** a pickup parks a task for an infrastructure reason before any engine run
- **THEN** the summary line reads `awaitingHuman (infra)`

#### Scenario: The result line of a take names the park by its word
- **WHEN** a batch `gnomish take` parks a task for an escalation
- **THEN** the line of that task in the batch summary reads `parked (escalation): ` followed by the report, and the line holds no `ESCALATION`

#### Scenario: A revocation names the park by its word
- **WHEN** a round boundary finds the task parked for a checkpoint by someone else
- **THEN** the message of the revocation reads `task parked awaiting human (checkpoint)`

### Requirement: The summary of a pickup is assembled by one rule
The summary of a pickup SHALL be assembled from how the run ended by one rule, whichever command ran the pickup. The outcome word of the summary line and the outcome word of the pickup's ledger line SHALL be the same word, taken from the one type of a pickup's outcome. A run ending that is no pickup of a task SHALL produce no summary.
**Implements**: FR5, FR6 of unify-reports
**Notes**: A run ending that is no pickup is an empty queue, a skipped task, or a run stopped by a failure that is not the task's.

#### Scenario: A manual run and a take summarize one ending alike
- **WHEN** `gnomish run` and `gnomish take` each end a pickup of the same task state in an escalation
- **THEN** the two summary lines carry the same outcome, park reason, escalation kind, stage and attempts

#### Scenario: The summary and the ledger name one outcome alike
- **WHEN** a pickup under `gnomish serve` ends and writes its summary line and its `taskOutcome` line
- **THEN** the `outcome` of the ledger line is the word after `outcome=` in the summary line

#### Scenario: A skipped task writes no summary
- **WHEN** a take ends because the task was skipped
- **THEN** no summary line and no `taskOutcome` line is written
