# Delta: sandbox/execution-environment

## ADDED Requirements

### Requirement: A kept box is settled after the lifecycle write that continues its task
In the container medium no step SHALL remove a kept box before a lifecycle write. When a return or
an approval changed the run, the boxes an earlier tenure left SHALL be settled after that commit
and before the continuation runs, by the preparation every resume of a tip with no recorded
outcome runs. A return or an approval that changed nothing, or that was refused, SHALL leave the
kept box as it was.
**Implements**: FR17, NFR-R3, G9 of model-task-run-aggregate
**Notes**: A kept box is never started again and no commit of a box enters the branch, so a factory commit written while the box exists cannot diverge from it; the box of a round that closed owes the branch nothing.

#### Scenario: A continued task settles its kept box before its first round
- **WHEN** a container task parked with its box kept is returned with a reply, returned with none where the park asks no question, or approved at its gate
- **THEN** the commit that records the event lands first, the kept box is then settled and removed, and the box of the first round is created from a tip that contains that commit

#### Scenario: An approval of the last gate removes the kept box
- **WHEN** a container task parked at the gate of its last stage is approved, by `run --resume` or by `take`
- **THEN** the approval commit lands first, and the kept box is removed before the task completes, with no salvage

#### Scenario: A return after a round that did not close salvages its box
- **WHEN** a container task parked because its round could not execute is returned while its kept box holds work the branch does not contain
- **THEN** the commit that records the return lands first, the salvage commit lands above it, and the box is removed

#### Scenario: A return that changes nothing keeps the box
- **WHEN** a container task parked by a question is returned with no reply
- **THEN** the task is parked again with its question, no commit lands, and the kept box is still present, guard included

#### Scenario: A refused event keeps the box
- **WHEN** an approval or a return is refused because the tip no longer records what the event needs
- **THEN** no commit lands and the kept box is still present, guard included

#### Scenario: A kill between the write and the settlement converges
- **WHEN** the process dies after the commit of a return or an approval and before the kept box is settled
- **THEN** the next pickup settles the box once and continues, each denial of its guard is recorded exactly once, and a second pass changes nothing

#### Scenario: No step removes a kept box before a lifecycle write
- **WHEN** the production sources are scanned for the disposal of an existing environment
- **THEN** it is called only by the resume preparation and by the delivered cleanup, each after the commit it follows

## REMOVED Requirements

### Requirement: Kept box excludes factory-side branch commits
**Reason**: Its premise, that a later harvest from the kept box would diverge from a tip the box never saw, stopped holding when a kept box became a value that is never started again and whose content is joined onto the tip by the salvage (design D12, D20 and D21 of harden-verification-integrity). The order it required removes the box before the write decides, so a write that changes nothing or refuses leaves a parked task without its box; design D20 of model-task-run-aggregate reverses the order. Fate of each scenario:
- "Escalated-container resume disposes before deciding": dropped (D20): the decision commit lands first. What holds is "A continued task settles its kept box before its first round" in this capability, which keeps the promise that the first box contains the decision.
- "No factory commit lands behind a kept box's back": dropped (D20): a lifecycle commit and a denials commit may land while the box is kept. What holds is "No step removes a kept box before a lifecycle write".
**Migration**: None for an operator. A parked container task keeps its box until the task continues, and a box left by a kill after the commit is settled by the next pickup.
