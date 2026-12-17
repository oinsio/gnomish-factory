# cli/operator-doctor

## ADDED Requirements

### Requirement: Doctor reports an agent's CLI version
For each agent the law names on a host-bound pipeline, `gnomish doctor` SHALL run the agent's version probe on its program and report the installed version beside the dialect's lower bound and tested version. A version below the lower bound SHALL be a `warn`, and so SHALL a probe that yields no version. A version above the tested one SHALL be `ok`. A configured program or extra arguments SHALL be shown on the agent's line.
**Implements**: FR14, FR17, NFR-O3, UX3 of decouple-core-from-claude

#### Scenario: The installed version is reported beside the tested versions
- **WHEN** the program of the agent `claude` prints the version `2.1.347` and the dialect was tested from `2.1.312` to `2.1.332`
- **THEN** the agent's line is `ok` and reads that `claude` resolves to the program's path, version `2.1.347`, tested `2.1.312` to `2.1.332`

#### Scenario: A version below the lower bound warns
- **WHEN** the program prints a version below the dialect's lower bound
- **THEN** the agent's line is `warn`, naming the installed version and the lower bound, and the exit code is not 1 for that alone

#### Scenario: A probe that yields no version warns
- **WHEN** the version probe exits non-zero or prints text that holds no version
- **THEN** the agent's line is `warn`, saying that the version could not be read

#### Scenario: A configured program and extra arguments are shown
- **WHEN** the operator configured `binary` and `extra-args` for the agent
- **THEN** the agent's line names the configured program and the extra arguments

#### Scenario: Two named agents get a line each
- **WHEN** the law names two agents
- **THEN** the report holds a program line for each, and a missing program of one fails that line alone

## MODIFIED Requirements

### Requirement: Doctor reports every readiness check in one run
`gnomish doctor [--dir=<clone>] [--online] [--json]` SHALL run every readiness check in one run and report each as `ok`, `warn` or `fail`, never stopping at the first failure. It SHALL exit 0 when no check failed and 1 otherwise; a `warn` never fails.
**Implements**: FR1, FR2, FR6, UX2 of add-doctor-command; FR17 of decouple-core-from-claude

#### Scenario: Several problems in one run
- **WHEN** `gnomish doctor --dir=~/src/widgets` runs with the sandbox image missing and the tracker token absent
- **THEN** both are reported as `fail` with their fixes in the same run, every other check is reported, and the exit code is 1

#### Scenario: Every readiness check is reported
- **WHEN** `gnomish doctor --dir=<clone>` runs on a registered clone
- **THEN** it reports the factory version and Java runtime (informational), the git version
  floor, the operator configuration (one line per violation), the registration of `--dir`, the
  clone's ref backend, the pipeline law of the clone loading and validating, and the presence of
  every secret the tracker and the configured checks declare
- **AND** when any stage is container-bound it also reports, for each agent the law names, the
  presence of one of that agent's credentials, Docker reachable, the sandbox image present locally with a matching contract
  version (naming the box image's git floor as not probed), and the guard image present locally
- **AND** when any stage is host-bound it also reports, for each agent the law names, the agent
  CLI program locatable with its installed version, and the
  host process-group launcher helper and the group sweep's `/bin/kill` present
- **AND** it reports leftovers of the pre-registry folder layout

#### Scenario: Absent guard image and old layout leftovers only warn
- **WHEN** the guard image is absent locally, or leftovers of the pre-registry folder layout
  exist
- **THEN** each is reported as `warn`, and neither alone makes the exit code 1

#### Scenario: Missing launcher helper
- **WHEN** a stage is host-bound and the platform's process-group launcher helper is absent
  (`setsid` on Linux, `/usr/bin/perl` on macOS)
- **THEN** the check is reported as `fail`, naming the helper and the package that provides it,
  and the exit code is 1

#### Scenario: Missing group sweep signaller
- **WHEN** a stage is host-bound and `/bin/kill` is absent
- **THEN** the check is reported as `fail`, naming `/bin/kill` and the package that provides it
  (procps or util-linux on Linux), and the exit code is 1

#### Scenario: Healthy setup
- **WHEN** every check passes
- **THEN** only `ok` lines and a one-line summary are printed, and the exit code is 0

#### Scenario: Outside any project
- **WHEN** `gnomish doctor` runs in a directory that is no registered clone
- **THEN** host-level checks run and the output says project checks were skipped because the directory is not registered, with the `project add` line
