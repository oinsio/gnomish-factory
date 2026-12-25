# Spec Delta: lifecycle/subprocess-supervision

## ADDED Requirements

### Requirement: A launched program ends in one of four ways
How a launched program ended SHALL be one value with four members: it ran to its own exit and chose an exit code; it could not be started; it was cut off by a deadline; it was interrupted. Only the first SHALL carry an exit code. A reader SHALL decide what the ending means for its round from this value.
**Implements**: FR17 of unify-run-ending
**Notes**: "Ran to its own exit" is the fact the git answers and the docker answers already ask of an invocation (`answer-git-questions-once`, `own-sandbox-box`); this value has the same test.

#### Scenario: A program that exits carries its code
- **WHEN** a launched program exits with status 3 within its deadline
- **THEN** the ending is "ran to its own exit" with the code 3

#### Scenario: A killed program carries no code
- **WHEN** a launched program is killed because its deadline expired, or because the waiting thread was interrupted
- **THEN** the ending is "cut off by a deadline" or "interrupted", and it offers no exit code

#### Scenario: A program the environment refused was not started
- **WHEN** the task environment refuses to start the process
- **THEN** the ending is "could not be started" with the environment's reason

### Requirement: A launcher's refusal needs the launcher's own line
"The launcher could not start the program" SHALL be concluded only from the launcher's exit code, 126 or 127, together with the launcher's own line in what the program wrote. The conclusion SHALL be made in one place. The code alone SHALL be the program's own exit.
**Implements**: FR18 of unify-run-ending

#### Scenario: The launcher's line makes a refusal
- **WHEN** an invocation exits 127 and its captured output holds the launcher's own line
- **THEN** the ending is "could not be started", naming the launcher's words

#### Scenario: The code alone is the program's exit
- **WHEN** an invocation exits 127 and its captured output holds no line of the launcher
- **THEN** the ending is "ran to its own exit" with the code 127
