# Spec Delta: git/git-task-persistence

## ADDED Requirements

### Requirement: The state file records transitions and their counts
`state.json` SHALL carry `transitions`: the count per rule and the task count since the last
human act, the lifetime total, and per rule the fingerprints carried at level `error` by its
recent firings. A visit opened `signalled` SHALL carry the rule's stage and signal, the source and
the findings. All of it SHALL be omitted by a writer that has none, and a file without it SHALL
read as zero counts.
**Implements**: FR6, FR7, FR13, NFR-R3 of add-signal-transitions

#### Scenario: A transition's record round-trips
- **WHEN** a state after a signalled transition with two findings is written and read back
- **THEN** the read state carries the same counts, the same lifetime total, and a visit naming the same rule, source and findings

#### Scenario: A state file with no transitions reads as zero counts
- **WHEN** a state written before this capability existed is read
- **THEN** every count is zero and the lifetime total is zero

#### Scenario: A run with no rule writes no transitions field
- **WHEN** a task runs on a pipeline that declares no transition rule
- **THEN** no commit's `state.json` carries `transitions`

#### Scenario: Every signal source word survives the wire
- **WHEN** a visit record carrying each source in turn is written and read back
- **THEN** it reads back as itself, and an unknown source word is a located read error

### Requirement: The state file records a gate's pending signal
A passing round of a `manual` stage that carries a signal SHALL be recorded with `pendingSignal`
in `state.json`: the signal, its source and its findings. The approval commit and the decision
commit of a reply at the gate SHALL remove it. No other commit SHALL write or remove it.
**Implements**: FR11 of add-signal-transitions

#### Scenario: The pending signal rides the passing round's commit
- **WHEN** a `manual` stage passes with a signal
- **THEN** that round's commit records the gate position and the pending signal together

#### Scenario: Approval consumes the pending signal
- **WHEN** the gate is approved
- **THEN** the approval commit's `state.json` carries no `pendingSignal`
