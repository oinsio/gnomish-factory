# Spec Delta: verification/github-external-check

## ADDED Requirements

### Requirement: Runs and jobs are read past the first page
The runs of a workflow at the attempt commit and the jobs of a failed run SHALL be read through the reader of listings, past the first page. A runs listing that was cut at the bound with no matching run among those read SHALL classify as CannotVerify naming the bound. A jobs listing that was cut SHALL yield the findings of the jobs read and one finding that names the bound.
**Implements**: FR9 of answer-tracker-calls-once

#### Scenario: A failed job on the second page is a finding
- **WHEN** a failed run has one hundred and ten jobs and its only failed job is the hundred and fifth
- **THEN** the Fail verdict carries a finding for that job

#### Scenario: A matching run on the second page is found
- **WHEN** the runs listing for the attempt commit has two pages and the matching run is on the second
- **THEN** the poll answers from that run

#### Scenario: A cut runs listing with no match cannot verify
- **WHEN** the runs listing does not end within the bound and no run read matches
- **THEN** the poll returns CannotVerify naming the bound, never Running

#### Scenario: A cut jobs listing says so
- **WHEN** the jobs listing of a failed run does not end within the bound
- **THEN** the Fail verdict carries the findings of the jobs read and one finding that names the bound

### Requirement: A rate-limited query names the time to wait
When a query of the `github-actions` check is answered "rate limited", the CannotVerify reason SHALL say that GitHub's rate limit refused the query and SHALL name the time to wait.
**Implements**: FR5 of answer-tracker-calls-once
**Notes**: The classification is unchanged: the requirement "Infrastructure failures burn no attempt" stands, and the check does not wait (NG5 of the proposal).

#### Scenario: A rate-limited runs query names the wait
- **WHEN** the runs query is answered with a rate limit of ten minutes
- **THEN** the poll returns CannotVerify at once, its reason names the rate limit and the ten minutes, and no quality failure is recorded
