# Spec Delta

## ADDED Requirements

### Requirement: History tokens are the tokens of the pickups in the window
The history's tokens by model SHALL be the sum of `pickupTokensByModel` over the window's
`taskOutcome` lines. A `taskOutcome` line without that field SHALL count in the outcomes and
add no tokens, and the history SHALL name how many such lines the window holds.
**Implements**: FR7 of fix-untruthful-operator-reports
**Notes**: A line written before this change carries the task's whole usage as `tokensByModel`; adding it would count a returned task once per pickup.

#### Scenario: A returned task is counted once
- **WHEN** the window holds two lines of one task, a park that spent 10 million tokens and a delivery that spent 20 million more
- **THEN** the history shows 30 million tokens for the task's model

#### Scenario: Each day shows what was spent on it
- **WHEN** the park is on one day and the delivery on the next
- **THEN** the first day's lines add 10 million tokens and the second day's 20 million

#### Scenario: An older line is counted and said
- **WHEN** the window holds three `taskOutcome` lines with `tokensByModel` and no `pickupTokensByModel`
- **THEN** the three outcomes are in the day bars, their tokens are in no total, and the history says three lines of an older format added no tokens

#### Scenario: A window of current lines says nothing
- **WHEN** every `taskOutcome` line of the window carries `pickupTokensByModel`
- **THEN** the history carries no note about an older format
