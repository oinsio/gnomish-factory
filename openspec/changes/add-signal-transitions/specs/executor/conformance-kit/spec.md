# Spec Delta: executor/conformance-kit

## ADDED Requirements

### Requirement: The kit exercises the signal answer
The conformance kit SHALL include a case in which a `transform` executor answers `completed` with
a `signal` answer, and SHALL report the case as not applicable for an executor whose describe does
not list the `transform` role.
**Implements**: FR17 of add-signal-transitions

#### Scenario: A transform executor passes the signal case
- **WHEN** `gnomish executor verify` runs the signal case against an executor that writes a `signal` answer with a name
- **THEN** the case is reported passed

#### Scenario: A signal answer with a blank name fails the case
- **WHEN** the executor writes a `signal` answer whose `name` is blank
- **THEN** the case is reported failed naming the field

#### Scenario: A verdict-only executor skips the signal case
- **WHEN** the executor's describe lists no `transform` role
- **THEN** the case is reported not applicable
