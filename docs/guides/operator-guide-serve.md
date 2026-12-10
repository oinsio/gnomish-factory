# Operator Guide: Running Continuously (serve, Batch, Drain)

<!-- implements NFR-P2, UX1, UX2, UX4 of add-factory-serve -->

This is the reference for autonomous operation: `gnomish serve`, batch
`take <ref> <ref> ...`, and drain mode. It assumes the single-task workflow in
[`operator-guide.md`](operator-guide.md) — labels, escalation flow, and stuck-claim
recovery all still apply per task; this document covers what changes when many
tasks run concurrently under one long-lived process.

Bare `take` and explicit `take <ref>` work one task and exit. Two more run
modes turn that into an autonomous factory:

- **`gnomish serve`** — a long-lived daemon that feeds itself from the ready
  queue, up to N tasks concurrently, until stopped.
- **`gnomish take <ref> <ref> ...`** — batch mode: the same explicit-mode
  disposition matrix as `take <ref>`, applied to every ref in the list, up to
  N concurrently, ending in one summary and one aggregate exit code.

Both reuse the same N-slot scheduler as the underlying machinery — a slot is
just the existing take cycle (claim → run → react to the outcome), unchanged.
`serve`'s *feed* is what is new: it claims from the queue and hands
already-claimed tasks to slots, instead of an operator naming refs.

## Command reference

```bash
gnomish serve                        # daemon: feed the queue forever, N slots, until SIGTERM
gnomish serve --drain                # daemon: feed the queue until empty, then exit 0
gnomish serve --slots=4              # override the configured slot count for this run
gnomish serve --dashboard            # daemon that also keeps the dashboard page up to date
gnomish take 42 43 44                # batch: work three named refs, up to N concurrently
```

| Flag                     | Applies to | Meaning                                                                          |
|--------------------------|------------|----------------------------------------------------------------------------------|
| `--dir=<path>`           | `serve`    | project clone directory and `.gnomish/` location; defaults to `.`                |
| `--slots=<n>`            | `serve`    | overrides `factory.serve.slots` for this run; must be a positive integer         |
| `--drain`                | `serve`    | stop-on-empty instead of running forever (see "Drain mode" below)                |
| `--dashboard`            | `serve`    | render the dashboard page inside the daemon (see "The embedded dashboard" below) |
| `--dashboard-out=<path>` | `serve`    | where the embedded page is written; needs the dashboard on                       |

`serve` has no `<ref>` and none of `take`'s single-task
flags (`--mode`, `--task`/`--task-file`/`--task-id`, `--resume`, `--from-stage`,
`--base`, `--discard-work`, `--takeover`) — it works the whole ready queue, not
one named task, and it is unconditionally non-interactive: an escalation
always parks with a tracker report, even with a terminal attached.

Batch `take <ref> <ref> ...` (two or more positional refs) is the existing
`take <ref>` disposition matrix applied to each ref independently — the
"Stuck `Working`" and "Explicit mode" behavior in `operator-guide.md` still
apply per ref — plus:

- `--base` is rejected outright in batch mode (it only makes sense for one
  fresh explicit-mode claim).
- `--takeover`, if given, authorizes takeover for **every** `Working` ref in
  the list (whole-run, not per-ref); without it, a `Working` ref held by
  another instance is skipped and named in the summary, exactly like a single
  `take <ref>` refusal.
- The run ends with one summary line naming every ref and its outcome, e.g.
  `batch take: 3 ref(s) — 42 -> delivered: ..., 43 -> skipped: ..., 44 -> parked: ...`.

## Exit codes

`serve`'s own exit code (not the per-task outcome, which is the tracker's
story) is:

| Code | Meaning                                                                                                                                                                                           |
|------|---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| 0    | clean stop — drain completed, or a graceful SIGTERM within grace                                                                                                                                  |
| 1    | startup failure — an operator precondition refused the daemon (`[GF173]`, see "Lifecycle"), or the label-provisioning smoke test could not reach the configured tracker binding                   |
| 2    | usage error — malformed flags (including `--dashboard-out` with the dashboard off), an unregistered `--dir`, or a configuration violation (every problem listed at once, before any tracker call) |

For an exit 1 or 2, `gnomish doctor --dir=<clone>` lists every startup problem in one run,
each `fail` line with its fix; `--online` adds the read-only tracker probe that tests the
credential the label-provisioning smoke test uses — see
[*Checking a setup*](operator-guide.md#checking-a-setup-gnomish-doctor).

Batch `take` reuses the single-`take` exit-code table (see "`take` CLI
Reference" in `operator-guide.md`) per ref, then aggregates: exit 0 only if
every ref exited 0, otherwise the **smallest non-zero** per-ref code wins —
since the single-`take` table numbers "tool could not operate" below 10 and
"legitimate outcome" at 10 and above, this arithmetic always lets a tool
failure dominate a legitimate outcome, with no separate code table to
maintain.

## Lifecycle

**Startup.** `serve` loads the pipeline, requires a `tracker:` section (same
as `take`), then assesses the operator preconditions a slot would otherwise meet
after its claim, in the order a slot meets them — the clone's ref backend, the
sandbox plan (which meets the container runtime first), and for a boxed pipeline
the image's contract and git floor (one short-lived helper container). The first
refusal ends the process before the tracker is touched: one `[GF173]` line, the
check's own message with its fix on the console, exit 1 (ADR
[0019](../adr/0019-operator-preconditions.md)). Then it runs the same
label-provisioning call the tracker adapter always makes as a startup smoke test — for GitHub this provisions the four
`gnomish:*` labels. An unreachable repository or bad token fails here, before
any task is claimed, with an error naming the binding (exit 1). Every restart
is a clean start: a previous instance id's claims are never adopted as this
process's own — they are left entirely to the lease protocol (reaped after
TTL, or explicitly taken over), and may be re-claimed through the ordinary
queue by the new process like any other ready task. No instance-local state
survives a restart or needs to.

**SIGTERM / graceful stop.**

```mermaid
sequenceDiagram
    participant Op as Operator
    participant D as Daemon
    participant S as Slots (in-flight tasks)
    participant Gh as Tracker

    Op->>D: SIGTERM
    D->>D: stop claiming immediately (feed thread interrupted)
    D->>S: flag claims lost (round-boundary stop signal)
    D->>D: stop reaper, janitor and sweep tick
    S->>S: finish current round, if within grace window
    S->>Gh: release claim (label stays; reaper restores Ready after the claim TTL)
    D->>D: wait up to sigterm-grace for all slots to release
    D->>D: kill process tree (no gnome subprocess survives)
    D->>D: close the application context
    D->>D: stop the logging system (flush the async log file)
    D->>Op: exit 0
```

On SIGTERM the daemon stops claiming immediately, lets every in-flight slot
stop at its next round boundary — the only point where state is durably
committed — within the configured grace window, and explicitly releases the
claims of whichever slots make it. A release drops the claim and stops the
heartbeat; it does not move the label — the task returns to `Ready` when the
reaper of any running instance finds the claim stale, one claim TTL later
(`add-claim-return` adds the fenced immediate return). A round that outlives
the grace window is deliberately left
alone: the process still exits (killing its whole process tree, so no gnome
subprocess outlives the daemon), and that task's claim is recovered later by
the ordinary lease path (TTL, reaper, resume from the branch) — no new
mechanism is invented for it. Because a 30-second default grace rarely
catches an hour-long round's boundary, a *planned* stop should prefer
`--drain` (below) over sending SIGTERM to a daemon mid-round.

Right after flagging the in-flight claims, and before the grace wait, the
daemon stops its three background loops together: the standing reaper, the
worktree janitor and the sandbox sweep tick. Stopping them before the wait
means no janitor disposal or sweep starts against a slot that is still
releasing its environment. Each stop is safe to repeat, so a second shutdown
pass changes nothing (design D9 of `supervise-daemon-loops-and-embed-dashboard`).

The last two steps are the daemon's own, not the framework's: Spring's
automatic shutdown hook is disabled and Logback registers none, so a single
sequence closes the application context and then stops the logging system
(ADR [0004](../adr/0004-logging-policy.md), design D6 of
`harden-logging-observability`). Stopping the logging system last is what
flushes the asynchronous file appender — a terminal slot line written while
the drain was still running reaches `~/.gnomish/projects/<name>/logs/<instance>.log` rather than
dying in the queue. If the context close fails, the daemon logs `[GF053]` and
stops logging anyway; the exit is not blocked by it.

**Drain mode.** With `--drain`, "nothing eligible to claim" becomes the
stop-claiming signal instead of an idle sleep: the feed stops polling for new
work the moment the queue empties out, occupied slots run their tasks to
terminal results, and the process exits 0 once every slot is empty, logging a
closing report of what it worked (e.g. `drain worked 3 task(s): 42 ->
delivered, 43 -> skipped: ..., 44 -> parked as escalation`). An empty queue at
the very first poll exits 0 immediately with an empty-run report. This is the
shape a cron-triggered run should take — see "Cron operation" below.

## Feed states and the WIP-limit message

The feed inside `serve` is a four-state automaton. Claiming happens only in
the feed; a slot always receives an already-claimed task.

```mermaid
stateDiagram-v2
    [*] --> Filling
    Filling --> Filling: free slot + eligible task (poll, claim, no pause)
    Filling --> IdleEmpty: free slot, nothing eligible, open < W
    Filling --> IdleBlocked: free slot, nothing eligible, open >= W
    Filling --> Full: last free slot just spent
    IdleEmpty --> Filling: an eligible task appears
    IdleBlocked --> Filling: a front closes (return, or reap) and open < W again
    IdleEmpty --> IdleEmpty: idle-poll interval elapses, still nothing
    IdleBlocked --> IdleBlocked: idle-poll interval elapses, still blocked
    Full --> Filling: a slot frees (local event, no poll needed)
```

- **Filling** — a free slot and an eligible task exist: poll, claim,
  immediately loop again, no pause.
- **Idle-empty** — a free slot exists but nothing is eligible (empty or fully
  backoff-suppressed queue) and open fronts are below the WIP limit W.
- **Idle-blocked** — a free slot exists, but every backoff-eligible entry is a
  fresh task blocked by the WIP limit (open fronts ≥ W) and no returned task
  is ready to claim instead.
- **Full** — no free slot at all: the feed sends **no tracker polls** until a
  slot frees; freeing a slot wakes it immediately (a local event, not the
  poll timer).

Idle-empty and Idle-blocked share one idle-poll interval (`factory.serve.idle-poll-interval`,
default 30 s, jittered by up to +20% so instances don't synchronize); Filling
has no pause and Full has no timer at all. Only state *transitions* are
logged — not every cycle spent in the same state — and only Idle-blocked and
Full log at INFO (the two states that name an actionable bottleneck); Filling
and Idle-empty log at DEBUG.

When the daemon stalls on the WIP limit, the log line names the count and the
limit explicitly:

```
N front(s) await human decisions; not starting fresh work (WIP limit W)
```

That is the one log line an operator needs (UX2): it names the bottleneck (the
open fronts, not the daemon) and the next action is to answer the parked
escalations in the tracker — the daemon resumes claiming fresh work on its own
the moment a front closes and open drops back below W. "Open fronts" counts
`Working` + `AwaitingHuman` project-wide; **returned** tasks (a park marker or
a stale-claim-removal marker in the task's history — i.e. a human answered an
escalation, or the reaper recovered a dead claim) are claimed ahead of fresh
ones and outside the limit entirely ("stop starting, start finishing").

A task whose history already carries a *finish* record is not a claim
candidate at all, even if a human moves it back to `gnomish:ready` — the feed
declines it (restores its terminal status and posts an explanation comment)
before candidate selection runs, so it never occupies a slot and never counts
toward or against W. This is a different case from a returned task above: see
"Finished Tasks Are Terminal" in [`operator-guide.md`](operator-guide.md).

### Provider holds in the feed

<!-- implements FR7, FR9, NFR-O1, NFR-P1 of add-subscription-limit-gate -->

When a model provider refuses work for a whole account, the factory records a **provider
condition** as a condition task in the tracker (see
[*Provider Holds and Condition Tasks*](operator-guide.md#provider-holds-and-condition-tasks)).
The feed reads the open conditions **once per cycle**, before it claims — one tracker read,
whatever the number of ready tasks — and keeps that view for the cycle:

- **A condition covering every model, in force for this daemon, holds the feed.** The feed
  claims nothing and waits its idle interval, as in Idle-empty; a `--drain` run stops as on an
  empty queue. Slots already working continue, and each reads the conditions again before its
  next round, so a slot stops before a round the condition covers and frees its slot.
- **A condition covering some models only does not hold the feed.** The feed claims as usual;
  the round gate refuses only the rounds that run on a covered model.
- **A ready task held by a condition in force for this daemon is skipped**, and the next
  eligible task is claimed. A task held by a condition of another account, or by one no longer
  in force, is an ordinary returned task: claimed ahead of fresh work and outside the WIP limit.
  So a daemon on another account takes the interrupted task on its first cycle after the claim
  is released.
- **A condition stops holding within one cycle** of a human closing its condition task, or of
  its reset time plus 60 seconds passing.

A feed that cannot list the conditions claims nothing in that cycle: the listing fails the way
the feed's own poll does — retried after the pause, and a refusal opens the daemon condition
it names — since a tracker that does not answer lists no ready task either.

A provider condition is not a daemon condition. A daemon condition is this daemon's own setup,
held in memory and closed by a probe; a provider condition belongs to the account, lives in the
tracker, is shared by every daemon of that account, and is closed by time or by a human — no
probe is ever sent to the provider. The two appear in different places:

| Signal          | What you see                                                                                                                                                  |
|-----------------|---------------------------------------------------------------------------------------------------------------------------------------------------------------|
| Log — first     | one `[GF212]` WARN when a condition first holds the daemon, naming each condition (executor, account, reason, models, reset time) and every condition task to close |
| Log — during    | DEBUG on each feed read; a changed set of holding conditions writes `[GF212]` again; one `[GF214]` WARN per roll-up period while the same set keeps holding     |
| Log — end       | one INFO naming how long the daemon was held                                                                                                                  |
| Log — unreadable | one `[GF213]` WARN per condition task whose record cannot be read; it holds nothing                                                                          |
| Tracker         | the condition task (`gnomish:condition`), and a note on each task it stopped                                                                                  |
| Board           | a held task's annotation and the `held` count — see [`gnomish board`](operator-guide.md#ready-eligibility-and-the-summary-line)                               |

Which daemons share a hold is decided by `factory.provider-accounts.<executor>` (default
`default`): daemons with the same account for an executor are held together, daemons with
another account keep claiming.

## Instance knobs vs. protocol constants

Two different kinds of numbers govern `serve`, and mixing them up is the
single most common misconfiguration (UX1: one command, a handful of instance
knobs; the protocol needs none of them tuned per instance).

**Instance knobs** — `factory.serve.*` / `factory.*` settings, set in the host
file `~/.gnomish/factory.yaml`, the project file
`~/.gnomish/projects/<name>/project.yaml` or on the command line
(`--factory.<key>=<value>`) — every `factory.serve.*` key is accepted in all
three — with a CLI override where one exists:

| Property                               | CLI override  | Default | Meaning                                                                           |
|----------------------------------------|---------------|---------|-----------------------------------------------------------------------------------|
| `factory.serve.slots`                  | `--slots`     | `2`     | N — concurrent claim/work slots for this instance                                 |
| `factory.serve.idle-poll-interval`     | —             | `30s`   | shared Idle-empty/Idle-blocked poll interval                                      |
| `factory.serve.sigterm-grace`          | —             | `30s`   | how long SIGTERM handling waits for in-flight slots before moving on              |
| `factory.serve.worktree-age-threshold` | —             | `14d`   | minimum **host worktree** inactivity before the janitor disposes of it            |
| `factory.serve.sandbox-sweep-interval` | —             | `5m`    | cadence of the sandbox sweep+reap tick (one immediate tick at startup, then this) |
| `factory.serve.dashboard`              | `--dashboard` | `false` | render the dashboard page inside the daemon; the flag or the property turns it on |
| `factory.provider-accounts.<executor>` | —            | `default` | the provider account an executor runs under; daemons with the same account share its provider holds — see [Provider holds in the feed](#provider-holds-in-the-feed) |

The last two govern **two disjoint populations with two disjoint cleaners**, and
neither ever touches the other's objects: the janitor disposes of instance-local
host worktrees by inactivity alone, while the sandbox sweep governs host-global
Docker objects by ownership and age. The janitor's age pass reads no tracker
status. On every tick the janitor also runs a branch pass over the clone's
`gnomish/*` branches: a branch whose tip still carries `.gnomish-task/` after a
`Completed` outcome, and whose task the tracker reports finished, gets its
cleanup commit, the push, and its worktree removed — the recovery for a finish
whose cleanup was cut short (see "Finished Tasks Are Terminal" in
[`operator-guide.md`](operator-guide.md#a-finished-task-whose-branch-cleanup-was-cut-short)).
The branch pass reads the tracker for those branches only, claims nothing, and
writes nothing once the branch is clean. The sweep's own thresholds (`factory.sandbox.minimum-age`, `kept-reap-age`,
`manual-running-stop-age`, `project-id`) live with the rest of the sandbox
configuration — see
["Keep, resume, cleanup"](operator-guide-sandbox.md#keep-resume-cleanup) in the
sandbox guide.

**Protocol constants** — live only in the target project's own
`.gnomish/config.yaml` `tracker:` section, shared by every instance (the same
file already carries `heartbeat-interval`/`heartbeat-ttl-multiplier`, see
"Quick Start" in `operator-guide.md`), and are read only from the factory's
own clone — a task branch a gnome writes can never raise them:

| Key         | Default | Meaning                                                                                                         |
|-------------|---------|-----------------------------------------------------------------------------------------------------------------|
| `wip-limit` | `10`    | W — the project-wide cap on open fronts (`Working` + `AwaitingHuman`); operator-documented expectation is W ≥ N |

The distinction matters operationally: slots (N) and poll cadence are yours to
tune per machine you run `serve` on; the WIP limit is a project-wide
agreement everyone running against that project shares, so it lives beside
the heartbeat constants in the repo, not in any one instance's config.

## Base Ref Resolution: `task-branch.base` and the Remote Outage Gate

<!-- implements UX1, UX4, UX6 of add-base-ref-resolution -->

Every autonomously started task branches from a base that is resolved once,
fetched fresh, and pinned before any gnome runs — see the glossary's *base
ref*, *allowed bases*, and *base pin* entries for the vocabulary. This section
is the operator reference for configuring it and reading its failure surface.

### The `task-branch.base` section

An optional section of `.gnomish/config.yaml`, part of the **trusted tier**
(see below) and read only from the repository's default branch:

```yaml
task-branch:
  base:
    type: patterns          # optional; "patterns" is the only value today
    default: develop        # optional; must match one of the allowed patterns
    allowed:
      - pattern: develop
      - pattern: "release/*"
        role: release        # optional, "development" | "release", default "development"
```

Zero configuration is valid and means "no allowed bases, no configured
default" — every task branches from the repository default branch as the
remote reports it. An `allowed` pattern is matched only against a task's own
**designator** selection, never against `--base` or the configured `default`
— those are project- or operator-level choices already made, not the one
thing the list bounds. An unknown key (the pre-release draft's root-level
`base:`/`menu` shape has no alias), an invalid pattern, or a `default` outside
`allowed` is a located load error at startup, never a runtime surprise (UX1).

### Selecting a base per task: `tracker.github.designators`

How a task names its base is the tracker adapter's own configuration, not
this section's — for the GitHub adapter:

```yaml
tracker:
  github:
    designators:
      base: "base:(.+)"     # kind -> one-capture-group regex, matched against issue labels
```

A label matching the rule (`base:release/1.18`) supplies the candidate value;
two differently-valued matches are a conflict and park the task naming both
values and the allowed patterns (UX2). Configuring a `base` rule while
`task-branch.base.allowed` is empty is itself a load error — such a rule
could only ever reject. See
[`adapter-author-guide.md`](adapter-author-guide.md#6-config-subsection-ownership)
for what a new tracker adapter must expose to support a `base`-kind
designator.

### The external-automation escape hatch (UX4)

There is no plugin point for computing a base inside the factory — no
repository-provided code ever runs to choose one. The supported customization
path is external: a GitHub Action, a Jira automation, or a cron job computes
the base and sets the label (matched by `tracker.github.designators.base`);
the factory only validates the label against `task-branch.base.allowed` and
executes the choice.

### Two configuration tiers, and the restart you need

- **Trusted tier** — `tracker:`, `task-branch:` (this section), and future
  selector sections — binds once at `serve`/`take` **startup**, from the
  refreshed repository default branch, and is never re-read per claim.
  **A change to `task-branch.base.allowed` merged to the default branch
  takes effect only on the next start of `serve`/`take`** — exactly like a
  `tracker:` change today. Base *tips* are still refreshed on every claim;
  only the allowed-bases policy itself is startup-scoped.
- **Task tier** — stages, stage instructions, judge criteria, the rest of
  `config.yaml` — binds per task from that task's own base, read from git
  objects at the base's law commit, never from the factory clone's working
  tree.

### `gnomish run` is unchanged

Manual `run` keeps today's behavior exactly — see
[`operator-guide-run.md`](operator-guide-run.md#--base-and-where-the-law-comes-from):
without `--base` it branches from the local clone's `HEAD` with no network
calls and its law source stays the working tree; with `--base <ref>` the ref
is resolved locally (no fetch) and its law is read from git objects at that
ref's commit, offline.

### Daemon conditions: the remote outage gate and the operator preconditions (UX6, UX4)

A precondition can also be lost while the daemon runs: the operator migrates the
clone, Docker stops, the image is rebuilt on the wrong base. The daemon keeps one
**daemon condition** per precondition — the remote (below), the container runtime,
the clone's ref format, the image contract, the image's git floor, the tracker's
egress (`EGRESS`: the factory's egress guard refused a tracker call, because your
grants no longer admit where the tracker's `api-url` leads) and the runtime's free
space (`RUNTIME_DISK`: a box was about to be created and the runtime stayed under
`factory.sandbox.runtime-free-bytes-percent` or `runtime-free-inodes-percent` after
the daemon disposed its own unowned leftovers; see the sandbox guide) — and the
feed reads them all before every claim: while any is open the feed claims nothing,
reads nothing from the tracker and waits the idle interval (a `--drain` stops as
on an empty queue). A slot or the janitor that meets a typed refusal opens its
condition — the slot's task is released plain, with no abort marker; a failure
nothing classifies stays the slot's crash, with its abort accounting. An open
condition is probed by its own startup check on the same growing, capped cadence
as the remote, and only a passing probe closes it. The `EGRESS` probe repeats the
guard's judgement of the tracker's endpoint — its host resolved, every address
judged against your grants — and sends no request; a refusal met on a redirect is
judged on a host the probe does not visit, so the next claim may meet it once more.
The heartbeat and the reaper keep their own degradation on a refused call: a
claim nobody can beat expires through the lease path.

| Signal          | What you see                                                                                                                                                                     |
|-----------------|----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| Log — open      | one WARN per episode, its own code per condition — `[GF174]` runtime, `[GF176]` ref format, `[GF178]` image contract, `[GF180]` git floor, `[GF188]` egress, `[GF196]` runtime disk — with the check's message and the fix |
| Log — during    | DEBUG only, roll-up-suppressed; a refusal a second slot meets is no second WARN                                                                                                  |
| Log — sustained | one ERROR past the sustained-open threshold: `[GF175]`, `[GF177]`, `[GF179]`, `[GF181]`, `[GF189]`, `[GF197]`                                                                    |
| Log — close     | one INFO naming the condition, the duration and the probe count                                                                                                                  |
| Snapshot        | a `conditions` section, one entry per condition (`condition`, `state`, `openSince`, `lastError`, `nextProbeAt`, `consecutiveFailures`, `lastSuccessAt`), the remote's first      |
| Ledger          | one `daemonCondition` line per closed episode, naming its `condition`                                                                                                            |
| Dashboard       | an open precondition is a status line naming the condition, since when, the cause and the next probe                                                                             |

A model provider's limit on an account is not one of these: it is a provider condition, kept
in the tracker and shared by every daemon of the account — see
[Provider holds in the feed](#provider-holds-in-the-feed).

The remote is the first condition of the set, described next.

### The remote outage gate (UX6)

A base-refresh or default-branch-discovery failure classified as an
infrastructure failure — the remote itself is unreachable, never a bad ref or
an underdetermined designator — releases the claim and opens one **remote
outage gate** per remote target: while open, the feed claims nothing and the
daemon probes the remote on a jittered, growing, capped interval until the
first successful probe closes it.

Operator-visible surface:

| Signal          | What you see                                                                                                                                                                                                                                                                                                                                              |
|-----------------|-----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| Log — open      | one WARN, `[GF145] remote outage gate opened for <target>: ...`, naming the target and the cause                                                                                                                                                                                                                                                          |
| Log — during    | DEBUG-only, roll-up-suppressed lines per failed probe; no repeated WARN                                                                                                                                                                                                                                                                                   |
| Log — sustained | one ERROR, `[GF146] remote outage gate for <target> has been open longer than <threshold>: ...`, the first time the outage crosses the configured duration                                                                                                                                                                                                |
| Log — close     | one INFO recovery line naming the outage duration and probe count                                                                                                                                                                                                                                                                                         |
| Snapshot        | a `remote` section beside `tracker` (and the remote's entry in `conditions`), one entry per target: `state` (`open` \| `closed`), `openSince`, `lastError` (scrubbed), `nextProbeAt`, `consecutiveFailures`, `lastSuccessAt` — `gnomish dashboard` and the raw `snapshot.json` answer "blocked on remote X since T, next probe at T'" from this one place |
| Exit code       | a single-shot `take` hitting the same failure ends with `TakeResult.InfrastructureUnavailable`, exit code **16**; `serve` itself has no exit code for it — the daemon stays up, the gate is its degraded-but-alive state                                                                                                                                  |

No task-level abort marker is written and no stage attempt is burned: the
outage is charged to the daemon, never to the task (see the glossary's
*remote outage gate* entry, and `docs/adr/0005-dependency-outage-accounting.md`
for the accounting principle behind it).

## The write-budget coupling: ΣN and the beat interval

Every `Working` task an instance holds gets re-beaten on the configured
heartbeat interval (default 5 minutes → 12 writes/hour per task), and every
instance running against a project shares the **same** token's write budget
(GitHub's secondary limit is roughly 500 writes/hour). The heartbeat
dominates steady-state writes, so at the default 5-minute interval:

```
ΣN (sum of slots across every running instance) ≲ 20 concurrent tasks
```

leaves headroom for claims, state transitions, escalation reports, and
reaping on top of the heartbeat traffic. This bound is on **total concurrent
`Working` tasks across all instances**, not on any single instance's slot
count — three instances at N=2 and one instance at N=14 both cost the same
ΣN=20.

**The scaling knob is the beat interval, not slot count** (UX4): adding more
slots (or more instances) without changing anything else spends the shared
write budget faster and eventually a `PATCH`/comment call gets secondary-rate-limited,
which the tracker adapter retries with backoff rather than crashing, but which
still slows every instance down. If you need to run more concurrent tasks than
ΣN ≈ 20 supports, lengthen `tracker.heartbeat-interval` in
`.gnomish/config.yaml` first — that is a project-wide change every instance
picks up, and it buys headroom for more slots at the cost of a longer TTL
before a dead instance's claim is reaped (`heartbeat-ttl-multiplier ×
heartbeat-interval`). Adding slots or instances without widening the interval
just moves the same tasks closer to the shared ceiling.

## The WIP method boundary

The WIP limit W bounds **how many fronts are open at once** — it says nothing
about **whether those fronts conflict with each other**. W caps
count(`Working`) + count(`AwaitingHuman`) project-wide so a bad queue (badly
specified criteria, escalation-heavy backlog) can burn at most W tasks' worth
of agent rounds before the daemon stops starting fresh work and waits on a
human. It does **not**:

- guarantee that N branches merge cleanly with each other or with the base
  branch — cross-branch integration discipline (rebase stages, task slicing
  small enough to avoid overlap) remains the pipeline author's responsibility,
  not something W enforces or checks;
- provide fairness or priority beyond "returned tasks first, then oldest-first
  as a soft preference within the head zone" — it is not a scheduler for
  contention between tasks, only a cap on how many are open.

In short: W is a cost and backpressure control, not a merge-safety or
scheduling-fairness guarantee.

## Cron operation: `serve --drain` is now the path

Cron-triggered periodic runs should invoke `serve --drain`, not a bare
one-shot `take`: it works the queue with N slots (not one task at a time),
keeps the heartbeat/reaper thread alive for the whole run (so stuck claims
from a previous crashed run are reaped automatically instead of needing the
manual label flip — see "Stuck `Working`" mode 1 in `operator-guide.md`,
which now applies to cron too), and exits 0 with a closing report once the
queue is empty.

```bash
# crontab: replace a bare `gnomish take` loop with a single drained serve run
*/15 * * * * cd /path/to/project && gnomish serve --drain --dir=.
```

The manual label flip ("Stuck `Working`" mode 3 in `operator-guide.md`) is
demoted to a genuine last resort: reach for it only if you are deliberately
running plain one-shot `take` outside `serve` for some reason and a task is
visibly stranded with no long-lived instance around to reap it.

## Observability files and alerting

While it runs, `serve` also publishes its state as local files under
`~/.gnomish/projects/<name>/serve/<instance>/` — a `snapshot.json` gauge (alive? busy?
what are the slots doing?) and daily `ledger-YYYY-MM-DD.jsonl` history
files (what ran overnight, and what it cost) — with no added tracker
writes and no inbound port. See
[`docs/operator-guide-observability.md`](operator-guide-observability.md)
for the file formats and a ready-to-adapt cron script that turns snapshot
staleness and invariant checks into an outbound dead-man's-switch alert.

## The embedded dashboard (`--dashboard`)

<!-- implements FR8, FR9, FR10, FR11, UX1, UX2, UX5 of supervise-daemon-loops-and-embed-dashboard -->

`serve` can keep the dashboard page up to date itself, so a wall display needs
one process instead of a daemon plus a separate `gnomish dashboard --watch`.
What the page shows, block by block, is described in
[`operator-guide-dashboard.md`](operator-guide-dashboard.md); this section
covers only how `serve` runs it.

```bash
gnomish serve --dashboard                                  # page in the default location
gnomish serve --dashboard --dashboard-out=/srv/wall/acme.html
```

**Turning it on.** Pass `--dashboard`, or set `factory.serve.dashboard: true` in
the host file, the project file or on the command line (see "Instance knobs vs.
protocol constants" above). Either one turns it on; it is off by default.

**Where the page goes.** By default the page is `dashboard.html` in the
instance's serve directory, `~/.gnomish/projects/<name>/serve/<instance>/` —
the same file `gnomish dashboard` writes by default.
`--dashboard-out=<path>` overrides it and is read exactly like
`gnomish dashboard --out`: the path is taken as given, relative to the working
directory. `--dashboard-out` with the dashboard off is a usage error (exit 2):
`--dashboard-out needs the dashboard on: pass --dashboard or set factory.serve.dashboard: true`.

**What you see at start.** Once the snapshot writer is running, `serve` prints
the page's absolute path on the console (stderr), before any task is claimed:

```text
gnomish serve: dashboard -> /home/you/.gnomish/projects/widgets/serve/host-1/dashboard.html
```

The `serve started` log line carries the same facts as
`dashboard=<true|false>, dashboardOut=<path|none>`, so the log of any past run
says whether it rendered a page and where.

**How it runs.** The page is re-rendered every 10 s, and the tracker board it
shows is fetched at most once every 60 s — the same cadences as
`dashboard --watch`. The board is read by a separate, read-only tracker client
built from the configuration `serve` read from origin's default branch (not
from your working checkout), under its own reader identity. Its failures
degrade only the page's board blocks; they never count against the daemon's
own tracker health or its claims.

**When the page keeps failing.** The render loop is a supervised daemon loop
with a bounded restart policy: each death is restarted after a backoff, but
once it would need more than five restarts within ten minutes it gives up and
logs one ERROR line coded `GF155` (`DAEMON_LOOP_GAVE_UP`), tagged
`component=dashboard`. A tracker outage or a failed file write is not a death —
it degrades a block or logs a warning — so only a real defect disables the page. The daemon keeps claiming and working tasks; only the
page stops updating, and the open browser tab shows that through its own
"renderer silent" strip. Restart `serve` to get the page back.

**When `serve` stops.** On drain completion, SIGTERM or `Ctrl-C`, `serve`
writes its final `stopped` snapshot and then renders the page one last time
from it, so the open tab reads `Daemon stopped (<reason>)` — for example
`Daemon stopped (drainComplete)` — instead of a live-looking "running". A
stopped snapshot reads as stopped however old it is. The last render makes no
tracker call: its board blocks show the board as of the last fetch, so a
tracker that is down cannot hold up the stop. If that render fails, `serve`
logs one WARN line coded `GF157` (`DASHBOARD_FINAL_RENDER_FAILED`) and stops
normally; the page keeps its previous render.

**One file, one writer.** `serve --dashboard` and a standalone
`gnomish dashboard --watch` pointed at the same file both write it and
overwrite each other's renders; nothing detects or prevents this. Run one or
the other per file — with `serve --dashboard` in place, the standalone
`--watch` is no longer needed.

## Task branches at origin: your pushes, and a lagging register

<!-- implements FR16, FR21, FR22, FR23 of harden-verification-integrity -->

Every push the factory makes of a task carries the task branch and its
**factory register** (`refs/gnomish-factory/<task>`, the ref that names the
factory's latest closing commit) in one atomic, unforced push, mid-round pushes
included. Two consequences for an operator running several clones or instances
against one origin:

- **A push of your own onto a parked task's branch needs an admission.** While
  a task awaits a human, commits above its register were not written by the
  factory; the next pickup parks the task again rather than continue over them.
  Admit them with `gnomish admit <task>` before you return the task to work —
  the steps, the refusals and their fixes are in
  [Answering with edits: `gnomish admit`](operator-guide.md#answering-with-edits-gnomish-admit).
- **A register that lags a closing commit is published by hand, once.** A task
  branch pushed by a build that pushed the branch alone can stand at origin with
  a factory closing commit above origin's register: the clone's closing push was
  lost and a later branch-only push carried the commit. The clone that wrote the
  commit refuses nothing, since its own register names it; a resume on any other
  clone refuses the range and parks the task once, naming the commit —
  `the range <register>..<tip> above the register was not admitted by this
  clone: commit <commit> carries a service subject the factory did not write`
  (or, when the lagging register is a parked one, as a foreign range that
  `gnomish admit` refuses with the same service-subject line). Before you act,
  confirm the commit is the factory's: the register of the clone that wrote it
  names it (`git -C <that clone> rev-parse refs/gnomish-factory/<task>`). A
  `gnomish: ` subject alone proves nothing, since a gnome can write one. Then
  publish the register at that commit, from any clone that has fetched origin's
  task branch, and return the task to work:

  ```bash
  git push origin <commit>:refs/gnomish-factory/<task>
  ```

  The push is unforced: origin accepts it only when it moves the register
  forward, onto a descendant of the commit it names. If no clone's register
  names the commit, it is not the factory's; remove it from origin's branch as
  the park report says.

The box side of the same change — one box per attempt, kept boxes, the stamp
labels and the runtime-disk condition — is in
["Keep, resume, cleanup"](operator-guide-sandbox.md#keep-resume-cleanup) of the
sandbox guide, and the decision behind it in
[ADR 0021](../adr/0021-one-box-per-attempt.md).

## Autonomy gate and CI hygiene

Running `serve` unattended raises the stakes on two things covered in a
separate reference rather than here: who is trusted to apply
`gnomish:ready` (doing so is equivalent to authorizing host code execution),
and how CI on `gnomish/*` branches must be locked down (read-only
`GITHUB_TOKEN`, no privileged secrets). See
[`docs/operator-guide-autonomy-gate.md`](operator-guide-autonomy-gate.md)
for both.
