# executor/agent-catalog

## Purpose

States which agent CLIs the factory can run, what the factory holds for each of them in one
catalog, and the rule that nothing outside the catalog and a dialect's own package names an agent.

## ADDED Requirements

### Requirement: One catalog knows every agent
The factory SHALL hold one catalog of the agents it can run. For each agent it SHALL give the agent's name, its dialect, its default program name, which is the agent's name, its settings schema, the names of its secrets and its version probe. The catalog SHALL be the only source of the set of agent names for the pipeline loader, the executor registry, the operator configuration and `gnomish doctor`.
**Implements**: FR6, G2 of decouple-core-from-claude

#### Scenario: The catalog lists Claude
- **WHEN** the factory's catalog is read
- **THEN** it holds the agent `claude`, whose default program is `claude`, whose settings schema and secret names are the Claude dialect's, and whose version probe is the argument `--version`

#### Scenario: A second agent of the catalog is honoured by every consumer
- **WHEN** the factory is assembled over a catalog that also holds the fake agent of the test fixtures
- **THEN** a manifest that names the fake agent loads, the run's registry resolves it, a `factory.agents` block and a `factory.provider-accounts` key under its name are accepted, and the doctor reports its program

#### Scenario: Claude's version probe reads the program's own line
- **WHEN** the Claude program prints `2.1.347 (Claude Code)` for the version probe
- **THEN** the version read is `2.1.347`

### Requirement: Nothing outside the catalog names an agent
No production source outside the catalog and a dialect's own package SHALL refer to a dialect's package. The production sources of the modules `:domain` and `:application` SHALL spell no agent's name, as an identifier or as a string.
**Implements**: FR6, G1 of decouple-core-from-claude

#### Scenario: The core modules name no agent
- **WHEN** the production sources of `:domain` and `:application` are scanned with their comments stripped
- **THEN** no identifier holds `Claude` and no string literal is `claude`, and the scan is asserted to have reached both modules

#### Scenario: Only the catalog refers to a dialect's package
- **WHEN** every module's production sources are scanned for a reference to a dialect's package
- **THEN** the only files that hold one are the catalog and the files of that dialect's own package

### Requirement: An agent's name is reserved
A law SHALL NOT declare an executor under the name of an agent of the catalog, whether or not any block of the law names that agent.
**Implements**: FR4 of decouple-core-from-claude

#### Scenario: A reserved agent name the law does not use is still refused
- **WHEN** a law whose blocks name no agent declares `executors.claude`
- **THEN** the load fails with a located error naming the declaration as an agent's name

### Requirement: An agent round receives its own agent's credentials only
The credentials granted to an agent round SHALL be the ones the dialect of the round's agent declares and the grant admits. A credential that only another agent's dialect declares SHALL NOT be in the round's environment.
**Implements**: FR11, NFR-S1 of decouple-core-from-claude

#### Scenario: A round does not receive another agent's secret
- **WHEN** the catalog holds two agents, each with a secret present in the factory's environment, and a round of the first agent runs
- **THEN** the child's environment holds the first agent's secret and not the second's
