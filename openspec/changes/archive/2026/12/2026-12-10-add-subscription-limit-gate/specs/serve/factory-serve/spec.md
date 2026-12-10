# serve/factory-serve

## ADDED Requirements

### Requirement: The feed claims nothing under an all-model provider condition
Before every claim the feed SHALL read the open provider conditions once for the cycle. While a
condition covering every model is in force for the daemon, the feed SHALL claim nothing and
SHALL wait its idle interval; slots already working SHALL continue, each consulting the
conditions before its next round. A provider condition SHALL be probed by no check and SHALL
open no daemon condition.
**Implements**: FR7, NFR-P1, NFR-C1 of add-subscription-limit-gate
**Notes**: Daemon conditions (ADR 0019) are the daemon's own setup, held in memory and closed by a probe; a provider condition is an account's, held in the tracker and closed by time or a human (design D5, D6). The feed asks one question over both.

#### Scenario: A recorded hold stops further claims
- **WHEN** a slot's round ends on a quota hold covering every model and ten ready tasks remain
- **THEN** the feed claims none of them until the condition's time has come or it is closed

#### Scenario: A second daemon of the same account claims nothing
- **WHEN** another daemon of the same account reads the condition on its next cycle
- **THEN** it claims nothing and launches no agent

#### Scenario: A daemon of another account keeps claiming
- **WHEN** a condition of one account is in force and a daemon is configured with another account for that executor
- **THEN** that daemon claims as usual

#### Scenario: A closed condition is seen within one cycle
- **WHEN** a human closes the condition task
- **THEN** the feed claims on its next cycle

#### Scenario: A family condition does not stop the feed
- **WHEN** only a condition covering one model family is in force
- **THEN** the feed claims as usual

#### Scenario: A working slot stops before its next covered round
- **WHEN** a condition covering every model comes into force while a slot is between two rounds
- **THEN** the slot's next round is not started and the slot ends on the provider-hold result

#### Scenario: The conditions are read once per cycle
- **WHEN** the feed selects among fifty ready tasks
- **THEN** the open conditions were listed once

### Requirement: A held task is skipped by the daemons its condition holds
The feed SHALL skip a ready task held by a condition that is in force for the daemon, and SHALL
treat a task held by any other condition, or by one no longer in force, as an ordinary returned
task: ahead of fresh work and outside the WIP limit.
**Implements**: FR9, G4, M3, M4 of add-subscription-limit-gate

#### Scenario: A held task is not claimed again by the held account
- **WHEN** a task is held by a family condition in force for the daemon
- **THEN** the feed does not claim it and claims the next eligible task

#### Scenario: Another account's daemon takes the held task first
- **WHEN** a task is held by a condition of an account the daemon does not run under
- **THEN** the daemon claims it ahead of fresh tasks

#### Scenario: The interrupted task is first after the hold
- **WHEN** the condition holding a task is closed and fresh tasks are ready
- **THEN** the held task is claimed before any fresh one and resumes with the attempt number it had

### Requirement: The head-zone pick never puts a fresh task before a returned one
The feed and bare `take` SHALL draw their head-zone pick among the returned candidates while
any is eligible, and among the fresh candidates only when none is. A fresh task SHALL never be
the first claim candidate while a returned one is eligible, whatever the draw and whether or
not the WIP limit admits fresh work.
**Implements**: FR19, M3, M4 of add-subscription-limit-gate; FR6, FR9 of add-factory-serve
**Notes**: The pick is the random choice among the first K eligible tasks that keeps several instances from reaching for one head (`tracker/tracker-take`, "Bare auto mode takes the head of the queue"); a held task given back is a returned one.

#### Scenario: A returned task leads whatever the draw
- **WHEN** one returned task and five fresh tasks are eligible, the WIP limit admits fresh work, and the pick draws each value it can
- **THEN** the returned task is the first claim candidate every time

#### Scenario: Several returned tasks are drawn among themselves
- **WHEN** three returned tasks and five fresh tasks are eligible
- **THEN** the first claim candidate is one of the three returned tasks, the other two follow, and every fresh task comes after them

#### Scenario: Fresh tasks are drawn when nothing is returned
- **WHEN** only fresh tasks are eligible and the WIP limit admits them
- **THEN** the first claim candidate is drawn among the first K fresh tasks
