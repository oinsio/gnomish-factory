# Spec Delta

## ADDED Requirements

### Requirement: The text render states the totals in the summary's words
The text render of `gnomish status` SHALL state the task's totals as rounds, tokens by model
and cost, in the words and figures the canonical task summary uses for the task's usage. No
human render SHALL print a value in a programming language's own notation.
**Implements**: FR13 of fix-untruthful-operator-reports
**Notes**: The JSON document is unchanged; it is the machine plane.

#### Scenario: Tokens by model read as one compact entry per model
- **WHEN** the text render shows a task whose snapshot holds two models
- **THEN** each model is shown once with its input, output, cache write and cache read, and the text holds no `TokenUsage[`

#### Scenario: A task that reported nothing says so
- **WHEN** the snapshot holds no tokens
- **THEN** the render says the usage is unreported, in the word the summary line uses

#### Scenario: The summary and the status agree
- **WHEN** a pickup ends and `gnomish status` then reads the same tip
- **THEN** the task's rounds and tokens in the summary line equal those of the text render
