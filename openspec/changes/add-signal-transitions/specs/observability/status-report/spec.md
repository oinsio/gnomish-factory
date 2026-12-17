# Spec Delta: observability/status-report

## ADDED Requirements

### Requirement: The status document shows the visit and the transitions
The status JSON and the status text SHALL show the current visit's number and opening, and, when
any transition was taken, each rule's count against its limit, the task count against its limit
and the lifetime total. A task with no transition SHALL show the visit alone.
**Implements**: FR16 of add-signal-transitions

#### Scenario: A task after two transitions shows its counts
- **WHEN** a task took two transitions of one rule since the last human act
- **THEN** the status text shows that rule as 2 of its limit, the task count as 2 of its limit, and the visit as opened `signalled`

#### Scenario: A task with no transition shows no counts
- **WHEN** a task took no transition
- **THEN** the status shows the visit and no transition section

#### Scenario: A parked task shows the pending signal of its gate
- **WHEN** a task waits at a gate with a pending signal
- **THEN** the status shows the signal and the stage an approval leads to
