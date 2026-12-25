# Spec Delta: cli/operator-doctor

## ADDED Requirements

### Requirement: The tracker probe reports a tracker that did not answer
When the tracker's read probe answers "unavailable", `gnomish doctor --online` SHALL print the tracker probe's line as `fail` with the cause and, when the tracker named one, the time to wait. The line's advice SHALL be to repeat the probe. It SHALL NOT advise a change of the credential's access or of the tracker binding.
**Implements**: FR13 of answer-tracker-calls-once

#### Scenario: A rate-limited probe names the wait
- **WHEN** `gnomish doctor --online` runs and the tracker answers the probe with a rate limit of ten minutes
- **THEN** the tracker probe's line is `fail`, says the tracker is rate limited, names the ten minutes, and advises to run the probe again after them
- **AND** the line does not say that the token lacks access

#### Scenario: An unreachable tracker is reported as unreachable
- **WHEN** `gnomish doctor --online` runs and the tracker cannot be reached
- **THEN** the tracker probe's line is `fail`, says the tracker did not answer and why, and advises to run the probe again
