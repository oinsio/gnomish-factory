# Operator Guide: Serve Observability Files and the Dead-Man's-Switch Monitor

<!-- implements FR2, FR3, FR9, FR14, FR15, UX1, UX2, UX3, UX4 of add-serve-observability -->

This is the reference for the `serve` daemon's file-based observability
surface: the local snapshot and ledger files it writes, the log file beside
them, and the external cron monitor pattern documented against them (design
D9). It assumes
[`operator-guide-serve.md`](operator-guide-serve.md) — the feed automaton,
lifecycle, and slot model described there are exactly what the files below
report on.

Nothing here adds a tracker write, a metrics SDK, or an inbound port: the
daemon only publishes local files (add-factory-serve NG3; `add-serve-
observability` G4). Alerting lives entirely outside the daemon, in a cron
script you own and adapt.

## Where the files live

```
~/.gnomish/projects/<name>/serve/<instance>/
  snapshot.json              # overwritten in place, one file, current state
  ledger-2026-08-02.jsonl    # append-only, one file per UTC day
  ledger-2026-08-03.jsonl
```

`<name>` is the registered project the daemon serves (`--dir` resolves it; see
[`operator-guide.md` → *Setting up a project*](operator-guide.md#setting-up-a-project)),
and `~/.gnomish` is the factory home, moved as a whole by `GNOMISH_HOME`. The
directory is keyed by the *configured instance name*
(`factory.instance-name`, default `default`), not by the full per-process
instance id — the name is stable across restarts, so the path an operator or a cron job
points at never moves (FR9). The full instance id (with its per-process
suffix) appears only inside the written data, alongside the host and
factory version, so restarts are still distinguishable by content (design
D2). One `cat`/`jq` of this predictable path answers "alive? busy?" without
touching daemon config or logs (UX1).

Because the path is keyed by the project and the configured name, running two
daemons for one project with the same `factory.instance-name` on one host is a
documented misconfiguration
— they would write the same `snapshot.json` and ledger files, and there is no
cross-process locking to stop them (design D2, FR9). Give every daemon of one
project a distinct configured name (`--factory.instance-name=second`); daemons
of different projects never share a folder.

## `snapshot.json` — the gauge

Atomically overwritten (temp file + rename) on a timer and immediately on
state transitions (FR1). Six sections plus two self-description scalars —
see [`snapshot-v1.reference.json`](../../application/src/test/resources/snapshot-v1.reference.json)
for the exact shape:

| Section     | Answers                               | Key fields                                                                                                                                                            |
|-------------|---------------------------------------|-----------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| `instance`  | "which process wrote this?"           | `instanceId` (full id), `host`, `factoryVersion`                                                                                                                      |
| `lifecycle` | "is the daemon up?"                   | `state` (`running\|draining\|stopping\|stopped`), `reason`                                                                                                            |
| `feed`      | "is it claiming work?"                | `state` (`filling\|idleEmpty\|idleBlocked\|full`), `since`, `lastPollAt`, `openFronts`, `wipLimit`                                                                    |
| `slots`     | "what is it working right now?"       | `capacity`, `entries[]` (`taskId`, `stage`, `attempt`, `since`)                                                                                                       |
| `vitals`    | "are the daemon's own threads alive?" | `heartbeat` (`state`, `lastTickAt`, `heldClaims`), `reaper` (`lastRunAt`, `restartCount`, `intervalSeconds`), `janitor` (`lastRunAt`), `sweep` (see below, or `null`) |
| `tracker`   | "is the tracker reachable?"           | `lastSuccessAt`, `consecutiveFailures`                                                                                                                                |

`vitals.sweep` is the sandbox-lifecycle sweep's entry: `lastTickAt`,
`intervalSeconds` (the sweep's own cadence, the staleness yardstick for
`lastTickAt` — not the top-level one), `counts` (the LAST tick's verdicts, per
category: `checkedAlive`, `keptUnderThreshold`, `stoppedOrphan`, `disposedAged`,
`disposedReconstructible`, `skippedNoVerdict`), `kept[]` (each kept environment's
`taskKey`, `ageSeconds`, `untilReapSeconds`) with `keptTotal` stating any
truncation, `consecutiveSkippedTicks`, and `lastSkipSource` (`tracker` or
`runtime`: where the last tick's last skipped verdict failed, `null` when that
tick skipped nothing — the source the dashboard's stall alarm names; absent from
snapshots written before the field). The entry is `null` until the daemon's
first sweep tick completes, and absent from snapshots written before the sweep
landed — both mean "no sweep data yet", never "a tick that counted zero". The ledger's
`sweepAction` and `sweepTick` lines carry the per-action history the snapshot
deliberately does not.

Everything else stays with its own canon on purpose: ready-queue depth (the
feed does not poll while `full` — the field would lie), per-task detail
(`gnomish status <id>` / the task branch), and history (the ledger, below).
A `judge` acceptance criterion counts as verifiable only if it is concrete
— by the same standard, every snapshot field is a plain identifier, state,
counter, or timestamp, readable without daemon config or source access
(UX1, UX4).

**Self-description and staleness (FR2).** The top two fields,
`writtenAt` (ISO-8601 UTC) and `intervalSeconds`, let a reader compute
staleness from the file alone:

```
stale := (now - writtenAt) > intervalSeconds * k     # k = 3 (design D10)
```

`intervalSeconds` defaults to 30 (`factory.serve.snapshot-interval`); it is
the *maximum* gap between writes — transition writes (lifecycle, feed
state, slot assign/release) only tighten it, never widen it (FR1). `k = 3`
is the documented multiplier for every staleness check in this guide,
including the monitor rules below.

**Degradation is data, not just log lines (UX4).** A dead heartbeat shows
up as `vitals.heartbeat.state = "died"`, a graceful stop as
`lifecycle.state = "stopped"` with a `reason`, and a daemon that has simply
stopped writing shows up as a `writtenAt` that stops advancing — the file
itself is retained on graceful exit, so the last snapshot is always the
final word on how the process left (FR4).

## `ledger-YYYY-MM-DD.jsonl` — the history

Append-only JSONL, one file per UTC calendar day, flushed per line without
fsync; a torn last line after a crash is expected and any reader must skip
it rather than fail (NFR-R2). A live file is never renamed — rotation is
the daemon switching to a new day's filename, so a `tail -F` never chases a
rename (FR14). "Last night" is therefore always 1–2 files, identifiable
purely by the date in the filename — no timestamp parsing needed to find
them (UX2). See
[`ledger-v1.reference.jsonl`](../../application/src/test/resources/ledger-v1.reference.jsonl)
for exact shapes; every line carries `version`, a `type` discriminator, and
the same `instance` block as the snapshot.

| `type`        | Written when                                                                    | Carries                                                                                                                                                  |
|---------------|---------------------------------------------------------------------------------|----------------------------------------------------------------------------------------------------------------------------------------------------------|
| `taskOutcome` | a slot reaches a terminal result (`delivered\|awaitingHuman\|aborted\|revoked`) | `taskId`, `outcome`, `parkReason` (awaitingHuman only), `stage`, `stageAttempts`, `startedAt`, `finishedAt`, `wallMillis`, `pickupRounds`, `pickupTokensByModel`, `taskRounds`, `taskTokensByModel` (see below) |
| `lifecycle`   | daemon start/stop                                                               | `event` (`started\|stopped`), `reason`                                                                                                                   |
| `runSummary`  | drain-run completion only                                                       | `counts` per outcome, `pickupTokensByModel` (the sum of the `pickupTokensByModel` of the `taskOutcome` lines the run wrote), `wallMillis`              |
| `sweepAction` | the sandbox-lifecycle sweep stops or disposes one object                        | `objectName`, `role`, `mode` (`tracked\|manual`), `taskKey`, `category` (`stoppedOrphan\|disposedAged\|disposedReconstructible`), `reason`, `ageSeconds`, `stampInstance` and `stampEpoch` (the instance and claim epoch the object was stamped with — not the writing process's `instance` block; `null` when the object carries none); `guardDenials`, on a removal that read a guard only, the number of denial records the guard held (never a destination; absent when no guard was read) |
| `sweepTick`   | every completed sweep tick                                                      | `counts` per verdict category, including the untouched ones                                                                                              |
| `roundOutcome` | every executor round a slot ran, recorded or not, and every executor check it finished | `taskId`, `stage`, `attempt`, `executor` (`<name>@<version>`, or the executor type alone when it answered no describe; a check's executor by name), `role` (`transform` for a stage round, `verdict` for a check), `status` (`<status>[/<class>]`), `check` (a check's index in the stage's `verify` list, else `null`), `resumedKey` (see below, else `null`), `pendingKey` (a stage round that went pending, see below, else `null`), `severity` (a check's `blocking` or `advisory`, else `null`; an `advisory` check's `failed/infrastructure` is a check that was unavailable while the stage went on) |

**The usage fields of a `taskOutcome` line name their scope.** A line closes one
**pickup** — one handling of the task by one factory process, from the claim to
the terminal result — and a task parked for a human and taken again has one line
per pickup:

- `stage` is the stage the task was in at the result, `null` at the pipeline's
  end or when no recorded state could be read; `stageAttempts` is the
  **attempt** counter of that stage's current visit.
- `pickupRounds` and `pickupTokensByModel` are what this pickup recorded: the
  rounds, and the tokens per resolved model id (`input`, `output`,
  `cacheCreation`, `cacheRead`).
- `taskRounds` and `taskTokensByModel` are what the whole task has recorded at
  the result, every earlier pickup included.

So a sum over lines adds the `pickup…` fields, which count each round once; the
`task…` fields of a task's last line are its total. A pickup that ended outside
the engine (a runner crash, a quarantine) reports the state the task branch
records; where none could be read, its line carries the outcome and the wall
time, a `null` stage and zero usage.

*Limit:* a pickup killed before its terminal result writes no line. Its rounds
appear in no `pickupRounds` or `pickupTokensByModel`, but they are in the
`taskRounds` and `taskTokensByModel` of every later line of the task. So the
`pickup…` fields of a task add up to its last `task…` fields only when no pickup
of it was killed; the ledger is an operator's view, not a billing record.

*Older lines:* a line written by an earlier release has none of the five fields
above: it carries the stage's attempts under an older name and the usage as
`tokensByModel` (the release notes name both). Its `tokensByModel` is the task's whole usage at that
result, not the pickup's, so adding it over lines counts a returned task once per
pickup. Existing files are not rewritten; they age out with the retention below.
The dashboard counts the outcome of such a line and adds none of its tokens.

A `roundOutcome` line carries no tokens: usage stays on the `taskOutcome` line,
so summing the `pickupTokensByModel` of `taskOutcome` lines (as the dashboard's
tokens block does) never counts a round twice. The same round's log line adds the protocol version, the failure
class and the bound a `failed/limit` round reached.

A check's line is written once per check, when it finishes, with the status its
rounds ended on; a check the engine ended — a timeout, an undelivered attempt
commit, an adapter that threw — reads `failed/<class>` in the class the engine
resolved it to, so the line and the verdict agree. When the instance resumed the
check's wait from the round's pending record after another instance stopped,
`resumedKey` holds the first 16 characters of the key it took from that record
(`...` marks a longer key) — the key the registered commit names, a rotation
persisted before the stop included; keys a poll returned after the resume appear
only in the log. Each poll logs its executor, key prefix, elapsed and remaining
time at DEBUG under the task's MDC, and a timeout one INFO line
`pending poll timed out` naming what was still awaited — for `scm-status`, every
expected context still absent.

A stage round whose executor declares `poll` and answers `pending` is polled to
its end before its line is written, at the factory's pending interval (30 s, or
the executor's longer `pollAfter`) and up to the pending ceiling (24 h, counted
from the moment its pending record was first written, so a restart never resets
it). Its line then carries `pendingKey`, the first 16 characters of the key its
`start` returned, and the status the last poll ended on; a ceiling reached
reads `failed/infrastructure`. Its polls log as a check's do. A round resumed
from its pending record by another instance names that key in `resumedKey`
instead.

Objects the sweep left untouched are never itemized — they are counted on the
tick's `sweepTick` line only, so a day of quiet ticks costs one line per tick
rather than one per container on the host.

`EmptyQueue`/`Skipped` results write no `taskOutcome` line — an engine run
happened if and only if spend happened, and spend is what the ledger
records. Overnight totals are one `jq` aggregation away:

```bash
jq -sr '[.[] | select(.type=="taskOutcome")] | group_by(.outcome)
        | map({outcome: .[0].outcome, count: length}) | .[]' \
  ~/.gnomish/projects/widgets/serve/default/ledger-2026-08-0[23].jsonl
```

The tokens those pickups spent, per model, are a second aggregation over the same
lines (lines of the older format have no `pickupTokensByModel` and add nothing):

```bash
jq -s '[.[] | select(.type=="taskOutcome") | .pickupTokensByModel // {} | to_entries[]]
       | group_by(.key)
       | map({model: .[0].key,
              input: (map(.value.input) | add), output: (map(.value.output) | add),
              cacheCreation: (map(.value.cacheCreation) | add),
              cacheRead: (map(.value.cacheRead) | add)})' \
  ~/.gnomish/projects/widgets/serve/default/ledger-2026-08-0[23].jsonl
```

**Retention.** The snapshot writer's tick also sweeps `ledger-*.jsonl`
files older than `factory.serve.ledger-retention-days` (default 30; `0`
means keep forever) — no separate retention process to run (FR15).

## Reading the log

<!-- implements FR8, FR10, FR14 of harden-logging-observability -->

The snapshot and the ledgers above are the *durable* record — they survive a
`kill -9` and they are what a monitor reads. The log file is the
*expendable* one: a days-horizon narrative for a post-mortem, never a data
source for automation (ADR [0004](../adr/0004-logging-policy.md)). This
section is the operator's map of it.

**Where it is.** One rolling file per project and instance, under the
factory home, outside every workspace and every git tree:

```
~/.gnomish/projects/widgets/logs/default.log                # current
~/.gnomish/projects/widgets/logs/default.2026-09-02.0.log   # rolled, 10MB or one UTC day
~/.gnomish/logs/factory.log                                 # commands with no project (project add, project list)
```

Two projects on one host therefore never share a file, and the file is chosen
before the first line is written, by the same owner that places the project's
worktrees and serve folder. Rolling keeps ~7 days and at most 100MB in total;
older segments are deleted oldest-first. Moving the whole factory home
(`GNOMISH_HOME`) moves the logs with it; one environment variable changes the
level for one run, with no rebuild:

| Variable            | Default           | Meaning                                                                                                                                                                                                               |
|---------------------|-------------------|-----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| `GNOMISH_LOG_LEVEL` | `INFO`            | root level for the file and the consoles. A value Logback does not recognize resolves to `DEBUG` — a typo makes the run louder, never quieter. Spring's `logging.level.<logger>` still applies on top for finer grain |

**What reaches the terminal.** The console carries `WARN` and above only —
`ERROR` goes to both stdout and stderr, `WARN` to stdout. Everything from
`INFO` down lives in the file alone, so a quiet terminal during a long run is
the normal case, not a sign the daemon stopped writing.

**Every line carries its correlation.** The pattern puts four MDC keys in
front of the logger name:

```
2026-09-02T14:03:11,204 [gnomish-slot-42] WARN  [taskId=42, stage=implement, attempt=2, component=] c.g.o.g.a.git.MidRoundPushListener - [GF024] ...
2026-09-02T14:05:00,017 [gnomish-worktree-janitor] WARN  [taskId=, stage=, attempt=, component=janitor] c.g.o.g.app.serve.WorktreeJanitor - [GF078] ...
```

So the whole story of one task — including the daemon work done on its
behalf — is one grep:

```bash
grep 'taskId=42' ~/.gnomish/projects/widgets/logs/default.log
```

`stage` and `attempt` narrow it to one pipeline step. `component` names the
long-lived daemon worker that wrote the line — one of `janitor`, `reaper`,
`snapshot`, `sweep`, `heartbeat`, `dashboard` — and is what separates estate-wide work
from task work in a busy file (`grep 'component=reaper'`). Task lines leave it
empty; daemon lines leave the task triple empty unless the work is on behalf
of one task.

**`WARN` and `ERROR` are addressed by code, not by prose.** Every
operator-plane line begins with a stable `[GFnnn]` head drawn from one
catalog (`OperatorEvent`). The code is the contract and the sentence is not:
wording may be rewritten at any time, the code may not, and a retired code is
never reused. Alert rules and greps therefore key on the code:

```bash
LOG=~/.gnomish/projects/widgets/logs/default.log
grep -c '\[GF072\]' "$LOG"   # tracker outage suspected
grep -o '\[GF[0-9]\{3\}\]' "$LOG" | sort | uniq -c | sort -rn
```

`INFO` and `DEBUG` lines never carry a code — extending the catalog downward
would make every diagnostic line a versioned interface. The full code list is
the `OperatorEvent` enum in `:operatorevent`; codes worth knowing by heart are
few, and the second command above is the practical way to find the ones a given
incident produced.

**Retired codes.** A code that is retired keeps its number forever: no later
line reuses it, so an alert rule or a saved grep keyed on it simply stops
matching. Where the line itself lives on under a shared code, the table below
gives the replacement and the `component` filter that narrows the shared code
back to the old line. Every daemon loop now runs on the shared codes, so the
table is complete.

| Retired code                                  | Replacement code                         | `component` filter   |
|-----------------------------------------------|------------------------------------------|----------------------|
| GF067 `STANDING_REAPER_TICK_FAILED`           | GF152 `DAEMON_LOOP_TICK_FAILED`          | `component=reaper`   |
| GF068 `STANDING_REAPER_WORKER_DIED`           | GF154 `DAEMON_LOOP_WORKER_DIED`          | `component=reaper`   |
| GF069 `STANDING_REAPER_BACKOFF_SLEEP_FAILED`  | GF156 `DAEMON_LOOP_BACKOFF_SLEEP_FAILED` | `component=reaper`   |
| GF073 `SANDBOX_LIFECYCLE_TICK_FAILED`         | GF152 `DAEMON_LOOP_TICK_FAILED`          | `component=sweep`    |
| GF077 `WORKTREE_JANITOR_TICK_FAILED`          | GF152 `DAEMON_LOOP_TICK_FAILED`          | `component=janitor`  |
| GF105 `SNAPSHOT_TICK_FAILED`                  | GF152 `DAEMON_LOOP_TICK_FAILED`          | `component=snapshot` |

So an old `grep '\[GF067\]'` becomes
`grep 'component=reaper' "$LOG" | grep '\[GF152\]'`.

### The task summary line

<!-- implements FR4, FR8, FR13, FR14, UX1, UX2 of fix-untruthful-operator-reports -->

Every **pickup** ends with one **canonical task summary** line, written under the
task's `taskId`, so `grep 'taskId=42'` finds it. It is written at INFO for `delivered` and
`awaitingHuman`, and at WARN with the head `[GF109]` for `aborted` and
`revoked`. Every number on it is named by its scope:

```
task summary: outcome=awaitingHuman (ESCALATION: attemptsExhausted), stage=implement, stageAttempts=6, pickup: rounds=6, wall=1 min 15 s, tokens={claude-sonnet-4-5=48210/9120/30544/1290455}; task: rounds=27, tokens={claude-opus-4-1=210004/30117/88012/4100922, claude-sonnet-4-5=301877/60033/150210/9800311}
```

| Field                           | Meaning                                                                                                                                                                     |
|---------------------------------|-----------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| `outcome`                       | `delivered`, `awaitingHuman`, `aborted` or `revoked`; a park adds the park reason (`ESCALATION`, `CHECKPOINT`, `INFRA`) and, for an escalation, its kind in the words of the status document (`attemptsExhausted`, `decisionNeeded`, …) in brackets |
| `stage`                         | the stage the task is in (at a checkpoint, the stage that passed); `pipelineEnd` past the last stage; `none` when the pickup ended with no readable recorded state                                                   |
| `stageAttempts`                 | the **attempt** counter of that stage's current visit                                                                                                                      |
| `pickup: rounds`, `wall`, `tokens` | what this pickup recorded and how long it took; the wall time in the duration form of the usage report (`1 h 2 min`, `59 s`)                                            |
| `task: rounds`, `tokens`        | what the whole task has recorded, every earlier pickup included                                                                                                            |

Tokens are one entry per model in model-id order, `{<model>=<input>/<output>/<cache write>/<cache read>, …}`,
exact figures; a scope with no reported tokens reads `tokens=unreported`, never
zeros. `gnomish status` prints the task's totals in the same words (see
[`operator-guide-inspect.md`](operator-guide-inspect.md)). A pickup that ended
with no readable recorded state carries its outcome and wall time with
`stage=none`, `stageAttempts=0`, `rounds=0` and `tokens=unreported` in both
scopes; a read of the state that failed is logged at WARN (`[GF223]`) before it.

The other lines of a task's story use the same words:

- `run started: position=<stage>, stageAttempts=<n>` opens an engine run; the
  position is a stage name, `awaitingApproval(<stage>)` at a checkpoint, or
  `pipelineEnd`.
- `attempt finished: stage=<stage>, attempt=<n>, result=<result>, position=<position>, stageAttempts=<n>`
  closes one attempt: `attempt` is the attempt that just ended, `position` and
  `stageAttempts` are where the task stands after it.
- `round finished: tokens={…}, summary=…` closes one agent round, its tokens in
  the form above.
- `execution finished: executor=…, …, wallTime=PT41M10S, usage={<model>=<input>/<output>/<cache write>/<cache read> $<cost>, …}`
  closes one executor round; the wall time is in ISO-8601 form, `-` when the
  executor reported none, a model the executor did not price reads `unpriced`
  in place of the cost, and a round with no reported usage reads `usage=unreported`.
- `task finished: outcome=<Completed|Paused|Escalated|Aborted>[, kind=<escalation kind>]` closes the engine's
  run; a `decisionNeeded` escalation adds `decision requested: task=<id>, question=<excerpt>`.
- `task lifecycle commit written for task <id>: event=<word>` marks each lifecycle
  commit on the task branch, the word lower case as the commit subject spells it
  (`started`, `resumed`, `completed`, `escalated`, `cleanup`, `write-confirmed`, …).
  After a delivery, the task's grep shows `event=completed` once and
  `event=cleanup` once.

**Do not build alerting on the log.** It rolls, it can be truncated by a
`kill -9` outside the owned stop sequence, and its wording is not a contract
beyond the codes. Alert on `snapshot.json` (below); read the log afterwards to
find out why.

## The dead-man's-switch monitor (UX3, design D9)

The daemon never alerts itself (NG6) — alerting is an external cron script
that reads `snapshot.json`, evaluates the six rules below, and pings an
outbound healthchecks-style endpoint. The monitor's own *silence* is the
alert: point healthchecks.io (or a self-hosted equivalent) at the script's
cron schedule with a grace period, and a missed run — daemon dead, host
down, script crashed — is caught even if the script itself never gets to
report a specific rule.

```mermaid
sequenceDiagram
    participant Cron
    participant Script as dms-check.sh
    participant Snap as snapshot.json
    participant HC as healthchecks.io

    Cron->>Script: run on schedule (e.g. every 5 min)
    Script->>Snap: read + jq
    alt any rule fails
        Script->>HC: POST /fail (rule name + detail)
        Script->>Script: exit 1
    else all rules pass
        Script->>HC: GET / (success ping)
    end
    Note over HC: no ping within grace period -> HC alerts<br/>(catches a dead script/host too, not only a dead daemon)
```

### The six rules

Each rule reads only snapshot fields; none requires daemon config access
(M1). Every rule is traced to its D9 clause and the field(s) it reads.

1. **Stale `writtenAt` while `running`** — the daemon looks alive in
   `lifecycle.state` but the file has stopped updating: `now - writtenAt >
   intervalSeconds * k` → the writer thread (and therefore the process) is
   dead. Reads `lifecycle.state`, `writtenAt`, `intervalSeconds`.
2. **Occupied slots with heartbeat not `running`** — `slots.entries` is
   non-empty but `vitals.heartbeat.state != "running"` → claims are dying
   under a daemon that is otherwise up.
3. **Long `idleBlocked`** — `feed.state == "idleBlocked"` for longer than a
   configured threshold (`now - feed.since`) → escalations are parked and
   nobody is answering them, so the WIP limit is starving fresh work.
4. **Growing `consecutiveFailures`** — `tracker.consecutiveFailures` is
   non-zero and has not decreased since the previous check → the tracker
   is unreachable; because the counter is fed by every tracker caller
   (feed, heartbeat, reaper — design D12), this fires even while the feed
   is legitimately not polling in `full`.
5. **Stale `reaper.lastRunAt` or growing `restartCount`** — reaping has
   stalled or is crash-looping, so dead claims will linger past their TTL
   instead of being recovered. The staleness yardstick is
   `vitals.reaper.intervalSeconds`, **not** the top-level `intervalSeconds`:
   the reaper ticks on the heartbeat interval (default 300 s), an order of
   magnitude slower than the snapshot writer (default 30 s), so measuring its
   lastRunAt against the writer cadence would fire on every healthy tick.
   Reads `vitals.reaper.lastRunAt`, `vitals.reaper.restartCount`,
   `vitals.reaper.intervalSeconds`.
6. **`heldClaims ≠ slots.entries.length` on two consecutive checks** — the
   heartbeat's claim count and the slot registry's occupancy have drifted
   apart → desync between the two views of "what is this daemon working on."
   A single check's mismatch is normal transition lag (a slot assign/release
   races the heartbeat tick), so the rule fires only when the drift is still
   present on the next run — one cron interval later, which is the "beyond
   seconds" tolerance design D9 asks for. The previous check's drift is
   remembered in the monitor's own state file. Reads
   `vitals.heartbeat.heldClaims`, `slots.entries`.

### Reference script

```bash
#!/usr/bin/env bash
# dms-check.sh <project> <instance-name> <healthchecks-ping-url>
# Dead-man's-switch monitor over serve's snapshot.json (design D9, UX3).
# Requires: bash, jq, curl, GNU date (or gdate on macOS — adjust DATE below).
set -euo pipefail

PROJECT="${1:?usage: dms-check.sh <project> <instance-name> <ping-url>}"
INSTANCE_NAME="${2:?usage: dms-check.sh <project> <instance-name> <ping-url>}"
PING_URL="${3:?usage: dms-check.sh <project> <instance-name> <ping-url>}"
DIR="${GNOMISH_HOME:-$HOME/.gnomish}/projects/${PROJECT}/serve/${INSTANCE_NAME}"
SNAPSHOT="${DIR}/snapshot.json"
STATE_FILE="${DIR}/.dms-monitor-state.json"   # this script's own scratch file, not a daemon file
K=3                                            # design D10 staleness multiplier
IDLE_BLOCKED_THRESHOLD_S=$((30 * 60))          # tune per project's escalation SLA
DATE=date                                      # use `gdate` here on macOS (brew install coreutils)

fail() {
  echo "DMS[$INSTANCE_NAME]: $1" >&2
  curl -fsS -m 10 --retry 3 "${PING_URL}/fail" --data-raw "$1" >/dev/null || true
  exit 1
}

[[ -f "$SNAPSHOT" ]] || fail "snapshot missing: $SNAPSHOT (daemon never started, or wrong path)"

snap=$(cat "$SNAPSHOT")
now=$($DATE -u +%s)
to_epoch() { $DATE -u -d "$1" +%s; }

written_at=$(to_epoch "$(jq -r .writtenAt <<<"$snap")")
interval=$(jq -r .intervalSeconds <<<"$snap")
lifecycle_state=$(jq -r .lifecycle.state <<<"$snap")

# Rule 1 -- stale writtenAt while running -> daemon dead
if [[ "$lifecycle_state" == "running" ]] && (( now - written_at > interval * K )); then
  fail "rule1: writtenAt stale by $((now - written_at))s (limit $((interval * K))s) while running"
fi

slot_count=$(jq '.slots.entries | length' <<<"$snap")
heartbeat_state=$(jq -r .vitals.heartbeat.state <<<"$snap")

# Rule 2 -- occupied slots with heartbeat not running -> claims dying under a live daemon
if (( slot_count > 0 )) && [[ "$heartbeat_state" != "running" ]]; then
  fail "rule2: heartbeat.state=$heartbeat_state with $slot_count occupied slot(s)"
fi

feed_state=$(jq -r .feed.state <<<"$snap")
feed_since=$(to_epoch "$(jq -r .feed.since <<<"$snap")")

# Rule 3 -- long idleBlocked -> escalations not being handled
if [[ "$feed_state" == "idleBlocked" ]] && (( now - feed_since > IDLE_BLOCKED_THRESHOLD_S )); then
  fail "rule3: idleBlocked for $((now - feed_since))s (limit ${IDLE_BLOCKED_THRESHOLD_S}s)"
fi

prev_failures=0
prev_restarts=0
prev_drift=0
if [[ -f "$STATE_FILE" ]]; then
  prev_failures=$(jq -r '.consecutiveFailures // 0' "$STATE_FILE")
  prev_restarts=$(jq -r '.restartCount // 0' "$STATE_FILE")
  prev_drift=$(jq -r '.driftSeen // 0' "$STATE_FILE")
fi

failures=$(jq -r .tracker.consecutiveFailures <<<"$snap")

# Rule 4 -- growing consecutiveFailures -> tracker outage
if (( failures > 0 )) && (( failures >= prev_failures )); then
  fail "rule4: tracker.consecutiveFailures=$failures, not decreasing since last check ($prev_failures)"
fi

reaper_last=$(to_epoch "$(jq -r .vitals.reaper.lastRunAt <<<"$snap")")
reaper_interval=$(jq -r .vitals.reaper.intervalSeconds <<<"$snap")
restarts=$(jq -r .vitals.reaper.restartCount <<<"$snap")

# Rule 5 -- stale reaper.lastRunAt or growing restartCount -> reaping degraded.
# The reaper ticks on its OWN cadence (heartbeat interval, default 300s), not the
# snapshot-write interval -- measure staleness against reaper.intervalSeconds (M1).
if (( now - reaper_last > reaper_interval * K )); then
  fail "rule5: reaper.lastRunAt stale by $((now - reaper_last))s (limit $((reaper_interval * K))s)"
fi
if (( restarts > prev_restarts )); then
  fail "rule5: reaper.restartCount grew $prev_restarts -> $restarts (crash-looping)"
fi

held_claims=$(jq -r .vitals.heartbeat.heldClaims <<<"$snap")
drift_now=0
(( held_claims != slot_count )) && drift_now=1

# Rule 6 -- heldClaims != slots.entries.length on TWO consecutive checks -> desync.
# A single mismatch is normal transition lag (a slot assign/release racing the
# heartbeat tick); only a mismatch that survives into the next run -- one cron
# interval later, the "beyond seconds" tolerance of design D9 -- fails. The prior
# check's drift is remembered in this script's own state file.
if (( drift_now == 1 )) && (( prev_drift == 1 )); then
  fail "rule6: heldClaims=$held_claims != slots.entries.length=$slot_count on two consecutive checks"
fi

jq -n --argjson f "$failures" --argjson r "$restarts" --argjson d "$drift_now" \
  '{consecutiveFailures: $f, restartCount: $r, driftSeen: $d}' > "$STATE_FILE"

curl -fsS -m 10 --retry 3 "$PING_URL" >/dev/null
```

```bash
# crontab: every 5 minutes, well inside the default 30s * k = 90s staleness window
*/5 * * * * /path/to/dms-check.sh widgets default https://hc-ping.com/<uuid> >>/var/log/gnomish-dms.log 2>&1
```

### Success-ping vs explicit-fail: pick one, document the choice

The script above pings `/fail` explicitly on a rule violation and lets the
plain success ping (a lapsed ping) cover host/script death. Two viable
patterns, both outbound-only (NG3, D9):

- **Ping-on-success only** (drop the `/fail` calls, just `exit 1` without
  pinging): simpler script, but healthchecks.io reports every failure mode
  — including a bad rule — identically as "no ping," with no rule name in
  the alert. Debugging starts from re-running the script by hand.
- **Explicit `/fail` + rule name** (as above): the alert payload names the
  failing rule immediately, cutting the "why did it alert" step; the
  tradeoff is one more `curl` call and endpoint to keep working — if the
  network path to the monitor is down, a "fail" you can't send degrades to
  the same silence as the first pattern, so silence must stay the safety
  net either way.

Either choice satisfies UX3: silence remains the ultimate signal, and both
avoid an inbound endpoint on the daemon.
