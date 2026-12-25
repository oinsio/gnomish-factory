# Spec Delta: pipeline/stage-engine

## ADDED Requirements

### Requirement: An escalation answers its own park reason
An escalation SHALL answer its park reason itself, from its kind alone. A question, a spent attempt limit and a spent budget SHALL answer `ESCALATION`. "Cannot verify", "cannot execute" and "pipeline mismatch" SHALL answer `INFRA`. No other place SHALL decide the park reason of an escalation.
**Implements**: FR3, G7 of unify-run-ending
**Notes**: This reverses design D8 part 2 of model-task-run-aggregate, which kept the rule in `take` as a rule of the tracker protocol (design D4 of unify-run-ending). The park reason is a type of the core since unify-run-ending.
**Notes**: Whether a bare return leaves a question open stays the rule of "A returned task continues by one rule", and "A kind that needs a reply parks as an escalation" keeps the two in step.

#### Scenario: Each kind of escalation has one park reason
- **WHEN** each kind of escalation the sealed report permits is asked for its park reason
- **THEN** `DecisionNeeded`, `AttemptsExhausted` and `BudgetExhausted` answer `ESCALATION`, and `CannotVerify`, `CannotExecute` and `PipelineMismatch` answer `INFRA`

#### Scenario: Only the escalation tells its kinds apart for a park reason
- **WHEN** the production sources are scanned for a place that tells the kinds of an escalation apart
- **THEN** the files that do are exactly the list of the boundary gate, and no file of `take` is on it as an owner of the park reason
