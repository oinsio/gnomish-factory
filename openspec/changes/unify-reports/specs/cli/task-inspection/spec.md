# Spec Delta: cli/task-inspection

## ADDED Requirements

### Requirement: One usage report stands behind every usage render
The usage of a task SHALL be assembled once, from the rounds the branch records and the totals it records. The text, the JSON and the Markdown of `gnomish usage` SHALL be renders of that one report. A figure that two renders both print SHALL be equal in both. The finish comment's usage block SHALL print the same report.
**Implements**: FR1, FR3, FR13, NFR-O1 of unify-reports
**Notes**: The renders differ in grain: the text prints a row per round, the Markdown a row per stage, the JSON every participant entry. They differ in no figure.

#### Scenario: The three renders agree on a round's tokens and times
- **WHEN** `gnomish usage <task>`, `gnomish usage <task> --json` and `gnomish usage <task> --markdown` read one branch
- **THEN** the tokens, the agent time and the checks time of each stage in the Markdown equal the sums of that stage's rows in the text, and both equal the sums over the participant entries and the checks of the JSON

#### Scenario: The finish comment restates the usage report
- **WHEN** a task is delivered and its finish comment carries the usage block
- **THEN** the rounds, the agent time, the checks time, the tokens and the cost of each stage equal those `gnomish usage <task> --markdown` prints for the same branch

#### Scenario: An unchanged record prints an unchanged report
- **WHEN** the three renders run over a branch whose rounds each record one transform participant with a reported wall time
- **THEN** each render prints what it printed before this requirement, character for character

### Requirement: The agent time of a round has one rule
The agent time of a round SHALL be the sum of the wall times that its `transform` participants reported. It SHALL be unknown when no `transform` participant of the round reported a wall time. The agent time of a stage and of the task SHALL be the sum over the rounds whose agent time is known. Every report that prints an agent time SHALL print this figure.
**Implements**: FR2 of unify-reports
**Notes**: Before this requirement the text render took the first transform participant and the Markdown summed all of them.

#### Scenario: Two transform participants are summed in every render
- **WHEN** a round records two `transform` participants with wall times of 40 seconds and 20 seconds
- **THEN** the text row of the round shows 60000 in `WALL_MS`, and the Markdown counts 1 min for the round in the agent time of its stage

#### Scenario: A round with no reported wall time is unknown in the text
- **WHEN** no `transform` participant of a round reported a wall time
- **THEN** the text row shows `-` in `WALL_MS`, and the Markdown adds nothing for the round to the agent time of its stage

#### Scenario: One reported wall time beside an unreported one is the round's agent time
- **WHEN** a round records two `transform` participants and only one reported a wall time
- **THEN** the agent time of the round is that one wall time in every render

### Requirement: Usage refuses a task record it cannot read as status does
`gnomish usage <task>` SHALL classify the registered commit of the task by the classification `gnomish status <task>` uses. When the task record cannot be read, `gnomish usage` SHALL print the shape report and SHALL exit 7, and SHALL render no usage. A record cannot be read when the classification is `UnsupportedVersion`, `Corrupt` or `Unknown`, and when the record behind the cleanup commit of a delivered task does not read.
**Implements**: FR11, NFR-P1, NFR-R1 of unify-reports
**Notes**: Before this requirement `gnomish usage` exited 1 for such a record, or printed a report for a file that parses and breaks an invariant of the task run. The alteration is declared in the proposal of unify-reports, after the owner's decision of 2026-12-24 that such a record has one exit code.
**Notes**: `gnomish usage` classifies the registered commit and not the tip, because the usage report ends at the registered commit.

#### Scenario: An unsupported version exits 7 in usage
- **WHEN** the registered commit of a task branch carries a `state.json` of a version this build does not read, and the operator runs `gnomish usage <task>`
- **THEN** the command prints the shape report naming `UnsupportedVersion` and exits 7

#### Scenario: A record that does not parse exits 7 in usage
- **WHEN** the registered commit carries a `task.json` that does not parse
- **THEN** `gnomish usage <task>` prints the shape report naming `Corrupt` and exits 7, with no stack trace on the console

#### Scenario: A record that breaks an invariant of the task run exits 7 in usage
- **WHEN** the registered commit carries a `state.json` that parses and holds a word in a round record that this build does not know
- **THEN** `gnomish usage <task>` prints the shape report naming `Corrupt` and exits 7, and renders no usage

#### Scenario: Files that make no run exit 7 in usage
- **WHEN** the registered commit carries a `task.json` that records an outcome and no `state.json`
- **THEN** `gnomish usage <task>` prints the shape report naming `Unknown` and exits 7

#### Scenario: Status and usage answer one branch alike
- **WHEN** `gnomish status <task>` and `gnomish usage <task>` read one branch whose tip is its registered commit and whose record cannot be read
- **THEN** both print the same shape and diagnosis and both exit 7

#### Scenario: A delivered task whose record cannot be read exits 7 in usage
- **WHEN** the tip is the cleanup commit of a delivered task and the record of the commit before it does not parse
- **THEN** `gnomish usage <task>` prints the shape report and exits 7, as a manual resume of that branch does

#### Scenario: The task record is read once
- **WHEN** `gnomish usage <task>` renders a healthy branch
- **THEN** `task.json` of the registered commit is read by one git process

### Requirement: Usage keeps its answer for a record that is not at fault
`gnomish usage <task>` SHALL exit 0 for every branch whose task record reads or is absent. It SHALL render the usage of a delivered task, of a foreign range and of a branch whose register is not an ancestor of its tip from the record of the registered commit. It SHALL render the empty usage report for a branch with no register, and for a registered commit that carries no `state.json` and whose record is not at fault.
**Implements**: FR11 of unify-reports
**Notes**: `gnomish status` exits 7 for a branch with no register and for a register that is not an ancestor of the tip. `gnomish usage` keeps exit 0 for both, as before this requirement: no record is at fault there, and the owner's decision of 2026-12-24 is about a record that cannot be read (design D9 of unify-reports).
**Notes**: Before this requirement `gnomish usage` exited 1 for a registered commit with a `task.json` and no `state.json`, and for one with no factory file. The alteration is declared in the proposal of unify-reports.

#### Scenario: A delivered task still reports its usage
- **WHEN** the tip of the branch is the cleanup commit of a delivered task
- **THEN** `gnomish usage <task>` renders the rounds and totals the commit before the cleanup records, and exits 0

#### Scenario: A foreign range still reports its usage
- **WHEN** the tip stands above a registered commit whose run is parked
- **THEN** `gnomish usage <task>` renders the rounds and totals of the registered commit and exits 0, as `gnomish status <task>` exits 0 for that branch

#### Scenario: A branch with no register reports no round as before
- **WHEN** the clone holds a task branch with factory files at its tip and no register for the task
- **THEN** `gnomish usage <task>` renders the empty usage report and exits 0

#### Scenario: A diverged register still reports the usage it records
- **WHEN** the register names a commit that is not an ancestor of the branch tip and whose record reads
- **THEN** `gnomish usage <task>` renders the rounds and totals of the registered commit and exits 0

#### Scenario: A branch with no recorded progress reports no rounds
- **WHEN** the registered commit carries a `task.json` with no outcome and no `state.json`
- **THEN** `gnomish usage <task>` renders the empty usage report and exits 0, as `gnomish status <task>` exits 0 for that branch

### Requirement: A usage refusal over differing totals names the skipped commits
When `gnomish usage` refuses because the fold of the walked rounds differs from the recorded totals, the refusal SHALL name each commit of the history whose `state.json` the walk skipped, with the reason the read gave. A history that could not be listed SHALL be named in the same place. A refusal SHALL say that the walk skipped no commit only when the history was listed and every commit of it was read.
**Implements**: FR12, NFR-O2, NFR-S1 of unify-reports
**Notes**: A skipped commit still logs its warning. The refusal repeats the names so that the operator reads the cause where the figures are.

#### Scenario: The skipped commit is named beside the two figures
- **WHEN** the last commit of a stage carries a `state.json` that does not parse, later commits are readable, and the operator runs `gnomish usage <task>`
- **THEN** the command renders no report, names the folded and the recorded figures, and names the skipped commit and why it could not be read

#### Scenario: A skipped commit that lost nothing refuses nothing
- **WHEN** a commit in the middle of a stage is skipped and a later commit of the same stage still lists its rounds
- **THEN** the report is rendered from the readable history, as the stable scenario of the usage report asks, and the warning names the skipped commit

#### Scenario: A mismatch with no skipped commit says so
- **WHEN** the fold differs from the recorded totals, the history was listed and every commit of it was read
- **THEN** the refusal names both figures and says that no commit was skipped

#### Scenario: A history that could not be listed is named in the refusal
- **WHEN** git fails to list the commits of the task's history and the recorded totals are not empty
- **THEN** the refusal names both figures and says that the history could not be listed, with the exit code of git, and it does not say that no commit was skipped

### Requirement: The task list says where a task stands in both renders
Each row of the task list SHALL carry one statement of where the task stands: refused with a diagnosis, ended with a recorded outcome, in progress, or not started. The text SHALL print it in the `OUTCOME` column, and the JSON SHALL carry it as the fields `outcome`, `diagnosis` and `inProgress`. The word of a recorded outcome SHALL be the word the status document uses.
**Implements**: FR9, FR10 of unify-reports
**Notes**: The JSON gains the field `inProgress`. Its other fields keep their names and values.

#### Scenario: A running task is in progress in text and in JSON
- **WHEN** the tip of a task branch carries state and records no outcome
- **THEN** the text row shows `in progress` and the JSON row carries `"inProgress": true` and a null `outcome`

#### Scenario: An ended task is not in progress
- **WHEN** the branch records the outcome escalated
- **THEN** the text row shows `escalated` and the JSON row carries `"outcome": "escalated"` and `"inProgress": false`

#### Scenario: A refused shape shows its diagnosis and is not in progress
- **WHEN** the branch has a shape that `gnomish status` refuses to inspect
- **THEN** the text row shows the diagnosis phrase, and the JSON row carries the diagnosis and `"inProgress": false`

#### Scenario: A refused row keeps its recorded outcome in JSON
- **WHEN** the branch is a foreign range above a run that records the outcome escalated
- **THEN** the JSON row carries `"outcome": "escalated"` beside its diagnosis, as before this requirement, and the text row shows the diagnosis phrase

#### Scenario: A branch git refused to read is not in progress
- **WHEN** the list holds a row for a branch whose refs git refused to read
- **THEN** the JSON row carries `"inProgress": false` and every field it carried before this requirement

#### Scenario: The list and the status document use one word for an outcome
- **WHEN** a paused task is listed and its status document is rendered
- **THEN** the list's outcome and the `type` of the document's `outcome` are the same word, `paused`
