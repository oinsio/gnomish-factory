# factory-serve — delta for harden-verification-integrity

## ADDED Requirements

### Requirement: Too little runtime free space is a daemon condition
Before a box is created the factory SHALL read the container runtime's free bytes and inodes. Under the configured thresholds it SHALL first dispose its own unowned leftovers and read again; still under, it SHALL raise the runtime-disk daemon condition: no new task is taken while it holds, no task is parked for it and no attempt is charged.
**Implements**: FR14 of harden-verification-integrity
**Notes**: Level by ADR 0019: the truth belongs to the host. Defaults are 10 % of bytes and 5 % of inodes free, set in the host file; the condition recovers through its own probe like the other daemon conditions.
**Notes**: "Before a box is created" covers every box of a run — the round box, the verification box, a judge or program request's box — so the condition can be met after a round was registered.

#### Scenario: A full runtime met in mid-run leaves the round resumable
- **WHEN** the runtime's free space is under its threshold as the verification box of an already registered round is about to be created
- **THEN** the run ends as an unmet operator precondition and not as a check that could not be verified: the round box stays kept, no attempt is burned, the task is not escalated, and the next pickup re-verifies from the attempt commit

#### Scenario: take and run report the condition as the other preconditions
- **WHEN** `gnomish take` or `gnomish run` meets the runtime-disk condition
- **THEN** it prints the condition's operator line and exits with the code of an unmet operator precondition, with no attempt burned

#### Scenario: A full runtime holds the feed
- **WHEN** a slot is about to create a box and the runtime's free space is under its threshold after the daemon's own leftovers were disposed
- **THEN** the runtime-disk condition is raised, the feed takes no new task, and the task in the slot is returned with no attempt burned

#### Scenario: Leftovers are reclaimed before the condition is raised
- **WHEN** free space is under the threshold and disposing the daemon's own unowned leftovers brings it above
- **THEN** no condition is raised and the box is created

#### Scenario: The condition clears when space is back
- **WHEN** the condition holds and its probe later reads free space above the threshold
- **THEN** the condition clears and the feed takes tasks again

#### Scenario: The condition names what to do
- **WHEN** the runtime-disk condition is raised
- **THEN** its operator line names the free and the required space and the command that shows what holds the space
