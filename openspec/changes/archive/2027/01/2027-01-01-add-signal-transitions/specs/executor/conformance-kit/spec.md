# Spec Delta: executor/conformance-kit

## ADDED Requirements

### Requirement: The kit exercises the signal answer
The conformance kit SHALL include a case in which a `transform` executor answers `completed` with
a `signal` answer that names the signal the request offered. The kit SHALL report the case as not
applicable for an executor whose describe lists no `transform` role or no `signals` capability.
**Implements**: FR17 of add-signal-transitions

#### Scenario: A transform executor passes the signal case
- **WHEN** `gnomish executor verify` runs the signal case, whose request names one signal in `roleInputs.signals`, against an executor that writes a `signal` answer with that name
- **THEN** the case is reported passed

#### Scenario: A signal answer with a blank name fails the case
- **WHEN** the executor writes a `signal` answer whose `name` holds only a space
- **THEN** the case is reported failed naming the field `name`

#### Scenario: An executor that declares signals and gives none fails the case
- **WHEN** the executor's describe lists `signals` and it answers the signal case `completed` with no answer
- **THEN** the case is reported failed naming the missing `signal` answer

#### Scenario: An executor that declares no signals skips the signal case
- **WHEN** the describe of a `transform` executor lists no `signals` capability, as the `command` built-in's does
- **THEN** the case is reported not applicable, naming the undeclared capability

#### Scenario: A verdict-only executor skips the signal case
- **WHEN** the executor's describe lists no `transform` role
- **THEN** the case is reported not applicable
