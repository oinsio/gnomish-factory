# Spec Delta: pipeline/pipeline-config

## MODIFIED Requirements

### Requirement: Stage order is declared, not derived
`pipeline.yaml` SHALL be the source of truth for stage order: `stages`, an explicit, non-empty sequence of unique stage names that is the main line, and optionally `side`, a list of unique stage names entered only by a transition rule. A name SHALL appear in one of the two lists and not in both. The artifact dependency graph SHALL be validated against the declared order and rules and SHALL NOT be used to derive them.
**Implements**: FR3 of load-pipeline-config; FR2 of add-signal-transitions

#### Scenario: Order comes from pipeline.yaml
- **WHEN** `pipeline.yaml` lists stages in a given order
- **THEN** the `PipelineDefinition` presents stages in exactly that order

#### Scenario: Empty or duplicate order is rejected
- **WHEN** `pipeline.yaml` has an empty stage list or repeats a stage name
- **THEN** validation reports a located error

#### Scenario: A side stage is declared apart from the main line
- **WHEN** `pipeline.yaml` lists `revise-plan` under `side` and not under `stages`
- **THEN** the definition holds it as a side stage, and a pass of the stage before it in no way leads to it

#### Scenario: A name in both lists is rejected
- **WHEN** one stage name appears under `stages` and under `side`
- **THEN** validation reports a located error naming the stage and both lists

#### Scenario: A stage directory in neither list is rejected
- **WHEN** `stages/<name>/stage.yaml` exists and `pipeline.yaml` names it in neither list
- **THEN** validation reports a located error naming the directory and saying to add it to `stages` or `side`, or delete it

### Requirement: Artifact references by identifier
Each stage output SHALL declare a stable `id`, unique across the whole pipeline. An internal input SHALL reference the `id` of an output some stage produces, and SHALL be required unless it declares `optional: true`. A required internal input SHALL have a producer on every path that reaches its stage. A `source` input SHALL declare that it has no producing stage.
**Implements**: FR4 of load-pipeline-config; FR4 of add-signal-transitions

#### Scenario: Internal input resolves to an earlier output
- **WHEN** a stage input references an output `id` produced by an earlier stage
- **THEN** validation accepts the reference and the model links input to producing stage

#### Scenario: Source input needs no producer
- **WHEN** a stage input is declared as `source`
- **THEN** validation accepts it without requiring a producing stage

#### Scenario: Dangling or forward reference is rejected
- **WHEN** an internal input references an `id` that no stage produces, or that is produced only by a later stage
- **THEN** validation reports a located error identifying the input and the missing/late producer

#### Scenario: Duplicate output id is rejected
- **WHEN** two stages (or one stage twice) declare outputs with the same `id`
- **THEN** validation reports a located error naming the duplicated `id` and both declaring stages

#### Scenario: A required input with no producer on one path is rejected
- **WHEN** a rule lets a task reach `archive` from `review-code` without passing `fix-code`, and `archive` requires `code-fix`, which only `fix-code` produces
- **THEN** validation reports a located error naming `archive`, `code-fix` and the path, and says to make the input optional or declare a producer on that path

#### Scenario: An optional input may be produced by a later stage
- **WHEN** `implement` declares `code-review` as an optional input and `review-code`, which produces it, stands later in the main line
- **THEN** validation accepts the reference

#### Scenario: A required input is available where every path meets
- **WHEN** two paths reach a stage and both pass a producer of its required input
- **THEN** validation accepts the reference

## ADDED Requirements

### Requirement: Stage manifests declare transition rules
A stage manifest MAY declare `on:`, a map from a signal name to a rule: `goto` (a declared stage),
`by` (a non-empty list from `stage`, `arbiter`, `human`), an optional `limit` (an integer of at
least 1), and `option` (a non-blank text, required exactly when `by` lists `arbiter`). A side
stage SHALL declare `exit:`, a declared stage or `end`; a main-line stage SHALL NOT.
**Implements**: FR1, FR2 of add-signal-transitions

#### Scenario: A rule is loaded into the typed definition
- **WHEN** `review` declares `on: {needs-revision: {goto: implement, by: [stage]}}`
- **THEN** the definition holds one rule for `review` and `needs-revision` with the target `implement`, the source `stage` and no limit of its own

#### Scenario: An arbiter rule without an option text is rejected
- **WHEN** a rule lists `arbiter` under `by` and declares no `option`
- **THEN** the load fails with a located error naming the stage, the signal and `option`

#### Scenario: A rule with an unknown source is rejected
- **WHEN** a rule lists `gnome` under `by`
- **THEN** the load fails with a located error naming the stage, the signal and the allowed sources

#### Scenario: A side stage without an exit is rejected
- **WHEN** a stage listed under `side` declares no `exit`
- **THEN** the load fails with a located error saying to declare `exit: <stage>` or `exit: end`

#### Scenario: A pipeline with no rule loads as before
- **WHEN** no stage declares `on:` and `pipeline.yaml` has no `side`
- **THEN** the definition equals the one loaded before this capability existed

### Requirement: The transition graph is refused when it is provably broken
The loader SHALL refuse a pipeline in which a stage is reached by no path from the start, a stage
has no path to the end, a rule's target is not a declared stage, or a cycle holds no signalled
transition. Each refusal SHALL be a located error that names what is wrong, where, and one way to
fix it.
**Implements**: FR3, NFR-P1 of add-signal-transitions
**Notes**: The fifth check, a required input with no producer on some path, is stated by "Artifact references by identifier".

#### Scenario: An unreachable side stage is rejected
- **WHEN** a side stage is the target of no rule and the exit of no stage
- **THEN** the load fails naming the stage and saying to add a rule that targets it or remove it

#### Scenario: A stage with no way to the end is rejected
- **WHEN** two side stages exit to each other and no rule leaves them
- **THEN** the load fails naming both stages and saying to give one of them an exit that reaches the end

#### Scenario: A rule that targets an undeclared stage is rejected
- **WHEN** a rule's `goto` names a stage in neither list
- **THEN** the load fails naming the stage, the signal and the missing target

#### Scenario: A cycle of exits alone is rejected
- **WHEN** side stages form a cycle through their `exit` declarations with no rule on it
- **THEN** the load fails naming the stages of the cycle and saying that a cycle must pass a transition rule, which is counted

#### Scenario: A thirty-stage pipeline is checked quickly
- **WHEN** a pipeline of thirty stages and sixty rules is loaded
- **THEN** the checks complete in under 50 ms

### Requirement: Transition limits resolve like the attempt limit
The loader SHALL resolve the rule limit from `autonomy.transitionRuleLimit` in `config.yaml`,
default 5, with a rule's own `limit` taking precedence, and the task limit from
`autonomy.transitionTaskLimit`, default 15. Each resolved limit SHALL be an integer of at least 1.
**Implements**: FR7 of add-signal-transitions

#### Scenario: The defaults apply when nothing is declared
- **WHEN** neither key is declared and a rule declares no `limit`
- **THEN** the rule's resolved limit is 5 and the task limit is 15

#### Scenario: A rule's limit wins over the configured default
- **WHEN** `autonomy.transitionRuleLimit` is 4 and a rule declares `limit: 2`
- **THEN** that rule's resolved limit is 2 and every other rule's is 4

#### Scenario: A limit below one is rejected
- **WHEN** a resolved limit is less than 1
- **THEN** validation reports a located error naming the key
