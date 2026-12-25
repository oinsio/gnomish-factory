# Spec Delta: tracker/github-tracker

## ADDED Requirements

### Requirement: Every operation reads the whole thread of an issue
Every operation of the GitHub adapter that reads the comments of an issue SHALL read all of them, through one reader. A marker or a human reply beyond the first hundred comments SHALL count for the claim, the holder, the tenure boundary, the abort count, the held fact, the collected replies and the search for an earlier copy of a marker.
**Implements**: FR7 of answer-tracker-calls-once
**Notes**: Which rule turns the thread into the holder and into the abort count is unchanged, and `fetchTask` and the listings keep the rules they have (NG1 of the proposal).

#### Scenario: Two claims on a long thread have one winner
- **WHEN** an issue holds one hundred and twenty comments and two instances claim it at once
- **THEN** exactly one claim is acquired, and the other instance is told who holds the task

#### Scenario: A beat finds a claim comment beyond the first hundred
- **WHEN** an instance holds a claim whose comment is the hundred and twenty-first of the issue, and it beats
- **THEN** the beat is written to that comment, and the result is not "claim gone"

#### Scenario: The open listing reports a live claim beyond the first hundred
- **WHEN** the open tasks are listed and one task's live claim comment is the hundred and twenty-first of its issue
- **THEN** the listing reports that claim as live, with its holder

#### Scenario: fetchTask names the holder and the aborts beyond the first hundred
- **WHEN** an issue holds one hundred and twenty comments, followed by a claim, an abort and a second claim
- **THEN** `fetchTask` reports the second holder and one abort

#### Scenario: The ready listing counts an abort beyond the first hundred
- **WHEN** a ready issue holds one hundred and twenty comments, followed by a claim and an abort
- **THEN** `listReady` reports one abort for it

#### Scenario: A reply beyond the first hundred is collected
- **WHEN** a parked issue holds one hundred and twenty comments and a human replies after them
- **THEN** `collectDecisions` returns that reply

#### Scenario: A repeated marker write beyond the first hundred updates its earlier copy
- **WHEN** a park marker is the hundred and twenty-first comment of an issue and the same park is written again
- **THEN** that comment is updated in place, and the issue gains no comment

#### Scenario: A stale-claim removal finds a claim beyond the first hundred
- **WHEN** a dead claim's comment is the hundred and twenty-first of an issue and the reaper removes the stale claim
- **THEN** that comment is deleted, and the task returns to circulation

### Requirement: A thread longer than the bound is not read as a whole thread
When the comments of an issue do not end within the reader's bound, the adapter SHALL NOT derive any fact from the part it read. An operation on that one task SHALL fail as "refused", naming the task and the bound. A listing SHALL leave that task out and SHALL report it at WARN, once while it stays so.
**Implements**: FR8, NFR-O2 of answer-tracker-calls-once

#### Scenario: A claim on a thread past the bound is refused
- **WHEN** an issue holds more comments than the bound and an instance claims it
- **THEN** the call fails as "refused" and names the issue and the bound, and the adapter removes the claim comment it posted

#### Scenario: The ready listing leaves a thread past the bound out
- **WHEN** the ready tasks are listed and one ready issue holds more comments than the bound
- **THEN** the listing holds every other ready task and not that one
- **AND** one WARN names the issue and the bound, and a second listing writes no second WARN

#### Scenario: The open listing leaves a thread past the bound out
- **WHEN** the open tasks are listed and one working issue holds more comments than the bound
- **THEN** the listing holds every other open task and not that one, and one WARN names the issue

### Requirement: Issue and label listings are read past the first page
The listings of open issues by label and of a repository's labels SHALL be read through the reader of listings, past the first page. The ready listing SHALL stop asking for pages once it holds the number of tasks it was asked for.
**Implements**: FR9, NFR-P3 of answer-tracker-calls-once

#### Scenario: The hundred and first ready issue is listed
- **WHEN** a repository holds one hundred and five ready issues and `listReady` is asked for one hundred and five
- **THEN** it returns all of them, oldest first

#### Scenario: A short ready listing costs one page
- **WHEN** a repository holds one hundred and five ready issues and `listReady` is asked for five
- **THEN** one page of the issue listing is requested

#### Scenario: A label on the second page is not created again
- **WHEN** a repository holds one hundred and thirty labels, and a configured label is on the second page of the listing
- **THEN** provisioning sends no request to create that label

#### Scenario: An open listing that was cut is reported
- **WHEN** the listing of open issues does not end within the bound
- **THEN** `listOpen` returns the tasks it read, and one WARN names the listing and the bound

### Requirement: A label listing that was cut refuses startup
When the listing of a repository's labels does not end within the reader's bound and a configured label was not among those read, provisioning SHALL refuse startup and SHALL name the repository and the bound. It SHALL NOT try to create the label.
**Implements**: FR9 of answer-tracker-calls-once

#### Scenario: A label that may be beyond the bound is not created
- **WHEN** the label listing is cut at the bound and a configured label is not among the labels read
- **THEN** startup fails naming the repository and the bound, and no label is created

### Requirement: One answer has one failure class in every operation
Every operation of the GitHub adapter SHALL fail as "unavailable" when any of its requests is answered "unavailable" or "rate limited", and as "refused" when any of its requests is answered "refused", or with "no such thing" or a body it cannot read where the operation has no outcome for that. The class SHALL NOT depend on which request of the operation received the answer.
**Implements**: FR10 of answer-tracker-calls-once
**Notes**: What an operation does with "no such thing" where it has an outcome for it is unchanged: a beat reports the claim gone, a delete counts as done, and `fetchTask` reports the task gone.

#### Scenario: A server error on any request of any operation is unavailable
- **WHEN** GitHub answers one request of a tracker operation with `503` on every attempt, for each request of each operation in turn
- **THEN** the operation fails as "unavailable" each time

#### Scenario: A refusal on any request of any operation is refused
- **WHEN** GitHub answers one request of a tracker operation with `403` and no rate-limit signal, for each request of each operation in turn
- **THEN** the operation fails as "refused" each time

#### Scenario: A claim fails with one class for its label change and for its comment
- **WHEN** GitHub answers the label change of a claim with `503` on every attempt, and in a second run answers the claim comment so
- **THEN** both claims fail as "unavailable"

#### Scenario: A failed claim is not repeated by the adapter
- **WHEN** a claim fails as "unavailable" after its comment was posted
- **THEN** the adapter removes its own claim comment as far as it can, and sends no second claim

### Requirement: A rate-limited label read names the rate limit
When the label listing of provisioning or of the read probe is answered "rate limited", the adapter SHALL report a rate limit with the time to wait. It SHALL NOT report a missing permission, and it SHALL NOT report the configured labels as missing.
**Implements**: FR3, FR5 of answer-tracker-calls-once

#### Scenario: A rate-limited listing at startup names the wait
- **WHEN** the label listing of provisioning is answered with a rate limit of ten minutes
- **THEN** startup fails naming the repository, the rate limit and the ten minutes, and the sentence does not speak of write access

#### Scenario: A rate-limited probe is not a refusal
- **WHEN** the label listing of the read probe is answered with a rate limit
- **THEN** the probe answers "unavailable" with the time to wait, and no accepted permission is quoted

## MODIFIED Requirements

### Requirement: Label and transport failures join the retryable hierarchy
Label-operation failures and HTTP-transport failures of the tracker SHALL be
classified as retryable under the same policy as tracker-unavailable failures
wherever a bounded terminal-write retry exists, when the tracker was unavailable:
a transport failure, a server error that outlasted the core's retries, or a rate
limit. Neither SHALL then surface as a distinct terminal error that skips an
available retry budget. A request that the tracker refused SHALL NOT be retryable.
**Implements**: FR18 of harden-task-branch-contract; FR10, FR11 of answer-tracker-calls-once

#### Scenario: Label flip failure during a terminal write is retried
- **WHEN** the ready-label transition of a terminal write fails with a 5xx
- **THEN** the write retries under the same bounded backoff as a
  tracker-unavailable failure instead of failing the transition terminally

#### Scenario: Transport failure is not terminal
- **WHEN** a tracker write fails with a connection reset before any response
- **THEN** the failure classifies as retryable tracker-unavailable, and the
  bounded terminal-write retry consumes it like any outage

#### Scenario: A refused label flip is not retryable
- **WHEN** the label transition of a terminal write is answered with `403` and no rate-limit signal
- **THEN** the failure classifies as "refused", and the bounded terminal-write retry does not repeat the write

#### Scenario: A refused marker write is not retryable
- **WHEN** the marker comment of a terminal write is answered with `404`
- **THEN** the failure classifies as "refused", and the bounded terminal-write retry does not repeat the write
