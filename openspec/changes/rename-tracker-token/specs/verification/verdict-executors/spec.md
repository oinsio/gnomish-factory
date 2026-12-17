# verification/verdict-executors

## MODIFIED Requirements

### Requirement: The shell executor runs the command in the task environment
The `shell` executor SHALL run the manifest command via `sh -c` through `exec()` of the bound
task environment, with the working copy as working directory, stderr merged into stdout and a
bounded output tail (~200 lines / 10 KB) retained. The exit code SHALL be reported as status,
never as a verdict: 126 and 127 are `failed`/`infrastructure`; any other non-zero exit with no
valid result written SHALL yield one `error` result carrying the output tail.
**Implements**: FR5 of migrate-verify-to-executor-contract; FR3 of rename-tracker-token
**Notes**: Former "Command check runner" of `cli/manual-run` (FR7 of add-manual-run; FR11, NFR-S1 of add-claim-heartbeat; FR4, FR9 of add-sandbox-core), restated in the derived form by D5 as amended 2026-11-08.
**Notes**: The check's allowlist is the execution-environment capability's layered one: adapter base set, operator passthrough, factory-set variables.

#### Scenario: A red command without a findings file carries its output tail
- **WHEN** the command exits 1 and wrote no findings file
- **THEN** the answer holds one `error` result whose details contain the output tail, and the check fails

#### Scenario: A missing binary is an infrastructure failure
- **WHEN** the command exits 127
- **THEN** the status is `failed`/`infrastructure` and the derived verdict is `CannotVerify`, honoring the engine's classification table

#### Scenario: No factory variable leaks into a shell check
- **WHEN** a shell check runs while `GNOMISH_GITHUB_TASK_TRACKER_TOKEN` and unrelated host variables are set in the factory environment
- **THEN** the check's process environment contains only the allowlisted variables

#### Scenario: A shell check inherits no factory variable implicitly
- **WHEN** a variable is set in the factory process and is in none of the allowlist's layers
- **THEN** it is absent from the check's environment, so a tracker credential cannot reach a check by construction
