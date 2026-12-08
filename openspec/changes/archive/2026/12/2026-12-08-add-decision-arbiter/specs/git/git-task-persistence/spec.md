# git/git-task-persistence

## ADDED Requirements

### Requirement: Decision records carry author and scope additively
The decision record wire shape SHALL gain `scope` (stage or task; absent
or unknown reads as task) and `supersedes` (optional: the number of an
earlier record, its position in the task's decision list counted from one) additively under contract v1; existing documents parse
unchanged. An arbiter decision's `author` SHALL be the registry name of the consult's
executor, beside `tracker` and `operator` for human decisions.
**Implements**: FR9 of add-decision-arbiter

#### Scenario: Old documents parse unchanged
- **WHEN** a task.json written before this change is read
- **THEN** its decisions read with scope task and no supersedes

#### Scenario: An unknown scope reads as task
- **WHEN** a decision record carrying a scope token this reader does not know is read
- **THEN** the decision reads with scope task

#### Scenario: A stage scope without a stage reads as task
- **WHEN** a decision record whose scope is stage and which names no stage is read
- **THEN** the decision reads with scope task

#### Scenario: Arbiter decision attributed
- **WHEN** an arbiter verdict is appended
- **THEN** the record's author is the consult executor's registry name, never `tracker`,
  `operator` or the word `arbiter`

### Requirement: Decision append has one owner
Every decision — tracker resume, escalation resume, arbiter verdict — SHALL be built by the
one decision builder, which stamps author and scope, and appended through the one repository
port, preserving the commit-before-acknowledge ordering; both persistence media SHALL receive
identical record content for the same append.
**Implements**: FR10 of add-decision-arbiter

#### Scenario: Both media write identical records
- **WHEN** the same decision is appended in host mode and in container
  mode
- **THEN** the serialized records are field-for-field identical

### Requirement: A recorded escalation keeps the consult it reports
The task record's last escalation SHALL keep, for a decision request, the arbiter's consults
and the spent decision cap the escalation report carries, as optional members; a document
without them SHALL read as a request with no consult and no spent cap.
**Implements**: NFR-O1, UX2 of add-decision-arbiter

#### Scenario: A parked decision request keeps its consult
- **WHEN** a task parks after its arbiter answered that it could not decide and the task record is read back
- **THEN** the last escalation carries the consult with its author, its outcome and its analysis

#### Scenario: A recorded escalation without a consult reads as before
- **WHEN** a task record written before this change holds a decision request as its last escalation
- **THEN** it reads as a decision request with no consult and no spent cap

#### Scenario: A spent cap names its decisions by number
- **WHEN** a task parks with its decision cap spent and the task record is read back
- **THEN** the last escalation's spent cap carries the same decision records the task's decision list holds under those numbers, the superseding links included

#### Scenario: A cap number without a record is left out
- **WHEN** a task record's spent cap names a decision number the document's decision list does not hold
- **THEN** the record reads, and the spent cap carries the decisions its other numbers name
