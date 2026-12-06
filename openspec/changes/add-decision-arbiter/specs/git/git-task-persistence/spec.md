# git/git-task-persistence

## ADDED Requirements

### Requirement: Decision records carry author and scope additively
The decision record wire shape SHALL gain `scope` (one of item, stage,
task; absent reads as task) and `supersedes` (optional reference to an
earlier decision) additively under contract v1; existing documents parse
unchanged. An arbiter decision's `author` SHALL be the registry name of the consult's
executor, beside `tracker` and `operator` for human decisions.
**Implements**: FR9 of add-decision-arbiter

#### Scenario: Old documents parse unchanged
- **WHEN** a task.json written before this change is read
- **THEN** its decisions read with scope task and no supersedes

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
