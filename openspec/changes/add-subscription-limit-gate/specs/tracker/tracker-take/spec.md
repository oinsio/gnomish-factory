# tracker/tracker-take

## ADDED Requirements

### Requirement: A provider hold ends a take with exit 17
A `take` whose claimed run ends on a provider hold SHALL release the claim with no abort marker,
backoff or fuse charge and no park, SHALL print the executor, the account, the reason and the
reset time in the operator's time zone and in UTC, and SHALL exit 17.
**Implements**: FR14, UX4 of add-subscription-limit-gate
**Notes**: 17 joins the ≥ 10 family: the factory reached a legitimate outcome that is not completion; the codes of "Exit codes by take result" are unchanged.

#### Scenario: A quota hold exits 17
- **WHEN** a single-shot `take` claims its task and a round ends on a quota hold
- **THEN** the process exits 17 naming the executor, the account and the reset time, the claim is released and the task carries no abort marker and no park report

#### Scenario: A hold without a time says so
- **WHEN** a `take` run ends on a credit hold
- **THEN** the message names the reason and says the hold ends when a human closes its condition task

#### Scenario: The hold is charged to no fuse
- **WHEN** a task ends on a provider hold in three consecutive `take` runs
- **THEN** its abort count is unchanged and it is not parked by the abort fuse

### Requirement: Bare take waits under a condition
Bare auto `take` SHALL claim nothing while a condition covering every model is in force for it,
SHALL skip a ready task held by a condition in force for it, and SHALL consult the conditions
before each round of the task it claimed.
**Implements**: FR7, FR8, FR9 of add-subscription-limit-gate

#### Scenario: Bare take under an all-model condition is a clean no-op
- **WHEN** bare `take` runs while a condition covering every model is in force for it
- **THEN** it claims nothing and exits 0 naming the condition

#### Scenario: Bare take skips a held task and takes the next
- **WHEN** the head of the queue is held by a family condition in force and the next ready task is not held
- **THEN** bare `take` claims the second task

### Requirement: Explicit take consults no condition
`take <ref>` SHALL claim and run its task whatever conditions are open, and SHALL start its
rounds without asking whether a condition covers them. A provider hold one of its rounds meets
SHALL be recorded as any other.
**Implements**: FR13 of add-subscription-limit-gate
**Notes**: Naming the task is the operator's statement that the hold is over (design D8).

#### Scenario: Explicit take runs under an open condition
- **WHEN** `take <ref>` names a ready task while a condition covering every model is in force for the factory
- **THEN** the task is claimed and its round is started

#### Scenario: Explicit take that meets the hold records it
- **WHEN** a round of that run ends on a quota hold
- **THEN** the open condition carries the new reset instant and the process exits 17

#### Scenario: Explicit take naming a condition task refuses
- **WHEN** `take <ref>` names a condition task
- **THEN** the process exits 15 reporting that the reference is no task
