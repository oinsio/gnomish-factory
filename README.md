# Gnomish Factory

![Gnomish Factory](docs/assets/gnomish-factory.png)

Gnomish Factory is a serverless, stateless AI Software Factory with **Zero-Token Orchestration Architecture** designed for **autonomous software development**. AI coding agents — the gnomes — autonomously pick tasks from a tracker (GitHub, Jira) and drive them through a multi-stage development pipeline. Humans function strictly as exception handlers, not active participants: they step in only when a task is blocked or the agents hit an undecidable choice.

Built on a pure ports-and-adapters architecture (Java 25), the factory provides a framework for **multi-agent engineering**. It combines declarative pipeline stages, self-correcting quality control loops (**LLM-as-a-judge**), and deterministic verification gates inside an isolated container sandbox, making **autonomous agentic workflows** safe, verifiable, and fully resumable.

> **Status: runs end to end and feeds itself from the tracker, but is not feature-complete yet.** Requirements and architecture are shaped through [OpenSpec](openspec); the build, quality gates, and a minimal bootable application exist (see [Building](#building)). What works today:
>
> - **Domain core** — `.gnomish/` pipeline-config loading and the stage engine: a pure, reentrant orchestrator of the QC loop, driven entirely through ports.
> - **Unattended CLI** — [`gnomish run`](#using-the-factory) drives a single task through the whole quality-control cycle with real `agent-cli` and judge adapters and a git-backed task workflow: task branch, dedicated worktree, resume.
> - **Tracker workflow** — `gnomish take` layers a tracker-driven workflow on top, with a GitHub adapter (plus an in-memory reference used for tests); the task lifecycle is enforced one-way (`Ready → Working → Finished`; a reopened finished task is declined, never re-claimed).
> - **Autonomous daemon** — `gnomish serve` feeds itself from the ready queue under a WIP-bounded, N-slot scheduler.
> - **Container sandbox** — gnome processes execute in an ephemeral container box by default; host mode is the opt-in legacy.
> - **Multi-instance safety** — several instances share one project: claim leases with heartbeats, a reaper for dead claims, takeover, zombie fencing.
> - **Read-only surfaces** — `status`, `usage`, a tracker `board` view, and an HTML `dashboard`.

## Contents

- [How it works](#how-it-works)
- [Pipeline stages](#pipeline-stages)
- [Escalation](#escalation)
- [Install](#install)
- [Using the factory](#using-the-factory)
- [Tech stack](#tech-stack)
- [Project structure](#project-structure)
- [Supported platforms](#supported-platforms)
- [Building](#building)
- [Documentation](#documentation)
- [Development process](#development-process)
- [License](#license)

## How it works

Factory instances are **stateless**. Several independent instances can serve the same project concurrently — everything they need lives in two shared systems:

- the **task tracker** holds coordination state: task statuses, claims, escalation reports, human decisions;
- the **task's git branch** holds working state: stage artifacts and a state file (pipeline position, attempt counters).

```mermaid
flowchart TB
    subgraph shared["Shared state"]
        Tracker["Task tracker<br/>(statuses, claims, escalations)"]
        Git["Git branch per task<br/>(artifacts, state file)"]
    end

    F1["Factory instance 1"] <--> Tracker
    F2["Factory instance N"] <--> Tracker
    F1 <--> Git
    F2 <--> Git

    Human["Human"] -->|resolves blocked tasks| Tracker
```

The factory core is a generic engine built on **ports and adapters**:

| Port        | Purpose                                                    | Adapters                                                                                                                                                                                |
|-------------|------------------------------------------------------------|-----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| Tracker     | claim tasks, update statuses, post reports                 | GitHub (plus an in-memory reference adapter for tests); Jira and others are future work                                                                                                 |
| AI provider | call models from different vendors with per-stage settings | Claude, OpenAI, Gemini, Ollama, ...                                                                                                                                                     |
| Executor    | perform a stage                                            | `agent-cli` (coding agent as subprocess in an isolated working copy), `program` (an external executor in any language, spoken to over the executor contract), `command` (a declared shell command, no model) |

## Pipeline stages

A task travels through a pipeline of stages. Stages are **declarative** and live in the target project's repository under `.gnomish/` — adding or splitting a stage is a configuration change, not a factory release:

```
.gnomish/
  config.yaml          # schemaVersion + default autonomy limits (attempts, transitions) + tracker section (for take/serve) + executors section (named program executors)
  pipeline.yaml        # the main line (an explicit, ordered list of stage names) and the side stages
  stages/<name>/
    stage.yaml         # manifest: purpose, inputs, outputs, executor (type + model + settings; a `program` stage names a declared executor), verify checks, transition rules, advancement
    instructions.md    # prompts, rules, best practices (referenced by the manifest)
    acceptance.md      # acceptance criteria for an LLM-judge check, referenced by path per check (when the stage uses them)
```

A stage of type `program` runs an **external executor** — a program in any language that speaks the executor contract (a JSON request on its standard input, JSON result files, a `describe` handshake). The stage names it (`executor: {type: program, name: <name>}`), and the `executors:` section of `config.yaml` declares that name: its argv, its settings, the credential names it is granted and the egress hosts it may reach. Declarations come from `.gnomish/` only, never from operator configuration; `gnomish executor verify <program>` runs a candidate program through the conformance kit, one line per case. The contract and its decisions: [ADR 0020](docs/adr/0020-executor-contract.md).

Every stage follows the IDEF0/ICOM model extended with a Quality Control loop (ISO 9001:2015 process approach) — and every element is machine-verifiable:

![IDEF0 diagram of the Stage process](docs/assets/idef0-stage-diagram.svg)

Stage verification is an ordered list of checks in the manifest — engine built-ins (file/schema checks), `command` (any executable, exit-code contract), `external` (asynchronous third-party verification polled with a timeout: CI checks on the task branch, SonarQube quality gate), and `judge` (LLM-as-judge grading against acceptance criteria, returning a structured verdict). Cheap deterministic checks run first; any failure fails the stage. A **quality failure** (a non-pass verdict) feeds the check's findings back into a re-run of the stage — the gnome gets told what to fix — until the attempt limit is reached, at which point the task escalates with the findings history of all attempts. An **infrastructure failure** (the check itself cannot produce a verdict) burns no attempt: a check whose box the runtime could not create is issued again in a new box, at most twice ([ADR 0022](docs/adr/0022-infrastructure-reason-and-retry.md)); every other infrastructure failure escalates at once. Every attempt, including failed ones, is committed to the task branch, so any instance can resume mid-retry.

Every stage also declares an **advancement mode**: `auto` (go on once verification passes) or `manual` — a debug checkpoint where the factory commits the stage artifacts, pauses the task via a tracker status, and resumes when a human returns the task to work (the same protocol as escalation, so any instance can pick it up).

A pass with no signal leads to the stage's **exit**, which on the main line is the next stage or the end of the pipeline. A stage may also declare **transition rules**: when it ends with a named **signal**, the task goes to the stage the rule names, for example from a review back to the implementation or to a **side stage** off the main line. Limits and a check for progress stop a loop and hand the task to a human ([operator guide](docs/guides/operator-guide-transitions.md)).

Full artifacts (specs, code, test reports, state) stay in the git branch; the tracker receives short human-readable progress summaries with links.

## Escalation

The factory never waits for a human in-band. When a stage exhausts its attempt limit, hits an undecidable choice or has a transition stopped as a loop, it escalates and moves on to other tasks.

A stage that declares a `decisions:` section first puts the gnome's decision request to its **arbiter** — an executor that chooses one of the offered options under the project's frozen decision rules. A decided choice is recorded on the task branch, the stage continues with it (or, when the option belongs to a transition rule, the task goes to that rule's stage), and the tracker gets an advisory note a human may overrule; an arbiter that cannot decide, cannot be consulted, or has spent the stage's `maxDecisions` leaves the request to a human as below ([operator guide](docs/guides/operator-guide-arbiter.md)):

```mermaid
sequenceDiagram
    participant F as Factory (any instance)
    participant A as Arbiter
    participant T as Tracker
    participant H as Human

    opt stage declares decisions:
        F->>A: decision request
        A-->>F: choice, or cannot decide
        Note over F,A: a choice continues the stage<br/>or takes a transition rule<br/>(advisory note, no park)
    end
    F->>T: status → Blocked + report:<br/>problem, options considered
    H->>T: decision as a comment
    H->>T: status → In Progress
    F->>T: polls, sees the task is workable
    F->>F: reads decision + state file,<br/>resumes from recorded stage
    Note over F: resuming instance may differ<br/>from the one that blocked
```

## Install

<!-- implements UX1, G1 of add-release-pipeline -->

Prerequisites: Java 25 or newer and git. Pick a version from the [releases page](https://github.com/oinsio/gnomish-factory/releases), then:

```bash
VERSION=0.1.0
BASE=https://github.com/oinsio/gnomish-factory/releases/download/v$VERSION
curl -fL -O "$BASE/gnomish-$VERSION.tar.gz" -O "$BASE/SHA256SUMS"
sha256sum -c --ignore-missing SHA256SUMS        # macOS: shasum -a 256 -c --ignore-missing SHA256SUMS
gh attestation verify "gnomish-$VERSION.tar.gz" --repo oinsio/gnomish-factory   # optional: build provenance
tar -xzf "gnomish-$VERSION.tar.gz"
export PATH="$PWD/gnomish-$VERSION/bin:$PATH"  # or add it to your shell profile
gnomish --version                              # prints 0.1.0
```

`bin/gnomish` refuses a Java older than 25 and names the binary it found; point `JAVA_HOME` at a Java 25 installation to fix it. Extra JVM options go in `GNOMISH_JAVA_OPTS`. The archive also carries example configuration (`share/examples/`) and the reference sandbox-image recipe (`share/sandbox-image/`). A `.zip` of the same content is published beside the `.tar.gz`.

<!-- implements UX1 of add-doctor-command -->

The last step checks the machine and, once a clone is registered ([*Setting up a project*](docs/guides/operator-guide.md#setting-up-a-project)), the clone:

```bash
gnomish doctor --dir=/path/to/target-repo      # add --online to try the tracker credential
```

`doctor` reports every readiness check the factory makes at startup — git, configuration, registration, pipeline, secrets, Docker and the sandbox image, the agent CLI — one line each, `ok`, `warn`, `fail` or `skipped`, and ends with a one-line summary. Every `fail` line names its fix; the exit code is 1 when any check failed and 0 otherwise. It changes nothing: no claim, branch, worktree, box or image pull.

## Using the factory

The CLI is the `gnomish` command ([Install](#install)) with eleven subcommands; `run` is the implicit default when only flags are given. Each has its own reference guide:

| Command                             | What it does                                                                                     | Reference                                                                                        |
|-------------------------------------|--------------------------------------------------------------------------------------------------|--------------------------------------------------------------------------------------------------|
| `gnomish run`                       | drive one ad-hoc task through the pipeline, no tracker                                           | [`docs/guides/operator-guide-run.md`](docs/guides/operator-guide-run.md)                         |
| `gnomish take`                      | claim the head of the tracker's ready queue (or act on one issue by ref) and work it             | [`docs/guides/operator-guide.md`](docs/guides/operator-guide.md)                                 |
| `gnomish serve`                     | autonomous daemon: feed from the ready queue under a WIP-bounded scheduler                       | [`docs/guides/operator-guide-serve.md`](docs/guides/operator-guide-serve.md)                     |
| `gnomish status` / `usage`          | read-only task state and resource/cost usage, straight from the task branch                      | [`docs/guides/operator-guide-inspect.md`](docs/guides/operator-guide-inspect.md)                 |
| `gnomish admit <task>`              | admit commits you pushed onto a parked task's branch, before returning the task to work           | [`docs/guides/operator-guide.md`](docs/guides/operator-guide.md#answering-with-edits-gnomish-admit) |
| `gnomish board`                     | Kanban view over the tracker's task states                                                       | [`docs/guides/operator-guide.md`](docs/guides/operator-guide.md)                                 |
| `gnomish dashboard`                 | self-contained HTML page over the daemon snapshot, ledger, and board                             | [`docs/guides/operator-guide-dashboard.md`](docs/guides/operator-guide-dashboard.md)             |
| `gnomish project`                   | register a clone (`add`), list projects (`list`), show paths and settings (`show`)               | [`docs/guides/operator-guide.md`](docs/guides/operator-guide.md#setting-up-a-project)            |
| `gnomish doctor`                    | read-only readiness checklist of the machine and a clone, each `fail` with its fix               | [`docs/guides/operator-guide.md`](docs/guides/operator-guide.md#checking-a-setup-gnomish-doctor) |
| `gnomish executor verify <program>` | run a candidate program through the conformance kit, one line per case; exit 1 when a case fails | [`docs/adr/0020-executor-contract.md`](docs/adr/0020-executor-contract.md)                       |

```bash
# once per clone: register it as a clone of a project (~/.gnomish/projects/widgets/)
gnomish project add widgets --dir=/path/to/target-repo

# one ad-hoc task, no tracker (git mode by default: task branch + worktree + resume)
gnomish --task="fix the flaky login spec" --dir=/path/to/target-repo

# tracker-driven: claim the head of the ready queue, process one task, exit
gnomish take --dir=/path/to/target-repo
```

**Operator state** — configuration, secrets, logs, serve state and worktrees — lives under one folder, `~/.gnomish` (or `GNOMISH_HOME`), one subfolder per registered project. Every command that takes `--dir` works only in a registered clone. Project settings, the sandbox boundary included, go in the project's `project.yaml`; a setting in the wrong place stops startup with its file, line and fix (exit 2). See [*Setting up a project*](docs/guides/operator-guide.md#setting-up-a-project).

**`run`** executes one task through one pipeline. By default, it is manifest-driven — real `agent-cli` and judge adapters, no confirmation gate, and no human stands in for the gnome, the judge or the CI (a pipeline dry-run without paid rounds points `factory.agent-cli-binary` at the `fake-agent` fixture in the test tree). `run` never waits for input: an escalation or a manual checkpoint parks the task on its branch, prints the report and the command to continue, and exits 10 or 11, so a script or an AI agent can drive the escalate → decide (`--resume --decision`) → resume loop from the exit code alone. Git mode is the default and makes the task resumable from its branch by any instance; exit codes `>= 10` are legitimate terminal states. Squash-merge a completed task's PR so the round-by-round journal stays behind on the task branch.

**`take`** gets the task from a GitHub issue labeled `gnomish:ready` instead of a flag, and reports back on the issue thread — claim, progress, decisions, and outcome as comments and label transitions. It requires a `tracker` section in the target project's `.gnomish/config.yaml` plus a `GNOMISH_GITHUB_TOKEN` secret on the factory machine — a file in the project's or the host's secrets folder, or an environment variable — never in yaml, never visible to the gnome. The lifecycle is one-way (`Ready → Working → Finished`); a reopened finished task is declined with a pointer to file a new one. Batch mode (`take <ref> <ref> ...`), `--takeover` for a stuck claim, and the full flag/exit-code reference live in the guides.

**Where gnomes execute**: by default each task runs in an ephemeral container box with an egress allowlist; host execution is the opt-in legacy mode. Configuration, image contract, and the threat model: [`docs/guides/operator-guide-sandbox.md`](docs/guides/operator-guide-sandbox.md) and [`docs/sandbox-threat-registry.md`](docs/sandbox-threat-registry.md). The security implications of autonomous runs — who may set the `ready` label — are in [`docs/guides/operator-guide-autonomy-gate.md`](docs/guides/operator-guide-autonomy-gate.md); monitoring an unattended daemon is [`docs/guides/operator-guide-observability.md`](docs/guides/operator-guide-observability.md).

Adapter authors implementing a new tracker should start from [`docs/guides/adapter-author-guide.md`](docs/guides/adapter-author-guide.md); the published plugin contract is [`gnomish-plugin-api`](gnomish-plugin-api/README.md); plugins built against it by others are listed in the [community plugin registry](docs/community-plugins.md). The project's ubiquitous language is defined in [`docs/glossary.md`](docs/glossary.md).

## Tech stack

Java 25 LTS on virtual threads, built with Gradle 9.x. Minimal Spring Boot (`spring-boot-starter` only) provides dependency injection, configuration binding, and Logback logging — no web server, no database. Tracker and AI provider calls go through the async `java.net.http.HttpClient` guarded by Resilience4j; agent CLIs and `git` run as subprocesses. Tests are written in Spock 2 with WireMock for API contracts, JaCoCo + PIT for coverage and mutation testing, and Testcontainers for the E2E layer. Compile-time quality is enforced by Error Prone + NullAway (JSpecify nullness, unused-code checks as errors), the dependency-analysis plugin, and a Spotless format gate. CI additionally runs CodeQL, OSV-Scanner, and Gitleaks for security scanning. Full rationale: [docs/adr/0001-tech-stack.md](docs/adr/0001-tech-stack.md).

## Project structure

The build is a layered Gradle module tree with a one-way dependency direction: `:domain` (the pure stage engine) at the bottom, `:application` (use cases + ports) above it, adapter modules realizing the ports, and `:bootstrap` as the composition root — the only module that knows which realization is bound to which port. The direction is enforced, not documented: `verifyModuleLayering`, the dependency-analysis plugin, and ArchUnit rules all fail `./gradlew check` naming the offending edge. The module map and diagram: [`docs/guides/developer-guide.md`](docs/guides/developer-guide.md#module-structure).

## Supported platforms

The factory runs on **macOS and Linux**. Windows is supported only through **WSL2**, where the factory is an ordinary Linux installation and nothing about it is special.

Running the factory directly on Windows (outside WSL2) is not supported, and the reason is not one missing detail — the host side of the factory is built on POSIX assumptions:

- **Verify commands run through `sh -c`.** A `command` check from a stage manifest is a single shell line — pipes, `&&`, redirects, quoting — handed to `sh`; Windows ships no such shell. Microsoft's [Coreutils for Windows](https://learn.microsoft.com/en-us/windows/core-utils/overview) (2026) provides native `grep`, `cat`, `find` and friends, but deliberately no shell, so it does not close this gap.
- **The child environment is composed from POSIX variable names.** Every subprocess starts from a cleared environment filled with an explicit allowlist (`PATH`, `HOME`, `TMPDIR`, the locale variables). On Windows the variables a native binary needs to start at all — `SystemRoot`, `TEMP`, `PATHEXT`, `COMSPEC` — would never reach the child.
- **Termination has no cooperative phase.** The subprocess discipline is "ask politely, wait out the kill grace, then force". Windows has no POSIX signals, so both steps collapse into an immediate kill and an agent gets no chance to persist its attempt.
- **Container-side POSIX details.** Guard configuration is made world-readable with POSIX permission bits, the sandbox self-check reads `id -u`, and the in-box channels run `sh -c`.

Beyond the host, the isolation surfaces are POSIX-only by design: the Docker adapter drives a Linux box, and the planned virtual-machine adapter targets the macOS and Linux hypervisor and packet-filter stacks.

Docker is required only for the sandbox executor and the Testcontainers E2E layer; host-mode `agent-cli` runs need none. Building the project is platform-neutral — the Gradle wrapper and the auto-provisioned toolchain work anywhere a JDK does — but the test suite shares the runtime's POSIX assumptions, and CI verifies Linux only.

## Building

<!-- implements UX1 of add-project-skeleton -->

The only prerequisite is a JDK capable of running the Gradle wrapper. Gradle itself comes from the wrapper (its version is pinned there), and the Java 25 toolchain is auto-provisioned by the foojay resolver on first build — no local JDK 25 installation is needed. Docker is a prerequisite only for the sandbox and the Testcontainers E2E layer (see ADR 0001).

One command answers "is my change OK?":

```bash
./gradlew check
```

It compiles with Error Prone + NullAway, runs the Spock suite, generates JaCoCo coverage reports, enforces the PIT mutation gate (100%, scoped to the branch's changes by default; the whole tree with `-PpitScope=all`), verifies Spotless formatting, and runs the dependency-analysis `buildHealth` check. `./gradlew build` additionally produces the boot jar; `./gradlew :bootstrap:distTar` builds the distribution archive (version `0.0.0-dev`) under `bootstrap/build/distributions/`.

Everything beyond the one command — per-module verification and mutation scoping, dependency locking and verification (`--write-locks --write-verification-metadata sha256`), the Dependabot flow, the supply-chain threat model, and reproducing the OSV vulnerability gate and the license gate locally — is in [`docs/guides/developer-guide.md`](docs/guides/developer-guide.md).

## Documentation

The full map of the project's documentation, by the question it answers:

| Document                                                                                                   | Read it when you want to...                                                                       |
|------------------------------------------------------------------------------------------------------------|---------------------------------------------------------------------------------------------------|
| [`docs/glossary.md`](docs/glossary.md)                                                                     | learn the project's terms — the normative dictionary every doc and class name follows; start here |
| [`docs/guides/operator-guide-run.md`](docs/guides/operator-guide-run.md)                                   | run one ad-hoc task through a pipeline (`gnomish run`): flags, git mode, resume, exit codes       |
| [`docs/guides/operator-guide.md`](docs/guides/operator-guide.md)                                           | run the factory against a tracker (`take`, `board`): labels, escalations, recovery                |
| [`docs/guides/operator-guide-serve.md`](docs/guides/operator-guide-serve.md)                               | run the autonomous daemon (`serve`): slots, write budget, cron operation, embedded dashboard      |
| [`docs/guides/operator-guide-inspect.md`](docs/guides/operator-guide-inspect.md)                           | inspect a task from its branch (`status`, `usage`) and their JSON contracts                       |
| [`docs/guides/operator-guide-dashboard.md`](docs/guides/operator-guide-dashboard.md)                       | put the factory's state on a wall display (`dashboard`)                                           |
| [`docs/guides/operator-guide-observability.md`](docs/guides/operator-guide-observability.md)               | monitor an unattended daemon: snapshot, ledger, dead-man's-switch alerting                        |
| [`docs/guides/operator-guide-sandbox.md`](docs/guides/operator-guide-sandbox.md)                           | configure where gnome processes execute: container box, egress allowlist, host mode               |
| [`docs/guides/operator-guide-autonomy-gate.md`](docs/guides/operator-guide-autonomy-gate.md)               | understand who may mark a task ready — the security gate on autonomous execution                  |
| [`docs/guides/operator-guide-transitions.md`](docs/guides/operator-guide-transitions.md)                   | send a task to another stage by a signal: transition rules, side stages, limits on loops          |
| [`docs/guides/operator-guide-arbiter.md`](docs/guides/operator-guide-arbiter.md)                           | let an arbiter answer a gnome's question: its rules, overruling its decisions, its cost           |
| [`docs/guides/operator-guide-github-actions-check.md`](docs/guides/operator-guide-github-actions-check.md) | wire a stage's `external` check to GitHub Actions                                                 |
| [`docs/guides/developer-guide.md`](docs/guides/developer-guide.md)                                         | work on the factory itself: module map, build gates, dependency verification, OSV                 |
| [`docs/guides/adapter-author-guide.md`](docs/guides/adapter-author-guide.md)                               | implement a new tracker adapter against the plugin contract                                       |
| [`gnomish-plugin-api/README.md`](gnomish-plugin-api/README.md)                                             | see what the published plugin contract contains and how it is versioned                           |
| [`docs/community-plugins.md`](docs/community-plugins.md)                                                   | find third-party plugins, listed as-is, or announce your own                                      |
| [`docs/adr/`](docs/adr)                                                                                    | read the recorded architecture decisions (tech stack, claim-lease protocol)                       |
| [`docs/adr/0009-project-license.md`](docs/adr/0009-project-license.md)                                     | understand the license, the dual-license rule, the license gate's scope, and the CLA              |
| [`docs/sandbox-threat-registry.md`](docs/sandbox-threat-registry.md)                                       | consult the sandbox threat model, threat by numbered threat                                       |
| [`docs/examples/`](docs/examples)                                                                          | copy reference material: the board-bridge workflow, the sandbox image recipe                      |
| [`docs/reference-pipelines.md`](docs/reference-pipelines.md)                                               | find a working `.gnomish/` pipeline for your stack to start from, or list your own                |

## Development process

The project itself is developed AI-first with [OpenSpec](openspec): `/opsx:propose → /opsx:apply → /opsx:archive`, with `/opsx:explore` for complex topics. Process rules — traceability, proposal format, stage description format, diagram conventions — live in [.claude/rules](.claude/rules).

Documentation language is English. Diagrams are Mermaid.

## License

Gnomish Factory is licensed under the [Apache License 2.0](LICENSE). [`NOTICE`](NOTICE) carries the attribution that travels with it, including the license option taken for bundled dual-licensed libraries; both files ship inside every distributed jar. How to contribute, and the Contributor License Agreement that applies once pull requests open, is in [`CONTRIBUTING.md`](CONTRIBUTING.md). The reasoning is recorded in [ADR 0009](docs/adr/0009-project-license.md).

The agent CLI a sandbox image installs is not part of the factory's distribution: the operator brings it under its vendor's terms. Plugins in the [community plugin registry](docs/community-plugins.md) are distributed by their maintainers under their own licenses.
