# Operator Guide: Running the Factory Against a Tracker

<!-- implements FR19 of add-tracker-port -->

This guide is for the human on the other end of `gnomish take` — the operator who
hands tasks to the factory through a GitHub issue tracker and resolves the
escalations it can't decide alone. It assumes the factory is already built and a
target project has a working `.gnomish/` pipeline (see
[`operator-guide-run.md`](operator-guide-run.md) for `gnomish run`); this document
covers the tracker-driven single-task workflow layered on top.
Where gnome processes actually execute — the container sandbox, host mode, the
egress allowlist — is
[`docs/operator-guide-sandbox.md`](operator-guide-sandbox.md)'s territory.

## Setting up a project

<!-- implements FR1, FR2, FR5, FR6, FR8 of add-project-registry -->

Everything the factory keeps on the operator's machine lives in one folder, the
**factory home**: `~/.gnomish`, or the directory named by the `GNOMISH_HOME`
environment variable. Relocating it moves everything at once.

```
~/.gnomish/
  factory.yaml                 # host file: settings shared by every project
  secrets/                     # host secrets, one file per secret
  logs/factory.log             # commands that run with no project (project add, project list)
  projects/<name>/
    project.yaml               # project file: clones + this project's settings
    secrets/                   # this project's secrets
    logs/<instance>.log        # one log per project and instance (default instance: default)
    serve/<instance>/          # serve snapshot, ledger, dashboard
    worktrees/<clone>/<task>/  # host-mode task worktrees, per clone
```

Every command that takes `--dir` works only in a **registered clone**. Register
each clone once:

```bash
gnomish project add widgets --dir=~/src/widgets        # creates projects/widgets/project.yaml
gnomish project add widgets --dir=~/src/widgets-demo   # a second clone of the same project
gnomish project list                                   # every project and its clones
gnomish project show widgets                           # paths, and every setting with its origin
```

A project name matches `[a-z0-9][a-z0-9._-]*`; a clone is named by its folder,
and each clone keeps its own worktrees. Running a command in an unregistered
directory stops with the `gnomish project add … --dir=…` line to paste; a
directory *inside* a registered clone stops naming the clone to use instead.

Make every clone on git's **reftable** ref backend: `git clone --ref-format=reftable
<origin-url> <dir>`. The factory moves a task branch and its register in one ref
transaction, and only reftable writes that transaction atomically on disk. A run on a
clone with the default `files` backend stops before it writes anything with the check's
message naming the clone: `take` and `run` exit 8 with their one line (`[GF171]`, `[GF172]`),
and `serve` refuses at startup, before its first claim, with `[GF173]` (exit 1); the remedy is a fresh clone made that way and registered with
`gnomish project add` — push any branch that exists only in the old clone first — or,
for a clone with no worktrees, git's own in-place `git refs migrate --ref-format=reftable`
(the factory migrates nothing itself; git refuses the migration while worktrees exist).

A sample project file, `~/.gnomish/projects/widgets/project.yaml`:

```yaml
clones:
  widgets: /home/op/src/widgets              # written by `gnomish project add`
  widgets-demo: /home/op/src/widgets-demo
factory:
  sandbox:
    image: widgets-sandbox:1                 # sandbox-boundary: only here
    env-passthrough:
      - GH_TOKEN
  egress:
    sandbox:                                 # sandbox-boundary: what a box may reach
      - api.anthropic.com
      - repo.maven.apache.org
    in-process:                              # project: what the factory process may reach
      - sonar.example.com
  bindings:
    default: container                       # or host, for a trusted environment
  git-network-timeout: 10m                   # any level: overrides factory.yaml
```

**Where a setting may go.** `factory.*` settings come from four places, each
overriding the one before: built-in defaults, the host file, the project file,
the command line (`--factory.<key>=<value>`). Every key has a declared level —
host-only, project-only, anywhere, or **sandbox-boundary** — and a key in a
place its level forbids stops startup. The sandbox-boundary keys
(`factory.bindings.*`, `factory.sandbox.image`,
`factory.egress.sandbox`, `factory.sandbox.env-passthrough`) are read
from the project file and nowhere else, the command line included, so a
project's whole sandbox boundary is in one file. `gnomish project show` prints
each key's level and where its value came from. The policy is
[ADR 0011](../adr/0011-operator-configuration-levels.md).

**The egress block.** Every host the factory or a box may reach beyond its own
connections is listed in one block, `factory.egress`, with two scopes:
`sandbox` (sandbox-boundary, project file only) is what every box may reach, and
`in-process` (project level) is what the factory process itself may reach — the
targets of `http` checks, for example. Each entry is one *egress entry*: an exact
host (`sonar.example.com`); a wildcard `*.example.com`, which matches every
subdomain at any depth and never `example.com` itself; an IP literal; a CIDR
block (`10.20.0.0/16`); or one of the class words `loopback` and `private`
(RFC 1918 and IPv6 unique-local), which grant a host whose every address lies in
that class. A port is never part of an entry. The `sandbox` scope takes only
exact hosts, IP literals and wildcards — the box's guard matches names and
resolves nothing — so a CIDR block or a class word there stops startup naming
its line. No entry lifts the block on the cloud-metadata address
`169.254.169.254`.

The block replaces two older lists, now **removed keys**: startup stops naming
the line and the scope to move the list to. Migrating moves each list, unchanged,
under its new key:

- `factory.sandbox.egress-allowlist` → `factory.egress.sandbox`
- `factory.check.http.allowlist` → `factory.egress.in-process`

The `http` check's own subsection, `factory.check.http`, takes no keys any more.

**What stops startup.** A misplaced key, an unknown or misspelled key (removed
keys such as `factory.agent-cli-env-passthrough` included), a removed key that
names its replacement (`factory.sandbox.egress-allowlist`,
`factory.check.http.allowlist`), an egress entry its scope cannot take, any
`FACTORY_*` environment variable, and a configuration file writable by group or
others. The
factory lists every problem at once, each with its file and line and the fix,
and exits with code 2 before touching the tracker, a branch or a box:

```
gnomish did not start: 1 configuration problem (fix every line, then run the command again)
  - factory.egress.sandbox is not allowed here — found in /home/op/.gnomish/factory.yaml:4 — it is a sandbox-boundary key, read only from a project's own file — move it to /home/op/.gnomish/projects/<name>/project.yaml (registered: widgets)
```

**Secrets.** A secret named `N` (for example `GNOMISH_GITHUB_TOKEN`) is read
from the first of: `projects/<name>/secrets/N`, `~/.gnomish/secrets/N`, the file
named by the `N_FILE` environment variable, the `N` environment variable. The
file name is the variable name exactly. A secret file readable or writable by
group or others is refused with the `chmod` that fixes it:

```bash
install -m 600 /dev/null ~/.gnomish/projects/widgets/secrets/GNOMISH_GITHUB_TOKEN
$EDITOR ~/.gnomish/projects/widgets/secrets/GNOMISH_GITHUB_TOKEN
```

## Checking a setup: `gnomish doctor`

<!-- implements FR1, FR2, FR3, FR5, FR6, UX1, UX2 of add-doctor-command -->

When a command refuses to start, or before the first `take` or `serve` on a
new machine, run:

```bash
gnomish doctor --dir=/path/to/target-repo
```

`doctor` runs every readiness check the startup path makes, in one run, and
never stops at the first failure: the factory version and Java runtime, the git
version floor, the operator configuration (one line per violation), the
registration of `--dir`, the clone's ref backend, the pipeline law, every
secret the tracker and the configured checks declare, and — depending on where
the pipeline's stages run — the agent credential, Docker, the sandbox and guard
images, the agent CLI binary and the host process-group launcher. It also names
leftovers of the pre-registry folder layout and the `core.hooksPath` line
earlier factory versions wrote into the clone. Each verdict comes from the same
component the startup path asks, so `doctor` and `take` cannot disagree.

Each result is one line — status, check, detail and, for `warn` and `fail`, the
fix — and a summary line closes the list:

```text
ok  git version floor: git 2.56.0 meets the floor 2.56.0
fail  declared secret: GNOMISH_GITHUB_TOKEN not found; searched …; fix: provide GNOMISH_GITHUB_TOKEN in one of the places searched
summary: 12 ok, 0 warn, 1 fail, 2 skipped; fix each fail line, then run gnomish doctor again
```

| Status    | Meaning                                                                                   |
|-----------|-------------------------------------------------------------------------------------------|
| `ok`      | the check passed                                                                          |
| `warn`    | worth a look, never fails the run (an absent guard image, old layout leftovers)           |
| `fail`    | the startup path would refuse on it; the line names the fix                               |
| `skipped` | the check does not apply here, with the reason (no registered clone, pipeline not loaded) |

| Flag           | Meaning                                                                                                                                               |
|----------------|-------------------------------------------------------------------------------------------------------------------------------------------------------|
| `--dir=<path>` | the clone to check; defaults to `.`. A directory no project registers gets the host checks only, and the output names the `project add` line          |
| `--online`     | adds one read-only tracker probe with the configured credential (for GitHub, the label listing startup makes first); it confirms reading, not writing |
| `--json`       | prints the same results as one JSON document on stdout, each check with a stable `id`, `status`, `detail` and `fix`                                   |

Exit code 0 when no check failed, 1 when any did; a `warn` or `skipped` never
fails the run. `doctor` changes nothing: it makes no claim, branch, worktree or
box, pulls no image, writes nothing but its log, and opens no network
connection without `--online`. A secret is named with where it was looked for,
never shown.

## Quick Start

Three places carry configuration, each with a different owner and a different
reason for existing.

```mermaid
flowchart LR
    Env["Secret<br/>GNOMISH_GITHUB_TOKEN"]
    ProjectConfig[".gnomish/config.yaml<br/>tracker: type, abort-threshold, github"]
    FactoryConfig["factory.* settings<br/>instance-name, backoff tuning"]

    Env --> Take["gnomish take"]
    ProjectConfig --> Take
    FactoryConfig --> Take
```

1. **`.gnomish/config.yaml`** (lives in the target project repo, shared by every
   factory instance) gets a `tracker` section:

   ```yaml
   tracker:
     type: github
     abort-threshold: 3               # optional, defaults to 3
     heartbeat-interval: 5m           # optional, defaults to 5m
     heartbeat-ttl-multiplier: 3      # optional, ≥ 3, defaults to 3
     github:
       api-url: https://api.github.com
       repo: acme/widgets
       # labels: entirely optional — see the label dictionary below
   ```

   `type`, `abort-threshold`, and the two `heartbeat-*` keys are the only keys
   the core loader understands; everything under `github:` is validated by the
   GitHub adapter itself. An absent `tracker` section is valid — `take` is
   simply unavailable and `run` is unaffected.

   **Who may name the tracker's host.** This file is the target repository's,
   written by whoever commits to it, while the tracker's token is yours — so an
   `api-url` written here is a *request*, and the factory calls it only when your
   operator files grant the host. `https://api.github.com` needs no grant (a
   GitHub token is for GitHub). A GitHub Enterprise or Gitea host needs one of
   two grants, and without either the load stops at `tracker.github.api-url`
   naming both:

   - an entry in your project file's egress block, `factory.egress.in-process`
     (see [the egress block](#setting-up-a-project)) — an exact host, a
     wildcard, or a class word such as `private` for a host on your network (a
     host granted only by a class word is judged when it is first called, on the
     addresses it resolves to); or
   - a named connection profile, referenced from here as `connection: <name>`,
     whose `api-url` names the host (or whose `egress` list does):

     ```yaml
     # ~/.gnomish/projects/<name>/project.yaml
     factory:
       connections:
         ghe:
           api-url: https://ghe.example.com/api/v3
     ```

   An inline `api-url` naming the same host as a profile, with no `connection:`
   reference, is still the repository's request. A URL written here is `https`
   only: plain `http` is accepted for a loopback host granted by the `loopback`
   class word (a local test platform) and nowhere else, so a commit cannot move
   your token to cleartext. Every call — and every redirect it follows — is
   judged against the same grants at connect: a redirect to a host nobody
   granted, or into a blocked address class, is refused before the connection.
   A refused tracker call is a configuration fault, not an outage: under
   `serve` it opens the `EGRESS` condition (below, and
   [operator-guide-serve.md](operator-guide-serve.md#daemon-conditions-the-remote-outage-gate-and-the-operator-preconditions-ux6-ux4)),
   `take` and `run` exit 8, and nothing retries it.

   The two heartbeat keys are **protocol constants shared by every instance** of
   the project — they live only in this file, never in anything the gnome can
   write:

   - **`heartbeat-interval`** (a duration, default `5m`) — how often a live
     instance re-beats every `Working` claim it holds, so other instances can
     tell the holder process is still alive.
   - **`heartbeat-ttl-multiplier`** (an integer ≥ 3, default `3`) — how many
     beat intervals an unbeaten claim survives before it is considered dead and
     reaped. The time-to-live is `multiplier × interval`, so the defaults give a
     **15-minute TTL**. Pinning it to a multiple of the interval makes an
     inconsistent beat/TTL pair impossible to express.

   **The beat interval is your throughput knob (mind the shared write budget).**
   Each held `Working` task costs one tracker write per beat — 12 writes/hour
   per task at the `5m` default — and every instance shares the *same* token's
   write budget (GitHub's secondary limit is roughly 500 writes/hour). So
   `beat interval × number of concurrent working tasks` is what bounds how many
   tasks you can run at once before that shared budget, not compute, is the
   constraint. Shortening the interval buys faster stale-claim recovery at the
   cost of spending more of that budget per task; lengthening it frees budget
   for more concurrency at the cost of a longer TTL before a dead instance's
   task comes back.

2. **`GNOMISH_GITHUB_TOKEN`** is a secret on the machine running the factory —
   a file in the project's or the host's secrets folder, or an environment
   variable (see [Setting up a project](#setting-up-a-project)) — never in
   yaml, never visible to the gnome. Give it a
   personal access token (or GitHub App token) with issue read/write and label
   write access on the target repo. If it's missing or blank, `take` fails
   fast at startup with a named error, before any task is touched.

   A stage's GitHub Actions `external` check (add-external-check-github-actions)
   uses a separate token, **`GNOMISH_GITHUB_ACTIONS_TOKEN`**, scoped read-only:
   `actions: read` on a fine-grained PAT, or a classic token's `repo` scope used
   read-only — enough to list workflow runs and fetch job logs, nothing more.
   Keep it separate from `GNOMISH_GITHUB_TOKEN` so a leaked CI-check credential
   can't write to the tracker. See
   [`docs/operator-guide-github-actions-check.md`](operator-guide-github-actions-check.md)
   for the full operator write-up (base URL config — including what isn't
   wired yet, CI hygiene for the residual gnome-modified-workflow threat, and
   the `timeout-class` trade-off).

   A `deliver` stage that opens the pull request with `gh` needs a third token,
   **`GH_TOKEN`**, which the gnome's process reads. Do not reuse
   `GNOMISH_GITHUB_TOKEN` for it: give it a fine-grained token on the target
   repo with **contents: read and write** and **pull requests: read and write**,
   nothing more, and pass it into the stage's environment by listing it under
   `factory.sandbox.env-passthrough` in the project file (see
   [`operator-guide-sandbox.md`](operator-guide-sandbox.md#environment-passthrough)).
   Every process of the stage can read a passed-through variable, so this token
   is scoped as if the gnome held it — which it does.
   <!-- implements FR9 of fix-operator-blockers -->

3. **`factory.*` settings** are per-instance/installation tuning, set in the
   host file, the project file or on the command line (`--key=value`), like
   every other `factory.*` key (see [Setting up a project](#setting-up-a-project)):

   | Property                             | Default   | Meaning                                                                                                                                                                                                                    |
   |--------------------------------------|-----------|----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
   | `factory.instance-name`              | `default` | names this instance within its project: its log file, its serve folder, and — after the project name — its identity (`<project>-<instance>-<suffix>`), which shows up in public issue comments, so keep both non-sensitive |
   | `factory.tracker.abort-backoff-base` | `2m`      | base delay before a task that just aborted becomes eligible again for bare `take`                                                                                                                                          |
   | `factory.tracker.abort-backoff-cap`  | `1h`      | ceiling on the exponential backoff                                                                                                                                                                                         |
   | `factory.provider-accounts.<executor>` | `default` | the **provider account** the named executor runs under (`factory.provider-accounts.claude: team-a`); factories with the same account for an executor share its **provider conditions**, factories with another account are not held by them. The key must name a built-in executor or one the pipeline declares, and the value is a letter or digit followed by up to 127 letters, digits or `. _ @ + -` (`[A-Za-z0-9][A-Za-z0-9._@+-]{0,127}`); anything else is refused at startup as a pipeline load failure, every problem listed (`take` and `run` exit 3). Never put a credential or anything derived from one here: the account is written into public condition tasks. See [Provider Holds and Condition Tasks](#provider-holds-and-condition-tasks) |

## Handing Off a Task

Put the `gnomish:ready` label on an issue and run `gnomish take` (bare, for a
queue-draining cron) or `gnomish take <ref>` (explicit, naming that issue). The
factory claims it, works it through the pipeline, and either delivers it or
escalates — no other factory-side command is needed to start, answer, or revoke
a task.

Labels are provisioned automatically: at startup the GitHub adapter creates any
of its five labels that don't yet exist on the repo, with their default color
and an operator-hint description. This doubles as a smoke test of the binding —
if the token can't write to the configured repo (a common symptom after cloning
or forking without updating config), startup fails immediately with an error
naming the repo, instead of failing silently mid-task later. Once a label
exists, the factory never recolors it — repaint it however you like.

## Label Dictionary

| Label                 | Default color   | Meaning                                                 | Who moves it here                                                      |
|-----------------------|-----------------|---------------------------------------------------------|------------------------------------------------------------------------|
| `gnomish:ready`       | green `2ea44f`  | queued for the factory                                  | human (hand-off), or the factory itself (abort recovery, human return, provider hold) |
| `gnomish:working`     | blue `1f6feb`   | claimed and in progress                                 | factory only                                                           |
| `gnomish:needs-human` | red `d73a4a`    | parked — a decision, checkpoint, or infra fix is needed | factory only                                                           |
| `gnomish:delivered`   | purple `8250df` | done; review the branch                                 | factory only                                                           |
| `gnomish:condition`   | yellow `fbca04` | a **condition task**: a provider limit holding work, not a task; close the issue to end the hold | factory only (it creates the issue wearing it)                         |

The first four labels are mutually exclusive — the factory always adds one and removes another
in the same transition, never replacing the whole label set, so any other
labels you use for your own triage are left untouched. Coordination facts
(who holds the claim, abort history, acknowledgements) never live in labels —
they're in structural comments on the issue thread, which is also how the
factory recognizes a human moving `gnomish:needs-human` back to `gnomish:ready`
as "task returned to work."

The fifth label marks an issue the factory opened itself to record a
**provider hold** — a condition task (see
[Provider Holds and Condition Tasks](#provider-holds-and-condition-tasks)). It
is never a task: no listing reports it, no claim takes it, and `take <ref>`
naming one refuses with exit 15. A condition task that has called a human
wears `gnomish:needs-human` beside `gnomish:condition`, so your usual
"needs a human" filter shows it; it still counts against no WIP limit and is
never reaped. Its return path is not a label move: you **close** the issue.

A task a provider hold stopped is not parked: it goes back to
`gnomish:ready` with a note naming the condition that holds it, and needs no
decision and no label move from you — it is taken again when the hold ends
(see [Ending a hold](#ending-a-hold)).

Configured names/colors override these defaults per logical state under
`tracker.github.labels.{ready,working,needs-human,delivered,condition}`, each an object
with `name` and `color` (6-digit hex, no `#`).

## Escalation, Decision, and Acknowledgement Flow

The factory never waits in-band for an answer. An escalation parks the task and
exits the run immediately — identically whether a terminal is attached —
leaving a report comment that says what's blocked and how to unblock it.

```mermaid
sequenceDiagram
    participant F as Factory
    participant Gh as GitHub issue
    participant H as Human

    F->>Gh: label -> needs-human<br/>report comment (the question)
    H->>Gh: reply comment (the decision)
    H->>Gh: label -> ready
    F->>Gh: take claims the ready task
    F->>Gh: "acting on decision: <text>" ack comment
    F->>F: resumes from the branch state
```

The reply the factory acts on is always visible as an "acting on decision" ack
comment, posted before the factory does anything else — that ack is also what
anchors the next round of decision collection, so replying twice without an ack
in between just means both replies are picked up together. A comment counts as a
reply only when it was posted after the factory parked the task: after the first
park since its last acknowledgement, or after the first park of the task. What
you wrote on the issue earlier, or while the task was running, is not taken as an
answer, so write it again after the park when the factory should act on it. If you move a
parked task back to `ready` without replying, and the parked reason was a
pending question, the factory parks it again restating the question rather
than guessing.

The report comment of an escalation park — and of the re-park that restates an unanswered
question — is the question (or the reason the stage stopped), then the task's decisions, then the
return path. The decisions are the same `Decisions:` block the finish and checkpoint reports
print: each one numbered (the number a `Supersedes: #<n>` line names), with its author and stage,
its text fenced as machine output. A task with no decision has no such block. So a decision whose
advisory note the tracker refused is still in front of you when you are asked to act:

```text
The gnome asked:
Which approach?
Options:
A
B

Decisions:
  - #1 (by claude@built-in) [stage: plan]
    Untrusted machine output:
    ~~~~
    use postgres
    ~~~~
  - #2 (by tracker) [stage: build]
    Untrusted machine output:
    ~~~~
    keep the schema
    ~~~~

Reply in the tracker and move the task back to ready to continue.
```

The last line says whether a reply is required. A question ends as above, and so does a
[stopped transition](operator-guide-transitions.md#what-stops-a-loop). A task parked on a
spent attempt limit or a spent budget ends with "Move the task back to ready to continue. A reply
in the tracker is optional and is recorded as a decision.": moving it back is enough, and a
reply, when you write one, reaches the gnome as a decision.

A tracker refuses a comment over its length limit on every retry, so no text the factory
publishes is longer than the **comment budget** (28,000 characters, under Jira Cloud's 32,767).
A report or a park comment that would be longer is shortened in a fixed order: the round list of
a finish or checkpoint report collapses first (its oldest rounds by their summary line, then
counted on one line naming `gnomish usage`); then the report's repeat of the last decision keeps
its head line; then the decision list keeps its newest records under one line —
``(N decisions not listed here; `gnomish status` lists every decision)`` — with the kept records'
numbers unchanged; then the newest decision's text is cut head and tail. The question and its
options are never shortened this way. Should a text still be over the budget — a question longer
than the budget itself, or any other publication — it is posted with its head and its tail kept
around one line `… [N characters omitted] …`, and the factory logs one `[GF204]` warning naming
the tracker operation, the task and the lengths. `gnomish status` always shows the whole task.

The parks that report a condition of the factory rather than ask about the task — an abort, a
law that cannot be read, a base that cannot be resolved, a quarantined branch — carry no
decisions; the task reaches an escalation park, a checkpoint or a finish afterwards, and that
report lists them.

Every escalation report names its own return path: reply and move to ready if
a question is open; just move to ready if the fix was environmental (a
`needs-human` from an infrastructure problem, or a manual pipeline checkpoint) —
the human return itself is read as confirmation. A bare return of an escalation
without a question (an exhausted attempt limit, an infrastructure park) resets
the stage's attempts and clears the recorded outcome in one branch commit
(`gnomish: task resumed`) before any round runs, so a run killed after that
point does not grant a second fresh attempt budget to the next claim.

### Advisory notes: an arbiter's decision

When a stage declares an arbiter and the arbiter decides a gnome's question, the task is not
parked: the decision is committed to the task branch and the next round starts at once, or the task
moves on when the arbiter chose
[an option the pipeline added](operator-guide-arbiter.md#options-the-pipeline-adds). The
factory announces each such decision with one comment on the task, the **advisory note**:

```text
**Advisory decision #3** — decided by the arbiter; the stage continues without waiting.

- Author: claude@built-in
- Stage: plan
- Scope: task (every later round of the task)
- Decision commit: `<the commit that recorded it>`
- Question: <the gnome's question>

The decision and its rationale:
<the chosen option and the arbiter's reasoning, fenced as machine output>

To overrule it, park the task and reply with this as the reply's first line, followed by your decision:
Supersedes: #3
```

`#3` is the decision's number, its position in the task's decision list (the same number
`gnomish status` prints). The question, the chosen option and the rationale are model output, so
they are shown as inert text — controls removed, mentions and issue references broken — and the
chosen option with its rationale sits in a fenced block labeled as machine output.

The note informs; it does not wait. To veto, use the existing escalation flow: park the task and
reply with the `Supersedes: #<n>` line the note prints (next section). No new tracker status
exists for an advisory decision.

If the factory dies between the decision commit and the note, the next pickup posts the note
before it runs a round. The tracker offers no read of comments to check against, so a kill after
the note and before the next round's commit can leave the same note twice; both name the same
decision commit and number, so they describe one decision. A note that cannot be posted (the
tracker refuses it, or the branch cannot be read) logs one `[GF203]` warning naming the task and
the decision's number (when the branch could be read), and the work continues; the decision is
still on the branch, where `gnomish status` shows it, and the next report the task posts to the
tracker lists it (below).
`gnomish run` has no tracker and posts no note: its operator is at the terminal, where the
consult's log line and `gnomish status` show the decision.

A decision's author tells who made it. A human's reply is recorded under one of two reserved
names: `tracker` for a reply posted on the tracker and picked up by `take` or `serve`, `operator`
for a `gnomish run --resume --decision`. An arbiter's decision carries its executor's registry
name. A decision is the arbiter's when its author is present and is neither reserved name, so a
human's decision is never announced as an arbiter's, and an arbiter renamed between its decision
and a pickup keeps its note. For the same reason `.gnomish/config.yaml` cannot declare an executor
named `tracker` or `operator`: law load fails with a located error at `executors.<name>` naming
the reserved name.

### Overruling an earlier decision: `Supersedes: #<n>`

A reply may overrule a decision the task already records — typically an
arbiter's advisory decision — by opening with exactly one line naming it:

```text
Supersedes: #3
Keep the postgres schema; the sqlite one cannot hold the audit table.
```

`<n>` is the decision's number: its position in the task's decision list,
counted from one. `gnomish status` prints it at the head of each decision
(`#1`, `#2`, …), the decision's text indented under that line, and marks a
decision a later one overrules with that record's number
(`#3 (superseded by #4) …`); when several later decisions
overrule the same one, the mark names the earliest of them. The reply is
recorded as a new decision that supersedes record `n`, its body the whole
reply, line included; later rounds are briefed with it and no longer with
record `n`, which stays on the branch. The line must be the reply's first
non-blank line, spelled exactly so — capital `S`, one space, `#`, a number
without a leading zero; blanks before or after it are ignored. A reply whose
first non-blank line does not begin with the word `supersedes` is an ordinary
decision, read as before. A line that begins
with the word in any letter case but is not that line — `Supersedes:#3`,
`supersedes: #3`, `Supersedes: #03`, text after the number, or a number that names no
decision the task records (`Supersedes: #7` on a task with three) — is recorded
as an ordinary decision and logs one `[GF202]` warning naming the task and the
line, so a mistyped veto is seen. The same line works in
`gnomish run --resume --decision`.

### Answering with edits: `gnomish admit`

Some answers are not text: the task needs a file changed — a missing fixture, a wrong
configuration value, a hint in the code. You make that change as commits on the task branch,
and the factory has to be told that you wrote them. While a task awaits a human, no factory
writer moves its branch without its factory register (`refs/gnomish-factory/<task>`), so any
commit above the register is someone else's by the factory's own record — a **foreign range**.
The next pickup will not continue over a foreign range until you admit it. Three steps, in
this order, before you return the task to work:

1. **Commit** your edits on the task branch, in a clone of your own
   (`git checkout -b fix origin/gnomish/<task>`, edit, `git commit`).
2. **Push** onto the task branch at origin (`git push origin HEAD:refs/heads/gnomish/<task>`).
3. **Admit** them: `gnomish admit --dir=<clone> <task>`, where `<clone>` is the registered
   clone the factory works in.

Then reply with the decision, if the park comment asks for one, and move the task back to ready.

`gnomish admit` reconciles with origin as a resume of the task does — through the task's
worktree when the clone has one, through the clone's refs otherwise — reads the branch, and
judges the range as it judges a gnome's commits: one parent each, no `gnomish: ` subject, and
no change under `.gnomish-task/` except its `decisions/` folder. A clean range is closed by
one commit the factory writes on the tip, `gnomish: task admitted`, with the tip's own tree
(no file changes) and a trailer `Gnomish-Admitted-Range: <register>..<tip>` naming what you
vouched for; the branch and the register move to it together and are pushed to origin as one
atomic push. The task's record is untouched, so the task is still parked exactly as it was.
The command holds no claim; it is safe beside a running `take` or `serve` — the two meet only
at the ref update, and whichever comes second reads the branch again.

A worked example: the task `manual-20261203-133838-4k` escalated because its stage's check
wants a file `widget.txt` the stage never writes; the operator adds it, admits it, and resumes
(the output below is a real run).

```console
$ git clone -q git@example.com:acme/widgets.git op && cd op
$ git checkout -q -b fix origin/gnomish/manual-20261203-133838-4k
$ echo widget > widget.txt && git add widget.txt
$ git commit -q -m "Add the widget file the check expects"
$ git push -q origin HEAD:refs/heads/gnomish/manual-20261203-133838-4k
$ gnomish admit --dir=/work/widgets manual-20261203-133838-4k
admitted task manual-20261203-133838-4k: the range 952f269f33fcbb80ef46d97a6155212ca426fde6..193c4d483157f834ad0acaa0fe937fbe5d78d41c is closed by the factory's commit f1ca6e7e4f6201614dd8a09081b0d9f7e7355830, written to the branch and the register together; origin holds the pair
$ echo $?
0
$ git -C /work/widgets log -3 --format='%h %s%n%(trailers)' gnomish/manual-20261203-133838-4k
f1ca6e7 gnomish: task admitted
Gnomish-Admitted-Range: 952f269f33fcbb80ef46d97a6155212ca426fde6..193c4d483157f834ad0acaa0fe937fbe5d78d41c
193c4d4 Add the widget file the check expects

952f269 gnomish: task escalated

$ gnomish admit --dir=/work/widgets manual-20261203-133838-4k
no admission for task manual-20261203-133838-4k: it awaits a human (Parked) with nothing above its factory register f1ca6e7e4f6201614dd8a09081b0d9f7e7355830; origin holds the pair
$ echo $?
15
```

Run again, the command finds nothing left to admit and writes nothing (exit 15). The task is
then returned to work as usual: here `gnomish run --dir=/work/widgets --resume=manual-20261203-133838-4k`
continued over the admission and completed (exit 0); for a tracker task, move it back to ready.

**Each refusal and its fix.** A refusal prints one line, moves nothing, and exits 15:

| The line says                                                     | What it means and the fix                                                                                                                                                                                                                                                                                         |
|-------------------------------------------------------------------|---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| `it awaits a human (Parked) with nothing above its factory register <commit>` | No foreign range: nothing was pushed, or the range is already admitted. The line ends with whether origin holds the branch and its register; running the command again after a lost push delivers it. Nothing to fix.                                                                                    |
| `its run was aborted (Aborted) with nothing above its factory register <commit>` | The same for a task whose last pickup was aborted: nothing was pushed above the register, and the factory retries the task itself. Nothing to fix. |
| `it awaits no human — its branch classifies as <shape>`           | The task is not waiting for a human at its registered commit: a round is open, it was answered, or it is delivered. An admission is not the way through; a push onto an open round is judged by content at the next closing commit. A task parked by the abort fuse or by a quarantine while its registered commit records an open round is in this case too. |
| `commit <id> has a second parent (history was merged in)`         | A merge commit — a pull request's "update branch" makes one. Remove the range from origin's branch with the command the line prints (`git push --atomic --force-with-lease=gnomish/<task>:<tip> origin <register>:refs/heads/gnomish/<task> <register>:refs/gnomish-factory/<task>`, which puts the branch and the register on the registered commit together), then push your edits again as ordinary commits on top of the register and admit again.                                     |
| `commit <id> carries a service subject the factory did not write` | A commit whose subject starts `gnomish: `. Remove the range the same way, and reword the commit.                                                                                                                                                                                                                    |
| `.gnomish-task/ was modified by the gnome: <id> <path>`           | A commit changed a factory-owned file outside `.gnomish-task/decisions/`. Remove the range the same way and leave the task record to the factory; an answer goes in the reply, not in `task.json`.                                                                                                                  |

A `gnomish admit` whose admission landed in the clone but whose push to origin did not land
exits 16 and says so; nothing is forced. Run it again: it writes no second commit and pushes the
pair. Exit 6 means no `gnomish/<task>` branch exists anywhere; exit 5 means the clone's branch
and origin's diverged, which the command, holding no claim, does not resolve — the same exit
`gnomish run --resume` gives.

**A forgotten admission.** If the task is returned to work with the commits pushed and not
admitted, the pickup reconciles with origin, reads the branch again, and parks the task for a
human (`needs-human`, `take` exit 13) before any round or branch write. The park report says:

```text
Branch quarantined: the task branch for <task> classifies as a foreign range: commits up to
<tip> above the factory register <register>, which awaits a human, were not written by the
factory — `gnomish admit <task>` admits them, or remove them from origin's branch, ...
Next: review the commits above the factory register on origin's branch. To keep them, run
`gnomish admit <task>` before returning the task to the ready state; otherwise remove them from
origin's branch and return the task.
```

No abort is counted, and your reply is not consumed — no "acting on decision" ack is posted —
so after `gnomish admit` and another return to ready it is picked up as written. Returning the
task again without an admission parks it again the same way. `gnomish status <task>` shows the
same diagnosis beforehand. `gnomish run --resume` stops on the same branch with exit 9.

**A range removed at origin.** If you remove the commits from origin's branch instead of
admitting them, a container-mode clone follows origin back on its next pickup. Two cases keep
a range in the clone: a host worktree whose branch holds commits origin does not (they may be
your own unpushed work — the pickup parks it as a foreign range), and a commit that breaks the
range rule on the branch of a task whose round a kill left open, which a clone adopted before
you removed it at origin (the pickup parks with the boundary violation). In both, delete the
clone's local task branch — `git -C <clone> branch -D gnomish/<task>`, after
`git -C <clone> worktree remove <worktree>` if a worktree has it checked out — and the next
pickup takes origin's line.

### Manual checkpoints: awaiting approval

A stage marked `manual` that passes stops the task **at** that stage: the
round commit that records the passing round also records the position
*awaiting approval*, and nothing moves the task past it except an approval.
The checkpoint park report on the issue carries the task's status, where the
stage line reads `Stage: awaiting approval after '<stage>'`, then the branch
and these lines:

```
Stage '<stage>' passed. Awaiting approval.
Review the work, then move the task back to ready to continue. A reply in the tracker is optional and is recorded as a decision.
```

When the stage has rules that take a signal from a human, the report lists the `Signal:` lines a
reply may open with between those two lines.

Under the stage line the report names the current visit of the stage. A task that was sent to a stage
by a signal also shows its transitions against their limits, and a gate that waits with a signal shows
the signal and the stage your approval leads to:

```
Task: PROJ-1 — Fix the widget
Stage: awaiting approval after 'review'
Visit: 6 (opened advanced)
Transitions since the last human act:
  review/changes-needed: 2 of 5
  task: 2 of 15
  lifetime: 2
Pending signal: changes-needed (from the stage); an approval leads to fix-code
```

The limits and the stage are those of the pipeline the reporting run used, so the report names no law
commit. The finish report of a task that took transitions carries the same `Transitions` block, where
`lifetime` counts every transition of the task and the other counts restart when a human acts. These
lines are kept when a long report is shortened to the comment budget. `gnomish status` prints the same
lines ([`operator-guide-inspect.md`](operator-guide-inspect.md)).

Moving the task back to `ready` **is** the approval. The next `take` (or
`serve` slot) that claims it — any instance, not only the one that paused it —
first lands one branch commit, `gnomish: task approved`, which moves the
position past the checkpoint stage and clears the recorded `paused` outcome,
and only then runs the following stage.

No reply is needed, and a comment older than the park is not taken for one. The
last reply posted since the factory last acknowledged one is recorded as a decision by the approval commit, whose subject is then
`gnomish: task resumed`, and is acknowledged before the next stage runs. When
its first line is `Signal: <name>` with a signal the stage's rules take from a
human, the task follows that rule. When its first line begins with the word
`signal` and gives no such signal, the checkpoint is not approved: nothing is
recorded, the task is parked as a checkpoint again, and the new report names
the line. Post a corrected reply before you move the task back to `ready`,
because a return without a new reply reads the same line again. The log carries
one `[GF228]` warning each time.

The pipeline may change while a checkpoint waits. When the rule of the pending
signal is gone, or the stage itself is, no approval can open the checkpoint: the
task is parked as an infrastructure problem, and the report names what is gone
and the `Signal:` lines a reply may still open with. A reply is read after this
report as after the checkpoint report. When its first line is one of those
signals, the task follows that rule and the lost one no longer matters. Any other
reply is neither recorded nor acknowledged while the pipeline stays as it is. It
waits in the tracker, and the first return after you fix the pipeline records it
as the approval. A mistyped `signal` line is reported as above, under the
infrastructure park reason, because a plain approval cannot succeed there. When
the stage itself is gone, no reply opens the checkpoint until the stage is back.

A run killed after the approval commit continues from the
approved position on the next claim; you are not asked to approve the same
checkpoint twice.

The gate does not depend on the park report. If the process died after the
stage passed but before the task was parked, the next claim finds the branch
awaiting approval, records the `paused` outcome, parks the task as a
checkpoint, and exits without running a stage — so the task is never
delivered past a checkpoint its pipeline asked for, even when the `manual`
stage is the last one. `gnomish status` shows the same
`awaiting approval after '<stage>'` line whether or not the park was recorded.

## The Decision Arbiter

A stage may name an arbiter, which decides a gnome's question under a rules file you write
instead of parking the task: an optional `decisions:` section of the stage's `stage.yaml`, with
the arbiter's `executor` block, a `rulesFile` under `.gnomish/`, a `maxDecisions` cap (default
3) and an optional `scope`. That section, at the task's law commit, is the one place that says
which executor arbitrates the stage, under which rules and with which cap; a stage without it
parks every question for a human, as before. How to configure it, how to write the rules, how a
veto reaches the task, what consults cost and the operator lines they write are in
[`operator-guide-arbiter.md`](operator-guide-arbiter.md). The advisory note and the
`Supersedes: #<n>` reply are described above.

## Transitions Between Stages

A pipeline may send a task to another stage than the next one: back to the author when a review
finds a defect, or to a side stage that corrects the plan. A stage, an arbiter or you give a named
signal, and a rule in the stage's `stage.yaml` says where the task goes. How to declare such rules,
the load errors with their fixes, the limits that stop a loop, the report of a stopped transition and
the `Signal:` line of a reply are in
[`operator-guide-transitions.md`](operator-guide-transitions.md).

## Finished Tasks Are Terminal

The lifecycle is one-way: `Ready` → `Working` → `Finished` (delivered, or
otherwise closed out by the pipeline), never back. There is no "reopen for
rework" path — if a delivered task needs further changes, open a new task or
bug that references it; the factory never resumes a finished one.

If a human moves a `gnomish:delivered` task back to `gnomish:ready` — by
relabeling it or reopening a closed issue — the factory does not treat that
as new work. It recognizes that the task's history already contains a finish
record and **declines** it instead of claiming it:

```mermaid
sequenceDiagram
    participant H as Human
    participant Gh as GitHub issue
    participant F as Factory

    H->>Gh: label -> ready (or reopen)
    F->>Gh: sees a finish record in the history
    F->>Gh: label -> delivered (status restored)
    F->>Gh: comment: task already finished, open a new task/bug
```

This happens within one poll cycle — both for `serve`'s feed and for bare
`take` — and it also applies to `gnomish take <ref>` run explicitly against
that issue: the CLI refuses with the same explanation instead of claiming
(see "Explicit mode" and the exit-code table below).

Don't confuse this with the escalation return path above: a task moved from
`gnomish:needs-human` back to `gnomish:ready` **is** genuinely resumable —
that's the "returned" case the factory prioritizes and continues from where
it parked. Declining only fires for a task whose history already contains a
*finish* record; a park record never triggers it.

### A finished task whose branch cleanup was cut short

Finishing a task is three steps: the outcome commit, the tracker finish, then
the cleanup commit that strips `.gnomish-task/` from the branch and disposes
the task's worktree or container. If the process dies after the tracker finish
but before the cleanup commit, the tracker already says finished while the
branch still carries its `.gnomish-task/` files. **No manual cleanup is
needed.** The next of these to touch the task finishes the job, without
claiming it:

- `gnomish take <ref>` naming the task — it still declines the finished task
  as above, and cleans the branch first;
- `gnomish run --resume=<task>` — see
  [`operator-guide-run.md`](operator-guide-run.md#resuming-a-task);
- a `serve` daemon's worktree janitor, which checks the clone's task branches
  for this state on every tick.

Each lands the cleanup commit, pushes it, and removes the worktree or
container, then reports the task as already done. If two instances clean the
same branch at once in one clone, one cleanup commit lands and the other
instance sees it and stands down without failing. Do not delete
`.gnomish-task/` or the worktree by hand.

This works from any clone, not only the one that ran the task, and whether or
not that clone holds the task branch as a local branch. A clone often holds a
finished task's branch only as a remote-tracking ref (`origin/gnomish/<task>`):
a `git clone`, your own `git fetch`, or an IDE's periodic background fetch
leaves it that way, and none of these brings the task's factory register
(`refs/gnomish-factory/<task>`). Each of the three paths above first fetches
the branch and its register together from origin, decides from what that
fetch delivered, and only then makes the branch local (one ref create that
can only add a branch, never move one) and lands the cleanup commit on it.

Two cases are left for you to look at:

- **A local branch without its register.** If you checked the task branch
  out in the factory clone yourself after a plain `git fetch`, the clone has
  the local branch but not its register, and the factory does not fetch for
  a local branch. The branch stays `Unregistered`: `gnomish status` lists it
  that way, and the janitor writes nothing to it but names every such branch
  in one WARN line per pass, `[GF165] worktree janitor: still
  without a factory register after the touchpoint read, left to the
  quarantine owner: ...`, with the reason beside each branch: `local head,
  not fetched`, or `tracking ref: origin delivered no register`. A branch
  whose fetch did not reach origin is passed over earlier and is not in
  this line.
- **Another clone delivered the cleanup first.** Two clones can clean the
  same finished task at about the same time. When the other clone's cleanup
  reaches origin first, this clone's own cleanup commit is refused by origin
  (one WARN, like every failed best-effort push) and stays behind on this
  clone's local branch, beside origin's delivered branch. Nothing deletes
  that local branch, by design: the clone keeps every finished task's local
  branch anyway, so this one costs the same single ref a cleanup the clone
  had won would cost. Every reader treats it as finished: the janitor sees
  a delivered branch and writes nothing, `take` reports the task as done and
  leaves the branch as it is, and no touchpoint pushes it again — a touchpoint of that task on this clone logs one
  `[GF026] origin reconciliation skipped` WARN saying origin's tip is not an
  ancestor of the local one, and goes on. A manual `gnomish run
  --resume=<task>` of that task on this clone refuses, because the local and
  origin branches have diverged (exit code 5, as for any diverged branch on a
  run without a claim). Nothing removes the branch, and nothing needs to: the
  task is finished and origin holds its delivered branch.

## Snapshot Behavior

At the moment a task is first claimed, the factory reads its id, title, and
body once and freezes them — into `TaskContext` for the running gnome and into
`task.json` on the task branch. Editing the issue body afterward, while the
task is `Working` or parked, has **no effect** on the task in flight: resume
never re-reads the issue, only new decision comments.

If you need to change the actual task content mid-flight, you have two levers,
neither of which is "edit the issue and hope":

- **A decision comment** — steer the *next* step without altering what the
  gnome already committed to solving.
- **Revoke and recreate** — close the issue (the factory salvages its work at
  the next round boundary and releases the claim) and open a fresh issue with
  the corrected body.

## Stuck `Working`: Three Ways Back

When an instance dies mid-task (process killed, machine lost), its claim stops
being beaten but the issue stays `gnomish:working`. Recovery has three modes,
and which ones apply depends on how you run the factory.

**1. Automatic reaping (whenever any instance is running).** Every `take` or
`serve` run starts a standing reaper thread at run start and stops it when the
run ends — independent of whether the instance holds a claim of its own, and
independent of the heartbeat thread that beats its own held claims. On every
tick the reaper lists the open tasks and checks each `Working` claim against
the TTL (multiplier × beat interval, 15 minutes by default). A claim whose
heartbeat has been silent for the TTL — measured on the observer's own clock,
so a fresh instance always grants a full grace period — is returned to
`gnomish:ready` automatically, with an audit marker in the thread naming the
dead holder. No human is involved. So a task stranded by a dead instance comes
back on its own as soon as *any* other instance — holding claims of its own or
not, including a `serve` daemon that just restarted with nothing claimed — has
been running long enough to observe that claim past the TTL. The reaper never
claims the task for itself — it just returns it to the queue for the next
`take`. The only thing that can prevent this is a run that ends before a full
TTL window elapses — a short-lived bare `take` may exit before it ever
observes a foreign claim go stale; see mode 3.

**2. Explicit confirmed takeover (any time, no waiting).** You don't have to
wait out the TTL for a visibly-stuck task. Run `gnomish take <ref>` on a
`Working` task and it shows who holds the claim and how stale the last beat is,
then asks you to confirm:

- On a terminal it prompts `[y/N]`.
- Headless (cron, CI, no TTY), pass `--takeover` to authorize it up front.

Confirming records the holder transition in the thread, removes the old claim,
then claims and resumes from the branch exactly like any other task. Declining
(or a headless run without `--takeover`) changes nothing and refuses, naming
the holder.

**3. The manual escape hatch (last resort, for runs too short to observe a
full TTL).** Mode 1 needs the reaping run to stay alive at least one TTL
window past the moment the foreign claim actually goes stale — every `take`
runs the standing reaper, but a one-shot cron `take` that claims a task, works
it, and exits can still end before that window has elapsed, especially if its
own task finishes quickly. In that case it never gets the chance to observe
the foreign claim cross the TTL, and the queue can sit with a stranded task
until some other run happens to stay up long enough. `serve --drain` closes
this gap for cron operation — see "Running Continuously" below — because the
daemon keeps its standing reaper alive for the whole run instead of one task's
round, so it reliably outlives the TTL and mode 1 covers the cron case too.
The manual flip is genuinely last-resort operation: reach for it only if you
are deliberately running bare one-shot `take` outside `serve` (e.g. a single
manual invocation) and a task is visibly stranded. If so: remove
`gnomish:working`, add `gnomish:ready` yourself. The task branch still holds
every committed round, so the next `take` (bare or explicit) picks up from the
last durable point, not from scratch. Do this only when you're sure the
claiming instance is actually gone — if you're wrong, the git
non-fast-forward fence still protects the branch: a stale instance that thaws
and tries to push is refused and aborts, so the worst case is a wasted round,
never corruption.

## Automatic Retry Budget and Quarantine

Everything the factory retries by itself spends from **one** per-task counter,
reconstructed from the tracker thread rather than kept in any instance's memory.
Two kinds of failure spend it:

- **crashed runs** — the take run died with an uncaught exception, or a round
  could not be persisted durably;
- **failed branch repairs** — the pickup found the task branch in a state that
  needed converging (a park whose tracker write never landed, a
  completed-but-uncleaned tip) and the repair itself failed.

Both trip the same threshold; the split exists so the park report can tell you
*which* kind keeps happening. Stage verification failures are a different count
entirely (the stage attempt limit) and never touch this one.

| Setting                              | Default | Meaning                                                                  |
|--------------------------------------|---------|--------------------------------------------------------------------------|
| `tracker.abort-threshold`            | `3`     | K: attempts, both categories together, before the task parks for a human |
| `factory.tracker.abort-backoff-base` | `2m`    | delay before an attempt-carrying task is offered to bare `take` again    |
| `factory.tracker.abort-backoff-cap`  | `1h`    | ceiling on that exponential backoff (`base × 2^(n-1)`)                   |

Below K, the task returns to `gnomish:ready` with an abort marker and waits out
its backoff. At K it parks `needs-human` (`infra`) with a report naming the
totals per category, the most recent cause and its category, and the time of the
previous attempt. A durably persisted round resets the counter to zero — real
progress ends the streak.

**Quarantine: the branch the factory will not retry.** Three branch states are
not retryable at all — unreadable content, an envelope version this factory does
not support, and a combination the branch contract does not recognize. Reading
such a branch a second time produces the same bytes, so the factory parks the
task on the **first** classification instead of burning K pickups to arrive at
the same place with the diagnosis buried under K aborts. The park report names
what was found (the offending file, and for a version mismatch the observed and
supported versions), states how many attempts the task had already consumed —
this quarantine spends none — and tells you what to do: fix or remove the file
on the task branch, then move the task back to `gnomish:ready`.

## Provider Holds and Condition Tasks

<!-- implements FR5–FR15, NFR-O1, NFR-O2, UX1–UX4 of add-subscription-limit-gate -->

A **provider hold** is what an executor reports when its model provider refuses work for the
whole account: a usage limit was reached (`quota`, usually with a reset time and sometimes for
one model family only), or the prepaid balance is gone (`credit`, with no reset time). The terms
are defined in [`docs/glossary.md`](../glossary.md); the decision behind this section is
[ADR 0023](../adr/0023-account-facts-in-the-tracker.md).

A hold is not a verdict on the task. When a round, a check or a consult meets one:

- the round is not recorded, no stage attempt and no decision budget is spent, nothing
  escalates, and no abort marker or backoff is charged to the task;
- the factory records the hold as a **condition task** in the tracker (or updates the open one
  for the same limit), then marks the task as held with a note, then releases the claim — in
  that order, so a kill at any point leaves a state the next pickup recognises;
- the task goes back to `gnomish:ready` with the note; it is not parked, and it resumes from its
  branch with the attempt number it had;
- `take` exits **17**; a `serve` slot frees and the daemon carries on under the hold.

```mermaid
sequenceDiagram
    participant S as Slot (account A)
    participant T as Tracker
    participant F as Another factory (account A)
    participant G as A factory on account B
    S->>S: round answers quota, until 15:00
    S->>T: record condition task (executor, A, until 15:00)
    S->>T: mark task as held, with the note
    S->>T: release claim
    F->>T: list conditions
    F->>F: in force for A: claim nothing
    G->>T: list conditions
    G->>G: not its account: take the held task first
```

The factory never sends a request to the provider to learn whether a hold has ended. The only
trial is real work, started when the record says the time has come.

### The condition task

A condition task is one issue per limit, labelled `gnomish:condition` (see the
[Label Dictionary](#label-dictionary)). It names one **provider condition**: an executor, the
**provider account** it runs under, and the models the limit covers — together the condition's
identity. Two limits of one account (a five-hour limit on every model and a weekly one on one
model family) are two condition tasks. The title names the executor, the account, the reason,
the models and the reset time, in the operator's time zone of the factory that recorded it and in
UTC:

```
Provider hold: executor 'claude', account 'default', quota on every model, until 2027-01-15 11:00:00 Europe/Moscow (2027-01-15 08:00:00 UTC)
```

The body opens with a hidden one-line record the factory reads back, then says when the hold
ends by itself, how to end it now, the strike count, and which setting names the account. The
record carries no credential and nothing derived from one; it is untrusted text to the factory,
which can only make it hold work, never grant any. An issue whose record cannot be read holds
nothing and is reported once (`[GF213]`).

A condition is **in force** for a factory while all of these hold:

- the condition task is open;
- its executor is one the factory's pipeline declares, and its account is the factory's account
  for that executor (`factory.provider-accounts.<executor>`, `default` when unset — see the
  configuration table above);
- its reset time plus a 60-second margin is still in the future, or it has no reset time, or it
  has called a human.

A condition that is in force holds work in two ways:

- **It stops claims** when it covers every model: `serve` and bare `take` claim nothing. Bare
  `take` exits 0 with one INFO line naming the condition — the clean cron no-op.
- **It stops rounds** it covers, whatever its models: before every round, check and consult the
  factory reads the open conditions, and a round whose executor, account and configured model a
  condition covers is not started. The run ends as for a hold, with nothing recorded against the
  condition (the provider was not asked). A round whose model is not configured is covered only
  by an all-model condition. Stages on other models or other executors keep running.

A ready task marked as held is skipped by every factory its condition holds. For any other
factory — another account, or the same account once the condition is no longer in force — it is
an ordinary returned task, taken ahead of fresh work.

`gnomish board` shows a held task with its condition and reset time; see
[The Three Columns](#the-three-columns).

### Ending a hold

A hold ends in one of three ways:

1. **By time.** Once the reset time (plus the margin) has passed, the condition stays open but
   stops holding. The first round it covers decides: a round that completes closes the condition
   task; the same hold met again replaces the reset time and adds a **strike**. At three strikes
   with no success between, the condition **calls a human** — its issue gains
   `gnomish:needs-human` — and holds until a human closes it. A credit hold, which has no reset
   time, holds until a human closes it from the start.
2. **By a human.** Close the condition task. That is the whole action: every factory of the
   account sees it on its next read, and every task it held continues. Close **every** open
   condition task of the same executor, account and models — two factories that met the hold at
   the same moment may each have recorded one, and the hold lasts while any of them is open. The
   body of each condition task, the note on each held task and the daemon's `[GF212]` line name
   them all. Do this after you reset the limit by hand or top up an API key.
3. **By an explicit `take <ref>`.** Naming the task is your statement that the hold is over:
   `take <ref>` consults no condition and starts its rounds. A covered round that completes and
   reports its usage closes the condition for every task it held; a round that meets the hold
   again updates the condition and exits 17.

```mermaid
stateDiagram-v2
    direction LR
    InForce: in force (before its time)
    Due: open, its time has come
    CalledHuman: called a human
    [*] --> InForce: a round meets a hold
    InForce --> Due: reset time + 60 s passes
    Due --> InForce: same hold met again (one strike)
    Due --> CalledHuman: third strike
    Due --> [*]: a covered round completes
    InForce --> [*]: a human closes it, or take ref completes a round
    CalledHuman --> [*]: a human closes it
```

### `run`, and the account setting

`gnomish run` has no tracker: a hold ends it with exit 17 and one line naming the account, the
executor, the reason, the models and the reset time in your time zone and in UTC; no condition is
recorded and no stage attempt is burned. In git mode the branch keeps every round recorded
before the hold, so `gnomish run --resume=<task>` continues from there once the limit has reset.

Two factories that use one provider account must say so with the same
`factory.provider-accounts.<executor>` value, or they will not see each other's holds; two
factories on different accounts must use different values, or a hold of one stops the other.

### Operator events

| Code      | Level | When                                                                                                       |
|-----------|-------|------------------------------------------------------------------------------------------------------------|
| `[GF205]` | ERROR | A claimed run met a hold and the release of its claim failed; the reaper returns the task once the claim is stale. |
| `[GF206]` | WARN  | `take` ends on a hold: the account, executor, reason and reset time; exit 17.                              |
| `[GF207]` | WARN  | `run` ends on a hold: the same facts; no condition is recorded; exit 17.                                   |
| `[GF208]` | ERROR | The condition could not be recorded, so the task was not marked; the claim is still released, and the next round of the task meets the hold and records it. |
| `[GF209]` | ERROR | The condition was recorded but the held note could not be written on the task; the condition holds it all the same. |
| `[GF210]` | WARN  | The conditions could not be read before a round, so the round was started; a hold it meets is recorded as usual. |
| `[GF211]` | WARN  | A round proved the provider answers, but a condition task could not be closed; it holds nothing once its time has come, and the next proving round closes it. |
| `[GF212]` | WARN  | `serve`: a provider condition first holds the daemon, naming every condition and every condition task to close. Written again when the set of holding conditions changes. |
| `[GF213]` | WARN  | An open condition task's record cannot be read; it holds nothing. Once per condition task per instance.    |
| `[GF214]` | WARN  | `serve`: the periodic reminder while the same conditions keep holding the daemon, with the count of feed reads. |

When no condition holds a daemon any longer, it writes one INFO line naming how long it was held.

## Running Continuously: serve, Batch, and Drain

<!-- implements NFR-P2, UX1, UX2, UX4 of add-factory-serve -->

Bare `take` and explicit `take <ref>` work one task and exit. Two more run
modes — `gnomish serve` (a long-lived feeding daemon) and batch
`take <ref> <ref> ...` — turn that into an autonomous factory, with drain
mode as the recommended cron path. See
[`docs/operator-guide-serve.md`](operator-guide-serve.md) for the full
command reference, lifecycle (SIGTERM/drain), feed states and the WIP-limit
message, instance knobs vs. protocol constants, the write-budget coupling,
and the WIP method boundary.

## The `board` Command: Tracker as a Kanban View

<!-- implements UX1, G3 of add-board-command -->

`gnomish board` renders the tracker as a three-column read-only board — the
operator's mental model made literal: **Ready** (the queue), **Working** (who
holds what), **AwaitingHuman** (what is parked for you). It reads the tracker
and nothing else: no task branches, no daemon files, no `serve` instance
required, so it works identically whether a daemon is running or not. Like
`gnomish status`, it prints text by default and a stable JSON document under
`--json`; both are projections of one model, so nothing is text-only or
JSON-only.

> **Not the same "board" as the GitHub Projects mirror below.** `gnomish
> board` is this local CLI view (tracker → text/JSON, read-only). The
> "[Projects v2 Boards: Display Only](#projects-v2-boards-display-only)"
> section that follows is about a *GitHub Projects* board and the
> `board-bridge.yml` workflow that mirrors a project column into the
> `gnomish:ready` label — a different thing, running in the other direction
> (board UI → label). The CLI is always written out as "`gnomish board`".

The command issues exactly three tracker reads — one `listReady`, one
`listOpen`, one `listConditions` (the open provider conditions a held task is
judged by, read once whatever the queue holds) — and no per-row fetch, and it
never writes (no claim, park, comment, or marker); it needs
only the tracker credentials already configured for `take`/`serve`, resolved
from the `--dir` config root.

```mermaid
flowchart LR
    LR["listReady<br/>(queue order)"] --> B["board model<br/>(3 columns)"]
    LO["listOpen<br/>(Working + parked)"] --> B
    LC["listConditions<br/>(open conditions)"] --> B
    B --> T["text (default)"]
    B --> J["--json"]
```

### The Three Columns

| Column            | Source                      | Row shows                                                |
|-------------------|-----------------------------|----------------------------------------------------------|
| **Ready**         | `listReady`, queue order    | id, title, returned/fresh mark, eligibility annotation   |
| **Working**       | `listOpen`, `Working` state | id, title, holder, claim freshness (age or unknown)      |
| **AwaitingHuman** | `listOpen`, parked          | id, title, park reason (escalation / infra / checkpoint) |

A representative run (text mode):

```
Ready (5 queued, 1 eligible, 1 in backoff, 1 finished, 1 WIP-held, 1 held) [truncated: showing first 5 only]
  github:g/r#1 - Fix flaky OrderServiceSpec — in backoff until 2026-08-05T09:01:00Z
  github:g/r#2 - Old reopened task — finished
  github:g/r#5 - Port the retry module (returned) — held by claude under account team-a (opus) until 2026-08-05T13:00:00Z
  github:g/r#3 - Add new feature flag — WIP-held
  github:g/r#4 - Returned after park (returned)
Working (2)
  github:g/w#1 - Refactor retry module (holder=factory-a-1b2c, updated 3m ago)
  github:g/w#2 - Update operator docs (holder=factory-b-9f00, freshness unknown)
AwaitingHuman (3)
  github:h/1 - Needs operator decision (reason=escalation)
  github:h/2 - Environment broken (reason=infra)
  github:h/3 - Checkpoint pause (reason=checkpoint)
```

### Ready Eligibility and the Summary Line

A task can sit in `gnomish:ready` yet the daemon still won't claim it — this
is the log-archaeology the board exists to remove. The Ready column names why,
in the feed's own precedence order, and each queued task counts under exactly
one reason:

- **in backoff until `<instant>`** — the task aborted recently and is inside
  its exponential backoff window. The deadline is *materialized* (computed
  from the task's abort facts by the same core policy the feed uses, so the
  board cannot disagree with the daemon).
- **finished** — the task carries a finish record (terminal, or reopened after
  delivery); the feed defensively drops it, so the eligible count does too.
  See "[Finished Tasks Are Terminal](#finished-tasks-are-terminal)".
- **held by `<executor>` under account `<account>` (`<models>`) until
  `<instant>`** — the task was claimed, met a provider limit and was released,
  and the provider condition its held fact names is still open and in force
  for this factory. The annotation names the condition's executor, account
  and model scope (`every model`, or the model families it covers, e.g.
  `(opus)`) and its reset instant, written like a backoff deadline (UTC). A
  condition with no reset instant — one that called a human — reads `until a
  human closes its condition task`. The board asks the same held-task
  predicate the feed's selection asks, so it cannot disagree with the daemon.
  A task whose held fact names a condition that is closed, past its reset
  instant, of another account, or of an executor this factory's law does not
  declare carries no held annotation: it is an ordinary returned task.
- **WIP-held** — a *fresh* task the feed skips because the open-front count is
  at or above the WIP limit. Returned tasks bypass the WIP gate and are never
  WIP-held; a released held task counts as returned.

The header reconciles the window as `N queued, E eligible, <breakdown by
reason>` (e.g. `5 queued, 1 eligible, 1 in backoff, 1 finished, 1 WIP-held,
1 held`);
since every task counts once, the reasons sum to `N`. "eligible" is exactly
what the feed would claim right now.

The board predicts *claimability*, not the claim order: it does not say which
eligible task the feed picks next or how deep it reads — the feed's random
head-zone pick is deliberately outside the board's remit.

### Known Behavior

- **Missing claim marker.** A `Working` task whose `listOpen` row carries a
  null claim version shows the holder with **freshness unknown** and no age
  (JSON: `claimUpdatedAt: null`). The holder is still known; only the
  last-beat instant is gone.
- **Mislabel omission.** A `gnomish:working` issue carrying *no* claim
  footprint at all — a human mislabel, no holder to name — is **absent** from
  the board by design. The board reports exactly what `listOpen` returns and
  never invents a holder. (Contrast the missing-marker case above, which still
  has a holder to show.)
- **Age is display-only.** Claim freshness is a plain age ("updated 3m ago")
  with **no stale/healthy verdict** — staleness is the reaper's judgment and
  depends on `serve` TTL config the board may not have. External monitors
  apply their own threshold to the JSON `claimUpdatedAt` instant.
- **Truncated window.** The Ready column is a window, not an export: it
  defaults to the first 50 (`--limit`). When `listReady` returns exactly
  `--limit` entries the board says so (`[truncated: showing first N only]`)
  and `--json` sets `truncated: true`; the summary counts then describe the
  *shown window*, not the whole queue.

### CLI Flags

| Flag           | Default | Meaning                                                                                                            |
|----------------|---------|--------------------------------------------------------------------------------------------------------------------|
| `--dir=<path>` | `.`     | project clone whose `.gnomish/config.yaml` names the tracker (config root only — the board reads no task branches) |
| `--json`       | off     | emit the v1 JSON document instead of text                                                                          |
| `--limit=<n>`  | `50`    | Ready window size (the `listReady` bound); must be a positive integer                                              |

### Monitoring the Queue over `--json` (external alerts)

<!-- implements G3 of add-board-command; scenario U3 -->

`--json` gives a cron script a stable, self-describing feed for tracker-side
alert rules — the **tracker-owner complement** to the daemon-side dead-man's-
switch monitor in
[`operator-guide-observability.md`](operator-guide-observability.md): that one
watches a `serve` daemon's `snapshot.json`; this one watches the *tracker* and
works even when no daemon is running. Run both side by side for full coverage.

The document is versioned (`version: 1`), stamped (`generatedAt`), and needs
no factory config to interpret. Fields a monitor uses:

| Field                                                                    | Meaning                                                                   |
|--------------------------------------------------------------------------|---------------------------------------------------------------------------|
| `.generatedAt`                                                           | observation instant (ISO-8601 UTC)                                        |
| `.truncated`                                                             | true when the Ready window hit `--limit` — treat `queuedCount` as a floor |
| `.ready.queuedCount`                                                     | ready tasks in the shown window                                           |
| `.ready.eligibleNowCount`                                                | of those, what the feed would claim now                                   |
| `.ready.inBackoffCount` / `.ready.finishedCount` / `.ready.wipHeldCount` / `.ready.heldCount` | the ineligible breakdown                                                  |
| `.ready.openFrontCount` / `.ready.wipLimit`                              | the WIP gate, as observed count vs. limit                                 |
| `.ready.rows[].eligibility.reason`                                       | per row: `inBackoff` \| `finished` \| `held` \| `wipHeld` \| `null`      |
| `.ready.rows[].eligibility.deadline`                                     | materialized backoff deadline (when `reason == "inBackoff"`), or the holding condition's reset instant (when `reason == "held"`; `null` when the condition waits for a human) |
| `.ready.rows[].eligibility.condition`                                    | when `reason == "held"`: the holding condition as `{executor, account, families}` (`families: []` = every model); `null` otherwise |
| `.working[].holder` / `.working[].claimUpdatedAt`                        | holder and last-beat instant (`null` = marker missing)                    |
| `.awaitingHuman[].id` / `.awaitingHuman[].parkReason`                    | parked task and why (`escalation` \| `infra` \| `checkpoint`)             |

**Escalation age is monitor-derived.** AwaitingHuman rows deliberately carry
no timestamp — the board is a snapshot, not a history. To alert on a
long-waiting escalation, the monitor remembers when it *first saw* each id (in
its own state file, exactly like the dead-man's-switch script) and ages it
from there. Queue growth is the same shape: compare `queuedCount` against the
previous check's value.

```bash
#!/usr/bin/env bash
# board-watch.sh <clone-dir> — tracker-side alerting over `gnomish board --json`.
# Fires on (a) the ready window growing since the last check and (b) an
# escalation parked longer than a threshold. Age is derived here because the
# board exposes no per-row timestamp for parked tasks. Requires: bash, jq.
set -euo pipefail

CLONE_DIR="${1:?usage: board-watch.sh <clone-dir>}"
STATE="${XDG_STATE_HOME:-$HOME/.local/state}/gnomish-board-watch.json"
ESCALATION_MAX_S=$((4 * 3600))          # tune to your escalation SLA
now=$(date -u +%s)

board=$(gnomish board --json --dir="$CLONE_DIR")
queued=$(jq -r '.ready.queuedCount' <<<"$board")
truncated=$(jq -r '.truncated' <<<"$board")

prev_queued=0
[[ -f "$STATE" ]] && prev_queued=$(jq -r '.queued // 0' "$STATE")

alert() { echo "BOARD ALERT: $1" >&2; }   # swap for your paging hook

# (a) queue growth — with a truncated window `queued` is a floor, so growth is real
(( queued > prev_queued )) && alert "ready queue grew ${prev_queued} -> ${queued} (truncated=${truncated})"

# (b) long-waiting escalations — first-seen ages tracked in this script's own state
prev_seen="{}"; [[ -f "$STATE" ]] && prev_seen=$(jq -c '.seen // {}' "$STATE")
seen=$(jq -c --argjson now "$now" --argjson prev "$prev_seen" '
  [ .awaitingHuman[] | select(.parkReason == "escalation") ]
  | reduce .[] as $r ({}; .[$r.id] = ($prev[$r.id] // $now))' <<<"$board")
jq -r --argjson now "$now" --argjson max "$ESCALATION_MAX_S" '
  to_entries[] | select($now - .value > $max) | .key' <<<"$seen" |
  while read -r id; do alert "escalation $id parked > ${ESCALATION_MAX_S}s"; done

jq -n --argjson q "$queued" --argjson s "$seen" '{queued: $q, seen: $s}' > "$STATE"
```

```bash
# crontab: poll every few minutes; no daemon need be running
*/5 * * * * /path/to/board-watch.sh /srv/acme/widgets >>/var/log/gnomish-board-watch.log 2>&1
```

This satisfies U3: alerting on queue growth and escalation age from the
documented JSON fields alone, without reading factory source.

## The `dashboard` Command: One Page Over Daemon, History, and Board

<!-- implements UX1-UX4, U1, U2 of add-dashboard-page -->

`gnomish dashboard` renders one self-contained HTML page composing the daemon
snapshot, ledger history, and tracker board — a wall display with `--watch`,
or a portable point-in-time snapshot for a ticket with `--out`. See
[`docs/operator-guide-dashboard.md`](operator-guide-dashboard.md) for the full
recipe, the two independent staleness layers, and the documented cadence
constants.

## Projects v2 Boards: Display Only

*(This is the GitHub Projects board — the display view mirrored into labels,
not the `gnomish board` CLI command [above](#the-board-command-tracker-as-a-kanban-view).)*

GitHub Projects v2 boards are not a source of truth for the factory — only
issue labels and structural comments are. A board is a convenient *view*
layered on top: you can arrange a "Ready" column, drag cards into it, and have
that reflect into the `gnomish:ready` label via a small bridge workflow, but
the factory itself never reads project fields or column membership directly.

A reference cron GitHub Action that syncs "column → ready label" using the `gh`
CLI ships alongside this guide at
[`docs/examples/board-bridge.yml`](../examples/board-bridge.yml). Copy it into
`.github/workflows/` in the target repo and adjust the column name and project
number for your board.

## Fork Warning: Check `tracker.github.repo`

If you fork the target project, `.gnomish/config.yaml` — including its
`tracker.github.repo` value — comes along in the fork. Left unchanged, the
factory will faithfully try to operate against the **original** repo's issues
using **your** token, which typically just fails at label provisioning
(no write access) and stops before any task is claimed. Update
`tracker.github.repo` (and `api-url`, if you're pointed at a different GitHub
host) to your fork before running `take`.

One related case is tolerated automatically: if the upstream repo itself gets
renamed (an `owner/repo` rename, not a fork), GitHub serves a redirect, and a
canonical task id minted before the rename still resolves — the factory
follows the redirect and proceeds with a warning. Only a genuine mismatch
(your binding pointing at a repo that isn't, and never was via rename, the
one a task id names) is refused outright, with an error naming both repos.

## `take` CLI Reference

```bash
gnomish take                 # bare auto mode: claim the head of the ready queue, process one task, exit
gnomish take 42              # explicit mode: act on issue #42 per the disposition matrix
gnomish take github:acme/widgets#42   # explicit mode with a full canonical id
```

`take` is always git mode — there is no `--mode` flag, no ad-hoc `--task`/
`--task-file`/`--task-id`, no `--resume`, and no `--from-stage`: task identity
and resume position always come from the tracker and the task branch, never
from the command line.

| Flag                              | Applies to                         | Meaning                                                                                  |
|-----------------------------------|------------------------------------|------------------------------------------------------------------------------------------|
| `--dir=<path>`                    | both                               | project clone directory and `.gnomish/` location; defaults to `.`                        |
| `--base=<ref>`                    | explicit mode only, fresh claim    | override the branch base; rejected on the bare form                                      |
| `--discard-work`                  | explicit mode only, resume         | discard an interrupted round's leftovers instead of salvaging them                       |
| `--takeover`                      | explicit mode only, `Working` task | confirm taking over a task held by another (possibly dead) instance without a TTY prompt |

Short refs (`42`, `#42`) expand into the canonical `github:owner/repo#42` form
using the configured `tracker.github` binding. A full canonical id naming a
different repo is refused unless it resolves via a GitHub rename redirect (see
the fork warning above).

**Explicit mode (`take <ref>`)** is an operator mandate: it claims and works a
`Ready` task even past an unmet readiness criterion or unexpired abort
backoff (without resetting the abort counter), or under an open provider
condition (it consults none — see [Ending a hold](#ending-a-hold)), and resumes
a task whose branch already carries an outcome. On a `Working` task held by another instance it
takes the confirmed-takeover path (see "Stuck `Working`" above): it shows the
holder and the age of the last beat and asks for confirmation — a `[y/N]`
prompt on a TTY, or the `--takeover` flag when headless — and only on
confirmation removes the old claim and resumes; declining or a headless run
without the flag refuses, naming the holder, and changes nothing. It refuses a
parked `AwaitingHuman` task (naming the reason and return path) without
changing anything, declines a task whose history already carries a finish
record — restoring its terminal status and posting the same explanation
comment as the automatic path (see "Finished Tasks Are Terminal" above) — and
skips a `Gone` (closed or nonexistent) task with a clear error.

**Bare mode (`take`)** takes the head of the ready queue (adapter order,
oldest first), hides tasks still inside their abort backoff window, claims
one, processes it to a terminal result, and exits. An empty or fully-backed-off
queue is a clean no-op — the expected steady state of a cron-driven factory.
So is a queue held by a provider condition: bare `take` claims nothing while a
condition covering every model is in force for it, skips a task held by a
condition in force for it, and names the condition in its INFO line (see
[Provider Holds and Condition Tasks](#provider-holds-and-condition-tasks)).

### Exit Codes

| Code | Meaning                                                                                                                                                                                                             |
|------|---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| 0    | delivered, or a clean bare-mode no-op (empty queue)                                                                                                                                                                 |
| 1    | failure outside a claimed run (tracker unreachable at startup, label provisioning failure)                                                                                                                          |
| 2    | usage error — including an unregistered `--dir` or a configuration violation, reported before any tracker call                                                                                                      |
| 3    | pipeline load failure                                                                                                                                                                                               |
| 8    | operator precondition unmet after the claim — the clone's ref backend, the container runtime, the image contract or the image's git floor; the claim is released plain and the `[GF171]` line carries the fix       |
| 10   | parked as escalation — a decision is needed                                                                                                                                                                         |
| 11   | parked as a manual checkpoint, awaiting approval — move the task back to ready to approve it, with a reply or with none                                                                                              |
| 12   | infrastructure abort, below the abort threshold — task returned to `Ready`                                                                                                                                          |
| 13   | parked as infra — abort threshold reached, or an infrastructure escalation                                                                                                                                          |
| 14   | revoked — claim lost mid-run (issue closed or reassigned under a working gnome)                                                                                                                                     |
| 15   | refused or skipped (held by another instance, already delivered, closed/nonexistent, foreign repo, a condition task rather than a task); a single-ref or bare `take` writes one `[GF215]` WARN naming why |
| 16   | infrastructure unavailable — claim released because a base-ref remote could not be reached; see [`operator-guide-serve.md`](operator-guide-serve.md#base-ref-resolution-task-branchbase-and-the-remote-outage-gate) |
| 17   | provider hold — the model provider's account is out of quota or credit; the claim is released with no abort marker and no park, a condition task records the hold, and the `[GF206]` line names the account, the executor, the reason and the reset time; see [Provider Holds and Condition Tasks](#provider-holds-and-condition-tasks) |

For an exit 1, 2, 3 or 8, `gnomish doctor --dir=<clone>` lists every startup problem in one
run, each `fail` line with its fix; `gnomish doctor --online` also tests the tracker
credential with one read-only request — see
[*Checking a setup*](#checking-a-setup-gnomish-doctor).

Codes shared with `gnomish run` (0/1/2/3/8/10/11/12/17) keep the same meaning. An
uncaught exception during a take run always runs the abort protocol first and
exits 12 or 13 — never a bare 1.
