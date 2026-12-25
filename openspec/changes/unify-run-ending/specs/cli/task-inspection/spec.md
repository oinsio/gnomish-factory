# Spec Delta: cli/task-inspection

## ADDED Requirements

### Requirement: A shape and a run state are printed by written words
The task list SHALL print a branch shape and a run state by a word written beside each member of the type, in its text column and in its JSON field alike. The words SHALL be the ones the list prints today. Renaming a class SHALL NOT change a printed or serialized word.
**Implements**: FR20 of unify-run-ending

#### Scenario: Every shape and run state has a word
- **WHEN** each branch shape and each run state the sealed types permit is asked for its word
- **THEN** each answers with one word that is not blank, and no two members of one type share a word

#### Scenario: The words of the list are pinned
- **WHEN** the task list renders one task of each shape
- **THEN** the `SHAPE` column and the `shape` field carry `Bare`, `Created`, `InProgress`, `Answered`, `AwaitingApproval`, `Parked`, `Aborted`, `CompletedUncleaned`, `Delivered`, `UnsupportedVersion`, `Unregistered`, `ForeignRange`, `Corrupt` and `Unknown`, each for its shape
