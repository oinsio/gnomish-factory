# Delta: executor/claude-dialect

## ADDED Requirements

### Requirement: A signal's findings name the rule and the place
In the reply schema of a `transform` request that names signals, each finding of a `signal` reply
SHALL be a closed object with `rule`, `level` (`error`, `warning` or `note`), `message`, `file`
and `symbol`. The dialect SHALL write each as a SARIF result with that rule identifier, that
level, the file as the artifact of its first location and the symbol as the fully qualified name
of that location's first logical location. An empty `file` or `symbol` SHALL be written as absent.
**Implements**: FR13, FR14 of add-signal-transitions
**Notes**: the reply schema of a `verdict` request keeps its findings as texts.

#### Scenario: A signal reply's finding becomes a result with a rule and a place
- **WHEN** a schema-valid reply gives the signal `needs-revision` with one finding whose rule is `missing-null-check`, level `error`, file `src/Foo.java` and symbol `Foo.load`
- **THEN** the answer file holds a `signal` answer whose SARIF document carries one result with that rule identifier, the level `error`, that artifact and that logical location

#### Scenario: A finding that names no place carries the rule alone
- **WHEN** a finding of a signal reply has an empty `file` and an empty `symbol`
- **THEN** its SARIF result carries the rule identifier and the level, and no location

#### Scenario: A finding repeated by a Claude stage gets one fingerprint
- **WHEN** two rounds of a stage run by Claude give a signal with a finding of the same rule, file and symbol and different messages
- **THEN** the factory computes the same fingerprint for both

#### Scenario: A request with no signal keeps its schema
- **WHEN** the reply schema of a `transform` request that names no signal, and of a `verdict` request, is read
- **THEN** each is byte-identical to the schema before this requirement

## MODIFIED Requirements

### Requirement: Claude describe
The Claude dialect SHALL describe roles `transform`, `verdict`, `decision`; capabilities
`streams_progress`, `cancel`, `signals`; enforcement level `TOOL_GATE`; its credentials, egress
host and config-directory isolation; and a settings schema that accepts exactly `allowedTools`,
`disallowedTools`, `maxTurns` and `roundTimeout`.
**Implements**: FR3, FR7, NFR-S1 of extract-agent-round-runner; FR5 of add-signal-transitions

#### Scenario: Describe names the credentials, the egress host and the config isolation
- **WHEN** the Claude dialect's describe is read
- **THEN** its credentials are `ANTHROPIC_API_KEY`, `CLAUDE_CODE_OAUTH_TOKEN`,
  `ANTHROPIC_AUTH_TOKEN`, `ANTHROPIC_BASE_URL` and `ANTHROPIC_MODEL`, its egress host is the host
  of the configured base URL, and its config-directory variable is `CLAUDE_CONFIG_DIR` together
  with the flags that disable repo-local policy sources

#### Scenario: Settings typo is a load error
- **WHEN** a judge check's settings contain `allowedTols`
- **THEN** loading reports a located error naming the stage, the check and the key

#### Scenario: No source names the credentials but the dialect
- **WHEN** production sources are grepped for `ANTHROPIC_`
- **THEN** hits exist only in the Claude dialect package

#### Scenario: Describe declares that Claude can give a signal
- **WHEN** the Claude dialect's describe is read
- **THEN** its capabilities include `signals`
