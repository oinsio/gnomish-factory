# tracker/tracker-port

## ADDED Requirements

### Requirement: Condition tasks are a port surface
The port SHALL expose condition tasks beside tasks: `listConditions` returns every open condition
task with its record as written; `recordCondition` creates one or replaces the record of an open
one; `closeCondition` closes one and is a no-op on a closed one; `callHumanOnCondition` puts an
open one into the tracker's needs-human state. The port SHALL fold, compare and judge nothing:
which conditions are one, and which is in force, is core policy.
**Implements**: FR16, NFR-P1 of add-subscription-limit-gate
**Notes**: The record's fields and the in-force rule are the `lifecycle/provider-conditions` capability's.

#### Scenario: A recorded condition is listed
- **WHEN** a condition is recorded and the open conditions are listed
- **THEN** the listing contains it with the record that was written

#### Scenario: A closed condition is not listed
- **WHEN** a condition is closed, by the factory or by a human, and the open conditions are listed
- **THEN** the listing does not contain it

#### Scenario: Closing twice equals closing once
- **WHEN** `closeCondition` is called on a condition that is already closed
- **THEN** the call succeeds and nothing changes

#### Scenario: Two records of one account are both listed
- **WHEN** two conditions are recorded for one executor and account
- **THEN** the listing contains both, unfolded

#### Scenario: A called human is visible on the listing
- **WHEN** `callHumanOnCondition` is called on an open condition and the open conditions are listed
- **THEN** the listing reports that condition as having called a human

#### Scenario: Listing conditions costs no read per task
- **WHEN** the open conditions are listed in a tracker holding fifty ready tasks
- **THEN** no task is read

### Requirement: A condition task is never a task
No task reading SHALL report a condition task: `listReady` and `listOpen` SHALL omit it whatever
state labels it wears, `fetchTask` SHALL report it as `Gone`, and `claim` SHALL never acquire
it.
**Implements**: FR15 of add-subscription-limit-gate

#### Scenario: A condition that called a human is not an open task
- **WHEN** a condition task is in the needs-human state and the open tasks are listed
- **THEN** the listing does not contain it

#### Scenario: A condition wearing the ready state is not a ready task
- **WHEN** a human puts the ready state on a condition task and the ready tasks are listed
- **THEN** the listing does not contain it

#### Scenario: A condition task fetched as a task is gone
- **WHEN** `fetchTask` is called with the reference of a condition task
- **THEN** the reported state is `Gone`

### Requirement: A claimed task can be marked as held by a condition
The port SHALL expose `markHeld(ref, condition, note)`: under the caller's claim it SHALL record
on the task which condition holds it, with the note as the human-readable text, and SHALL change
no state. Each `listReady` entry SHALL carry the condition the task is held by: the one of its
latest held marker when no claim followed that marker, and none otherwise.
**Implements**: FR9, FR16, NFR-O2 of add-subscription-limit-gate
**Notes**: The fact is the adapter's, the skip is core policy, as for the returned fact ("Ready listing carries the returned fact").

#### Scenario: A held task is listed with its condition
- **WHEN** a task is marked as held by a condition, its claim is released and the task is ready again
- **THEN** its `listReady` entry names that condition

#### Scenario: A later claim clears the held fact
- **WHEN** a task marked as held is claimed again and returns to the ready state without a new marker
- **THEN** its `listReady` entry names no condition

#### Scenario: Marking changes no state
- **WHEN** a claimed task is marked as held
- **THEN** its state is still `Working` under the same holder and its abort facts are unchanged

#### Scenario: The held fact costs no extra read
- **WHEN** the ready tasks are listed
- **THEN** the held fact is derived from the history the listing already reads

### Requirement: Contract suite covers the condition surface
The port contract suite SHALL bind every adapter to the condition surface: recording, listing,
closing, the called-human state, the exclusion of condition tasks from every task reading, the
held marker and its ready-listing fact. Both adapters SHALL pass it unchanged.
**Implements**: FR16 of add-subscription-limit-gate

#### Scenario: Both adapters pass the condition contract
- **WHEN** the condition contract is run against the in-memory adapter and against the GitHub adapter
- **THEN** every feature passes on both
