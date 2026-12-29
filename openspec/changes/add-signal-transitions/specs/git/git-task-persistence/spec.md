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

### Requirement: The visit records the decision that gave its signal
A visit whose reason names the source `arbiter` or `human` SHALL carry `decision`, the number of
the decision that gave the signal, counted from one in the task's decision list. Any other visit
SHALL carry none, and the field SHALL then be omitted. A state that breaks either SHALL be a
located read error.
**Implements**: FR12, NFR-R3 of add-signal-transitions

#### Scenario: The decision number round-trips
- **WHEN** a state whose visit a human's signal opened by the task's third decision is written and read back
- **THEN** the read visit carries the decision number 3

#### Scenario: A returned visit keeps the decision number
- **WHEN** a visit opened `resumed` or `decided` follows a visit that carries a decision number
- **THEN** the commit that opens it writes the same number beside the kept reason

#### Scenario: A reason of an arbiter with no decision number is a read error
- **WHEN** a state whose visit names the source `arbiter` and carries no `decision` is read
- **THEN** the read fails with an error that names the file and the field

### Requirement: The state file records a gate's pending signal
A passing round of a `manual` stage that carries a signal SHALL be recorded with `pendingSignal`
in `state.json`: the signal, its source and its findings. The approval commit and the decision
commit of a reply at the gate SHALL remove it. No other commit SHALL write or remove it. The
source SHALL be `stage`, and a file that holds another SHALL be a located read error.
**Implements**: FR11 of add-signal-transitions

#### Scenario: The pending signal rides the passing round's commit
- **WHEN** a `manual` stage passes with a signal
- **THEN** that round's commit records the gate position and the pending signal together

#### Scenario: Approval consumes the pending signal
- **WHEN** the gate is approved
- **THEN** the approval commit's `state.json` carries no `pendingSignal`

#### Scenario: A pending signal of a decision's source is a read error
- **WHEN** a state whose `pendingSignal` names the source `arbiter` or `human` is read
- **THEN** the read fails with an error that names the file and the field

### Requirement: The record names the law's options and a decision's signal
A recorded decision request SHALL carry `lawOptions` beside `options`, each entry the text and
the signal it gives: in the round's stop of `state.json`, and in the last escalation and the
decision's entry of `task.json`. A recorded decision and a recorded consult SHALL carry `signal` when the
choice gave one. A writer with none SHALL omit them, and a file without them SHALL read as a
request the law added nothing to.
**Implements**: FR9, FR10, NFR-R3 of add-signal-transitions

#### Scenario: The law's options round-trip
- **WHEN** a state whose last round stopped on a request with two options of the gnome and one of the law is written and read back
- **THEN** the read request carries the same three options, the law's one with its signal

#### Scenario: A request with no law option keeps its bytes
- **WHEN** a decision request at a stage with no rule for the arbiter is recorded
- **THEN** neither `state.json` nor `task.json` carries `lawOptions` or a decision's `signal`

### Requirement: The commit of a refused signal records the refusal
When a limit or the no-progress exit refuses the transition of a signal, the commit that records
the signal SHALL record `refusedTransition` in `state.json`: the stage, the signal, the source
and the findings the signal carried. That commit is the round's for a signal of a stage and the
decision's for a signal of a decision. Each later recorded round and every commit that opens a
visit SHALL remove it. No other commit SHALL write it.
**Implements**: FR7, FR9, NFR-R2 of add-signal-transitions

#### Scenario: The refusal rides the decision's commit
- **WHEN** the arbiter chooses a law option whose rule limit is spent
- **THEN** the decision's commit records the decision and `refusedTransition` together, and the position is unchanged

#### Scenario: A pickup after the decision's commit parks without a second consult
- **WHEN** the process is killed after the decision's commit and before the park, and the task is picked up under the same law
- **THEN** the task parks with the transition-stopped report, the arbiter is not consulted, and no second decision is recorded

#### Scenario: A limit raised before the pickup lets the stage run
- **WHEN** the law's limit is raised between the decision's commit and the pickup
- **THEN** the stage runs one more round with the recorded decision, and no transition is taken

#### Scenario: A human's reply removes the refusal
- **WHEN** a human replies to the transition-stopped park
- **THEN** the commit that opens the next visit carries no `refusedTransition`

#### Scenario: The refusal of a round's signal rides the round's commit
- **WHEN** a passing round's signal is refused by the no-progress exit
- **THEN** the round's commit records the round and `refusedTransition` with the signal's findings, and the position, the visit and the counts are unchanged

#### Scenario: A pickup after the round's commit parks with the same findings
- **WHEN** the process is killed after that round's commit and before the park, and the task is picked up under the same law
- **THEN** the task parks with the transition-stopped report whose reason is no progress, naming the same findings, and no round runs

#### Scenario: A refusal with findings round-trips
- **WHEN** a state whose `refusedTransition` carries two findings is written and read back
- **THEN** the read state carries the same rule, source and findings, each with its level and fingerprint
