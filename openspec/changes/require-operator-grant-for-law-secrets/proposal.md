# Proposal: require-operator-grant-for-law-secrets

## Why

The factory keeps two parties apart. The operator runs the factory and owns its secrets. The
people who commit to the target repository write the law, which is the `.gnomish/` tree. For
network addresses the factory already honours that split: a host the law names is only a request,
and it is admitted when an operator file grants it. For secret names the factory does not honour
it. A name written in the law reaches the secrets provider as it is, and the provider answers
with a file of the secrets folder or with any variable of the factory's environment.

Three places take a secret name from the law. All three were verified in the code on 2026-12-17.

1. **The `http` check.** A stage manifest names the address, the secret and the header. A
   reproduction spec sent the tracker token, `ANTHROPIC_API_KEY` and `HOME` in a request. The
   address must be on the operator's list, so the secret cannot go to an arbitrary host. It can go
   to any host the operator granted for another purpose. A host that echoes its request puts the
   secret into the check's finding, which goes to the tracker and to the gnome's next round. A
   secret in a header the manifest named, such as `X-Api-Key`, also survives a redirect to another
   host.
2. **The tracker subsection of the law.** `tracker.github` in `.gnomish/config.yaml` may carry a
   `credential` key, so the law chooses which secret is sent to the tracker's endpoint.
3. **A `program` executor of the law.** The law declares the program, the names of its
   credentials and the hosts its box may reach. The factory withholds the credentials that the
   same run declares for the tracker and for its checks. Every other name resolves, including a
   variable of the factory's own environment.

The gnome cannot use any of this, because the law is read from the trusted clone. A person who
may merge into the base branch can. That is harmless when the operator and that person are one,
and it is a loss of every factory secret when the factory serves a repository of someone else.
The next change puts all secrets into one store (`add-vault-secrets-provider`), so the reach of
one name grows. The fix belongs before that change is implemented.

Mature systems answer this in one way. npm, git, Terraform, Renovate and Maven bind a credential
to its destination on the trusted side. Maven did so after the same defect: a `pom.xml` could
reuse a server id and receive the password. Vault, Buildkite and CircleCI grant a secret to a
consumer by an explicit list and deny by default. None of the systems that were read uses a list
of forbidden names.

## What Changes

- **MODIFIED** **BREAKING**: an `http` check that needs a credential names an operator connection
  with `connection: <name>` and gives a `path`. The address, the credential, its header and its
  scheme come from the operator's `factory.connections.<name>` profile.
- **REMOVED** **BREAKING**: the `auth` block of an `http` check. A manifest that carries it is a
  load error, and the error shows the profile to write and the manifest lines that replace it.
- **ADDED**: a law-medium subsection that names a `credential` is a load error. The key stays
  legal in a connection profile and in an operator's `factory.check.<name>` subsection.
- **ADDED** **BREAKING**: a credential the law declares for a `program` executor must be listed
  in the operator's new key `factory.sandbox.executor-credentials`. A name that is not listed is
  a load error that names the key.
- **MODIFIED**: a redirect hop to another origin carries only a short list of safe headers. An
  origin is a scheme, a host and a port. Until now a fixed list of credential headers was dropped
  and every other header was kept.
- **ADDED**: the `http` check removes the value of the credential it sent from the response text
  before that text enters a finding.
- **ADDED**: an architecture spec lists every place that asks the secrets port for a name,
  with the origin of that name.
- **MODIFIED**: the operator guide, the adapter author guide and the release notes.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `verification/http-check-provider`: the credential of a check comes from an operator
  connection; the manifest gives a path; the sent credential is removed from findings.
- `operator/vendor-connection-profile`: a credential name is an operator-medium key; a profile
  may carry the header and the scheme of its credential.
- `verification/factory-egress-allowlist`: a cross-origin redirect hop carries only safe headers.
- `pipeline/pipeline-config`: a credential the law declares for a `program` executor needs the
  operator's grant.
- `operator/operator-configuration`: the key `factory.sandbox.executor-credentials` and its level.

## Goals

- **G1**: No secret name written in the law reaches the secrets port without an operator file
  that names it. All three places above are closed.
- **G2**: The credential of an `http` check is bound to the endpoint the operator wrote. No text
  of the law can send it to another origin, directly or by a redirect.
- **G3**: Setting up an authenticated `http` check is not longer for the operator than today,
  and the law's author writes less than today.
- **G4**: A manifest or a law that the change refuses says what to write instead, in the error.

## Non-Goals

- **NG1**: No transition period. The factory has no users outside this project. The old `auth`
  block is refused, not read with a warning.
- **NG2**: The secrets port keeps `find(String)`. A typed credential name would break the
  tracker plug-in interface. Pickup condition: the next change that breaks
  `gnomish-plugin-api` for another reason takes the typed name with it.
- **NG3**: The destination of a `program` executor's credential is not bound. The law grants the
  egress of its own box (design D10 of `define-executor-contract`), and this change leaves that
  as it is. The operator's list says which secrets the law may hand to its programs at all.
  Pickup condition: the change that lets an operator bound a law's box egress binds the listed
  credentials to those hosts in the same change.
- **NG4**: The removal of a sent credential from response text covers the `http` check only. The
  GitHub built-ins quote job logs, and they send their token to the vendor's own host only.
  Pickup condition: the change that adds an in-process consumer which quotes a response of a
  host other than its vendor's own applies the same removal.
- **NG5**: No masking of secrets in the output of a box, of an agent or of a `command` check.
  That is a different boundary, owned by the sandbox.
- **NG6**: No list of forbidden names. The operator's grant decides, and a missing grant refuses.

## Users & Scenarios

- **U1**: An operator adds a quality gate of a service that needs a token. The operator writes one
  profile with the address and the name of the secret. The law's author writes the profile's name
  and a path.
- **U2**: A person who may merge into the base branch edits a manifest to send another secret, or
  to send the gate's secret to another host. The law does not load, and the error says why.
- **U3**: An operator upgrades the factory with a manifest that still carries `auth`. The first
  load stops with an error that shows the profile and the manifest lines to write.
- **U4**: A law declares a `program` executor with a credential. The operator reads the load
  error, decides whether the law may have that secret, and adds one line to the project file.
- **U5**: A granted service answers a check with a redirect to another host. The credential stays
  behind, whatever header carried it.

## Requirements

### Functional

- **FR1**: An `http` check with `connection: <name>` SHALL send its request to the `api-url` of
  that operator profile joined with the check's `path`, with the profile's credential in the
  profile's header and scheme. The header defaults to `Authorization` and the scheme to `Bearer`.
- **FR2**: A check's `path` SHALL stay under the profile's endpoint: it starts with `/`, names no
  scheme and no authority, and holds no `.` or `..` segment. The interpolation whitelist applies
  to it as it does to a `url`.
- **FR3**: An `http` check without a `connection` SHALL keep its absolute `url` and SHALL carry no
  credential. `connection` with `url`, and `path` without `connection`, SHALL each be a located
  load error.
- **FR4**: An `auth` block in an `http` check SHALL be a located load error whose text shows the
  profile and the manifest lines that replace it.
- **FR5**: The host of a referenced profile SHALL be admitted for the check as an operator grant,
  with no `factory.egress.in-process` entry.
- **FR6**: A `credential` key in a law-medium subsection SHALL be a located load error, with or
  without a `connection` reference. A profile and an operator subsection keep the key.
- **FR7**: A credential the law declares for a `program` executor SHALL be granted only when the
  operator's `factory.sandbox.executor-credentials` lists its name. A name that is not listed
  SHALL be a located load error at the declaration, naming the key. The key is read from the
  project file only.
- **FR8**: A redirect hop to another origin SHALL carry only the safe headers. A hop to the same
  origin SHALL carry every header. An origin is a scheme, a host and a port.
- **FR9**: The `http` check SHALL remove the value of the credential it sent, and the header
  value it formed from it, from the response text before the text enters a finding.
- **FR10**: An architecture spec SHALL list every production call of the secrets port with the
  origin of the name it passes, and SHALL fail on a call that is not listed.
- **FR11**: The operator guide SHALL describe the profile of an `http` check and the new key, the
  adapter author guide SHALL say that a credential name is read from the `credential` key only,
  and the release notes SHALL name the three breaking steps.

### Non-Functional: Performance

None. The change adds no request and no subprocess. Every new check is a lookup at load.

### Non-Functional: Reliability

- **NFR-R1**: Every refusal of this change SHALL be a load error, raised before a round runs. No
  refusal appears in the middle of a stage, and none burns an attempt.

### Non-Functional: Observability

- **NFR-O1**: Each refusal SHALL name the file, the key and the operator key that grants what was
  asked. It SHALL never print the value of a secret.

### Non-Functional: Security

- **NFR-S1**: No text of the law medium SHALL select the secret that the factory resolves. The
  law names an operator connection, or it asks for a name that the operator listed.
- **NFR-S2**: The value of a credential SHALL appear in no finding, log line or report of the
  `http` check.
- **NFR-S3**: A credential SHALL not leave the origin it was sent to, whatever header carries it.

### Non-Functional: Cost

None. No model is called.

## Operator Experience Criteria

- **UX1**: The profile of an authenticated check is four lines at most:

  ```yaml
  factory:
    connections:
      sonar:
        api-url: https://sonar.example.com
        credential: GNOMISH_SONAR_TOKEN
  ```

  and the check in the manifest is `connection: sonar` with
  `path: /api/qualitygates/project_status?projectKey=acme`.
- **UX2**: A manifest that still carries `auth` stops the load with a text of this shape:
  `verify[1].settings.auth is no longer read: the credential of an http check comes from an
  operator connection. Add factory.connections.<name> with api-url: https://sonar.example.com and
  credential: GNOMISH_SONAR_TOKEN to the project file, and write connection: <name> and
  path: /api/... here.` The address and the name are the ones the manifest held.
- **UX3**: A law that declares an executor credential the operator did not list stops the load
  with `executors.acme.credentials[0] 'ACME_API_KEY' is not granted: add it to
  factory.sandbox.executor-credentials in the project file`.
- **UX4**: An operator who uses an unauthenticated `http` check changes nothing.

## Success Metrics

- **M1**: The three reproductions of 2026-12-17 exist as specs, and each is red before the fix
  and green after it: a manifest naming a foreign secret, a secret in a custom header crossing to
  another origin, and a reflected secret in a finding.
- **M2**: The architecture spec of FR10 lists every call of `SecretsProvider.find` in production
  code, and the number of rows equals the number of hits of
  `grep -rn "\.find(" --include='*.java'` on secrets-port receivers.
- **M3**: `grep -rn "auth:" docs README.md` finds no `http` check example with an `auth` block.
- **M4**: The root `./gradlew check` is green.

## Open Questions

None.

## Impact

- **Modules**: `:adapters` (the `http` check and the law loader), `:httpegress` (the redirect
  hop), `gnomish-plugin-api` (`ConnectionProfiles`), `:githubapi` (`GithubCredential`),
  `:sandbox:core` and `:bootstrap` (the new key, the wiring, the architecture spec).
- **Operators**: three breaking steps, each announced by a load error: move the `auth` of an
  `http` check into a profile, move a `credential` out of the law's tracker subsection into a
  profile, and list the credentials of the law's `program` executors.
- **Other changes**: no requirement this change modifies is modified by another active change, so
  no sync order is forced. `rename-tracker-token`, `add-vault-secrets-provider` and
  `decouple-core-from-claude` touch other requirements of the same capabilities. This change is
  best implemented before `add-vault-secrets-provider`, since that change widens what one name
  can reach.
- **Self-hosting**: the factory's own `.gnomish/` tree uses no `http` check with `auth`, no
  inline tracker `credential` and no `program` executor, so the pinned release keeps working.
