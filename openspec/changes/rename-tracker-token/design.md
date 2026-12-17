# Design: rename-tracker-token

## Context

See `proposal.md`, "Why". The default credential name of the GitHub tracker connection is one
constant, `GithubTrackerAdapterFactory.TOKEN_ENV_VAR` in `adapters/github`. Three production
sites take it by reference: `GithubTrackerAdapterFactory` itself (the declared credential names),
`GithubTrackerAdapterFactorySupport` (the resolution through the `SecretsProvider` port) and
`GithubTrackerSubsectionValidator` (the configuration report). No other production source holds
the literal. The other occurrences are javadoc, about thirty specs that spell the literal, one
stand-in table, the guides and three specs under `openspec/specs/`.

## Goals / Non-Goals

**Goals:** rename the one constant, and leave no current file that spells the old name
(FR1 to FR3).

**Non-Goals:** no alias and no hint in code (NG1). No edit under `.gnomish/` on the task branch
(NG3).

## Decisions

**D1. The constant's value changes, and nothing reads the old name.** The value of
`GithubTrackerAdapterFactory.TOKEN_ENV_VAR` becomes `GNOMISH_GITHUB_TASK_TRACKER_TOKEN` (FR1).
No second constant is added and no code path looks the old name up (FR2). A factory with only
the old secret takes the existing refusal of `GithubTrackerAdapterFactorySupport`, whose message
is built from the resolved credential name and so names the new one (NFR-O1, UX1). The constant
keeps its Java name `TOKEN_ENV_VAR`: the two sibling constants in `adapters/scm` carry the same
name, and renaming one of three would be a change of its own.

*Rationale:* one value, one owner, already referenced and never copied in production code.

*Alternative zero, keep the old name:* it costs nothing per run, and it keeps telling every
operator that the token is "the GitHub token". The secrets store of
`add-vault-secrets-provider` would then hold the entry under that name for good.

*Alternative rejected, read the old name as a fallback with a warning:* the usual shape of a
rename in a product with users. The factory has none outside this project (NG1), and a fallback
is a second name to keep out of every child-environment allowlist (NFR-S1) with no date at
which it goes away.

*Alternative rejected, a hint in the refusal ("did you mean the old name?"):* the operator
decided that old keys get the ordinary error and the release notes carry the step.

**D2. Tests take the name from the constant where they can, and spell the new literal where they
cannot.** A spec in a module that sees `adapters/github` already reads
`GithubTrackerAdapterFactory.TOKEN_ENV_VAR` in several places. A spec in a module that does not
(`:sandbox`, `:application`, `adapters` core, `githubapi`) uses the name only as an example of a
secret or of a factory variable, and spells the new literal. No spec keeps the old literal,
except the one feature that proves the old name is not read (FR2).

*Rationale:* a test that keeps the old literal as "any name" still passes, and it is the mention
a later reader takes for the current name.

*Alternative rejected, a permanent gate that bans the old literal:* the name has no reader in
code after D1, so a later mention can break nothing. The sweep of the final task is enough.

**D3. The deltas are layered on `add-vault-secrets-provider`, and `add-sandbox-cloud-executor`
is layered on this change.** Three requirements of `operator/secrets-provider` spell the old
name in a scenario. `add-vault-secrets-provider` ADDS two of them and MODIFIES the third, and
`add-sandbox-cloud-executor` MODIFIES the third again. An OpenSpec delta replaces a requirement
whole, so the order is fixed (FR3): `add-vault-secrets-provider`, then this change, then
`add-sandbox-cloud-executor`. This change's delta copies the text of the first one and changes
only the example name and the `**Implements**:` line. The delta and the proposal of
`add-sandbox-cloud-executor` were updated when this change was proposed, so its text already
carries the new name and names both earlier changes.

This change is therefore applied only after `add-vault-secrets-provider` is archived. Until then
two of the requirements it modifies do not exist in `openspec/specs/`.

*Alternative rejected, leave the three scenarios alone because the name is only an example:*
true of the behavior, and it leaves the old name in a main spec, where it reads as current.

*Alternative rejected, apply this change before `add-vault-secrets-provider`:* that change's
artifacts are written and reviewed with the old name, and its implementation would add new
mentions that this change then could not sweep.

**D4. The files under `.gnomish/` are edited by the operator, after the pinned factory moves.**
(NG3.) `.gnomish/factory/gnomish` and `.gnomish/README.md` name the old secret. The launcher runs
the released factory that `GNOMISH_VERSION` pins, and that release reads the old name. So the
edit is correct only once the pin names a release that contains this change. The edit is a plain
replacement of `GNOMISH_GITHUB_TOKEN` by `GNOMISH_GITHUB_TASK_TRACKER_TOKEN`:

- `.gnomish/factory/gnomish`, four places: the comment that says where the factory reads its own
  secrets, the `install -m 600` example below it, the comment above the `GH_TOKEN` export, and the
  third argument of `export_from_secret GH_TOKEN GH_TOKEN GNOMISH_GITHUB_TOKEN`.
- `.gnomish/README.md`, one place: the `install -m 600` example.

The operator also renames the secret file in the factory home of the self-hosting installation.
What the branch verifies in the edit's place: the sweep of task 3.1 lists `.gnomish/` as the one
tree where the old name is still expected.

*Alternative rejected, a task on the branch:* the `implement` stage's verify check refuses any
path under `.gnomish/`, and the launcher would name a secret the pinned factory does not read.

**Sync surfaces: none. This change adds no parallel implementation and touches no declared
pair.** The registry `docs/sync-pair-registry.md` has no row for a credential name, and no
`Kept in sync with` marker names one. The stand-in table `docker.params` and the spec that reads
what it records change in one task (task 1.3), as a fixture and its spec, not as two
implementations of a rule.

**Single-owner mechanisms: none.** The change introduces no mechanism. The default name already
has one owner, the constant of D1, and its three production consumers take it by reference.

**Deferrals of archived proposals: none met.** No archived proposal defers a gap about the
tracker credential's name.

## Risks / Trade-offs

- An operator upgrades and forgets the rename. → The first command stops before any tracker call
  and names the secret it needs (NFR-R1, UX1). The release notes carry the step (FR4).
- An operator leaves the old variable set in the factory's environment. → It is no longer a
  declared credential, so nothing scrubs it by name. A child's environment is composed from an
  allowlist, so the variable reaches a child only if the operator also lists it in
  `factory.sandbox.env-passthrough`. The release notes tell the operator to remove the old
  secret.
- A spec is missed by the sweep and keeps the old literal. → Task 3.1 runs the grep of metric M1
  and fails on any hit outside the listed trees.

## Migration Plan

One release. The operator renames the secret file `GNOMISH_GITHUB_TOKEN` in the secrets folder,
or the entry in the secrets store, to `GNOMISH_GITHUB_TASK_TRACKER_TOKEN`, or names the old secret
with the `credential` key of a connection profile. Rolling back the factory means renaming it
back.
