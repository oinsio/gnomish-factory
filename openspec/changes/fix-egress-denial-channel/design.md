# Design: fix-egress-denial-channel

## Context

See `proposal.md`, "Why", for the six defects and their one cause. The state this design
changes, read from `main` at `9a8b2291`:

- The guard is `mitmdump` at default verbosity with the addon `guard.py`
  (`EgressGuardConfig.SCRIPT`). The addon prints `GNOMISH-EGRESS-DENY <json>` to standard
  output, then sets the 403.
- Two readers run `docker logs --tail 1000 --timestamps [--since <position>]` and scan every
  line for the marker: `GuardDenialReads.read` (the live round's guard) and
  `KeptBox.guardDenials` (a kept box's guard, at resume). Only the first reports saturation.
- A denial's identity is the guard's container id paired with the daemon's timestamp of the
  line. The read position is the same timestamp; it is committed in `state.json` and
  `task.json` as `egressCursor` and offered back to the next round box.
- A box serves one attempt (ADR 0021): `RoundBox.forRound` creates a box per round token, and
  `ContainerEnvironments.roundEnvironment` builds a new guard for it. The live guard is read at
  the round's close or at its failure (`ProgramStageExecutor`, `RoundDenialRead`).

- Every check, a built-in one included, runs through `CheckRound.once`
  (`bootstrap/.../app/CheckRound.java:183`), which binds a `BoundCheck(executor, adoption,
  release)` per try and runs `release` in a `finally`; the environment's denials of a check
  are passed to the result mapping as `List.of()` (`CheckRound.java:196`). The command checks
  of an attempt share one verification box held by `SandboxCheckEnvironmentSource` until
  `chainEnded`; a `program` or `judge` request gets a box of its own, disposed at its close.
- At resume, `ContainerResumePreparation` → `NoSalvageOverVerification.overKeptBoxes` →
  `ContainerRunSupport.salvageLeftovers`/`releaseLeftovers` → `KeptBoxSettlement.settle`, which
  per kept box stops it, reads its guard, salvages, and disposes it. What the guard held that
  no record reports goes to an INFO line.
- The sweep removes an object in one place, `SandboxLifecycleActions.dispose`
  (`SandboxLifecycleActions.java:43`): a guard by its own name, a round box through its key's
  triple, which takes the guard with it.

Facts measured on 2026-12-12 (`design-decisions.md`, "A platform fact is measured on every
platform CI runs"). Environment: Docker Desktop 29.4.0, daemon linux/arm64, `json-file` log
driver, image `mitmproxy/mitmproxy:12` (mitmproxy 12.2.3, Python 3.14.5); the `docker` client
ran as darwin/arm64 and as linux/arm64 (`docker:29-cli`), with equal results. A daemon on a
native Linux host was not measured (Q1 of the proposal; task 9.2 is that measurement).

| Fact | Result |
|------|--------|
| `mitmdump` writes to standard error | No: under denials, an addon exception, a bad request line, an unreachable upstream, 1200 allowed requests, a stop and a restart, standard error held only the addon's own lines |
| The addon's write survives quiet mode | Yes, to either stream |
| `docker logs` separates the streams | Yes, for a running and for a stopped container |
| `--tail` | Counted over both streams together, by the daemon |
| Flood of 1200 allowed requests | Default verbosity: 7274 lines, 0 of 7 denials in `--tail 1000`. Quiet: 7 lines, all present |
| Numbering across `docker stop`/`start` | The addon's counter restarts at 1; the container id does not change |
| Forgery | A plain-HTTP request line reached standard output verbatim with the marker and a JSON body in it |
| A failing hook | `200 Connection established` for a host outside the allowlist |

## Goals / Non-Goals

Design-level only; scope is in the proposal.

- The reader holds no rule about what a foreign line looks like. It knows one thing: a record.
- Nothing about the channel depends on wall-clock time.
- Not designed here: how a denial source other than the addon writes records
  (`add-sandbox-hardening`); the record schema is what such a source will follow.

## Decisions

```mermaid
flowchart LR
    Addon["guard addon<br/>(numbers and types)"] -->|stderr: records| Log["guard container log"]
    Mitm["mitmdump<br/>(errors only)"] -->|stdout| Log
    Log --> Reader["guard record reader<br/>(one owner)"]
    Reader --> Round["round close / failure"]
    Reader --> Kept["kept-box read at resume"]
    Reader --> Check["self-check read-back"]
```

**D1 — The record stream is the guard container's standard error.** (FR1, NFR-S1) The addon
writes records with `sys.stderr.write` and a flush, and nothing to standard output. The reader
takes the standard-error half of `docker logs` and ignores the other half without parsing it.
*Rationale:* the measurement shows `mitmdump` writes nothing there, so the stream has one
writer, and Docker keeps the stream of every line, for a stopped container too.
*Alternative zero:* no separate channel, a stricter parser on the shared one. It removes the
forgery and leaves the eviction, since the window still fills with flow lines.
*Alternative rejected:* a file or a socket in the guard. It gives the same separation and adds
a second read path, a mount or a port, and an owner of rotation.

**D2 — `mitmdump` runs quiet, and that is part of the channel.** (FR1) The guard is launched
with `--set flow_detail=0 --set termlog_verbosity=error`. *Rationale:* the daemon counts
`--tail` over both streams, so a loud standard output evicts records from the window even when
only standard error is parsed. *Alternative rejected:* no `--tail`. The CLI has no stream
selector, so an unbounded read transfers every flow line. *Alternative rejected:* the Engine
API with `stdout=0`. It selects the stream on the daemon's side, and it would be the factory's
first HTTP client of the Docker socket, beside a CLI adapter that owns every other call.

**D3 — A record is one JSON object per line, with a fixed envelope.** (FR2, NFR-S1) Fields:
`gnomish` (the literal `egress`), `v` (`1`), `start` (32 lower-case hex digits minted with
`secrets.token_hex` when the addon loads), `seq` (a positive integer, from 1, incremented for
every record of that start), `type` (`deny`, `selfcheck` or `overflow`), then the type's own
fields: `kind`, `host`, `port`, `method`, `path` for the first two, `suppressed` for the
third. The addon renders with `json.dumps` (ASCII-only output, so one line whatever the
request held). The reader accepts a line only when it parses as exactly one object with no
trailing token, the envelope fields have these shapes, and the type is known; any other line
is counted for the read's one aggregate line (`GUARD_DENIAL_EVENTS_DROPPED`, kept).
*Rationale:* a reader that matches a whole line cannot be fed through a field of another
writer's line. *Alternative rejected:* keep the marker prefix and anchor it to the line start.
It is one more convention to hold in two languages and adds nothing over the envelope.

**D4 — Identity is `(start, seq)`.** (FR3, NFR-R2, NFR-R3) `DenialIdentity` keeps two opaque
strings; its second component is renamed from `eventAt` to `event` and holds the decimal
sequence number. The wire keys of `DenialIdentityDto` (`source`, `at`) do not change, so
documents written before this change parse as they did; their identities pair a container id
with a timestamp and match no new record, which is right, because their guards are disposed.
`ContainerIdSyntax` stays the shape gate of a restored `source`: its pattern admits a start id
and the earlier container ids alike. *Rationale:* the start id is needed because the counter
restarts with the container while the container id stays. *Alternative rejected:* the
container id paired with the number. Two starts of one container would both write number one.

**D5 — Loss is a gap, and the position is in memory.** (FR4, FR11) The reader keeps, per start
id, the last sequence number it returned. A record numbered at or below it is skipped. The
first record seen above it, when not exactly one above, yields a loss marker with the
difference as its count and one WARN line (the code of `GUARD_DENIAL_TAIL_WINDOW_FULL` is
retired; a new constant takes the next free number, `logging.md`). The read still passes
`--tail` as its bound; `--since` and `--timestamps` are no longer passed, and
`GuardLogCursor` is deleted. The saturation rule ("the read returned as many lines as its
cap") is deleted with it. *Rationale:* the count is exact and comes from the writer.
*Alternative rejected:* keep the saturation rule beside the gap. It reports a loss when 1000
lines held every record.

**D6 — The probe is typed once per start, by the addon; the self-check reads it back.** (FR5,
FR6, NFR-S2, NFR-P1) The addon learns the probe destination from its settings file (D9). The
first denial of that host in a start is written with type `selfcheck`; a flag set by that
write makes every later denial of it a `deny`. The reader turns a `selfcheck` record into no
finding. After the denied-destination probe sees the guard's 403, the self-check asks the
reader for the box's records and requires a `selfcheck` record; it retries on the pause the
probe already uses (`GUARD_READINESS_PAUSE`, bounded by `GUARD_READINESS_ATTEMPTS`) and then
fails as `SelfCheckFailedException("denied-host", …)`. *Rationale:* every start of a guard is
followed by a self-check before any gnome-product process runs — the guard has no restart
policy (`GuardCommands.runGuard`), and its starters are the create in `materialize`, which
`SelfCheckedEnvironment` follows with `selfCheck.verify()`, and the `start` (or recreate) of a
stopped or missing guard in `EgressGuard.ensureRunning` (`EgressGuard.java:97–108`), whose one
caller is `EnvironmentSelfCheck.verify` (`EnvironmentSelfCheck.java:99`) before its probes — so the first denial of the probe host is the factory's.
*Alternative rejected:* the reader drops denials of the probe host. A second place then knows
the name, and a gnome's request to it disappears. *Alternative rejected:* the reader treats
the first `selfcheck` record as a baseline and later ones as denials. The kept-box read runs
in another process with no baseline; typing once at the source needs none.
*Alternative rejected:* a per-box random probe name. It protects only a start with no
self-check, which the paragraph above rules out.

**D7 — The cap is the addon's, with overflow records at doubling counts.** (FR8, NFR-C1) The
addon writes at most `denialCap` `deny` records per start (200, the present reader cap, from
the settings file). Each further denial increments a suppressed counter and writes an
`overflow` record only when the counter is a power of two, so ten thousand suppressed denials
are fourteen records. The reader keeps the largest `suppressed` it saw for a start and emits
one finding and one WARN line. `GuardDenialLog.MAX_EVENTS` and its truncation
(`GUARD_DENIAL_LOG_TRUNCATED`, code retired) are deleted. With the cap, one start writes at
most 1 + 200 + 64 records, inside the 1000-line bound. *Rationale:* the writer cannot write
"the final count" at an end it does not know of; a running count at doubling points bounds the
records and loses at most the last half. *Alternative rejected:* an overflow record per
suppressed denial. It is the storm the cap exists to stop.

**D8 — The addon refuses first and fails closed.** (FR9, NFR-S3) `_deny` sets
`flow.response` and then writes. `http_connect` and `request` wrap their decision in
`try/except Exception` and, on a failure, set the same refusal and attempt a `deny` record
whose `kind` is `error`. A failed write is swallowed; the sequence number was taken before
the write, so the reader counts the gap. *Alternative rejected:* `flow.kill()` on a failure.
The client then sees a reset, which the self-check's readiness loop reads as "guard not
answering yet".

**D9 — The addon's two parameters are rendered by Java.** (FR5, FR8) `EgressGuardConfig`
writes `settings.json` beside `allowlist.json`, with `probeHost`
(`EgressSelfCheckProbes.DENIED_PROBE_HOST`) and `denialCap`. *Rationale:* preference 1 of
`manual-sync-pairs.md`: a value both sides read from one place is not a pair.
*Alternative rejected:* the literals in the Python text, checked by an identity spec.

**D10 — The durable read position is deleted.** (FR10, FR12, FR13) After ADR 0021 it does
nothing a recorded identity does not, and it produces defect 6. Duties, read from the code,
each with its carrier (`design-decisions.md`, "A decision that deletes a class lists its
duties"):

| Deleted | Callers today | Duty | Carrier |
|---------|---------------|------|---------|
| `DenialCursor`, `DenialRead.positionAfter`, `TaskExecutionEnvironment.denialCursor` | `EgressGuard.java:221`, `SelfCheckedEnvironment.java:182`, `LeasedEnvironment.java:108`, `WireObservation.java:191`, `ContainerRunSupport.java:137`, `EnvironmentAttemptPersistence.java:178`, `KeptBoxSettlement.java:102,130` | hand the position to the writer of the record it delimits | none: no later read uses it |
| `TaskExecutionEnvironment.restoreDenials`, `DenialRestoration.position`, `RestoredDenials`, `GuardDenialReads.restore` | `ContainerEnvironments.java:117`, `EgressGuard.java:235`, `SelfCheckedEnvironment.java:193`, `LeasedEnvironment.java:113`, `WireObservation.java:196` | (a) start a live guard's read past recorded denials; (b) merge a live read against recorded identities; (c) the "source gone" marker | (a) none: a live guard is new, its log holds no recorded round; (b) none for the same reason — a recorded identity names an earlier start; (c) deleted (FR13) |
| `KeptBoxSettlement.offer`, `readSources` | `ContainerEnvironments.java:117` | keep (c) quiet for a guard the resume read | none: (c) is gone |
| `KeptBoxSettlement.readGuard`'s `since` | `KeptBoxSettlement.java:100` | narrow the kept guard's read | none: the read is bounded by D7, and `RecordedDenialMerge` already drops recorded denials |
| `KeptBoxSettlement.readGuard`'s INFO line of the unreported denials | `KeptBoxSettlement.java:114` | be the only trace of an interrupted round's denials | the task's interrupted-round list (D16); the line stays at DEBUG |
| `DenialCursorSource`, `LifecycleEgressCursor`, `ContainerRunSupport.currentDenialPosition` | `GitObjectsTaskRepository.java:127,149,154,305` | commit the drained position with a `cannotExecute` escalation | none |
| `EgressCursorDto`, the `egressCursor` component of `StateJsonDto` and `TaskJsonDto`, `withEgressCursor` | `StateJsonMapper.java:90`, `TaskLifecycleCommitWriter.java:150,195`, `StateFileWrite.java:79,119`, `EnvironmentRoundDocuments.java:47,51`, `EnvironmentAttemptPersistence.java:174`, `HostPendingCommit.java:87`, `InBoxPendingCommit.java:96`, `GitObjectsTaskRepository.java:212,237,265,305`, `GitTaskRepository.java:225`, `OutcomeClearingTaskJson.java:69` | carry the tip's position through every rewrite | none; readers ignore the field (`TaskStateJson` disables `FAIL_ON_UNKNOWN_PROPERTIES`) |
| The position half of `TipRecordedDenials` (`newest`, `later`, `instantOf`, `restored`) | `ContainerTipReader.java:112` | choose the newer of two committed positions | none |

What stays: `TipRecordedDenials` returns the recorded identities (`RecordedDenialIdentities`),
and `KeptBoxSettlement` is their one consumer, through `RecordedDenialMerge`, to find what a
kept guard holds that no record reports (D16). *Alternative zero* is this decision.
*Alternative rejected:* keep the position for the kept-box read. It narrows a bounded read
whose result reaches only the log, and costs every writer of both documents a parameter.

A kill between a round's read and its record's commit leaves the box kept; the resume reads
that guard from its beginning and records what the tip does not (D16), where the kill windows
of that transition are listed.

**D11 — The port keeps one denial operation.** (FR10) `TaskExecutionEnvironment.readDenials`
returns `List<Denial>`; `DenialRead` and `DenialRestoration` are deleted.
*Alternative rejected:* keep `DenialRead` with one component. A record wrapping one list is
the bag `process-invariants.md` describes.

**D14 — A check's denials are read where its try ends, by one reader.** (FR14, FR15)
`BoundCheck` gains a fourth member, a role interface `TryDenials` with one method returning
`List<Denial>`. `CheckRound.once` calls it after the request and before `release`, best-effort
as `RoundDenialRead` is (NFR-R1), and `engineResult` passes the list where it passes
`List.of()` today. Each binding supplies the role: a per-request box reads that box
(`AgentCheckBinding.guarded` and the `program` binding); a built-in that ran in the chain's
verification box reads the held box through a new operation of `CheckEnvironmentSource`,
empty when the source holds none; a host binding answers empty. The in-memory position of D5
makes two checks in one box read disjoint slices. The denials travel on the check's
`ExecutionResult` to `VerifyOrchestrator.runCheck`, whose `Ran` hands them to `CheckResult`,
which gains a `denials` component; `StateCheckDto` gains the list (absent reads as empty).
A try that answers `pending` puts its denials on `PendingPollRecord`, so the poll that
completes the check, in any process, joins them. Check denials carry identities but are never
merged against: a verification or judge box is disposed, never read again.
*Rationale:* the one place that releases a try's environment is the one place that still has
it. *Alternative zero:* record nothing and rely on the check's own output. A refused request
usually shows in a command's stderr, but not in a judge's verdict, and never as the structured
finding a reviewer filters on. *Alternative rejected:* each executor reads its own
environment. `ShellExecutor`, `FilesExistExecutor`, the `program` executor and the judge would
each hold a copy of the best-effort read. *Alternative rejected:* add them to the attempt's
list with a role tag (the user's rejected option): the report could not say which check was
refused.

**D15 — The verdict and the feedback do not see a check's denials.** (FR15) `failsStage`,
`VerdictDerivation` and the prior-failure feedback read `CheckResult.verdict` only; the new
component is read by the state mapper and the status report. *Alternative rejected:* feed a
check's denial to the retry. The gnome would learn the allowlist's edges from its own probes.

**D16 — The resume records an interrupted round's denials, and the box outlives the read
until it has.** (FR16, FR17, NFR-R4) `task.json` gains `interruptedRoundDenials`, a list of
the denial shape with identities; the domain's task record carries it, and
`RecordedDenialIdentities` reads it beside the attempts' and the escalation's. Settling a kept
box returns the denials the merge kept. When that list is not empty the settlement keeps the
box, guard included, and returns a handle that disposes the boxes it kept; the resume passes
the denials to the write that records it (the `RESUMED` lifecycle commit), and runs the handle
after that commit landed. With nothing to record, the box is disposed at once, guard included,
as today. Box names carry the suffix their creation minted (`KeptBoxes.java:67`,
`BoxName.of(key, suffix)`), so the kept box and the box the resume materializes do not collide.

| Step | Durable effect | Kill after it: the next pickup sees |
|------|----------------|--------------------------------------|
| 1. stop the kept box | container stopped | a kept box; settlement repeats |
| 2. read its guard, merge by the tip's identities | none | the same |
| 3. salvage, when the resume salvages | the salvage commit (existing) | a kept box whose content is on the branch; settlement repeats the read |
| 4. the resume's commit with the list, pushed | the denials are in the record | a kept box whose denials are recorded; the next settlement's merge keeps nothing and disposes it |
| 5. dispose the box, guard included | container, volume, network, guard gone | nothing |

One recovery owner: the resume's settlement, which finds the kept box by its stamp, reads it,
and reaches step 4 or 5. A kept box no resume came for is the aged reaper's, which reads its
guard before removing it (D17); its guard is not removed on sight before that (D18). The second
pass is a no-op by identity. The matrix rows are specs of task 8.4. *Premise to quote before
task 8.2 starts:* the call that writes the `RESUMED` commit after `ContainerResumePreparation`,
with `file:line`; a premise that does not hold comes back through `/opsx:update`.
*Alternative zero:* keep the INFO line. It is the state today, and the operator who reads the
task never sees it. *Alternative rejected:* attach the denials to the next round's record (the
user's rejected option): a resume that ends before a round closes drops them.
*Alternative rejected:* dispose first and accept the window. It is the destructive step before
its receipt (`crash-consistency.md`, item 5). *Alternative rejected:* dispose the box and leave
only its guard until the commit. A guard whose box is gone is an unowned guard, which the sweep
disposes on sight (`ObjectRole.disposableOnSight`, `ObjectRole.java:74–76`;
`SandboxLifecycleDecision.settled`, `:133`), so a kill before the commit loses the denials to
the factory log.

**D18 — A kept box's guard is aged with its box.** (FR17, NFR-R4) Today the sweep decides a
guard on its own: an unowned guard is disposed on sight whatever its box
(`SandboxLifecycleDecision.java:133–146`), so a kept box whose claim has lapsed loses its guard
on the next tick of any instance, before any resume reads it, and FR17 does not hold. The sweep
already governs a box's volume and network by the box's container while one is listed
(`SandboxLifecycleSweep.java:86,132`, design D2 of `add-serve-sandbox-lifecycle`). A guard gets
the same rule: an unowned guard whose environment key names a listed main box container is not
disposed on sight; it is stopped if running and removed only with its box, when the aged reaper
disposes the key's triple, after D17's read. A guard whose key names no listed main box (a check
box's guard, crash residue) is still removed at once. *Rationale:* the guard of a kept box holds
the only copy of an interrupted round's denials until a resume records them, so it is the one
guard that holds durable work; tying it to its box bounds it by the threshold every kept box
already has. *Alternative zero:* leave the matrix as it is and let D17's read be the only trace
of a kept guard the sweep reaches first. The denials then reach the factory log and never the
task, which is the state FR16 exists to end. *Alternative rejected:* refuse to remove a guard
that holds denials (D17's rejected option): a retention bound becomes a leak.

Both lifecycle writers keep the list on every rewrite: it is a component of `TaskJsonDto`, and
a rewrite that builds the document from the tip's copy keeps it without a line of its own; the
spec of task 8.3 drives every rewrite of both media over a tip that holds the list.

**D17 — The sweep reads a guard before it removes it.** (FR18, NFR-O3, NFR-S4)
`SandboxLifecycleActions.dispose` asks `GuardRecords` for the records of the guard it is about
to remove — the named guard, or the guard of the key whose triple it disposes — and, when
there are denials, writes one coded WARN with the task key, the count and the destinations,
and returns the count for the removal's ledger line (`sweepAction` gains `guardDenials`,
absent when no guard was read). An unreadable guard is one DEBUG line and is removed.
*Rationale:* it is the last moment the log exists. *Alternative rejected:* refuse to age a
guard that holds denials. It turns a retention bound into a leak.
*Alternative rejected:* write the destinations to the ledger. The ledger carries no task
content.

**D12 — Sync surfaces.**

- *Touched:* `EgressEntries` ↔ the addon's `_allowed`. The matcher is not edited; the addon
  gains imports and a settings read, so the committed harness
  (`egress-guard/matcher-harness.py`) is updated and `EgressGuardMatcherIdentitySpec` stays
  green (task 2.6).
- *Touched:* `GitAttemptPersistence` ↔ `EnvironmentAttemptPersistence`. The registry row's
  sentence about the denial cursor is rewritten: only the denial identity remains
  environment-side (task 5.6).
- *Deleted with both ends:* `TaskLifecycleCommitWriter.tipStateCursor` ↔
  `StateFileWrite.currentCursor`, and the cursor carry-forward of `GitTaskRepository` ↔
  `GitObjectsTaskRepository`. Both markers go with the code.
- *Deleted:* the `DENY_MARKER` constant spelled in Java and in the addon.
- *New, declared pair with no shared classpath:* the record vocabulary, written by the addon
  (Python inside a Java constant, run in the guard container) and read by the Java reader.
  Preference 1 is not available across that barrier. Both ends carry the marker, the registry
  gets a row, and `GuardRecordWireIdentitySpec` runs the addon's own emitter through the
  committed harness and feeds its lines to the reader, for every record type (tasks 2.5, 5.6).
- *Touched:* `LedgerJsonMapper` ↔ `LedgerAggregator` + `SweepActionAggregator`. The sweep
  action line gains `guardDenials`; both aggregators ignore it, pinned by their specs over a
  line written by the real mapper, and the registry row records it (tasks 8.6, 5.6).
- *Touched:* `GitTaskRepository` ↔ `GitObjectsTaskRepository`. Only the container writer
  appends the interrupted-round list (the host has no guard); both keep it on every rewrite
  (D16, task 8.3).
- *Touched:* `StateJsonMapper`'s check and pending-poll mapping is one implementation read by
  both media; no mirrored edit.
- *Not a pair:* the two guard-log readers become one owner (D13), the probe host and the cap
  have one spelling (D9), and the best-effort read of a try's denials has one caller (D14).

**D13 — Single-owner mechanisms.**

| Owner | Value (type) | Requires | Consumers | Old way removed | Enforced by |
|-------|--------------|----------|-----------|-----------------|-------------|
| `GuardRecords` (new, `:sandbox:docker`): one read of one box's guard | `GuardRecordRead` — denials, loss markers, the overflow finding, whether a `selfcheck` record was seen | the Docker CLI and a box name; no running box, no network, no claim | `GuardDenialReads.java` (live read), `KeptBox.java` (`guardDenials`, for `KeptBoxSettlement.java`), `EgressSelfCheckProbes.java` (read-back), `SandboxLifecycleActions.java` (the sweep's read, D17) | `GuardCommands.guardLogs` becomes callable from the owner only; `GuardDenialLog`'s marker scan and `GuardLogCursor` are deleted; no other file reads `DockerResult` of a `logs` call | `GuardLogReadOwnerSpec` in `:bootstrap`: `guardLogs(` and a `"logs"` argument appear in `sandbox/docker/src/main` in `GuardRecords.java` and `GuardCommands.java` only, each asserted reached |
| `GuardRecord` (new, sealed: `Deny`, `SelfCheck`, `Overflow`): the parse of one line | `Optional<GuardRecord>` | nothing | `GuardRecords.java` | `EgressGuardConfig.DENY_MARKER`, `line.indexOf(marker)`, `MAPPER.readTree` without a trailing-token check | package-private parse with one caller; `GuardRecordWireIdentitySpec` (D12) and a round-trip spec over every type token with the unknown-token arm (`testing.md`, "Every wire vocabulary has a round-trip spec") |
| `EgressGuardConfig`: the addon's settings | `settings.json` | a config directory | the addon; `EgressSelfCheckProbes.java` (the probe host constant it renders) | none existed | `EgressGuardConfigSpec`: the rendered values equal the constants the probes use |
| The addon: the denial cap | records on the stream | — | `GuardRecords.java` (reads the overflow count) | `GuardDenialLog.MAX_EVENTS` and its truncation | the reader holds no count limit; `GuardLogReadOwnerSpec` bans `MAX_EVENTS` |
| `TipRecordedDenials`: the identities the tip records | `Set<DenialIdentity>` | a branch tip source | `ContainerTipReader.java` → `ContainerEnvironments.java` → `KeptBoxSettlement.java` | `DenialRestoration`; `Supplier<DenialRestoration>` parameters become `Supplier<Set<DenialIdentity>>` | the parameter type; the old-way grep of task 5.5 |
| `CheckRound.once`: the read of a check try's denials | `List<Denial>` from `TryDenials` | the try's environment before its release | every site that builds a `BoundCheck`, each supplying the role: `AgentCheckBinding.java:153,161,168` and `ProgramCheckBinding.java:131,139,146` (a per-request box reads that box; a host binding answers empty), `RegistryEntry.java:146` (a built-in's binding: the `TryDenials` built over the `CheckEnvironmentSource` the run holds, so a built-in that ran in the chain's verification box — the command path reaches it through `ShellCommandCheckRunner.java` — reads that held box; `SandboxCheckEnvironmentSource.java` reads it, `HostCheckEnvironmentSource.java` and `RunlessCheckEnvironments.java` answer empty), `CheckDispatch.java:86` (carries the role of the binding it rewraps), `CheckRound.java:80`; `BoundCheck.unboxed` (`BoundCheck.java:42`) keeps the empty role only for an executor with no environment source at all | `engineResult`'s `List.of()`; no executor reads its environment's denials itself | `BoundCheck`'s constructor refuses a missing role; a grep gate in `GuardLogReadOwnerSpec`: `readDenials(` appears in production only in `RoundDenialRead.java`, `CheckRound.java`, the `TryDenials` implementations and the port's implementers |
| `KeptBoxSettlement`: the denials of kept guards no record reports | `KeptGuardDenials` — the denials and the handle that disposes the boxes kept | the Docker CLI, the tip's identities | `ContainerRunSupport.java` (`salvageLeftovers`, `releaseLeftovers`) → `NoSalvageOverVerification.java` → `ContainerResumePreparation.java` → the resume's commit | the INFO line as the only trace; `void` returns of `SandboxRunSupport.salvageLeftovers`/`releaseLeftovers` | the return type: a caller cannot settle without receiving the value |

No decision here claims two values are one by construction, so no flow identity spec is added
beyond the wire identity spec of D12.

## Risks / Trade-offs

- A later mitmproxy writes to standard error → the reader drops and counts every such line
  (D3), and the window can then lose records, which is counted (D5). The end-to-end spec of
  task 9.2 asserts zero dropped lines on the pinned image.
- A daemon configured with a log driver that does not keep streams apart, or with
  `docker logs` unavailable (`none`, some remote drivers) → the self-check's read-back fails
  and the box is rejected, where today the denials would be silently absent. The operator
  guide names the requirement (task 6.3).
- Error-level output of `mitmdump` in quiet mode is buffered and may be large at a stop → it
  cannot become a record; a window it fills is a counted loss.
- The kept-box read loses its narrowing → it reads at most the bound, once per kept box per
  resume.
- Overflow counts are exact only at powers of two → the finding says "at least".
- A kept box with unreported denials lingers with its volume and network until the resume's
  commit, and up to the aged reaper's threshold after a dead resume → that is the bound every
  kept box already has (D16, D18).
- A kept box's guard is no longer removed on sight → it stays a stopped container for as long
  as its box, the same bound (D18).
- The sweep's line can repeat denials the task already records → it says "held", not "lost"
  (NG2 of the proposal).
- A check's denials add a read of the guard log per check try → one bounded `docker logs` per
  try, in box mode only.
- Branches written before this change hold `egressCursor` and loss markers → both stay
  readable and inert (NFR-R2).

## Migration Plan

No operator step. A guard created before the upgrade and kept across it writes the old marker
lines; the resume's read of it finds no record, counts the lines as dropped in one aggregate
line, and disposes the box as today. Rollback is the previous release: it ignores nothing it
needs, since the new documents only lack a field it treated as optional.

`add-sandbox-hardening` is revised through `/opsx:update` after this change is archived: its
new denial sources write records of D3, and its delta for `sandbox/sandbox-egress` is rebased
onto the merged spec. That revision also rewords the scenario "A denial is attributed to the
round whose read collected it" of "Denials are captured as structured findings": since ADR
0021 no round's read collects another box's denial, and this change leaves the requirement
untouched because that change's delta modifies it.

## Open Questions

- The exact wording of the loss and overflow findings is chosen with their specs; it changes
  no requirement.
