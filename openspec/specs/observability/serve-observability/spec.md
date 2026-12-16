# serve-observability

## Purpose

Define the `gnomish serve` daemon's file-based observability contract: a
**snapshot** — an atomically overwritten JSON gauge file answering "alive?
what are the slots doing?" — and a **ledger** — an append-only JSONL history
of terminal task outcomes and daemon lifecycle events, with daily UTC
rotation and a retention sweep. The daemon has no inbound HTTP and a tight
tracker write budget, so it must publish state and history as local files
instead of serving a dashboard or spending tracker calls on status.

## Requirements

### Requirement: Snapshot file is written atomically on a timer and immediately on transitions
The serve daemon SHALL write a snapshot file on a configurable interval and
additionally immediately on state transitions (lifecycle, feed state, slot
assign/release, heartbeat state). Transitions set a dirty flag and wake the
single writer thread; only the writer writes. Every write SHALL be atomic:
temp file + rename in the target directory.
**Implements**: FR1 of add-serve-observability

#### Scenario: Timer beat
- **WHEN** the interval elapses with no transitions
- **THEN** the writer overwrites the snapshot with fresh `writtenAt`

#### Scenario: Transition triggers an immediate write
- **WHEN** a slot is assigned between two timer beats
- **THEN** a snapshot reflecting the new slot entry is written without waiting
  for the next beat

#### Scenario: Reader never observes a partial file
- **WHEN** a reader opens the snapshot concurrently with a write
- **THEN** it sees either the previous or the new complete document, never a
  truncated one

### Requirement: Snapshot is self-describing for staleness
The snapshot SHALL carry `version: 1`, `writtenAt`, and `intervalSeconds` so
that a reader computes staleness as `now − writtenAt > k × intervalSeconds`
without access to the daemon configuration.
**Implements**: FR2 of add-serve-observability

#### Scenario: Staleness computed from the file alone
- **WHEN** a monitor reads only the snapshot file
- **THEN** it can decide "stale" using `writtenAt` and `intervalSeconds`

### Requirement: Snapshot content is limited to instance, lifecycle, feed, slots, vitals, tracker
The snapshot SHALL contain the top-level scalars `version`, `writtenAt`,
`intervalSeconds` and exactly the sections `instance` (full instance id,
host, factory version), `lifecycle`, `feed`, `slots`, `vitals`, `tracker`,
and `conditions`. It SHALL NOT contain ready-queue depth, per-task detail, or
configuration beyond `wipLimit`.
**Implements**: FR3 of add-serve-observability; NFR-O3 of add-base-ref-resolution; NFR-O2 of add-sandbox-base-image
**Notes**: `conditions` is the former `remote` section generalized: one entry per daemon condition, the remote's entry first; a reader accepts a snapshot with either spelling (design D19, Sync surfaces).

#### Scenario: Pointers instead of payloads
- **WHEN** an operator needs per-task detail for a slot entry
- **THEN** the snapshot offers only the task id (canon: `gnomish status <id>`
  / the task branch), not stage artifacts or logs

#### Scenario: Remote section names targets, not tasks
- **WHEN** the gate is open and four tasks were released by the outage
- **THEN** the `remote` section shows the target and its gate state, never a
  task id — the released count is on the `remoteOutage` ledger line

#### Scenario: A conditions entry names the precondition, not a task
- **WHEN** the clone ref-format condition is open and two tasks were released by it
- **THEN** the `conditions` section names the condition and its state, never a task id — the released count is on the `daemonCondition` ledger line

### Requirement: Lifecycle state and final stopped record
`lifecycle.state` SHALL be one of `running | draining | stopping | stopped`.
On graceful exit the daemon SHALL write a final snapshot with `stopped` and a
reason, and SHALL NOT delete the file.
**Implements**: FR4 of add-serve-observability

#### Scenario: Graceful stop leaves a stopped snapshot
- **WHEN** the daemon exits via SIGTERM or drain completion
- **THEN** the last snapshot on disk has `lifecycle.state: stopped` with a
  reason

#### Scenario: Crash is distinguishable from stop
- **WHEN** the snapshot is stale
- **THEN** last state `running` means the daemon died, last state `stopped`
  means it exited cleanly

### Requirement: Feed section
`feed` SHALL expose the feed automaton state as `feed.state`, serialized as
`filling | idleEmpty | idleBlocked | full` (factory-serve's Filling /
Idle-empty / Idle-blocked / Full), plus `since` (state entry time),
`lastPollAt`, `openFronts`, and `wipLimit`.
**Implements**: FR5 of add-serve-observability

#### Scenario: Full state without poll freshness
- **WHEN** the feed is in Full
- **THEN** the snapshot shows `feed.state` with `since`, and an old
  `lastPollAt` is not an anomaly

### Requirement: Slots section lists occupied slots plus capacity
`slots` SHALL expose `capacity` and one entry per occupied slot with
`taskId`, `stage`, `attempt`, `since`; free slots have no entries. `stage`
and `attempt` are refreshed via the runner's progress path and MAY lag up to
`intervalSeconds`; entry presence (occupancy) never lags — slot
assign/release are immediate-write triggers.
**Implements**: FR6 of add-serve-observability

#### Scenario: Occupancy at a glance
- **WHEN** 2 of 3 slots run tasks
- **THEN** the snapshot shows `capacity: 3` and two entries; load =
  `entries.length / capacity`

### Requirement: Vitals cover heartbeat, reaper, and janitor
`vitals.heartbeat` SHALL be `state: idle | running | died` with `lastTickAt`
and `heldClaims`; `vitals.reaper` SHALL carry `lastRunAt`, `restartCount`,
and `intervalSeconds`; `vitals.janitor` SHALL carry `lastRunAt`. The feed
and the writer SHALL NOT have vitals entries.
**Implements**: FR7 of add-serve-observability
**Notes**: Feed health lives in `feed`, and `writtenAt` is the writer's pulse; the reaper's `intervalSeconds` lets a reader judge `lastRunAt` staleness from the file alone (M1).

#### Scenario: Heartbeat death is a field
- **WHEN** the heartbeat worker thread dies abnormally and its death handler
  fires
- **THEN** an immediate snapshot write records `vitals.heartbeat.state: died`

#### Scenario: Reaper degradation is a field
- **WHEN** the standing reaper thread dies and is respawned by its supervisor
- **THEN** a subsequent snapshot shows a grown `vitals.reaper.restartCount`

#### Scenario: The reaper's interval is its own cadence
- **WHEN** the reaper ticks on a cadence different from the snapshot-write
  cadence
- **THEN** `vitals.reaper.intervalSeconds` carries the reaper's tick cadence,
  and the top-level `intervalSeconds` carries the snapshot-write cadence

### Requirement: Tracker section exposes outage at a glance
`tracker` SHALL expose `lastSuccessAt` and `consecutiveFailures`, updated on
every tracker-port call by any daemon caller (feed, heartbeat, reaper) — an
outage stays visible while a saturated feed is not polling.
**Implements**: FR8 of add-serve-observability

#### Scenario: Outage visible without logs
- **WHEN** tracker calls have failed repeatedly
- **THEN** `consecutiveFailures` grows and `lastSuccessAt` stops advancing

### Requirement: Sweeper vitals in the snapshot
The snapshot's vitals SHALL carry a sweeper entry: the last tick's completion time, its per-category verdict counts (checked-alive, kept-under-threshold, stopped-orphan, disposed-aged, disposed-reconstructible, skipped-no-verdict), and an inventory of kept environments — each with task key, age, and time remaining until the reap threshold. The inventory SHALL be bounded in size, truncation stated in the snapshot.
**Implements**: NFR-O1 of add-serve-sandbox-lifecycle

#### Scenario: Kept inventory shows what waits for resume
- **WHEN** two escalated tasks left kept environments 2 and 6 days old under a 7-day threshold
- **THEN** the snapshot lists both with their ages and 5-day and 1-day remaining margins

#### Scenario: Skip is visible as its own count
- **WHEN** the last tick could not obtain claim verdicts
- **THEN** the sweeper vitals show the skipped-no-verdict count — distinguishable from a tick where everything was checked alive

### Requirement: Sweep actions in the ledger
Every stop and dispose performed by the sweep or reaper SHALL append one ledger line carrying object name, role, ownership mode, task key, verdict category, reason, and age. Each tick SHALL append one summary line with per-category counts. Untouched objects SHALL never be itemized in the ledger. Sweep lines follow the ledger's existing rotation and retention.
**Implements**: NFR-O2 of add-serve-sandbox-lifecycle

#### Scenario: History answers "what was cleaned yesterday"
- **WHEN** the operator reads yesterday's ledger file
- **THEN** every disposed and stopped object of that day appears with its task, reason, and age, and tick summaries carry the untouched counts

#### Scenario: Hourly ticks do not flood the ledger
- **WHEN** ticks find nothing actionable for a day
- **THEN** the ledger gains only per-tick summary lines, no per-object entries

### Requirement: Files live in a per-instance-name directory stable across restarts
Observability files SHALL live in `GNOMISH_HOME/projects/<name>/serve/<instance>/` —
the snapshot at `snapshot.json`, ledgers under their daily names — keyed
by the registered project and the configured instance name
(`factory.instance-name`, default `default`). The full instance id (with
per-process suffix) SHALL appear inside the data, never in the path.
**Implements**: FR9 of add-serve-observability; FR10 of add-project-registry
**Notes**: Two daemons sharing one project and one configured instance name on a host is a documented misconfiguration; the directory is not locked against it.

#### Scenario: Restart keeps the paths
- **WHEN** the daemon restarts (new instance-id suffix)
- **THEN** snapshot and ledger paths are unchanged and records carry the new
  full id

#### Scenario: Two projects on one host keep separate state
- **WHEN** daemons for projects `widgets` and `gateway` run on one host with the default instance name
- **THEN** their snapshots live in `projects/widgets/serve/default/` and `projects/gateway/serve/default/`, and neither overwrites the other

#### Scenario: The instance id names the project
- **WHEN** a daemon for project `widgets` starts with instance name `default`
- **THEN** its full instance id begins with `widgets-default-`, so a tracker
  comment carrying it names the project

### Requirement: Ledger is typed append-only JSONL with status-report conventions
Each ledger line SHALL carry `version: 1`, a `type` discriminator, camelCase
fields, ISO-8601 UTC timestamps, and the instance identity (full id, host,
factory version).
**Implements**: FR10 of add-serve-observability

#### Scenario: Line self-identifies its writer
- **WHEN** a collector merges ledgers from several hosts
- **THEN** every line is attributable without path context

### Requirement: taskOutcome lines for terminal results carrying a final state
A `taskOutcome` line SHALL be appended for each terminal slot result with a
final state — `outcome` ∈ `delivered | awaitingHuman | aborted | revoked`,
`parkReason` only with `awaitingHuman` — with `taskId`, `stage`, `stageAttempts`,
`startedAt`, `finishedAt`, `wallMillis`, and the usage of the line. A slot ended by an
unclassified throwable SHALL append its line with `outcome: aborted` at the slot
boundary. `EmptyQueue`, `Skipped` and precondition-released results SHALL
NOT produce lines.
**Implements**: FR11 of add-serve-observability; FR18 of add-sandbox-base-image; FR1, FR2 of split-long-spec-requirements; FR6 of fix-untruthful-operator-reports
**Notes**: A released task writes no line for the reason a `Skipped` one writes none: no engine ran and nothing was spent; its episode is the `daemonCondition` line's (design D20).
**Notes**: `stage` is null at the pipeline end.
**Notes**: The usage fields are stated by the requirement "A taskOutcome line separates the pickup from the task".

#### Scenario: Delivered task leaves one line
- **WHEN** a slot delivers a task
- **THEN** one `taskOutcome` line with `outcome: delivered` and its token
  totals is appended

#### Scenario: Lost claim race leaves no line
- **WHEN** a slot ends with `Skipped`
- **THEN** no ledger line is written (no engine run — no spend)

#### Scenario: A crashed slot leaves one line
- **WHEN** a slot's run dies with a throwable no arm classifies
- **THEN** one `taskOutcome` line with `outcome: aborted`, a null `stage`, zero tokens and the slot's wall time is appended before the uncaught-crash event is logged, and the dashboard counts the slot among the aborted

### Requirement: Lifecycle lines record starts and stops
The ledger SHALL record `lifecycle` lines `started` and `stopped` (with a
reason). The `stopped` line SHALL NOT carry run totals.
**Implements**: FR12 of add-serve-observability

#### Scenario: Crash loop visible in history
- **WHEN** the daemon restarts repeatedly on an empty queue
- **THEN** the ledger shows the `started` sequence even though no
  `taskOutcome` lines exist

### Requirement: runSummary only for drain runs
A drain run SHALL append one `runSummary` line (counters by outcome, summed
`pickupTokensByModel`, duration), aggregated in memory at the `taskOutcome` write
point — never by reading the ledger back. The tokens SHALL be the sum of the
`pickupTokensByModel` of the run's `taskOutcome` lines; the line SHALL NOT carry
`tokensByModel`. Standing mode SHALL NOT write `runSummary` on any stop; readers
aggregate `taskOutcome` lines themselves.
**Implements**: FR13 of add-serve-observability; FR15 of fix-untruthful-operator-reports

#### Scenario: Drain boundary gets a summary
- **WHEN** a `--drain` run finishes its last slot
- **THEN** exactly one `runSummary` line follows the outcome lines

#### Scenario: Rounds recorded before the run are not the run's
- **WHEN** a drain run delivers a task that recorded two rounds in an earlier pickup and three in this one
- **THEN** the `runSummary` line's `pickupTokensByModel` holds the tokens of the three rounds

#### Scenario: A task taken twice in one run is counted once
- **WHEN** a drain run parks a task that had recorded no round before it, the task is returned, and the same run delivers it
- **THEN** the `runSummary` line's `pickupTokensByModel` equals the task's tokens, which is the sum of the `pickupTokensByModel` of the run's two `taskOutcome` lines

### Requirement: Daily UTC rotation without renames
Ledger files SHALL be named `ledger-YYYY-MM-DD.jsonl` with the day boundary
in UTC. A live file SHALL never be renamed — rotation is the appender
switching to the new day's name.
**Implements**: FR14 of add-serve-observability

#### Scenario: Overnight history by filename
- **WHEN** an operator asks "what happened last night"
- **THEN** the answer is 1–2 files identifiable by name

### Requirement: Retention sweep is the snapshot writer's duty
On its tick the snapshot writer SHALL delete ledger files older than the
configured retention in days; `0` SHALL mean keep forever.
**Implements**: FR15 of add-serve-observability

#### Scenario: Old ledgers expire
- **WHEN** retention is N days and older files exist
- **THEN** a subsequent writer tick removes them

### Requirement: Observability failures never harm task work
Snapshot or ledger write failures SHALL NOT crash the daemon, fail a task, or
burn a stage attempt — the daemon logs and continues.
**Implements**: NFR-R1 of add-serve-observability

#### Scenario: Disk full
- **WHEN** appending a ledger line throws an I/O error
- **THEN** the slot's task result is unaffected and the daemon keeps serving

### Requirement: Ledger is disposable, write-only history
The daemon SHALL never read the ledger back (no recovery, no compaction);
lines are flushed per line without fsync; readers MUST tolerate a torn last
line.
**Implements**: NFR-R2 of add-serve-observability

#### Scenario: Torn last line after a crash
- **WHEN** a reader hits an incomplete final line
- **THEN** it skips it and processes the rest

### Requirement: One appender serializes concurrent slot completions
All ledger writes SHALL go through one shared appender that appends and
flushes line-atomically under synchronization; no cross-process locking.
**Implements**: NFR-R3 of add-serve-observability

#### Scenario: Simultaneous finishes
- **WHEN** two slots finish at the same moment
- **THEN** the ledger contains two complete, uninterleaved lines

### Requirement: Observability adds no tracker calls and no AI tokens
Producing the snapshot and the ledger SHALL add zero tracker API calls and
zero AI tokens; the only added I/O is local file writes.
**Implements**: NFR-P1 of add-serve-observability

#### Scenario: Write economy unchanged
- **WHEN** the daemon serves the same task load with observability enabled
  and disabled
- **THEN** the steady-state tracker write count is identical

### Requirement: Snapshot and ledger carry no task content or credentials
Snapshot and ledger records SHALL contain only identifiers, states, counters,
timestamps, and token counts — no task content, prompts, or credentials.
**Implements**: NFR-S1 of add-serve-observability

#### Scenario: Field inventory stays leak-free
- **WHEN** the snapshot and ledger reference documents are reviewed field by
  field
- **THEN** every field is an identifier, state, counter, timestamp, or token
  count

### Requirement: Remote section exposes the outage gate at a glance
The snapshot SHALL carry a `conditions` section beside `tracker`, one entry per
daemon condition — the remote (per remote target), the container runtime, the
clone's ref format, the image contract, the box's git floor — reporting
`state` ∈ `closed | open`, `openSince`, `lastError` (the scrubbed cause of the
last failed check or probe), `nextProbeAt`, `consecutiveFailures` (failed
checks and probes since the condition opened), and `lastSuccessAt`.
**Implements**: NFR-O3, UX6 of add-base-ref-resolution; NFR-O2, UX4 of add-sandbox-base-image
**Notes**: The remote's entry carries exactly the fields the `remote` section carried; the scenarios below that name `remote` read the remote's entry of `conditions`.

#### Scenario: Blocked on the remote is a field
- **WHEN** a slot's base refresh fails against an unreachable remote and the
  gate opens
- **THEN** the next snapshot shows `remote[target].state: open`, `openSince`
  set, `lastError` naming the cause without credentials, and `nextProbeAt`
  in the future

#### Scenario: Probes advance the section without claims
- **WHEN** three probes fail while the gate is open
- **THEN** `consecutiveFailures` reads four (the failure that opened the
  gate and the three probes), `nextProbeAt` moves out on
  each failure, `lastSuccessAt` does not advance, and the tracker section is
  unaffected because no tracker call was made

#### Scenario: Recovery clears the section
- **WHEN** a probe succeeds
- **THEN** the immediately written snapshot shows `state: closed`,
  `lastSuccessAt` at the probe time, and `openSince`, `lastError`,
  `nextProbeAt` null

#### Scenario: Old snapshots stay readable
- **WHEN** a dashboard reads a snapshot written before this change, with no
  `remote` section
- **THEN** it renders without error and shows no remote gate

#### Scenario: A closed gate counts no failures
- **WHEN** the gate closes on a successful probe
- **THEN** the snapshot's `consecutiveFailures` for that target reads zero

#### Scenario: A gate transition writes the snapshot at once
- **WHEN** the gate opens, or closes
- **THEN** a snapshot is written immediately, through the same trigger the
  lifecycle transitions use, without waiting for the write timer

#### Scenario: The remote section keeps version 1
- **WHEN** a snapshot carries a `remote` section
- **THEN** its `version` is still `1`

#### Scenario: A snapshot with only the remote section is read as one condition
- **WHEN** a dashboard reads a snapshot written before the conditions section, carrying `remote` alone
- **THEN** it renders the remote's entry as the one condition and shows the others closed

#### Scenario: Every condition kind round-trips the snapshot
- **WHEN** a snapshot is written with every condition kind in every state
- **THEN** the reader returns each kind and state as written, and an unknown kind token is kept as unknown rather than failing the read

### Requirement: remoteOutage lines record each closed outage in the ledger
A `daemonCondition` line SHALL be appended when a condition closes — one line
per episode, never per failure or per probe — with `condition` (the kind;
`remote` carries `target`), `openedAt`, `closedAt`, `durationMillis`,
`probeCount`, `releasedClaims` (slot permits the open condition abandoned
before any claim was attempted) and `lastError`. The remote's line is the
former `remoteOutage` line; a reader SHALL accept both spellings.
**Implements**: NFR-O1, NFR-O3 of add-base-ref-resolution; NFR-O2 of add-sandbox-base-image
**Notes**: A released slot result writes no `taskOutcome` line for the reason a `Skipped` one writes none: no engine ran and nothing was spent.

#### Scenario: One line per outage
- **WHEN** the remote is dead for an hour with forty failed probes and then
  returns
- **THEN** exactly one `daemonCondition` line with `condition: remote` is appended, with `probeCount`
  forty and a `durationMillis` near an hour

#### Scenario: Released task leaves no outcome line
- **WHEN** a slot releases its claim because the base refresh hit the dead
  remote
- **THEN** no `taskOutcome` line is written for that task, and the slot's
  outcome log carries the typed released-on-outage line

#### Scenario: An outage open at stop writes no line
- **WHEN** the daemon stops while the gate is still open
- **THEN** no `daemonCondition` line is appended, the final stopped snapshot
  shows the gate open, and the next daemon starts with a closed gate that
  knows nothing of that outage

#### Scenario: A precondition episode is one line naming its condition
- **WHEN** the box-git-floor condition opens, two slots release on it, and it closes after six probes
- **THEN** exactly one `daemonCondition` line with `condition: boxGitFloor`, `releasedClaims` two and `probeCount` six is appended, and no `taskOutcome` line for the released tasks

#### Scenario: Old remoteOutage lines still aggregate
- **WHEN** the dashboard aggregates a ledger written before this change, carrying `remoteOutage` lines
- **THEN** each is counted as a closed remote episode, exactly as a `daemonCondition` line with `condition: remote` is

### Requirement: Snapshot writer survives the death of its thread
The snapshot writer SHALL be respawned when its thread dies, so that the
snapshot keeps being written while the daemon runs. A single death SHALL be
followed by a write within two snapshot intervals, inside the dashboard's
staleness window, so the dashboard does not report the daemon as dead. Every respawn SHALL be logged at ERROR.
**Implements**: FR6, NFR-O1 of supervise-daemon-loops-and-embed-dashboard

#### Scenario: Writer death is not a dead daemon
- **WHEN** the snapshot writer's thread dies once while the daemon serves
- **THEN** a new snapshot is written within two snapshot intervals and the
  dashboard shows no dead-daemon alarm

#### Scenario: Interrupted writer does not spin
- **WHEN** the writer's thread is interrupted without a stop
- **THEN** the next snapshot write happens on the normal timer or trigger, not
  in a tight loop

### Requirement: The final stopped snapshot is the last write across respawns
After the shutdown's final `stopped` write, no further snapshot write SHALL
occur, even if the writer's thread died and a respawn was pending when the
stop began.
**Implements**: FR7 of supervise-daemon-loops-and-embed-dashboard

#### Scenario: Death racing the final write
- **WHEN** the writer's thread dies and the stop begins during the respawn
  backoff
- **THEN** the snapshot file's last content is the final `stopped` record

### Requirement: Guard denials found by the sweep are counted in the ledger
The ledger line of a removal that read a guard SHALL carry the number of denial records the guard held, and SHALL carry none of their destinations.
**Implements**: NFR-O3, NFR-S4 of fix-egress-denial-channel
**Notes**: The ledger carries no task content; the destinations are in the factory log, under the task key.

#### Scenario: A removal that found denials carries their count
- **WHEN** the sweep removes a guard that held two denial records
- **THEN** that removal's ledger line carries the count two and no host name

#### Scenario: A removal that read no guard carries no count
- **WHEN** the sweep removes an object that is not a guard, or a guard it could not read
- **THEN** the ledger line carries no count, and a reader of an older line without the field reads it the same way

### Requirement: A taskOutcome line separates the pickup from the task
A `taskOutcome` line SHALL carry `pickupRounds` and `pickupTokensByModel`, the rounds and
tokens of the pickup the line closes, and `taskRounds` and `taskTokensByModel`, those of the
whole task at that moment. It SHALL NOT carry `attemptsUsed` or `tokensByModel`.
**Implements**: FR5, FR6 of fix-untruthful-operator-reports
**Notes**: `stageAttempts` is the attempts used in the stage the line names, never the task's.

#### Scenario: Two pickups of one task add up to the task
- **WHEN** a task is parked after two rounds and delivered by a later pickup after three more
- **THEN** the two lines carry `pickupRounds` 2 and 3, the second carries `taskRounds` 5, and the two `pickupTokensByModel` add up to the second line's `taskTokensByModel`

#### Scenario: The retired fields are not written
- **WHEN** any `taskOutcome` line is appended
- **THEN** it carries neither `attemptsUsed` nor `tokensByModel`

#### Scenario: A crashed slot has spent nothing it can name
- **WHEN** a slot's run dies with a throwable no arm classifies
- **THEN** its line carries `pickupRounds` 0, an empty `pickupTokensByModel`, and task fields of zero rounds and no tokens

#### Scenario: A pickup after a killed one does not claim its rounds
- **WHEN** a pickup is killed after recording one round, and a later pickup records two more and parks
- **THEN** the later line carries `pickupRounds` 2 and `taskRounds` 3

### Requirement: A taskOutcome line of a pickup ended outside the engine
The `taskOutcome` line of a slot result ended outside the engine, by a runner crash the abort
protocol ends or by a quarantine, SHALL take its `stage`, `stageAttempts` and usage from the
state the task branch records. Where that state cannot be read, the line SHALL still be
appended, with a null `stage` and zero usage.
**Implements**: FR16 of fix-untruthful-operator-reports

#### Scenario: A crash the abort protocol ends keeps the recorded rounds
- **WHEN** a slot's run records two rounds and then dies with an uncaught failure that the abort protocol ends, and a later pickup records one more round and parks
- **THEN** the first line carries `outcome: aborted`, the stage the branch records and `pickupRounds` 2, the later line carries `pickupRounds` 1 and `taskRounds` 3, and the two `pickupTokensByModel` add up to the later line's `taskTokensByModel`

#### Scenario: A result with no readable state still leaves a line
- **WHEN** a slot's run ends in a runner crash the abort protocol ends, and the read of the task's recorded state does not run to its own exit
- **THEN** one `taskOutcome` line with `outcome: aborted`, a null `stage`, zero usage and the slot's wall time is appended
