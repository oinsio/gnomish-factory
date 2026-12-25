# Spec Delta: observability/serve-observability

## ADDED Requirements

### Requirement: Ledger words shared with a report have one owner
The outcome of a pickup, the park reason and the role of a sandbox object SHALL each be written to a ledger line as the word the type of that value owns, and SHALL be read back through the same type. The words SHALL be the ones a report prints for the same value. A line written before this requirement SHALL still be read.
**Implements**: FR5, FR7, FR8, NFR-R2 of unify-reports
**Notes**: The type words of a line, the category words of a sweep verdict and the field names stay with the writer and the reader; unify-reports defers them in its non-goal NG1.

#### Scenario: Every outcome that is written is counted
- **WHEN** one `taskOutcome` line is written for each outcome of a pickup and the dashboard aggregates the day
- **THEN** each line is counted under its outcome, and no line is skipped as unknown

#### Scenario: A sweep action names the role by the word of the inventory
- **WHEN** the sweep stops the box of a round and `gnomish boxes` lists the same box
- **THEN** the `role` of the `sweepAction` line and the role of the inventory row are the same word, `main`

#### Scenario: An older sweep action is still counted
- **WHEN** the window holds a `sweepAction` line whose `role` is `main-box`
- **THEN** the line is counted in the hygiene block as before

#### Scenario: A park is written by the word of its reason
- **WHEN** a pickup parks a task for an escalation
- **THEN** the `taskOutcome` line carries `"parkReason": "escalation"`, the word the board shows for the task
