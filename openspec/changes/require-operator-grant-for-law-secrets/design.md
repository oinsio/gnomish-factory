# Design: require-operator-grant-for-law-secrets

## Context

Driven by FR1 to FR11, NFR-S1 to NFR-S3 and NFR-R1 of the proposal.

The factory already treats a host as a value with a medium. A host an operator file names is
granted. A host the law names is a request (the `factory-egress-allowlist` capability,
"Egress admission follows the medium of the URL"). A secret name has no such treatment. Facts
read in the code on 2026-12-17:

- `HttpCheckRequest.build` asks the secrets port for `auth.credential()` as the manifest wrote it
  (`HttpCheckRequest.java:42`). `HttpCheckParamsValidator.validateAuth` checks only that the name
  is not blank (`HttpCheckParamsValidator.java:172`).
- `EnvFileSecretSearch.search` answers a name with a file of the secrets folders, then with the
  file `N_FILE` names, then with the variable `N` of the process environment
  (`EnvFileSecretSearch.java:91`). Any variable of the factory's environment resolves.
- `ConnectionProfiles.resolve` overlays the subsection's own keys on the profile
  (`ConnectionProfiles.java:97`), and `GithubCredential.nameOr` reads `credential` from the
  result (`GithubCredential.java:49`). The tracker subsection is law medium
  (`ConnectionAdmission.java:68`), so the law can set the key.
- `ExecutorDeclarations.checkCredentials` checks only that a declared name is a variable name
  (`ExecutorDeclarations.java:146`). `ProgramCredentialGrant` refuses a name the run declares as a
  factory credential (`CredentialGrantStanding.WITHHELD`) and a name passed to every child
  (`PASSED_THROUGH`). Every other name with a value is granted.
- `RedirectHop.of` drops seven fixed header names on a hop to another host and compares hosts
  only (`RedirectHop.java:25`, `RedirectHop.java:56`). A header the manifest named is kept, and
  another port of the same host counts as the same host.
- `HttpCheckProbe.failure` copies up to 2000 characters of the response body into the finding
  (`HttpCheckProbe.java:161`).
- The secrets port is called from four places with a name: `HttpCheckRequest.java:42`,
  `ScmConnection.java:46`, `GithubTrackerAdapterFactorySupport.java:68` and
  `BuiltInConnections.java:100`. Three places hand `SecretsProvider::find` to
  `ChildEnvAllowlist.of` as the value source of a child's environment: `CheckEquipment.java:110`,
  `CheckEquipment.java:124` and `ExecutorVerifyCommand.java:62`.
- The factory's own `.gnomish/` tree holds no `http` check with `auth`, no inline `credential`
  and no `program` executor.

Three reproductions ran as temporary specs and passed, which means the behaviour exists: a
manifest naming `GNOMISH_GITHUB_TOKEN`, `ANTHROPIC_API_KEY` and `HOME` had each sent; a reflected
value reached the finding; `X-Api-Key` crossed from `sonar.example.com` to `mirror.example.com`.

Outside practice, read on primary pages: npm requires credentials to be scoped to a registry, and
made that a breaking change in version 9 with a repair command. Maven 3.10.0 bound server
credentials to the origins of the repositories, after a `pom.xml` could reuse a server id. Git
and Terraform key a credential by host. Vault policies deny by default. RFC 9110, section 15.4,
asks a client to consider removing on a redirect the headers its caller added. No system that was
read uses a list of forbidden names.

## Decisions

**D1. A secret name has a medium, as a host has.** A name an operator file writes is granted. A
name the law writes is a request, and it resolves only through an operator grant. The three
places of the proposal are the three instances of this one rule, and each gets the form of grant
that fits it:

| Place                      | Operator grant                                   | Decision |
|----------------------------|--------------------------------------------------|----------|
| The `http` check           | A connection profile that binds name and address | D2, D3   |
| The law's tracker section  | A connection profile that carries the name       | D5       |
| A law's `program` executor | A list of names in the project file              | D6       |

*Rationale:* one rule is what a reviewer can check a fourth place against. *Alternative zero:*
remove the mechanism, which means the law names no secret at all and every credential is a
constant of an adapter. That removes the authenticated `http` check and the `program` executor's
credentials, which exist to reach a service the factory ships no adapter for. What varies per
project is the service and its secret, and that is what the operator's grant carries.
*Alternative rejected:* a list of forbidden names (the tracker token, the agents' keys). It
misses the variables of the operator's environment, it grows with every connection, and no system
that was read uses one.

**D2. The `http` check takes its credential from a connection profile.** A check that needs a
credential writes `connection: <name>` and `path`. The profile carries `api-url`, `credential`,
and optionally `header` and `scheme`. The manifest key `auth` is removed. A check without a
connection keeps `url` and sends no credential (FR1, FR3, G2, G3).

*Rationale:* the profile binds the secret to its endpoint on the trusted side, which is the
strongest form found in practice, and the factory already has profiles for the tracker and the
GitHub checks. The operator writes the address once and needs no `factory.egress.in-process`
entry for it, since a profile's host is already an operator grant. The law's author writes two
short lines and never sees a secret's name. *Alternatives rejected:* a list of secret names the
`http` check may use keeps the address in the law, so a listed secret can still go to any
granted host. Allowed hosts per secret, as Postman has them, add a second list that must agree
with the egress block. Keeping `header` and `scheme` in the manifest lets the law pick the
header, which is harmless after D7 but splits one credential's description over two files.

**D3. The path is joined, never resolved.** The request URL is the profile's `api-url` followed
by the check's `path`. The path starts with `/`, holds no `.` or `..` segment and no authority,
and the load refuses anything else (FR2). *Rationale:* URL resolution lets a reference such as
`//host/x` replace the authority, and a join cannot. The existing check of a templated authority
(`HttpCheckVariables.templatesAuthority`) has nothing left to do for a path and stays for `url`.
*Alternative rejected:* resolving the path against the base as a relative reference, then
comparing origins. It is correct and it is a second rule to get wrong.

**D4. The refusal of `auth` writes the replacement.** The load error for an `auth` block is
composed from the manifest's own values: the origin of its `url`, the credential name, and the
path (FR4, UX2). *Rationale:* npm shipped its breaking change with `npm config fix`. An error
that shows the lines is the cheapest form of the same help, and it needs no command.
*Alternative rejected:* reading `auth` with a warning for one release, as Maven does. The
project keeps no transition periods, and a warning leaves the defect open.

**D5. `credential` is a key of the operator medium.** The check of a `connection:` reference
learns the medium of the subsection it grades. In a law-medium subsection an inline `credential`
is a located error (FR6). The key's name moves from the GitHub core to `ConnectionProfiles`,
which owns `connection` and `egress` already, and `header` and `scheme` join it there.
*Rationale:* the medium is known where the reference is graded, and the egress admission already
passes it for the endpoint. *Alternative rejected:* comparing the credential names an adapter
declares for the subsection with and without the law's keys. It needs no reserved key, and it
calls an adapter with a configuration the adapter never validated.

**D6. The operator lists the credentials a law's programs may receive.** The key is
`factory.sandbox.executor-credentials`, a sandbox-boundary key read from the project file only,
beside `factory.sandbox.env-passthrough`. The law loader refuses a declared name the list does
not hold (FR7). The existing standings stay: a listed name the run declares as a factory
credential is still withheld, and a describe that does not declare the name is still an error.
*Rationale:* a program runs in a box whose egress the law grants (design D10 of
`define-executor-contract`), so no destination can be bound; what the operator can decide is
which secrets the law may have at all. That is the consumer grant of Vault and Buildkite.
*Alternatives rejected:* a grant per executor name gives nothing, since the law chooses the
name. Reusing `env-passthrough` hands the secret to every child. Binding the list to hosts needs
the operator to bound the law's box egress first (NG3).

**D7. A hop to another origin carries a short list of headers.** The redirect hop keeps
`Accept`, `Accept-Language`, `User-Agent`, and the `Content-*` headers when it keeps its body.
Every other header stays behind. An origin is a scheme, a host and a port (FR8, NFR-S3).
*Rationale:* a list of headers to keep cannot miss a credential header that a manifest, a
profile or a later consumer names; a list of headers to drop always can. The GitHub core crosses
an origin only for a job log, which its storage host serves without the API's headers.
*Alternatives rejected:* passing the names of the credential headers with each request, as
axios and undici do, puts the duty on every consumer and fails open when one forgets. Following
no redirect to another origin when a credential is attached, as the OWASP cheat sheet advises,
breaks the job-log download, whose first hop carries the token.

**D8. The `http` check removes what it sent from what it quotes.** Before a response body
enters a finding, the check replaces every occurrence of the credential value and of the header
value with a fixed marker (FR9). The value is read from the composed request and is held no
longer than the judgement. *Rationale:* a host that echoes its request is common in test and
gateway services, and the finding goes to the tracker. *Limit, stated in the spec:* the match is
exact, so an encoded echo passes; D2 is the control and this is the second layer. *Alternative
rejected:* masking at the one findings funnel for every consumer. The funnel does not know which
values were sent (NG4).

**D9. One spec lists who asks the secrets port, and for whose name.** `SecretsPortBoundarySpec`
gains a table of every production call of `SecretsProvider.find` and every hand-over of
`SecretsProvider::find`, each row with its file and the origin of the name: an adapter's
constant, a profile key, an operator subsection key, or the operator's executor list. A call the
table does not hold fails the build, and so does a row whose file no longer calls (FR10).

### Single-owner mechanisms

| Owner | Value (type) | Requires | Consumers | Old way removed | Enforced by |
|-------|--------------|----------|-----------|-----------------|-------------|
| `ConnectionProfiles` | the credential of a subsection: name, header, scheme (a small value type, not three strings) | the operator's profiles and the medium of the subsection; no network | the `http` check's request composition; `GithubCredential.nameOr` callers in `GithubTrackerAdapterFactorySupport`, `GithubTrackerAdapterFactory.credentialEnvVars`, `ScmConnection`, `ScmBuiltIns`; `HttpExecutor.credentials` | `HttpCheckParams.Auth` and the manifest key `auth` are deleted; `GithubCredential.KEY` moves to the owner; a law-medium inline `credential` is refused | the parameter type of the request composition; the law-medium refusal spec; `SecretsPortBoundarySpec` (D9) |
| The executor credential list of the operator | a set of granted names, read once from the project file | the project file; no network | `ExecutorDeclarations.checkCredentials` | a declared name reaching `ProgramCredentialGrant` without a grant | the loader spec for an unlisted name; `SecretsPortBoundarySpec` row for the child environment's value source |
| `RedirectHop` | the headers of a cross-origin hop | none | `GuardedHttpCheckExchange.send`, and through it the `http` check, the GitHub core and the tracker client | `CREDENTIAL_DENY_SET` and the host-only comparison are deleted | `RedirectHopSpec` over a table of header names, including one no list names |

The secrets port keeps `find(String)`, a primitive. It is the tracker plug-in interface, and a
typed name is NG2. D9 is what holds the primitive until then.

No row claims two values are one by construction, so no identity spec is added.

### Sync surfaces

This change adds no parallel implementation. It touches three things that are kept in step by
shared constants, not by a declared pair, and it keeps them so:

- `HttpSettings.schema` and `HttpCheckParamsValidator` both state the shape of an `http` check's
  settings through the keys of `HttpCheckParams`. The new keys `connection` and `path` and the
  removed `auth` change in both, in one task.
- `HttpCheckVariables.ALLOWLIST` is read by the validator and by the substitution. A `path` is
  graded and substituted through the same two calls as a `url`.
- No row of `docs/sync-pair-registry.md` names a class this change edits.

Sync surfaces: none beyond these shared constants. This change adds no parallel implementation
and touches no declared pair.

### A class this change deletes

`HttpCheckParams.Auth` is deleted. Its callers today: `HttpCheckRequest.build`
(`HttpCheckRequest.java:40`), `HttpExecutor.credentials` (`HttpExecutor.java:73`),
`HttpCheckParams.from` and `HttpCheckParamsValidator.validateAuth`. Its duties and their
carriers:

| Duty                                              | Carrier after the change                         |
|---------------------------------------------------|--------------------------------------------------|
| Parse the name, the header and the scheme         | The credential value type of `ConnectionProfiles` |
| Default the header and the scheme                 | The same type                                    |
| Form the header value from the secret             | The same type                                    |
| Name the credential for the run's scrub set       | `HttpExecutor.credentials`, reading the profile  |

`RedirectHop.CREDENTIAL_DENY_SET` is deleted. Its one reader is `RedirectHop.of`, and its duty,
keeping a credential on its host, is carried by the list of headers to keep.

### Deferrals of archived proposals

The archived proposals that name the files of this change were searched for a non-goal about a
credential, a secret, a redirect or an authorization
(`grep -rn --include=proposal.md -i "NG[0-9]*.*\(credential\|secret\|redirect\|auth\)" openspec/changes/archive/`).
The hits concern the argv of `docker exec`, the operator's git credentials and stream redirection.
None defers a gap that this change meets.

Two archived decisions are changed on purpose, and neither was a deferral:

- Design D10 of `define-executor-contract` lets the law grant the egress of a program's box. This
  change keeps that grant and adds the operator's list beside it (D6, NG3).
- Design D16 of `migrate-verify-to-executor-contract` made the credential deny-set the header
  rule of a hop. This change replaces it (D7).

## Risks / Trade-offs

- A service needs a custom, non-secret header on a redirect to another origin, and D7 drops it →
  the operator points the check at the final address; the redirect rule is one list in one class
  if a real case appears.
- A tracker plug-in reads its credential name from a key of its own, not from `credential`, so D5
  does not see it → the adapter author guide states the rule, and the plug-in contract spec gains
  a case: a law-medium subsection must not change what `credentialEnvVars` returns.
- An operator lists a broad secret in `factory.sandbox.executor-credentials` and the law sends it
  anywhere its box may reach → the guide says the list is a grant to the law's authors, and NG3
  names what binds it later.
- An echo in another encoding passes D8 → stated in the spec note; D2 is the control.
- Three breaking steps in one release → each is a load error that names the step, and the
  factory's own law needs none of them.

## Migration Plan

1. An operator with an authenticated `http` check adds a profile and edits the manifest, as the
   load error shows.
2. An operator whose law set `credential` in the tracker subsection moves the key into a profile.
3. An operator whose law declares `program` executor credentials lists them in the project file.

There is no rollback step beyond installing the previous release: the change writes nothing to a
task branch or to the tracker.

## Open Questions

None.
