# executor/claude-dialect

## ADDED Requirements

### Requirement: Claude declares its configuration file
The Claude dialect SHALL declare one round file, `settings.json` holding an empty JSON object, so that the directory a round points `CLAUDE_CONFIG_DIR` at holds a settings file the factory wrote and no settings of the operator or of the repository.
**Implements**: FR12 of decouple-core-from-claude

#### Scenario: The round's configuration directory holds the dialect's settings file
- **WHEN** a round of the Claude dialect is launched
- **THEN** `CLAUDE_CONFIG_DIR` names the round's directory, and that directory holds `settings.json` with the content `{}`

### Requirement: Claude reports its CLI version from the init event
The Claude dialect SHALL report as the observed CLI version the `claude_code_version` of the stream's `init` event, wherever in the stream that event stands. An `init` event without the field SHALL yield no version and SHALL still be read as an `init` event.
**Implements**: FR13 of decouple-core-from-claude

#### Scenario: The version of a reference transcript is read
- **WHEN** a committed reference stream is replayed through the dialect
- **THEN** the observed CLI version equals the `claude_code_version` that stream recorded

#### Scenario: An init event that is not the first line is read
- **WHEN** other events precede the `init` event in the stream
- **THEN** the observed CLI version is the one the `init` event carries

#### Scenario: An init event without the field yields no version
- **WHEN** the `init` event carries no `claude_code_version`
- **THEN** no CLI version is observed, and the model and the session of the event are read as before

### Requirement: Claude declares the CLI versions it supports
The Claude dialect SHALL declare as its lower bound the oldest CLI version whose recorded stream its replay specs hold, and as its tested version the newest one.
**Implements**: FR14 of decouple-core-from-claude

#### Scenario: The declared versions match the recorded streams
- **WHEN** the committed reference streams are read for their `claude_code_version`
- **THEN** the lowest equals the dialect's lower bound and the highest equals its tested version

### Requirement: Claude places extra arguments after its own
The Claude dialect SHALL place the operator's extra arguments after every argument it renders itself.
**Implements**: FR9, UX5 of decouple-core-from-claude

#### Scenario: Extra arguments follow the dialect's own
- **WHEN** a request is rendered with two extra arguments
- **THEN** the rendered arguments end with those two, in order, after the dialect's own
