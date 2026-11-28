# factory-serve — delta for harden-verification-integrity

## ADDED Requirements

### Requirement: Too little runtime free space is a daemon condition
Before a box is created the factory SHALL read the container runtime's free bytes and inodes. Under the configured thresholds it SHALL first dispose its own unowned leftovers and read again; still under, it SHALL raise the runtime-disk daemon condition: no new task is taken while it holds, no task is parked for it and no attempt is charged.
**Implements**: FR14 of harden-verification-integrity
**Notes**: Level by ADR 0019: the truth belongs to the host. Defaults are 10 % of bytes and 5 % of inodes free, set in the host file; the condition recovers through its own probe like the other daemon conditions.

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
