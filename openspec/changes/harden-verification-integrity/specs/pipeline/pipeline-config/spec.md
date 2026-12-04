# pipeline/pipeline-config — delta for harden-verification-integrity

## ADDED Requirements

### Requirement: Protected paths, allows-protected and severity
The law MAY declare a top-level `protected:` list of globs; a stage MAY declare
`allows-protected: true`; a check MAY declare `severity: blocking | advisory` (default
`blocking`). The loader SHALL validate globs lexically, reading each through the factory's one
glob grammar (capability `verification/sealed-assets`), and SHALL reject `allows-protected` on a
stage with no `protected:` list in the law as a located error.
**Implements**: FR2, FR6 of harden-verification-integrity

#### Scenario: Severity token round-trips
- **WHEN** every severity constant is written to the wire and read back
- **THEN** each reads back as itself and an unknown token is a located error

#### Scenario: allows-protected without protected
- **WHEN** a stage declares `allows-protected: true` and the law has no `protected:`
- **THEN** loading reports a located error naming the stage

### Requirement: Agent executor isolation exemption is explicit
The law MAY list `executors.<name>.allow-repo-policy: <reason>` to exempt an agent executor
whose describe declares no isolation fields; a blank reason SHALL be a located error.
**Implements**: FR5 of harden-verification-integrity

#### Scenario: Exemption needs a reason
- **WHEN** `allow-repo-policy` is declared with an empty value
- **THEN** loading reports a located error naming the executor

### Requirement: Repo declarations cannot weaken isolation
Validation SHALL reject any repo-side declaration that weakens isolation: requesting host execution, naming a concrete adapter binding, or relaxing limits. Adapter binding and any weakening SHALL exist only in factory installation config. Violations SHALL surface as located `ConfigError`s.
**Implements**: FR14 of add-sandbox-core; FR10 of harden-verification-integrity
**Notes**: Replaces "Repo declarations can only tighten": with `requires-fresh` removed a manifest has nothing to tighten, only things it may not loosen.

#### Scenario: Host request from the repo is rejected
- **WHEN** a stage manifest asks for host execution or a named adapter
- **THEN** loading reports a located `ConfigError` and no pipeline runs

## MODIFIED Requirements

### Requirement: Stage sandbox declarations in Mechanism
The stage model SHALL accept optional sandbox declarations in the `Mechanism` section: needs (e.g. docker-inside, resource asks). Declarations SHALL be typed into the immutable `PipelineDefinition`; loading remains read-only and executes nothing. The removed keys `requiresFresh` and `verifyIn` SHALL be located load errors that name the key and its removal, and so SHALL their kebab-case spellings.
**Implements**: FR12, FR13 of add-sandbox-core; FR10 of harden-verification-integrity
**Notes**: Every attempt and every verification get a box of their own (`sandbox/execution-environment`), so neither key has anything left to select.
**Notes**: A manifest spells the keys `requiresFresh` and `verifyIn` (`SandboxDto`, `VerifyCheckDto`); this spec and the operator guide named them `requires-fresh` and `verify-in`, a spelling the loader always refused as an unknown field.

#### Scenario: Declarations load into the typed model
- **WHEN** a stage manifest declares sandbox needs
- **THEN** the `PipelineDefinition` exposes them, typed, and validation passes

#### Scenario: A removed key is a located error
- **WHEN** a stage manifest declares `requiresFresh`, or a check declares `verifyIn`, in that or the kebab-case spelling
- **THEN** loading reports a located error naming the key, the manifest and the fact that the key was removed, and no pipeline runs

## REMOVED Requirements

### Requirement: Repo declarations can only tighten
**Reason**: Its second scenario's subject is removed (design D11), and a scenario cannot be dropped through MODIFIED; the rule itself is restated as "Repo declarations cannot weaken isolation" of this capability. Fate of each scenario:
- "Host request from the repo is rejected" — moved, title kept, to "Repo declarations cannot weaken isolation".
- "Tightening is accepted" — dropped by design D11: the one tightening a manifest could declare was `requires-fresh`, which is removed, and the stage model holds no other (`Sandbox` carries needs only), so nothing is left to accept.
**Migration**: none.

### Requirement: Credentialed checks must run in a fresh box
**Reason**: `verify-in` is removed (design D11), so no check can declare the round's box. Fate of its scenario:
- "Same-box with a secret is refused" — dropped by design D11: the declaration it refused no longer exists, and that a credentialed executor runs in a box of its own is stated by "Credentialed verdict executors run in a fresh box" of `verification/verdict-executors` (scenario "Secret never enters the gnome's box").
**Migration**: delete `verify-in` from the check.
