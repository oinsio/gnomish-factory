# Operator Guide: The Sandbox

<!-- implements UX1, UX2, UX3, UX4, UX5, UX6, NG5, NG7 of add-sandbox-core -->
<!-- implements UX3, UX4 of add-serve-sandbox-lifecycle -->
<!-- implements FR6, UX2 of fix-image-declared-volumes -->

This guide is for the operator configuring where gnome processes actually run.
Since add-sandbox-core, every gnome-product process — agent rounds, judge
requests, command checks — executes through a task execution environment:
either the **container adapter** (a disposable Docker box per attempt, and
another for its checks; see
[One box per attempt, and the verification box](#one-box-per-attempt-and-the-verification-box))
or the **host adapter** (the pre-sandbox behavior, explicit opt-in). Sandbox setup is factory
config only — no target-repo changes are needed to sandbox an existing
pipeline (UX1).

Every setting on this page lives in the factory home (see
[`operator-guide.md` → *Setting up a project*](operator-guide.md#setting-up-a-project)).
The ones that shape the sandbox — `factory.bindings.*`, `factory.sandbox.image`,
`factory.egress.sandbox`, `factory.sandbox.env-passthrough` — are
**sandbox-boundary keys**: they are read from the project's own
`~/.gnomish/projects/<name>/project.yaml` and nowhere else. Set on the command
line, in the host file or as a `FACTORY_*` environment variable, they stop
startup with a line naming the project file to move them to, so a project's
whole boundary is in one file you can review.

## Quick start (container mode)

Container is the default binding. On a machine with Docker, two keys in the
project file are enough:

```yaml
# ~/.gnomish/projects/<name>/project.yaml
factory:
  sandbox:
    image: my-project-sandbox:1
  egress:
    sandbox:
      - api.anthropic.com
      - repo.maven.apache.org
```

Build the image `FROM` the sandbox base image, as the reference recipe in
`docs/examples/sandbox-image/` does (see [Building your sandbox
image](#building-your-sandbox-image)): the base carries the image contract the
factory assumes (git 2.56.0 or newer, curl, a non-root `gnome` user owning
`/gnomish/**`, root-owned control surfaces and home), and your layer adds your
project's toolchain and the agent CLI. The factory has one
git floor, 2.56.0: it applies to the git the factory itself runs and to the
image's git alike. The sandbox base image the recipe builds on carries a git at
that floor, so keep it rather than installing another ahead of it on `PATH`. The
image's git is checked before every seed clone: the seed clone reads the factory clone, which is
on the reftable ref backend, with the image's own git, and an image whose git is
older is refused with a message naming it — under `serve` once at startup (`[GF173]`) or,
for an image rebuilt under a running daemon, as the box-git-floor daemon condition
(`[GF180]`); `take` and `run` exit 8. Without Docker the factory
refuses with an error naming the two ways out — install Docker, or explicitly
bind host — and never falls back to host silently.

What each task then gets:

```mermaid
flowchart LR
    Factory["Factory process<br/>(host)"]
    Guard["Egress guard<br/>mitmdump, allowlist"]
    Box["Task container<br/>clone in a volume"]
    Net["internal-only task network"]
    Internet["Allowlisted destinations"]

    Factory -->|"docker exec / git fetch"| Box
    Box --- Net
    Guard --- Net
    Guard --> Internet
```

Before the first gnome process in every box, a fail-closed **self-check**
proves the box's isolation from inside: direct egress fails, a non-allowlisted host is
denied, an allowlisted host passes, and the isolation in effect matches the
adapter's passport. A failed probe rejects the environment as an
infrastructure failure naming the probe (UX2) — no round executes in a box
whose protection cannot be demonstrated.

## Building your sandbox image

<!-- implements FR5, FR9, FR12, NFR-O1, UX1, UX2 of add-sandbox-base-image (design D6, D11–D14) -->

The **image contract** is everything the factory assumes about a box image: the
`gnome` user (uid 1000) owning `/gnomish/**`, the root-owned control surfaces
and home, the egress guard's proxy in the environment, `git` at the factory's
floor, `curl`, and the helper commands. You do not copy it by hand: the
**sandbox base image**, `ghcr.io/oinsio/gnomish-sandbox-base`, carries all of
it, and your Dockerfile builds `FROM` it and adds only your toolchain and the
agent CLI. The reference recipe, `docs/examples/sandbox-image/Dockerfile`, is
that Dockerfile for a JDK and Node project; its instructions, without the
recipe's comments:

<!-- recipe: docs/examples/sandbox-image/Dockerfile -->
```dockerfile
ARG GNOMISH_BASE_TAG=0.1
# Downloads happen in stages of their own (see "Download in a stage of your own").
FROM eclipse-temurin:25-jdk-noble AS jdk
FROM ubuntu:24.04 AS node
ARG TARGETARCH
ARG NODE_VERSION=24.22.1
ARG NODE_DIST_URL=https://nodejs.org/dist
ARG NPM_REGISTRY=https://registry.npmjs.org/
ARG AGENT_CLI_PACKAGE=@anthropic-ai/claude-code
RUN apt-get update && apt-get install -y --no-install-recommends ca-certificates curl xz-utils \
 && case "${TARGETARCH}" in \
      amd64) arch=x64 sum=6c172a9ab6718f7b801fb5a7bd486af2ee5e32758086a04b84fcce2aa77095e6 ;; \
      arm64) arch=arm64 sum=dbabf7a1cbf947e6059ffad2c27b80041db97dea1e553b62afdee7f13fca336e ;; \
      *) echo "no Node build for ${TARGETARCH}" >&2; exit 1 ;; esac \
 && curl -fsSL -o /tmp/node.tar.xz "${NODE_DIST_URL}/v${NODE_VERSION}/node-v${NODE_VERSION}-linux-${arch}.tar.xz" \
 && echo "${sum}  /tmp/node.tar.xz" | sha256sum -c - \
 && mkdir /opt/node && tar -xJf /tmp/node.tar.xz -C /opt/node --strip-components=1 --no-same-owner \
 && PATH="/opt/node/bin:${PATH}" npm install -g --registry "${NPM_REGISTRY}" "${AGENT_CLI_PACKAGE}"
# The final stage: the base, plus what the stages above fetched.
FROM ghcr.io/oinsio/gnomish-sandbox-base:${GNOMISH_BASE_TAG}
USER root
COPY --from=jdk /opt/java/openjdk /opt/java/openjdk
COPY --from=node /opt/node /opt/node
ENV JAVA_HOME=/opt/java/openjdk \
    PATH=/opt/java/openjdk/bin:/opt/node/bin:${PATH}
COPY --chmod=0644 ca/ /etc/gnomish/ca/
# As root, after every other step: declare home directories, import CAs, verify the contract.
RUN gnomish-home-dir .m2 .gradle .npm && gnomish-trust-ca && gnomish-verify-image
USER gnome
```

Swap the JDK image or add your own toolchain the same way, and keep the end:
one `RUN` as root that declares your toolchain's home directories, imports the
certificates in `/etc/gnomish/ca` (`gnomish-trust-ca`) and checks the whole
contract (`gnomish-verify-image`, which fails the build naming every violation
it finds), then `USER gnome`. The recipe's
[README](../examples/sandbox-image/README.md) lists its build arguments.

### Which base tag

The base is published with every factory release. The **base tag** is the tag
a factory release names for it — in the recipe's `GNOMISH_BASE_TAG` default
(the release archive stamps its own) and in the contract refusal below:

| Release                   | Tags pushed         | Base tag the release names |
|---------------------------|---------------------|----------------------------|
| final, `0.4.1`            | `0.4.1` and `0.4`   | `0.4`                      |
| pre-release, `0.5.0-rc.1` | `0.5.0-rc.1` only   | `0.5.0-rc.1`               |

- `X.Y.Z` (and a pre-release's full version) is never pushed again: it is the
  image the release's notes and attestation name.
- `X.Y` moves: a final release moves it to its own build, and a weekly rebuild
  of the highest final release refreshes it with Ubuntu's security updates. A
  pre-release never moves `X.Y`.

`FROM …:X.Y` gives you those updates on your next build. For an image that
never changes under you, pin `X.Y.Z` or a digest
(`ghcr.io/oinsio/gnomish-sandbox-base@sha256:…`) and move the pin yourself.

### The contract refusal

The base carries the label `io.gnomish.image-contract=<N>`, the contract
version it was built for. Before it creates a box, the factory reads the
label of `factory.sandbox.image` and refuses an image whose label is missing
or names another version, with an error that ends in the fix — written once by the layer
that decides (`serve` at startup `[GF173]`, a running daemon's image-contract condition
`[GF178]`, `take` `[GF171]`, `run` `[GF172]`):

```text
the sandbox image "my-project-sandbox:1" has io.gnomish.image-contract=1, this factory needs 2; rebuild: FROM ghcr.io/oinsio/gnomish-sandbox-base:0.4
```

A missing label reads `is not built on the base (no io.gnomish.image-contract=2
label)`. The fix is the same either way: rebuild your image `FROM` the base
tag the line names, with your factory's recipe. A development build of the
factory has no published base, so its line names a base built from the same
checkout's `sandbox-image/Dockerfile` instead.

To check the image without starting a command, `gnomish doctor --dir=<clone>` reports the
sandbox image (present locally, contract version), the guard image and Docker, each `fail`
line with its fix; it pulls nothing and starts no box, so the box image's git floor is left
to startup — see
[*Checking a setup*](operator-guide.md#checking-a-setup-gnomish-doctor).

### Download in a stage of your own

The base's proxy variables name the egress guard, which exists only on a
box's task network. At build time there is no guard, so a `curl`,
`npm install` or `apt-get` in a stage `FROM` the base fails. Fetch in a stage
built on another image and graft the result with `COPY --from`, as the
recipe's `jdk` and `node` stages do.

Operating-system packages are the one exception: `apt` spreads a package
across the filesystem, and no single `COPY --from` carries it. Install them in
the final stage with the proxy variables unset for that one command, inside
one `RUN`:

```dockerfile
RUN env -u http_proxy -u https_proxy -u HTTP_PROXY -u HTTPS_PROXY \
      sh -c 'apt-get update && apt-get install -y --no-install-recommends jq && rm -rf /var/lib/apt/lists/*'
```

`env -u` changes only that command's environment: the image keeps the base's
proxy variables, `JAVA_TOOL_OPTIONS`, `GRADLE_OPTS` and `MAVEN_ARGS`, which
the box needs. Never set or clear a proxy variable with `ENV`. No check
catches an image that does, but it fails closed: the task network has no
other route out, so a tool left without the proxy reaches nothing.

### The Maven mirror

The base's root-owned Maven `settings.xml` reads its mirror from the variable
`GNOMISH_MAVEN_MIRROR`, which the base sets to Maven Central. Select your own
mirror with one line after `FROM` the base; the settings file stays as the
base wrote it:

```dockerfile
ENV GNOMISH_MAVEN_MIRROR=https://maven.example.com/maven2
```

The mirror's host must still be on `factory.egress.sandbox`: the
mirror chooses where Maven asks, the allowlist decides whether the box may
reach it.

### The root-owned home and `gnomish-home-dir`

A box lives for the whole task and every round runs in it, so anything a
round writes into the gnome's home could run in a later round. The base
therefore keeps `/home/gnome` root-owned: `.bashrc`, `.profile` and
`.bash_logout` are root-owned stubs with no code, and the gnome can create
nothing directly under the home — no `.bash_profile`, `.gitconfig`, `.curlrc`
or `.npmrc`. The only gnome-writable entries are the declared directories:
the base declares the agent CLI's `.claude` and `.cache`, and you declare
every other directory your toolchain writes under the home, as root:

```dockerfile
RUN gnomish-home-dir .m2 .gradle .npm
```

`gnomish-home-dir` creates each directory owned by the gnome and records its
name in the root-owned `/etc/gnomish/home-dirs`; `gnomish-verify-image` fails
the build on any gnome-writable entry of the home that file does not list. A
tool that writes an undeclared path under the home fails visibly in the box:
declare its directory and rebuild.

### Your own agent policy

The base's agent policy, `/etc/claude-code/managed-settings.json`, is
`{"allowManagedHooksOnly": true}`: no hook from the gnome's
`~/.claude/settings.json` or from the working copy's `.claude/settings.json`
runs. You may replace the file, as root, with a managed policy of your own;
keep `"allowManagedHooksOnly": true` in it. `gnomish-verify-image` fails the
build when the key is missing or not `true`, and the file stays root-owned.

### An image not built on the base

The factory checks the label, not where the image came from, so a non-Ubuntu
or otherwise custom image can run in a box, but it must provide the whole
contract itself: everything listed at the top of this section, with `git` at
the factory's floor. Check it with the base's own verifier before you set the
label — copy the helpers from the base, run the check as the last step as
root, and only then declare the contract version your factory needs:

```dockerfile
COPY --from=ghcr.io/oinsio/gnomish-sandbox-base:0.4 /usr/local/bin/gnomish-home-dir /usr/local/bin/gnomish-verify-image /usr/local/bin/
RUN gnomish-verify-image
LABEL io.gnomish.image-contract="<N>"
```

The helpers are POSIX `sh` scripts. `<N>` is the `contract-version` of
`sandbox-image/image-contract.properties` at your factory's release tag — the
number a refusal says "this factory needs". A label you set without passing
the verifier only moves the failure into the box.

### What the root-owned home does not cover

<!-- implements FR8, FR16 of harden-verification-integrity -->

Within its own round the gnome can still write two things outside the working
copy, and neither reaches anything else:

- **The agent CLI's own configuration.** The CLI must write a configuration
  directory, so it stays writable — but every round gets a directory of its own
  that the factory makes for that round and removes with it, and the CLI reads
  no configuration from the working copy (see
  [Agent authentication in the box](#agent-authentication-in-the-box)).
- **The content of your declared toolchain directories** — a Gradle init
  script under `~/.gradle/init.d`, a `~/.gradle/gradle.properties`, an
  `.npmrc` under a declared directory — and processes a round leaves running.
  A box serves one attempt and is never entered again, and the attempt's checks
  run in a box of their own created from the attempt commit (see
  [One box per attempt, and the verification box](#one-box-per-attempt-and-the-verification-box)),
  so none of it reaches another round or a check.

Rows #5 and #39 of [`sandbox-threat-registry.md`](../sandbox-threat-registry.md)
record both as closed. What stays open is the code a check itself executes —
the repository's tests and build scripts, run as the check in its own box —
which `protected:` and the `diff-scope` check bound (row #39, and
[Move verification assets under `.gnomish/`](#move-verification-assets-under-gnomish)).

## Binding stages

```yaml
# ~/.gnomish/projects/<name>/project.yaml
factory:
  bindings:
    default: container    # the default even when unset
    stages:
      review: container   # per-stage override, operator-only
```

A per-stage override may not mix modes today: every stage of one pipeline must
resolve to the same adapter, so `stages.review=host` beside a `container`
default is refused when the slot starts ("mixed host/container stage bindings
within one pipeline are not supported"). There is no stage-by-stage migration
into container mode yet — the image has to satisfy every stage from its first
run. See the boundary stated at the end of this section.

<!-- implements FR17 of fix-operator-blockers -->

The target repo can declare *needs* in a stage's `Mechanism` (e.g. requiring
egress control) — needs may only tighten. Binding an adapter, and any
weakening, is yours alone: a repo can never request host mode. When a stage's
needs exceed the bound adapter's passport, the stage refuses fail-closed with
one error naming the unmet need (UX2).

### Which bindings exist

The binding names you can write are **discovered**, not fixed in the factory
core: each sandbox backend module ships its own binding and capability
passport, and the set that is available is the set the distribution's classpath
carries. At startup the factory reports every discovered binding — its config
name, the artifact it came from, and its full passport — before any stage runs,
so `host` and `container` (and anything else installed) are visible up front
rather than inferred from a stage's behaviour. Naming a binding nothing
contributes fails at startup, listing what *was* discovered.

Discovery is **first-party only**, and gated: the factory core owns a trust
table mapping each trusted binding id to the passport it is expected to
declare. A provider whose id is not in that table, or whose declared passport
differs from the expected one, is refused at startup rather than registered —
a backend proposes a passport, the core decides it. That matters because the
passport is precisely what needs-reconciliation trusts. There is no plugin path
for third-party sandbox backends; the sandbox is a trust boundary, and the
classpath your build assembles is the trust domain. Closing the remaining gap —
a jar impersonating a trusted id — is a build-time concern, handled by pinning
the classpath (dependency verification), not something the running factory can
detect.

One consequence worth knowing: `container` is contributed by the Docker backend
module. In a distribution built without it, the default binding is
unsatisfiable, and startup says so — naming the bindings that *are* available
and your two ways out (restore the module, or set
`factory.bindings.default: host` in the project file deliberately). It never quietly falls back to
host: silently weakening isolation is the one thing binding resolution will not
do.

One current boundary, stated honestly: mixed host/container bindings within
one pipeline are refused (the round protocol is mode-wide; bind every stage
alike). Container mode is supported across all three entry points — `gnomish
run`, `gnomish take` (single and batch), and `gnomish serve` slots — reusing
the same container assembly and the same ownership-based cleanup described
below (UX3).

## Host mode honestly

The host adapter's passport declares **isolation: none**, and that is exactly
what it means:

- Processes run on your machine as your user; every file you can read, they
  can read — on-disk SSH keys, cloud configs, browser profiles.
- The environment allowlist bounds **environment variables only**, not
  filesystem access. It stops a leaked `AWS_SECRET_ACCESS_KEY` from appearing
  in `env`; it does not stop a process from reading `~/.aws/credentials`.
- There is no egress control: any process can reach any destination.
- The task branch's record is not protected from the gnome. In container mode
  the factory's record of a task — its outcome, its position, a checkpoint's
  approval, the base pin, the cleanup that marks it delivered — is read only
  at the commit the factory register `refs/gnomish-factory/<task>` names, and
  the gnome's commits enter the branch only after the harvest admission has
  inspected them, so a gnome cannot forge that record. On the host the gnome
  works in the clone's own `.git` and can move the register itself, so host
  mode makes no such claim (threat #49 of the
  [threat registry](../sandbox-threat-registry.md)). What remains are
  signals: a branch whose top does not descend from its register, or whose
  registered commit carries no factory shape, reports `Unknown` with a
  diagnosis instead of being trusted.

Host mode remains fully supported for trusted setups — running the factory on
this project's own repository, licensed toolchains, iOS/GPU builds — but treat
it as running the gnome with your own hands. Mode-independent process discipline (stdin prompts, the findings
funnel, law binding, the git invocation policy) still applies.

## Environment passthrough

The child environment of every process is a positive allowlist: the adapter's
base set (host: `PATH`, `HOME`, `TMPDIR`, locale, `TERM`, `USER`, `SHELL`;
container: empty — the image's own `ENV` supplies the runtime), plus the
variables you pass through by exact name:

```yaml
# ~/.gnomish/projects/<name>/project.yaml
factory:
  sandbox:
    env-passthrough:
      - JAVA_HOME
      - SSH_AUTH_SOCK
```

Values are read live from the factory's environment at exec time — the config
stores names, never values. No patterns: one `AWS_*` would drag keys in
wholesale. Credential names (the tracker token, the external-check token) are
refused in passthrough at startup. The applied names (never values) are logged
at debug per exec, so "my build can't see X" is one log read (UX6).

**How values reach the box (container mode).** A value never travels on the
`docker exec` command line, which every local user can read. The command line
carries only the names, as bare `-e NAME` flags; the values sit in the docker
client process's own environment, which only your account and root can read
(see [ADR 0017](../adr/0017-secret-channels-to-child-processes.md)). So a `ps`
during a round shows names only. The docker client of an exec keeps the
factory's whole inherited environment — `HOME`, `PATH`, `DOCKER_HOST`,
`DOCKER_CONTEXT`, the TLS and proxy variables, `SSH_AUTH_SOCK` — so a custom
docker context or daemon address works as before. It loses one thing: the
run's declared credential names (the tracker token, the external-check token)
are removed from it. Management commands (`docker run`, `inspect`, `rm`,
network and volume commands) keep the inherited environment unchanged. The
docker client forwards into the box only the variables named by a `-e` flag,
so a variable the client merely holds, such as an AI-seam credential on a
command check's exec, does not reach that process.

**`SSH_AUTH_SOCK`** is deliberately outside the host base set: on-disk keys
are already exposed by host mode's absent filesystem isolation, but the agent
socket is the only route to locked or hardware-backed keys. A project with
private SSH dependencies adds it back as the one line above.

**Reward-hacking caution.** A missing variable does not crash the stage — the
build fails, the check fails, and that is a *quality failure* the gnome gets
as feedback. A gnome starved of a variable its build needs may "fix" the build
by routing around the dependency instead of asking. If a toolchain variable is
load-bearing, pass it through before the first run rather than diagnosing the
workaround afterwards.

## Agent authentication in the box

<!-- implements FR9, UX1, UX3, NFR-S3 of fix-operator-blockers -->

The agent CLI inside the box logs in with a credential from the factory's own
environment. Set one of these where the factory process starts, and allow the
provider host:

```bash
# once, on a machine where you are logged in to Claude: prints a long-lived token
claude setup-token

# in the factory's environment (a subscription token, or an API key instead)
export CLAUDE_CODE_OAUTH_TOKEN=...   # from `claude setup-token`
# export ANTHROPIC_API_KEY=...       # pay-as-you-go API key
```

```yaml
# ~/.gnomish/projects/<name>/project.yaml
factory:
  egress:
    sandbox:
      - api.anthropic.com
```

That is the whole setup. `CLAUDE_CODE_OAUTH_TOKEN` and `ANTHROPIC_API_KEY`
travel through the factory's AI seam, beside `ANTHROPIC_BASE_URL`,
`ANTHROPIC_AUTH_TOKEN` and `ANTHROPIC_MODEL`: each is read live from the
factory environment at exec time and set on every agent round and judge vote
when present, in container and host mode alike. They need **no**
`factory.sandbox.env-passthrough` entry, and they never reach a `command`
check or any other exec — a build script or test run by a check cannot read
them.

Listing one of them in `env-passthrough` as well still works, but widens its
reach deliberately: passthrough names reach every process, command checks
included. Remove such an entry once the seam carries the token.

Without the provider host on the allowlist, the round cannot reach the
provider and ends without a result; the `egress denial:` line of
`gnomish status` names `api.anthropic.com`.
A gateway or a local model server set through `ANTHROPIC_BASE_URL` needs its
own host on the list instead.

The agent CLI is launched as the stock `claude` binary: the factory itself
passes the permission mode each role needs (file edits auto-approved inside
the working copy for the executor; everything outside the read-only tool set
denied without a prompt for the judge) and excludes every MCP server. No
image-side script and no per-binding `factory.agent-cli-binary` is needed to
make a round edit files.

Repo-local agent policy is switched off, in container and host mode alike.
Auto-approved edits cover every file under the working copy,
`.claude/settings.json` included, so a gnome can write one there; the CLI does
not read it. Every round runs with `--setting-sources=user`, which loads only
the user settings of the CLI's configuration directory, and with
`CLAUDE_CONFIG_DIR` pointing at a directory the factory makes for that round.
That directory holds one file the factory wrote, an empty `settings.json`; the
CLI adds its own state files there during the round. No later round is handed
that directory, and it is removed with the round's scratch area (on the host
at the round's end, in a box with the box), so nothing a round leaves there
reaches the next one.
`--strict-mcp-config` keeps the working copy's `.mcp.json` out the same way.
The base's agent policy still stops hooks (see
[Your own agent policy](#your-own-agent-policy)).

### Agent authentication on the host

<!-- implements FR5, NFR-S2 of harden-verification-integrity (design D4) -->

Because `CLAUDE_CONFIG_DIR` points at the factory's directory, a host-mode
round no longer sees the login stored under your home (`~/.claude`,
`~/.claude.json`). If you ran the factory on the host on the strength of
`claude login` alone, rounds now end without a result until you set one of
the credential variables where the factory process starts — the same ones the
box uses:

| Variable | What it is |
|----------|------------|
| `CLAUDE_CODE_OAUTH_TOKEN` | a subscription token, printed once by `claude setup-token` |
| `ANTHROPIC_API_KEY` | a pay-as-you-go API key |
| `ANTHROPIC_AUTH_TOKEN` | the token of a gateway named by `ANTHROPIC_BASE_URL` |
| `ANTHROPIC_BASE_URL` | the gateway or local model server to reach instead of `api.anthropic.com` |
| `ANTHROPIC_MODEL` | the model a gateway or local server serves |

The factory reads each from its own environment (or its secrets folder) and
hands it to agent rounds and judge votes only, never to a `command` check. No
credential file is copied from your home into the round's directory.

## Egress allowlist maintenance

The allowlist is default-deny and operator-owned; a repo may *ask* for
entries in its docs, only you grant them. It is the `sandbox` scope of the
operator egress block, `factory.egress` (the block and its grammar are in
[`operator-guide.md` → *The egress block*](operator-guide.md#setting-up-a-project)):

```yaml
# ~/.gnomish/projects/<name>/project.yaml — a list is replaced whole, never merged
factory:
  egress:
    sandbox:
      - api.anthropic.com
      - repo.maven.apache.org
      - '*.npmjs.org'          # every subdomain, never npmjs.org itself
```

An entry here is an exact host, an IP literal or a `*.suffix` wildcard. The
box's guard matches the destination's name and resolves nothing, so a CIDR
block or an address-class word (`loopback`, `private`) — which the factory's
own `in-process` scope accepts — cannot be applied here and stops startup
naming its line. The same subset holds for the hosts a law grants a `program`
executor under `executors.<name>.egress`.

**Migrating from `factory.sandbox.egress-allowlist`.** That key is removed: a
project file that still sets it stops startup naming its line and
`factory.egress.sandbox`. Move the list, unchanged, from
`factory.sandbox.egress-allowlist` to `factory.egress.sandbox`.

Every denial is logged as structured metadata (host, path, method — never
bodies) and attached to the round that caused it. Where to look:

- `gnomish status` — an `egress denial:` line under the round's summary
- `status.json` / the task branch's `state.json` — `attempts[].denials[]`,
  one entry per denial, in the same shape a failed check's `findings[]` uses
- `status.json` / the task branch's `task.json` — `lastEscalation.denials[]`,
  the denials of a round that never finished. A round killed on its
  `roundTimeout`, or one whose executor died, produces no attempt record at
  all, so what its guard blocked is under the escalation rather than under
  `attempts[]`. Read both: an exfiltration attempt is *more* likely on the
  round that hung than on the ones that completed
- `status.json` — `attempts[].checks[].denials[]` and
  `attempts[].stop.consultDenials[]`, the denials of a check's own box and of
  an arbiter's consult; `gnomish status` prints them under the round, behind
  the check's label or behind `consult:` (see *A check's denials, a
  consult's, and an interrupted round's* below)
- `status.json` — the top-level `interruptedRoundDenials[]`, and in
  `gnomish status` the heading `Interrupted round (not finished):` after the
  attempts: the denials of a round no process finished, recorded from its
  kept box's guard when the task was resumed. The task branch's `task.json`
  holds the same list under the same name

Denials are observability, never a gate: a round that denied something still
passes if its checks pass. Reading them (UX3):

- **A denied registry/tooling host right after a build step** — the toolchain
  needs a new entry. Add it and return the task.
- **A denied host you don't recognize, mid-round, unrelated to any tool** —
  treat as a possible exfiltration attempt or injected instruction; read the
  round trace before returning anything.

Keep the list minimal — every entry is a channel. Wildcards are supported by
the guard config but name no single destination, so the self-check's
allowlisted-pass probe skips when the list holds only wildcards.

### A check's denials, a consult's, and an interrupted round's

<!-- implements FR14, FR15, FR16, FR17, FR18, FR19, FR20, FR22, FR23, NFR-O3, UX5, UX6, UX7 of fix-egress-denial-channel -->

The gnome's round is not the only thing that runs behind a guard. A `command`
or `shell` check runs in the attempt's verification box, a `judge` check and an
arbiter's consult each run in a box of their own, and each of those boxes has
its own guard. What each guard refused is recorded with the work that ran
behind it, so a denial never lands under the wrong owner.

**A check's denials.** When a check's request ends, the factory reads the
guard of its box and records what it refused with that check's result, apart
from the round's own denials. Several checks that share one verification box
each keep exactly their own denials. A check that answered `pending` keeps the
denials of its earlier requests, also when another factory process made the
request that completed it. In `gnomish status` such a denial is printed under
the round as `<check label>: egress denial: <message> (<location>)`; in
`status.json` it is under that check, `checks[].denials[]`. A check that ran on
the host, with no box, carries an empty list, and the self-check's own probe
of a check box is no denial of the check's.

A check's denial explains its failure to you, never to the gnome: it changes
no check verdict, no stage outcome and no feedback a retry gets. Typically a
`command` check that failed with a download error shows the registry it was
refused; add the entry and return the task.

**A consult's denials.** The denials of every request of an arbiter's consult
are recorded with the consult, on the asking round's decision request, a
retried consult included: `consult: egress denial: …` under the round in
`gnomish status`, `stop.consultDenials[]` in `status.json`. They change no
decision, they are in no text the gnome's next round receives, and the tracker
never shows them.

**A request that threw.** A check's or a consult's request that throws after
its box was bound still keeps the denials read from its box: the check
answers as an infrastructure failure with the reason `no-result`, which is
not retried, or the consult answers as one that could not consult, and one
`[GF219]` ERROR names the role, the executor and the cause. The same holds for
a request whose box release throws. A provider hold that ends the run passes
unchanged, so no record carries that request's denials; one `[GF220]` WARN
gives their number, never a destination. A read of the guard that fails is
one `[GF218]` WARN and fails nothing.

**An interrupted round's denials.** A round whose process was killed has no
attempt record and no escalation: nothing finished it. Its round box is kept,
and its guard still holds what the gnome was refused. Before a resume, a
`--discard-work` or the cleanup of a delivered task removes a kept box, the
factory reads the box's guard and compares what it holds with what the
task's records at the registered commit already report, by denial identity.
What no record reports goes where the registered commit allows:

```mermaid
flowchart TD
    Read["kept box: guard read,<br/>new denials found"] --> Tip{"registered commit"}
    Tip -->|"ordinary tip"| Commit["denials commit,<br/>then the box goes"]
    Tip -->|"interrupted verification,<br/>resumed"| Round["resumed round's<br/>attempt record"]
    Tip -->|"pending round, or<br/>delivered task"| Line["one GF222 line only"]
```

- **On an ordinary tip** (a round killed mid-way, a recorded park or abort,
  `--discard-work`) the denials are appended, once each, to the task's
  *interrupted-round denials* by a commit of the factory's own,
  `gnomish: task interrupted-denials`. It rewrites `task.json` and nothing
  else, records no outcome and moves no position, so the next pickup does
  what it would have done without it. It lands before the box is removed and
  before the resumed round is written. When the task is returned from a
  park, the commit that records the return lands first, and the denials
  commit lands above it. A commit that cannot land leaves the box, guard included, in
  place for the next resume. A kill anywhere in between loses nothing: the
  next resume reads the same guard and records each denial exactly once. A
  guard whose denials an earlier resume already recorded adds nothing and is
  removed.
- **On an interrupted verification that is resumed** the factory writes no
  commit, because one would erase the verification the next pickup must
  resume. The box is removed at once, after one `[GF222]` line, and the round
  whose verification is resumed takes the denials into its own attempt
  record. You then find them under that round in `gnomish status`, not in the
  interrupted-round section. One window remains: if this process is killed
  too, after the box is removed and before the verification's closing commit,
  the `[GF222]` line is the denials' only trace.
- **On any other interrupted verification (a pending round), or on a
  delivered task** whose envelope is gone, no record can take them: the
  `[GF222]` line is their only trace, and the box is removed.

A kept guard with nothing new is removed with its box and writes nothing. A
kept guard that cannot be read does not stop the resume: it records nothing,
and one DEBUG line names the box.

In `gnomish status` the interrupted-round denials follow the attempts:

```text
Interrupted round (not finished):
  egress denial: egress denied: registry.npmjs.org:443 (registry.npmjs.org:443/left-pad)
```

In `status.json` they are the top-level `interruptedRoundDenials[]`, in the
finding shape every denial takes and without its identity; the field is
absent when the list is empty. The tracker's reports and `gnomish status`'s
task list do not show them. Read them as the round they say: work that was
refused a destination and never got to finish. A host there that you do not
recognize deserves the same suspicion as one on a round that hung.

The guard of a kept box is not removed before the box: the sweep keeps it with
its box and the aged reaper reads it before it removes both (see *Keep,
resume, cleanup*, below).

### How a denial reaches the report

<!-- implements FR1, FR4, FR5, FR6, FR8, NFR-O1, NFR-O2, NFR-R1, UX1, UX2, UX3, UX4 of fix-egress-denial-channel -->

The guard writes one **denial record** for every request it refuses, up to
the cap described under *Overflow findings* below: one line of JSON on its **record stream**, the guard container's standard
error, which nothing else writes. The guard process itself prints only its
errors, on standard output, and the factory never reads that half: a line
there is never taken for a denial, whatever text it holds. A denial is
therefore listed only when the guard composed its record, and allowed
traffic, however much of it, writes nothing that could push a denial out of
the read.

Each **guard start** (every run of the guard, including a restart of the
same container) has its own id and numbers its records from one. The
denial's **denial identity** is that id and that number, so two starts that
both wrote a record numbered one are both listed, each once. The identity
stays out of `status.json` and `gnomish status`.

The self-check's own refused request is not a denial of yours. Its probe
host, `selfcheck-denied.gnomish.invalid`, is refused once at the start of
every guard start, and the guard types that first refusal as the
self-check's: it never appears in `denials[]`, so a round that was refused
nothing shows no denial. Any later request to the same host, made by a
process in the box, is listed as an ordinary denial. After the probe is
refused, the self-check reads its record back through the same reader every
denial takes; when the record does not arrive within ten reads half a
second apart, the self-check fails on the `denied-host` probe and the box
is rejected like any box that fails its self-check, before any gnome
process runs in it.

A line of the record stream that is not one whole record (a record text
with anything before or after it, a record of a type the factory does not
know) is dropped, and each read that dropped lines writes one `[GF119]`
WARN naming the box and the count.

**Loss markers.** An empty `denials[]` means "nothing was blocked". When the
factory can see that records were *lost* instead, it says so in the same
list, as an entry whose message starts with `egress denial records lost:`
and gives the count: "N record(s) of the guard were not read", with the
guard start and the record numbers on either side of the gap. So "no
denials" is never confused with "no data". The count comes from the guard's
own numbering: a read that sees record 7 after record 4 of one start knows
that exactly two records were not read. Two things cause a gap: records
that left the read's window before it ran, and a record the guard numbered
but could not write. Each gap also writes one `[GF216]` WARN.

A loss is never guessed from the size of a read, so a read that returned
its whole window with unbroken numbering carries no marker. A retried
attempt runs in a new box with a new guard, so it shows no marker when
nothing was lost, even when the previous attempt recorded denials.

**Overflow findings.** One guard start writes at most 200 denial records.
Every further denial is still refused exactly as before; it just gets no
record of its own. The guard counts them and writes that running count only
at 1, 2, 4, 8 and so on, so a storm of ten thousand denials costs fourteen
extra lines. The report then shows the 200 denials and one entry whose
message starts with `egress denials suppressed: at least N` — N is the last
count read, a lower bound that is always more than half the real number.
Each read that sees a capped start also writes one `[GF217]` WARN. Expect it
after a denial storm: the denials you can see are a floor, not a total.

Neither a loss marker nor an overflow finding gates anything: no check
verdict, no stage outcome and no feedback of a retry changes because of one,
and neither means the task misbehaved. It means the denial record for that
stretch is incomplete. Treat an unrecognized-host judgement call under one
as unresolved, not as clean. A task with no denial and no loss shows none of
these entries anywhere.

**Log lines of the denial read.** The codes of the denial read, from the
operator event catalog (`OperatorEvent`):

| Code | Level | Meaning and what to do |
|------|-------|------------------------|
| `[GF216]` | WARN | A read of a box's guard found a gap in one guard start's numbering: records the guard wrote were never read. The line names the box, the guard start, the count and the record numbers around the gap; a loss marker with the same count is on the round's findings. Nothing to repair: read the round's denials as incomplete. A gap that recurs on quiet rounds means the guard printed many errors of its own, which share the read's window, or failed its writes; the errors are on the guard container's standard output (`docker logs` of the guard), a failed write leaves no line. |
| `[GF217]` | WARN | A guard start reached its cap of 200 denial records. The line names the box, the guard start and the lower bound of the further denials refused without a record; an overflow finding with that bound is on the findings. Look at what in the round was refused so often: usually a tool retrying a host the allowlist lacks, sometimes a deliberate flood. |
| `[GF218]` | WARN | The read of one try's denials failed, for a check's request or an arbiter's consult. The line names the role of the try (`role=verdict` for a check, `role=decision` for a consult) and the executor, and carries the cause. The try's answer stands: the check is judged, or the consult decides, as if its box had refused nothing, and no denial is listed for that try; nothing else fails. Read that try's denials as unknown. A line on every check or every consult means the guard of those boxes cannot be read: look at the cause, usually the Docker daemon. |
| `[GF219]` | ERROR | The request of a check's or a consult's try threw after its box was bound, or the release of that box threw. The line names the role of the try and the executor, and carries the throwable. The try does not fail the run: it answers as an infrastructure failure with the reason `no-result`, so the check cannot verify (or the consult cannot consult), and the result keeps the denials read from the box before it was released. The request is not issued again. Look at the trace: a throw of the release may mean the box was not removed, and the sweep will find it. |
| `[GF220]` | WARN | A try whose box held denials ended in a refusal that ends the run (a provider hold): the refusal reaches the run unchanged, and no record carries the try's denials. The line names the role, the executor and the number of denials, never a destination. Read the line next to the run's refusal: the box was refused that many destinations before the run stopped. |
| `[GF221]` | WARN | The sandbox sweep, the aged reaper or the operator's removal of a box (`gnomish boxes rm`) read a guard it was about to remove and found denial records in its log; the line says which of them removed it. The guard may be any box's: a kept round box's, aged with its box, or the guard of a verification or judge box its owner left. The line names the guard, the task key, the number of denials and their destinations; the guard is removed right after, and the removal's line in the ledger carries the number only (`guardDenials`), never a destination. The sweep reads no task branch, so some of these denials may already be in the task's record: compare with the task's report. A guard with no denial is removed with no such line. A guard it cannot read is removed all the same, with one DEBUG line saying it was removed unread. |
| `[GF222]` | WARN | A resume, a `--discard-work` or a delivered cleanup read the guard of a box an earlier process kept and found denials no record of the task reports, and wrote no denials commit for them. The line names the task key, the number of denials, what becomes of them and their destinations, and is written before the box is removed. Three cases write it. Over an interrupted verification that is resumed, the resumed verification takes the denials as its round's own; if that process is killed too, after the box is removed and before the verification's closing commit, this line is the only trace. Over any other interrupted verification (a pending round) nothing records them, and this line is their only trace. When the denials commit adds nothing, the line names two possible causes, because the write cannot tell them apart: the registered commit holds no task envelope (a delivered task, whose denials this line alone keeps), or a concurrent settlement's commit already holds every entry (nothing is lost). On any other branch the denials are written to the task's `interruptedRoundDenials` by a commit of the factory's own (`gnomish: task interrupted-denials`) before the box goes, and no line is written. |

The read itself fails nothing (`[GF120]` when the Docker daemon cannot be
reached, `[GF121]` when `docker logs` refuses, both naming the box): the
round goes on and its record carries no denials from that read.

### The guard's log driver

<!-- implements FR1, NFR-R1 of fix-egress-denial-channel -->

The factory reads denials with `docker logs --tail 1000` of the guard
container and takes only the standard-error half of the answer. The guard is
started with no `--log-driver` and no terminal, so it gets your Docker
daemon's default log driver, and that driver must be one `docker logs` can
read and that keeps standard output and standard error apart. Docker's
default, `json-file`, does both, and so does `local`.

With a driver that `docker logs` cannot read (`none`, or a remote driver
whose local read cache is switched off), every read is refused. With a
driver that does not keep the two streams apart, the record stream arrives
empty. Either way the self-check cannot read its probe record back, so
every box is rejected on its `denied-host` probe (with "docker logs
refused" in the reason in the first case) and no round runs. The factory
never runs gnome work it cannot account for: set a readable default driver
for the daemon (`log-driver` in its `daemon.json`) and return the task.

The window of 1000 lines is counted over both streams together, which is
why the guard process is kept quiet: one guard start writes at most its
self-check record, 200 denial records and a few dozen overflow records,
well inside the window.

## Resource limits

```yaml
# the host file ~/.gnomish/factory.yaml, or a project file to size one project
factory:
  sandbox:
    limits:
      cpus: 2        # default 2
      memory: 2g     # default 2g
      pids: 512      # default 512
      disk: 10g      # default 10g (volume size, see below)
```

A build that exceeds a limit dies inside the box and surfaces as an ordinary
quality failure with attempt mechanics — tune limits up when legitimate builds
hit them, not preemptively. The disk quota is opt-in
(`factory.sandbox.enforce-disk-quota: true`, in the host file): `--storage-opt size=` needs a
quota-capable storage driver (overlay2 on xfs with `pquota`) most dev daemons
lack, so defaulting it on would fail every container start.

## Declared volumes in your image

A `VOLUME` line in a Dockerfile declares a path the runtime would otherwise
back with an **anonymous volume**: an unlabelled, hash-named object that
outlives the container it was made for and that the factory's sweep and reaper
cannot recognise as theirs. So the factory does not let one be created. Before
every container start it reads the image's declared paths and mounts an
ephemeral in-memory filesystem (`tmpfs`) over each one it does not already
mount itself — the box's working copy and the guard's config directory keep
their explicit mounts. The paths that were overridden are named in the
"container environment … created" line, or stated as `none`.

What this means for an image you build:

- **The path starts empty.** Content the image ships under a declared path is
  not visible in the box — the ephemeral filesystem covers it, exactly as any
  explicit mount would.
- **It holds at most 64 MB**, charged to the container's own memory limit.
  Going over fails visibly inside the box (ENOSPC) instead of leaking onto the
  host.
- **It is gone with the container** — a stop/resume cycle re-materializes it
  empty. Declared paths hold no factory state; the branch is the durable one.
- **It is `root`-owned, world-writable with the sticky bit (`1777`)**, because
  the runtime mounts a `tmpfs` as `root:root` and offers no way to set an
  owner. Any user in the box can write there, which is what an image meaning
  its own non-root user to use the path needs.
- **It is mounted `noexec,nosuid,nodev`** (the runtime's own defaults).
  Binaries the image keeps under a declared path will not run from there.

If the image needs content at that path, there are two fixes — both of which
also remove the declaration's surprise:

1. **Bake it under a path the image does not declare** (drop the `VOLUME` line
   for it, or use a different directory). This is the answer for tooling,
   caches shipped with the image, and anything executable.
2. **Keep it under the working copy** (`/gnomish/work`), which is the factory's
   own named, labelled volume and the one durable place in the box.

The mode is honoured only by runc ≥ 1.1.8 (older runtimes silently restore the
image's mode and a non-root user loses its write access); the Docker-gated
spec `ContainerDeclaredVolumesSpec` is the gate that reports it.

Anonymous volumes already on a host predate this behaviour and are yours to
prune — they carry no factory label, so the factory cannot tell its own from a
neighbour project's:

```bash
docker volume ls -qf dangling=true    # may include other projects' volumes
```

## One box per attempt, and the verification box

<!-- implements FR8, FR9, FR10, FR16 of harden-verification-integrity -->

In container mode a box serves one attempt and is never entered again. The
states a box goes through, who moves it between them and why no box is reused
are decided in [ADR 0021](../adr/0021-one-box-per-attempt.md); what you see as
an operator:

- **The round box.** Each attempt's round runs in a box created for it from the
  task branch's tip (a round restored after a crash: from the round's last
  registered commit). Once the round's closing commit is taken into the
  factory's clone the box is stopped, and nothing is written into it again.
  When the verdict is read it is disposed — the attempt passed, or a further
  attempt follows in a new box — or kept for you (see
  [Keep, resume, cleanup](#keep-resume-cleanup)).
- **The verification box.** The `shell` and `command` checks of the attempt run,
  in declaration order, in one further box created from the attempt commit —
  exactly what a human will merge — so a later check sees what an earlier one
  installed and nothing the round left behind. It is disposed when the
  attempt's checks end, whatever the outcome; a verification run again after a
  crash gets a new one. Each `judge` or `program` request gets a box of its own,
  created from the same commit and disposed when the request closes.
- **Nothing but the commit crosses** from one box to the next. A passing check
  therefore doubles as proof that the branch is self-sufficient: nothing
  uncommitted, no in-box residue, no PATH shims survive into the verdict.
- **Names are minted at creation.** Every object of a box takes a name with a
  random suffix (`gnomish-box-<key>-<suffix>`, `gnomish-vol-…`, `gnomish-net-…`,
  `gnomish-guard-…`; a verification box's key ends in `-v`), so no box can be
  found again by the task's name. An existing box is reached only through its
  stamp (below), and a kept one is never started again: its work is salvaged
  through a helper container over its volume (`gnomish-salvage-…`).

The cost is two box creations and two cold dependency installs per attempt.
Put what every attempt installs into the image (see
[Building your sandbox image](#building-your-sandbox-image)) rather than
fetching it in each box. Host mode is unchanged: it has no box.

**The removed manifest keys.** Nothing in the manifest selects a box's life
any longer. `harden-verification-integrity` removed the stage key
`requiresFresh` (in a stage's `sandbox` block) and the check key `verifyIn`,
each in its kebab-case spelling too (`requires-fresh`, `verify-in`). A
manifest that still declares one fails to load with a located error naming the
key and its removal:

```text
stages/build/stage.yaml: verify[0].verify-in: key 'verify-in' was removed: every check runs in a box of its own, never in the round's box; delete it from the manifest
```

For `requiresFresh` / `requires-fresh` the reason reads `every attempt runs in
a box of its own`. Delete the key; no replacement is needed, since every
attempt and every check already gets the box the key used to ask for.

## Move verification assets under `.gnomish/`

<!-- implements FR1, U1 of harden-verification-integrity -->

A fresh box makes a check independent of what the gnome left running; it does
not make it independent of what the gnome *wrote*. A check that runs
`./verify/run-tests.sh` from the repository runs the copy in the attempt
commit — in container mode the verification box is created from that commit,
on the host the check runs in the task worktree — and that copy is the gnome's
to edit. A gnome that makes the script `exit 0`, or lowers the number in a
coverage threshold file, passes the check. Nothing refuses such a check: it
loads and runs as before, it just proves less than it appears to.

Files under the law's `.gnomish/` tree are different. The factory reads them
from the **law commit** — the commit of the task's base, read through the
factory's own clone — never from the task branch, so the gnome's edits to its
copy of `.gnomish/` change nothing. For every round and every check, the
factory copies that tree into the environment as the **law directory**, at a
path outside the working copy that the task user can read and execute but not
write, and hands every process in the environment its location as
`GNOMISH_LAW_DIR`. A file at `.gnomish/<path>` in the law commit is at
`$GNOMISH_LAW_DIR/<path>`.

**What to move.** Everything a check *reads to decide*: the test-runner and
build scripts it calls, threshold and limit files, tests or fixtures a runner
reads and the gnome should not adjust, and, where the repository's own build
wrapper is not to be trusted, a wrapper of the law's own. A judge's criteria
file and a stage's instructions need no move: `criteriaFile` and
`instructions` already resolve against `.gnomish/` of the law commit.

**How a check reaches them.** Point the command at the variable:

```yaml
# .gnomish/stages/implement/stage.yaml — before: the gnome can edit both files
verify:
  - type: command
    command: ./verify/run-tests.sh --min-coverage "$(cat verify/coverage-threshold.txt)"
```

```yaml
# after: both files moved to .gnomish/verify/ and read from the law directory
verify:
  - type: command
    command: $GNOMISH_LAW_DIR/verify/run-tests.sh --min-coverage "$(cat "$GNOMISH_LAW_DIR/verify/coverage-threshold.txt")"
```

The command still runs with the working copy as its current directory, so a
script under the law directory tests the gnome's work, not itself.

**What the law directory holds, and what it does not.**

- Exactly the regular files of the law's `.gnomish/` tree, each under the law
  source's read cap (1 MiB per file). A symbolic link or a submodule is left
  out. A file that is not UTF-8 text cannot be copied byte for byte and fails
  the environment's preparation as an infrastructure failure — keep binary
  assets out of `.gnomish/`.
- Every entry is read-only and executable (mode 0555), so a script needs no
  `chmod`, and a check that writes output must write it elsewhere (the working
  copy, or a temporary directory).
- It is not secret: the gnome's own rounds get the same directory and can
  read it. It is protected from change, not from reading.
- One run reads the law tree once and every environment of the run gets that
  reading. A move takes effect for a task once it is in that task's law
  commit — merged into the task's base branch. A `gnomish run`
  whose law is the working tree (the in-place mode, or no `--base`) takes the
  tree as it stood at the run's first environment; edits made there afterwards
  reach no environment of that run.

**Host mode.** On the host the directory lives in the environment's private
scratch area, outside the worktree, at mode 0555. The gnome runs as your user
there, so it could change the mode back: the move still keeps the copy the
check runs out of the task branch, but the read-only mode is a permission, not
a boundary (see *Host mode honestly* above).

**What cannot move.** Files the build needs where they are — the repository's
own tests, `build.gradle`, `gradlew` — stay in the repository. For those the
law declares a `protected:` list of globs, which the built-in `diff-scope`
check enforces against the commit the task branch was created from; see
**Protected path** in the [glossary](../glossary.md).

## Docker inside the sandbox (the ladder)

The box cannot run Docker (Testcontainers-style tests fail in-box). The
supported ladder (NG5):

- **Step 0 — today:** run container-needing tests as a CI `external` check.
  The stage pushes the attempt commit; your CI (e.g. GitHub Actions) runs the
  test suite; the factory polls the platform-authored verdict. Keep such
  `gnomish/*` workflows free of privileged secrets — they execute
  gnome-authored code.
- **Step 1 — change D:** factory-run neighbor-service stacks from a filtered
  declaration (no privileged, no host mounts outside the workspace, no
  published ports).
- `factory.sandbox.runtime: sysbox-runc` (host file) exists for Linux operators who accept
  running nested-Docker runtimes themselves; the factory passes it through
  without endorsement.

## Provider-side web tools (open threat #45)

Until change B's gateway, a model with provider-executed web tools (web
search / URL fetch run on the provider's infrastructure) can reach arbitrary
URLs *around* the guard — the request never crosses the task network.
Interim guidance: **disable provider-side web tools** for the keys the
factory uses, where the provider allows it (NG7). The threat registry keeps
this honestly open until the gateway lands.

## Keep, resume, cleanup

<!-- implements FR11, FR12, FR16, NFR-R5 of harden-verification-integrity -->

**What is kept.** A round box whose task parks — an escalation, a pause, an
abort, a manual checkpoint — is kept: the container stopped, its volume and
network retained, so you can inspect the agent's transcript and tool output
after a failed check, and so the next resume can salvage any work it never
handed over. A run that ends before its verdict is read (a shutdown, a lost
claim, a full runtime disk) keeps its round box the same way, and the resume
verifies the round again from its attempt commit. One INFO line,
`kept container <name> of task <key> stopped; …`, names the box and the
task it is kept for. Verification, judge and `program` boxes are never kept.
A completed task disposes everything. Nothing in a box is precious: the
branch is the durable state.

**The resume of a kept box.** A kept box is never started again. The next
resume stops a round box of the task that still runs, salvages its
un-handed-over work through a salvage helper over its volume (a clean
container of the sandbox image, no network), lands it as one commit the
factory writes on the branch tip, and disposes the box. A box whose changes
collide with changes the branch made since is **superseded**: nothing of it is
admitted, one `[GF192]` WARN names the task, the box's `HEAD` and the paths,
the resume continues from the branch, and the box stays kept until its
retention age. `--discard-work` on the resume disposes kept boxes without a
salvage. Either way the box's guard is read first, and what it refused that
no record reports is recorded before the box goes (see *A check's denials, a
consult's, and an interrupted round's*, above). Commits someone pushed onto the branch of a parked task are a
different matter: they need an admission before the task is returned to work —
see [Answering with edits: `gnomish admit`](operator-guide.md#answering-with-edits-gnomish-admit).

**What is left on the host, and removing it.** The sweep and the retention
below act inside one project. A project in which you never run the factory
again (a trial copy, a deleted clone) keeps its boxes until you remove them.
`gnomish boxes` lists every box the factory left on this Docker host, of
every project, and needs no project directory:

```
gnomish boxes
gnomish boxes --project=<id>
gnomish boxes rm --project=<id> --dry-run      # prints what would go
gnomish boxes rm --project=<id>
gnomish boxes rm --task=<key>
gnomish boxes rm --all --older-than=30d --include-running
```

A removal takes whole boxes: the container, the guard, the volume and the
network together. It needs exactly one scope, a task, a project or `--all`,
and acts on it: there is no confirmation, as no factory command prompts. A
task may be narrowed by its project, and must be when boxes of two projects
carry its key; the refusal names both projects. Add `--dry-run` to see what
the same call would remove. `--older-than` narrows any scope by age, given as
a whole number and a unit, `s`, `m`, `h` or `d` (`--older-than=30d`); a box
whose age the runtime cannot tell is not taken by it. A box whose container is
running is skipped unless you add `--include-running`, and is then stopped
first. A container whose state the runtime does not answer counts as running.
An object that carries the factory's label but is no object of a box, such as
a salvage helper a killed process left, is listed as `unrecognized`; it goes
with the project and the task its labels name, and one whose labels name no
project goes only with `--all`. The guard is read before it
goes, and what it refused is reported in one warning. The command does not
know whether a task awaits a human, so look before a wide scope: a removed
box cannot be inspected, and the next resume of its task starts from the
branch. Prefer it to `docker rm`: a box removed by hand object by object
leaves a remnant when one object is forgotten, and its guard is never read.
A removal the runtime refuses is named with the object left, and the command
exits with 4. A scope that matches no box says so and exits with 0, as a dry
run does; a Docker runtime that cannot be reached exits with 8, and a usage
error with 2. `--json` prints the inventory, or the report of a removal or of
a dry run, as one versioned JSON document for a script: `box-inventory` and
`box-removal`, version 1 (`docs/adr/0016-json-contract-versioning.md`). A
removal's entry names the box, its result (`removed`, `wouldRemove`,
`skippedRunning` or `left`) and the objects left.

**Retention.** A kept box is disposed once `factory.sandbox.kept-reap-age`
(default 7 days) has passed since it stopped. While its task awaits a human
the clock does not run: the sweep neither ages nor disposes the objects of
such a task, whoever created them, and only stops a container of theirs still
running, so an escalation answered after a month still finds its box. The cost
is disk held for as long as a task waits; the runtime-disk precondition below
reports it.

**A disposal that leaves an object.** A box counts as disposed only when the
runtime no longer lists any of its four objects after the removal. The line
`container environment <key> disposed` is written only then. When a run
disposes its own box, or the box an earlier process kept, and the runtime
refuses to remove an object (a volume still in use, for example), the run
writes one `[GF224]` WARN instead. The line names the task key and the
objects left. Nothing else fails: the sweep removes what is left once it
reaches the retention age, and you may remove it yourself. A disposal of a
box that is already gone, or that another process disposes at the same
moment, is no failure and writes no warning. When the sweep's own removal
leaves an object, the object's verdict says that the removal failed, as for
any refused removal.

**The stamp.** Every factory-created Docker object is labelled, atomically at
creation, and its labels never change:

| Label | Value |
|---|---|
| `com.github.oinsio.gnomish.factory` | `true` — the one filter that finds every factory object |
| `com.github.oinsio.gnomish.task` | the box's environment key: the task's, with `-v` for a verification box |
| `com.github.oinsio.gnomish.mode` | the **ownership mode**: `tracked` (claimed through the tracker, the `take`/`serve` path) or `manual` (`gnomish run`, which has no tracker) |
| `com.github.oinsio.gnomish.project` | the **project identity**: a stable digest of the clone's *normalized* `origin` remote URL, or your explicit override below |
| `com.github.oinsio.gnomish.role` | `main` (the round box), `verification`, `guard`, `seed-helper`, `salvage-helper` or `probe` |
| `com.github.oinsio.gnomish.instance` | the identity of the factory process that created it (`<project>-<instance>-<suffix>`, see `factory.instance-name` in [`operator-guide.md`](operator-guide.md#quick-start)) |
| `com.github.oinsio.gnomish.epoch` | the claim epoch of the tenure it was created under; absent on `manual` objects and on a probe asked for no task |
| `com.github.oinsio.gnomish.serves` | the commit the box was created for: the commit its round opened on, or the attempt commit of a verification box; for you to read, decided on by nothing |

The labels hold identifiers only, never a path, a host name or a credential.
To see a task's kept box and what it served:

```bash
docker ps -a --filter label=com.github.oinsio.gnomish.task=<key> --format '{{.Names}}\t{{.Status}}\t{{.Labels}}'
```

**Ownership.** `run`, `take`, and `serve` all run one shared sweep-and-reap
pass over these labels (`sandbox-lifecycle`, `add-serve-sandbox-lifecycle`):
`run` and `take` run it once at startup, `serve` runs it on a recurring tick
for the daemon's whole lifetime. Each pass decides whose a `tracked` object is
afresh, from its own tenures first, then the stamp, then — only when some object
carries no epoch of a live tenure of this process — one tracker listing taken
after the object listing. The full table, read top down with the first match
deciding, is "What the sweep may judge" in
[ADR 0021](../adr/0021-one-box-per-attempt.md#what-the-sweep-may-judge). In short:

- An object stamped by this process under a tenure it still holds is left
  alone, and so is one another instance created under a claim the tracker still
  lists, however old that claim — the claim reaper alone judges staleness.
- An object created before the stamp existed carries no role, instance or
  epoch, and is left to the retention age.
- An unowned object follows the sweep's matrix: a running round box is
  **stopped** (never disposed outright — volume and network stay, so a resume
  still salvages the un-handed-over work), a stopped one is kept until its
  retention age, and every other role is disposed at once — they hold no
  durable work and are rebuilt on the next attempt. Each action names the
  object, its role and the stamp it judged.
- One guard is the exception: an unowned guard whose environment key names a
  round box the sweep still lists belongs to a kept box, and holds the only
  copy of that box's interrupted round's denials until a resume records them.
  It is stopped if it runs and kept with its box, and the aged reaper removes
  it together with the box's other objects. Every other unowned guard, a
  verification or judge box's included, is still removed at once.
- Before the sweep or the aged reaper removes any guard, it reads the guard.
  A guard that held denials gets one `[GF221]` WARN with the task key, their
  number and their destinations, and the removal's `sweepAction` line in the
  ledger carries the number as `guardDenials`, never a destination. A guard
  that cannot be read is removed all the same.

- `manual`-mode objects (`gnomish run`) have no tracker to ask, so they are
  governed by age alone: a running manual box is stopped only after
  `factory.sandbox.manual-running-stop-age` (default 24h) since it started.
- Any stopped or container-less object — kept deliberately or left behind by a
  crash — is disposed once `factory.sandbox.kept-reap-age` (default 7 days) has
  passed since it stopped (a container-less remnant: since its creation),
  unless its task awaits a human. Escalation is one-way: running → stopped →
  disposed, never a shortcut.
- An object younger than `factory.sandbox.minimum-age` (default 2 minutes) is
  never touched, however it classifies — the grace window for a slot that is
  still mid-launch.
- The sweep is scoped to its own project identity (`factory.sandbox.project-id`,
  or the derived default): a second project sharing the same Docker host never
  sees, and never touches, this one's objects. The derived default is a digest of
  the clone's `origin` remote URL after normalization (see below), or — for a clone
  with no `origin` — a digest of the clone's own absolute path, so two origin-less
  checkouts on one host stay in separate scopes rather than sweeping each other. Set the override explicitly
  when several clones of the *same* project must share one scope. The override
  must match `[A-Za-z0-9._-]+`: it is stamped verbatim into a Docker label whose
  read-back format is comma- and equals-delimited, so any other character is
  rejected at startup rather than corrupting the label machinery.

```yaml
# the host file ~/.gnomish/factory.yaml — the sweep ages are host-wide
factory:
  serve:
    sandbox-sweep-interval: 5m     # default 5m — serve's tick cadence (any file)
  sandbox:
    minimum-age: 2m                # default 2m
    kept-reap-age: 7d              # default 7d
    manual-running-stop-age: 24h   # default 24h
```

**Too little runtime free space.** Before every box is created — the round box,
the verification box, a judge or `program` request's box — the factory reads the
container runtime's free space with a one-shot probe: a `docker run --rm` of the
sandbox image, no network, stamped role `probe`, that runs `df` on an anonymous
volume mounted for it (the volume carries the probe's labels and goes with the
container). Under the thresholds it first disposes its own unowned leftovers
through the sweep above — `serve` and `take` judge them by the tracker as the
sweep does, `run` by age alone — and reads again; still under, the run stops on
the runtime-disk precondition before any object of the box exists. The line
names the free and the required space and the command that shows what holds it
(`docker system df`). Under `serve` it is the `RUNTIME_DISK` daemon condition
(`[GF196]`, sustained `[GF197]`): the task goes back with no attempt charged and
the feed claims nothing until the condition's own probe reads enough room again;
`take` and `run` exit 8. Met before the verification box of a round already
registered, the round box stays kept and the next pickup re-verifies the round
from its attempt commit.

A round that ends with a failed result — its executor's, in any class, or a
check's — reads the free space once more, before it is recorded. Under the
thresholds the failure is no verdict: nothing is recorded, no attempt is
charged, nothing is escalated, and the run stops on the same runtime-disk
precondition. The next pickup verifies the same attempt commit again after a
check failure, and runs the round again under the same attempt number after an
executor failure. This reading only reads; the leftovers go at the next box
creation or by the sweep. When the probe cannot be read, the failure keeps its
class and one `[GF198]` warning names the round.

```yaml
# the host file ~/.gnomish/factory.yaml — the free-space thresholds are host-wide
factory:
  sandbox:
    runtime-free-bytes-percent: 10   # default 10 — share of the runtime's bytes kept free
    runtime-free-inodes-percent: 5   # default 5 — share of its inodes kept free
```

```yaml
# ~/.gnomish/projects/<name>/project.yaml — the scope override is per project
factory:
  sandbox:
    project-id: my-project         # [A-Za-z0-9._-]+; default: derived (see above)
```

**Which `origin` URLs count as the same project.** The derived identity is a
digest of the remote URL *after normalization*, not of the string in
`.git/config` verbatim. Without that, rotating a token embedded in
`https://<token>@host/owner/repo.git` would change the identity, and every box,
volume, and network created before the rotation would drop out of the sweep's
scope permanently — still holding disk, and still running.

Normalized away — these all name one project and share one sweep scope:

| Difference                    | Example                                             |
|-------------------------------|-----------------------------------------------------|
| URL userinfo (user, token)    | `https://ghp_A@host/o/r` = `https://ghp_B@host/o/r` |
| Scheme and host letter case   | `https://GitHub.com/o/r` = `https://github.com/o/r` |
| The scheme's own default port | `https://host:443/o/r` = `https://host/o/r`         |
| One trailing `/`              | `https://host/o/r/` = `https://host/o/r`            |
| A trailing `.git`             | `https://host/o/r.git` = `https://host/o/r`         |
| The scp-style form            | `git@host:o/r.git` = `ssh://host/o/r`               |

Kept distinct — these are different projects, each with its own scope:
a different host, a different path, a **non-default** port (`https://host:8443/…`
is not `https://host/…`), and a different scheme (`http://` is not `https://`).

Two deliberate consequences:

- Two checkouts of one repository cloned over different URL forms — one over
  `https://…/repo.git`, one over `git@host:owner/repo` — now share one sweep
  scope, and each sees the other's objects as its own project's. Set
  `factory.sandbox.project-id` explicitly on one of them if you need them
  isolated; the override still wins over everything.
- The scp fold is lossy in git's terms: `host:path` names a path relative to the
  remote login's home directory, while `ssh://host/path` names the absolute
  `/path`. The factory treats them as one identity. The error direction is a
  *wider shared scope*, never a lost object — but if you genuinely run two
  distinct remotes that differ only that way, set the override.

A remote URL in a shape neither form matches (a bare local path, an `ext::`
transport, a bracketed IPv6-literal host such as `ssh://[::1]/repo`) is digested
as written. It still gets a stable identity; it just
loses the stability guarantees above.

**Upgrading across normalization.** Objects created by an earlier build carry a
digest of the un-normalized URL. A sweep whose identity derives from `origin`
lists that **legacy identity** alongside its own for as long as the two differ,
so nothing created before the upgrade is orphaned by the upgrade. The first
sweep after it logs one INFO naming how many legacy-labelled objects it found;
that count drains to zero on its own as those objects are reclaimed, because
everything created after the upgrade carries the normalized identity only. No
object is ever relabelled — a Docker label is immutable for a live object.

This also defines the **rollback window**: reverting to a pre-normalization
build is safe only while it can still find the objects the new build stamped —
which it cannot, since the old build knows only the raw digest. Roll back
promptly, or reclaim the normalized-identity objects by hand first (same
`--filter label=` commands as below).

Objects orphaned by a rotation that happened *before* the upgrade are not
recovered: their label carries a digest of a URL nobody has any more. Clean them
up once with `gnomish boxes`, which lists every object that carries the
factory-ownership label, of every project, grouped into boxes:

```bash
gnomish boxes
gnomish boxes rm --project=<id> --dry-run
gnomish boxes rm --project=<id>
```

Compare each box's project identity against the two your factory currently
owns (the sweep's INFO line names the legacy one). A project matching neither,
whose boxes hold no work you still want, is removed whole by its identity; see
*What is left on the host, and removing it* above.

**Label compatibility.** An object carrying the project label but no ownership
mode (a build older than the mode label) is treated as `tracked`, age-protected
the same as any other object, and never insta-disposed — a mixed-version host
degrades safely on the first post-upgrade sweep.

An object older than the **project** label is a different case: the sweep lists
by factory label AND project label, so such an object appears in no listing and
is never swept — not now, not later. This is deliberate. A label-less object
says nothing about which project owns it, and sweeping it anyway would break the
guarantee above for everyone sharing the daemon. Clean them up once after
upgrading: `gnomish boxes` lists such an object as `unrecognized` with no
project, and only a removal of the whole host takes it, by its own name. Check
that nothing on the host holds work you still want, then run
`gnomish boxes rm --all --dry-run` and, when its list is what you expect,
`gnomish boxes rm --all`.

The daemon reports the last tick's breakdown, the kept-environment inventory,
and recent sweep actions on `gnomish dashboard`; a `tracked` stopped-orphan
event there reads as an incident (an instance died or hung), never as routine
cleanup — routine manual age-stops are counted separately.

This stamp-derived cleanup covers the Docker
container/volume/network/guard namespace only (`sandbox-lifecycle` of
add-serve-sandbox-lifecycle). Non-Docker execution surfaces — Colima VMs, GHA
runs, provisioning snapshot images — are not covered here; their own changes
adopt this same ownership precedent (labelled ownership, age-scoped fallback,
no reverse liveness lookups) rather than reinventing cleanup from scratch.
