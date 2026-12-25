# Spec Delta: observability/tracker-board

## ADDED Requirements

### Requirement: An open task shows the shape of its thread
Each row of an open task SHALL carry the tracker shape the core reads from the task's thread. A task whose shape is claim pending, claim abandoned or index lagging SHALL be shown under that shape by name, in the text render and in the `--json` document, and SHALL NOT be shown as plainly working. The board SHALL NOT classify a thread by itself.
**Implements**: FR5, NFR-O1, UX1 of model-task-coordination
**Notes**: The board still judges no staleness. A shape is a fact of the thread, and whether a claim is stale is the reaper's observation over time.

#### Scenario: A lagging index is named on the board
- **WHEN** a task wears the working label and its thread reads claim, park
- **THEN** its row is shown as index lagging behind the park, in text and in JSON

#### Scenario: A claimed task is shown as before
- **WHEN** a task wears the working label and its thread has a live claim and no open boundary
- **THEN** its row shows the holder and the claim freshness, as the Working column does today

### Requirement: The board prints the intake answer of the core
The eligibility annotation of a Ready row SHALL be the intake answer the core gives for that task, with the reason and its deadline taken from the answer. A ready-labelled task whose shape is not in the queue SHALL be annotated as not in the queue with the name of its shape, and SHALL be counted under that reason in the summary.
**Implements**: FR16, FR17, UX2 of model-task-coordination
**Notes**: The precedence of "Ready column with eligibility annotations" stands: in backoff, then finished, then held, then WIP-held. "Not in the queue" is checked before all four.

#### Scenario: A ready task with a live claim is annotated as not in the queue
- **WHEN** the ready queue holds a task that still carries a live claim
- **THEN** its Ready row is annotated as not in the queue, as an abandoned claim, and it is excluded from the eligible-now count

#### Scenario: The annotation and the feed's selection cannot differ
- **WHEN** the board and the feed evaluate the same queue with the same inputs at the same instant
- **THEN** the board's annotations and the answers of the feed's selection are equal for every task
