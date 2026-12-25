# Spec Delta: tracker/tracker-take

## ADDED Requirements

### Requirement: Take resumes through the one loading in both execution modes
A take that resumes a task SHALL open its branch and load its run by the one operation of git/git-task-persistence, in host mode and in container mode, and SHALL route by the run state of the loaded run. A branch that loads as no readable run SHALL be parked by the quarantine with the diagnosis of its shape, and SHALL NOT be counted as a crash.
**Implements**: FR6, FR7, FR9, FR13 of single-entry-task-run
**Notes**: Before task 7.4a of fix-torn-pair-read a container take of a record with no progress ended in the crash arm and charged the abort fuse. That task gave the container take the answer of the first scenario. single-entry-task-run keeps the answer and gives it through the one loading.

#### Scenario: A container take resumes a record with no progress
- **WHEN** a take in container mode resumes a task whose registered commit carries a `task.json` with no outcome and no `state.json`
- **THEN** the first stage runs from its start, the task's abort count is unchanged, and the result is the one a host take gives for the same branch

#### Scenario: A host take resumes a record with no progress
- **WHEN** a take in host mode resumes a task whose registered commit carries a `task.json` with no outcome and no `state.json`
- **THEN** the first stage runs from its start

#### Scenario: A tip that lost its record after the reconcile is quarantined
- **WHEN** a take resumes a task whose reconciled registered commit carries no `task.json` and is no cleanup commit
- **THEN** the task is parked as `INFRA` with the diagnosis of its shape, and no finish is written to the tracker

#### Scenario: A delivered tip still reconciles the deferred finish
- **WHEN** a take resumes a task whose reconciled branch shape is `Delivered` and whose finish never reached the tracker
- **THEN** the finish is written from the `Completed` commit, with zero engine rounds, in host mode and in container mode
