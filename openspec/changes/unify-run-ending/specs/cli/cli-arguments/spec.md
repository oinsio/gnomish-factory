# Spec Delta: cli/cli-arguments

## MODIFIED Requirements

### Requirement: A reported failure is printed once
A failure the factory has already reported to the operator — a usage error or any other classified failure, and the exit-code carriers with which `take` and `serve` end — SHALL reach the operator once: its one line on stderr, or nothing more when the command already printed its outcome. The framework SHALL add no failure record of its own for it: no stack trace on stdout or stderr and no record in the log file. The exit code SHALL be the one the factory maps for the failure.
**Implements**: FR16, NFR-O1 of fix-operator-blockers; FR22 of unify-run-ending
**Notes**: Before unify-run-ending the line of an unclassified fault began with `gnomish run failed:` for every command.

#### Scenario: A usage error is one line
- **WHEN** the operator runs `gnomish status --dir=. --task=x`
- **THEN** the process exits 2 and stderr holds exactly the usage error line
- **AND** stdout holds no `Application run failed` record and no stack trace
- **AND** the log file gains no record of the failure

#### Scenario: A completed take is not an unhandled failure
- **WHEN** `gnomish take` finishes and ends with its computed exit code
- **THEN** no WARN "unhandled exception", no `gnomish take failed:` line and no framework failure record is written

#### Scenario: An unclassified fault keeps its trace
- **WHEN** a command ends with a fault no classification names
- **THEN** stderr holds `gnomish <command> failed: <message>`, with the word of the command that ended, and the log file holds the WARN with the stack trace

#### Scenario: A failure before any command keeps the framework's report
- **WHEN** a failure is raised before any `gnomish` command runs, such as a context that fails to start
- **THEN** the framework's own failure report is kept

#### Scenario: An unclassified fault of an inspection command names that command
- **WHEN** `gnomish status` ends with a fault no classification names
- **THEN** stderr holds `gnomish status failed: <message>`, the WARN in the log file names `gnomish status`, and neither names `gnomish run`

#### Scenario: An unclassified fault of run keeps its line
- **WHEN** `gnomish run`, with the command word or without it, ends with a fault no classification names
- **THEN** stderr holds `gnomish run failed: <message>`, as before unify-run-ending
