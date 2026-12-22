# Delta: sandbox/sandbox-egress

## MODIFIED Requirements

### Requirement: Denials of an interrupted round are recorded at resume
Before a factory process removes a kept box, it SHALL read the box's guard. The denials no record of the task's history up to its registered commit reports SHALL be written, once each, to the task's interrupted-round denials by a commit of the factory's own, and a guard holding such denials SHALL be removed by a factory process only after that commit landed. A write that fails SHALL leave the box kept.
**Implements**: FR16, FR17, NFR-R4, NFR-R5, UX6 of fix-egress-denial-channel; FR17 of model-task-run-aggregate
**Notes**: A round no process finished has no attempt record and no escalation to hold its denials, which is why the task holds them.

#### Scenario: An interrupted round's denial reaches the task record
- **WHEN** a factory process is killed in a round after the gnome was refused a destination, and another process resumes the task
- **THEN** a commit written before the resumed round starts records that denial among the task's interrupted-round denials

#### Scenario: A kill between the read and the commit loses nothing
- **WHEN** the resuming process is killed after it read the kept guard and before the denials commit landed
- **THEN** the kept box, guard included, is still present, and the next resume records the denial exactly once

#### Scenario: A guard already recorded adds nothing
- **WHEN** a resume reads a kept guard whose denials an earlier resume recorded and whose removal did not happen
- **THEN** no denial is recorded again, no commit is written, and the guard is removed

#### Scenario: A kept guard with nothing to record goes with its box
- **WHEN** a kept box's guard holds no denial the registered commit does not report
- **THEN** the guard is removed with the rest of the box, and no commit is written for it

#### Scenario: An unreadable kept guard does not block the resume
- **WHEN** a kept box's guard log cannot be read
- **THEN** the resume proceeds, records no denial from it, and logs the box it could not read

#### Scenario: A resume from a recorded outcome reads the kept guard first
- **WHEN** a task whose registered commit records a park is resumed while a kept box's guard holds a denial no record reports
- **THEN** the commit that records the resume lands first, and the denials commit lands above it, before the box is removed and before the first round of the continuation

#### Scenario: A return does not record a closed round's denials again
- **WHEN** a container task parked after a round that recorded a denial is returned, with a reply or with none, and its kept box's guard still holds that denial
- **THEN** no denials commit is written for it, and the box is removed

#### Scenario: Discarded work keeps its denials
- **WHEN** a resume with `--discard-work` finds a kept box whose guard holds a denial no record reports, on a tip that is no interrupted verification
- **THEN** the denial is recorded among the task's interrupted-round denials and the box is removed with its work

#### Scenario: A denials commit that cannot land keeps the box
- **WHEN** the denials commit loses its ref transaction to another writer
- **THEN** the box, guard included, is still present, and a later settlement records the denial exactly once

#### Scenario: A delivered task's kept guard is reported, not recorded
- **WHEN** the cleanup of a delivered task removes a kept box whose guard holds a denial
- **THEN** one coded line names the task key and the denial, no commit is written, and the box is removed
