# Tasks: add-vault-secrets-provider

Traceability: FR/NFR/UX/M IDs from `proposal.md`; decisions D1 to D15 from `design.md`.
TDD per `.claude/rules/testing.md`: every task's spec is written red first, and every scenario of
the two deltas gets its marker `// Scenario: <spec-id> / <title>` with the test that exercises it.
Per-task verification follows `.claude/rules/verification-scope.md`: the named specs, and
`pitestVerifyAllKilled -PpitScope=<the task's classes>`; the root `check` runs once, in group 9.

## 1. Configuration and vocabulary

- [ ] 1.1 Add the nested record for `factory.secrets` to `FactoryProperties`
      (`application/src/main/java/com/github/oinsio/gnomish/FactoryProperties.java`):
      `provider` (`env-file` or `vault`, default `env-file`) and the `vault` block with `address`,
      `role-id`, `auth-mount` (default `approle`), `mount` (default `secret`), `path` (default
      `gnomish`), `ca-file`, `egress`, `request-timeout` (default 10 s), `retry-attempts` (default 6, from 1 to 10), `retry-first-wait` (default 2 s, positive), `cache-ttl`
      (default 5 min), `login-secret.source` and `login-secret.name`. Every component is `@ConfigLevel(HOST)`, with
      defaults in `FactoryPropertyDefaults` (FR1, D1). Verify: a binding spec for the defaults and
      a full block; `gnomish project show` prints the block.
- [ ] 1.2 Validate the block at load, each as a located violation in the one configuration
      report: an unknown `provider`; with `vault`, a missing `address`, `role-id`,
      `login-secret.source` or `login-secret.name`; a `source` outside the three; an address
      that is not `https` and not statically loopback; a `ca-file` that is not a readable file;
      a `login-secret.name` that `PathSegment.require` refuses (FR1, FR5, FR6, D1, D5). Verify:
      a data-driven spec, one row per violation, and the scenarios "An incomplete store block
      stops startup", "A secrets key in a project file", "An unknown adapter name", "No source is
      guessed", "A plain-http address off the loopback is refused".
- [ ] 1.3 Add the glossary entries **Secrets store** and **Login secret** (with *Never:* "master
      token", "bootstrap token") to `docs/glossary.md` (FR10). Verify: `grep -n "Secrets store\|Login secret" docs/glossary.md`.

## 2. The egress owner learns trusted authorities

- [ ] 2.1 Give `JdkHttpCheckExchange` a constructor that takes trust anchors beside the
      `ExchangeBounds`; the existing constructors keep the JDK's trust store (FR6, D5). Old-way
      sweep: `grep -rn "HttpClient" --include='*.java' */src/main` shows a client constructed
      in that one file only. Verify: a spec over a loopback TLS server signed by a test
      authority, which is trusted when the authority is given and refused when it is not;
      `HttpClientConstructionBoundarySpec` green; scenario "A private certificate authority is
      trusted for the store" (through the adapter, in 4.3).

## 2a. One owner of the wait, and the GitHub and git retry keys

- [ ] 2a.1 Add the record `RetryBackoff` (attempts, first wait) to `:domain`, with
      the method that returns the wait before a given attempt: doubled per attempt and
      randomised by a fifth from an injected random source. It validates attempts from 1 to 10
      and positive durations (FR13, D15). Verify: a data-driven spec for the waits 2, 4, 8, 16
      and 32 s and for 500 ms, 1 s and 2 s, the bounds of the randomisation, and the refusals.
- [ ] 2a.2 Make `GithubRetryConfig.build` take a `RetryBackoff`. Delete `INITIAL_INTERVAL`,
      `MULTIPLIER` and the `IntervalFunction.ofExponentialBackoff` call, and keep `MAX_INTERVAL`
      only as the shortest limit of a rate-limit pause that is waited out: the limit is the
      longer of it and the longest wait of the connection's schedule. Delete the constructor
      `GithubHttpClient(AdmittedEndpoint, String)`, so that every client is built with a backoff
      (FR13, D15). Consumer list, each shown to pass the connection's backoff:
      `GithubTrackerAdapterFactorySupport`, `ScmStatusReader`, `ScmBuiltIns`. Old-way sweep:
      `grep -rn "IntervalFunction\.of" --include='*.java' */src/main */*/src/main` is empty.
      Verify: the existing GitHub retry specs green with the default backoff, and scenario "A
      rate-limit pause is still honoured".
- [ ] 2a.3 Add the reader of `retry-attempts` and `retry-first-wait` beside `GithubCredential` in
      `:githubapi`: it returns the connection's `RetryBackoff` with the defaults of four attempts
      and 500 ms, and grades the keys' shape as located errors. Admit the two keys in the three
      subsection validators and in a connection profile (FR13, D15). Verify: scenarios "A
      profile's retry applies to every port that uses it", "A connection without the keys keeps
      the defaults", "A malformed retry key is a located error".
- [ ] 2a.4 Add the scan to an architecture spec in `:bootstrap`: no production source spells
      `IntervalFunction.of`, and the scan asserts it reached `GithubRetryConfig.java` (D15).
      Verify: the spec is red with the old constant restored and green without it.
- [ ] 2a.5 Make `GitInfrastructureRetry` a record of `(TimeEquipment time, RetryBackoff backoff)`.
      Today it is `(TimeEquipment time, int attempts, Duration initialBackoff)`. Delete
      `DEFAULT_ATTEMPTS`, `DEFAULT_INITIAL_BACKOFF` and the line `backoff.multipliedBy(2)`. Add
      `gitRetryAttempts` (default 3, from 1 to 10) and `gitRetryFirstWait` (default 500 ms) to
      `FactoryProperties`, both `@ConfigLevel(ANY)`, and build the retry from them in the two
      places that construct it, `ManualRunConfiguration` and `ContainerRunSupport` (FR14, D15).
      Old-way sweep: `grep -rn "DEFAULT_INITIAL_BACKOFF\|multipliedBy(2)" --include='*.java'
      adapters/git/src/main bootstrap/src/main` is empty. Verify: the existing specs of
      `GitInfrastructureRetry` green on virtual time with the default backoff; scenarios "The
      defaults keep today's git retry", "A project file stretches the git retry", "A git retry
      key out of range stops startup", "A git command that answered is asked once under any
      setting".
- [ ] 2a.6 Document the keys in the operator guide: the two connection keys in the connection
      chapter and in the guide of the `github-actions` check, and the two git keys beside
      `factory.git-network-timeout` (FR13, FR14). Verify: `grep -rn "retry-first-wait"
      docs/guides` finds the three places.

## 3. The login secret

- [ ] 3.1 Add the committed stand-in presets for the two commands to the stand-in library
      (`test-fixtures/src/main/resources/stand-in/`): a table for `security` and `secret-tool`
      with the presets *prints the secret*, *entry not found* (the tools' real exit codes and
      stderr, recorded in 3.5), *never returns*; covered by `StandInLibrarySpec` and
      `StandInRowReachSpec` (D4). Verify: those two specs green; `StandInOwnerSpec` green.
- [ ] 3.2 Implement `LoginSecret` (a class, no `toString`, `equals` or accessor that a log
      call could print) and the sealed `LoginSecretSource` with `read()` and `assess()` in
      `adapter.secrets.vault`, and its `keychain` and `secret-service` forms over
      `CaptureRunner`: the fixed argv of D4, standard input empty, the 10 s bound, the
      environment composed from the explicit list, the executable a constructor value (FR5,
      NFR-S3, NFR-R3, NFR-P2, D4). Verify: specs on the presets of 3.1 that show the secret read and
      stripped, the argv carrying the name and no secret, a missing entry refused with the
      create command (for `secret-service` the refusal also names a locked keyring), a command that never returns ended at the bound on virtual time;
      scenarios "Keychain source", "Secret Service source", "A missing entry names the command
      that creates it", "The login secret never travels in a command line", "A source command
      that does not return is ended", "A locked keyring is named with the missing entry".
- [ ] 3.3 Implement the `systemd-credential` form: the file `<name>` under
      `$CREDENTIALS_DIRECTORY`, stripped. No variable is the refusal naming
      `LoadCredentialEncrypted=`. A variable with no such file is its own refusal naming the
      directory (FR5, D4). Verify: a spec over a temporary directory with the
      environment lookup injected; scenarios "Systemd credential source", "A systemd credential
      outside a service", "A credentials directory without the credential".
- [ ] 3.4 Add the rows for the new environment readers to `SecretsPortBoundarySpec`'s list
      (`CREDENTIALS_DIRECTORY` and `DBUS_SESSION_BUS_ADDRESS`, each with its non-credential
      reason) (D10). Sweep:
      `grep -rn "System.getenv" --include='*.java' */src/main */*/src/main`, where every hit is the
      env/file adapter, a listed row, or removed. Verify: `SecretsPortBoundarySpec` green.
- [ ] 3.5 Check the presets of 3.1 against the section "Measured platform facts" of
      `design.md`: the exit codes 0, 44 and 1, the newline that only `security` adds, the empty
      standard error of a missing Secret Service item, and the no-bus line (M6). Verify: one
      data-driven spec row per measured case reads the expected text from the stand-in library.

## 4. The store adapter

- [ ] 4.1 Record the store's answers from the pinned OpenBao image and commit them as WireMock
      response files: a login (200, 400 for a bad secret), a read (200, 404, 404 for a deleted
      version, 403), sealed (503), and a 307 redirect (D9, Q1). Verify: the files are committed
      with a header naming the image tag and the request that produced each.
- [ ] 4.2 Implement the store client over the guarded exchange: the endpoint admitted by
      `EgressAdmission.admit` under the declaration key `factory.secrets.vault.address` with
      the block's `egress` as its admitted set; the constructor takes the `AdmittedEndpoint`,
      never a `URI`; login (`POST /v1/auth/<auth-mount>/login`) and read
      (`GET /v1/<mount>/data/<path…>`) parsed with Jackson, the token and its expiry one
      immutable value; every failure of D7's list thrown as `SecretsStoreRefusedException`
      (`:application`), whose message names the address, the cause and the fix and never a
      value (FR4, FR6, FR8, NFR-S1, NFR-S4, NFR-O2, D3, D5, D7). Verify: WireMock specs through
      `LoopbackWireMock` over the files of 4.1, one row per failure cause; scenarios "A refused
      login names the role", "A read the policy refuses names the path", "A sealed store is
      unusable", "A redirect to an ungranted host is not followed", "An oversized response is
      not read", "A store on a private network needs its grant", "A loopback address may be
      plain http".
- [ ] 4.3 Implement `VaultSecretsProvider` (`SecretsProvider`, `SecretLocator`): the name
      through `PathSegment.require`, the project path then the host path, the field `value`,
      absent for 404, a missing, blank or non-string field; the token reused until its expiry
      on the given `InstantSource`, a new login on expiry, one new login and one repeat on a
      403 (FR2, FR4, NFR-P1, D2, D3). Verify: specs on virtual time; scenarios "A host secret is
      read from the store", "A project entry wins over the host entry", "An entry the store does
      not hold is absent", "A blank or missing value field is absent", "A deleted entry version
      is absent", "A name with a path separator is refused", "The first read logs in", "A held
      token is reused", "An expired token causes a new login", "A token the store refuses is
      replaced once", "A private certificate authority is trusted for the store".
- [ ] 4.4 Add the per-name cache of D6: an answer reused within `cache-ttl`; past it a new
      read; a value kept through an unusable store with `SECRETS_STORE_STALE` through a
      `RepeatSuppressor`; an absent answer never kept; no lock (FR7, NFR-R1, NFR-R2, D6).
      Verify: virtual-time specs for the four scenarios "A second read within the period makes
      no request", "A rotated secret is picked up after the period", "A read value survives a
      store outage", "A first read during an outage is an unusable store"; and a real-thread
      spec modelled on `DaemonConditionProbeConcurrencySpec` for "A waiter for a cached value
      does not wait for another request" (a request blocked on a latch, the waiter returns
      promptly).
- [ ] 4.4a Add the retry of D14 to the store client: one Resilience4j `Retry` owned by the
      client, built from a `RetryBackoff` of `retry-attempts` and `retry-first-wait`,
      the repeated and the not repeated causes exactly as D14 lists them, an interrupt spending
      no attempt, and a single-attempt form for doctor and for the condition's probe. Add the
      Resilience4j dependency to `:adapters` if it is not there. Waits are virtual in the specs,
      by the means the GitHub client's specs use (FR12, D14). Verify: a data-driven spec with
      one row per cause, saying whether it was repeated and how many requests the stand-in
      received; scenarios "A store that answers on a later attempt is used", "The waits double from the configured first wait", "A store silent on
      every attempt is unusable", "A refused login is not tried again", "A probe makes one
      attempt", "An interrupted wait stops at once".
- [ ] 4.5 Extract the port contract suite `SecretsProviderContractSpec` (present, absent,
      blank is absent, project before host, a name that is not one segment refused, no value in
      `toString`) and make `EnvFileSecretsProviderSpec` and the store adapter's spec extend it
      (FR11, D9, M1). Verify: both subclasses run every feature of the suite.
- [ ] 4.6 Add the operator events to `OperatorEvent` with the next free codes:
      `SECRETS_STORE_STALE`, and the open and close of the secrets-store condition. Add their
      catalogue entries and the logging-contract rows the catalogue's gate asks for (NFR-O1).
      Verify: the catalogue specs of `:operatorevent` green; each event is raised from exactly
      one place (`grep -rn "SECRETS_STORE" --include='*.java' */src/main`).

## 5. Selection in the composition root

- [ ] 5.1 Replace `ManualRunConfiguration.secretsProvider(FactoryHome,
      ObjectProvider<RegisteredClone>)`, which returns `EnvFileSecretsProvider`, by one selection
      that builds the adapter `factory.secrets.provider` names and exposes it as
      `SecretsProvider` and `SecretLocator`; the store adapter receives the resolved project's
      name, the `InstantSource` of the `TimeEquipment` bean and the launch owner (FR1, FR3, G3,
      D1). Consumer list (each takes the port, none names an implementation): `TrackerWiring`,
      `GithubTrackerAdapterFactorySupport`, `ScmConnection`, `HttpCheckRequest`,
      `BuiltInConnections`, `BuiltInEntries`, `CheckEquipment`, `ExecutorVerifyCommand`,
      `SecretsDoctorCheck`. Old-way sweep: `grep -rn "EnvFileSecretsProvider\|VaultSecretsProvider"
      --include='*.java' */src/main */*/src/main` finds hits only in `adapter/secrets/**` and the
      root. Verify: `SecretsPortBoundarySpec` extended to the store adapter and green; a wiring
      spec in `:bootstrap` for each value of the key; scenarios "The store is selected by one
      key", "A secret only on disk is absent when the store is selected", "The env/file adapter
      is the only adapter".
- [ ] 5.2 State in the javadoc of `SecretsProvider.find` (`gnomish-plugin-api`) that an
      unusable backend is an unchecked error, never an empty result; no signature changes (D7).
      Verify: the plugin-contract compatibility gate of `gnomish-plugin-api` stays green.

## 6. The seventh operator precondition

- [ ] 6.1 Add `DaemonConditionKind.SECRETS_STORE` and the arm for
      `SecretsStoreRefusedException` in `OperatorPreconditionRefusals.kindOf` (FR8, D7).
      Consumer list, each visited and shown to handle the new kind through the classifier:
      `ServePreconditions`, `PreconditionConditionLog`, `RemoteOutageGates`, `ConditionTokens`
      (wire token, with its round-trip spec over `values()`), `ClaimedRunFailureDispatch`,
      `RunExitCodeMapper`, `RunExceptionReporting`, `FirstBoxStep`, `DaemonConditions`. Verify:
      `OperatorPreconditionOwnerSpec` green (the new type named nowhere else);
      `OperatorPreconditionRefusalSamples` gains the sample; the wire round-trip spec green.
- [ ] 6.2 Add the startup check, which is a login when `vault` is selected, to the assessment that
      runs before the first tracker call, for `serve`, `take` and `run`, and make it the probe
      of the `SECRETS_STORE` condition (FR8, G5, NFR-P2, UX3). Verify: scenarios "An unreachable
      store stops serve before the first claim" (the tracker stand-in records zero requests
      and the exit comes within 15 s, which is M4), "A store lost after a claim releases
      the claim plainly", "Serve holds the feed while the store is unusable", "The daemon keeps probing until the
      store returns", "Running work with secrets already read continues" (modelled on
      `RuntimeDiskConditionSpec` and `RuntimeDiskFlowSpec`).

## 7. Doctor

- [ ] 7.1 Add `SecretLocation.Unprobed(place)` and `SecretLocator.probe(name)` (default:
      `locate`); the store adapter's `locate` returns `Unprobed` with its two paths and opens
      no connection, its `probe` reads; `SecretsDoctorCheck` calls `probe` under `--online` and
      renders `Unprobed` as an `ok` line that says the store was not probed (FR9, D8). Verify:
      scenarios "Offline, the login secret is checked and the store is not probed" (the store
      stand-in records zero requests), "Online, the login and every declared secret are
      probed".
- [ ] 7.2 Add the `secrets-store` doctor check with a stable id: the adapter line, the login
      secret through `LoginSecretSource.assess()`, and under `--online` the login (FR9, UX2,
      UX4). Verify: scenarios "The adapter is named", "A missing login secret fails with its
      fix", "Online, an unusable store fails once", "No store credential in doctor output";
      `DoctorJsonE2eSpec` lists the new id.

## 8. End to end, documentation, registry

- [ ] 8.1 Add an OpenBao container fixture beside `GiteaContainerFixture`
      (`bootstrap/src/test/groovy/com/github/oinsio/gnomish/e2e/`): the pinned image in dev
      mode, the engine, a policy and an AppRole created through its HTTP API, the role's secret
      handed to the factory through a stand-in login-secret source (Q1). Verify: the fixture
      starts and the role can log in.
- [ ] 8.2 `VaultStoreContractE2ESpec`: the contract suite of 4.5 against the container (D9);
      and one flow spec: `take` delivers a task with empty secrets folders and no credential in
      the environment, then the log at debug level, the box's environment and the factory home
      are searched for every secret value, the login secret and the store token (G1, M2, M3).
      Verify: scenarios "The same adapter serves Vault and OpenBao", "No secret file is needed
      on disk", "No credential in the log of a full run", "Nothing of the store reaches a box".
      List both specs under the module's `excludedTestClasses` with the out-of-process
      rationale of `testing.md`.
- [ ] 8.3 Add the row of the declared pair to `docs/sync-pair-registry.md`. Its two ends are the
      committed store answers of 4.1 and the real store, kept in step by 8.2. The row goes in the table of pairs with
      no shared classpath (D9). Verify: the row names both ends, the barrier and the spec.
- [ ] 8.4 Write `docs/adr/0024-secrets-store-and-login-secret.md` (D13) and the operator
      guide's secrets chapter: the block of UX1 with every key and its default; the store-side
      recipe for Vault and for OpenBao (engine, policy that reads `<path>/*`, AppRole with no
      use limit on the secret); each login-secret source with the command that stores it without
      shell history, taken from the measurements of 3.5; what each source protects against; the
      env/file adapter described as supported and not recommended; the standby-redirect note
      (FR10, UX1, UX2). Verify: the guide's links resolve; `README.md` mentions the store in its
      ports table.
- [ ] 8.5 Remove from `adapters/src/main/java/com/github/oinsio/gnomish/adapter/secrets/package-info.java`
      and from the javadoc of the env/file adapter and of the port the sentences that call the
      env/file adapter the sole implementation (FR10). Verify:
      `grep -rn "sole implementation" --include='*.java' .` is empty.

## 9. Final gate

- [ ] 9.1 Run `scripts/check-merged-specs.sh add-vault-secrets-provider` and
      `./gradlew checkSpecContract`, then the root `./gradlew check` once; fix what fails (M1,
      M5). Verify: all three green, and the mutation report shows no survivor in the new classes.

## Operator follow-up

None: no file under `.claude/` or `.gnomish/` needs an edit for this change.
