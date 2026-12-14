# Proposal: fix-egress-denial-channel

## Why

The egress guard's denial record shares its channel with two other writers, and the factory
reads that channel as if only denials were in it. The guard container's standard output holds
the addon's denial lines, `mitmdump`'s own flow log (one or more lines per allowed request,
so its volume is chosen by the gnome), and, indirectly, the factory's own self-check probe,
whose denial is indistinguishable from a gnome's. The reader takes the last 1000 lines of
that output and searches each line for a marker.

Six defects follow from that one cause:

1. **Allowed traffic evicts denials.** A round with more than 1000 lines of allowed traffic
   reads no denial at all (observed on a container run of 2026-10-28; reproduced on
   2026-12-12: after 1200 allowed requests, 0 of 7 denials were inside the window).
2. **The factory's probe is reported as the gnome's denial.** Since a box serves one attempt
   (ADR 0021), every round's first read starts at the guard's start and includes the
   self-check's denied request.
3. **A gnome can evict a real denial on purpose**, by the same mechanism as 1.
4. **A second reader of the same log reports no loss.** The read of a kept box's guard has no
   saturation check.
5. **A gnome can forge a denial.** `mitmdump` prints a plain-HTTP request line verbatim, the
   marker is matched anywhere in a line, and the marker with a JSON body inside a URL reached
   the log unchanged in the 2026-12-12 measurement.
6. **A retry reports a loss that did not happen.** The durable read position names the guard
   of the previous attempt's box; the next attempt's box has a new guard, so the position
   never applies, and when the earlier attempt recorded a denial the reader adds a "denial
   source is gone" loss marker, although that guard was read in full. (Found by reading the
   code; no container run was available to confirm it.)

A side finding of the measurement belongs to the same component: an exception in an addon hook
lets the connection through (`200 Connection established` for a host outside the allowlist),
and the addon writes its record before it sets the refusal.

`add-sandbox-hardening` adds new denial sources to the same record. It must build on a channel
that holds, so this change lands first.

## What Changes

- **ADDED** A denial channel of its own: the guard writes typed records, one whole line each,
  numbered by the guard, on a stream nothing else writes to.
- **ADDED** Counted loss: a gap in the guard's numbering is the loss, with its exact size.
- **ADDED** The self-check's probe is typed at the source and read back by the self-check; it
  is never a denial finding.
- **ADDED** A cap on denial records at the source, with a counted overflow record.
- **ADDED** A guard that fails closed: the refusal precedes the record, and a failing hook
  refuses.
- **ADDED** The denials of verification and judge boxes are recorded with the check that ran
  there.
- **ADDED** The denials of a round no factory process finished are recorded by the resume, in
  a list of their own in `task.json`; a kept guard is removed only after that record landed.
- **ADDED** The sweep reads a guard before it removes it and reports what the guard held.
- **MODIFIED** One owner reads guard records; the read of a kept box's guard goes through it.
- **MODIFIED** Denial identity is the guard start's id and the record's sequence number.
- **REMOVED** **BREAKING** (internal contract only) The durable denial read position: the
  `egressCursor` field of `state.json` and `task.json` is no longer written, and the
  environment port no longer exposes a cursor or accepts an offered one. Documents that carry
  the field stay readable.
- **REMOVED** The "denial source is gone" loss marker.

Sequencing: this change is sequenced before `add-sandbox-hardening`, whose new denial sources
write through the record channel defined here; that change is revised after this one lands.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `sandbox/sandbox-egress`: the denial channel, counted loss, the typed self-check probe, the
  source cap, the fail-closed guard, the single read owner; the read-position, identity and
  loss requirements are replaced.
- `sandbox/execution-environment`: the port exposes denial findings only; the read-position
  requirement is removed; identity is redefined.
- `git/git-task-persistence`: the two denial-cursor requirements are removed; the identity
  wording of the denial records changes; a lifecycle rewrite carries no field forward.
- `lifecycle/task-branch-contract`: the classifier's reader list names the recorded-denial
  read instead of the cursor restore.
- `sandbox/sandbox-lifecycle`: a guard is read before the sweep removes it, and a kept box's
  guard is aged with its box instead of being removed on sight.
- `observability/serve-observability`: the ledger line of such a removal counts the guard's
  denial records.
- `observability/status-report`: a check's denials, a consult's denials and the
  interrupted-round denials are shown.

## Goals

- G1: A denial the guard issued is read back whatever else the guard's process printed.
- G2: Nothing the box sends can become a denial record, remove one, or hide one without the
  loss being counted.
- G3: A report shows the gnome's denials only; the factory's own probe is never among them.
- G4: Every loss the factory reports is a real one, with its size.
- G5: One implementation reads guard records.
- G6: The read position stops being durable state.
- G7: A denial is recorded for every box the factory creates, under the thing that was
  refused: the round, the check, the arbiter's consult, or the round nobody finished.

## Non-Goals

- NG1: New denial sources (TLS interception, credential stripping, L7 rules). They stay with
  `add-sandbox-hardening` (NG3 of `fix-denial-attribution-durability`), which writes them
  through this channel.
- NG2: Telling recorded denials from unrecorded ones in the sweep's read. The sweep reads no
  task branch, so it reports what the guard held. Pickup condition: the change that lets the
  sweep read a task branch.
- NG3: Recording in the task the denials of a verification or judge box whose process died
  mid-check. Such a box is disposed, never salvaged; its guard's denials reach the factory log
  through the sweep's read (FR18) and no task record. Pickup condition: the change that
  resumes an interrupted check in its own box. (The denials of a check that ran to its answer,
  NG4 of `fix-denial-attribution-durability`, and of a round no process finished, NG5 of that
  change, are taken up here: FR14–FR17.) The box of an arbiter's consult is such a box: when
  the process dies before the asking round's commit, the consult's denials reach the factory
  log through the same read and no task record, under the same pickup condition.
- NG4: Gating on denials, and rendering them in the tracker (NG1, NG2 of
  `fix-denial-attribution-durability`), unchanged.
- NG5: A file or a socket inside the guard as the channel. The second stream of the container
  log gives the same separation with no new reader and no rotation owner.
- NG6: Changing what the guard allows or denies. The allowlist matcher is untouched.
- NG7: A host-mode twin. Host mode has no guard and no denial source.

## Users & Scenarios

- U1: An operator reviewing a finished task reads its denials in `gnomish status` and trusts
  that an empty list means the gnome was refused nothing.
- U2: An operator reviewing a retried stage sees no loss marker unless records were lost.
- U3: A gnome that floods the guard with allowed or denied requests changes nothing about
  which denials the report holds, beyond a counted overflow.
- U4: A factory instance resuming a task on another machine reads the kept guard once and
  reports nothing twice.

## Requirements

### Functional

- FR1: The guard SHALL write every denial as a record on a stream of its container log that
  no other writer uses, and the guard process's own output SHALL be reduced to errors.
- FR2: A record SHALL be one whole line of a fixed schema carrying the id of the guard start
  that wrote it and a sequence number that start assigned; the reader SHALL accept a line only
  when the whole line is such a record read from that stream, and SHALL count every other
  line it drops.
- FR3: A denial's identity SHALL be the pair of the guard start's id and the record's sequence
  number, and merges against recorded denials SHALL use it.
- FR4: A gap in the sequence numbers of one guard start SHALL be reported as a loss marker
  naming the number of records lost; no loss SHALL be inferred from the size of a read.
- FR5: The first denial of the self-check's probe destination in a guard start SHALL be
  written as a record typed as the self-check's own, and SHALL never become a denial finding;
  every later denial of that destination in the same start SHALL be an ordinary denial.
- FR6: The self-check SHALL read its own record back through the denial channel, and SHALL
  reject the box when the record does not arrive.
- FR7: One component SHALL read guard records; the live round read, the read of a kept box's
  guard and the self-check's read-back SHALL all go through it, with the same acceptance and
  the same loss accounting.
- FR8: The guard SHALL write at most a fixed number of denial records per start; beyond it,
  it SHALL write overflow records that carry the running count of suppressed denials, bounded
  in number, and the report SHALL carry one finding stating the last count read as a lower bound.
- FR9: The guard SHALL set the refusal before it writes the record, and a hook that fails
  SHALL refuse the request it was deciding.
- FR10: No document the factory writes SHALL carry a denial read position, and the
  environment port SHALL neither expose one nor accept one.
- FR11: Repeated reads of one live guard in one process SHALL return each record once.
- FR12: The resume's read of a kept box's guard SHALL merge by the identities the branch tip
  records and SHALL log what no record reports, with no position.
- FR13: The "denial source is gone" loss marker SHALL be removed.
- FR14: When a check request ends, the factory SHALL read the guard of the box the request
  ran in, and the denials read SHALL belong to that check alone, also when several checks
  share one box.
- FR15: A check's result SHALL carry its denials, those of its requests that answered
  `pending` included; they SHALL change no verdict and enter no retry feedback.
- FR16: Before a factory process removes a kept box, it SHALL read the box's guard, and the
  denials no record reports SHALL be recorded once each: in a list of the task's own, by a
  commit of the factory's own written before the box is removed; or, when the task's
  registered commit is an interrupted verification, with the round whose verification is
  resumed, and in one coded line.
- FR17: A kept guard holding denials no record reports SHALL be removed by a factory process
  only after the commit that records them landed, wherever a commit can be written: every
  tip that holds the task's record and is no interrupted verification.
- FR18: Before the sweep or the aged reaper removes a guard, it SHALL read the guard's
  records and report the denials it held.
- FR19: The status report SHALL show a check's denials under that check and the
  interrupted-round denials for the task.
- FR20: When a request of an arbiter's consult ends, the factory SHALL read the guard of the
  box the request ran in, and the asking round's record of that consult SHALL carry the
  denials of all the consult's requests. They SHALL change no decision, SHALL enter no text
  the gnome receives and SHALL not be rendered in the tracker.
- FR21: An environment bound for one request of a check or of a consult SHALL be released by
  one operation, which reads the environment's denials before it releases it; no caller SHALL
  release such an environment otherwise.
- FR22: The status report SHALL show a consult's denials with the decision request the
  consult answered, apart from the round's denials.
- FR23: A request of a check or of a consult that throws after its environment was bound
  SHALL end as an infrastructure failure of that request which carries the denials read from
  the environment; a refusal that ends the run SHALL pass unchanged, and the denials read
  before it SHALL be reported in one coded line.

### Non-Functional: Performance

- NFR-P1: The self-check adds at most one bounded read of the guard log per box, and the
  round's close keeps its one read.

### Non-Functional: Reliability

- NFR-R1: An unreadable guard log SHALL fail no round, attempt or report (unchanged).
- NFR-R2: A `state.json` or `task.json` written before this change, with a read position and
  with identities of the earlier shape, SHALL stay readable under contract v1.
- NFR-R3: A restart of the guard container SHALL not make two records share an identity.
- NFR-R4: A kill at any point of the resume's settlement SHALL lose no denial and record none
  twice.
- NFR-R5: A guard that cannot be read SHALL block no removal and no resume.

### Non-Functional: Observability

- NFR-O1: Lines dropped by the reader SHALL be reported in one aggregate line per read.
- NFR-O2: A loss and an overflow SHALL each reach the report as a finding and the factory log
  as one coded line.
- NFR-O3: The sweep's report of a guard's denials SHALL be one coded line naming the task key,
  and the ledger line of the removal SHALL carry their number.

### Non-Functional: Security

- NFR-S1: Text chosen by the box SHALL reach the record stream only as an encoded string
  field of a record the guard composed.
- NFR-S2: A process in the box SHALL have no way to produce a record typed as the
  self-check's after the self-check has run.
- NFR-S3: A failure inside the guard's decision SHALL never open a connection.
- NFR-S4: The ledger SHALL carry the number of a guard's denials and none of their
  destinations.

### Non-Functional: Cost

- NFR-C1: The number of records one guard start can write SHALL be bounded, so the read of a
  guard is bounded whatever the box sends.

## Operator Experience Criteria

- UX1: A round in which the gnome was refused nothing shows no denial in `gnomish status`.
- UX2: A loss marker reads as a count: how many records of which guard start were not read.
- UX3: A denial storm shows the capped denials and one finding saying at least how many more
  the guard suppressed.
- UX4: A retried attempt shows no loss marker when nothing was lost.
- UX5: A check that was refused by the guard shows the refusal under its own name.
- UX6: A task resumed after a dead round shows what that round was refused.
- UX7: An arbiter that was refused by the guard shows the refusal with the decision request
  it answered.

## Success Metrics

- M1: A round with 1200 allowed requests and 7 denied ones reports 7 denials, on the Linux CI
  runner as well as on a macOS workstation.
- M2: A plain-HTTP request whose URL carries a complete record text yields 0 findings.
- M3: A round with no gnome denial records 0 denials in `state.json`.
- M4: A second attempt after an attempt that recorded a denial carries 0 loss markers.
- M5: 10 000 denied requests in one round yield at most the cap's number of denial findings
  and one overflow finding whose count is more than half of the rest and never above it.
- M6: A hook that raises refuses the request: the client receives the guard's refusal, never
  a tunnel.
- M7: No production source writes `egressCursor`; the grep is empty.
- M8: A command check refused once shows 1 denial under that check and 0 under the round.
- M9: A round killed after one denial, then resumed, leaves 1 entry in the task's
  interrupted-round list; a resume killed between its read and its commit, then repeated,
  leaves the same 1.
- M10: A consult refused once shows 1 denial with its decision request, 0 under the asking
  round and 0 under every check; `grep -rn '\.release()\.run(' bootstrap/src/main` names one
  file.

## Open Questions

- Q1: The stream facts were measured against one daemon (Docker Desktop 29.4.0, linux/arm64)
  through a macOS and a Linux client. A daemon on a native Linux host is unmeasured; the
  end-to-end spec of this change is the measurement, and CI is where it runs.
- Q2: Which error-level lines `mitmdump` can still be made to print in quiet mode is not
  enumerated. They cannot become records; if they fill the read window, the gap is counted.

## Impact

- `:sandbox:docker` — the addon, the guard's launch arguments, the record reader, the
  self-check, the kept-box read; the cursor classes are deleted.
- `:sandbox:core` — the port loses `denialCursor` and `restoreDenials`; `readDenials` returns
  the denials.
- `:domain` — `DenialIdentity` is redefined.
- `:gnomish-plugin-api` — the re-exposed surface breaks (records gain `denials`,
  `DenialIdentity.eventAt` becomes `event`, three operator event codes go): version 0.19.0 →
  0.20.0, baseline regenerated.
- `:adapters:git` — every state and task writer loses its cursor parameter; the tip read
  offers identities only.
- `:adapters:agent`, `:bootstrap` — callers of the changed port and of the tip read; the
  check round reads its try's denials, and so does the arbiter's consult, through one owner
  of a try's end.
- `:domain` — a check result and a pending poll carry denials; the task record carries the
  interrupted-round list.
- `:application` — the resume hands the kept guards' denials to its commit; the status report
  and the sweep's ledger line.
- `:serveobservability`, `:dashboard` — the ledger line's count, written and read.
- `:operatorevent` — codes retired and added.
- `docs/glossary.md`, `docs/adr/0003-crash-consistency.md`, `docs/guides/operator-guide-sandbox.md`.
- `.claude/rules/manual-sync-pairs.md` — edited by the operator on `main` after the merge,
  from the text in design D19; no stage of the pipeline may change `.claude/`.
- No new dependency.
