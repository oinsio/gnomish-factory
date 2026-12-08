# executor/wire-contract

## MODIFIED Requirements

Layered on "An infrastructure failure names its reason" as ADDED by `add-decision-arbiter`
(sequenced before this change): the MODIFIED block below is written over that change's text, not
over `openspec/specs/`. What must survive a hand merge: the four reasons of that change, its
rule for `environment` in an executor's own file, and its nine scenarios.

### Requirement: An infrastructure failure names its reason
A `failed` result of class `infrastructure` MAY carry `infrastructureReason`, one of
`environment`, `no-result`, `deadline`, `refused`, `quota`, `credit`. Every such result the
factory itself builds SHALL carry one, chosen by the component that observed the failure. A
reader SHALL treat an absent field, an unknown token and an `environment` written in an
executor's own result file alike, as no reason, and SHALL ignore the field on a result of any
other status or class.
**Implements**: FR11 of add-decision-arbiter; FR3 of add-subscription-limit-gate
**Notes**: `environment` — the container runtime could not create the request's box, or the box's guard was not running around the request; `no-result` — the request ended with no result the factory could read or verify; `deadline` — a time bound of the factory ended the run; `refused` — a rule or a failed protection check a repeat would meet again (design D13 of add-decision-arbiter).
**Notes**: `quota` — the provider's account is out of a quota that resets by itself; `credit` — the provider's account is out of prepaid credit; either is a provider hold (design D2 of add-subscription-limit-gate).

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

#### Scenario: Every reason survives the wire
- **WHEN** a result carrying each reason in turn is written as a result file and read back
- **THEN** the read result carries the same reason

#### Scenario: Unknown reason token reads as no reason
- **WHEN** a `failed/infrastructure` result carries an `infrastructureReason` token the factory does not know
- **THEN** the result is read without error as a result with no reason

#### Scenario: An executor's own quota claim is kept
- **WHEN** a `program` executor's result file is `failed/infrastructure` with `infrastructureReason` `quota`
- **THEN** the result is read with the reason `quota`

## ADDED Requirements

### Requirement: A provider hold carries its time and its scope
A result whose reason is `quota` or `credit` MAY carry `resumeAt`, the instant the hold ends, in
whole seconds since the epoch, and `modelScope`, the list of model families the hold covers. An
absent or empty `modelScope` SHALL mean every model. A reader SHALL ignore both fields on a
result of any other reason, and SHALL read a `resumeAt` that is not a non-negative whole number
as absent.
**Implements**: FR3 of add-subscription-limit-gate
**Notes**: A scope entry covers a configured model id that equals it or contains it as a `-`-delimited segment: `opus` covers `claude-opus-5-5` (design D2).

#### Scenario: Time and scope survive the wire
- **WHEN** a result with the reason `quota`, a `resumeAt` and a `modelScope` of one family is written as a result file and read back
- **THEN** the read result carries the same instant and the same scope

#### Scenario: A hold without a time is read without one
- **WHEN** a result with the reason `credit` carries no `resumeAt`
- **THEN** the result is read as a provider hold with no reset instant

#### Scenario: An unusable time is read as absent
- **WHEN** a result with the reason `quota` carries a `resumeAt` that is negative or not a number
- **THEN** the result is read as a provider hold with no reset instant

#### Scenario: The fields are ignored beside another reason
- **WHEN** a result with the reason `deadline` carries a `resumeAt` and a `modelScope`
- **THEN** the result is read with neither

#### Scenario: A scope entry covers a model by its family segment
- **WHEN** a scope of `opus` is asked about the model ids `claude-opus-5-5`, `opus` and `claude-sonnet-5-5`
- **THEN** it covers the first two and not the third
