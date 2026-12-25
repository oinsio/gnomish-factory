# Spec Delta: tracker/tracker-take

## MODIFIED Requirements

### Requirement: Exit codes by take result
`gnomish take` SHALL exit with: 0 for Delivered or a clean bare-mode no-op; 1 for a failure outside a claimed run; 2 for a usage error; 3 for a pipeline load failure; 8 for an operator precondition refused after the claim; 10, 11 and 13 for a park as escalation, checkpoint and infra; 12 for an infrastructure abort below the fuse; 14 for revoked; 15 for refused or skipped; 16 for a claim released on an unreachable dependency, and for a park owed.
**Implements**: FR9 of add-tracker-port; FR10 of add-tracker-port; FR15 of add-tracker-port; FR9 of add-base-ref-resolution; FR14 of add-sandbox-base-image; FR1, FR2 of split-long-spec-requirements; FR4, FR11 of unify-run-ending
**Notes**: 8 is the below-10 family's configuration code, in the spirit of `sysexits` `EX_CONFIG`: the operator fixes it, a retry will not (design D18); the preconditions are the clone's ref format, the container runtime, the box's git floor and the image contract, named in "Operator precondition refused after the claim exits 8".

#### Scenario: Empty queue exits clean
- **WHEN** bare `take` finds no eligible ready task
- **THEN** the process exits 0 reporting an empty queue

#### Scenario: Escalation park exit
- **WHEN** a take run parks its task as an escalation
- **THEN** the process exits 10

#### Scenario: Refusal exit
- **WHEN** `take <ref>` refuses a task held by another instance
- **THEN** the process exits 15 naming the holder

#### Scenario: Released-on-outage exit
- **WHEN** a single-shot `take` releases its claim because the base refresh
  hit a dead remote
- **THEN** the process exits 16 naming the remote and the cause, and the
  task is Ready with no new marker

#### Scenario: Failure before a claim exits 1
- **WHEN** the tracker is unreachable at startup, or label provisioning fails
- **THEN** the process exits 1

#### Scenario: Infra park exit
- **WHEN** a take run parks its task as infra, by a fuse trip or an infrastructure escalation
- **THEN** the process exits 13

#### Scenario: Every refusal and skip exits 15
- **WHEN** `take <ref>` finds its task already done, closed or nonexistent, or names a foreign
  repo
- **THEN** the process exits 15

#### Scenario: Shared codes mean the same in run
- **WHEN** `gnomish run` and `gnomish take` end with the same result family (usage error,
  pipeline load failure)
- **THEN** both exit with the same code

#### Scenario: An uncaught exception never exits a bare 1
- **WHEN** a claimed take run dies with an uncaught exception
- **THEN** the abort protocol runs and the process exits 12, or 13 at the fuse — never 1

#### Scenario: Operator precondition refused after the claim exits 8
- **WHEN** a single-shot `take` claims its task and the clone's ref format, the box's git floor or the image contract refuses
- **THEN** the process exits 8 printing the refusal and its fix, the claim is released, the task carries no abort marker, and the outcome log recorded the typed precondition result

#### Scenario: A park owed exits 16
- **WHEN** a take run must park its task and the tracker does not take the park within the bound of a final write
- **THEN** the process exits 16 and prints that the tracker does not show the park

#### Scenario: A park skipped on a lost claim exits 14
- **WHEN** a take run must park its task and its claim is no longer held
- **THEN** nothing is written to the tracker and the process exits 14

### Requirement: Terminal tracker writes retry against an outage
When a terminal outcome (finish, park, abort record) cannot be written because
the tracker is unreachable, the run SHALL keep the outcome durable in the
branch and retry the write with backoff for a bounded period before giving up
with an ERROR naming the unreconciled state; the reconcile-on-resume closes
the gap whenever the process dies or gives up first. The abort record SHALL
stay best-effort and written once. Every park SHALL be retried, the park of a tripped fuse included.
**Implements**: FR10 of add-claim-heartbeat; NFR-R3 of add-claim-heartbeat; FR10, FR12 of unify-run-ending
**Notes**: Before unify-run-ending every write of the abort path was tried once, the park at the fuse included, and a park given up was returned as "awaiting a human" (design D6 of unify-run-ending).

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

## ADDED Requirements

### Requirement: Every park of a claimed run is guarded
Every park of a claimed run SHALL first check that the claim is still held, and SHALL repeat the write over a tracker outage under the bound of a final write. This SHALL hold for a park that follows an engine outcome and for a park that precedes any round: a tripped abort fuse, a quarantined branch, a base that cannot be bound, a law that cannot be bound, and a question restated on a return.
**Implements**: FR10, NFR-P1, NFR-P2, NFR-R4, NFR-S1 of unify-run-ending
**Notes**: The check and the retry are the guarded final write of answer-tracker-calls-once ("A refused terminal write is not retried"); this requirement makes it the only way to park.

#### Scenario: A fuse park waits out a tracker outage
- **WHEN** the abort fuse trips while the tracker is unreachable, and the tracker answers again within the bound
- **THEN** the park is written, the task is awaiting a human in the tracker, and the run ends parked as `infra`

#### Scenario: A base park is skipped on a lost claim
- **WHEN** the base of a freshly claimed task cannot be refreshed and the claim was taken over before the park
- **THEN** nothing is written to the tracker and the new holder's state is untouched

#### Scenario: A restated question is guarded
- **WHEN** a returned task whose question has no answer is parked again while the tracker is unreachable past the bound
- **THEN** the run does not die with the tracker's failure, and it ends with a park owed

#### Scenario: An interrupted wait ends the park
- **WHEN** the thread is interrupted while a park waits between two attempts
- **THEN** the wait ends at once and the interrupt stays set

#### Scenario: A guarded fuse park keeps the comment budget
- **WHEN** the abort fuse trips with a cause longer than the abort-cause budget and the tracker takes the park
- **THEN** the park report the guard wrote carries the cause capped to the budget, and it reached the tracker through the comment plane's exit

#### Scenario: Each attempt of a park reads the claim once
- **WHEN** a park is written at its second attempt, after one attempt that met an unreachable tracker
- **THEN** the task was read for the claim check once for each of the two attempts, and the wait between them was no longer than the bound of a final write

### Requirement: A park has three results
A park SHALL end in one of three results. The tracker took the park: the run ends parked. The claim was lost: nothing is written and the run ends revoked. The tracker did not take the park within the bound, or refused it: the run ends with a park owed. A run SHALL report "awaiting a human" only for the first.
**Implements**: FR11, FR12, NFR-O1, UX2 of unify-run-ending

#### Scenario: A lost park is not reported as awaiting a human
- **WHEN** a run must park its task and the tracker stays unreachable past the bound
- **THEN** the result is a park owed, the tracker shows no park, and no output of the run says that the task awaits a human

#### Scenario: A refused park is a park owed
- **WHEN** a run must park its task and the tracker refuses the write
- **THEN** the write is attempted once and the result is a park owed that carries the tracker's words

#### Scenario: A written park is awaiting a human
- **WHEN** a run parks its task and the tracker takes the write
- **THEN** the result is "awaiting a human" with the park reason and the report the tracker received

#### Scenario: The operator's line of a park owed
- **WHEN** a single-shot `take` ends with a park owed
- **THEN** it prints one line that names the task, says that the tracker does not show the park, names the cause, and says that the next pickup parks the task

### Requirement: A park owed is made up by the next pickup
A park owed SHALL be made up without a human. When the outcome is recorded on the task branch, the reconcile of the next pickup SHALL deliver the park. When the run recorded nothing on the branch, the claim SHALL be left to expire, and the next pickup SHALL meet the same failure and park the task.
**Implements**: NFR-R1, NFR-R2 of unify-run-ending
**Notes**: No record is written for the sake of the owed park: a failure that precedes the first round has no branch state to carry it, and the failure is deterministic.

#### Scenario: An owed park with an outcome on the branch is delivered by the reconcile
- **WHEN** a run escalated, its park was owed, and a later pickup claims the task with the tracker reachable
- **THEN** the park is delivered from the branch's recorded outcome and no stage runs

#### Scenario: An owed park with nothing on the branch is parked by the next pickup
- **WHEN** a freshly claimed task whose base cannot be bound owed its park, the claim expired, and a later pickup claims the task with the tracker reachable
- **THEN** that pickup meets the same failure and the task is parked as `infra`

### Requirement: Run and take report the park reason the escalation answers
`gnomish run` and `gnomish take` SHALL take the park reason of an escalated run from the escalation itself, and from nowhere else: for the exit code, for the park in the tracker and for the task summary line. The same engine outcome SHALL give the same park reason in both commands.
**Implements**: FR3, UX3 of unify-run-ending
**Notes**: The rule from the kind of an escalation to its park reason is "An escalation answers its own park reason" of `pipeline/stage-engine`. Before unify-run-ending the rule lived in `take`, and `run` restated it by a literal of its own.
**Notes**: A pipeline mismatch never ends a `run`: "Outcome loop with in-process resume" of `cli/manual-run` keeps it an internal error there.
**Notes**: The summary line prints the name of the constant until `unify-reports` (sequenced after this change), which prints the word `infra` and rewrites the scenario "The summary of a run names the reason the tracker would show".

#### Scenario: The summary of a run names the reason the tracker would show
- **WHEN** `gnomish run` stops on "cannot execute" and a `gnomish take` stops on the same escalation
- **THEN** the task summary line of both names the park reason `INFRA`
