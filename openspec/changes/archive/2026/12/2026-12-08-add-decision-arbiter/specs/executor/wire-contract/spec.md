# executor/wire-contract

## ADDED Requirements

### Requirement: An infrastructure failure names its reason
A `failed` result of class `infrastructure` MAY carry `infrastructureReason`, one of
`environment`, `no-result`, `deadline`, `refused`. Every such result the factory itself builds
SHALL carry one, chosen by the component that observed the failure. A reader SHALL treat an
absent field, an unknown token and an `environment` written in an executor's own result file
alike, as no reason, and SHALL ignore the field on a result of any other status or class.
**Implements**: FR11 of add-decision-arbiter
**Notes**: `environment` — the container runtime could not create the request's box, or the box's guard was not running around the request; `no-result` — the request ended with no result the factory could read or verify; `deadline` — a time bound of the factory ended the run; `refused` — a rule or a failed protection check a repeat would meet again (design D13).

#### Scenario: A dead guard is reported as an environment failure
- **WHEN** the guard of the box a check runs in is not running after a request whose answer was not `pending`
- **THEN** the request's result is `failed/infrastructure` with the reason `environment`

#### Scenario: A discarded pending answer is reported as no result
- **WHEN** the guard of a check's box is not running after a `start` that answered `pending`
- **THEN** the request's result is `failed/infrastructure` with the reason `no-result`

#### Scenario: A refused answer file is reported as no result
- **WHEN** the answer file of a judge's round is refused by the answer read
- **THEN** the request's result is `failed/infrastructure` with the reason `no-result`

#### Scenario: A failed self-check is reported as refused
- **WHEN** a self-check probe fails in the fresh box of a check
- **THEN** the request's result is `failed/infrastructure` with the reason `refused`

#### Scenario: An executor's own environment claim reads as no reason
- **WHEN** a `program` executor's result file is `failed/infrastructure` with `infrastructureReason` `environment`
- **THEN** the result is read as a result with no reason

#### Scenario: An expired bound is reported as a deadline
- **WHEN** a round's overall bound expires and its process tree is killed
- **THEN** the request's result is `failed/infrastructure` with the reason `deadline`

#### Scenario: A refused request is reported as refused
- **WHEN** an agent round, which never returns `pending`, is polled
- **THEN** the result is `failed/infrastructure` with the reason `refused`

#### Scenario: Reason tokens round-trip
- **WHEN** every reason constant is written to its wire token and read back
- **THEN** each reads back as itself, and the spec iterates the full constant set

#### Scenario: A reason an executor may name survives its result file
- **WHEN** a `failed/infrastructure` result carrying `no-result`, `deadline` and `refused` in turn is written as a result file and read back
- **THEN** the read result carries the same reason

#### Scenario: Unknown reason token reads as no reason
- **WHEN** a `failed/infrastructure` result carries an `infrastructureReason` token the factory does not know
- **THEN** the result is read without error as a result with no reason
