# Spec Delta

## ADDED Requirements

### Requirement: Check and interrupted-round denials in the report
`status.json` and the text render SHALL show a check's denials under that check, and the task's interrupted-round denials as a section of the task, each denial without its identity.
**Implements**: FR19, UX5, UX6 of fix-egress-denial-channel

#### Scenario: A check's denial is shown under the check
- **WHEN** the recorded state holds a check result with a denial
- **THEN** both renders show the denied destination under that check, apart from the round's denials

#### Scenario: Interrupted-round denials are shown for the task
- **WHEN** `task.json` holds interrupted-round denials
- **THEN** both renders show them as denials of a round that was not finished

#### Scenario: A task with neither shows neither
- **WHEN** no check result holds a denial and the task holds no interrupted-round denial
- **THEN** neither render shows a section for them
