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

### Requirement: A state file without a visit record reads as before
A `state.json` with no `visit` field SHALL be read without error. Its rounds SHALL be treated as
the rounds of the current visit unless the last of them passed and the position is at a stage, in
which case they SHALL be treated as the rounds of a closed visit.
**Implements**: FR4, NFR-R2 of model-task-run-aggregate
**Notes**: This is the rule the engine applied to every state before the visit was recorded.

#### Scenario: A legacy state after a pass starts the next stage clean
- **WHEN** a state with no `visit` field holds a position at a stage and a last round that passed
- **THEN** a run from it starts that stage at round zero with an empty round history

#### Scenario: A legacy state mid-visit keeps its rounds
- **WHEN** a state with no `visit` field holds a last round that failed verification
- **THEN** a run from it continues with those rounds as the current visit's history

#### Scenario: The previous release reads a state that carries the visit
- **WHEN** a reader that knows no `visit` field reads a state written with one
- **THEN** it reads the position, the counters and the rounds unchanged
