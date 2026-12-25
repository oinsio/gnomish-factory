# Spec Delta: executor/command-executor

## ADDED Requirements

### Requirement: The shell's exit codes are read by one rule
The command check and the command stage both run their command through a shell. Both SHALL read the exit codes 126 and 127 of that shell by one rule: the shell could not execute, or could not find, the command. Both SHALL name the cause in the same words. Every reader of a shell's exit code SHALL ask this one rule for the meaning of 126 and 127.
**Implements**: FR19 of unify-run-ending
**Notes**: What the code means for the round is unchanged: `failed`/`infrastructure` for both, as "Exit-code contract" and "The shell executor runs the command in the task environment" state.
**Notes**: A deadline that expires stays a failed check for the command check and an infrastructure failure for the command stage. The two roles differ by design D4 of add-command-executor: a check judges quality, a stage is the mechanism.

#### Scenario: The check and the stage word a missing command alike
- **WHEN** a command check and a command stage each run a command the shell cannot find
- **THEN** both are infrastructure failures, and both reasons carry the same words for "not found" and the exit code 127

#### Scenario: The check and the stage word a non-executable command alike
- **WHEN** a command check and a command stage each run a command the shell cannot execute
- **THEN** both are infrastructure failures, and both reasons carry the same words for "not executable" and the exit code 126

#### Scenario: A launcher's refusal is not the shell's
- **WHEN** the launcher could not start the shell itself
- **THEN** the round is an infrastructure failure whose reason names the launcher's words, not "command not found"
