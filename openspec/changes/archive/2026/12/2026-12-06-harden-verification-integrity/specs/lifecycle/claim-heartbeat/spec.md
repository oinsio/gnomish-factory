# claim-heartbeat — delta for harden-verification-integrity

## ADDED Requirements

### Requirement: A claim-loss record belongs to one tenure
The in-process record that a claim was lost SHALL be keyed by the task and the claim epoch of the tenure it was observed for. A round boundary SHALL consult it under the epoch of the tenure the run holds, so a record of an earlier tenure is never read as the present one's.
**Implements**: FR13 of harden-verification-integrity
**Notes**: A run reads the epoch from its tenure book, the epoch's one owner; the beat, which serves every held claim on one thread, writes under the epoch captured when the claim was registered for beating. The record is an observation kept with the generation it was made for.

#### Scenario: A late beat of a former tenure is recorded under its own epoch
- **WHEN** a beat started under a task's former tenure reports the claim gone after the instance has claimed the same task again
- **THEN** the loss is recorded under the former tenure's epoch, and the new tenure's round boundary reads no loss

#### Scenario: A re-claimed task is not revoked by an old record
- **WHEN** an instance's beat finds a task's claim gone, the instance later claims the same task again, and the new tenure reaches its first round boundary
- **THEN** the boundary finds no loss recorded for the new epoch and the round's record is written

#### Scenario: A loss of the present tenure still stops the run
- **WHEN** the beat finds the claim of the tenure a run holds gone
- **THEN** the next round boundary of that run reads the loss and stops as revoked
