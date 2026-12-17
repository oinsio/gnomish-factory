## MODIFIED Requirements

### Requirement: http authorization resolves credentials by name at runtime
An http check that needs authorization SHALL reference an operator connection profile with
`connection: <name>`. The factory SHALL resolve the profile's credential through
`SecretsProvider` at request time and apply it in the profile's header and scheme. The manifest
SHALL carry no credential name and no credential value. The profile's credential name SHALL join
the declared credential set, so it is scrubbed from the child environment and barred from the
passthrough allowlist.
**Implements**: FR11, FR17, NFR-S1 of add-plugin-architecture; FR1, NFR-S1 of require-operator-grant-for-law-secrets

#### Scenario: Secret is injected at request time, never stored in the manifest
- **WHEN** an http check references a connection whose profile names a credential
- **THEN** the factory resolves it through `SecretsProvider` and sets the request
  header at runtime
- **AND** the committed manifest contains neither the credential's name nor its value
- **AND** that credential name joins the child-environment scrub /
  never-allowlist set for the run

#### Scenario: The header and the scheme come from the profile
- **WHEN** the referenced profile declares `header: X-Api-Key` and an empty `scheme`
- **THEN** the request carries the credential's value alone in `X-Api-Key`, and no `Authorization` header

#### Scenario: A profile without a credential sends none
- **WHEN** an http check references a connection whose profile names no credential
- **THEN** the request goes to the profile's endpoint with no credential header

## ADDED Requirements

### Requirement: An http check with a connection addresses the profile's endpoint
An http check that declares `connection: <name>` SHALL send its request to the profile's
`api-url` joined with the check's `path`. The `path` SHALL start with `/`, SHALL name no scheme
and no authority, and SHALL hold no `.` or `..` segment; a `path` that breaks this SHALL be a
located load error. The interpolation whitelist SHALL apply to a `path` as it does to a `url`.
**Implements**: FR1, FR2, NFR-S3 of require-operator-grant-for-law-secrets

#### Scenario: The request goes to the endpoint joined with the path
- **WHEN** the profile's `api-url` is `https://sonar.example.com/api` and the check's `path` is `/qualitygates/project_status?projectKey=acme`
- **THEN** the request targets `https://sonar.example.com/api/qualitygates/project_status?projectKey=acme`

#### Scenario: A path cannot name another host
- **WHEN** a check's `path` is `//evil.example.com/x`, or `https://evil.example.com/x`, or holds a `..` segment
- **THEN** loading reports a located error at the check's `path`, and no request is composed

#### Scenario: A path interpolates the run's variables
- **WHEN** a check's `path` holds `${task.branch}` and `${attempt.commit}`
- **THEN** the request addresses this run's result on the profile's host, and a variable outside the whitelist is a located load error

### Requirement: An http check takes a connection or a url
An http check SHALL declare either `connection` with `path`, or an absolute `url`. A check that
declares `url` SHALL carry no credential. `connection` together with `url`, and `path` without
`connection`, SHALL each be a located load error. A `connection` naming no defined profile SHALL
be a located load error listing the profiles that are defined.
**Implements**: FR3, NFR-R1 of require-operator-grant-for-law-secrets

#### Scenario: An unauthenticated check keeps its url
- **WHEN** an http check declares an absolute `url` and no `connection`
- **THEN** the check loads and runs as before, and its request carries no credential header

#### Scenario: Both forms together are refused
- **WHEN** an http check declares `connection: sonar` and a `url`
- **THEN** loading reports a located error naming both keys

#### Scenario: An undefined connection is refused at load
- **WHEN** an http check declares `connection: sonar` and no `factory.connections.sonar` exists
- **THEN** loading reports a located error naming the missing profile and listing the defined ones

### Requirement: The auth block of an http check is refused with its replacement
An `auth` block in an http check SHALL be a located load error. The error SHALL show the
connection profile to write, holding the host of the check's `url` and the credential name the
block held, and the `connection` and `path` lines that replace the block and the `url`.
**Implements**: FR4, NFR-O1, UX2 of require-operator-grant-for-law-secrets

#### Scenario: The error shows the profile and the manifest lines
- **WHEN** a manifest's http check declares `url: https://sonar.example.com/api/x` and `auth: {credential: GNOMISH_SONAR_TOKEN}`
- **THEN** loading reports a located error at the `auth` key that names `factory.connections`, `https://sonar.example.com`, `GNOMISH_SONAR_TOKEN`, and the lines `connection:` and `path: /api/x`

#### Scenario: The refusal prints no secret value
- **WHEN** the refused block's credential name resolves to a value in the secrets provider
- **THEN** the error holds the name and never the value

### Requirement: A connection's host needs no in-process entry for an http check
The host of the profile an http check references, and the hosts of that profile's `egress` list,
SHALL be admitted for the check as operator grants. No `factory.egress.in-process` entry SHALL be
needed for them. The address-class, redirect and resource rules SHALL still apply to every hop.
**Implements**: FR5 of require-operator-grant-for-law-secrets

#### Scenario: The profile grants its own host
- **WHEN** an http check references `factory.connections.sonar` and `factory.egress.in-process` is empty
- **THEN** the check's request to the profile's host proceeds

#### Scenario: A blocked address class stays blocked
- **WHEN** the profile's host resolves to the cloud-metadata address
- **THEN** the request is refused before the connection, naming the profile's key

### Requirement: A sent credential never enters a finding
Before the text of a response enters a finding, the http check SHALL remove from it every
occurrence of the credential value it sent and of the header value it formed from that
credential.
**Implements**: FR9, NFR-S2 of require-operator-grant-for-law-secrets
**Notes**: The removal matches the value as sent. A host that returns the value in another encoding is outside it; the binding of a credential to its endpoint is the control, and this is the second layer.

#### Scenario: A reflected credential is removed from the finding
- **WHEN** a failing response's body repeats the `Authorization` header value the check sent
- **THEN** the finding's excerpt holds a fixed marker in place of the value, and the rest of the body unchanged

#### Scenario: A response without the credential is quoted as it came
- **WHEN** a failing response's body does not hold the sent value
- **THEN** the finding's excerpt is the body's first characters up to the excerpt limit, unchanged
