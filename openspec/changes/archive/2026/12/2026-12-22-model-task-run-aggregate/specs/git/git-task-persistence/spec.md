# Spec Delta: git/git-task-persistence

## ADDED Requirements

### Requirement: The state file records the stage visit
`state.json` SHALL carry the current stage visit as `visit` with a `number` and an `openedBy`
word, one of `started`, `advanced`, `approved`, `decided`, `resumed`. The number SHALL count the
task's visits from 1 and SHALL rise by one in each commit that opens a visit: the start commit, a
passing round commit of an `auto` stage that is not the last, the decision commit, the approval
commit and the resumed commit that consumes an escalation. No other commit SHALL change it.
**Implements**: FR1 of model-task-run-aggregate
**Notes**: The commits are the ones "Outcome protocol in task.json" names as beginning a visit, with the start and the advancement.

#### Scenario: The start commit opens visit one
- **WHEN** a task is started
- **THEN** `state.json` carries `visit` with number 1 and `openedBy` `started`

#### Scenario: An advancing pass opens the next visit in its own commit
- **WHEN** a round of an `auto` stage that is not the last passes during visit 3
- **THEN** that round's commit records the next stage as the position and `visit` with number 4 and `openedBy` `advanced`

#### Scenario: A decision opens a visit on the same stage
- **WHEN** a decision is appended for a task parked at a stage during visit 2
- **THEN** the decision commit records the same stage as the position and `visit` with number 3 and `openedBy` `decided`

#### Scenario: A return with no reply opens a visit
- **WHEN** a task parked by an escalation is returned with no reply and resumes
- **THEN** the resumed commit records `visit` with the next number and `openedBy` `resumed`

#### Scenario: A retried abort opens no visit
- **WHEN** a task whose recorded outcome is aborted is returned and resumes
- **THEN** the resumed commit records the same `visit` number and `openedBy` as the commit before it

#### Scenario: An approval opens a visit
- **WHEN** a gate is approved and a stage follows it
- **THEN** the approval commit records `visit` with the next number and `openedBy` `approved`

#### Scenario: A failed round opens no visit
- **WHEN** a round fails verification with attempts left
- **THEN** the round commit records the same `visit` number and `openedBy` as the commit before it

#### Scenario: Every opening word survives the wire
- **WHEN** a state carrying each `openedBy` word in turn is written and read back
- **THEN** the read state carries the same word, and an unknown word is a located read error

#### Scenario: A version 2 state file with no visit is unreadable
- **WHEN** a `state.json` that carries `"version": 2` and no `visit` field is read
- **THEN** the read fails with an error that names the file and the missing field, and the branch classifies as `Corrupt`

### Requirement: A round record names its visit
Each entry of `attempts[]` in `state.json` SHALL carry `visit`, the number of the stage visit the
round ran in. A passing round that advances the task SHALL be recorded under the visit it ran in,
in the commit that opens the next one.
**Implements**: FR2 of model-task-run-aggregate

#### Scenario: A passing round keeps the number of the visit it ran in
- **WHEN** a round passes during visit 3 and the task advances
- **THEN** the round's entry carries `visit` 3 while the state's `visit` number is 4

#### Scenario: A run that starts on such a state begins the new visit empty
- **WHEN** a run starts from a state whose `visit` number is 4 and whose every round entry carries `visit` 3
- **THEN** the stage runs its first round as round zero with no prior feedback

### Requirement: A lifecycle write asks the task run what its event changes
A lifecycle write SHALL read the task run at the registered commit, SHALL ask the run what the
event changes, and SHALL land that answer in one commit over the commit it read. The events are a
return with a reply, a return with none, an arbiter's decision, an approval and an outcome. The
port SHALL take the event and no state a caller computed, and the adapter SHALL hold no rule of
what an event changes.
**Implements**: FR14, G7 of model-task-run-aggregate
**Notes**: The creation of a task is no event of an existing run and keeps its own port method; the receipt of a tracker write and the cleanup are steps of the delivery sequence and keep theirs.

#### Scenario: Both media land the same documents for one event
- **WHEN** each lifecycle event is applied to the same recorded run through the worktree medium and through the object medium
- **THEN** the two commits carry the same `task.json` and the same `state.json`, under the same commit subject

#### Scenario: A refused event writes nothing
- **WHEN** an event the run refuses is applied: a return of a tip that records no outcome, an approval away from its gate, a reply on an outcome that is no escalation
- **THEN** no commit lands, neither ref moves, and the refusal names what the tip records

#### Scenario: An event is decided on the commit it replaces
- **WHEN** a caller read a run, another writer moved the branch, and the caller applies an event
- **THEN** the event is decided on the commit the write reads, and a write whose commit was replaced before its ref transaction lands nothing

#### Scenario: The last escalation is carried by the run on both media
- **WHEN** an outcome that is no escalation is recorded for a run that carries an earlier escalation report
- **THEN** the commit keeps that report as the last escalation, on both media, and an escalated outcome replaces it

#### Scenario: An outcome the run already records lands no commit
- **WHEN** an outcome event is applied to a run that records the same outcome with the same mark
- **THEN** no commit lands and the run is answered unchanged

## MODIFIED Requirements

### Requirement: State-file JSON contract v1
`task.json` and `state.json` SHALL carry `"version": 2` and follow status-report v1 conventions (camelCase, ISO-8601 UTC, millisecond durations, sealed types via `"type"`). Readers SHALL ignore unknown fields; an unknown version SHALL refuse resume and the inspection commands (`status`/`usage`) alike, with a clear error naming the file and the unsupported version. Status-report DTOs SHALL NOT be reused.
**Implements**: FR10 of make-checkpoint-gate-durable; FR4 of add-git-workflow; FR14, FR15, FR16, FR17 of define-executor-contract; FR4, NFR-R2 of model-task-run-aggregate
**Notes**: `awaitingApproval` and the attempt `stop` are pre-release amendments under version 1: no released branch carries either token, and an older build reading a newer tip fails closed as an unreadable envelope.
**Notes**: The equivalence with the live report is anchored by `status-report-v1.reference.json`.
**Notes**: Version 2 is the format of release 0.2.0, in which `state.json` records the stage visit. The heading keeps its first name; `docs/adr/0025-breaking-changes-below-1-0.md` gives the policy and `docs/releases/v0.2.0.md` the steps for a version 1 branch.

#### Scenario: Unknown version refuses resume
- **WHEN** `state.json` carries a version other than 2
- **THEN** resume stops with an error naming the file and the unsupported version

#### Scenario: Every position and stop variant round-trips
- **WHEN** each `Position` variant and each attempt stop variant is written to `state.json` and read back
- **THEN** the value read equals the value written, for every variant the sealed hierarchies permit, with no hand-listed subset

#### Scenario: Equivalence with the live report
- **WHEN** the same task history is rendered from events and from the persisted files
- **THEN** the two StatusReports are equivalent per the reference contract

#### Scenario: An attempt without a stop reads as none
- **WHEN** an attempt record in `state.json` has no `stop` field
- **THEN** it reads with stop `none`

#### Scenario: Unknown version refuses the inspection commands
- **WHEN** `status` or `usage` reads a `task.json` or `state.json` carrying an unsupported version
- **THEN** the command refuses with an error naming the file and the unsupported version

#### Scenario: Every participant entry round-trips
- **WHEN** a round with a `transform` entry carrying cost, a `verdict` entry without cost and an `ABSENT` entry is written and read back
- **THEN** the read record equals the written one, the absent cost stays absent and the `ABSENT` entry's model map stays empty

#### Scenario: The snapshot round-trips with its position
- **WHEN** a state whose `totals` carries `rounds`, `through` and an incomplete cost is written and read back
- **THEN** the read snapshot equals the written one

#### Scenario: A branch of release 0.1.0 is refused by its version
- **WHEN** a pickup meets a task branch whose `state.json` and `task.json` carry `"version": 1`
- **THEN** the branch classifies as `UnsupportedVersion`, the task parks once with a diagnosis naming the file and the version, and no round runs

#### Scenario: A delivered branch of release 0.1.0 stays Delivered
- **WHEN** a branch written by release 0.1.0 whose register names its cleanup commit is classified, by a pickup or by `gnomish status`
- **THEN** the shape is `Delivered`, and no commit lands

#### Scenario: A delivered task whose record cannot be read parks once
- **WHEN** a pickup claims a task whose branch is `Delivered`, whose finish never reached the tracker, and whose completed commit carries a state file of an unsupported version or one that cannot be read
- **THEN** the task parks once with a report that says it was delivered and names the file and the fault, no abort is counted, no round runs and no commit lands

#### Scenario: The steps of the release notes restart a refused task
- **WHEN** an operator applies to a refused version 1 branch the steps `docs/releases/v0.2.0.md` gives, and a pickup claims the task
- **THEN** the task starts at its first stage in visit 1 on a version 2 branch
