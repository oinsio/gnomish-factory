# executor/infrastructure-retry Specification

## Purpose

The one place where the factory issues an executor request again after an infrastructure
failure: which reason, role and operation qualify, how many times and after what waits, and
what a retry reports. A **retry** is the uncounted repeat of a request that failed on the
factory's own environment; it burns no stage attempt and spends no consult budget.

## Requirements

### Requirement: A request is retried only for an environment failure
A `verdict` or `decision` request whose `start` ends `failed/infrastructure` with the reason
`environment` SHALL be issued again, at most twice, each time in a newly bound box, after
waits of 2 s and then 10 s. A result with any other reason, with no reason, or of any
other status or class SHALL be returned as it is.
**Implements**: FR12, NFR-R2 of add-decision-arbiter
**Notes**: Why only `environment`, and why a count and no time window, is design D14.

#### Scenario: A check whose guard died passes in a second box
- **WHEN** the guard of a judge check's box dies during the request and the same request in a new box completes with a passing verdict
- **THEN** the check passes, two boxes were bound and released, and no stage attempt is burned

#### Scenario: A consult whose box did not start is consulted in a second box
- **WHEN** a consult's fresh box cannot be materialized once and the second materialize succeeds
- **THEN** the consult's verdict is the second try's, and one consult is recorded

#### Scenario: A third environment failure is returned
- **WHEN** a check's request and both of its retries end with the reason `environment`
- **THEN** the check is cannot-verify, its reason naming `environment`, three tries and the last failure, and no fourth request is issued

#### Scenario: A failure without a result is not retried
- **WHEN** a check's request ends `failed/infrastructure` with the reason `no-result`
- **THEN** the request is issued once and the check is cannot-verify

#### Scenario: A failed self-check is not retried
- **WHEN** a self-check probe fails in a check's fresh box
- **THEN** the request is issued once, one box is kept for inspection, and the check is cannot-verify

#### Scenario: A discarded pending answer is not started again
- **WHEN** a program check's `start` answers `pending` and its box's guard is found dead after the request
- **THEN** no second `start` is issued and the check is cannot-verify

#### Scenario: A failure without a reason is not retried
- **WHEN** an external executor's result is `failed/infrastructure` with no `infrastructureReason`
- **THEN** the request is issued once

### Requirement: Only the start of a verdict or decision request is retried
The factory SHALL never issue a stage round again within a run, and SHALL never issue a `poll`
again in place of a failed one: a stage round's infrastructure failure escalates at once, and
a pending run is continued only by its pending record.
**Implements**: FR12 of add-decision-arbiter
**Notes**: Both are deferred with pickup conditions (NG5, NG7 of add-decision-arbiter).

#### Scenario: A stage round is not retried
- **WHEN** a stage round ends `failed/infrastructure` with the reason `environment`
- **THEN** the round is issued once and the task escalates cannot-execute

#### Scenario: A failed poll is not retried
- **WHEN** the poll of a pending check ends `failed/infrastructure` with the reason `environment`
- **THEN** no second poll and no new `start` is issued for it, and the check is cannot-verify

### Requirement: One owner issues a request again
Exactly one component SHALL issue an executor request again. No executor, binding, round class
or engine transition SHALL repeat a `start` of its own.
**Implements**: FR12 of add-decision-arbiter

#### Scenario: No second retry loop exists
- **WHEN** the production sources are scanned for a repeated `start` of one executor request
- **THEN** the retry owner is the only file that holds one, and every allowlisted file was reached

### Requirement: A retry is reported
Each retry SHALL write one operator line naming the task, the stage, the executor, the role,
the reason, the number of the try and the wait before it.
**Implements**: NFR-O2 of add-decision-arbiter

#### Scenario: A retry writes one operator line
- **WHEN** a check's request is issued a second time
- **THEN** exactly one operator line, at INFO, names the check's executor, the role `verdict`, the reason `environment`, try 2 and the 2 s wait

### Requirement: A request issued again is accounted as one request
What is recorded for a request issued again SHALL count the usage and the denials of every
try, the usage summed by the owner of the usage fold. A model's cost SHALL be absent in the
sum when any try that reported the model gave no cost for it. The usage SHALL be unreported
when any try that reached its executor reported none, and a try that did not reach its
executor SHALL count as a reported zero.
**Implements**: FR12 of add-decision-arbiter

#### Scenario: Usage of a discarded try is kept
- **WHEN** a judge reports usage, its guard is found dead after the request, and the retry completes
- **THEN** the check's recorded usage is the sum of both tries

#### Scenario: A try that never reached its executor costs nothing
- **WHEN** a check's box cannot be created on the first try and the retry completes with reported usage
- **THEN** the check's recorded usage is the retry's, reported

#### Scenario: A try that ran unreported leaves the usage unreported
- **WHEN** a try runs and reports no usage, its guard is found dead after the request, and the retry reports usage
- **THEN** the check's recorded usage is unreported and names no model

#### Scenario: A try without a cost leaves the summed cost absent
- **WHEN** two tries of one request report the same model, one with a cost and one without
- **THEN** the recorded usage of the request counts the tokens of both tries and carries no cost for that model
