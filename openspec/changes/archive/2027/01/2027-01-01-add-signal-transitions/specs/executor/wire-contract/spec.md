# Spec Delta: executor/wire-contract

## MODIFIED Requirements

### Requirement: Optional structured answer
A result MAY carry one answer: `verdict` (SARIF 2.1.0 `runs[].results[]`; pass/fail derived by
the engine from result levels against the check's threshold), `select` (`chosen`, optional
`ranking`, `rationale`), `decision-request` (`question`, at least two `options`, optional
continuation key), or `signal` (`name`, optional `findings` as SARIF 2.1.0). A malformed answer
SHALL never be read as a pass.
**Implements**: FR3, NFR-S2 of define-executor-contract; FR5, FR13 of add-signal-transitions

#### Scenario: Verdict pass is derived, not declared
- **WHEN** a `verdict` answer carries only `warning`-level results and the check's threshold is
  `error`
- **THEN** the engine records a pass with the findings attached as advisory

#### Scenario: Malformed verdict is cannot-verify
- **WHEN** the answer file is present but not valid SARIF
- **THEN** the check resolves as cannot-verify naming the parse error, never as pass

#### Scenario: Decision request with one option is malformed
- **WHEN** a `decision-request` answer carries a single option
- **THEN** the result is treated as a malformed answer and the round's feedback names the
  missing option

#### Scenario: A signal answer of a transform round is read
- **WHEN** a `transform` result is `completed` with a `signal` answer naming `needs-revision`
- **THEN** the engine reads the name and, after the round's verify chain passes, treats it as the round's signal

#### Scenario: A signal answer with a blank name is malformed
- **WHEN** a `signal` answer carries a blank `name`
- **THEN** the result is treated as a malformed answer and the round's feedback names the missing name

#### Scenario: A signal answer on a verdict or decision request is malformed
- **WHEN** a `verdict` or a `decision` request is answered with a `signal` answer
- **THEN** it is read as an answer of another kind, never as a pass or a choice: the check resolves as cannot-verify and the consult classifies as cannot-decide

#### Scenario: Every answer kind word survives the wire
- **WHEN** an answer of each of the four kinds is written and read back
- **THEN** each reads back as its own kind

### Requirement: Describe handshake
Before first use an executor SHALL answer `describe` with: integer `protocolVersion`,
supported roles, capabilities (`poll`, `cancel`, `streams_progress`, `resumable`, `signals`), a JSON
Schema for its settings, credential variable names, egress hosts, its config-directory
variable, the flags that disable repo-local policy sources, and its policy enforcement level
(`OS_SANDBOX`, `TOOL_GATE`, `AGENT_ASKS`, `PROMPT_ONLY`).
**Implements**: FR4, FR13 of define-executor-contract; FR5, FR17 of add-signal-transitions
**Notes**: `signals` says that the executor can answer a `transform` request with a `signal` answer.

#### Scenario: Version mismatch is refused before the first round
- **WHEN** an executor describes `protocolVersion: 2` and the factory speaks only `1`
- **THEN** the describe preflight reports a located error naming the executor and both versions, the task parks as it does for an invalid law, and no round runs

#### Scenario: Undeclared role is refused before the first round
- **WHEN** a stage names an executor in role `verdict` and its describe lists only `transform`
- **THEN** the describe preflight reports a located error naming the executor, the stage and the role, and no round runs

#### Scenario: Describe output is untrusted
- **WHEN** describe output exceeds the read cap or contains control characters in a text field
- **THEN** the preflight parks the task as a located configuration error (the program cannot be described) and no field reaches a log unsanitized

#### Scenario: A stage rule on an executor that gives no signal is refused before the first round
- **WHEN** a stage declares a rule whose `by` lists `stage` and names a program whose describe lists no `signals` capability
- **THEN** the describe preflight reports a located error naming the executor, the stage and the rule, and no round runs

#### Scenario: A rule for the arbiter or a human needs no capability of the stage's executor
- **WHEN** every rule of a stage lists only `arbiter` or `human` under `by` and the stage's program describes no `signals` capability
- **THEN** the describe preflight reports no error for that stage

## ADDED Requirements

### Requirement: A transform request names the signals the stage may give
A `transform` request SHALL carry, as the role input `signals`, the names the law allows the stage
to give, when the law allows any. A request for a stage with none SHALL carry no such field, and
an absent field SHALL read as an empty list. The engine SHALL judge a `signal` answer against the
law and never against the field.
**Implements**: FR5, NFR-S1 of add-signal-transitions

#### Scenario: A request for a stage with rules names its signals
- **WHEN** a `transform` request is built for a stage whose rules allow the stage the signals `needs-revision` and `approved`
- **THEN** its `roleInputs.signals` holds exactly those two names

#### Scenario: A request for a stage with no rule is unchanged
- **WHEN** a `transform` request is built for a stage with no rule a stage may fire
- **THEN** the request carries no `signals` field and is byte-identical to the request built before this change

#### Scenario: A request without the field reads as no signals
- **WHEN** a request without `signals` is read
- **THEN** it reads as an empty list

#### Scenario: A rule reserved for the arbiter or a human is not offered
- **WHEN** a stage holds one rule a stage may fire and one that only a human may fire
- **THEN** `roleInputs.signals` holds the first name alone
