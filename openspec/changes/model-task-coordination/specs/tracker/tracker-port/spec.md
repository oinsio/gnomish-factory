# Spec Delta: tracker/tracker-port

## MODIFIED Requirements

### Requirement: Abort count resets on durable progress
Every adapter SHALL report `AbortFacts.count` as the number of abort
markers recorded strictly after the latest durable-progress marker; abort
markers at or before that marker SHALL NOT be counted. When no durable-progress
marker exists on the task, the count SHALL be the number of all abort markers
on the task, whichever instance recorded them. This holds identically for the
`listReady` feed and for `fetchTask`.
**Implements**: FR3 of fix-abort-progress-reset; FR4 of model-task-coordination
**Notes**: Before model-task-coordination the count with no progress marker fell back to a "claim-streak" rule, which the GitHub adapter applied in `fetchTask` only (design D5 of model-task-coordination). The rule itself is "The abort count of a thread has one rule" in `lifecycle/task-coordination`.

#### Scenario: Progress before an abort resets the count to one
- **WHEN** a claim is followed by a durable progress and then a single abort
- **THEN** the reconstructed abort count is one

#### Scenario: Aborts before progress are excluded
- **WHEN** two aborts are followed by a durable progress and then one abort
- **THEN** the reconstructed abort count is one, counting only the abort after
  the progress

#### Scenario: No progress marker preserves the historical count
- **WHEN** a claim aborts twice with no durable progress recorded
- **THEN** the reconstructed abort count is two (the pre-progress fallback is
  unchanged)

#### Scenario: No progress marker counts the aborts of every instance
- **WHEN** instance A aborts a task, instance B claims it and aborts it too, and no durable progress was recorded
- **THEN** `fetchTask` and `listReady` both report an abort count of two

## ADDED Requirements

### Requirement: An adapter delivers the thread and concludes nothing
`fetchTask`, `listReady` and `listOpen` SHALL deliver for each task its thread: the state labels present, the markers in posting order and the replies between them. An adapter SHALL NOT report a holder, an abort count, a boundary, a returned, finished or held fact, a shape or a logical state of its own: each is the answer the core reads from the delivered thread.
**Implements**: FR8, G2 of model-task-coordination
**Notes**: The requirements of this capability that name a fact of a task ("Task facts from fetchTask", "Open-task listing with claim versions") keep their meaning: the fact is what the core reads from the thread the operation delivered.

#### Scenario: An adapter cannot state a fact the thread does not give
- **WHEN** an adapter is written against the port
- **THEN** the types it returns carry the thread and the task's own text, and offer no place for a derived fact

#### Scenario: A combination the adapter cannot interpret is still delivered
- **WHEN** a task wears labels and markers in a combination no rule expects
- **THEN** the adapter delivers the thread as it is, and the core classifies it

### Requirement: The removal of a stale claim and the index repair are planned by the core
`removeStaleClaim` and `repairIndex` SHALL act on what the core plans from the thread the adapter read again: which claim marker to remove, which marker to write and which labels follow. An adapter SHALL keep the order of its own writes and SHALL decide none of the three.
**Implements**: FR7, FR8 of model-task-coordination

#### Scenario: A thread that moved since it was observed is left alone
- **WHEN** the thread read again differs from the observation the caller passed in the fact the operation acts on
- **THEN** the core plans nothing, and the adapter writes nothing and reports the present facts

#### Scenario: Both adapters name the observed shape alike
- **WHEN** the index of a task is repaired on the in-memory adapter and on the GitHub adapter
- **THEN** both repair markers carry the same phrase for the observed shape, given by the core

### Requirement: A beat is taken only for the tenure that holds the live claim
`heartbeat` SHALL take the tenure it beats for. An adapter SHALL refresh the claim marker only when the live claim of the task's thread is that tenure, and SHALL answer that the claim is gone otherwise.
**Implements**: FR12, FR8 of model-task-coordination
**Notes**: Before model-task-coordination the operation took the task alone. The GitHub adapter compared the live claim with its own instance, and the in-memory adapter beat any live claim (design D3, D4).

#### Scenario: A beat for a claim another instance took is claim-gone
- **WHEN** the claim of instance A on a task was removed, instance B claimed the task, and A beats under its former tenure
- **THEN** the result reports the claim as lost on the in-memory adapter and on the GitHub adapter, and B's claim marker is not refreshed

#### Scenario: A beat under the live tenure refreshes the claim
- **WHEN** the holder beats under the tenure the claim issued
- **THEN** the claim marker carries a new version and the same claim epoch

### Requirement: The in-memory adapter holds no thread rule
The in-memory reference adapter SHALL store for each task its labels, its markers and its replies, and SHALL answer every read by delivering that thread. It SHALL keep no counter, no holder and no state beside the thread.
**Implements**: FR9 of model-task-coordination
**Notes**: Its `release` still removes its own claim marker, and the GitHub adapter's still writes nothing. That difference is the physics of the medium, which `TrackerReleaseContract` pins, and it is no rule of the thread.

#### Scenario: A fact of the in-memory adapter is the core's answer
- **WHEN** a task of the in-memory adapter is aborted twice by two instances and then fetched and listed
- **THEN** both reads report the count the core reads from the stored thread, and the adapter holds no count of its own

#### Scenario: The harness seeds markers
- **WHEN** a spec prepares a task of the in-memory adapter in a given situation
- **THEN** it seeds labels and markers, and the facts follow from them

### Requirement: Contract suite covers the thread
The shared contract spec suite SHALL verify on every adapter that each write operation followed by a read delivers the thread the write implies: the marker of its kind in last position, the labels of the transition table, and for a claim the live claim of the claimant. It SHALL verify that a task marked as held twice under one tenure carries one held marker.
**Implements**: FR19 of model-task-coordination
**Notes**: How a medium replaces the earlier held marker is its own: the GitHub adapter by the identity of the marker comment, the in-memory adapter by the position it stored with the claim (design D3).

#### Scenario: A second held mark under one tenure leaves one held marker
- **WHEN** the contract suite marks a claimed task as held twice under one tenure
- **THEN** the delivered thread carries one held marker, with the condition of the second mark

#### Scenario: Every write is read back as its marker
- **WHEN** the contract suite claims, records progress, aborts, parks, finishes, acknowledges, marks held, removes a stale claim and repairs the index on an adapter
- **THEN** after each write the delivered thread ends in the marker of that write, and its labels are those the transition table gives

#### Scenario: The suite passes on both shipped adapters
- **WHEN** the suite runs against the in-memory adapter and against the GitHub adapter over its stand-in
- **THEN** every property passes without an exemption for either adapter
