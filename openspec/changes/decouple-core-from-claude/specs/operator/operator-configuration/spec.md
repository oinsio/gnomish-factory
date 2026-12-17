# operator/operator-configuration

## ADDED Requirements

### Requirement: Each agent is configured under its own name
The operator MAY configure an agent under `factory.agents.<name>` with `binary`, the program to launch, and `extra-args`, a list of arguments. Without `binary` the program SHALL be the agent's name. A `<name>` the factory does not know SHALL be a configuration violation that lists the known agents. `factory.agent-cli-binary` SHALL be reported as a key no component defines.
**Implements**: FR8, NFR-O3 of decouple-core-from-claude

#### Scenario: A configured program is the one launched
- **WHEN** `factory.agents.claude.binary` is `/opt/claude/bin/claude`
- **THEN** a round of the agent `claude` launches that program

#### Scenario: Without a block the agent's name is the program
- **WHEN** no `factory.agents.claude` block is set
- **THEN** a round of the agent `claude` launches the program `claude`, resolved on the `PATH` the round receives

#### Scenario: An unknown agent name is a violation
- **WHEN** the configuration sets `factory.agents.nobody.binary`
- **THEN** startup stops with a violation naming the key and listing the agents the factory knows

#### Scenario: Extra arguments that are no list of strings are a violation
- **WHEN** `factory.agents.claude.extra-args` is a mapping, or a list that holds a mapping
- **THEN** startup stops with a violation naming the key

#### Scenario: The removed key is an undefined key
- **WHEN** the configuration sets `factory.agent-cli-binary`
- **THEN** startup stops with the violation of a key no component defines, naming the key, and the report suggests no other key
