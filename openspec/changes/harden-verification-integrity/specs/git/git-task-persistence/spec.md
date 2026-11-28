# git-task-persistence — delta for harden-verification-integrity

## MODIFIED Requirements

### Requirement: Denial cursor in the state file
`state.json` SHALL carry the environment's denial read position at commit time — the opaque position paired with the identity of the denial source it was read from — so an instance resuming the task continues the denial delta from the newest source-matching committed position at the branch tip (`state.json`'s attempt-side cursor or `task.json`'s escalation-side cursor, whichever is newer), instead of re-reading everything the source still holds.
**Implements**: FR5 of fix-denial-report-attachment; FR3, FR5 of fix-denial-attribution-durability; FR8 of harden-verification-integrity

#### Scenario: The cursor is committed with the attempt it delimits
- **WHEN** a sandboxed round is committed to the task branch
- **THEN** `state.json` records the environment's denial read position and the identity of the source it was read from

#### Scenario: Resume continues the delta instead of replaying it
- **WHEN** a round reads a denial source that the task's recorded cursor names
- **THEN** that round reports only its own denials, and earlier rounds' denials — already recorded in their own attempts — are not attached to it again

#### Scenario: A state file written before the cursor existed stays readable
- **WHEN** a state file with no cursor field is read
- **THEN** it parses under contract v1 and the run reads its denial source from the beginning

#### Scenario: A lifecycle rewrite preserves the cursor
- **WHEN** a RESUMED commit rewrites `state.json` on a tip whose file carries a committed cursor
- **THEN** the rewritten file carries the same cursor, and a restore from the new tip offers it

#### Scenario: The cursor changes no reconstructed field
- **WHEN** two state files differ only in their denial cursor
- **THEN** the position, attempts and usage a reader reconstructs from them are equal

#### Scenario: A writer with no denial source records no cursor
- **WHEN** a round is committed by a writer that has no denial source (host mode)
- **THEN** `state.json` carries no cursor field

#### Scenario: A decision append preserves the cursor
- **WHEN** a decision commit rewrites `state.json` on a tip whose file carries a committed cursor
- **THEN** the rewritten file carries the same cursor

#### Scenario: A new box's source is read from its beginning
- **WHEN** the first round of an attempt reads the denial source of its own box, which no recorded cursor names
- **THEN** the source is read from its beginning, and no denial of an earlier box is attached to the round
