# pipeline/pipeline-config

## ADDED Requirements

### Requirement: Stage manifest declares the arbiter
`stage.yaml` MAY carry a `decisions:` section: `executor` (required, the
block a stage declares, parsed and validated by the same owner), `rulesFile`
(required, resolved inside `.gnomish/`) and `maxDecisions` (positive,
defaulted when absent). Validation SHALL reject a missing or invalid
`executor` block, a block whose executor does not support the `decision` role, a `rulesFile`
resolving outside `.gnomish/`, an unknown key or a non-positive cap as located config errors at
load time.
**Implements**: FR1 of add-decision-arbiter

#### Scenario: Valid section loads
- **WHEN** a stage declares an `executor` block with a model, rulesFile
  inside `.gnomish/`, and maxDecisions 3
- **THEN** the pipeline loads and the stage definition carries the arbiter
  configuration

#### Scenario: Arbiter without an executor block is rejected
- **WHEN** a `decisions:` section declares no `executor` block, or an agent
  block with no model, or `model` or `settings` beside the block
- **THEN** loading fails with the located ConfigError a stage's block gets

#### Scenario: An arbiter executor without the decision role is rejected
- **WHEN** a `decisions:` block names a `program` whose describe lists no `decision` role
- **THEN** the load fails with a located error naming the stage, `decisions`, the executor and the role

#### Scenario: Escaping rulesFile rejected
- **WHEN** rulesFile resolves outside `.gnomish/` (including via symlink)
- **THEN** loading fails with a located ConfigError

### Requirement: An executor may not take a human author's name
The loader SHALL refuse an executor declared under `tracker` or `operator`, the names a human
decision's author is recorded under, with a located configuration error.
**Implements**: FR8, FR9 of add-decision-arbiter

#### Scenario: An executor named after a human author is rejected
- **WHEN** the law declares a `program` executor named `tracker`
- **THEN** loading fails with a located configuration error naming the declaration and the reserved name

### Requirement: The arbiter's section names the scope of its decisions
A `decisions:` section MAY carry `scope`, one of `task` and `stage`; absent SHALL read as
`task`. Every decision the stage's arbiter makes SHALL be recorded with that scope. Any other
value SHALL be rejected as a located config error at load time.
**Implements**: FR1, FR9 of add-decision-arbiter

#### Scenario: A stage-scoped arbiter records stage-scoped decisions
- **WHEN** a stage declares `decisions.scope: stage` and its arbiter decides
- **THEN** the recorded decision carries scope stage and the stage's name

#### Scenario: A section without a scope records task-scoped decisions
- **WHEN** a stage's `decisions:` section names no `scope` and its arbiter decides
- **THEN** the recorded decision carries scope task

#### Scenario: An unknown scope value is rejected
- **WHEN** a `decisions:` section declares `scope: item`
- **THEN** loading fails with a located ConfigError naming the stage and the key

### Requirement: Decision rules join the law freeze
The pipeline law freeze SHALL include every configured decision-rules file,
read once at invocation start from the law source root, keyed like other
control files; the frozen content SHALL be the only rules content any
consult of the invocation sees.
**Implements**: FR2 of add-decision-arbiter

#### Scenario: Rules frozen at invocation start
- **WHEN** an invocation starts on a stage with an arbiter
- **THEN** the frozen law carries the rules content, and later working-copy
  edits are invisible to consults
