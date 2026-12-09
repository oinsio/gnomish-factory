# git/git-task-persistence

## ADDED Requirements

### Requirement: A verifiable round close carries the round's decision request
A sandboxed round whose stage executor completed with a decision request SHALL close under the
verifiable snapshot subject only with that request at the round's answer path in the snapshot's
tree, whichever executor ran the round and however it stated the request. The
interrupted-verification resume SHALL raise from that file the question the live round raised.
**Implements**: FR17, NFR-R3 of add-subscription-limit-gate
**Notes**: An agent round's request is at that path already; a `program` or built-in round states it in its result or in a scratch file, so the factory writes it there before the close (design D13). The resume is the one of `lifecycle/task-branch-contract`, "An interrupted verification is InProgress with one recovery owner".

#### Scenario: A request stated in a result reaches the snapshot
- **WHEN** a sandboxed round's program completes with a decision request stated in its result
- **THEN** the registered snapshot carries the verifiable subject and its tree holds the request at the round's answer path

#### Scenario: A program round's question survives a kill before its record
- **WHEN** a factory dies after the round close of a sandboxed round whose program completed with a decision request, before the round's record lands
- **THEN** the resuming instance runs no stage executor and raises the question and options the live round raised

#### Scenario: A consult hold keeps the question it was asked
- **WHEN** the consult on a sandboxed program round's question ends on a `quota` hold and the task is picked up after the hold
- **THEN** the program is not run again for that question, the consult is asked the same question, and the decision count before it is unchanged

#### Scenario: A round with no question leaves no answer file
- **WHEN** a sandboxed round's program completes with no answer
- **THEN** the registered snapshot's tree holds no file at the round's answer path

#### Scenario: A held stage round closes unverifiable and records nothing
- **WHEN** a sandboxed stage round's executor result is a `quota` hold on two consecutive pickups
- **THEN** each pickup leaves the register on that round's unverified snapshot, and the state file at the register is unchanged: no attempt, no stop
