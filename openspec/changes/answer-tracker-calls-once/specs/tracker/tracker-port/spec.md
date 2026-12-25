# Spec Delta: tracker/tracker-port

## ADDED Requirements

### Requirement: A failed tracker call is unavailable or refused
A call of the tracker port that fails because of the tracker SHALL fail as one of two classes. "Unavailable" SHALL mean that the tracker could not be reached, kept failing on its side, or asked the client to wait, so the same call may succeed later. "Refused" SHALL mean that the tracker answered and the answer is a refusal or cannot be read. An adapter SHALL report the same class for the same answer on every operation.
**Implements**: FR10 of answer-tracker-calls-once
**Notes**: The two classes are `TrackerUnavailableException` and `TrackerRefusedException` of the published contract. An interrupt is neither, by the requirement "An interrupted call is a cancellation, not an outage".

#### Scenario: An unreachable tracker is unavailable on a read
- **WHEN** the tracker cannot be reached while the ready tasks are listed
- **THEN** the call fails as "unavailable"

#### Scenario: An unreachable tracker is unavailable on a write
- **WHEN** the tracker cannot be reached while a task is parked
- **THEN** the call fails as "unavailable"

#### Scenario: A tracker that rejects the credential is refused
- **WHEN** the tracker rejects the credential of a call
- **THEN** the call fails as "refused" and carries the tracker's words as untrusted tracker text

#### Scenario: An answer that cannot be read is refused
- **WHEN** the tracker answers a call with success and a body that is not what the call reads
- **THEN** the call fails as "refused" and says what could not be read

### Requirement: An unavailable tracker may say how long to wait
A failure of the class "unavailable" SHALL carry the time the tracker asked the client to wait when the tracker named one. A caller that repeats the call SHALL NOT repeat it sooner. The message of such a failure SHALL name the instant at which the wait ends and SHALL NOT name the time that is left.
**Implements**: FR5, NFR-O1 of answer-tracker-calls-once
**Notes**: A daemon loop takes two failures with one class and one message for one failure, so a message that counts down would defeat the requirement "Repeated failures log edges, not floods" of `observability/factory-logging`.

#### Scenario: A rate limit carries its wait to the caller
- **WHEN** the tracker answers a call with a rate limit of forty minutes
- **THEN** the call fails as "unavailable", and the failure carries a wait of forty minutes

#### Scenario: An outage carries no wait
- **WHEN** the tracker cannot be reached
- **THEN** the call fails as "unavailable", and the failure carries no wait

#### Scenario: Two calls inside one wait fail with the same words
- **WHEN** the tracker answers a call with a rate limit of forty minutes, and the same call is made again one minute and ten minutes later
- **THEN** the three failures have the same class and the same message
- **AND** a daemon loop that makes those calls writes one WARN for them

### Requirement: Tracker health counts failures of the tracker only
The tracker health of the daemon SHALL count a failed call only when it failed as "unavailable" or as "refused". A call that failed for another reason SHALL leave the count as it was and SHALL NOT advance the time of the last success.
**Implements**: FR12 of answer-tracker-calls-once
**Notes**: A failure of another class is a mistake of the caller or of the factory's own code, and it says nothing about the tracker.

#### Scenario: An unavailable tracker is counted
- **WHEN** three calls in a row fail as "unavailable"
- **THEN** the count of consecutive failures reads three

#### Scenario: A refused call is counted
- **WHEN** a call fails as "refused"
- **THEN** the count of consecutive failures grows by one

#### Scenario: A caller's mistake is not counted
- **WHEN** a call fails because it named a task the adapter has never held
- **THEN** the count of consecutive failures and the time of the last success are unchanged

### Requirement: The read probe answers unavailable for a tracker that did not answer
The read probe of a tracker adapter SHALL answer "unavailable" when the tracker could not be reached, kept failing on its side or asked the client to wait, with the time to wait when the tracker named one. It SHALL NOT answer "refused" for any of them.
**Implements**: FR13 of answer-tracker-calls-once

#### Scenario: A rate-limited probe is unavailable with its wait
- **WHEN** the tracker answers the probe with a rate limit of ten minutes
- **THEN** the probe answers "unavailable" with a wait of ten minutes

#### Scenario: A probe of an unreachable tracker is unavailable
- **WHEN** the tracker cannot be reached by the probe
- **THEN** the probe answers "unavailable" and says why

### Requirement: Contract suite covers a long thread
The shared contract spec suite SHALL verify on every adapter that the facts of a task do not depend on the length of its thread: the claim, the holder, the tenure boundary, the abort count and the collected replies of a task whose thread holds more than one hundred and fifty entries SHALL be those of the same history on a short thread.
**Implements**: FR14 of answer-tracker-calls-once

#### Scenario: A claim on a long thread has one winner on every adapter
- **WHEN** the suite fills a task's thread with one hundred and fifty notes and two instances claim the task at once, on each adapter
- **THEN** exactly one claim is acquired, on each adapter

#### Scenario: Facts written after a long history are reported on every adapter
- **WHEN** the suite fills a task's thread with one hundred and fifty notes, then claims the task, aborts it and claims it again, on each adapter
- **THEN** `fetchTask` reports the second holder, one abort and the latest boundary `ABORT`, on each adapter

#### Scenario: A reply after a long history is collected on every adapter
- **WHEN** the suite fills a task's thread with one hundred and fifty notes, parks the task and a human replies, on each adapter
- **THEN** the collected replies hold that reply, on each adapter
