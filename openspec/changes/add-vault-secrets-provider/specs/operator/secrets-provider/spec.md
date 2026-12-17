# operator/secrets-provider

## ADDED Requirements

### Requirement: One host key selects the secrets adapter, and adapters are never mixed
`factory.secrets.provider` SHALL select the adapter behind the `SecretsProvider` port: `env-file` or `vault`. Every `factory.secrets.*` key SHALL be a `host` key. With `vault` selected, every secret SHALL be read from the secrets store alone: no secrets folder, `*_FILE` variable or environment variable is consulted, and a secret the store lacks is absent.
**Implements**: FR1, FR3, G3 of add-vault-secrets-provider

#### Scenario: The store is selected by one key
- **WHEN** `factory.yaml` sets `factory.secrets.provider: vault` with a complete `factory.secrets.vault` block
- **THEN** every consumer of the port receives values read from the secrets store, and no consumer's configuration or code differs from a run on the env/file adapter

#### Scenario: A secret only on disk is absent when the store is selected
- **WHEN** `vault` is selected, the store holds no `GNOMISH_GITHUB_TOKEN`, and a file of that name exists in the host secrets folder and a variable of that name is set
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
**Implements**: FR2, G4 of add-vault-secrets-provider
**Notes**: The engine's mount defaults to `secret` and the path to `gnomish`; both are keys of the `factory.secrets.vault` block.

#### Scenario: A host secret is read from the store
- **WHEN** the store holds the entry `gnomish/GNOMISH_GITHUB_TOKEN` with the field `value`
- **THEN** the port resolves `GNOMISH_GITHUB_TOKEN` to that field's content

#### Scenario: A project entry wins over the host entry
- **WHEN** the store holds `gnomish/projects/widgets/GNOMISH_GITHUB_TOKEN` and `gnomish/GNOMISH_GITHUB_TOKEN`, and the command resolved the project `widgets`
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

### Requirement: The factory logs in with a role and holds the token in memory
The factory SHALL log in to the store with the AppRole method, presenting the configured role identifier and the login secret, and SHALL hold the returned token in memory only. It SHALL log in again by itself when the token's lifetime has run out, and once when the store refuses a request with the token it holds.
**Implements**: FR4, NFR-P1 of add-vault-secrets-provider

#### Scenario: The first read logs in
- **WHEN** the first secret is read and no token is held
- **THEN** one login is made, then the read, and the token is written to no file

#### Scenario: A held token is reused
- **WHEN** a second secret is read while the held token's lifetime has not run out
- **THEN** no login is made

#### Scenario: An expired token causes a new login
- **WHEN** a secret is read after the held token's lifetime has run out
- **THEN** the factory logs in again before the read, with no restart

#### Scenario: A token the store refuses is replaced once
- **WHEN** the store answers a read with a refusal of the token while the factory's clock still considers it valid
- **THEN** the factory logs in once and repeats the read once; a second refusal is an unusable store

### Requirement: The login secret comes from a protected source the operator names
The login secret SHALL be read from the source that `factory.secrets.vault.login-secret.source` names. The source `keychain` is the macOS login Keychain. The source `secret-service` is the Linux Secret Service. The source `systemd-credential` is the credential of that name which systemd hands the service. The secret SHALL be read at each login and not retained between logins. The factory SHALL run only a command of its own choosing, and the configuration supplies the entry's name alone.
**Implements**: FR5, G2, NFR-S3 of add-vault-secrets-provider

#### Scenario: Keychain source
- **WHEN** the source is `keychain` with the name `gnomish-vault-login`
- **THEN** the login secret is the password of the generic Keychain entry with that service name and the account `gnomish-factory`

#### Scenario: Secret Service source
- **WHEN** the source is `secret-service` with the name `gnomish-vault-login`
- **THEN** the login secret is the Secret Service item with the attributes `service=gnomish-factory` and `name=gnomish-vault-login`

#### Scenario: Systemd credential source
- **WHEN** the source is `systemd-credential` with the name `gnomish-vault-login` and the service was started with that credential
- **THEN** the login secret is the content of the file of that name in the service's credentials directory, surrounding whitespace removed

#### Scenario: A missing entry names the command that creates it
- **WHEN** the named entry does not exist in the selected source
- **THEN** the store is refused as unusable, and the message names the source, the entry and the command that creates the entry without placing the secret on a command line

#### Scenario: A systemd credential outside a service
- **WHEN** the source is `systemd-credential` and the process has no credentials directory
- **THEN** the store is refused as unusable, naming the unit directive that provides the credential

#### Scenario: A credentials directory without the credential
- **WHEN** the source is `systemd-credential`, the process has a credentials directory, and no file of the configured name is in it
- **THEN** the store is refused as unusable, naming the directory and the entry

#### Scenario: A locked keyring is named with the missing entry
- **WHEN** the source is `secret-service` and the lookup returns nothing
- **THEN** the refusal says the entry is missing or the keyring is locked, because the Secret Service answers both the same way

#### Scenario: No source is guessed
- **WHEN** `login-secret.source` is absent or names none of the three sources
- **THEN** startup stops with a configuration violation listing the three accepted values

#### Scenario: The login secret never travels in a command line
- **WHEN** the factory reads the login secret from the Keychain or the Secret Service
- **THEN** the command line it runs carries the entry's name and no secret, and its standard input is empty

#### Scenario: A source command that does not return is ended
- **WHEN** the source's command has not finished within its bound, as when it waits for a human's answer
- **THEN** the command is ended, the store is refused as unusable naming the source and the bound, and the factory does not stall

### Requirement: The store is reached over TLS through in-process egress control
The store's address SHALL be `https` unless its host is a loopback address. Every request to the store SHALL pass the factory's in-process egress control, the address being a grant of the operator medium; `factory.secrets.vault.egress` MAY grant further hosts or address classes, and `factory.secrets.vault.ca-file` MAY name the certificate authorities trusted for the store. A redirect SHALL be followed only to a granted host.
**Implements**: FR6, NFR-S4 of add-vault-secrets-provider

#### Scenario: A plain-http address off the loopback is refused
- **WHEN** `factory.secrets.vault.address` is `http://bao.example.net:8200`
- **THEN** startup stops with a violation naming the key and saying the address must be `https`

#### Scenario: A loopback address may be plain http
- **WHEN** the address is `http://127.0.0.1:8200` and `factory.secrets.vault.egress` lists `loopback`
- **THEN** the store is reached

#### Scenario: A store on a private network needs its grant
- **WHEN** the address resolves to a private-network address and no entry of `factory.secrets.vault.egress` covers it
- **THEN** the request is refused by the egress control, naming `factory.secrets.vault.egress` as the key that grants it

#### Scenario: A private certificate authority is trusted for the store
- **WHEN** the store's certificate is signed by an authority in the file `ca-file` names
- **THEN** the store is reached, and a store whose certificate no trusted authority signed is refused as unusable

#### Scenario: A redirect to an ungranted host is not followed
- **WHEN** the store answers with a redirect to a host that is neither the address's host nor granted by `egress`
- **THEN** the redirect is not followed and the store is refused as unusable, naming the host

#### Scenario: An oversized response is not read
- **WHEN** the store's response exceeds the response size bound
- **THEN** reading stops at the bound and the store is refused as unusable

### Requirement: A value read from the store is reused for a bounded period
A secret's answer from the store, present or absent, SHALL be reused within one process for `factory.secrets.vault.cache-ttl` and then read again. While the store is unreachable, a value read earlier SHALL keep being returned past that period, with one suppressed warning naming the store; an absent answer SHALL NOT be kept past it.
**Implements**: FR7, NFR-R1, NFR-P1 of add-vault-secrets-provider
**Notes**: The default period is five minutes; the reason for serving a stale value is that a secret revoked at its target fails there anyway, while a daemon that loses every secret on a store restart stops all work.

#### Scenario: A second read within the period makes no request
- **WHEN** a secret is read twice within the period
- **THEN** the store receives one read sequence

#### Scenario: A rotated secret is picked up after the period
- **WHEN** the entry's value changes in the store and the period has passed since the last read
- **THEN** the next read returns the new value, with no restart

#### Scenario: A read value survives a store outage
- **WHEN** a secret was read, the period has passed, and the store is unreachable
- **THEN** the earlier value is returned and one warning names the store's address

#### Scenario: A first read during an outage is an unusable store
- **WHEN** a secret that was never read is asked for while the store is unreachable
- **THEN** the store is refused as unusable and no value is invented

#### Scenario: A waiter for a cached value does not wait for another request
- **WHEN** one thread is blocked in a request to the store and another asks for a secret whose answer is within its period
- **THEN** the second thread returns at once

### Requirement: An unusable store is an operator precondition, never an absent secret
A store the factory cannot use SHALL be an operator precondition. It SHALL be refused at startup before any tracker call. After a claim it SHALL be a typed result that releases the claim plainly and exits 8. Under `serve` it SHALL be a daemon condition whose probe is a login.
**Notes**: A store cannot be used when it is unreachable, refuses the login, refuses a read, answers what the factory cannot read, or when the login secret is missing.
**Implements**: FR8, G5, NFR-P2, NFR-O1, UX3 of add-vault-secrets-provider

#### Scenario: An unreachable store stops serve before the first claim
- **WHEN** `serve` starts with `vault` selected and the store answers none of the attempts
- **THEN** the process exits as a startup failure naming the store's address and the cause, and the tracker received no request

#### Scenario: A refused login names the role
- **WHEN** the store refuses the login
- **THEN** the refusal names the address and the role identifier and says the login secret or the role is not accepted, and names no secret

#### Scenario: A read the policy refuses names the path
- **WHEN** the store refuses a read with a fresh token
- **THEN** the refusal names the path and says the role's policy does not allow reading it

#### Scenario: A store lost after a claim releases the claim plainly
- **WHEN** a claimed run of `take` meets an unusable store
- **THEN** the run ends with the operator-precondition result naming the secrets store, the claim is released with no abort marker, and the exit code is 8

#### Scenario: Serve holds the feed while the store is unusable
- **WHEN** a slot under `serve` meets an unusable store
- **THEN** the secrets-store condition opens with one warning, the feed claims nothing while it is open, and a login that succeeds closes it

#### Scenario: The daemon keeps probing until the store returns
- **WHEN** the secrets-store condition is open under `serve` and the store stays unusable for hours
- **THEN** the daemon does not exit, it probes the store on the growing, capped and randomised cadence every daemon condition uses, and it resumes claiming after the first probe that passes, with no restart

#### Scenario: Running work with secrets already read continues
- **WHEN** the store becomes unusable while a slot runs a task whose secrets were read earlier
- **THEN** that task continues with the values already read, and only a read of a secret never read before meets the unusable store

#### Scenario: A sealed store is unusable
- **WHEN** the store answers that it is sealed or not initialised
- **THEN** the store is refused as unusable, the message saying so

### Requirement: A store that does not answer is tried again before it counts as unusable
A request to the store that got no answer within its bound, failed on the connection, or was answered with a server error or a rate limit SHALL be made again, up to `factory.secrets.vault.retry-attempts` attempts in all. The first wait is `retry-first-wait`, each further wait is twice the one before, and every wait is randomised. An answer that another attempt cannot change SHALL NOT be tried again. Doctor and the daemon condition's probe SHALL make one attempt.
**Implements**: FR12, NFR-R1 of add-vault-secrets-provider
**Notes**: The defaults are six attempts and a first wait of 2 s, which keeps trying for about one minute; the keys apply to every command alike.
**Notes**: No ceiling is configured, and `retry-attempts` is at most 10, so the longest wait follows from the two keys.
**Notes**: A sealed store counts as a server error, because a store is sealed while it restarts.

#### Scenario: A store that answers on a later attempt is used
- **WHEN** the store fails the first two attempts of a read with a server error and answers the third
- **THEN** the secret is returned, no refusal is raised, and no operator event above debug level is logged

#### Scenario: The waits double from the configured first wait
- **WHEN** `retry-attempts` is 6 and `retry-first-wait` is 2 s, and the store answers no attempt
- **THEN** the waits between the attempts are 2, 4, 8, 16 and 32 seconds, each within a fifth of that value

#### Scenario: A store silent on every attempt is unusable
- **WHEN** the store answers none of the configured attempts
- **THEN** the store is refused as unusable after the last attempt, and the message names the address and the number of attempts made

#### Scenario: A refused login is not tried again
- **WHEN** the store refuses the login
- **THEN** exactly one login request was made before the refusal is raised

#### Scenario: A probe makes one attempt
- **WHEN** `gnomish doctor --online` or the secrets-store condition's probe meets a store that does not answer
- **THEN** one request is made and the result is reported without a further attempt

#### Scenario: An interrupted wait stops at once
- **WHEN** the calling thread is interrupted while the factory waits before a new attempt
- **THEN** the wait ends, no further attempt is made, and the interrupt is preserved

### Requirement: Store credentials and values never leave the factory process
With `vault` selected, no secret value, login secret or store token SHALL appear in a log line, an exception message, a command line, a file the factory writes, or the environment of a child process or a box, except a secret value an existing allowlisted seam already admits. A box SHALL gain no route to the store.
**Implements**: NFR-S1, NFR-S2, NFR-O2, G1 of add-vault-secrets-provider

#### Scenario: No credential in the log of a full run
- **WHEN** `take` delivers a task with every secret read from the store, logging at debug level
- **THEN** the log contains no secret value, no login secret and no store token

#### Scenario: Nothing of the store reaches a box
- **WHEN** a box is created while the factory holds a store token
- **THEN** the box's environment holds neither the token nor the login secret, and its egress allowlist does not gain the store's host

#### Scenario: No secret file is needed on disk
- **WHEN** `take` runs with `vault` selected, empty secrets folders and no credential variable in the environment
- **THEN** the task is delivered

## MODIFIED Requirements

### Requirement: Env/file adapter is the zero-infrastructure default
An adapter resolving secrets from environment variables and local
files SHALL be the default implementation, requiring no additional
services. It SHALL resolve a secret named `N` from the first of: the file
`N` in the resolved project's secrets folder
(`GNOMISH_HOME/projects/<name>/secrets/N`), the file `N` in the host secrets
folder (`GNOMISH_HOME/secrets/N`), the file named by the variable `N_FILE`,
and the variable `N`.
**Implements**: FR18 of add-sandbox-core; FR8, NFR-S2 of add-project-registry; FR1 of add-vault-secrets-provider
**Notes**: The store adapter is stated by its own requirements, from `One host key selects the secrets adapter, and adapters are never mixed` on; an OIDC bootstrap arrives with the change that runs the factory where a platform issues a workload identity.

#### Scenario: Works out of the box
- **WHEN** an operator configures secrets as env vars or file paths and starts the factory
- **THEN** all factory secrets resolve through the port with no extra infrastructure

#### Scenario: Project secret wins over host and environment
- **WHEN** `GNOMISH_GITHUB_TOKEN` exists as a file in the project's secrets folder, as a file in the host secrets folder, and as an environment variable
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
