# Spec Delta

## MODIFIED Requirements

### Requirement: Canonical per-task summary line
Every pickup that ends with a terminal result SHALL produce exactly one summary line carrying
the outcome, the stage and its attempts used, the pickup's rounds, wall time and tokens by
model, and the task's rounds and tokens by model, each under a name that states its scope. One
renderer SHALL serve all modes (serve, take, manual run), from the same summary facts that feed
the ledger where a ledger line exists. The summary SHALL be emitted on crash-shaped exits of
the work as well as clean ones.
**Implements**: FR3 of harden-logging-observability; FR4, FR5 of fix-untruthful-operator-reports
**Notes**: A pickup is one handling of a task by one factory process, from taking it to the terminal result; a task that is parked and returned has several.

#### Scenario: Summary closes the grep story
- **WHEN** an operator greps the log by one taskId after the task finished
- **THEN** the last line of the result is the task's summary with outcome,
  duration, attempts, and token usage

#### Scenario: Manual run gets the same summary
- **WHEN** a manual run finishes a task in any terminal outcome
- **THEN** the identical summary form is emitted, assembled from engine events

#### Scenario: A delivered task states its rounds, not a reset counter
- **WHEN** a task passes two stages in three rounds within one pickup and is delivered
- **THEN** its summary names three rounds for the pickup and three for the task, and names the stage's attempts under the stage's own name

#### Scenario: A returned task separates the pickup from the task
- **WHEN** a task is parked after two rounds, returned, and delivered after three more
- **THEN** the second summary names three rounds and their tokens for the pickup, and five rounds and the tokens of all five for the task

#### Scenario: A pickup in which no engine ran has spent nothing
- **WHEN** a pickup parks a task before any engine run starts
- **THEN** its summary names zero rounds and no tokens for the pickup, and the task's recorded rounds and tokens unchanged

## ADDED Requirements

### Requirement: A pickup ended outside the engine reports the recorded state
The summary of a pickup ended outside the engine, by a runner crash or a quarantine, SHALL take
the stage, the stage's attempts and the usage from the state the task branch records. Where
that state cannot be read, the summary SHALL carry the outcome and the wall time, no stage and
zero usage.
**Implements**: FR16 of fix-untruthful-operator-reports

#### Scenario: A crashed pickup keeps the rounds it recorded
- **WHEN** a pickup of a task with one recorded round records two more, and its run then dies with an uncaught failure that the abort protocol ends
- **THEN** its summary names the outcome `aborted`, the stage the branch records, two rounds and their tokens for the pickup, and three rounds for the task

#### Scenario: A quarantined task keeps its recorded figures
- **WHEN** a pickup of a task with three recorded rounds is parked for a quarantined branch before any engine run, and the registered commit still carries the state
- **THEN** its summary names zero rounds for the pickup and three rounds and their tokens for the task

#### Scenario: A result with no readable state claims none
- **WHEN** a pickup ends in a runner crash and the read of the task's recorded state does not run to its own exit
- **THEN** its summary names the outcome and the wall time, no stage, zero rounds and no tokens, and one warning names the task and the failed read

### Requirement: A lifecycle anchor names the commit it reports
The anchor line of a task-lifecycle commit SHALL name the commit by the word its subject
carries, so the log and `git log` name one commit alike. The label of a failed lifecycle write
SHALL be the same word.
**Implements**: FR1, FR2 of fix-untruthful-operator-reports

#### Scenario: The cleanup commit is named cleanup
- **WHEN** a delivered task's cleanup commit is written
- **THEN** the log carries one anchor naming `cleanup` and one naming `completed`, and none names `completed` twice

#### Scenario: The write confirmation is not a resume
- **WHEN** a park's tracker write is confirmed and the confirming commit is written
- **THEN** the anchor names `write-confirmed`, and no anchor of that pickup names `resumed`

#### Scenario: A failed confirmation is named by its own word
- **WHEN** the confirming commit cannot be written
- **THEN** the failure names the write `write-confirmed`

#### Scenario: Every lifecycle event has one word on both planes
- **WHEN** each lifecycle event is written to a task branch in turn
- **THEN** for each one the anchor's word equals the word of the commit subject

### Requirement: The attempt line names the attempt that finished
The line that closes an attempt SHALL name the stage, the attempt number, the attempt's result,
the position the task is at afterwards, and the stage's attempts used.
**Implements**: FR3 of fix-untruthful-operator-reports

#### Scenario: A pass names the stage it passed
- **WHEN** the second attempt of a stage passes and the task advances
- **THEN** the line names that stage, attempt 1, the result `passed` and the next stage as the position

#### Scenario: A failure names the stage it stays at
- **WHEN** an attempt fails on quality
- **THEN** the line names the stage, the attempt, the result `qualityFailure` and the same stage as the position

### Requirement: An escalation is named in the log
When a pickup ends in an escalation, the summary line and the run's closing line SHALL name the
escalation kind in the words the status document uses. A `decisionNeeded` escalation SHALL log
one INFO line carrying the question, capped at 512 characters.
**Implements**: FR8, FR9 of fix-untruthful-operator-reports
**Notes**: The level of a park's summary stays INFO: a park is a designed outcome the tracker announces.

#### Scenario: Exhausted attempts are named
- **WHEN** a stage's attempt limit is reached and the task is parked
- **THEN** the summary reads `awaitingHuman (ESCALATION: attemptsExhausted)`

#### Scenario: The question is in the log
- **WHEN** a gnome's decision request parks the task
- **THEN** one INFO line under the task's id carries the question, on one line, cut at 512 characters

#### Scenario: A hostile question stays one line
- **WHEN** the question carries line breaks and control sequences
- **THEN** the line is one record with them neutralized

#### Scenario: A park outside the engine names no kind
- **WHEN** a pickup parks a task for an infrastructure reason before any engine run
- **THEN** the summary names the park reason and no escalation kind
