# Spec Delta: tracker/tracker-take

## ADDED Requirements

### Requirement: A refused terminal write is not retried
When the tracker refuses a terminal write (finish or park), the run SHALL NOT repeat the write. It SHALL log one ERROR that names the task and the tracker's words, SHALL keep the outcome durable in the branch, and SHALL return the result it returns for a write that was given up, so that reconcile-on-resume completes the write later.
**Implements**: FR11, NFR-O3 of answer-tracker-calls-once
**Notes**: The requirement "Terminal tracker writes retry against an outage" stands: it covers a tracker that is unreachable.

#### Scenario: A refused park is reported at once
- **WHEN** a run parks its task and the tracker refuses the write
- **THEN** the write is attempted once, one ERROR names the task and the tracker's words, and the run returns the result of a deferred park
- **AND** the branch keeps the outcome as tracker-write pending

#### Scenario: A refused finish is reported at once
- **WHEN** a completed run writes its finish and the tracker refuses the write
- **THEN** the write is attempted once, one ERROR names the task and the tracker's words, and the branch records the delivery

#### Scenario: A refusal has an event of its own
- **WHEN** a terminal write is refused, and in a second run a terminal write is given up after its retries
- **THEN** the two ERROR lines carry two different catalog codes

### Requirement: A rate-limited terminal write waits for the tracker's time
When a terminal write fails as "unavailable" with a time to wait, the retry SHALL NOT repeat the write before that time has passed. When the time to wait ends after the retry's bound, the run SHALL give the write up at once as it does when the bound elapses.
**Implements**: FR5 of answer-tracker-calls-once

#### Scenario: A short wait is waited out
- **WHEN** a finish fails as "unavailable" with a wait of ninety seconds and succeeds afterwards
- **THEN** the second attempt is made no sooner than ninety seconds after the first, and the finish is confirmed

#### Scenario: A wait beyond the bound defers the write at once
- **WHEN** a park fails as "unavailable" with a wait of forty minutes
- **THEN** the run gives the write up without a second attempt and without holding the slot for the bound, and the branch keeps the outcome as tracker-write pending

### Requirement: The claim guard of a terminal write fails as the write does
The read that confirms the claim before a terminal write and the write SHALL be one operation. A refusal met on the read SHALL be reported as a refused write. An unavailable tracker met on the read SHALL be repeated under the bound of the write, and a time to wait SHALL be honoured as for the write. None of them SHALL end the run through its failure path, and none SHALL write an abort record.
**Implements**: FR16, FR11, FR5 of answer-tracker-calls-once
**Notes**: The requirement "Zombie fencing" of `lifecycle/claim-heartbeat` stands: a claim that now belongs to another instance still skips the write. The guard is read again on every repeat (design D12).

#### Scenario: A refused guard read is a refused write
- **WHEN** a run parks its task and the tracker rejects the credential on the read that confirms the claim
- **THEN** one ERROR names the task and the tracker's words, and the run returns the result of a deferred park
- **AND** no abort record is written, and the branch keeps the outcome as tracker-write pending

#### Scenario: A guard read held by a rate limit defers the write
- **WHEN** a run writes its finish while the connection is held by a rate limit of forty minutes that an earlier call met
- **THEN** the run gives the write up without sending a request, no abort record is written, and the branch records the delivery

#### Scenario: A guard read that meets an outage is repeated with the write
- **WHEN** the tracker cannot be reached on the read that confirms the claim and recovers within the bound
- **THEN** the read is repeated, the park is written, and the run returns the result of a confirmed park

#### Scenario: A claim lost during the wait is seen before the write
- **WHEN** a park fails as "unavailable", and another instance holds the task when the write is repeated
- **THEN** the park is not written, and one WARN says the claim is no longer held by this instance
