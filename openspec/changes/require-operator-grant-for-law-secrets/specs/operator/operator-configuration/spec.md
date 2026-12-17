## MODIFIED Requirements

### Requirement: Every key declares where it may be set
Every `factory.*` key SHALL declare exactly one level: `host` — the host file or the command line; `project` — the project file or the command line; `any` — every source; `sandbox-boundary` — the project file only. The sandbox-boundary keys SHALL be `factory.bindings.*`, `factory.sandbox.image`, `factory.egress.sandbox`, `factory.sandbox.env-passthrough` and `factory.sandbox.executor-credentials`; `factory.egress.in-process` SHALL be a `project` key.
**Implements**: FR6, NFR-S1 of add-project-registry; FR17 of migrate-verify-to-executor-contract; FR7 of require-operator-grant-for-law-secrets

#### Scenario: A boundary key in the host file
- **WHEN** `factory.yaml` sets `factory.egress.sandbox`
- **THEN** startup stops with a violation naming the file and line and the project files the key belongs in

#### Scenario: A boundary key on the command line
- **WHEN** the operator passes `--factory.bindings.default=host`
- **THEN** startup stops with a violation saying the key is read only from `projects/<name>/project.yaml`

#### Scenario: A host key in a project file
- **WHEN** a project file sets `factory.docker-command-timeout`
- **THEN** startup stops with a violation naming `factory.yaml` or the command line as the places for it

#### Scenario: A key's level is declared beside its definition
- **WHEN** a `factory.*` key is defined
- **THEN** its level is read from the key's own definition, declared nowhere else, and a definition carrying no level is refused naming the key

#### Scenario: A plugin subtree takes its root's level
- **WHEN** a key below a plugin-contributed subtree such as `factory.check.<provider>` or `factory.connections.<name>` is set
- **THEN** the key is checked against the level declared for that subtree's root

#### Scenario: The executor credentials list on the command line
- **WHEN** the operator passes `--factory.sandbox.executor-credentials=ACME_API_KEY`
- **THEN** startup stops with a violation saying the key is read only from `projects/<name>/project.yaml`

## ADDED Requirements

### Requirement: The operator lists the credentials a law's executors may receive
`factory.sandbox.executor-credentials` SHALL be a list of variable names, empty by default. An
entry that is not a variable name SHALL stop startup with a violation naming the file and the
line. An entry that `factory.sandbox.env-passthrough` also holds SHALL stop startup the same way,
since a name every child receives cannot be granted to one.
**Implements**: FR7, NFR-O1 of require-operator-grant-for-law-secrets

#### Scenario: The default grants nothing
- **WHEN** a project file does not set the key
- **THEN** no credential a law declares for a program executor is granted

#### Scenario: A malformed entry stops startup
- **WHEN** the list holds `acme key`
- **THEN** startup stops with a violation naming the file, the line and the grammar of a variable name

#### Scenario: A name passed through to every child is refused
- **WHEN** the list and `factory.sandbox.env-passthrough` both hold `GH_TOKEN`
- **THEN** startup stops with a violation naming both keys
