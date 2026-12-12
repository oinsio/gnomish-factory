# Spec Delta

## ADDED Requirements

### Requirement: A guard is read before the sweep removes it
Before the sweep or the aged reaper removes a guard, whatever the role of its box, it SHALL read the guard's denial records, and when the guard holds any it SHALL report their number and destinations in the factory log as one coded warning naming the task key. A guard that cannot be read SHALL be removed all the same.
**Implements**: FR18, NFR-O3, NFR-R5 of fix-egress-denial-channel
**Notes**: The sweep reads no task branch, so the line reports what the guard held; some of it may already be in the task's record.

#### Scenario: An aged kept box's denials are reported before it is removed
- **WHEN** the aged reaper disposes a kept round box whose guard holds two denial records
- **THEN** one warning names the task key, the number two and the destinations, and the guard is removed after it

#### Scenario: A guard with no denial is removed quietly
- **WHEN** the sweep removes a guard that holds no denial record
- **THEN** no warning about denials is written

#### Scenario: An unreadable guard does not block the removal
- **WHEN** the guard's log cannot be read
- **THEN** the removal proceeds and one line says the guard was removed unread

#### Scenario: An orphaned check box's guard is read too
- **WHEN** the sweep removes the guard of a verification or judge box its owner left
- **THEN** the guard is read and reported like a round box's
