# cli/operator-doctor

## ADDED Requirements

### Requirement: Doctor reports the secrets adapter and the secrets store
`gnomish doctor` SHALL report the selected secrets adapter. With the store selected it SHALL report whether the login secret is present in its source, and SHALL open no connection to the store unless `--online` is given: each declared secret is then reported with the path it is read from and as not probed. With `--online` it SHALL report the login and the presence of every declared secret, each from the adapter's own assessment.
**Implements**: FR9, UX4 of add-vault-secrets-provider

#### Scenario: The adapter is named
- **WHEN** `gnomish doctor` runs with no `factory.secrets.*` key set
- **THEN** one `ok` line names the env/file adapter, and the secret lines are those of that adapter

#### Scenario: Offline, the login secret is checked and the store is not probed
- **WHEN** `gnomish doctor` runs without `--online`, with `vault` selected and the login secret present
- **THEN** one `ok` line names the login secret's source and entry, each declared secret is an `ok` line naming its store path and saying it was not probed, and no connection to the store is opened

#### Scenario: A missing login secret fails with its fix
- **WHEN** the login secret is absent from its source
- **THEN** the line is `fail`, naming the source and the entry, and its fix is the command that creates the entry

#### Scenario: Online, the login and every declared secret are probed
- **WHEN** `gnomish doctor --online` runs with `vault` selected and a usable store
- **THEN** one `ok` line reports the login to the store's address, and each declared secret is `ok` with the path it was found at or `fail` with the paths searched

#### Scenario: Online, an unusable store fails once
- **WHEN** `gnomish doctor --online` runs and the store is unreachable or refuses the login
- **THEN** one `fail` line names the address and the cause the startup would name, the secret lines say the store could not be probed, and the remaining checks still run

#### Scenario: No store credential in doctor output
- **WHEN** `gnomish doctor --online --json` runs with `vault` selected
- **THEN** the output holds no secret value, no login secret and no store token
