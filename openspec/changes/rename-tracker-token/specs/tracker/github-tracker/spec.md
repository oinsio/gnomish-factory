# tracker/github-tracker

## MODIFIED Requirements

### Requirement: tracker.github config subsection owned by the adapter
The adapter SHALL declare and validate its `tracker.github` subsection:
`api-url` (mandatory, no code default), `repo` (`owner/name`),
`labels.{ready,working,needs-human,delivered}` as `{name, color}` objects with
hex color validation, and an optional `designators` map of designator kind →
regular expression. Instead of the inline `api-url`, the subsection MAY
reference an operator-config connection profile as `connection: <name>`.
Validation SHALL aggregate errors and fail fast at load.
**Implements**: FR17, NFR-S1 of add-tracker-port; FR18, NFR-S1 of add-sandbox-core; FR16 of add-plugin-architecture; FR17 of add-plugin-architecture; UX3 of add-plugin-architecture; FR3 of add-base-ref-resolution; FR1, FR2 of rename-tracker-token
**Notes**: Designator kinds are open; `base` and `type` are the ones the factory consumes. The connection profile is the vendor-connection-profile capability; the error aggregation is consistent with pipeline-config error reporting.

#### Scenario: Missing api-url is a load error
- **WHEN** `tracker.github` lacks `api-url` and declares no `connection:`
  profile reference
- **THEN** loading fails with a located error; no built-in default is applied

#### Scenario: Subsection resolves its connection from a named profile
- **WHEN** `tracker.github` declares `connection: <name>` and the operator
  config defines that profile
- **THEN** the adapter resolves the endpoint and the token's credential name
  from the profile; inline keys the profile does not define overlay it

#### Scenario: Overlapping inline key alongside a profile reference is a load error
- **WHEN** `tracker.github` declares `connection: <name>` and, inline, a key
  the referenced profile also defines
- **THEN** loading fails with a located error per overlapping key, naming both
  the reference and the ambiguous inline key

#### Scenario: Designator rule without exactly one capture group is a load error
- **WHEN** `designators.base` is `"base:.+"` (no group) or `"(base):(.+)"`
  (two groups)
- **THEN** loading fails with a located error naming
  `tracker.github.designators.base`, aggregated with any other config errors

#### Scenario: Token stays out of the gnome
- **WHEN** a stage executes via the agent CLI while a tracker task is being worked
- **THEN** the task environment's allowlisted env contains no tracker credential

#### Scenario: Backend switch requires no adapter change
- **WHEN** the operator switches the configured `SecretsProvider` adapter
- **THEN** the tracker adapter resolves the same secret name with no code change

#### Scenario: A designator rule that does not compile or has a blank kind is a load error
- **WHEN** a `designators` value is not a valid regular expression, or a
  `designators` key is blank
- **THEN** loading fails with a located error for each, aggregated with any
  other config errors

#### Scenario: The token comes only from the secrets provider
- **WHEN** the subsection carries a token-shaped key, or the process
  environment holds a token under another name
- **THEN** the yaml key is a load error and the adapter reads neither: it
  resolves the token through the `SecretsProvider` port by its credential
  name, which the env/file adapter backs with `GNOMISH_GITHUB_TASK_TRACKER_TOKEN`

#### Scenario: The declared credential name keeps the token out of every allowlist
- **WHEN** the adapter declares its credential name through the SPI's
  connection-aware credential declaration, with or without a `connection:`
  profile that renames the credential
- **THEN** the declared name is the one actually resolved — the
  profile-supplied name when a profile is referenced — and that variable is
  never admitted into a child-environment allowlist

#### Scenario: The token never reaches a prompt
- **WHEN** a stage's prompt is assembled while a tracker task is being worked
- **THEN** the prompt contains no tracker credential

#### Scenario: The old default name is not read
- **WHEN** the secrets provider holds a token only under the name `GNOMISH_GITHUB_TOKEN`, and no
  connection profile names another credential
- **THEN** the adapter refuses with the missing-credential error, which names
  `GNOMISH_GITHUB_TASK_TRACKER_TOKEN`, before any tracker call
