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
- **THEN** the result is treated as no result for that request, never as a pass or a choice

#### Scenario: Every answer kind word survives the wire
- **WHEN** an answer of each of the four kinds is written and read back
- **THEN** each reads back as its own kind