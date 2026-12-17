# Tasks: require-operator-grant-for-law-secrets

Per-task verification follows `.claude/rules/verification-scope.md`: the named specs, the scoped
mutation run for the production classes a task changed, and the root `check` once, in group 7.
Each task writes its failing spec first. Each new scenario gets its marker
`// Scenario: <spec-id> / <title>` in the feature that exercises it.

## 1. The redirect hop

- [ ] 1.1 (FR8, NFR-S3; design D7) In `RedirectHopSpec` (`httpegress`), write the failing
      features: a hop to another host carries only `Accept`, `Accept-Language` and `User-Agent`
      from a request that also holds `Authorization`, `Cookie`, `X-Api-Key`, `X-GitHub-Api-Version`
      and `If-None-Match`; a hop to another port of the same host carries the same three; a hop
      to another scheme is judged the same way; a same-origin hop carries every header; a
      cross-origin `307` keeps `Content-Type` with its body and a cross-origin `303` drops it.
      Markers for the four scenarios of `verification/factory-egress-allowlist`,
      "A cross-host hop carries no credential". Then replace `CREDENTIAL_DENY_SET` and the
      host-only comparison in `RedirectHop.of` with the list of headers to keep and an origin
      comparison of scheme, host and port. Old-way sweep:
      `grep -rn "CREDENTIAL_DENY_SET" --include='*.java' --include='*.groovy' .` prints nothing.
      Verify: `./gradlew :httpegress:test --tests '*RedirectHopSpec' --tests '*GuardedHttpCheckExchangeSpec' --tests '*CredentialHopSpec'`
      and `./gradlew :httpegress:pitestVerifyAllKilled -PpitScope=com.github.oinsio.gnomish.httpegress.RedirectHop`.
- [ ] 1.2 (FR8) Run the specs of the consumers that cross an origin, since the GitHub core sends
      `X-GitHub-Api-Version` and `If-None-Match` and loses them on the job-log hop: the specs
      under `adapters/scm` that download a job log through a redirect, and the tracker specs that
      follow a moved repository. Find them with
      `grep -rln "302\|301\|307" adapters/scm/src/test adapters/github/src/test githubapi/src/test`.
      A spec that asserted a non-safe header on a cross-origin hop is corrected to the new rule;
      a spec that needs such a header to pass is a finding to report, not to patch.

## 2. The credential of a connection

- [ ] 2.1 (FR1, FR6; design D5) In `gnomish-plugin-api`, give `ConnectionProfiles` the keys
      `credential`, `header` and `scheme` (the constant moves from `GithubCredential.KEY`), and a
      small value type for a subsection's credential: the name, the header (default
      `Authorization`), the scheme (default `Bearer`, empty sends the value alone), and the
      forming of the header value from a secret. Failing features first in
      `ConnectionProfilesSpec`: the defaults; a profile with `header` or `scheme` and no
      `credential` is a located error. Markers for the two scenarios of
      `operator/vendor-connection-profile`, "A profile may name the header and the scheme of its
      credential". The type prints no secret in `toString`.
- [ ] 2.2 (FR6, NFR-S1, NFR-R1; design D5) Make the grading of a `connection:` reference know
      the medium of the subsection: `ConnectionProfiles.validateReference` takes the
      `EgressMedium` of inline values, as `ConnectionProfiles.endpoint` already does. Under the
      law medium an inline `credential` is a located error naming
      `factory.connections.<name>.credential`, with or without a reference. Callers to change:
      `TrackerSeamValidator` (law medium) and `BuiltInCheckSubsections` (operator medium). Failing
      features first in `ConnectionProfilesSpec` and `TrackerSeamValidatorSpec`, with the markers
      of the four scenarios of "A credential name is written by the operator only" and of the
      changed scenario "A non-overlapping inline key overlays the profile". Then route the
      consumers of the design's single-owner table through the owner:
      `GithubTrackerAdapterFactorySupport`, `GithubTrackerAdapterFactory.credentialEnvVars`,
      `ScmConnection`, `ScmBuiltIns`. Old-way sweep:
      `grep -rn "GithubCredential.KEY\|GithubCredential.nameOr" --include='*.java' .` lists only
      calls that delegate to the owner, or nothing.
      Verify: `./gradlew :gnomish-plugin-api:test --tests '*ConnectionProfilesSpec' :adapters:test --tests '*TrackerSeamValidatorSpec' :adapters:github:test --tests '*GithubTrackerAdapterFactorySpec' --tests '*GithubTrackerSubsectionValidatorSpec' :adapters:scm:test`
      and the scoped mutation run for the classes changed.
- [ ] 2.3 (design, risk row on plug-ins) Add to the tracker plug-in contract suite a case: for
      a law-medium subsection, `credentialEnvVars` returns the same names whatever the subsection
      holds beyond a `connection:` reference. Find the suite with
      `grep -rln "credentialEnvVars" --include='*.groovy' .`. The sample plug-in under
      `gnomish-plugin-api/sample` passes it.

## 3. The http check

- [ ] 3.1 (FR1, FR2, FR3, FR4, NFR-O1, UX2; design D2, D3, D4) Change the settings of the `http`
      check: add `connection` and `path`, remove `auth`. In `HttpCheckParamsValidatorSpec`, write
      the failing features with the markers of `verification/http-check-provider`: "An http
      check with a connection addresses the profile's endpoint" (three scenarios), "An http check
      takes a connection or a url" (three), "The auth block of an http check is refused with its
      replacement" (two). The validator needs the operator's profiles, so it becomes an instance
      built with `ConnectionProfiles`; `BuiltInCheckConfiguration.checkParamsValidatorRegistry`
      and `HttpSettings.refusal` both construct it today and both change. `HttpSettings.schema`
      states the same keys. The error for `auth` is composed from the manifest's own `url` and
      credential name. Delete `HttpCheckParams.Auth` and `validateAuth`; the callers are
      `HttpCheckRequest.build`, `HttpExecutor.credentials`, `HttpCheckParams.from` and
      `HttpCheckParamsValidator.validateAuth` (design, "A class this change deletes").
- [ ] 3.2 (FR1, FR5, NFR-S1; design D2) Compose the request from the profile: the URL is the
      profile's `api-url` joined with the substituted `path`, and the credential header comes
      from the value type of task 2.1. `HttpCheckProbe` takes the profiles, and its guarded form
      admits the referenced profile's host and `egress` list as operator grants through
      `ConnectionProfiles.endpoint` and `EgressAdmission`, beside `factory.egress.in-process`.
      `HttpExecutor.credentials` reads the profile's credential name. Failing features first in
      `HttpCheckProbeRequestSpec`, `HttpExecutorCredentialsSpec` and `HttpTargetAdmissionSpec`,
      with the markers of "http authorization resolves credentials by name at runtime" (three
      scenarios) and "A connection's host needs no in-process entry for an http check" (two). One
      feature is the first reproduction of metric M1: a manifest whose settings name
      `ANTHROPIC_API_KEY` in any key sends no such value. `HttpCheckFixture` gains a profile
      argument in place of the secrets map keyed by a manifest name.
- [ ] 3.3 (FR9, NFR-S2; design D8) Remove the sent credential from the finding. Failing features
      first in `HttpExecutorFindingsSpec`, with the markers of "A sent credential never enters a
      finding" (two scenarios): a body that repeats the header value shows the marker in its
      place; a body that repeats the bare value does too; a body without it is unchanged. The
      value is read from the composed request inside `HttpCheckProbe.probe` and held no longer.
- [ ] 3.4 Verify group 3:
      `./gradlew :adapters:test --tests 'com.github.oinsio.gnomish.adapter.check.http.*'` and
      `./gradlew :adapters:pitestVerifyAllKilled -PpitScope='com.github.oinsio.gnomish.adapter.check.http.*'`.
      Old-way sweep: `grep -rn "auth\b" adapters/src/main/java/com/github/oinsio/gnomish/adapter/check/http`
      shows only the refusal of the removed key.

## 4. The credentials of a program executor

- [ ] 4.1 (FR7, NFR-O1; design D6) Add the key `factory.sandbox.executor-credentials` to
      `SandboxProperties` as a list of variable names, and declare its level as sandbox-boundary
      where `factory.sandbox.env-passthrough` declares its own (find the place with
      `grep -rn "env-passthrough" --include='*.java' bootstrap/src/main sandbox/core/src/main`).
      Failing features first in the spec of that level table and of the startup violations, with
      the markers of `operator/operator-configuration`: "The executor credentials list on the
      command line", and the three scenarios of "The operator lists the credentials a law's
      executors may receive". `gnomish project show` prints the key with its level, as it does
      for every key.
- [ ] 4.2 (FR7, NFR-S1, NFR-R1, UX3; design D6) Refuse an unlisted name at law load. The loader
      receives the operator's list beside `ConnectionAdmission`, and
      `ExecutorDeclarations.checkCredentials` reports a located error at
      `executors.<name>.credentials[i]` naming the operator key. Failing features first in
      `ExecutorDeclarationsSpec`, with the markers of `pipeline/pipeline-config`, "A program
      executor's credential needs the operator's grant" (four scenarios). The scenario "A listed
      factory credential stays withheld" is exercised where `ProgramCredentialGrant` is specified
      today; find it with `grep -rln "WITHHELD" --include='*.groovy' .`.
      Verify: `./gradlew :adapters:test --tests '*ExecutorDeclarationsSpec'` and the specs of the
      composition that passes the list, by name.

## 5. The gate

- [ ] 5.1 (FR10; design D9) In `SecretsPortBoundarySpec` (`bootstrap`, package
      `architecture`), add the table of every production call of `SecretsProvider.find` and every
      hand-over of `SecretsProvider::find`, each row with its file and the origin of its name.
      The rows as the code stands after groups 2 to 4: `GithubTrackerAdapterFactorySupport` (an
      adapter constant or a profile key), `ScmConnection` (an adapter constant, a profile key or
      an operator subsection key), `BuiltInConnections` (the same), the `http` check's request
      composition (a profile key), and the three hand-overs in `CheckEquipment` and
      `ExecutorVerifyCommand` (the names `ChildEnvAllowlist` was built with: the operator's
      passthrough list, the run's declared credentials, the operator's executor list). The
      feature fails on a call outside the table and on a row whose file holds no call. Show it
      red once by adding a call in a scratch edit, then remove the edit.
      Verify: `./gradlew :bootstrap:test --tests '*SecretsPortBoundarySpec'`.

## 6. Documentation

- [ ] 6.1 (FR11, UX1, UX4) `docs/guides/operator-guide.md`: the profile of an authenticated
      `http` check with the manifest lines, the new key in the egress and sandbox section with
      what a grant means, and the note that a tracker `credential` is written in a profile.
      `docs/guides/operator-guide-sandbox.md`: the new sandbox-boundary key.
      `docs/guides/adapter-author-guide.md`: a credential name is read from the `credential` key
      of a profile or of an operator subsection, never from the law.
      `docs/sandbox-threat-registry.md`: a row for "the law names a secret of the factory", with
      the three grants as its control.
      `docs/glossary.md`: extend "Law medium" and "Operator medium" to say that a secret name
      follows the same rule as a host.
- [ ] 6.2 (FR11) Release notes under `docs/releases/`: the three breaking steps of the design's
      migration plan, each with the load error an operator will see.
- [ ] 6.3 (M3) `grep -rn "auth:" docs README.md` shows no `http` check example with an `auth`
      block, and `grep -rn "credential:" docs README.md` shows the key only in operator files.

## 7. Final gate

- [ ] 7.1 Gates on the artifacts: `openspec validate require-operator-grant-for-law-secrets --strict`,
      `scripts/check-merged-specs.sh require-operator-grant-for-law-secrets` and
      `./gradlew checkSpecContract` are green.
- [ ] 7.2 (M1, M2) The three reproductions are specs: the manifest that names a foreign secret
      (task 3.2), the custom header that crosses an origin (task 1.1) and the reflected value
      (task 3.3). The table of task 5.1 has one row for every hit of
      `grep -rnE "\.find\(|::find" --include='*.java' .` on a secrets-port receiver.
- [ ] 7.3 (M4) The root `./gradlew check`, once. Fix what fails and run it again only after a
      fix.
