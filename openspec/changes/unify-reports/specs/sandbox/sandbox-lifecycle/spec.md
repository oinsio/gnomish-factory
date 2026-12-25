# Spec Delta: sandbox/sandbox-lifecycle

## ADDED Requirements

### Requirement: A role has one word in every report
Each role of a factory object SHALL have one word. `gnomish boxes`, the sweep's verdict event with its reason, the sweep's log line and the ledger SHALL print that word. The word of a role that is stamped SHALL be the value of its role label. An object whose role this build cannot read SHALL be named `unrecognized`.
**Implements**: FR8, NFR-O1 of unify-reports
**Notes**: Before this requirement the sweep printed `main-box` for the role the label and the inventory call `main`. The other words were already equal.

#### Scenario: The round's box is main in the verdict
- **WHEN** the sweep stops an unowned running box of a round
- **THEN** the verdict names the role `main` and the reason `unowned running main`

#### Scenario: Every role has one word
- **WHEN** each role is asked for its word
- **THEN** the words are `main`, `judge`, `verification`, `guard`, `seed-helper`, `salvage-helper`, `probe` and `unrecognized`, each for one role

#### Scenario: The inventory and the sweep name a judge box alike
- **WHEN** `gnomish boxes` lists a judge box and the sweep then disposes it
- **THEN** the inventory row and the verdict both name the role `judge`

#### Scenario: An object with an unknown role label is unrecognized in both
- **WHEN** an object carries the factory's ownership label and a role label this build does not know
- **THEN** the sweep's verdict and the inventory row both name the role `unrecognized`
