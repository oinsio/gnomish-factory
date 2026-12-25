# Spec Delta: observability/status-report

## ADDED Requirements

### Requirement: The place of an abort is a label and two fields
In the status document an `aborted` outcome SHALL carry `failedAt` as the label `<stage>#<attempt>`, and SHALL carry the stage and the attempt again as `failedStage` and `failedAttempt`. The document SHALL keep `"version": 1`: `failedAt` stays a text, and the two fields are additions.
**Implements**: FR15, UX4 of unify-run-ending
**Notes**: Before this requirement `failedAt` held the printed form of a record whose stage was the printed form of another record. No reader could have parsed it, so the corrected text breaks no reader.

#### Scenario: An aborted task prints its place once
- **WHEN** `gnomish status --json` reads a task whose outcome is aborted at stage `implement`, attempt 2
- **THEN** `outcome.failedAt` is `"implement#2"`, `outcome.failedStage` is `"implement"` and `outcome.failedAttempt` is 2

#### Scenario: No key is nested in a key
- **WHEN** the status document of an aborted task is rendered
- **THEN** no value of the document contains the text `AttemptKey[`

#### Scenario: The live report and the branch report agree on the place
- **WHEN** the same aborted run is rendered from the engine's events and from the persisted files
- **THEN** both documents carry the same `failedAt`, `failedStage` and `failedAttempt`
