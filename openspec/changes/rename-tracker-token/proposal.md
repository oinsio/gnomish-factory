# Proposal: rename-tracker-token

## Why

The GitHub tracker adapter reads its token from a secret named `GNOMISH_GITHUB_TOKEN`. The name
says "the factory's GitHub token", and that is not what the secret is. The factory holds three
GitHub credentials, and the other two say what they are for: `GNOMISH_GITHUB_ACTIONS_TOKEN` reads
workflow runs and `GNOMISH_SCM_STATUS_TOKEN` reads commit statuses. The third one is used only to
work with GitHub issues as a task tracker. The factory has no token of its own for the
repository: `git` pushes branches with the operator's own credentials.

An operator who reads the name grants the token more than it needs, or expects it to serve
`git`. The misreading gets more expensive with the next changes: a secrets store holds every
secret under its name (`add-vault-secrets-provider`), and a second agent brings its own
credentials. The factory has no users outside this project yet, so the name can change now
without a transition.

## What Changes

- **MODIFIED** **BREAKING**: the default credential name of the GitHub tracker connection
  becomes `GNOMISH_GITHUB_TASK_TRACKER_TOKEN`. The old name `GNOMISH_GITHUB_TOKEN` has no meaning
  after this change. The factory does not read it, does not alias it and prints no hint about it.
- **MODIFIED**: specs, guides, examples and test fixtures spell the new name wherever they used
  the old one.
- **ADDED**: the release notes name the rename and the one step an operator takes.

Nothing else moves. The `credential` key of a connection profile still replaces the default name.
The names `GNOMISH_GITHUB_ACTIONS_TOKEN` and `GNOMISH_SCM_STATUS_TOKEN` stay as they are.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `tracker/github-tracker`: the scenario that names the default credential names the new one, and
  a new scenario states that the old name is not read.
- `operator/secrets-provider`: three requirements use the tracker token as their example of a
  secret name. Their scenarios spell the new name. No behavior of the port changes.
- `verification/verdict-executors`: one scenario of the shell executor uses the tracker token as
  its example of a factory variable. It spells the new name. No behavior changes.

## Goals

- **G1**: The name of the tracker token says what the token is for.
- **G2**: After the change the old name appears in no file an operator or an implementer reads
  as current: no production source, no test, no guide, no main spec.

## Non-Goals

- **NG1**: No transition period. No alias, no fallback read of the old name, no warning in code
  when the old name is set. The factory has no users outside this project, and the release notes
  carry the step.
- **NG2**: The other credential names do not change. `GNOMISH_GITHUB_ACTIONS_TOKEN` and
  `GNOMISH_SCM_STATUS_TOKEN` already state their purpose. The agent's credential names are read
  by the agent CLI itself and are not the factory's to choose.
- **NG3**: The self-hosting files under `.gnomish/` are not edited on the task branch. They are
  the operator's (`.claude/rules/rule-edits.md`), and the launcher there runs a pinned released
  factory that still reads the old name. The edit is listed as an operator follow-up.
- **NG4**: No new check of who may name a secret in a stage manifest. The question whether an
  `http` check can send a secret to a foreign address is a separate verification.

## Users & Scenarios

- **U1 (operator, new installation)**: follows the operator guide, creates the secret file
  `GNOMISH_GITHUB_TASK_TRACKER_TOKEN`, and `gnomish doctor` reports the secret as found.
- **U2 (operator, upgrading)**: upgrades the factory with only the old secret in place. The
  first command stops before any tracker call and names the secret it needs,
  `GNOMISH_GITHUB_TASK_TRACKER_TOKEN`. The operator renames the secret file, or the entry in the
  secrets store, and runs the command again.
- **U3 (operator with a connection profile)**: named the credential explicitly with the
  `credential` key of a profile. Nothing changes for this operator.

## Requirements

### Functional

- **FR1**: The GitHub tracker adapter SHALL resolve its token through the `SecretsProvider` port
  under the name `GNOMISH_GITHUB_TASK_TRACKER_TOKEN`, unless a connection profile names another
  credential.
- **FR2**: The factory SHALL NOT read the name `GNOMISH_GITHUB_TOKEN`. A factory that finds a
  token only under the old name SHALL refuse with the existing missing-credential error, which
  names the new name.
- **FR3**: No production source, test source, guide, example or main spec SHALL spell the old
  name after this change. The release notes and the operator follow-up of this change are the
  two places that still name it, because they describe the rename.
- **FR4**: The release notes SHALL state the old name, the new name and the operator's step:
  rename the secret file or the store entry, or name the old secret with the `credential` key of
  a connection profile.

### Non-Functional: Performance

Not applicable. The change renames a constant.

### Non-Functional: Reliability

- **NFR-R1**: A missing tracker token SHALL be found before the first tracker call, as it is
  today. The rename adds no new failure point: the refusal is the existing one.

### Non-Functional: Observability

- **NFR-O1**: Every operator-facing line that names the tracker secret SHALL name the new one:
  the missing-credential error, the `declared secret` row of `gnomish doctor`, and the
  configuration report.

### Non-Functional: Security

- **NFR-S1**: The new name SHALL be the declared credential name of the tracker connection, so
  it is kept out of every child-environment allowlist exactly as the old one was.
- **NFR-S2**: The token's value SHALL appear in no log line, error or report, as today.

### Non-Functional: Cost

Not applicable. No model call is involved.

## Operator Experience Criteria

- **UX1**: An operator who upgrades with only the old secret reads one refusal that names
  `GNOMISH_GITHUB_TASK_TRACKER_TOKEN` and the places searched. No line mentions the old name.
- **UX2**: The operator guide, the README and the project site show the new name in every
  command an operator copies.

## Success Metrics

- **M1**: `grep -rIl GNOMISH_GITHUB_TOKEN` over the repository, outside `build/`, `.git/`,
  `openspec/changes/archive/`, `.gnomish/`, `docs/releases/` and this change's own folder, prints
  nothing.
- **M2**: The root `./gradlew check` is green, with the scenario
  `tracker/github-tracker / The old default name is not read` linked to its test.

## Open Questions

None.

## Impact

- **Code**: one constant in `adapters/github` (`GithubTrackerAdapterFactory.TOKEN_ENV_VAR`) and
  the javadoc that spells the name in `adapters/github`, `githubapi`, `gnomish-plugin-api` and
  `bootstrap`.
- **Tests**: about thirty specs and one stand-in table spell the name as a literal.
- **Docs**: `README.md`, three guides under `docs/guides/`, `site/index.html`, the release notes.
- **Order among open changes**: three requirements this change modifies are written or modified
  by `add-vault-secrets-provider`, and one of them is modified again by
  `add-sandbox-cloud-executor`. The sync order is `add-vault-secrets-provider`, then this change,
  then `add-sandbox-cloud-executor`. This change is applied after `add-vault-secrets-provider`
  is archived. The delta of `add-sandbox-cloud-executor` is layered on this one.
- **Operators**: one secret is renamed. See U2.
