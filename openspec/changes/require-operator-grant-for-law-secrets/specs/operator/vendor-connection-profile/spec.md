## MODIFIED Requirements

### Requirement: A connection profile reference is validated at load
Core SHALL grade the `connection:` reference itself, and only it: a blank or
non-string reference and a name no `factory.connections` profile defines SHALL
each be a located config error.
**Implements**: FR16 of add-plugin-architecture; FR6 of require-operator-grant-for-law-secrets
**Notes**: The overlay of inline keys the profile does not define is design D8 of add-plugin-architecture.

#### Scenario: Undefined profile name is a located error
- **WHEN** a port subsection declares `connection: <name>` and no
  `factory.connections.<name>` profile exists
- **THEN** loading fails with a located error naming the missing profile and
  listing the profiles that are defined

#### Scenario: An inline key the profile also defines is a located error
- **WHEN** a subsection declares a `connection:` reference and, inline, a key
  the referenced profile also carries
- **THEN** validation reports a located error at that key, identifying the
  subsection, the profile and the conflict

#### Scenario: A non-overlapping inline key overlays the profile
- **WHEN** a subsection declares a `connection:` reference plus an inline key
  the referenced profile does not define, other than `credential` in a
  law-medium subsection
- **THEN** loading succeeds and the provider is handed the profile's keys with
  the subsection's own overlaid, the reference key itself dropped

#### Scenario: A subsection with neither form is left to its provider
- **WHEN** a port subsection declares neither a `connection:` reference nor
  the provider's inline connection keys
- **THEN** core reports no error for it, and the provider's own validation
  reports the key it is missing

## ADDED Requirements

### Requirement: A credential name is written by the operator only
The `credential` key SHALL be read from the operator medium only: a connection profile, or a
`factory.check.<name>` subsection. A `credential` key in a law-medium subsection SHALL be a
located load error, with or without a `connection:` reference, naming the profile key that
carries the name instead. A law-medium subsection with no profile SHALL use the adapter's default
credential name.
**Implements**: FR6, NFR-S1, NFR-R1 of require-operator-grant-for-law-secrets
**Notes**: The law medium is the target repository's `.gnomish/` tree, as the factory-egress-allowlist capability defines it.

#### Scenario: A credential in the law's tracker subsection is refused
- **WHEN** `tracker.github` in `.gnomish/config.yaml` carries `credential: ANTHROPIC_API_KEY`
- **THEN** loading reports a located error at `tracker.github.credential` naming `factory.connections.<name>.credential`, and no secret is resolved

#### Scenario: A credential beside a profile reference is refused
- **WHEN** `tracker.github` declares `connection: ghe` and an inline `credential`, and the profile defines none
- **THEN** loading reports the same located error, and the profile's absence of a credential does not admit the law's

#### Scenario: A profile renames the credential
- **WHEN** `factory.connections.ghe` carries `credential: GNOMISH_GHE_TOKEN` and the tracker subsection declares `connection: ghe`
- **THEN** the adapter resolves the token under `GNOMISH_GHE_TOKEN`

#### Scenario: An operator subsection keeps the key
- **WHEN** `factory.check.github-actions` in the project file carries `credential: GNOMISH_CI_TOKEN`
- **THEN** startup accepts it and the built-in resolves its token under that name

### Requirement: A profile may name the header and the scheme of its credential
A connection profile MAY carry `header`, the request header its credential is sent in, and
`scheme`, the word put before the value. The header SHALL default to `Authorization` and the
scheme to `Bearer`; an empty `scheme` SHALL send the value alone. Both keys SHALL be read from a
profile only.
**Implements**: FR1 of require-operator-grant-for-law-secrets

#### Scenario: The defaults send a bearer token
- **WHEN** a profile names a credential and neither `header` nor `scheme`
- **THEN** a consumer of the profile sends `Authorization: Bearer <value>`

#### Scenario: A header without a credential is a located error
- **WHEN** a profile carries `header` or `scheme` and no `credential`
- **THEN** startup stops with a located error at that key
