# operator/secrets-provider

## MODIFIED Requirements

Layered on the three requirements below as written by `add-vault-secrets-provider` (sequenced
before this change): that change ADDS the first two and MODIFIES the third. This change replaces
only the example secret name in their scenarios and adds its requirement ID. Every other word of
that change's text must survive. `add-sandbox-cloud-executor` is sequenced after this change and
layers its own edit of the third requirement on this text.

### Requirement: One host key selects the secrets adapter, and adapters are never mixed
`factory.secrets.provider` SHALL select the adapter behind the `SecretsProvider` port: `env-file` or `vault`. Every `factory.secrets.*` key SHALL be a `host` key. With `vault` selected, every secret SHALL be read from the secrets store alone: no secrets folder, `*_FILE` variable or environment variable is consulted, and a secret the store lacks is absent.
**Implements**: FR1, FR3, G3 of add-vault-secrets-provider; FR3 of rename-tracker-token

#### Scenario: The store is selected by one key
- **WHEN** `factory.yaml` sets `factory.secrets.provider: vault` with a complete `factory.secrets.vault` block
- **THEN** every consumer of the port receives values read from the secrets store, and no consumer's configuration or code differs from a run on the env/file adapter

#### Scenario: A secret only on disk is absent when the store is selected
- **WHEN** `vault` is selected, the store holds no `GNOMISH_GITHUB_TASK_TRACKER_TOKEN`, and a file of that name exists in the host secrets folder and a variable of that name is set
- **THEN** the secret resolves as absent, and the consumer's error names the secret

#### Scenario: An incomplete store block stops startup
- **WHEN** `vault` is selected and `factory.secrets.vault.address`, `role-id`, `login-secret.source` or `login-secret.name` is missing
- **THEN** startup stops with the configuration report, one violation per missing key, before any tracker call

#### Scenario: A secrets key in a project file
- **WHEN** a project file sets `factory.secrets.provider`
- **THEN** startup stops with a violation naming `factory.yaml` or the command line as the places for it

#### Scenario: An unknown adapter name
- **WHEN** `factory.secrets.provider` is neither `env-file` nor `vault`
- **THEN** startup stops with a violation naming the key and the two accepted values

### Requirement: The store adapter reads a secret by name from the key-value engine
With `vault` selected, a secret named `N` SHALL be read from a Vault-compatible store's key-value engine, version 2, as the field `value` of the entry `N`: first under the resolved project's path, `<path>/projects/<project>/N`, then under the host path, `<path>/N`. The first entry that exists decides. A name that is not one path segment SHALL be refused, never sent to the store.
**Implements**: FR2, G4 of add-vault-secrets-provider; FR3 of rename-tracker-token
**Notes**: The engine's mount defaults to `secret` and the path to `gnomish`; both are keys of the `factory.secrets.vault` block.

#### Scenario: A host secret is read from the store
- **WHEN** the store holds the entry `gnomish/GNOMISH_GITHUB_TASK_TRACKER_TOKEN` with the field `value`
- **THEN** the port resolves `GNOMISH_GITHUB_TASK_TRACKER_TOKEN` to that field's content

#### Scenario: A project entry wins over the host entry
- **WHEN** the store holds `gnomish/projects/widgets/GNOMISH_GITHUB_TASK_TRACKER_TOKEN` and `gnomish/GNOMISH_GITHUB_TASK_TRACKER_TOKEN`, and the command resolved the project `widgets`
- **THEN** the project entry's value is used

#### Scenario: An entry the store does not hold is absent
- **WHEN** neither path holds an entry named `N`
- **THEN** the port resolves `N` as absent, and the store's unusable-store refusal is not raised

#### Scenario: A blank or missing value field is absent
- **WHEN** the entry `N` exists and its `value` field is missing, blank, or not a string
- **THEN** the port resolves `N` as absent

#### Scenario: A deleted entry version is absent
- **WHEN** the latest version of the entry `N` is deleted or destroyed in the store
- **THEN** the port resolves `N` as absent

#### Scenario: A name with a path separator is refused
- **WHEN** a consumer asks for a secret named `a/b` or `..`
- **THEN** the request is refused as a usage error naming the name, and no request reaches the store

#### Scenario: The same adapter serves Vault and OpenBao
- **WHEN** the contract suite of the port runs against the store adapter over a real OpenBao
- **THEN** every scenario of the suite passes with no product-specific branch in the adapter

### Requirement: Env/file adapter is the zero-infrastructure default
An adapter resolving secrets from environment variables and local
files SHALL be the default implementation, requiring no additional
services. It SHALL resolve a secret named `N` from the first of: the file
`N` in the resolved project's secrets folder
(`GNOMISH_HOME/projects/<name>/secrets/N`), the file `N` in the host secrets
folder (`GNOMISH_HOME/secrets/N`), the file named by the variable `N_FILE`,
and the variable `N`.
**Implements**: FR18 of add-sandbox-core; FR8, NFR-S2 of add-project-registry; FR1 of add-vault-secrets-provider; FR3 of rename-tracker-token
**Notes**: The store adapter is stated by its own requirements, from `One host key selects the secrets adapter, and adapters are never mixed` on; an OIDC bootstrap arrives with the change that runs the factory where a platform issues a workload identity.

#### Scenario: Works out of the box
- **WHEN** an operator configures secrets as env vars or file paths and starts the factory
- **THEN** all factory secrets resolve through the port with no extra infrastructure

#### Scenario: Project secret wins over host and environment
- **WHEN** `GNOMISH_GITHUB_TASK_TRACKER_TOKEN` exists as a file in the project's secrets folder, as a file in the host secrets folder, and as an environment variable
- **THEN** the project file's value is used

#### Scenario: Shared agent token from the host folder
- **WHEN** only the host secrets folder holds `CLAUDE_CODE_OAUTH_TOKEN`
- **THEN** every registered project resolves that value

#### Scenario: Loose permissions are refused
- **WHEN** a secret file in a secrets folder is readable by its group
- **THEN** resolution fails naming the file and `chmod 600 <file>`, and the value is not read

#### Scenario: The env/file adapter is the only adapter
- **WHEN** the factory selects its secrets adapter and `factory.secrets.provider` is not set
- **THEN** the env/file adapter is the one selected; the store adapter is selected only when the key names it

#### Scenario: A secret file's value is its trimmed content
- **WHEN** a secret is resolved from a file whose content is the value surrounded by whitespace and a trailing newline
- **THEN** the resolved value is the file's whole content with the surrounding whitespace removed
