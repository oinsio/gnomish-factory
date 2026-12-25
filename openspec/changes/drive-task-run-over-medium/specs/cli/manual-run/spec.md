# Spec Delta: cli/manual-run

## ADDED Requirements

### Requirement: A manual run ends by the one order in every medium
A manual run SHALL end by the one order of the terminal boundary in place, on a host worktree and in a box. A park SHALL be recorded with no owed tracker write and SHALL NOT be followed by a reconciliation with origin. A completed run SHALL record the progress the engine ended with.
**Implements**: FR5, FR10, FR12, FR20, UX1 of drive-task-run-over-medium
**Notes**: A manual run has no tracker, so nothing waits for a receipt.

#### Scenario: A box park of a manual run keeps the box first
- **WHEN** `gnomish run` in container mode parks a task
- **THEN** the keep of the box runs before the park is recorded, the box stays stopped and kept, and the command exits by the park reason

#### Scenario: A box park of a manual run asks origin nothing more
- **WHEN** `gnomish run` in container mode parks a task and the recording push has run
- **THEN** no further question is put to origin

#### Scenario: A completed manual run reads nothing back
- **WHEN** `gnomish run` completes a task
- **THEN** the `Completed` commit carries the progress the engine ended with, the cleanup commit follows at once, and the command exits 0

#### Scenario: An in-place run that did not complete exits by its ending
- **WHEN** `gnomish run --mode in-place` ends with an escalation or at a manual checkpoint
- **THEN** nothing is recorded and the command exits with the code of the park reason

#### Scenario: A manual run gains no key, flag or exit code
- **WHEN** an operator runs `gnomish run` with the options and the configuration of the build before this change
- **THEN** every option and key is accepted as before, and every exit code is one that build could return
