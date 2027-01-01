# Spec Delta: pipeline/pipeline-config

## MODIFIED Requirements

### Requirement: Stage order is declared, not derived
`pipeline.yaml` SHALL be the source of truth for stage order: `stages`, an explicit, non-empty sequence of unique stage names that is the main line, and optionally `side`, a list of unique stage names entered by a transition rule or by the exit of another side stage. A name SHALL appear in one of the two lists and not in both. The artifact dependency graph SHALL be validated against the declared order and rules and SHALL NOT be used to derive them.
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

### Requirement: Semantic validation
The loader SHALL enforce cross-file rules: unique stage names; every `pipeline.yaml` stage has a matching `stages/<name>/stage.yaml`; every stage directory is referenced by `pipeline.yaml` (no dangling definitions); every required internal input has a producer on every path that reaches its stage; and every referenced file (`instructions.md`, `judge` acceptance-criteria files) exists.
**Implements**: FR6 of load-pipeline-config; FR4 of add-signal-transitions
**Notes**: "Artifact references by identifier" owns the rule for inputs and its scenarios; this text only stops naming the earlier-stage order that rule replaced.

#### Scenario: Pipeline stage without a manifest is rejected
- **WHEN** `pipeline.yaml` names a stage that has no `stages/<name>/stage.yaml`
- **THEN** validation reports a located error

#### Scenario: Dangling stage directory is rejected
- **WHEN** a `stages/<name>/` directory exists but `pipeline.yaml` does not reference it
- **THEN** validation reports a located error naming the unreferenced stage

#### Scenario: Missing referenced file is rejected
- **WHEN** a stage's `instructions.md` or a `judge` check's acceptance-criteria file does not exist
- **THEN** validation reports a located error naming the missing file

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

### Requirement: A signal name has one grammar
A signal name SHALL consist of lowercase letters, digits and hyphens, SHALL begin with a letter or
a digit, and SHALL be at most 64 characters long. A rule declared under any other name SHALL be a
load error that names the manifest file and the field `on.<name>`. The error SHALL state the
grammar.
**Implements**: FR1, UX1 of add-signal-transitions
**Notes**: every source the law allows must be able to give every declared name. A human gives it as one word of a reply line, and an executor gives it as one value of a closed enumeration.

#### Scenario: A rule with an empty signal name is rejected
- **WHEN** `review` declares `on: {"": {goto: implement, by: [stage]}}`
- **THEN** loading fails with an error that names the manifest of `review`, the field `on.` and the grammar of a signal name

#### Scenario: A signal name no human could type is rejected
- **WHEN** `review` declares a rule under the name `needs revision `, with an inner space and a space at the end
- **THEN** loading fails with an error that names the manifest of `review` and the field of that rule

#### Scenario: A signal name with an uppercase letter is rejected
- **WHEN** `review` declares `on: {Needs-Revision: {goto: implement, by: [human]}}`
- **THEN** loading fails, and no rule of that stage is loaded

### Requirement: A stage rule needs an executor that can give a signal
A rule whose `by` lists `stage` SHALL be a load error on a stage whose executor type is `command`,
because the `command` built-in gives no signal. The error SHALL name the manifest file, the field
`on.<signal>.by` and the built-in.
**Implements**: FR1, FR5, UX1 of add-signal-transitions
**Notes**: a program is judged by its describe in the describe preflight (`executor/wire-contract`, "Describe handshake"). An `agent-cli` stage resolves to `claude`, which gives signals.

#### Scenario: A stage rule on a command stage is rejected
- **WHEN** a law that declares no executor holds a `command` stage with `on: {failed: {goto: fix, by: [stage]}}`
- **THEN** loading fails with an error that names the manifest of that stage, the field `on.failed.by` and the built-in `command`

#### Scenario: A rule for a human on a command stage loads
- **WHEN** a `command` stage declares a rule whose `by` lists only `human`
- **THEN** the law loads

### Requirement: An arbiter rule needs an arbiter and an option text of its own
A rule whose `by` lists `arbiter` SHALL be a load error on a stage that declares no `decisions:`
section, because no arbiter is consulted there. Two rules of one stage with the same `option`
text SHALL be a load error at the second rule. Each error SHALL name the manifest file and the
field, `on.<signal>.by` or `on.<signal>.option`.
**Implements**: FR1, FR9, UX1 of add-signal-transitions
**Notes**: two option texts are the same when their console forms are equal.

#### Scenario: An arbiter rule on a stage with no arbiter is rejected
- **WHEN** a stage with no `decisions:` section declares `on: {plan-invalid: {goto: plan, by: [arbiter], option: "The plan is wrong"}}`
- **THEN** loading fails with an error that names the manifest of that stage and the field `on.plan-invalid.by`, and says to declare `decisions:` or to remove `arbiter` from `by`

#### Scenario: A rule for a human on a stage with no arbiter loads
- **WHEN** a stage with no `decisions:` section declares a rule whose `by` lists only `human`
- **THEN** the law loads

#### Scenario: Two rules with one option text are rejected
- **WHEN** a stage declares two rules for the arbiter whose `option` texts are equal
- **THEN** loading fails with an error that names the manifest of that stage and the field `on.<signal>.option` of the second rule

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
