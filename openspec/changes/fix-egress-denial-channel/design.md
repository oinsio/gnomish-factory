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
native Linux host was not measured (Q1 of the proposal; the CI run of the end-to-end spec of task 9.1 is that measurement, read by the operator: `tasks.md`, "Operator follow-up").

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
it. (Amended by D20: there were two such places, and the read and the release moved into one
owner that both call.) *Alternative zero:* record nothing and rely on the check's own output. A refused request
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

**D16 — A kept guard is read before its box goes, and what it held is recorded by the tip's
own carrier.** (FR16, FR17, NFR-R4; rewritten 2026-12-13 after task 8.1) `task.json` gains
`interruptedRoundDenials`, a list of the denial shape with identities; the domain's task record
carries it, and `RecordedDenialIdentities` reads it beside the attempts' and the escalation's.

*What task 8.1 found.* The first form of this decision passed the denials "to the write that
records the resume (the `RESUMED` lifecycle commit)". Four premises under it are false.
(1) No commit follows the settlement on the path it was written for: both callers of
`ContainerResumePreparation.prepare` go straight to the engine
(`TakeContainerResumeRunner.java:78-91`, `ContainerResumeOutcomes.java:46-66`).
(2) A `RESUMED` write cannot be added there: `ResumedWriteCheck.requireRecordedOutcome`
(`ResumedWriteCheck.java:38-43`) refuses a tip with no outcome, which is what a round killed
mid-way leaves. (3) Where a lifecycle commit is written, the box is disposed before it, not
after (`ContainerResumeMechanics.java:76-77`, `TakeContainerResumeRunner.java:127-128`,
`ContainerResumeOutcomes.java:101-102`). (4) That disposal reads no guard:
`KeptBoxSettlement.disposeAll` (`KeptBoxSettlement.java:66-68`) is reached from seven sites
through `SandboxRunSupport.disposeExistingEnvironment`, and only `settle` (`:81-88`) reads.
A fifth fact decides the shape of the answer: an interrupted verification is recognised by the
subject of the registered commit and by nothing else (`SnapshotTipCheck.java:94-119`), so a
factory commit stacked on a snapshot or a pending commit would make the next pickup run the
round again instead of verifying it. No commit of this change may land on such a tip. "Such
a tip" is what that one recogniser answers, and nothing wider: a pending-round snapshot with
no pending commit above it, and a snapshot or pending subject the recogniser refuses, are
handed to the ordinary path today (`SnapshotTipCheck.java:118-128`), where a salvage commit
already lands on them; the denials commit lands there the same way. The recogniser's INFO
line for the first of these is then not repeated by the next pickup, whose register names the
denials commit; the round's start is re-driven from the unchanged `state.json` either way.

*The class.* A kept box is removed, or its guard read, by a path that has no record to put
the guard's denials in. Instances: the two interrupted-visit resumes (read, INFO line, box
disposed), the seven `disposeAll` sites (not read), and the resumed verification, whose
decorator states the loss in a comment (`ResumeVerificationStageExecutor.java`, "no denials
either … its guard log died with the unrecorded state commit").

*One owner.* `KeptBoxSettlement` has no disposal that does not read: `disposeAll`, `salvage`
and `release` each stop the box, read its guard, merge by the tip's identities, and return
`KeptGuardDenials` — the denials the merge kept and a handle that disposes the boxes holding
them. A box with nothing to record is disposed at once, guard included, as today; each
operation keeps the box set it selects today (`boxesOf` for `disposeAll`, `boxesBefore` for
the other two). The value has one consumer, `KeptGuardDenialsStep` in `:bootstrap`, built once per
run by `ContainerRunSupport`, the single realization of `SandboxRunSupport`: the three
operations of the port that reach a kept box (`salvageLeftovers`, `releaseLeftovers`,
`disposeExistingEnvironment`) delegate to `ContainerLeftovers`, the only caller of the
settlement outside `:sandbox:docker`, whose every path hands the value to the step
(`settle`, or `handOver` for the release), and their callers — the seven sites and `NoSalvageOverVerification.overKeptBoxes` — are
not edited for the record. The step chooses the carrier from the task's registered commit:

| The registered commit | Carrier | The box |
|-----------------------|---------|---------|
| holds an envelope and is no interrupted verification (a round killed mid-way, a recorded park or abort, `--discard-work`) | the denials commit, below | disposed after the commit landed; a write that fails propagates and the box stays kept |
| is a verifiable interrupted verification, and the operation is `releaseLeftovers` | the resumed round's own attempt record: `releaseLeftovers` returns the list | disposed at once, as today |
| is any other interrupted verification (a pending round), or holds no envelope (a delivered tip after its cleanup commit) | none: one coded WARN line with the task key and what the guard held, as the sweep's line of D17 | disposed |

A write of the first row that adds nothing — the registered commit holds no envelope, or a
concurrent settlement's commit landed between the merge's read and the write and holds every
entry — is reported by the same line, which names both causes since the write's answer cannot
tell them apart, and the box is disposed: nothing is lost in either.

*The denials commit.* A lifecycle commit of the factory's own that rewrites `task.json` and
nothing else. It is the sibling of the tracker-write receipt
(`GitObjectsTerminalCommits.clearPending`, `:87-104`) and lands exactly as that does: the
document is built from the registered commit's envelope with the list appended by identity,
the commit stands on the reading's tip, and the register moves to it over the range above it,
judged for that reading (`LifecycleRange.judged`, then `PairCommitWrite`, whose commit takes
`reading.tip()` as its parent, `PairCommitWrite.java:77-79`). The tip can be above the
register here: a mid-round harvest moves the branch alone (`HarvestAdmission.java:9-12`), and
a salvage whose box `HEAD` is already on the tip writes nothing (`SalvageImport.java:91-93`),
so the denials commit is then the commit that carries the register over that range, as the
salvage or the next lifecycle commit would have. It is *not* built on the registered commit
(`RegisteredCommitWrite`), whose compare-and-swap refuses a branch that moved: that would
stall every resume of such a task or drop the list. The subject is
`gnomish: task interrupted-denials`. The write sits behind a role interface of one operation
that only the container's bare-object writer implements; the host writer has no guard and
gets no method (NG7). `KeptGuardDenialsStep` holds the role, undecorated, in a field of its own — the
lifecycle store takes the same writer inside its push decorator — and pushes the commit
best-effort as `ContainerLeftovers` pushes the salvage commit. The commit
records no outcome, moves no position and consumes nothing, so a pickup that sees it and
nothing after it does what it would do on the tip below (`crash-consistency.md`, item 12). It
is written only when the list adds an identity. A range that fails its judgement, a lost
compare-and-swap and any other failure of the write throw what the receipt throws: every path
that reaches the step writes its own lifecycle commit, or closes a round, over the same pair
next and would fail there for the same cause, so no new stall is added, and the box is still
kept for the pickup that succeeds.

*Two writers in different processes* (`lock-scope.md`, item 7). The step's sequence: read the
pair (no lock); write the blob, the tree and the commit (objects, no lock); one ref
transaction over the branch and the register under the expected values of the reading — the
first and only lock, with compare-and-swap behind it. A second resume of the same task, or a
delivered cleanup, that lands first makes this transaction lose; the loser throws, disposes
nothing, and a later settlement reads the pair again, where the winner's list makes the merge
keep nothing. No step before the transaction takes a lock.

*Every rewrite keeps the list by type.* `TaskJsonMapper.toDto` takes seven parameters
(`TaskJsonMapper.java:89-96`), four of them carried over unchanged from the record the write
read (the context, the base commit, the creation time, the pin); the list would be an eighth,
which `ParameterCountLimit` refuses, and a with-er applied after the call is a step a rewrite
can forget. `toDto` takes the `TaskRecord` it carries over — which gains the list — and the
three components a write decides (the outcome, the last escalation, the pending marker). A
rewrite then cannot drop the list without building a `TaskRecord` that lacks it, and the first
write builds one with an empty list.

*The resumed verification.* `PendingVerification` gains a `denials` component, with its
current constructor kept as the form that supplies the empty list (a Local Default,
`process-invariants.md`), so its 29 construction sites are not edited.
`NoSalvageOverVerification.overKeptBoxes` attaches what `releaseLeftovers` returned, and
`ResumeVerificationStageExecutor.execute` passes them to `ProgramResultMapping.toEngine` where
it passes `List.of()` today (`:116`). They are that round's denials — the round closed, its
read died with the process — so they land in the attempt's own list with the commit that
closes the verification. `ContainerResumePreparation.prepare` under `--discard-work` releases
through `releaseLeftovers` when a verification is registered (`:48-51` reads it first), so the
list has the same carrier there. The box is disposed at once, as `releaseLeftovers` disposes
it today, and the settlement writes the list in one coded WARN line when it hands it over:
no commit can precede the removal on this tip, and a box left kept would be salvaged by a
later resume, against design D22 of `migrate-verify-to-executor-contract` (kept boxes over an
interrupted verification are released unsalvaged). The cost is one window: a second kill
between this read and the verification's closing commit leaves that line as the only trace.

| Step | Durable effect | Kill after it: the next pickup sees |
|------|----------------|--------------------------------------|
| 1. stop the kept box | container stopped | a kept box; settlement repeats |
| 2. read its guard, merge by the tip's identities | none | the same |
| 3. salvage, when the operation salvages and the box holds content | the salvage commit (existing) | a kept box whose content is on the branch; settlement repeats the read |
| 4. the denials commit, when the list is not empty | the denials are in `task.json` at the register | a kept box whose denials are recorded; the next settlement's merge keeps nothing and disposes it |
| 5. dispose the box, guard included | container, volume, network, guard gone | nothing; the caller's own commit, if it writes one, is written as today |

On a tip above its register step 4 also moves the register over the judged range. On an
interrupted verification steps 3 and 4 do not run and step 5 follows the read at once; its one
window is named above. One recovery owner: the settlement, which finds a kept box by its
stamp. The second pass is a no-op by identity (item 13). A commit that landed and whose push
was lost is delivered by the branch's next push, as every closing commit is; the box is not
held for the push.

*Signatures this decision changes* (`design-decisions.md`, "A decision added during
implementation is reviewed before its task runs"). In `:sandbox:docker`:
`void KeptBoxSettlement.disposeAll()`, `void salvage(String branch, KeptWorkSalvage work)`,
`void release()` and the private `void settle(Consumer<KeptBox> last)` return
`KeptGuardDenials`; `void KeptBox.salvage(SalvageHelpers, KeptWorkSalvage)` no longer disposes
the box itself (`KeptBox.java:115-117`) and answers whether the salvage settled, the disposal
moving into the handle; `ContainerEnvironments.salvageKept(String, KeptWorkSalvage)`,
`releaseKept()` and `disposeExisting()` return the value. In `:application`:
`void SandboxRunSupport.releaseLeftovers()` returns `List<Denial>`;
`salvageLeftovers(String taskId)` and `disposeExistingEnvironment()` stay `void`;
`PendingVerification` gains `denials`;
`NoSalvageOverVerification.overKeptBoxes(SandboxRunSupport, Optional<PendingVerification>, String)`
keeps its signature; `ContainerResumePreparation.prepare` keeps its signature and changes the
one arm named above. In `:adapters:git`:
`TaskJsonMapper.toDto(TaskContext, String, Instant, TaskOutcome, EscalationReport, boolean, BasePin)`
becomes `toDto(TaskRecord, TaskOutcome, EscalationReport, boolean)`, in both writers. In
`:bootstrap`: `ContainerRunSupport.disposeExistingEnvironment` goes through
`ContainerLeftovers.disposeKept` to the step; `ContainerRunSupport` was split by
responsibility in the same task (`ContainerLeftovers`, `ContainerRounds`, `ContainerSalvage`,
the step), a split that changes no behaviour. The resume runners are not edited.

*Alternative zero:* keep the INFO line. It is the state today, and the operator who reads the
task never sees it. *Alternative rejected:* write `RESUMED` on a tip with no outcome. It
relaxes the refusal that keeps a checkpoint gate durable (FR7 of
`make-checkpoint-gate-durable`) to record something that is no resume of an outcome.
*Alternative rejected:* carry the list on each caller's own lifecycle commit (`RESUMED`,
the approval, the decision). Five writers would each take a parameter, and the path with no
commit would still need a commit of its own; one carrier written by the step that holds the
box needs neither. *Alternative rejected:* the denials commit on every tip. On a snapshot it
erases the interrupted verification. *Alternative rejected:* teach `SnapshotTipCheck` and the
pending-chain walk to look through the denials commit. Every reader of a commit subject would
need the same exception. *Alternative rejected:* carry the list on the salvage commit. A box
with no content writes none. *Alternative rejected:* attach an interrupted visit's denials to
the next round's record (the user's rejected option): they would be shown as refusals of a
round that did not make them. The resumed verification is not that case: its list belongs to
the round whose record it joins. *Alternative rejected:* dispose first and accept the window
(`crash-consistency.md`, item 5). *Alternative rejected:* dispose the box and leave only its
guard until the commit. A guard whose box is gone is an unowned guard, which the sweep
disposes on sight (`ObjectRole.disposableOnSight`, `ObjectRole.java:74–76`;
`SandboxLifecycleDecision.settled`, `:133`).
*Alternative rejected:* build the denials commit on the registered commit. Named above: a
stall or a loss whenever the tip is above the register. *Alternative rejected:* keep the box
of a resumed verification until its closing commit. Named above: a later resume would salvage
a box that decision D22 of `migrate-verify-to-executor-contract` releases unsalvaged; keeping
only its guard meets the sweep's on-sight rule.
*Left behind:* the denials of a round whose resumed verification is killed again before its
closing commit, and of a pending round's kept box, reach the factory log through the coded
line and no task record. Pickup condition: the change that gives an interrupted verification
a record of its own below the snapshot's subject, or that lets the sweep read a task branch
(NG2). Unverified, and not needed by the rule: whether a box on the seven disposal paths can
hold a denial no record reports; the read is made either way and an empty list writes
nothing.

**D18 — A kept box's guard is aged with its box.** (FR17, NFR-R4) Today the sweep decides a
guard on its own: an unowned guard is disposed on sight whatever its box
(`SandboxLifecycleDecision.java:133–146`), so a kept box whose claim has lapsed loses its guard
on the next tick of any instance, before any resume reads it, and FR17 does not hold. The sweep
already governs a box's volume and network by the box's container while one is listed
(`SandboxLifecycleSweep.java:86,132`, design D2 of `add-serve-sandbox-lifecycle`). A guard gets
the same rule: an unowned guard whose environment key names a listed main box container is not
disposed on sight; it is stopped if running and removed only with its box, when the aged reaper
disposes the key's triple, after D17's read. A guard whose key names no listed main box (a check
box's guard, crash residue) is still removed at once. A guard that carries no ownership
stamp at all (an object of a build before the stamp) keeps the rule it has: it is aged by its
own age and read first (D17), so it loses nothing and needs no new arm. *Rationale:* the guard of a kept box holds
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

- *Touched:* the published api surface. `:gnomish-plugin-api` re-exposes `:domain` and
  `:operatorevent`, and its compatibility gate (`japicmpApiGate`) compares them with a
  committed baseline. This change breaks that surface in three places: `CheckResult`,
  `PendingPollRecord`, `RecordedConsult` and the three `ConsultOutcome` variants gain a
  `denials` component, so their old canonical constructors go (D14, D20);
  `DenialIdentity.eventAt` gives way to `event` (D4); `OperatorEvent` loses the three retired
  codes (D5, D7, D10). By the module's own procedure (`gnomish-plugin-api/README.md`,
  "Versioning") that is one BREAKING move, the eighteenth: the version goes 0.19.0 → 0.20.0
  with its README row, and `compat-baseline/` is regenerated through
  `updateApiCompatibilityBaseline` (task 9.3a). The first form of this decision did not list
  the surface; the root `check` of task 9.4 found it.
- *Touched:* `EgressEntries` ↔ the addon's `_allowed`. The matcher is not edited; the addon
  gains imports and a settings read, so the committed harness
  (`egress-guard/matcher-harness.py`) is updated and `EgressGuardMatcherIdentitySpec` stays
  green (task 2.6). The addon's text moved from `EgressGuardConfig` into its own class,
  `GuardAddon`, so the registry row's end B and its exemption sentence are renamed (D19,
  edit 2).
- *Touched:* `GitAttemptPersistence` ↔ `EnvironmentAttemptPersistence`. The registry row's
  sentence about the denial cursor is rewritten: only the denial identity remains
  environment-side (D19, edit 1).
- *Deleted with both ends:* `TaskLifecycleCommitWriter.tipStateCursor` ↔
  `StateFileWrite.currentCursor`, and the cursor carry-forward of `GitTaskRepository` ↔
  `GitObjectsTaskRepository`. Both markers go with the code.
- *Deleted:* the `DENY_MARKER` constant spelled in Java and in the addon.
- *New, declared pair with no shared classpath:* the record vocabulary, written by the addon
  (Python inside a Java constant, run in the guard container) and read by the Java reader.
  Preference 1 is not available across that barrier. Both ends carry the marker, the registry
  gets a row (D19, edit 3), and `GuardRecordWireIdentitySpec` runs the addon's own emitter
  through the committed harness and feeds its lines to the reader, for every record type
  (tasks 2.5, 5.6).
- *Touched:* `LedgerJsonMapper` ↔ `LedgerAggregator` + `SweepActionAggregator`. The sweep
  action line gains `guardDenials`; both aggregators ignore it, pinned by their specs over a
  line written by the real mapper (task 8.6), and the registry row records it (D19, edit 4).
- *Touched:* `GitTaskRepository` ↔ `GitObjectsTaskRepository`. Only the container writer
  appends the interrupted-round list (the host has no guard); both keep it on every rewrite
  (D16, task 8.3).
- *Touched:* `StateJsonMapper`'s check and pending-poll mapping is one implementation read by
  both media; no mirrored edit.
- *Not a pair:* the two guard-log readers become one owner (D13), the probe host and the cap
  have one spelling (D9), and the best-effort read of a try's denials has one owner with two
  callers, the check round and the consult round (D14 as amended by D20).

**D13 — Single-owner mechanisms.**

| Owner | Value (type) | Requires | Consumers | Old way removed | Enforced by |
|-------|--------------|----------|-----------|-----------------|-------------|
| `GuardRecords` (new, `:sandbox:docker`): one read of one box's guard | `GuardRecordRead` — denials, loss markers, the overflow finding, whether a `selfcheck` record was seen | the Docker CLI and a box name; no running box, no network, no claim | `GuardDenialReads.java` (live read), `KeptBox.java` (`guardDenials`, for `KeptBoxSettlement.java`), `EgressSelfCheckProbes.java` (read-back), `SweptGuardRead.java` (the sweep's read, D17; constructed by `SandboxLifecycleActions.java` only) | `GuardCommands.guardLogs` becomes callable from the owner only; `GuardDenialLog`'s marker scan and `GuardLogCursor` are deleted; no other file reads `DockerResult` of a `logs` call | `GuardLogReadOwnerSpec` in `:bootstrap`: `guardLogs(` and a `"logs"` argument appear in `sandbox/docker/src/main` in `GuardRecords.java` and `GuardCommands.java` only, each asserted reached |
| `GuardRecord` (new, sealed: `Deny`, `SelfCheck`, `Overflow`): the parse of one line | `Optional<GuardRecord>` | nothing | `GuardRecords.java` | `EgressGuardConfig.DENY_MARKER`, `line.indexOf(marker)`, `MAPPER.readTree` without a trailing-token check | package-private parse with one caller; `GuardRecordWireIdentitySpec` (D12) and a round-trip spec over every type token with the unknown-token arm (`testing.md`, "Every wire vocabulary has a round-trip spec") |
| `EgressGuardConfig`: the addon's settings | `settings.json` | a config directory | the addon; `EgressSelfCheckProbes.java` (the probe host constant it renders) | none existed | `EgressGuardConfigSpec`: the rendered values equal the constants the probes use |
| The addon: the denial cap | records on the stream | — | `GuardRecords.java` (reads the overflow count) | `GuardDenialLog.MAX_EVENTS` and its truncation | the reader holds no count limit; `GuardLogReadOwnerSpec` bans `MAX_EVENTS` |
| `TipRecordedDenials`: the identities the tip records | `Set<DenialIdentity>` | a branch tip source | `ContainerTipReader.java` → `ContainerEnvironments.java` → `KeptBoxSettlement.java` | `DenialRestoration`; `Supplier<DenialRestoration>` parameters become `Supplier<Set<DenialIdentity>>` | the parameter type; the old-way grep of task 5.5 |
| `BoundTry` (new, `:bootstrap`; D20): the end of one try — the read of its denials, then its release | `List<Denial>` from `TryDenials` | the try's environment before its release | callers: `CheckRound.java` (`once`), `ConsultRound.java` (the issued request); suppliers of the role: every site that builds a `BoundCheck`, each supplying the role: `AgentCheckBinding.java:153,161,168` and `ProgramCheckBinding.java:131,139,146` (a per-request box reads that box; a host binding answers empty), `RegistryEntry.java:146` (a built-in's binding: the `TryDenials` built over the `CheckEnvironmentSource` the run holds, so a built-in that ran in the chain's verification box — the command path reaches it through `ShellCommandCheckRunner.java` — reads that held box; `SandboxCheckEnvironmentSource.java` reads it, `HostCheckEnvironmentSource.java` and `RunlessCheckEnvironments.java` answer empty), `CheckDispatch.java:86` (carries the role of the binding it rewraps), `CheckRound.java:80`; `BoundCheck.unboxed` (`BoundCheck.java:42`) keeps the empty role only for an executor with no environment source at all | `engineResult`'s `List.of()`; the `finally` of `ConsultRound.java:151-153` that released with no read; no executor reads its environment's denials itself | `BoundCheck`'s constructor refuses a missing role; a grep gate in `GuardLogReadOwnerSpec`: `readDenials(` appears in production only in `RoundDenialRead.java`, `CheckRound.java`, the `TryDenials` implementations and the port's implementers; `.release().run(` appears in `bootstrap/src/main` in `BoundTry.java` only, asserted reached |
| `KeptBoxSettlement`: every removal of a kept box, and the denials of kept guards no record reports (D16) | `KeptGuardDenials` — the denials and the handle that disposes the boxes kept | the Docker CLI, the tip's identities | `ContainerEnvironments.java` (`salvageKept`, `releaseKept`, `disposeExisting`) → `ContainerLeftovers.java`, the one caller outside `:sandbox:docker` → `KeptGuardDenialsStep.java`, the one consumer: it writes the denials commit through the bare-object writer's role and runs the handle (`disposeBoxes()` appears in `:bootstrap` in that file only), or returns the list from `handOver` (a verifiable interrupted verification under `releaseLeftovers`) → `NoSalvageOverVerification.java` → `PendingVerification` → `ResumeVerificationStageExecutor.java` | the INFO line as the only trace; `KeptBoxSettlement.disposeAll` disposing unread; the `void` returns of the three settlement operations; the `List.of()` of the resumed verification's result | the return type: no operation of `KeptBoxSettlement` disposes without returning the value; `GuardLogReadOwnerSpec` asserts `KeptBox::dispose` and `.dispose()` on a `KeptBox` appear in `sandbox/docker/src/main` in `KeptBoxSettlement.java` and `KeptGuardDenials.java` only, reached |

No decision here claims two values are one by construction, so no flow identity spec is added
beyond the wire identity spec of D12.

**D19 — The registry edits are the operator's, on `main`, after the merge.** (D12; no
requirement of its own: it places the registry half of D12.) The pair registry lives in
`.claude/rules/manual-sync-pairs.md`, and no stage of the factory's pipeline may change a path
under `.claude/`: the `implement` and `fix-code` stages each reject one in the working copy and
in the whole branch diff from the merge base (`.gnomish/stages/implement/stage.yaml:90`,
`.gnomish/stages/fix-code/stage.yaml:111`), so that no round can widen what the next round may
do. An edit a human commits on the task branch fails the same checks. So no task of this change
edits the file. The tasks carry what the branch can verify (the markers at both ends, the
identity specs), this decision carries the registry's text, and the operator applies it on
`main` once the change's pull request has merged (`tasks.md`, "Operator follow-up"). Until
then the registry on `main` lags the code by the four edits below, and the markers are the
declaration: `grep -rn "Kept in sync with"` lists both new ends. An audit of this branch reads
this decision as the state of the registry; a registry row that lags by one of these four edits
is no finding against the implementation.

The four edits, against the file as it stands at this change's merge base. If the registry's
tables have moved out of the rule file by the time the operator applies them (to
`docs/sync-pair-registry.md`), the same edits go to the same rows there:

1. *Row `GitAttemptPersistence` ↔ `EnvironmentAttemptPersistence`.* Replace the sentence "The
   denial cursor and denial identity are deliberately environment-side only and are **not**
   part of the synchronized invariant: host mode has no egress guard, so no denial source
   exists to mirror (provenance: `fix-denial-attribution-durability`)." with: "The denial
   identity is deliberately environment-side only and is **not** part of the synchronized
   invariant: host mode has no egress guard, so no denial source exists to mirror (provenance:
   `fix-denial-attribution-durability`). Neither medium writes a read position: the denial
   cursor was deleted with both ends' carry-forward (`fix-egress-denial-channel`, design D10)."
2. *Row `EgressEntries` ↔ the addon's `_allowed`.* End B becomes
   `sandbox/docker/.../environment/GuardAddon` (the addon's `_allowed`). In the invariant, the
   sentence naming the exemption becomes: "`GuardAddon` is the one exemption of
   `EgressGrammarOwnerSpec` for that reason, `EgressGuardConfig` renders only entries
   `EgressEntries.isSandboxEntry` accepts", and the harness sentence gains "which also
   supplies the addon's `settings.json`".
3. *New row, table "Declared pairs with no shared classpath".* End A:
   `sandbox/docker/.../environment/GuardAddon` (the addon's `_emit`). End B:
   `sandbox/docker/.../environment/GuardRecord` + `GuardRecordParse`. Invariant: "the record
   vocabulary of the guard's standard error (design D3, D12 of `fix-egress-denial-channel`):
   one JSON object per line with the envelope `gnomish` = `egress`, `v` = 1, `start` (32
   lower-case hex digits, one per guard start), `seq` (a positive counter of the start), `type`
   ∈ {`deny`, `selfcheck`, `overflow`}, and each type's fields (`deny` and `selfcheck`: `kind`,
   `host`, `port`, `method`, `path`; `overflow`: `suppressed`). The writer is Python inside a
   Java constant and runs in the guard container, where no Java class can, so the two share no
   code. `GuardRecordWireIdentitySpec` in `:sandbox:docker` runs the addon's own emitter
   through the committed harness `egress-guard/hook-harness.py` for every record type and every
   deny kind, and reads each line back through the parse, field by field."
4. *Row `LedgerJsonMapper` ↔ `LedgerAggregator` + `SweepActionAggregator`.* Append: "task 8.6
   of `fix-egress-denial-channel` (FR18, NFR-O3) adds the sweep action line's `guardDenials`
   (the count of denials the sweep read from a guard before it removed it), which both
   aggregators ignore, pinned by their specs over a line written by the real mapper".

Tasks 5.6 and 8.6 compare edits 2–4 with the code as built (class, spec and harness names, the
field's name). A name that differs is corrected in the operator's bullet of `tasks.md`,
"Operator follow-up", which the implementation may edit and which archives with the change; a
task report is deleted by the `cleanup` stage and carries no such correction alone.

*Precedent.* `harden-verification-integrity` met the same wall: its tasks stated "the registry
row is NOT edited on this branch", and the operator registered its pairs on `main` in a commit
of their own (`docs(rules): register the sync pairs of harden-verification-integrity`). There
the sentence lived in a task report, which the `cleanup` stage deletes; here it lives in this
file, which archives with the change.

*Alternative zero: drop the registry edits.* The markers still declare the new pair, but the
registry would then name a deleted mechanism (the denial cursor) in one row and a class that no
longer holds the addon in another, and an audit treats a registry row as if its markers were
present (`manual-sync-pairs.md`, "Initial registry"). Nobody would carry the duty afterwards, so
this is a finding and not an option.

*Alternative rejected: a stage that may edit `.claude/rules/`* (the `archive` stage, or a new
one after the review). Its strength: the registry would land in the same pull request as the
code, with no window and no step to forget. It breaks on the reason the path is forbidden: the
rules are the instructions every later round reads, so a round that may write them may relax
the gate it will be judged by, and a path filter cannot tell a registry row from a rule's text
while both share a file. Borrowed from it: the text is written and reviewed with the change,
so the operator's step is a copy, not a judgement.

*Alternative rejected: tick the tasks with nothing recorded.* The cheapest, and its cheapness
is the skipped work: the registry goes stale without a word.

*Left behind.* Separating the registries (tables of facts about the code, which most changes
touch) from the rules' text (policy, which the gnome must not touch) would let a change carry
its own registry rows. That is a change to `.claude/` and to the commands that read the
registry, so it is the operator's to make on `main`; its pickup condition is the next change
whose tasks need a registry row.

**D20 — A try's end is one operation, and a consult's denials ride its record.** (FR20,
FR21, FR22, UX7; amends D14, 2026-12-13) Task 7.2 built the read of D14 in `CheckRound.once`,
and its sweep found a second site of the same sequence with no read: `ConsultRound.java:148-153`
binds an arbiter's consult through the check half (`RegistryEntry.consulted`,
`RegistryEntry.java:165`; for an agent the same guarded binding a judge check gets), starts the
request and releases the box, and nothing reads `bound.denials()`. The sweep of D17 does not
pick it up: a released box is disposed by its own release, never by the sweep. D14's sentence
"the one place that releases a try's environment" was false when written: there were two.

Three parts.

1. *One owner of a try's end.* A new class in `:bootstrap`, `BoundTry`, holds the sequence both
   sites spell today: run the work over the bound executor, then read the try's denials
   through `RoundDenialRead.ofCheckTry` into the caller's list, then run the release, the read
   and the release each in a `finally`. `CheckRound.once` and `ConsultRound`'s issued request
   both call it and neither spells `release` or the read. This is preference 1 of
   `manual-sync-pairs.md` at the second implementation, and it removes the escape hatch: a
   third releaser has no way to release that skips the read.
2. *The record.* `ConsultOutcome` carries the consult's denials beside its usage, summed over
   the tries of one consult (a retry binds a new box, so a new guard start: the identities are
   distinct by D4). `RecordedConsult` gains `denials` and, unlike the usage it drops, keeps
   them: the asking round's `decision` participant entry is the usage's one carrier, and
   nothing else in the round record could carry the consult's denials without the role tag D14
   rejected. The record lands where it lands today, in the asking round's commit with the
   consult count (D12 of `add-decision-arbiter`), so no new write and no new kill window
   exist. `StateConsultDto` gains the list through `StateDenialMapper`; a document without the
   field reads as an empty list (NFR-R2).
3. *The readers.* `DecisionBuilder.consulted`, `DecisionNeededRender`, the escalation report's
   tracker render and the consult's log line read the outcome's kind and texts only (D15's
   rule, NG4); the status report shows the list on the attempt's `decisionNeeded` stop
   (`StopDto.DecisionNeeded` gains `consultDenials`, and the text render prints it under the
   question).

The line GF218 names the role of the try (`verdict` or `decision`) beside the executor, since
a registry name alone no longer says which kind of request lost its read.

*Kill windows.* None is added. A kill between a consult's end and the asking round's commit
loses the list in memory together with the consult's answer, as it loses a finished check's
today; the resume issues the consult again in a new box. A kill during the consult leaves a
box the sweep reads (D17, NG3).

*Alternative zero:* delete nothing and record nothing. Every consult in a box then drops its
guard's records with the box, and nobody carries the duty. The arbiter reads text the gnome
could shape, so a refused request of the arbiter is the one a reviewer most wants to see.
*Alternative rejected:* a non-goal with a WARN line carrying the count. The refusal would be
visible in the factory log of one machine and absent from the task's record, which is the
state G7 of this change exists to end; and `ConsultRound` would still hold a second copy of
the read. *Alternative rejected:* add the consult's denials to the asking round's list. The
report would attribute to the gnome a request the arbiter made (the role-tag option D14
rejected). *Alternative rejected:* read in `ConsultRound` beside its own `release`, without
the owner. Two copies of a sequence whose whole point is its order, and the third site would
be found the way this one was.
*Left behind:* nothing in production. Fixtures that build a `BoundCheck` and release it by
hand are test code and are not swept.

**D21 — A try that throws answers with its denials.** (FR23, NFR-R1; amends D20, 2026-12-13)
Task 7.7's sweep found that the read of D20 is made and then dropped when the work of a try
throws. `BoundTry.run` (`BoundTry.java:57-68`) reads in its `finally` and lets the exception
out; `InfrastructureRetry.issue` passes a throw unchanged (`InfrastructureRetry.java:27`), so
`CheckRound.java:195` and `ConsultRound.java:163` never reach `tries.denials()`; and the two
catches that turn the throw into an outcome sit in `:domain`, where the list is not in hand:
`VerifyOrchestrator.java:170-180` builds `Failed(INFRASTRUCTURE, …)` with `List.of()`, and
`DecisionTransition.java:193-195` builds `CannotConsult(…, List.of())`. The box is already
released, so the sweep of D17 reads nothing. The class is "a path that read a try's denials
and discards them with the exception"; its instances are the check's start, the check's poll
(`CheckRound.java:177`, the same `tries.run`) and the consult. The stage round is the safe
site: `ProgramStageExecutor.java:157` catches where the round is in hand and
`RoundDenialRead.onFailure` keeps the list.

The owner of the try's end takes the conversion too. Once an environment is bound, no
`RuntimeException` leaves `BoundTry.run`: a throw of the work, or of the release, becomes the
try's answer — a contract result `failed` / `infrastructure` with the reason `no-result`
(never `environment`: a throw is not repeated today and is not repeated now), the factory's
own reason text, and the rendered trace as its details — and the owner writes the one operator
line for it, with the throwable, the executor and the role. The callers are unchanged: they
receive a result, `InfrastructureRetry` does not repeat it, and `tries.denials()` is read on
the line that was unreachable. A throw of `binder.bind()` or of `RegistryEntry.consulted`
happens before any environment exists, holds no denial and propagates as today; the two
catches in `:domain` stay as the backstop for it and carry no denials because none exist.

`RunEndingRefusal` passes `BoundTry` unchanged (D3 of `add-subscription-limit-gate`: the
refusal is the run's, and the request stays unrecorded, so no record exists to carry a list).
When the read before it returned denials, the owner says so in one coded WARN line with the
executor, the role and their number (`crash-consistency.md`, item 15); the destinations stay
out of the log, as in NFR-S4.

*Alternative zero:* leave the throw alone. The denials are lost in the case a reviewer most
wants them: a request that was refused a destination and then fell over. Nobody carries the
duty. *Alternative rejected:* carry the list on the exception to the two catches in `:domain`
(a wrapper type, or a suppressed carrier). Two catch sites in another module would each have
to know the carrier and each could drop it; a third consumer of `BoundTry` would need a third.
*Alternative rejected:* catch in `CheckRound` and in `ConsultRound`. Correct, but it is three
copies of one conversion (start, poll, consult) beside an owner that already holds the
`finally` they depend on.
*Left behind:* the stage round's own run-ending path drops its denials the same way, with no
line; it is outside this change's requirements (FR14–FR23 name checks and consults). Pickup
condition: the next change that edits `ProgramStageExecutor`'s refusal path.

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

No operator step at an upgrade (the registry edit of D19 is a repository step, on `main`,
after the merge). A guard created before the upgrade and kept across it writes the old marker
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
