# Spec Delta: lifecycle/task-branch-contract

## ADDED Requirements

### Requirement: A resumable shape is judged from the recorded visit opening
For a tip with no recorded outcome, the classifier SHALL return `InProgress` when a round is
recorded, `Answered` when none is and the current visit was opened by a decision, and `Created`
otherwise. It SHALL read the opening from the state file's visit record. For a state file with no
visit record it SHALL read "no round and a decision recorded" as a visit a decision opened.
**Implements**: FR3, FR4 of model-task-run-aggregate

#### Scenario: A visit a decision opened with no round is Answered
- **WHEN** the tip records no outcome, no round, and a visit whose `openedBy` is `decided`
- **THEN** the shape is `Answered`

#### Scenario: A visit a bare return opened is Created though an older decision exists
- **WHEN** the tip records no outcome, no round, a visit whose `openedBy` is `resumed`, and a decision from an earlier visit
- **THEN** the shape is `Created`

#### Scenario: A legacy tip with a decision and no round is Answered
- **WHEN** the tip's state file has no visit record, no round is recorded and a decision is recorded
- **THEN** the shape is `Answered`

#### Scenario: The corrected state takes the same resume route
- **WHEN** a pickup meets the tip of "A visit a bare return opened is Created though an older decision exists"
- **THEN** it resumes the task at the recorded stage, as it does for an `Answered` tip
