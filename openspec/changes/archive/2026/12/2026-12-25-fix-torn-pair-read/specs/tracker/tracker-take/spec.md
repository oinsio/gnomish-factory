# Spec Delta: tracker/tracker-take

## ADDED Requirements

### Requirement: A refusal met during a repair keeps its own outcome
The failure of a claimed take SHALL be classified by its cause, whatever the shape of the branch that was being resumed. A lookup that could not reach origin, a diverged branch, a usage refusal, a quarantine, a boundary violation, a provider hold and an operator precondition SHALL end the take as they end it on a clean branch. Only a failure that is none of these SHALL count as a failed repair.
**Implements**: FR11 of fix-torn-pair-read
**Notes**: A parked task is resumed as a repair, and a repair's failures were wrapped before they were classified, so an outage of origin spent a recovery attempt (design D10).

#### Scenario: An origin outage while a parked task is resumed releases the claim
- **WHEN** a take resumes a parked task and a lookup inside the resume cannot reach origin
- **THEN** the claim is released outside the abort accounting, no attempt is spent, and the task is not parked for a human

#### Scenario: An operator precondition met while a parked task is resumed releases the claim
- **WHEN** a take resumes a parked task and the resume meets an operator precondition that is not met
- **THEN** the take ends as it ends for that precondition on a clean branch, and no attempt is spent

#### Scenario: A repair that dies of anything else spends one recovery attempt
- **WHEN** a take resumes a parked task and the resume fails with a failure that has no outcome of its own
- **THEN** one attempt of the shared accounting is spent in the recovery category

### Requirement: A locate fetch that fails while origin carries the ref spends an attempt
A locate fetch that fails while origin confirms that it carries the task ref SHALL be retried under the infrastructure-retry policy. On exhaustion the take SHALL end as a crashed run that counts towards the fuse and carries git's words. It SHALL NOT signal an outage of origin, route to a fresh claim or create a new branch.
**Implements**: FR15 of fix-torn-pair-read
**Notes**: One ref of the clone that names a missing object fails every fetch that brings new objects, while origin answers (design D13).

#### Scenario: A fetch that fails while origin carries the ref spends an attempt
- **WHEN** the locate fetch runs to its own exit and fails on every retry, and origin answers
  that it carries `gnomish/<task>`
- **THEN** the take ends as a crashed run that counts towards the fuse, no outage of origin is
  signalled, and no branch is created

#### Scenario: A transfer cut by the network settles within the retry
- **WHEN** the locate fetch fails once while origin carries the ref, and the next attempt delivers
- **THEN** the take continues on the delivered branch and no attempt is spent

## MODIFIED Requirements

### Requirement: Routing decides only on origin-confirmed state
Fresh-vs-resume routing SHALL rely only on origin-confirmed state: the take
routes to a fresh claim only after origin confirms the task ref is missing. A
locate fetch that fails while origin does not answer, or that is cut off, SHALL
classify as an infrastructure failure, retried under the infrastructure-retry
policy; on exhaustion the take releases the claim outside the abort accounting,
and it SHALL NOT route to a fresh claim or create a new branch.

```mermaid
flowchart TD
    L["locate fetch of gnomish/&lt;task&gt;"]
    L -->|ref found| S["classify tip, route by shape"]
    L -->|origin confirms ref missing| F["fresh claim: create branch"]
    L -->|origin does not answer, or cut off<br/>timeout, network, auth| I["infrastructure: retry fetch"]
    I -->|retries exhausted| A["release claim — no abort, no branch"]
    L -->|fetch fails, origin carries the ref| U["undelivered: retry fetch"]
    U -->|retries exhausted| C["crashed run — attempt counted, no branch"]
```
**Implements**: FR6 of harden-task-branch-contract; FR15 of fix-torn-pair-read

#### Scenario: Fetch failure never forks a duplicate branch
- **WHEN** the locate fetch of `gnomish/<task>` fails with a network timeout
  while the branch exists on origin, and origin does not answer whether it
  carries the ref
- **THEN** the take retries the fetch and, on exhaustion, releases the claim
  outside the abort accounting without creating a branch or starting a round —
  the existing branch is untouched

#### Scenario: Confirmed-missing ref routes fresh
- **WHEN** origin answers the locate fetch confirming no `gnomish/<task>` ref
  exists
- **THEN** the take routes to a fresh claim and creates the branch

#### Scenario: Every non-confirming locate failure is infrastructure
- **WHEN** the locate fetch fails on a network error, an authentication refusal, or an
  interrupted or timed-out subprocess, and origin does not answer whether it carries the ref
- **THEN** the take classifies it as an infrastructure failure and never routes to a fresh
  claim

#### Scenario: The locate retry spends its own budget
- **WHEN** the locate fetch is interrupted or times out
- **THEN** it is retried under the infrastructure-retry policy's own budget, never through the
  bounded re-attempt that bound-subprocess-commands forbids spending on an interrupted or
  timed-out invocation
