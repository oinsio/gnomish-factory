# Proposal: add-vault-secrets-provider

## Why

Every secret the factory holds lies today in a file or an environment variable on the factory's
machine, in the clear. That covers the tracker token, the agent credential and the tokens of the
checks. A stolen disk or a backup of the factory home gives all of them away. A secret cannot be
revoked without touching every machine, and nobody can say who read what. The `SecretsProvider`
port was built with one adapter and the promise of a second one (`add-sandbox-core` says
"Vault-class and OIDC adapters arrive with later changes"). Nothing has delivered it.

The operator wants the secrets in a secrets store, read through an adapter, with one hard
condition: **nothing the factory needs to reach the store may lie on disk in the clear**.
Otherwise the store only moves the problem. This change delivers the read-only half. It comes
first in the sequence that leads to a second agent CLI. The login file of that CLI must later be
kept in the same store and written back by the factory. That writing half is a separate change
(NG1).

## What Changes

- **ADDED**: a second adapter of the `SecretsProvider` port. It reads secrets from a
  Vault-compatible secrets store (HashiCorp Vault or OpenBao) over HTTP.
- **ADDED**: operator configuration `factory.secrets.*`. It selects the secrets adapter and
  describes the store. The adapters are never mixed: when the store is selected, every secret
  comes from it.
- **ADDED**: the **login secret**, which is the one secret the factory presents to the store.
  It is read from a protected source the operator names: the macOS Keychain, the Linux Secret
  Service, or a systemd credential. It never lies on disk in the clear and never travels in a
  command line.
- **ADDED**: a secrets store the factory cannot use is an operator precondition. It is refused
  at startup before the first claim, it is a typed result after a claim, and it is a daemon
  condition under `serve`.
- **ADDED**: `gnomish doctor` reports the selected adapter and the login secret. With
  `--online` it also reports the store and every declared secret in it.
- **ADDED**: the retry of a GitHub connection becomes configurable with the same two keys the
  store has, `retry-attempts` and `retry-first-wait`. The store is the second place in the factory
  that repeats an HTTP request with a growing wait, so the arithmetic of the wait is extracted
  and shared by both, and only the names of the settings differ. The retry of a git network
  command gets the same two keys, `factory.git-retry-attempts` and
  `factory.git-retry-first-wait`, and uses the same arithmetic.
- **MODIFIED**: the env/file adapter stays the default and stays supported. The documentation
  describes it as not recommended, because its secrets lie on disk in the clear.

There is no **BREAKING** change: an installation that sets no `factory.secrets.*` key behaves
as before.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `operator/secrets-provider`: the Vault-compatible adapter, the adapter selection, the login
  secret and its sources, and the behaviour when the store cannot be used. The scenario "The
  env/file adapter is the only adapter" is narrowed to the default selection.
- `cli/operator-doctor`: the secrets-store checks.
- `operator/vendor-connection-profile`: the two retry keys of a GitHub connection.
- `git/git-task-persistence`: the two retry keys of a git network question.

## Goals

- **G1**: an operator can run `take` and `serve` with every factory secret read from a
  Vault-compatible store. No secret value lies in any file under the factory home or in the
  factory's environment.
- **G2**: the secret the factory logs in with is protected at rest on macOS, on Linux with a
  desktop session and on Linux without one.
- **G3**: no consumer of the `SecretsProvider` port changes. Switching the adapter is a
  configuration edit.
- **G4**: one adapter serves HashiCorp Vault and OpenBao, with no client library.
- **G5**: a store that is down, refuses the login or lacks the login secret stops the factory
  with a message that names the cause and the fix. It costs no claim.

## Non-Goals

- **NG1**: writing to the store, check-and-set, and any secret the factory itself updates.
  This is picked up by the change that stores a secret the factory must write back. The first
  such secret is the login file of a second agent CLI. That change also designs the race of two
  factories on one store.
- **NG2**: any login method other than AppRole. That excludes platform or workload identity
  (OIDC, cloud IAM, Kubernetes), a one-time response-wrapped pass handed over at startup, and a
  secret typed at a terminal. This is picked up by the change that runs a factory or an executor
  where no OS key store and no systemd exists, or on a platform that issues a workload identity.
  For OIDC that change is `add-sandbox-cloud-executor`. This non-goal restates, with a
  condition, the deferral of `add-sandbox-core` ("Vault-class and OIDC adapters arrive with later
  changes"). This change takes up the Vault half of it.
- **NG3**: a secrets adapter that runs an operator-supplied command. This is rejected, not
  deferred. An arbitrary command in the configuration runs with the factory's rights, gives no
  audit trail and cannot express a write with a version check.
- **NG4**: a key that never leaves the machine's security chip (Secure Enclave, TPM) and is
  only used to sign. This is picked up by the change that adds native code to the factory, or
  by a JDK that can use a non-exportable key for client authentication.
- **NG5**: secrets adapters as external plugins. `add-plugin-architecture` NG4 and
  `split-into-modules` NG6 left secrets as a module boundary, and that stands. This is picked up
  by the change that adds a secrets backend the project will not maintain in-tree.
- **NG6**: dynamic secrets, the KV version 1 engine, Vault Enterprise namespaces, and following
  a standby node's redirect. Each is picked up by the first operator whose store needs it.
- **NG7**: removing or migrating the env/file adapter.
- **NG8**: reading the macOS Keychain from a process with no login session (a launchd daemon).
  This is picked up by the change that runs the factory on macOS outside a user session.
- **NG9**: a secrets adapter or a store selected per project. The keys are host keys. A
  project's own secrets are a path in the one store.

## Users & Scenarios

- **U1, an operator on a macOS workstation**, keeps the factory's secrets in an OpenBao that the
  team runs. The operator puts the login secret into the login Keychain once, sets five lines in
  `factory.yaml`, and deletes the files under `GNOMISH_HOME/secrets`.
- **U2, an operator of a Linux server**, runs `serve` as a systemd service. The login secret is
  a systemd credential encrypted to the machine, so a copy of the disk holds no usable secret.
- **U3, an operator on a Linux desktop**, does what U1 does, with the Secret Service in place of
  the Keychain.
- **U4, an operator whose store is down**, starts `serve` and reads one line that names the
  store's address and the cause. No task is claimed.
- **U5, an operator checking a setup**, runs `gnomish doctor --online` and sees the adapter, the
  login secret, the login and each declared secret, each with its fix.
- **U6, an operator with no store**, changes nothing and keeps the env/file adapter.

## Requirements

### Functional

- **FR1**: `factory.secrets.provider` SHALL select the secrets adapter: `env-file`, which is
  the default, or `vault`. Every `factory.secrets.*` key SHALL be a `host` key. When `vault` is
  selected and the store's keys are incomplete, startup SHALL stop with the configuration
  report.
- **FR2**: When `vault` is selected, a secret named `N` SHALL be read from the store's
  key-value engine, version 2. The resolved project's path is read first and the host path
  second, and the first path that holds `N` decides. A name that is not one path segment SHALL
  be refused as the env/file adapter refuses it.
- **FR3**: The adapters SHALL NOT be mixed. When `vault` is selected, no secret is read from
  the secrets folders, from a `*_FILE` variable or from the environment, and a secret the store
  lacks is absent.
- **FR4**: The factory SHALL log in to the store with the AppRole method and hold the resulting
  token in memory only. When the token has expired or the store refuses it, the factory SHALL
  log in again by itself, once per refused request.
- **FR5**: The login secret SHALL be read from the source the operator names: `keychain` (the
  macOS Keychain), `secret-service` (the Linux Secret Service) or `systemd-credential` (a
  credential systemd hands the service). It SHALL be read at each login and SHALL NOT be
  retained between logins. No source is guessed, and there is no default.
- **FR6**: The store's address SHALL be `https`, unless its host is a loopback address. Every
  request to the store SHALL go through the factory's in-process egress control. The operator
  MAY grant further hosts or address classes for the store, and MAY name a file of trusted
  certificate authorities for it. A redirect SHALL NOT be followed to a host the operator did
  not grant.
- **FR7**: A secret read from the store SHALL be reused for a bounded period, the operator's
  `cache-ttl`. After that period it is read again, so a rotated secret is picked up without a
  restart. An absent answer SHALL be reused for the same period.
- **FR8**: A store the factory cannot use SHALL be an operator precondition, never an absent
  secret. A store cannot be used when it is unreachable, refuses the login, refuses a read its
  policy should allow, or when the login secret is missing from its source. The precondition is
  refused at startup before any tracker call. After a claim it is a typed result that releases
  the claim plainly. Under `serve` it is a daemon condition whose probe is a login.
- **FR9**: `gnomish doctor` SHALL report the selected adapter. With `vault` it SHALL report
  whether the login secret is present in its source. With `--online` it SHALL report the login
  and the presence of every declared secret in the store. Without `--online` it SHALL open no
  connection to the store and SHALL say that the store was not probed.
- **FR10**: The operator guide SHALL describe the setup for Vault and for OpenBao (the engine,
  the policy, the role). It SHALL describe each login-secret source with the command that stores
  the secret without putting it into the shell history. It SHALL describe the env/file adapter
  as supported but not recommended. The glossary SHALL define **secrets store** and **login
  secret**, and an ADR SHALL record the durable decisions.
- **FR11**: Both adapters SHALL pass one port-level contract suite.
- **FR12**: A request the store did not answer, or answered with a server error, SHALL be tried
  again before the store counts as unusable. The number of attempts is the operator's
  `retry-attempts`, 6 by default. The wait before the second attempt is the operator's
  `retry-first-wait`, 2 s by default. Each further wait is twice the one before, and every wait is
  randomised. No ceiling is configured: the longest wait follows from the two keys, and the
  number of attempts is at most 10. With the defaults the factory keeps trying for about one minute. The two keys
  apply to every command alike.
  An answer that another attempt cannot change SHALL NOT be tried again: a refused login, a
  refused read, an untrusted certificate, an ungranted redirect, or a missing login secret.

- **FR13**: A GitHub connection SHALL accept `retry-attempts` and `retry-first-wait`, in a connection
  profile or inline, with its present behaviour as the default: four attempts and a first wait
  of 500 ms. One component SHALL compute the wait before an attempt for the store and for
  GitHub alike.

- **FR14**: The retry of a git network question SHALL be configurable by
  `factory.git-retry-attempts` and `factory.git-retry-first-wait`, with its present behaviour as
  the default: three attempts and a first wait of 500 ms. It SHALL use the component of FR13.

### Non-Functional: Performance

- **NFR-P1**: In one process, a secret name SHALL cost at most one read sequence per
  `cache-ttl`, and a login SHALL happen only when no usable token is held. Concurrent first
  reads MAY each log in.
- **NFR-P2**: Every request to the store and every run of a system command SHALL be bounded.
  The bound of a request is the operator's `request-timeout`, 10 s by default. The bound of a
  command is 10 s.

### Non-Functional: Reliability

- **NFR-R1**: A secret value once read SHALL stay usable while the store is unreachable, until
  the store answers again. One suppressed warning names the store.
- **NFR-R2**: No lock SHALL be held across a request to the store or a system command. A thread
  that only needs a cached value never waits for another thread's request.
- **NFR-R3**: A system command that asks a human something SHALL NOT stall the factory. Its
  standard input is empty and its bound ends it.

### Non-Functional: Observability

- **NFR-O1**: Each of these SHALL be one catalogued operator event: the store not usable (with
  the address and the cause), a stale value served during an outage, the daemon condition opened
  and the daemon condition closed. A successful login and a read are debug lines.
- **NFR-O2**: Every message about the store SHALL name its subject, which is the address, the
  path read or the source of the login secret. It SHALL never name a value.

### Non-Functional: Security

- **NFR-S1**: No secret value, login secret or store token SHALL appear in a log line, an
  exception message, a `toString`, a command line, an environment variable the factory sets, or
  a file the factory writes.
- **NFR-S2**: The store token and the login secret SHALL never enter a child process's
  environment or a box, and this change SHALL NOT make the store reachable from a box.
- **NFR-S3**: The system command that reads the login secret SHALL be a fixed command of the
  factory's own choosing. The configuration supplies only the name of the entry.
- **NFR-S4**: A response from the store SHALL be read within a size bound and never logged.

### Non-Functional: Cost

Not applicable, because the change spends no model tokens.

## Operator Experience Criteria

- **UX1**: The whole setup is one block in `factory.yaml`:
  ```yaml
  factory:
    secrets:
      provider: vault
      vault:
        address: https://bao.example.net:8200
        role-id: 7c1a…                 # an identifier, not a secret
        login-secret:
          source: keychain             # keychain | secret-service | systemd-credential
          name: gnomish-vault-login
  ```
- **UX2**: When the login secret is missing, the message names the source, the entry and the
  exact command that creates it.
- **UX3**: When the store cannot be used, one line names the address, the cause and the fix.
  The cause is one of: unreachable, login refused, read refused for a named path.
- **UX4**: `gnomish doctor` prints one line for the adapter and one for the login secret. With
  `--online` it prints one line for the login and one per declared secret, naming the path
  where the secret was looked for.
- **UX5**: An operator who never sets `factory.secrets.*` sees no new line and no new behaviour.

## Success Metrics

- **M1**: The port contract suite passes for both adapters, every scenario of it, in the
  ordinary `check`.
- **M2**: One end-to-end spec runs `take` against a real OpenBao container with an empty
  secrets folder and an environment that holds no credential, and the task is delivered.
- **M3**: In that spec, a search of the factory's log, of the box's environment and of the
  factory home for each secret value, the login secret and the store token finds nothing.
- **M4**: With the store's port closed, `serve` exits before any tracker call after exactly
  `retry-attempts` connection attempts, and the tracker stand-in records zero requests. With the
  defaults the waits add up to 62 s before randomisation: 2, 4, 8, 16 and 32 seconds.
- **M5**: The mutation score is 100% for the new production classes, with exemptions only by
  the bars of the testing rule.
- **M6**: Each of the three login-secret sources is measured once on its real platform, and the
  measurement is recorded in the design. The stand-in presets of the specs reproduce the
  measured exit codes and output.

## Open Questions

- **Q1**: Which OpenBao image tag does the end-to-end spec pin? The task that adds the
  container fixture answers it. The answer changes no requirement.
- **Q2**: How do the three login-secret sources behave on a machine with a TPM and under a
  launchd agent? The sources were measured on 2026-12-17 without a TPM and in a terminal session
  (design, "Measured platform facts"). The remaining two cases change no requirement.

## Impact

- **Modules**: `:adapters` gets the new adapter beside the env/file one. In `:httpegress` the
  one HTTP client learns a set of trusted certificate authorities. `:application` gets the
  refusal type, the seventh operator precondition and the configuration record. `:bootstrap`
  gets the selection in the composition root, the doctor checks and the end-to-end spec.
  `:operatorevent` gets the new events. `:test-fixtures` gets stand-in presets for the two
  system commands.
- **`:adapters:git`** reads the two git retry keys, and `:domain` gets the shared arithmetic
  of the wait.
- **`:githubapi`** and the three GitHub consumers (the tracker adapter, the `github-actions`
  check, the commit-status reader) read the two retry keys of their connection.
- **`gnomish-plugin-api`**: no signature changes. The javadoc of `SecretsProvider.find` gains
  the sentence that an unusable backend is an error, not an absent secret.
- **Dependencies**: none in production. The end-to-end layer pulls an OpenBao image.
- **Other open changes**: `add-sandbox-cloud-executor` planned the same adapter (its FR9) and
  MODIFIES the same requirement of `operator/secrets-provider`. This change is sequenced before
  it, and its artifacts were edited to build on this one (design D12).
- **Affected stages**: none. No stage contract changes.
