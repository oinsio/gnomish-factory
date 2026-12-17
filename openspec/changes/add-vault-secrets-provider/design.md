# Design: add-vault-secrets-provider

## Context

See `proposal.md` for the motivation. This design rests on the following facts of the code, each
read on 2026-12-17.

- The port is `SecretsProvider.find(String)` in `gnomish-plugin-api`
  (`app/port/secrets/SecretsProvider.java`). It is a published contract. Its one adapter is
  `EnvFileSecretsProvider` in `:adapters` (`adapter/secrets/`). That adapter is also the
  factory's `SecretLocator` (`:application`, `app/SecretLocator.java`): its `locate` tells
  `gnomish doctor` where a secret is and never what it is. `SecretLocation` is sealed with the
  cases `Found` and `Absent`.
- The composition root declares the bean by the adapter's type:
  `ManualRunConfiguration.secretsProvider(FactoryHome, ObjectProvider<RegisteredClone>)` returns
  `EnvFileSecretsProvider`. `SecretsPortBoundarySpec` in `:bootstrap` lets only that class name
  the implementation. The same spec lists the production classes that read the process
  environment.
- The production call sites of the port are `TrackerWiring`,
  `GithubTrackerAdapterFactorySupport`, `ScmConnection`, `HttpCheckRequest`,
  `BuiltInConnections`, `BuiltInEntries`, `CheckEquipment` (twice, as
  `ChildEnvAllowlist.of(…, secretsProvider::find)`) and `ExecutorVerifyCommand`. A child's
  environment is composed for every launch, so the port is read many times in a daemon's life.
- A JDK `HttpClient` is built in one place, `JdkHttpCheckExchange` in `:httpegress`, and
  `HttpClientConstructionBoundarySpec` keeps it so. That client follows no redirect and cannot
  be given trusted certificate authorities. An endpoint is admitted by `EgressAdmission.admit`,
  the only minter of `AdmittedEndpoint`. A host of the operator medium is granted. A host in a
  blocked address class needs an entry that grants the address. A connection profile may carry
  its own `egress` list.
- Operator preconditions have one classifier, `OperatorPreconditionRefusals.kindOf`. It covers
  six refusal types and the enum `DaemonConditionKind` (ADR 0019). The sites that enumerate the
  kinds are `ServePreconditions`, `PreconditionConditionLog`, `RemoteOutageGates`,
  `ConditionTokens`, `OperatorEvent`, the glossary and the two `serve` guides.
- Configuration keys are components of the record `FactoryProperties` in `:application`. Each
  carries `@ConfigLevel`. An unknown `factory.*` key already stops startup.
- A secret's name is validated by `PathSegment.require` inside `FactoryHome.hostSecret` and
  `ProjectLayout.secret`.
- `add-sandbox-cloud-executor` is not yet implemented. It plans "a Vault-class adapter
  (OpenBao)" as half of its FR9 (task 6.1), and it MODIFIES the requirement this change
  modifies.

## Goals / Non-Goals

**Goals:** the adapter, its login, the three login-secret sources, the failure typing and the
doctor checks, with no change to any consumer of the port.

**Non-Goals:** those of the proposal. In addition this design adds no background thread (D3)
and no new module (D11).

## Decisions

**D1. One key selects the adapter, and the composition root is the only chooser.**
`factory.secrets.provider` takes `env-file` or `vault` and defaults to `env-file`. It and the
block `factory.secrets.vault` are a nested record of `FactoryProperties`, and every component is
a `HOST` key. The root builds exactly one adapter and exposes it under the two roles that
consumers use, `SecretsProvider` and `SecretLocator`. The bean is no longer declared by an
implementation's type. The store adapter never consults the env/file search (FR1, FR3, G3).
*Rationale:* the operator must be able to say where a secret came from. A fallback chain lets a
forgotten file keep working unseen.
*Alternative zero, no selection key, so that the presence of the `vault` block selects:*
rejected. The project's configuration names things explicitly, and a half-written block would
select silently.
*Alternative rejected:* a chain that asks the store and then the files. That is the mixing the
operator ruled out.

**D2. One entry per secret, the field `value`, two paths.** The engine is KV version 2. The
adapter reads `GET /v1/<mount>/data/<path>/projects/<project>/<N>` and then
`GET /v1/<mount>/data/<path>/<N>`. `mount` defaults to `secret` and `path` to `gnomish`. The
answer is the string field `data.data.value`. A 404, and a field that is missing, blank or not a
string, all mean *absent*. The name passes `PathSegment.require` before any request and is
percent-encoded as one segment (FR2).
*Rationale:* one entry per name lets the store's policy and audit log speak about one secret. It
also keeps the port's promise of no enumeration, because the adapter never lists.
*Alternative rejected:* one entry that holds every secret as a field. It needs one request, but
a policy cannot grant one secret, and the response is an enumeration.

**D3. AppRole login, the token in memory, a new login instead of a renewal, and no thread.**
The login is `POST /v1/auth/<auth-mount>/login` with `role_id` from the configuration and
`secret_id`, which is the login secret. `auth-mount` defaults to `approle`. The token and its
expiry are one immutable value in an `AtomicReference`. The expiry is `lease_duration` counted
on the factory's `InstantSource`, less a margin of 10 s. A read with no usable token logs in
first. A 403 on a read, with a token the clock still trusts, causes one new login and one repeat
(FR4). **Lock scope:** no lock exists. Two threads that both find no token both log in. Each
token is valid, and the later write wins. This meets `lock-scope.md`: nothing is held across the
request, and no claim flag is needed because a duplicate login is harmless (NFR-R2).
*Alternative rejected:* renewing the token (`renew-self`) on a schedule. That is a daemon loop
(`daemon-loops.md`) and a second path beside the login, which must exist anyway.
*Alternative rejected:* a single-flight lock around the login. Every reader of a cached value
would queue behind a network call bounded by `request-timeout`.

**D4. The login secret has one reader, with three fixed forms.** `LoginSecretSource` is a
sealed type with `read()`, which refuses, and `assess()`, which does not refuse and serves
doctor.

| Source | How it reads | Entry |
|---|---|---|
| `keychain` | `/usr/bin/security find-generic-password -s <name> -a gnomish-factory -w` | generic password, service `<name>` |
| `secret-service` | `/usr/bin/secret-tool lookup service gnomish-factory name <name>` | item with those two attributes |
| `systemd-credential` | the file `<name>` in `$CREDENTIALS_DIRECTORY` | `LoadCredentialEncrypted=<name>:…` |

Both commands run through the launch owner of `:subprocess` (`CaptureRunner`). Their standard
input is empty and their bound is 10 s. Their environment is composed from an explicit list and
is never inherited whole. The list is empty for `keychain`, and it is `DBUS_SESSION_BUS_ADDRESS`
alone for `secret-service`; the measurements below show that neither command needs more. The
answer is stripped of surrounding whitespace, because `security` ends it with a newline and the
other two sources do not. The executable is a constructor value whose
production constant is the fixed command, so a spec can hand it a stand-in. `<name>` passes
`PathSegment.require`. The secret is read at each login and dropped after it (FR5, NFR-S3,
NFR-R3, NFR-P2).
*What varies per login (alternative zero):* only the secret itself. It is not kept in memory
between logins, because a login is rare (once per token lifetime) and a kept copy lengthens the
time a memory dump shows it.
*Alternatives rejected:* a token or a secret in a file named by the configuration, which the
operator ruled out because it gains nothing over today's files. An operator-supplied command
(NG3). A one-time wrapped pass or a terminal prompt (NG2), because every restart would need a
human.

**D5. The store is one more consumer of the egress owner.** The address is a
`ConnectionEndpoint` of the operator medium. `EgressAdmission.admit` admits it under the
declaration key `factory.secrets.vault.address`, with `factory.secrets.vault.egress` as its
admitted set. Requests go through `GuardedHttpCheckExchange` over `JdkHttpCheckExchange`. The
bounds are `request-timeout`, 10 s by default, and 1 MiB. Two rules are the store's own and are
checked at load. The scheme is `https` unless the host is statically loopback. `ca-file`, when
set, is a readable PEM file. `JdkHttpCheckExchange` gains a constructor that takes the trust
anchors beside the bounds, and the default constructors keep the JDK's trust store (FR6,
NFR-S4).
*Rationale:* a second client would send the factory's most valuable request past the one place
that judges redirects and address classes.
*Alternative rejected:* the store's own `HttpClient` with `Redirect.NEVER`.
`HttpClientConstructionBoundarySpec` forbids it, and it would implement the address-class rules
a second time.
*Alternative rejected:* reusing `factory.egress.in-process` for the store's private address.
That key is a project key, and the store belongs to the host.

**D6. A cache per name with a period, stale only for a value, and no lock.** The cache is a
`ConcurrentHashMap<String, Answer>` of immutable answers. An answer is a value or *absent*, with
the instant it was read. Within `cache-ttl`, 5 min by default, the answer is returned. After
that the store is read again. When that read fails as an unusable store and the old answer is a
value, the value is returned and `SECRETS_STORE_STALE` is logged through a `RepeatSuppressor`.
An absent answer is never kept past its period. Time comes from the `InstantSource` the adapter
is given (FR7, NFR-R1, NFR-P1).
*Alternative zero, no cache:* rejected, and here is what varies. Every child launch composes
its environment from the port. Without a cache a daemon would make two requests per secret per
launch, and it would stop all work when the store restarts.
*Alternative rejected:* resolve everything once at startup. The port has no enumeration, and a
rotated secret would need a restart.

**D7. An unusable store is a typed refusal, the seventh operator precondition.** The adapter
throws `SecretsStoreRefusedException`, which lives in `:application` beside the other refusals.
It is thrown for each of these causes: no answer within the bound, an I/O or TLS failure, a
refused login, a 403 after a fresh login, a 5xx, a sealed or uninitialised store (503), a body
that is not the expected JSON or exceeds the bound, an ungranted redirect, and a login secret
that is missing or whose command failed or timed out. Its message is the operator's line and
names the address, the cause and the fix. `DaemonConditionKind` gains `SECRETS_STORE`.
`OperatorPreconditionRefusals.kindOf` gains one arm. The startup assessment gains one check,
which is a login, and that check is also the condition's probe. This follows ADR 0019,
decisions 1 to 3, and the truth belongs to the daemon (decision 5). The refusal is thrown only
after the attempts of D14 are spent (FR8, G5, NFR-O1).
*Alternative rejected:* return *absent* on any failure. The consumer would report "token not
found" for a store that is down, and the task's abort accounting would be charged for it.
*Alternative rejected:* a checked exception on the port. That changes a signature of the
published plugin contract. The javadoc of `find` states the unchecked refusal instead.

**D8. Doctor asks the adapter, in two forms.** `SecretLocation` gains a third case,
`Unprobed(place)`. `SecretLocator` gains `probe(name)`, the form that may use the network, and
its default is `locate`. The store adapter's `locate` returns `Unprobed` with the two paths and
opens no connection. Its `probe` reads. A new check, `secrets-store`, reports the adapter and
the login secret through `LoginSecretSource.assess()`, and under `--online` it reports the
login. `SecretsDoctorCheck` calls `probe` under `--online` and `locate` otherwise. It renders
`Unprobed` as an `ok` line that says so, as the sandbox image check already names what it did
not probe (FR9, UX4).
*Alternative rejected:* doctor always probing. It would break "offline by default".

**D9. Sync surfaces.** Two adapters of one port are the shared abstraction, not a pair. What
both must do alike is held once. The name rule is held by `PathSegment.require`. The port's
behaviour is held by one contract suite, `SecretsProviderContractSpec`, which each adapter's
spec extends. The suite covers: present, absent, blank is absent, project before host, a name
that is not one segment is refused, and no value in `toString` (FR11). One **declared pair** is
added. Its ends are the WireMock answers that stand in for the store in the unit specs, and the
real store. They share no classpath by nature. So the answers are committed files recorded from
the pinned OpenBao image, and `VaultStoreContractE2ESpec` runs the same contract suite against
the container. The row goes into `docs/sync-pair-registry.md`. The change touches no pair that
is already declared.

**D10. Single-owner mechanisms.**

| Owner | Value (type) | Requires | Consumers | Old way removed | Enforced by |
|---|---|---|---|---|---|
| The composition root's adapter selection | `SecretsProvider`, `SecretLocator` | the bound `FactoryProperties` | `TrackerWiring`, `GithubTrackerAdapterFactorySupport`, `ScmConnection`, `HttpCheckRequest`, `BuiltInConnections`, `BuiltInEntries`, `CheckEquipment`, `ExecutorVerifyCommand`, `SecretsDoctorCheck` | the bean typed `EnvFileSecretsProvider` is deleted, and no consumer names an implementation | `SecretsPortBoundarySpec`, extended to the store adapter's package |
| `JdkHttpCheckExchange` | `HttpCheckExchange` | the network | the store client (new), beside the existing ones | none existed for the store, and a client of its own is never written | `HttpClientConstructionBoundarySpec` |
| `EgressAdmission.admit` | `AdmittedEndpoint` | nothing | the store's address (new) | the store client's constructor does not accept a raw `URI` | the parameter type, and `EgressMediumMintingSpec` |
| `LoginSecretSource` | `LoginSecret` (a class with no `toString` of its content) | a login session, or a systemd service | the login (D3), the `secrets-store` doctor check | no other class reads `$CREDENTIALS_DIRECTORY` or runs the two commands | the package-private constructors, and new rows in `SecretsPortBoundarySpec`'s list of environment readers |
| `PathSegment.require` | `String` (one segment) | nothing | `FactoryHome.hostSecret`, `ProjectLayout.secret`, the store paths (new), the login-secret name (new) | no second name check is written | the refusal rows of `SecretsProviderContractSpec` |
| `RetryBackoff` | `Duration` (the wait before an attempt) | nothing | `GithubRetryConfig`, `GitInfrastructureRetry` and the store client's retry (new) | the constants `INITIAL_INTERVAL` and `MULTIPLIER` and the call `IntervalFunction.ofExponentialBackoff` in `GithubRetryConfig` are deleted | a scan in `:bootstrap` that finds `IntervalFunction.of` in no production source |
| The composition root's git retry | `GitInfrastructureRetry` built from a `RetryBackoff` | the bound `FactoryProperties` | the two places that construct it, `ManualRunConfiguration` and `ContainerRunSupport`; every class of `adapter.git` receives it from them | the constants `DEFAULT_ATTEMPTS` and `DEFAULT_INITIAL_BACKOFF` and the line `backoff.multipliedBy(2)` are deleted | the record's component type |
| The GitHub retry keys' reader in `:githubapi` | `RetryBackoff` | the resolved connection | `GithubTrackerAdapterFactorySupport`, `ScmStatusReader`, `ScmBuiltIns`, which are the three places that construct `GithubHttpClient` | the two-argument `GithubHttpClient(AdmittedEndpoint, String)` constructor is deleted, so no client is built without its backoff | the constructor's parameter type |
| `OperatorPreconditionRefusals.kindOf` | `DaemonConditionKind` | nothing | `ServePreconditions`, `PreconditionConditionLog`, `RemoteOutageGates`, `ConditionTokens`, `ClaimedRunFailureDispatch`, `RunExitCodeMapper`, `RunExceptionReporting`, `FirstBoxStep`, `DaemonConditions` | no reader matches the new exception type itself | `OperatorPreconditionOwnerSpec` |

`String` remains the type of a secret's value at the port, because that is the published
contract. The owner is enforced by who may construct an adapter, not by the value's type.

**D11. The adapter lives beside the env/file adapter**, in `:adapters`, package
`adapter.secrets.vault`. The module already reaches `:httpegress`, `:subprocess`, Jackson and
`:operatorevent`, and the contract suite lives in the same test tree.
*Alternative rejected:* a module `:adapters:secrets-vault` like `:adapters:github`. That split
exists for adapters discovered as plugins, and secrets stay a module boundary (NG5).

**D12. The overlap with `add-sandbox-cloud-executor` is resolved by order.** This change is
sequenced first. The other change's artifacts were edited together with this proposal. Its FR9
keeps the OIDC bootstrap and names this change as the owner of the adapter. Its task 6.1 now
adds only the workload-identity login. Its ADDED requirement "Vault-class adapter" is removed.
Its MODIFIED text of "Env/file adapter is the zero-infrastructure default" is rewritten over
this change's text, with the preamble `Layered on … as modified by add-vault-secrets-provider`
that `delta-specs.md` asks for.
*Alternative rejected:* leave both as they were. The second sync would silently discard this
change's edit.

**D13. Durable policy goes to an ADR.** `docs/adr/0024-secrets-store-and-login-secret.md`
records what outlives this change. Adapters are never mixed. The login secret is never a file
the configuration names. An unusable store is an operator precondition. The ADR also records
the three sources and what each protects against: a stolen disk and other users, but never
another process of the same user. The box is the defence against the gnome. No file under
`.claude/` or `.gnomish/` needs an edit.

**D14. A store that does not answer is tried again, a store that refuses is not.** The store
client owns one Resilience4j `Retry`, as `GithubHttpClient` owns its own. It makes up to
`retry-attempts` attempts, 6 by default. The wait before the second attempt is `retry-first-wait`,
2 s by default. Each further wait is twice the one before, and every wait is randomised by
a fifth, by the shared `RetryBackoff` of D15. With the defaults the waits are 2, 4, 8,
16 and 32 seconds, about one minute in all. There is no ceiling to configure. The longest wait
follows from the two keys, and `retry-attempts` is at most 10, so the schedule cannot grow
without bound. Both keys are host keys of the `vault` block and
apply to `take`, `run` and `serve` alike. An
attempt is repeated after no answer within the bound, a connection or read failure, a 429 and
any 5xx, which includes a sealed store (503) because a store is sealed while it restarts. An
attempt is not repeated after a refused login (400), a refused read (403, which D3 answers with
one new login), a certificate no trusted authority signed, an ungranted redirect, a body the
client cannot read, or a missing login secret. An interrupt of the calling thread ends the wait
and spends no attempt. Doctor's `assess` and `probe` and the daemon condition's probe make one
attempt each, because the operator is waiting for doctor and the condition has its own schedule
(FR12, NFR-R1).
*Rationale:* a store that restarts or a network that drops for a few seconds must not stop a
`take` or open a daemon condition. One minute covers a restart of the store, which the operator
asked for: a `take` should survive an outage of ten or thirty seconds. The worst case is bounded
at six request bounds plus about 62 s of waits, which is two minutes with the defaults.
*Alternative zero, no retry:* rejected. The cache of D6 covers a secret that was already read,
but the first read of a name and every login would fail on a blip of one second.
*Alternative rejected:* one key that names the whole time to keep trying. The operator asked
for the number of attempts and the wait between them, which is also how the daemon's other
waits are configured.
*Alternative rejected:* retrying every failure. A refused login repeated six times can lock the
role at the store, and it only delays a message the operator must read anyway.
*Alternative rejected:* one whole retry policy shared with the GitHub client. What is repeated
differs: GitHub has a rate-limit pause the client must honour, the store has none. Only the
arithmetic of the wait is the same, and D15 shares exactly that.

**D15. One owner computes the wait, and GitHub and git get the same two keys.** The store is
the third place that repeats a network operation with a growing wait, after the GitHub client
and `GitInfrastructureRetry`, so the shared part is extracted now (`manual-sync-pairs.md`, the
rule of two). `RetryBackoff` is a record in `:domain`, beside `TimeEquipment`, which every one
of the three already reaches. It holds the attempts and the first wait,
and it has one method that returns the wait before a given attempt: the first wait doubled per
attempt and randomised by a fifth. It holds no ceiling, because the operator asked for the
limit to follow from the two values. It refuses more than 10 attempts. It uses no library, so the
module gains no dependency. Each client feeds it into its own Resilience4j `Retry` and keeps its
own answer to "what is repeated". For GitHub the keys `retry-attempts` and `retry-first-wait` are
connection keys, read and graded by one owner in `:githubapi` beside `GithubCredential`, so a
profile gives them to every port that uses it. The GitHub defaults stay four attempts and
500 ms. The longest rate-limit pause GitHub's client waits out is 8 s, as today, or the
longest wait of the connection's own schedule when that is longer. The
one visible change for GitHub is that its waits are now randomised (FR13). For git the keys are
`factory.git-retry-attempts` and `factory.git-retry-first-wait`, written flat like
`factory.git-network-timeout` and `any` keys like it. `GitInfrastructureRetry` already takes the
attempts and the first wait; it now takes a `RetryBackoff` instead and loses its own doubling.
Its defaults stay three attempts and 500 ms and move to the property defaults, so its two
constants are deleted. What it repeats does not change: only a question that was never answered
(FR14).
*Rationale:* the operator asked for one mechanism with different setting names. Two copies of
the doubling and the cap would be a pair kept in step by hand.
*Alternative rejected:* a third key for the ceiling. With a bounded number of attempts the
ceiling is already decided by the other two keys, and a third key could only contradict them.
*Alternative zero, leave GitHub's constants in code:* rejected by the operator, and the second
consumer makes the extraction due in this change anyway.
*Alternative rejected:* global keys such as `factory.http.retry-attempts` for every client. A
tracker under a rate limit and a secrets store want different patience, and a connection
profile is already where GitHub's connection facts live.

**Crash consistency:** none. The change adds no durable step and no transition, and the store
is only read. **Daemon loops:** none (D3). **Writers from different processes:** none.

## Measured platform facts

Measured on 2026-12-17. Each source is measured on the platform it exists on.

**macOS 15.7.3, `/usr/bin/security`, in a terminal session.**

| Case | Exit code | Standard output | Standard error |
|---|---|---|---|
| The entry exists | 0 | the secret and a newline | empty |
| No entry of that service name | 44 | empty | `The specified item could not be found in the keychain.` |
| The entry exists under another account | 44 | empty | the same line |

The read works with an empty environment. No dialog appeared when the entry had been created by
`security` itself. A read from a launchd agent was not measured (NG8).

**Debian 13 (libsecret-tools 0.21.7) and Ubuntu 24.04 (0.21.4), in containers with a session bus
and `gnome-keyring-daemon`.** The tool is `/usr/bin/secret-tool` on both, so the path is fixed
(Q3). It has no `--version` option.

| Case | Exit code | Standard output | Standard error |
|---|---|---|---|
| The item exists | 0 | the secret, no newline | empty |
| No such item | 1 | empty | empty |
| The keyring is locked, no display | 1 | empty | empty |
| No session bus | 1 | empty | `Cannot autolaunch D-Bus without X11 $DISPLAY` |

The lookup needs `DBUS_SESSION_BUS_ADDRESS` and no other variable. A missing item and a locked
keyring cannot be told apart, so the refusal names both causes. With a display present a locked
keyring is expected to open a prompt and block. That case was not measured, and the 10 s bound
covers it. An item is stored without the secret on a command line by
`secret-tool store --label=… service gnomish-factory name <name>`, which reads the secret from
standard input.

**Debian 13 (systemd 257) and Ubuntu 24.04 (systemd 255), in containers with systemd as the
first process and no TPM.**

- A system unit with `LoadCredentialEncrypted=<name>:<file>` and `User=` gets
  `CREDENTIALS_DIRECTORY=/run/credentials/<unit>`. The directory has mode 0500 and the file mode
  0400, both owned by the unit's user. The file system is a read-only `tmpfs` with `noswap`. The
  file holds exactly the bytes that were encrypted, with no newline added.
- A missing credential file stops the unit before it starts, with the exit status
  `243/CREDENTIALS`. The factory never sees that case.
- Outside a unit the variable is unset.
- Without a TPM, `systemd-creds encrypt` uses the host key in
  `/var/lib/systemd/credential.secret`, which only root can read. Another user cannot decrypt
  the file with `systemd-creds decrypt`.
- A unit of the user manager (`systemctl --user`) could not load an encrypted credential on
  systemd 257 in the container, and `systemd-creds --user` does not exist on systemd 255. The
  guide therefore describes the system unit only.
- Under a mount setup with private propagation, which the container had at first, the unit
  started with the variable set and the directory absent. The reader treats "variable set, file
  absent" as its own refusal.

A machine with a TPM was not measured. The operator guide states that without one the encrypted
credential is protected by a key that root can read on the same disk, so a stolen disk is only
defended when a TPM, or full-disk encryption, is present.

## Risks / Trade-offs

- A stale value keeps being used during an outage after it was rotated → the outage bounds it,
  a revoked secret fails at its own target, and the warning names the store.
- The Keychain and the Secret Service give the secret to any process of the same user → the
  guide and the ADR say so. This change does not defend against a host-mode gnome. The box does.
- The build does not exercise the real commands, because a build must not touch the developer's
  Keychain → the specs use committed stand-in presets, and M6 is a measured, recorded run on
  each real platform before the change is archived.
- A `secret_id` with a use limit or a short lifetime locks the factory out → the guide's role
  recipe sets neither, and a refused login names the role.
- The store's redirect from a standby node is not followed unless granted → the guide says to
  address the active node or its load balancer, or to grant the nodes in `egress` (NG6).

## Migration Plan

Nothing is forced. An operator moves by writing the entries into the store, storing the login
secret, setting the block, running `gnomish doctor --online`, and deleting the secret files.
Rolling back means removing the block.

## Open Questions

Q1 of the proposal. It changes no requirement and no task.
