# Spec Delta: tracker/tracker-take

## MODIFIED Requirements

### Requirement: Terminal tracker writes retry against an outage
When a terminal outcome (finish, park, abort record) cannot be written because
the tracker is unreachable, the run SHALL keep the outcome durable in the
branch and retry the write with backoff for a bounded period before giving up
with an ERROR naming the unreconciled state; the reconcile-on-resume closes
the gap whenever the process dies or gives up first. Every park SHALL be retried, the park of a tripped fuse included. The abort record SHALL be retried under the same bound.
**Implements**: FR10 of add-claim-heartbeat; NFR-R3 of add-claim-heartbeat; FR10, FR12 of unify-run-ending; FR15, NFR-R4 of model-task-coordination
**Notes**: Layered on `Terminal tracker writes retry against an outage` as modified by `unify-run-ending` (sequenced before this change): the text is that change's text with its sentence about the abort record replaced, this change's IDs on the traceability line and the fourth scenario added. If the sync order is inverted, the sentence "Every park SHALL be retried, the park of a tripped fuse included", the third scenario and the result "a park owed" in the second must survive.
**Notes**: Before unify-run-ending every write of the abort path was tried once, the park at the fuse included, and a park given up was returned as "awaiting a human" (design D6 of unify-run-ending).
**Notes**: Before model-task-coordination the abort record was tried once, so one failed request lost an abort the fuse counts (design D10 of model-task-coordination). In the title of the third scenario "the abort record is not" names the trip of the fuse, which writes a park and no abort record.

#### Scenario: Finish lands after the outage
- **WHEN** the tracker recovers while a completed run is still retrying its
  final write
- **THEN** the delivery completes normally with the final report, and the
  thread shows nothing unusual beyond the beat gap

#### Scenario: Give-up past the bound names the unreconciled state
- **WHEN** the tracker stays unreachable until the retry bound elapses, so a
  finish or park write is given up as deferred
- **THEN** the run logs exactly one ERROR naming the task and its unreconciled
  tracker-write state (the pending finish, or the "tracker-write pending" park),
  keeps the outcome durable in the branch, and returns the delivered result
  for a finish and a park owed for a park, for reconcile-on-resume to close later

#### Scenario: A park at the fuse is retried and the abort record is not
- **WHEN** the abort fuse trips while the tracker is unreachable
- **THEN** the park is repeated under the bound of a final write, and no abort record is written a second time

#### Scenario: An abort record below the fuse lands after the outage
- **WHEN** a run aborts below the fuse, the first write of the abort record meets an unavailable tracker, and the tracker recovers within the bound
- **THEN** the abort record is written once, the task returns to `Ready`, and the next read counts the abort

### Requirement: Abort protocol with a K fuse
On an infrastructure abort (an engine `Aborted` outcome, or an uncaught exception of the take run itself) the factory SHALL log ERROR, write the structural abort comment through the guarded final write, release the claim, and return the task to `Ready` via `recordAbort`. A dead tracker SHALL delay the abort by at most the bound of a final write and SHALL NOT change its result. At the threshold of the shared recovery accounting the factory SHALL instead park the task as `AwaitingHuman(infra)`.
**Implements**: FR14 of add-tracker-port; NFR-R2 of add-tracker-port; NFR-C1 of add-tracker-port; FR14, NFR-O2 of harden-task-branch-contract; FR1 of cap-abort-cause-length; NFR-R1 of cap-abort-cause-length; NFR-O1 of cap-abort-cause-length; FR15, NFR-R4 of model-task-coordination
**Notes**: The consecutive-abort count is the crash-cause category of "Recovery attempts share one budgeted accounting with the crash fuse"; it replaced the earlier standalone fuse counter.
**Notes**: The budget is sized so the comment body fits every supported tracker (the smallest known limit is Jira Cloud's 32,767 characters) with headroom for the report's framing; the tail is kept because a rendered exception chain carries its root cause there, and the bound is the tracker's, not the diagnostic record's.
**Notes**: Before model-task-coordination the abort comment was best effort and tried once, and the text said that a dead tracker never blocks the abort itself. One failed request then lost an abort the fuse counts (design D10 of model-task-coordination). The park at the fuse has waited under the same bound since unify-run-ending.

#### Scenario: Abort below the fuse
- **WHEN** a run aborts with the shared accounting below its threshold
- **THEN** the task returns to `Ready` with a structural abort comment and the
  slot-free process exits

#### Scenario: Fuse trips at K
- **WHEN** a run aborts and the shared accounting reaches its threshold
- **THEN** the task is parked as `AwaitingHuman(infra)` with a report carrying
  the categorized history (crash vs recovery causes, counts, last cause and
  time) pointing to the structural records as the full cross-instance history

#### Scenario: Runner crash is an abort
- **WHEN** the take run dies with an uncaught exception mid-run
- **THEN** the abort protocol runs: structural abort comment, claim
  released, task back to `Ready` (or parked at the shared threshold)

#### Scenario: Oversized cause is capped before the tracker write
- **WHEN** a run aborts with a cause longer than the abort-cause budget (e.g. a
  deep rendered exception chain)
- **THEN** the structural abort marker and, at the fuse, the park report carry
  the cause truncated to the budget — head kept, tail kept, an explicit
  omitted-characters marker between them — while the ERROR log carries the full
  text

#### Scenario: Cause within the budget is untouched
- **WHEN** a run aborts with a cause at or under the abort-cause budget
- **THEN** the tracker writes carry the cause byte-for-byte, with no marker

#### Scenario: Capped cause never breaks the abort accounting
- **WHEN** a run aborts with an arbitrarily large cause
- **THEN** the comment body the tracker write produces is within every supported
  tracker's limit, so the abort marker lands and the consecutive-abort count
  stays honest

#### Scenario: Aborts on different instances share one count
- **WHEN** instance A aborts a task, and instance B later claims it and aborts it too
- **THEN** the abort facts B reads from the tracker count both aborts in the crash-cause
  category of the shared accounting, and the fuse decision rests on that one count

#### Scenario: The branch keeps the uncapped cause
- **WHEN** a run aborts with a cause longer than the abort-cause budget
- **THEN** the task branch's own state records carry the full, uncapped cause, while the
  tracker writes carry the capped one

#### Scenario: A dead tracker delays an abort within the bound and does not change it
- **WHEN** a run aborts below the fuse and the tracker stays unreachable
- **THEN** the run ends with the result and the exit code of an abort after no more than the bound of a final write, and a shutdown of the daemon ends the wait at once

## ADDED Requirements

### Requirement: The abort record is a guarded final write
The abort record SHALL be written behind the same claim guard as a park and a finish: only while the live claim of the task is the run's tenure. An abort record that is skipped, refused or given up SHALL leave the result and the exit code of the abort as they are.
**Implements**: FR15, FR12, NFR-R4 of model-task-coordination

#### Scenario: An abort record is not written over another instance's claim
- **WHEN** a run aborts and the guard finds that the live claim of the task is not this run's tenure
- **THEN** no abort record is written, one WARN says the claim is no longer held, and the run still returns the result of an abort

#### Scenario: An abort record given up is reported and the abort stands
- **WHEN** the tracker stays unreachable until the retry bound elapses for an abort record
- **THEN** one ERROR names the task and the unwritten abort record, the run returns the result of an abort with its exit code, and the reaper returns the task after the claim's time to live

### Requirement: The release of a claim has one owner
Every release of a claim by a run SHALL go through one owner, whatever ended the run: an unreachable dependency, an unmet operator precondition, a provider hold, a revocation, or a failure that ends the invocation. A release that fails SHALL be logged under one event code with the reason of the release, SHALL end the tenure in the book of the process, and SHALL NOT change the result or the exit code of the run.
**Implements**: FR14, NFR-O2 of model-task-coordination
**Notes**: The event code is `CLAIM_RELEASE_FAILED`, introduced by unify-run-ending for the releases after an outage. This requirement extends its reach to the three releases that change left bare.
**Notes**: Before model-task-coordination a release that failed after a revocation left through the crash arm, and the command exited 12, or 13 at the fuse. That is the one exit code this change alters, and its proposal declares it. The GitHub adapter's release makes no request, so the case is reached only by an adapter whose release writes.

#### Scenario: A failed release after a revocation keeps the revoked result
- **WHEN** a run stops for a revocation, posts its stop note, and the release of the claim fails
- **THEN** one ERROR carries the release event code and the word for a revocation, the run returns the revoked result with exit code 14, and no abort record is written

#### Scenario: A failed release ends the tenure in the book
- **WHEN** the release of a claim fails
- **THEN** the book of the process no longer holds the tenure, and no later write of the process is stamped with its claim epoch

#### Scenario: A bare release fails the build
- **WHEN** a class of the run orchestration other than the owner calls the release operation of the tracker
- **THEN** the build fails and names the class
