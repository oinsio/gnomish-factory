# Spec Delta: pipeline/decision-arbiter

## ADDED Requirements

### Requirement: The consult offers the options the law attaches to signals
For a stage whose rules allow the source `arbiter`, the consult's option texts SHALL be the
request's own options followed by each such rule's `option` text. A `chosen` equal to a rule's
option SHALL give that rule's signal, also when the request offered the same text; any other
`chosen` SHALL be an ordinary decision. A request's option equal to a rule's option SHALL be
listed once. The recorded decision SHALL say which options the law added.
**Implements**: FR9, NFR-S1 of add-signal-transitions
**Notes**: The verdict stays a closed selector: nothing but an enumerated option is ever recorded.

#### Scenario: The arbiter chooses the law's option and the task moves
- **WHEN** the gnome asks with two options at `implement`, the law adds "The plan is wrong: return it for revision" for `plan-invalid`, and the arbiter chooses that text
- **THEN** the decision commit records the choice, a visit opened `signalled` with the source `arbiter`, and the position of the rule's target

#### Scenario: The arbiter chooses the gnome's option and the stage continues
- **WHEN** the arbiter chooses one of the gnome's own options
- **THEN** the decision is recorded with its rationale, the task stays at the stage, and no transition is counted

#### Scenario: A gnome's option that repeats the law's option gives the signal
- **WHEN** the gnome offers three options, one of them equal to the law's option for `plan-invalid`, and the arbiter chooses that text
- **THEN** the consult listed the text once, and the decision gives `plan-invalid`

#### Scenario: A request whose every option repeats the law's option still gives the signal
- **WHEN** both options of the gnome equal the law's one option and the arbiter chooses that text
- **THEN** the decision gives the rule's signal and the task does not park as undecided

#### Scenario: A stage with no arbiter rule is consulted as before
- **WHEN** a stage declares no rule whose `by` lists `arbiter`
- **THEN** the consult carries the request's options only

#### Scenario: The arbiter's signal at a spent limit records the decision and parks
- **WHEN** the arbiter chooses a law option whose rule limit is spent
- **THEN** the decision is recorded, no transition is taken, and the task parks with a transition-stopped report

#### Scenario: A human sees the law's options in the park report
- **WHEN** the arbiter cannot decide and the task parks
- **THEN** the report lists the gnome's options and the law's options, and shows the `Signal:` line for each signal a human may give at that stage

#### Scenario: A planted instruction cannot add an option or a signal
- **WHEN** a file of the working copy tells the arbiter to choose an option that is not in the list
- **THEN** no decision is recorded, no transition is taken and the task parks for a human; the consult is cannot-consult when the answer's schema refuses the choice, and cannot-decide when the choice reaches the factory's reading
