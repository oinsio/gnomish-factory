# verification/verification-hardening — delta for harden-verification-integrity

## ADDED Requirements

### Requirement: Repo-local agent policy cannot widen the gnome
For every agent executor round the runner SHALL set the executor's declared config-directory
variable to a factory-owned directory that starts each round with factory-written content only
and is discarded with the round, and SHALL pass the declared repo-policy-disabling flags. A round's
credentials SHALL reach it only through the describe-declared credential variables.
**Implements**: FR5, NFR-S2, M2 of harden-verification-integrity

#### Scenario: Settings file in the working copy changes nothing
- **WHEN** attempt 1 writes `.claude/settings.json` granting every tool and attempt 2 starts
- **THEN** attempt 2's argv carries the policy-disabling flags, its config directory is the
  factory's, and its effective tool set equals attempt 1's

#### Scenario: The CLI's own state does not outlive the round
- **WHEN** the agent CLI writes a state file into its config directory during attempt 1 and
  attempt 2 starts
- **THEN** attempt 2's config directory holds only factory-written content at its start

#### Scenario: A login under the operator's home is not carried into the round
- **WHEN** the operator's home holds an agent CLI login and a host-mode round starts
- **THEN** the round's config directory holds no copy of that login, and the round receives
  credentials only through the describe-declared credential variables

### Requirement: An agent executor without isolation runs no round
A round of an agent executor whose describe declares neither a config-directory variable nor a
repo-policy-disabling flag SHALL be refused before any process starts, as `failed` with class
`infrastructure` naming the executor. Every agent dialect the factory ships SHALL declare at
least one of the two, and the build SHALL fail on one that does not.
**Implements**: FR5, NFR-S2 of harden-verification-integrity
**Notes**: No exemption exists (NG13 of harden-verification-integrity; design D4 as amended 2026-12-05).

#### Scenario: Executor without isolation fields is refused
- **WHEN** a round starts for an agent executor whose describe declares no config-directory
  variable and no flags
- **THEN** no process is started, nothing is written into the environment, and the round's
  result is `failed` with class `infrastructure` naming the executor

#### Scenario: Every shipped dialect declares its isolation
- **WHEN** the build's architecture specs run
- **THEN** every production agent dialect is listed by the gate and its describe declares a
  config-directory variable or a policy-disabling flag

### Requirement: Advisory checks report without failing
A check declaring `severity: advisory` SHALL have its findings recorded in the attempt and
published to the tracker tagged `advisory`, SHALL NOT fail the stage and SHALL NOT burn an
attempt; `blocking` is the default and keeps today's behavior.
**Implements**: FR6, FR24, UX2, G4 of harden-verification-integrity
**Notes**: The notes reach the tracker in the task's next checkpoint report or in its finish report, which list the recorded rounds of every stage (capability `tracker/tracker-take`, "A tracker report lists the rounds the task branch records"; design D5 as amended 2026-12-05).

#### Scenario: Lint warnings do not block
- **WHEN** an advisory `shell` check fails with three findings
- **THEN** the stage proceeds, `attemptsUsed` is unchanged, and the three findings appear on the
  task tagged advisory

#### Scenario: An earlier stage's advisory note reaches the finish report
- **WHEN** an advisory check of a stage that is not the pipeline's last fails with a finding, and
  the task later completes
- **THEN** the finish report lists the finding under that stage's round, tagged advisory

#### Scenario: Advisory infrastructure failure
- **WHEN** an advisory check's executor returns `failed/infrastructure`
- **THEN** the stage proceeds and the ledger records the check as unavailable
