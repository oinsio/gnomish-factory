# Tasks: rename-tracker-token

The old name is `GNOMISH_GITHUB_TOKEN`. The new name is `GNOMISH_GITHUB_TASK_TRACKER_TOKEN`.
Per-task verification follows `.claude/rules/verification-scope.md`: the named specs only, and the
root `check` once, in group 3.

## 1. The constant and the tests

- [ ] 1.1 Confirm the order of design D3: `add-vault-secrets-provider` is archived, so the
      three requirements this change modifies in `operator/secrets-provider` exist in
      `openspec/specs/`. Verify with
      `grep -c "One host key selects the secrets adapter" openspec/specs/operator/secrets-provider/spec.md`,
      which prints 1. If it prints 0, stop and report: the change cannot be applied yet.
- [ ] 1.2 (FR1, FR2, NFR-O1, NFR-S1; design D1) Write the failing features first in
      `GithubTrackerAdapterFactorySpec`: the default credential name is the new name; a
      secrets provider that holds a token only under the old name gives the missing-credential
      refusal, whose message names the new name, with the marker
      `// Scenario: tracker/github-tracker / The old default name is not read`; the declared
      credential names hold the new name. Then change the value of
      `GithubTrackerAdapterFactory.TOKEN_ENV_VAR` and the javadoc that spells the name in
      `GithubTrackerAdapterFactory`, `GithubTrackerAdapterFactorySupport`,
      `GithubTrackerConfigException`, `GithubTrackerSubsectionValidator` (`adapters/github`),
      `GithubCredential`, `GithubHttpClient` (`githubapi`), `TrackerAdapterFactory`,
      `SecretsProvider` (`gnomish-plugin-api`) and `ManualRunConfiguration` (`bootstrap`).
      Verify: `./gradlew :adapters:github:test --tests '*GithubTrackerAdapterFactorySpec' --tests '*GithubTrackerSubsectionValidatorSpec' --tests '*GithubTrackerSecretsBackendSwitchSpec'`
      is green, and `grep -rn GNOMISH_GITHUB_TOKEN --include='*.java' .` outside `build/` prints
      nothing.
- [ ] 1.3 (FR3; design D2) Replace the literal in the specs and the fixture that spell it. Where
      the module sees `adapters/github`, read `GithubTrackerAdapterFactory.TOKEN_ENV_VAR`
      instead. The files: in `adapters/github`, `GithubConditionLabelSpec`,
      `GithubTrackerAdapterFactorySpec`, `GithubTrackerReadProbeSpec`,
      `GithubTrackerSubsectionValidatorSpec`; in `adapters`, `EnvFileSecretLocatorSpec`,
      `EnvFileSecretsFolderSpec`, `EnvFileSecretsProviderSpec`; in `application`,
      `BoundTrackerSpec`, `SlotWiringFactorySpec`, `DescribeGrantPreflightSpec`,
      `FactoryHomeLegacyFoldersSpec`, `FactoryHomeSpec`, `ProjectLayoutSpec`; in `bootstrap`,
      `GithubTokenSourceSpec`, `BoardGithubReadOnlySpec`, `ContainerModeIsolationE2ESpec`,
      `TakeCommandCredentialScrubSpec`, `TakeTrackerRecordsSpec`, `SecretsIdentityRow`,
      `TrackerReadProbeGithubSpec`, `DoctorE2eSpec`, `RegisteredProjectLayoutE2eSpec`,
      `TakeExitCodeE2eSpec`; in `githubapi`, `GithubCredentialSpec`; in `sandbox/core`,
      `ChildEnvAllowlistSpec`, `ProgramCredentialGrantSpec`; in `sandbox/docker`,
      `ContainerTaskExecutionEnvironmentUnitSpec`, `DockerCliSpec`,
      `DockerClientEnvironmentSpec`; and the stand-in table
      `test-fixtures/src/main/resources/stand-in/tables/docker.params` together with the spec
      that reads what its `record` row writes. The one old literal that stays is the feature of
      task 1.2 that proves the old name is not read. Verify: each listed spec is run by name in
      its module and is green, `./gradlew :test-fixtures:test --tests '*StandInLibrarySpec' --tests '*StandInRowReachSpec'`
      is green, and `grep -rln GNOMISH_GITHUB_TOKEN --include='*.groovy' --include='*.params' .`
      outside `build/` prints `GithubTrackerAdapterFactorySpec.groovy` only.

## 2. Documentation

- [ ] 2.1 (FR3, UX2) Replace the name in `README.md`, `docs/guides/operator-guide.md`,
      `docs/guides/operator-guide-github-actions-check.md`, `docs/guides/adapter-author-guide.md`
      and `site/index.html`. Verify:
      `grep -rn GNOMISH_GITHUB_TOKEN README.md docs/guides site` prints nothing.
- [ ] 2.2 (FR4) Add a section to the release notes of the release that ships this change. That
      is the newest file under `docs/releases/` whose version has no git tag yet, or a new file
      for the next version when every file is tagged. The section names the old name, the new
      name and the operator's step: rename the secret file or the store entry, or name the old
      secret with the `credential` key of a connection profile, and remove the old secret.
      Verify: the file names both names, and
      `grep -c GNOMISH_GITHUB_TASK_TRACKER_TOKEN` on it prints at least 1.

## 3. Final gate

- [ ] 3.1 (FR3; metric M1) Run the sweep:
      `grep -rIl GNOMISH_GITHUB_TOKEN . --exclude-dir=build --exclude-dir=.git --exclude-dir=archive --exclude-dir=.gnomish --exclude-dir=releases --exclude-dir=rename-tracker-token`.
      The expected output is one file, `GithubTrackerAdapterFactorySpec.groovy` (task 1.3). Any
      other hit is renamed in this task. An unarchived delta of another change that still spells
      the old name is corrected here too, and the hit is reported.
- [ ] 3.2 (metric M2) Run `./gradlew checkSpecContract`, `scripts/check-merged-specs.sh rename-tracker-token`
      and `openspec validate rename-tracker-token --strict`. The first two are green. The third
      reports one warning and nothing else: the text before the first requirement of the
      `operator/secrets-provider` delta, which is the `Layered on` preamble that
      `.claude/rules/delta-specs.md` requires.
- [ ] 3.3 (metric M2) Run the root `./gradlew check` once and fix what fails.

## Operator follow-up

- After the pull request has merged and `GNOMISH_VERSION` of the self-hosting launcher names a
  release that contains this change, apply the edit of design D4 on `main`: replace
  `GNOMISH_GITHUB_TOKEN` by `GNOMISH_GITHUB_TASK_TRACKER_TOKEN` in `.gnomish/factory/gnomish`
  (four places) and `.gnomish/README.md` (one place), and rename the secret file in the factory
  home of the self-hosting installation. Commit subject:
  `chore(gnomish): rename the tracker token secret in the self-hosting launcher`. The command
  that shows the edit landed: `grep -rn GNOMISH_GITHUB_TOKEN .gnomish` prints nothing.
