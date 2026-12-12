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

## MODIFIED Requirements

### Requirement: Sweep decision matrix
The sweep SHALL decide per object by ownership × role × state — the decision matrix, whose rows are this requirement's scenarios — and escalation SHALL be one-way, running → stopped → disposed, each step reversible-cheaper than the next. The main box and its volume are the only possible holders of un-harvested work and SHALL never be disposed directly from the running state.
**Implements**: FR4, NFR-S2, NFR-C1 of add-serve-sandbox-lifecycle; FR12 of harden-verification-integrity; FR17, NFR-R4 of fix-egress-denial-channel
**Notes**: The guard of a kept main box holds the only copy of an interrupted round's denials until a resume records them, which is why it follows its box; every other guard, and judge, verification, and seed-helper objects are reconstructible by construction and never hold durable work; the seed helper only writes into a task volume that is itself a separate, independently governed object.
**Notes**: An unrecognized role is a factory-labelled object this build cannot classify, for example one created by a newer build.
**Notes**: Roles are lifecycle-level concepts; how each runtime adapter realizes them (naming, labels) is that adapter's contract — for the container adapter, see `execution-environment`.

#### Scenario: An alive object is untouched in any role and state
- **WHEN** the sweep evaluates an object, of any role and in any state, that the ownership verdict finds owned
- **THEN** the object is untouched

#### Scenario: An unowned stopped main box is left to the aged reaper
- **WHEN** the sweep evaluates an unowned stopped main box
- **THEN** the box is neither restarted nor disposed by the matrix, and its fate is left to the aged reaper

#### Scenario: Unowned guard removed at once
- **WHEN** the sweep finds an unowned guard whose environment key names no listed main box container
- **THEN** the guard is disposed immediately without waiting for any age threshold

#### Scenario: A kept box's guard is aged with its box
- **WHEN** the sweep finds an unowned guard whose environment key names a listed main box container
- **THEN** the guard is stopped if running and is not disposed on sight; the aged reaper removes it with its box's objects, after reading it

#### Scenario: An unrecognized object is removed by its own name
- **WHEN** the aged reaper disposes an unowned object of an unrecognized role
- **THEN** the object is removed by its own name, never through its environment key, since its name matches no known pattern and the key's own objects belong to something else

#### Scenario: Abandoned running box is stopped, not destroyed
- **WHEN** an instance dies mid-task and a sibling's sweep tick finds the running box after the reaper removed the dead instance's claim
- **THEN** the box is stopped and box, volume, and network remain; a later resume salvages un-harvested work from the volume

#### Scenario: Unowned judge box removed at once
- **WHEN** the sweep finds an unowned judge box or verification box
- **THEN** the object is disposed immediately without waiting for any age threshold

#### Scenario: Orphaned seed helper removed at once
- **WHEN** a runtime restart mid-seed left the one-shot seed-helper container behind unowned
- **THEN** the helper container is disposed immediately, while the task volume it was seeding remains governed by its own matrix row

#### Scenario: An unowned salvage helper or probe is removed at once
- **WHEN** the sweep finds an unowned salvage helper, or a probe older than the minimum age
- **THEN** the container is disposed immediately, with any volume a probe mounted for itself, while the volume a salvage helper was reading remains governed by its own matrix row

#### Scenario: Unrecognized object falls back safely
- **WHEN** the sweep finds an unowned factory-labelled object whose role it cannot classify
- **THEN** the object is stopped if running and left to the aged reaper — never disposed immediately

#### Scenario: Crash residue converges through the same policy
- **WHEN** a crash mid-materialize or mid-dispose left a volume and network with no container
- **THEN** the remnants are classified unowned, left to the aged reaper, and disposed once past the age threshold — no special casing

#### Scenario: A round box waiting for its verdict is untouched
- **WHEN** the sweep evaluates a stopped round box whose stamped tenure is still live while the attempt is verified
- **THEN** the box is owned and untouched, whatever its age
