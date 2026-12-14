# Tasks

Per-task verification follows `.claude/rules/verification-scope.md`: format and compile the
touched modules, run the named specs, mutate the task's own classes
(`-PpitScope=<fqcn>`). The root `check` runs once, in group 9. Every new scenario gets its
`// Scenario: <spec-id> / <title>` marker in the spec that exercises it. No commits.

## 1. The record and its reader (`:sandbox:docker`)

- [x] 1.1 Add `GuardRecord` (sealed: `Deny`, `SelfCheck`, `Overflow`) with the one
  package-private parse of a line (design D3; FR2, NFR-S1): whole line, one object, no
  trailing token, envelope `gnomish`/`v`/`start`/`seq`/`type` shapes checked, field caps
  through `DenialFieldCap`, the path cut at its query as `GuardDenialLog.parse` does today.
  Verify: `GuardRecordSpec` — a round-trip over every type token with the unknown-token arm,
  and the scenarios "A record text inside a longer line is not a record" and "A record of an
  unknown type is dropped and counted"; scoped PIT on `GuardRecord*`.
- [x] 1.2 Add `GuardRecords`, the owner of one guard-log read (D5, D7, D13; FR4, FR7, FR8,
  NFR-O1): runs `GuardCommands.guardLogs` with the tail bound and without `--since` and
  `--timestamps`, parses the standard-error half only, takes the last-read number per start
  from its caller, and returns a `GuardRecordRead` (denials with `(start, seq)` identities,
  one loss marker per gap with its count, the overflow finding from the largest `suppressed`,
  whether a `selfcheck` record was seen, the new last-read numbers). One aggregate line for
  dropped lines (`GUARD_DENIAL_EVENTS_DROPPED`). Unreadable log and refused command keep
  today's degraded answers (NFR-R1). Verify: `GuardRecordsSpec` over a scripted `DockerCli`
  with the scenarios "The guard process's own output is never a record", "Dropped lines are
  reported once per read", "A gap in the numbering surfaces as a counted loss", "A read that
  fills its bound reports no loss by its size", "A restarted guard's records are not confused
  with the earlier start's", "The read stays bounded by the tail cap", "Below the cap no
  overflow appears"; scoped PIT on `GuardRecords*`.
- [x] 1.3 Operator events (D5, D7; NFR-O2): retire `GUARD_DENIAL_LOG_TRUNCATED`,
  `GUARD_DENIAL_TAIL_WINDOW_FULL` and `ESCALATION_DENIAL_POSITION_UNREADABLE` when their last
  user goes (tasks 3.4, 5.3); add the records-lost and the cap-reached constants at the next
  free numbers, never a retired one (`logging.md`, "Every WARN/ERROR carries its catalog
  code"), and their catalog entries. Verify: the catalog specs of `:operatorevent` pass.

## 2. The addon and the guard's launch (`:sandbox:docker`)

- [x] 2.1 `EgressGuardConfig` renders `settings.json` with `probeHost`
  (`EgressSelfCheckProbes.DENIED_PROBE_HOST`) and `denialCap` (200), world-readable like the
  other two files (D9; FR5, FR8). Verify: `EgressGuardConfigSpec` — the rendered values equal
  the constants the probes use.
- [x] 2.2 Rewrite the addon's write path (D1, D3; FR1, FR2, NFR-S1, NFR-R3): a start id from
  `secrets.token_hex(16)` at load, a sequence counter, one `json.dumps` line per record to
  `sys.stderr` with a flush, nothing to standard output; delete `DENY_MARKER` in the addon and
  in Java. Verify: `GuardRecordWireIdentitySpec` (task 2.5).
- [x] 2.3 Addon: the probe typed once per start, and the cap with overflow at powers of two
  (D6, D7; FR5, FR8, NFR-S2, NFR-C1). Verify through the harness (task 2.5): the scenarios "A
  later request to the probe destination is an ordinary denial", "A restarted guard types its
  own first probe" (a fresh load of the addon), "Overflow records stay bounded", "A
  suppressed denial is still refused".
- [x] 2.4 Addon: refusal before the record, and `http_connect`/`request` fail closed with a
  `deny` record of kind `error` (D8; FR9, NFR-S3). Verify through the harness: the scenarios
  "A failing hook refuses" (a flow whose request raises on `host`) and "The refusal does not
  depend on the record" (a standard error that raises on write).
- [x] 2.5 Extend the committed harness under `sandbox/docker/src/test/resources/egress-guard/`
  to drive the addon's hooks and capture its standard error, and write
  `GuardRecordWireIdentitySpec`: the addon's own emitter produces every record type, and
  `GuardRecord`'s parse reads each back to the same fields, including a host and a path
  carrying a quote and a line break ("A request's text cannot break a record's line") (D12).
  Declare the pair: `Kept in sync with` at `GuardRecord` and in the addon's header comment.
- [x] 2.6 Keep the touched pair `EgressEntries` ↔ `_allowed` green (D12): the matcher harness
  supplies the settings file the addon now reads; `_allowed` is not edited. Verify:
  `EgressGuardMatcherIdentitySpec`.
- [x] 2.7 `GuardCommands.runGuard` adds `--set flow_detail=0 --set termlog_verbosity=error`;
  `guardLogs` drops `--timestamps` and its `since` parameter (D2, D5; FR1). Verify:
  `GuardCommandsSpec`.

## 3. Consumers of the reader (`:sandbox:docker`)

Consumer list of `GuardRecords` (D13): `GuardDenialReads.java`, `KeptBox.java` (for
`KeptBoxSettlement.java`), `EgressSelfCheckProbes.java`, and `SandboxLifecycleActions.java`,
wired in task 8.6. Each is shown to take its records
from the owner.

- [x] 3.1 `GuardDenialReads.read` goes through `GuardRecords` and keeps the last-read numbers
  per start in memory, under its existing three-phase shape (`lock-scope.md`; FR11). It
  returns the denials only. Verify: `EgressGuardSpec` and `GuardDenialReadsConcurrencySpec`
  updated, with the scenarios "Repeated reads of a live guard return each record once", "A
  new box's source is read from its beginning", "The probe's denial is no finding", "A quiet
  task shows nothing", "A loss marker gates nothing"; scoped PIT on `GuardDenialReads`.
- [x] 3.2 `KeptBox.guardDenials` goes through `GuardRecords`, with no `since` and no `source`
  parameter; `KeptBoxSettlement.readGuard` merges by the recorded identities and logs the rest
  and any loss (FR7, FR12); what it does with the rest changes in task 8.2. Verify: `KeptBoxSpec`, `KeptBoxSettlementSpec` with the scenarios
  "A kept guard's read counts loss like a live one", "A kept guard is read without a
  position", "A fallback re-read records no duplicates", "A merge that dropped denials says
  how many".
- [x] 3.3 The self-check's read-back (D6; FR6, NFR-P1): after the 403,
  `EgressSelfCheckProbes.probeDeniedHostRefused` requires a `selfcheck` record from
  `GuardRecords`, retrying on `GUARD_READINESS_PAUSE` within `GUARD_READINESS_ATTEMPTS`
  through the injected `Sleeper`, then fails as `denied-host`. Verify:
  `EnvironmentSelfCheckSpec` with the scenarios "A box whose probe record does not arrive is
  rejected" and "The probe record arrives and the box is accepted", on virtual time.
- [x] 3.4 Delete `GuardDenialLog` (with `MAX_EVENTS`), `GuardLogCursor`,
  `DenialLossMarker.tailWindowFull`, and their specs' dropped features; move what
  `GuardDenialLogSpec` and `GuardDenialReportBodySpec` still assert about a finding's fields
  onto `GuardRecordSpec`. Old-way sweep, expected empty outside `GuardRecords.java` and
  `GuardCommands.java`: `grep -rnE 'guardLogs\(|GNOMISH-EGRESS-DENY|MAX_EVENTS|GuardLogCursor|--since' sandbox/docker/src/main`.
- [x] 3.5 `GuardLogReadOwnerSpec` in `:bootstrap` (D13): `guardLogs(` and a `"logs"` argument
  appear in `sandbox/docker/src/main` only in `GuardRecords.java` and `GuardCommands.java`, `MAX_EVENTS` nowhere in
  `sandbox/docker/src/main`, and each allowlisted file is asserted reached. Verify: the spec
  passes, and fails with a second caller added by hand.

## 4. Identity (`:domain`, `:adapters:git`)

- [x] 4.1 `DenialIdentity`: rename the second component `eventAt` to `event`, update the
  javadoc to the guard start id and sequence number; `DenialIdentityDto` keeps its wire keys
  (D4; FR3, NFR-R2). Verify: `StateJsonMapperSpec` (identity features), `DenialIdentitySpec`,
  `RecordedDenialIdentitiesSpec`, with the scenarios "A denial's identity is
  kept when known and when unknown", "An identity of the earlier shape stays readable",
  "Repeated denials to the same destination are counted, not collapsed"; scoped PIT on
  `DenialIdentity` and `StateDenialMapper`.

## 5. The durable read position is deleted

The duties and callers are the table of design D10; each row's carrier is "none" or named
there. A caller the table misses is added to it through `/opsx:update` before it is changed.

- [x] 5.1 Port (`:sandbox:core`, D11; FR10): `TaskExecutionEnvironment.readDenials` returns
  `List<Denial>`; delete `denialCursor`, `restoreDenials`, `DenialRead`, `DenialCursor`,
  `DenialRestoration`. Update the implementers and views: `EgressGuard`,
  `SelfCheckedEnvironment`, `LeasedEnvironment`, `WireObservation`, and the caller
  `RoundDenialRead`. Verify: `DelegatingDecoratorCompletenessSpec`, `RoundDenialRead`'s specs,
  the scenarios "A delegating view forwards the denial surface" and "The port carries no read
  position" (a reflective assertion over the port's methods).
- [x] 5.2 Sandbox side (`:sandbox:docker`; FR13): delete `RestoredDenials`,
  `DenialLossMarker.sourceGone`, `GuardDenialReads.restore`/`cursor`, `KeptBoxSettlement.offer`
  and `readSources`, `ContainerEnvironments.roundEnvironment`'s offer;
  `Supplier<DenialRestoration>` becomes `Supplier<Set<DenialIdentity>>` in
  `ContainerEnvironments`, `ContainerEnvironmentFactory`, `KeptBoxSettlement`. Verify: the
  scenario "A retried attempt reports no loss when nothing was lost" in `EgressGuardSpec` (two
  round environments of one `ContainerEnvironments`, the tip recording the first one's
  denial); `KeptBoxSettlementSpec`; delete `DenialLossMarkerSpec`'s source-gone features and
  their markers.
- [x] 5.3 Git side, readers (`:adapters:git`, `:bootstrap`; FR12): `TipRecordedDenials`
  returns `Set<DenialIdentity>` and loses `newest`, `later`, `instantOf`, `restored`;
  `ContainerTipReader.restorations`/`restorable` follow; delete `DenialCursorSource`,
  `LifecycleEgressCursor`, `ContainerRunSupport.currentDenialPosition`, and the
  `DenialCursorSource` parameter of both `GitObjectsTaskRepository` constructors. Verify:
  `TipRecordedDenialsSpec` reduced to identities; the classifier scenarios of
  `lifecycle/task-branch-contract` still pass.
- [x] 5.4 Git side, writers (`:adapters:git`; FR10): delete `EgressCursorDto`, the
  `egressCursor` component of `StateJsonDto` and `TaskJsonDto`, `withEgressCursor`, and the
  cursor parameter or read at `StateJsonMapper.toDto`, `TaskLifecycleCommitWriter`
  (`putTaskAndState`, `tipStateCursor`), `StateFileWrite.currentCursor`,
  `EnvironmentRoundDocuments`, `EnvironmentAttemptPersistence.cursor`, `HostPendingCommit`,
  `InBoxPendingCommit`, `GitObjectsTaskRepository`, `GitTaskRepository`,
  `OutcomeClearingTaskJson`. Both ends of each touched pair change together (D12). Verify:
  the scenarios "A state file carrying a read position stays readable", "A task file carrying
  a read position stays readable", "No written document carries a read position" (host and
  container writers, over a tip whose documents carry the field), "A half-written worktree
  file is never carried forward"; delete `DenialCursorReconstructionSpec`,
  `GitObjectsRecordOutcomeCursorSpec`, `LeasedEnvironmentCursorWiringSpec`,
  `TipStateCursorTerminationSpec` with the markers of the dropped scenarios.
- [x] 5.5 Old-way sweep, expected empty across every module's `src/main` and reported with
  its output: `grep -rnE 'egressCursor|EgressCursorDto|DenialCursor|denialCursor|restoreDenials|DenialRestoration|DenialRead\b|positionAfter|sourceGone'`.
  Then `./gradlew checkSpecContract --changes`: no dangling marker of a dropped scenario.
- [x] 5.6 The declared pairs, on this branch (D12, D19). `.claude/rules/manual-sync-pairs.md`
  is NOT edited on this branch, by anyone: the `implement` and `fix-code` stages reject any
  path under `.claude/` in the branch diff, and the registry edits are the operator's, on
  `main`, after the merge (design D19, which carries their text). What this task verifies:
  `grep -rn "Kept in sync with" */src/main */*/src/main` shows the record vocabulary pair at
  both ends (`GuardAddon` and the addon's header comment, `GuardRecord`) and the `EgressEntries`
  pair at `GuardAddon`, and no marker names `tipStateCursor` or `currentCursor`; and every
  class, spec and harness name in edits 1–3 of D19 exists as written
  (`ls`/`grep` each). A name that differs is written, with the corrected sentence, into the
  operator's bullet under "Operator follow-up" below; the task does not edit `design.md`.

## 6. Documentation

- [x] 6.1 `docs/glossary.md`: delete "Denial cursor"; redefine "Denial identity" (guard start
  id and sequence number) and "Loss marker" (a counted gap); add "Denial record" and "Guard
  start". Verify: no artifact of this change uses a term the glossary lacks.
- [x] 6.2 `docs/adr/0003-crash-consistency.md`: replace the denial cursor as the example of a
  position riding its record, and the loss-marker sentence, with the present facts (no durable
  position; loss counted from the source's numbering). Verify: `grep -n "denial cursor" docs`
  is empty.
- [x] 6.3 `docs/guides/operator-guide-sandbox.md`: what a denial, a loss marker and an
  overflow finding mean in a report; the guard needs a log driver that `docker logs` reads
  with its streams kept apart; the catalog entries of the two new codes. Verify: the guide's
  statements match the scenarios of `sandbox/sandbox-egress`.

## 7. A check's denials (`:domain`, `:application`, `:bootstrap`, `:adapters`, `:adapters:agent`, `:adapters:git`)

Consumer list of the try read (design D13, D14): every site that builds a `BoundCheck` —
`AgentCheckBinding.java:153,161,168`, `ProgramCheckBinding.java:131,139,146`,
`RegistryEntry.java:146` (a built-in's binding takes the `TryDenials` built over the
`CheckEnvironmentSource` the run holds: `SandboxCheckEnvironmentSource.java` reads the held
verification box, `HostCheckEnvironmentSource.java` and `RunlessCheckEnvironments.java` answer
empty), `CheckDispatch.java:86` (carries the role of the binding it rewraps), `CheckRound.java:80`;
`BoundCheck.unboxed` (`BoundCheck.java:42`) keeps the empty role only for an executor with no
environment source at all.

- [x] 7.1 Domain (D14, D15; FR15): `CheckResult` gains `denials`; `VerifyOrchestrator.runCheck`
  carries the check's `ExecutionResult.denials` through `Ran`; `PendingPollRecord` gains the
  denials of the requests that answered `pending`, joined when the check is answered. Verdict,
  `failsStage` and the retry feedback read none of it. Verify: `VerifyOrchestrator` specs with
  the scenarios "A check's denial changes no verdict and no feedback" and "A pending check's
  denials join its result"; scoped PIT on the changed classes.
- [x] 7.2 The one reader (D14; FR14, NFR-R1): `BoundCheck` gains the `TryDenials` role;
  `CheckRound.once` reads it before `release`, best-effort with one coded line on a failure,
  and `engineResult` passes the list. Verify: `CheckRound` specs — a try's denials reach the
  result, a throwing read fails no check, a retried try keeps the earlier tries' denials.
- [x] 7.3 The bindings (D14; FR14): per-request boxes read their own box;
  `CheckEnvironmentSource` gains the read of the held box and `SandboxCheckEnvironmentSource`
  implements it; host and runless sources answer empty. Verify: the scenarios "A refused
  command check shows its denial", "Checks sharing a box keep their own denials", "A judge's
  denial is recorded with the judge check", "A check on the host records no denial", "A check
  box's probe is no finding". Old-way sweep with its output: `grep -rn 'readDenials(' */src/main */*/src/main`
  matches only `RoundDenialRead.java`, `CheckRound.java`, the `TryDenials` implementations and
  the port's implementers `EgressGuard.java`, `SelfCheckedEnvironment.java`,
  `LeasedEnvironment.java`, `WireObservation.java`, `TaskExecutionEnvironment.java`.
- [x] 7.4 Persistence (FR15, NFR-R2): `StateCheckDto` and the pending poll DTO gain the
  denials list through `StateDenialMapper`. Verify: the scenarios "A check's denials persist
  with its result", "A state file without check denials stays readable", "A pending poll
  keeps its requests' denials"; the wire round-trip spec.
- [x] 7.5 Status report (FR19, UX5): both renders show a check's denials under the check.
  Verify: the scenario "A check's denial is shown under the check" and "A task with neither
  shows neither".

- [x] 7.6 One owner of a try's end (D20; FR21, NFR-R1): a new `BoundTry` in `:bootstrap` runs
  the work over the bound executor, reads the try's denials through
  `RoundDenialRead.ofCheckTry` into the caller's list, then releases, the read and the release
  each in a `finally`. `CheckRound.once` calls it in place of its own `try`/`finally`;
  `ConsultRound`'s issued request calls it in place of `ConsultRound.java:148-153`, collecting
  over every try of the consult. The GF218 line names the role of the try (`verdict`,
  `decision`) beside the executor; `docs/guides/operator-guide-sandbox.md` is updated in the
  same task. The consult's bindings supply the role as a check's do: the agent's guarded
  binding (reached through `RegistryEntry.consulted`) and `ProgramCheckBinding.consulted`
  (`ProgramCheckBinding.java:89`) read their own box, and a host placement answers empty.
  Gate: `GuardLogReadOwnerSpec` asserts `.release().run(` appears in `bootstrap/src/main` in
  `BoundTry.java` only, reached. Verify: the scenarios "A consult's box is read before it is
  released", "An unreadable consult guard fails no consult", "No second releaser exists"; the
  `CheckRound` specs of task 7.2 green unchanged; old-way sweep with its output:
  `grep -rn '\.release()' bootstrap/src/main application/src/main adapters/*/src/main` — every
  hit on a `BoundCheck` is `BoundTry.java`, or a site that passes the release on without
  running it (`CheckDispatch.java:89`); scoped PIT on the changed classes.
- [x] 7.7 The consult's record (D20; FR20, NFR-R2): `ConsultOutcome` carries the consult's
  denials beside its usage (`ConsultResultMapping.toConsult` takes the list `ConsultRound`
  collected; the two early `cannotConsult` returns carry none); `RecordedConsult` gains
  `denials` and `RecordedConsult.of` keeps them; `StateConsultDto` and `StateConsultMapper`
  write and read the list through `StateDenialMapper`, absent read as empty. Consumer list of
  the new component, each shown to read none of it: `DecisionBuilder.java` (`consulted`),
  `DecisionTransition.java`, `DecisionNeededRender.java`, `StopEscalation` and the tracker
  render of `EscalationReport.DecisionNeeded`, `LoggingEventListener.java`. Verify: the
  scenarios "A refused consult shows its denial", "A retried consult keeps the denials of
  every try", "A consult's denial changes no decision", "A consult on the host records no
  denial", "A consult's denials persist with its record", "A state file without consult
  denials stays readable"; the wire round-trip spec; scoped PIT.
- [x] 7.8 Status report (D20; FR22, UX7): `StopDto.DecisionNeeded` gains `consultDenials`,
  mapped by `AttemptMapper` from the recorded consult, and the text render prints the list
  under the question. Verify: the scenarios "A consult's denial is shown with its decision
  request" and "A consult refused nothing shows no section".

- [x] 7.9 A try that throws answers with its denials (D21; FR23, NFR-R1): once `bound` is in
  hand, `BoundTry.run` lets no `RuntimeException` out but `RunEndingRefusal`. A throw of the
  work or of the release becomes a contract result `failed` / `infrastructure` /
  `InfrastructureReason.NO_RESULT` with the rendered trace as details, and the owner writes
  the one coded ERROR line with the throwable, the executor and the role. A `RunEndingRefusal`
  passes unchanged; when the read returned denials the owner writes one coded WARN line with
  the executor, the role and their number, no destination. The operator-event catalog and
  `docs/guides/operator-guide-sandbox.md` get the lines in the same task. Consumer list,
  each shown to receive the result and reach `tries.denials()`: `CheckRound.java` (the start,
  line 195, and the poll, line 177), `ConsultRound.java:163`. The catches of
  `VerifyOrchestrator.java:170-180` and `DecisionTransition.java:193-195` are not edited: they
  remain for a throw before any environment is bound. Verify: the five scenarios of "A request
  that throws keeps its denials", on `BoundTry`, `CheckRound` and `ConsultRound` specs; a spec
  that a throw of `binder.bind()` still propagates; the request is not issued again
  (`InfrastructureRetry` over the converted result); scoped PIT on `BoundTry`.

## 8. An interrupted round's denials, and the sweep's read

- [x] 8.1 Quote the premises of design D16 as rewritten 2026-12-13, each with `file:line`:
  the registered-commit subject is the only recogniser of an interrupted verification
  (`SnapshotTipCheck`); `ContainerRunSupport` is the only realization of `SandboxRunSupport`;
  the tracker-write receipt (`GitObjectsTerminalCommits.clearPending`) is a `task.json`-only
  closing commit no reader of a commit subject trips on. Reported 2026-12-13: the three hold,
  no subject reader trips, and the finding that the receipt stands on the tip, not on the
  registered commit, is folded into D16; tick with the quotes in the task report.
- [x] 8.2 Settlement (D16; FR16, FR17): `KeptBoxSettlement.disposeAll`, `salvage` and
  `release` each stop, read the guard, merge by the tip's identities and return
  `KeptGuardDenials`; a box with unreported denials is kept, guard included, until the handle
  runs. `KeptBox.salvage` stops disposing the box itself (`KeptBox.java:115-117`) and answers
  whether the salvage settled; the disposal is the handle's, and a box whose salvage did not
  settle stays kept as today. `ContainerEnvironments.salvageKept`, `releaseKept` and
  `disposeExisting` return the value. Each operation keeps the box set it selects today. Gate:
  `GuardLogReadOwnerSpec` asserts a `KeptBox` is disposed in `KeptBoxSettlement.java` and
  `KeptGuardDenials.java` only. Verify: `KeptBoxSettlementSpec` with the scenarios "A kept
  guard with nothing to record goes with its box" and "An unreadable kept guard does not block
  the resume", and a feature per operation that a box holding an unreported denial survives
  it; scoped PIT.
- [x] 8.3 The record (D16; FR16): the task record and `TaskJsonDto` gain
  `interruptedRoundDenials`; `RecordedDenialIdentities` reads the list;
  `TaskJsonMapper.toDto` takes the `TaskRecord` it carries over and the three components a
  write decides, in `GitTaskRepository` and `GitObjectsTaskRepository` alike (old-way sweep
  with its output: `grep -rn "TaskJsonMapper.toDto(" */src/main */*/src/main`, every call on
  the new form). The denials commit: a role interface of one operation in `:application`,
  implemented by the container's bare-object writer only, built beside
  `GitObjectsTerminalCommits.clearPending` and landed as that is — the document from the
  registered envelope with the list appended by identity, `LifecycleRange.judged`, then
  `PairCommitWrite` on the reading's tip — with `ServiceCommitMessages`' new subject
  `gnomish: task interrupted-denials`. It answers that nothing was written when the registered
  commit holds no envelope or the list adds no identity. It takes the `TaskLifecycleEvent`
  label the receipt takes; quote with `file:line` that the label only names the write in
  failure messages and gates nothing, and bring it back through `/opsx:update` if it does.
  Verify: the scenarios "The denials commit appends the list", "An entry is appended once",
  "An entry is held once", "The denials commit changes no shape" (the classifier and every
  subject reader task 8.1 listed, over a tip with the commit on a round killed mid-way, on a
  park and on an abort), "A denials commit on a tip above its register", "A later rewrite
  keeps the list" (every lifecycle rewrite of both writers over a tip holding the list), "A
  task file without the list stays readable", "The list changes no reconstructed field"; a
  race spec on real threads, two writers of one denials commit and a denials commit against a
  delivered cleanup, both orders made by the spec (`lock-scope.md`, item 7;
  `DeliveredCleanupRaceSpec` is the model); scoped PIT.
- [x] 8.3a The one consumer (D16; FR16, FR17): `KeptGuardDenialsStep`, built once per run by
  `ContainerRunSupport`, holds the role of task 8.3 in a field of its own; `salvageLeftovers`,
  `releaseLeftovers` and `disposeExistingEnvironment` delegate to `ContainerLeftovers`, whose
  every path ends in that one step, which takes the `KeptGuardDenials`, reads
  `SnapshotTipCheck.inspect` itself and chooses as the table of D16 states: the denials
  commit, its best-effort push, then the handle, a failed write propagating with the handle
  not run; on a verifiable interrupted verification under `releaseLeftovers` one coded WARN
  line, the handle, and the list returned; on any other interrupted verification and on a tip
  with no envelope the same line and the handle. The line takes the next free code; the
  catalog and `docs/guides/operator-guide-sandbox.md` in the same task.
  `ContainerResumePreparation.prepare` under `--discard-work` calls
  `NoSalvageOverVerification.overKeptBoxes` when a verification is registered. Consumer list,
  each shown reaching the step: `ContainerResumeMechanics.java:68,76`,
  `TakeContainerResumeRunner.java:127`, `ContainerResumeOutcomes.java:101,134`,
  `ContainerResumePreparation.java:51`, `DeliveredCleanup.java:98`,
  `NoSalvageOverVerification.java` (`overKeptBoxes`). Old-way sweep with its output:
  `grep -rn "disposeExisting\|releaseKept\|salvageKept" */src/main */*/src/main` — every
  caller outside `:sandbox:docker` is `ContainerLeftovers.java`, and none discards the returned value. Verify: the scenarios
  "A resume from a recorded outcome reads the kept guard first", "Discarded work keeps its
  denials", "No denials commit lands on a snapshot", "A denials commit that cannot land keeps
  the box", "A delivered task's kept guard is reported, not recorded", "A pending round's kept
  guard is reported, not recorded", "A resumed verification reports what it hands over";
  scoped PIT.
- [x] 8.3b The resumed verification (D16; FR16): `PendingVerification` gains `denials`, its
  current constructor kept as the form that supplies the empty list;
  `NoSalvageOverVerification.overKeptBoxes` attaches what `releaseLeftovers` returned;
  `ResumeVerificationStageExecutor.execute` passes them to `ProgramResultMapping.toEngine`
  (`:116`) and its comment on the lost guard log is rewritten. Verify: the scenario "A resumed
  verification carries its round's denials"; `ResumeVerificationStageExecutor` specs — a
  pending round and a non-matching request carry none; scoped PIT.
- [x] 8.4 Kill-point specs for the table of D16 (NFR-R4; `crash-consistency.md`, item 10):
  kill after each of steps 1–4, over a tip at its register and over a tip above it, run the
  resume, assert the shape and the list, and assert a second pass changes nothing. Verify:
  the scenarios "An interrupted round's denial reaches the task record", "A kill between the
  read and the commit loses nothing", "A guard already recorded adds nothing".
- [x] 8.5 Status report (FR19, UX6): both renders show the interrupted-round denials. Verify:
  the scenario "Interrupted-round denials are shown for the task".
- [x] 8.6 The sweep (D17; FR18, NFR-O3, NFR-S4, NFR-R5): `SandboxLifecycleActions.dispose`
  reads the guard through `GuardRecords` before either removal path, writes the coded WARN
  (next free code), and returns the count for the ledger line; `LedgerJsonMapper` writes
  `guardDenials`, and `LedgerAggregator` and `SweepActionAggregator` ignore it. Verify: the
  scenarios of "A guard is read before the sweep removes it" and of "Guard denials found by
  the sweep are counted in the ledger"; both aggregators' specs over a line written by the
  real mapper. The registry row of the ledger pair is the operator's edit 4 of design D19, not
  made on this branch; the task confirms that edit's wording against the field as built and
  writes a correction, if any, into the operator's bullet under "Operator follow-up".
- [x] 8.7 `docs/glossary.md` adds "Interrupted-round denials"; `docs/guides/operator-guide-sandbox.md`
  explains a check's denials, the interrupted-round section and the sweep's warning. Verify:
  the guide's statements match the scenarios.
- [x] 8.8 The kept box's guard is aged with its box (D18; FR17, NFR-R4): the sweep's decision
  of an unowned guard whose environment key names a listed main box container stops it if
  running and leaves it to the aged reaper, which removes it with the key's triple after the
  read of task 8.6; a guard whose key names no listed main box is still disposed on sight. The
  set of main box keys `SandboxLifecycleSweep.evaluate` already builds for volumes and networks
  (`SandboxLifecycleSweep.java:86`) is the one source. Verify: `SandboxLifecycleDecision`
  specs with the scenarios "Unowned guard removed at once" and "A kept box's guard is aged with
  its box"; scoped PIT on the changed classes.

## 9. Integration

- [x] 9.1 End-to-end spec on a real guard (Testcontainers layer, `real-time-wiring` justified
  in place): 1200 allowed requests and 7 denied ones report 7 denials ("Allowed traffic does
  not displace a denial", M1); a plain-HTTP request carrying a record text in its URL yields
  no finding (M2); "A denial is written on the record stream only"; a round refused nothing
  records no denial (M3); ten thousand denied requests ("A denial storm is capped and
  counted", M5); zero dropped lines on the pinned guard image. Verify: the spec passes on the
  workstation.
- [x] 9.2 The modules of this branch that hold platform specs, through
  `scripts/linux-specs.sh` by name, before any push (`verification-scope.md`, "The cheapest
  platform signal first"). The runner carries no Docker CLI by design
  (`scripts/linux-runner/Dockerfile:15-16`), so the spec of task 9.1 and every other suite
  that needs a daemon is skipped there and is not part of this task: its measurement on a
  native Linux daemon is the CI run of `check` (Q1 of the proposal; the operator's step
  below). Verify: the runner's command and its counts in the task report, with the container
  specs it skipped named as skipped, and the client and daemon versions of any run of the
  task 9.1 spec made from a Linux client recorded as interim evidence, the daemon named for
  what it is.
- [x] 9.3 `scripts/check-merged-specs.sh fix-egress-denial-channel` and
  `openspec validate fix-egress-denial-channel --strict` pass.
- [x] 9.3a The published api surface (D12): `gnomish-plugin-api` moves 0.19.0 → 0.20.0, the
  README "Versioning" table gains the 0.20.0 row naming every removed or changed member, the
  build file's comment points at that table instead of repeating it, and `compat-baseline/` is regenerated through
  `updateApiCompatibilityBaseline`. Verify: `./gradlew :gnomish-plugin-api:japicmpApiGate`
  passes.
- [x] 9.4 Root `./gradlew check`, once; fix what fails. Then recommend a commit message.

## Operator follow-up

- Once this change's pull request has merged, the operator applies the four edits of design
  D19 to `.claude/rules/manual-sync-pairs.md` on `main`, in a commit of their own
  (`docs(rules): register the sync pairs of fix-egress-denial-channel`), with any correction
  tasks 5.6 and 8.6 added below this line. Check: `grep -n "denial cursor" .claude/rules` is
  empty and `grep -n "GuardRecordWireIdentitySpec" .claude/rules/manual-sync-pairs.md` is not.
- On the first CI run of this branch, the operator reads the result of
  `GuardRecordStreamContainerE2ESpec` in the `check` job (ubuntu-latest, a native Linux
  daemon) and records the daemon's version from the job log in the pull request. A green run
  answers Q1 of the proposal; a red one is a finding against the stream facts of the design
  and goes through `/architect` before the merge.

## Workflow follow-up

- After the archive, revise `add-sandbox-hardening` through `/opsx:update`: its new denial
  sources write records of design D3, and its `sandbox/sandbox-egress` delta is rebased onto
  the merged spec.
- In that revision, reword the scenario "A denial is attributed to the round whose read
  collected it" of `sandbox/sandbox-egress` (design, "Migration Plan").
