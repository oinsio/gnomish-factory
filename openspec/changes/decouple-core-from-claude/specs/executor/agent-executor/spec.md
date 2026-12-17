# executor/agent-executor

## MODIFIED Requirements

### Requirement: Agent CLI is a named executor of the contract
Each agent the pipeline law names SHALL be one executor in the executor registry, under the
agent's name, implementing the contract's interface in roles `transform`, `verdict`, `decision`,
built from the agent round runner and that agent's dialect; role-specific round classes SHALL NOT
exist. An agent the law does not name SHALL have no entry.
**Implements**: FR1, FR2, G2 of extract-agent-round-runner; FR4, FR10 of decouple-core-from-claude

#### Scenario: Round through the registry
- **WHEN** a stage names the Claude executor
- **THEN** its round runs through the registry-resolved executor and the one runner

#### Scenario: An agent the law does not name is not registered
- **WHEN** every agent block of the law names `claude` and the catalog knows a second agent
- **THEN** the run's registry holds an agent entry named `claude` and none for the second agent
- **AND** the second agent's program is not looked up and none of its credentials is required
