# claim-heartbeat — delta for harden-verification-integrity

## ADDED Requirements

### Requirement: A claim-loss record belongs to one tenure
The in-process record that a claim was lost SHALL be keyed by the task and the claim epoch of the tenure it was observed for. A round boundary SHALL consult it under the epoch of the tenure the run holds, so a record of an earlier tenure is never read as the present one's.
**Implements**: FR13 of harden-verification-integrity
**Notes**: The epoch is read from the run's tenure book, its one owner; the record is an observation kept with the generation it was made for.

#### Scenario: A re-claimed task is not revoked by an old record
- **WHEN** an instance's beat finds a task's claim gone, the instance later claims the same task again, and the new tenure reaches its first round boundary
- **THEN** the boundary finds no loss recorded for the new epoch and the round's record is written

#### Scenario: A loss of the present tenure still stops the run
- **WHEN** the beat finds the claim of the tenure a run holds gone
- **THEN** the next round boundary of that run reads the loss and stops as revoked
