# Tasks: harden-verification-integrity

Order matters: groups 2–5 change what a box is and run before the law tree is wired into the
round and check sources (group 6). The states and transitions every task below refers to are in
`docs/adr/0021-one-box-per-attempt.md`. Per-task verification follows
`.claude/rules/verification-scope.md`; a spec that needs a real daemon runs by name through
`scripts/linux-specs.sh` too.

Revised 2026-11-29 after the review of design D11–D18: tasks 2.4 (salvage through a helper, D20)
and 4.2a (the round's record built in the factory clone, D19) are new, and 2.2, 2.3, 3.2, 3.3,
3.5, 4.1–4.4, 5.1 and 11.1 name what the review found missing. Task 4.2a runs before 4.3: once
the round box is stopped before the checks, nothing may still write through it.

Revised 2026-11-29 after the decision review of D14 (the task 2.2 blocker, issue #134): task 2.1a
(one instance id per process) is new and runs before 2.2; 2.2 stamps the three decision fields
and names where each value comes from; the descriptive served label moved to 4.1 and 4.2; 3.2
names where "this instance" is read.

Revised 2026-11-30 after the decision review of D19 and D20 (the task 4.2a blocker, issue #134):
task 4.2b (the salvage lands by content, D21) is new and runs before 4.3. Task 4.2a's code stays
as written; it is ticked together with 4.2b, once `ContainerModeResumeE2ESpec` is green again.

## 1. Sealed law tree in the environment

- [x] 1.1 Add `TaskExecutionEnvironment.sealTree` (write a whole tree under a factory-owned
  directory and seal it, returning the typed `LawDir`; `putFile` unchanged)
  with its two implementations: host (`HostTaskExecutionEnvironment`, a directory outside the
  worktree, mode 0555) and container (`ContainerTaskExecutionEnvironment`, owned by root, mode
  0555, the sealing exec as root touching only that directory, every other exec as the task
  user); the delegating decorators of the port (`LeasedEnvironment`, `SelfCheckedEnvironment`,
  `WireObservation`) forward it; `SealedTreeContractSpec` run over identical trees against both adapters. Implement
  `LawMaterializer` over it: every law entry from the law source, once per environment, exposed
  as `GNOMISH_LAW_DIR`; specs: idempotent re-run, write attempt fails, content equals the law
  commit while the working copy differs, the tree holds exactly the law tree's entries (FR1,
  NFR-S1, NFR-R1, NFR-C1, D1, D7)
  **Amended 2026-11-29 (D1):** the container directory is `/gnomish-law` — outside `/gnomish`, its
  parent owned by root — not a directory of the scratch root; the sealing exec writes only there
  (NFR-S3). What is already on the branch stays, with `ContainerSealedTree` taking the fixed
  directory instead of the scratch root; remove `@PendingFeature` from "NFR-S1: the task user
  cannot replace the sealed directory" in `ContainerSealedTreeContractSpec` and add the feature
  for the scenario "The sealing step writes nowhere the task user can write"; run both through
  `scripts/linux-specs.sh` as well (a platform fact)

## 2. Box identity and stamp

- [x] 2.1 `BoxName` (task key, role, a suffix minted once per creation) replaces the bare key in
  the four name functions of `FactoryDockerLabels` (`containerName`, `volumeName`, `networkName`,
  `guardName`); route the nine callers — `ContainerTaskExecutionEnvironment`,
  `ContainerMaterializer`, `DockerCommands`, `DockerSeedCloneCommand`, `GuardCommands`,
  `EgressGuard`, `SelfCheckedEnvironment`, `ContainerEnvironmentKeeper`,
  `ContainerEnvironmentDisposal`; spec: two boxes for one task, role and commit share no object
  name (FR9, D12, D18)
- [x] 2.1a One instance id per process (D14 as amended, D18): the `InstanceId` is a singleton
  bean built from the registered clone's project and `factory.instance-name` — the join
  `ProjectScope.mintInstanceId()` makes today — and read lazily through
  `ProjectScope.instanceId()`, as the `registeredClone` bean is; delete `mintInstanceId()` and
  route its five callers: `ServeCommand` (line 113), `TakeCommand` (120), `ServeDashboard` (60),
  `DashboardCommand` (58), `BoardCommand` (69). Old-way sweep: `grep -rn
  "mintInstanceId\|InstanceId.generate(" --include='*.java'` over every `src/main` — the one
  survivor is the bean's factory; the javadocs of `InstanceId` ("an informational label, not a
  coordination primitive") and `TrackerWiring` (the `mintInstanceId` reference) say what the id
  is now. Architecture spec `InstanceIdOwnerBoundarySpec` in `:bootstrap`: `InstanceId.generate(`
  in one production file besides the type, scan asserted to reach `application`, `bootstrap`,
  `adapters` and `sandbox` `src/main`. Specs: two reads in one process answer one id; a `serve`
  with the dashboard on issues its claim and reads its board under the same id (FR11, D14, D18)
- [x] 2.2 `BoxStamp` — the decision fields role, instance and claim epoch, extending
  `ObjectOwnership` — on every creation command: container, volume, network, guard, seed helper,
  and the one-shot probe `BoxGitFloor.versionProbe` (role `probe`, the stamp of the box it is
  asked for), through `FactoryDockerLabels.ownershipLabelArgs`, which takes the stamp. Where each
  value comes from (D14 as amended): `ContainerRunSupportFactory.create` builds one
  `RunOwnership` — the project identity it resolves there today, `ProjectScope.instanceId()`
  (task 2.1a), the task and its `ClaimEpochSource` — and hands it to
  `ContainerEnvironmentFactory.forTask` in place of the bare `projectId`; every creation takes
  its stamp from `RunOwnership.stampFor(role)`, which reads the tenure book then. A `tracked`
  stamp has no form without an epoch: a creation for a task whose book holds none is refused
  before any object exists (spec). A `manual` stamp carries role and instance and no epoch; the
  readiness probe (`TrackedImageReadiness.ownership()`, asked for no task) carries role and
  instance only. Consumers routed: `ContainerEnvironments`, `ContainerMaterializer`,
  `DockerCommands`, `DockerSeedCloneCommand`, `GuardCommands`, `BoxGitFloor`,
  `TrackedImageReadiness`; old-way sweep `grep -rn "new ObjectOwnership(\|ownershipLabelArgs("
  --include='*.java'`, each hit built through the stamp or listed. The served label is NOT
  stamped here (tasks 4.1 and 4.2). The role set is main, judge, verification, guard, seed
  helper, salvage helper, probe (the last two get their creators in tasks 2.4 and 5.1), with a
  round-trip spec over `values()` of the role's label token; `ObjectRoleClassifier` reads the
  role label and stops parsing names; `LabelStampIdentitySpec` on a real daemon: the labels of
  all four objects equal the stamp the owner holds, the instance label equals the id the claim
  was issued under, and the labels hold no path, host name or credential (FR11, D14, D18)
- [x] 2.3 `materialize` only creates: delete the inspect-then-reattach branch of
  `ContainerTaskExecutionEnvironment.materialize`, `ContainerMaterializer.reattach` and the seed
  script's "clone unless `.git` exists" branch; introduce `KeptBox` (found by stamp; stop, guard
  denials, dispose; no `exec`; its salvage arrives in task 2.4) and route every reach of an
  existing box through it — `ContainerEnvironments.stopKeeping()` and `disposeExisting()` with
  `ContainerRunTermination`, `GuardDenialReads`, `SelfCheckedEnvironment`'s keep of a rejected
  box. Old-way sweep: `grep -rn "stopKeeping(\|disposeExisting(\|\.materialize(\|reattach("
  --include='*.java'` over `application`, `bootstrap`, `adapters`, `sandbox` — each hit routed
  through creation or `KeptBox`, or listed in the report with its reason (the resume's hits are
  routed in task 2.4). Architecture spec `BoxReentryBoundarySpec` in `:bootstrap` (no `reattach(`,
  no inspect by a computed name before a create, `KeptBox` constructors allowlisted, scan asserted
  to reach `sandbox/docker/src/main`) (FR9, NFR-R4, M6, D12, D18)
- [x] 2.4 Salvage through a helper (D20): `KeptBox.salvage` creates a salvage helper — a
  container of the sandbox image over the kept box's volume, no network, the task user, stamped
  with the role `salvage helper` and the present owner's instance and epoch, entered in the live
  set — runs the unchanged script of `EnvironmentSalvage` in it, serves the harvest's fetch from
  it (`ContainerHarvestFetch.url` names the helper), then disposes helper and box. The container
  resume path (`ContainerResumePreparation`, `NoSalvageOverVerification`,
  `ContainerResumeMechanics`, `ContainerRunSupport.salvageLeftovers` and `discardLeftovers`) stops
  asking for a live box: for every object of the task the present tenure did not create, found by
  stamp — stop a container still running, salvage a round box's volume (with or without its
  container), dispose; `--discard-work` skips the helper. The kept box's guard is read once from
  the recorded cursor; what it holds past it belongs to no recorded round and goes to the log with
  the salvage, never to the next round's record. Old-way sweep: `grep -rn "new
  EnvironmentSalvage(\|salvageLeftovers(\|discardLeftovers(\|reattachFor(" --include='*.java'`,
  each hit routed or listed. Both javadoc markers of the pair `WorktreeSalvage` ↔
  `EnvironmentSalvage` say where the container script runs. Specs on a real daemon, by name
  through `scripts/linux-specs.sh` too: a stopped box is salvaged and stays stopped; a box still
  running is stopped first; a volume whose container is gone is salvaged; the helper holds no
  process of the old box; a second resume over an already salvaged box commits nothing (FR9,
  NFR-R4, D9, D12, D20)

## 3. Ownership verdict

- [x] 3.1 `LiveBoxes`, the daemon's live set: `LiveBox` reserves a `BoxName` before it creates and
  releases it after the box is disposed or kept; no lock spans a Docker call; `LiveBoxOrderSpec`
  on real threads: a pass that lists between reserve and create never judges the object (NFR-R3,
  D10, D15). *Superseded by 3.1a* (D15 as amended 2026-11-30): the set is deleted there.
- [x] 3.1a The tenure book is the owner's lease; `LiveBoxes` goes (D15 as amended 2026-11-30, ADR
  0021 decision 7). Premises to re-check first, each with `file:line` in the implement record:
  every `tracked` creation (container, volume, network, guard, seed helper, salvage helper,
  judge and verification boxes) reads its epoch from the book through `RunOwnership.stampFor`;
  `ClaimEpochBook` is one bean per process, the one the slots and the sweep share; nothing
  creates a `tracked` object of a task after `epochs().ended(...)` in
  `TakeClaimAndWork.dispatchAfterClaim`. Then: give the book a read side for the sweep — the
  (task, epoch) pairs of the live tenures, reachable from `sandbox:docker` (which depends on
  `:application`) — with its writers kept to the claim (`EpochRecordingTracker`) and the
  tenure's end, pinned by a boundary spec. Delete `LiveBoxes`, every `reserveBox`/`releaseBox`
  call in its six writers (`ContainerTaskExecutionEnvironment`, `SelfCheckedEnvironment`,
  `KeptBoxSettlement`, `SalvageHelpers`, `SalvageHelper`, `KeptBox`), its wiring
  (`ContainerSupports`, `ContainerRunSupportFactory`, `ContainerEnvironmentFactory`,
  `BoxEquipment`), `LiveBoxesWriterBoundarySpec` and `LiveBoxOrderSpec`; `LiveBox`, the one box
  of a role, stays. `TenureOrderSpec` on real threads: a pass that lists between the claim and
  the first creation never judges the object; a pass after the tenure's end judges each object
  of it unowned. A data-driven spec over the exits the review found, each ending with the box
  unowned once the tenure ended and the sweep converging it as after a kill (scenario "A run
  that ends without settling its box"): an exception out of the engine, out of
  `GitFreshTaskSupport.createdBranch`, out of `recordAborted`, out of a check's binding; a
  revocation; a park and a release of `ResumeLawBinding.resolve` after the resume's first box;
  a keep whose Docker listing failed. A seed helper older than the minimum age under a live
  tenure is owned (scenario "A seed helper of a live tenure is owned"). No code change names the
  seed helper (NFR-R3, NFR-C2, G6, D9, D10, D15, D18)
- [x] 3.2 `BoxOwnership` replaces `LivenessOracle`: per pass, after the object listing — the
  tenure book's live tenures (task 3.1a), then stamp, then one `listOpen` made by the pass, and
  only when a tracked object that is no probe carries no epoch of a live tenure of this instance
  (another instance's, or a leftover of this one); rows 2 and 8 compare the object's task label
  and epoch label with the book, never a name; the ten rows of
  ADR 0021's verdict table as a data-driven spec, in the table's order with the first match
  deciding, each row and each adjacent pair that could collide: an own leftover whose task awaits
  a human is row 6, not row 8; a probe needs no listing. Consumers: `SandboxLifecycleTick`,
  `TakeCommand`'s start-up pass; the `run` pass keeps judging `manual` objects by age with no
  ownership verdict. "This instance" is `ProjectScope.instanceId()` (task 2.1a), read when a pass
  runs — never when the pass is built, since `ContainerRunSupportFactory` builds it in a bean
  constructor. Delete `CachedOpenTaskListing`,
  `OpenTaskListingSink`, the reaper's `listingSink` parameter, `StalenessMemory.staleRefs()` and
  `LivenessOracle`; grep gate `staleRefs(` → no hit; `SweepOwnershipBoundarySpec`;
  `SweepOwnershipRaceSpec` on virtual time: a task claimed at every offset between two passes of
  both loops keeps its box (FR12, NFR-C2, G6, M5, D15, D18)
- [x] 3.3 Sweep matrix over the new verdict: an unowned running round box is stopped, a stopped
  one kept, guard, judge, verification box and the three helpers (seed helper, salvage helper,
  probe — with a volume a probe mounted for itself) disposed at once; a round box its owner
  holds stopped while the attempt is verified is untouched; the objects of a task awaiting a
  human are neither aged nor disposed, whoever stamped them, and only a container of theirs
  still running under no live tenure is stopped; an unstamped object is left to the retention age
  (FR12, NFR-R5, D13, D14, D15)
- [x] 3.4 The sweep's verdict line carries the stamp (role, instance, epoch) in the log and in
  the ledger (scenario "A sweep action names the stamp it judged"): both ends of the declared pair `LedgerJsonMapper` ↔ `LedgerAggregator` +
  `SweepActionAggregator` change together, the round-trip spec covers the new fields. The registry
  row in `.claude/rules/manual-sync-pairs.md` is NOT edited on this branch — the implement stage
  may not touch `.claude/`; the task's report states the sentence the operator adds to that row
  after the merge (UX4, D7)
- [x] 3.5 `ClaimLossFlag` keyed by task and `ClaimEpoch`: `claimLost`, `isLost`, `reason` take the
  epoch; the `unconfirmed` methods stay keyed by task. A run reads its epoch from its tenure
  book. The beat does not read the book: the epoch is captured when the claim is registered for
  beating (`ClaimBeat.register`, called by `TakeClaimAndWork` after the claim is issued), kept
  with the held claim (`HeldClaims`) and passed by `InstanceHeartbeat` to
  `ClaimLostSink.claimLost(ref, epoch)`; `ServeShutdown` writes under the same captured epoch.
  Route the readers `TakeHeartbeat`, `ClaimBoundaryCheck`,
  `RevocationCheckingAttemptPersistence`, `TakeBatch`, `TakeEngineExecution`,
  `TakeContainerEngineExecution`; specs: lost, re-claimed by the same instance, the first round
  boundary passes; a beat's answer for the former tenure arriving after the re-claim is recorded
  under the former epoch; a loss of the present tenure still stops the run. `add-claim-return`
  changes the same signatures and is sequenced after this change (proposal, Impact) (FR13, D16,
  D18)

## 4. One box per attempt

- [x] 4.1 The round box is keyed by the round: `SandboxRoundEnvironmentSource` opens each round on
  a box created for it, the round role's `LiveBox` keyed by `RoundToken`, held by
  `ContainerRunSupport` in the lease's place. A round that opens gets a box at the branch tip; a
  round restored from its pending record gets one at its last registered commit (the `HEAD` its
  binding expects); an interrupted verification gets no round box. Delete `EnvironmentLease`,
  `SegmentPlanner` and `Segment`, carrying each duty of design D11's table to its named carrier:
  `SandboxRunSupport.reattachFor` and `liveEnvironment` become one `firstBox` (callers
  `FirstBoxStep`, `RunDescribe`; `ContainerResumePreparation` no longer asks for a box, task
  2.4); the denial position of a park reads the live box's `current()`; `SandboxModeSelector`
  resolves each stage's binding through `BindingResolver` itself and `Plan` carries the mode; the
  `List<Segment>` parameter leaves every signature — sweep `grep -rnw "Segment\|SegmentPlanner"
  --include='*.java'`, each hit removed or listed. Specs: a retry starts in a new box, a process
  left by a round is absent from the next attempt's box (real daemon), a restored pending round's
  box has `HEAD` on the round's last registered commit, the six moved live-box scenarios keep
  their markers. The descriptive served label arrives here (D14 as amended): the round box, its
  guard, its seed helper and a probe asked for it carry the `RoundToken` the box was created
  for, taken from the live box's key; `LabelStampIdentitySpec` asserts it equals the token the
  round holds (FR8, FR11, D11, D14)
- [x] 4.2 `SandboxCheckEnvironmentSource` holds one verification box per attempt for the `shell`
  and `command` checks, in declaration order — a new holder, not a key change: today the source
  creates and disposes a box per acquire. A command check's `Acquired.close()` leaves the box;
  the check-environment port gains the call by which the engine reports that the attempt's chain
  ended, made in a `finally` by the one place that runs the chain, and the source disposes the
  box there; `judge` and `program` requests keep a box per request. Specs on a real daemon: a
  process left by the round that rewrites result files cannot change the check's result; a second
  check sees what the first installed; the box is gone when the chain ended in a pass, a blocking
  failure and a cannot-verify. The descriptive served label of the verification, judge and
  `program` boxes — the attempt commit each is created at, with their guards, seed helpers and
  probes — is stamped here, and `LabelStampIdentitySpec` asserts it (FR8, FR11, G5, M4, D11,
  D14)
- [x] 4.2a The round's record without the box (D19), before task 4.3 stops the box:
  `EnvironmentAttemptPersistence.persist` builds the state commit from objects in the factory
  clone — the registered commit's tree with `state.json` and the trace replaced, that commit the
  only parent, the branch and the register in one ref transaction under a compare-and-swap; a
  check's pending commit is built the same way by the implementation the host has
  (`HostPendingCommit`, opened over the factory clone's `.git`; one class for both media); a
  round's own pending commit stays in `InBoxPendingCommit`. Delete `commitInBox` with its
  `putFile`s and harvest, `HarvestedStateCommitCheck.verify` and the state admission rule
  (`verifyPending` stays). Update both `Kept in sync with` javadocs of `GitAttemptPersistence` ↔
  `EnvironmentAttemptPersistence`; the report states the sentence the operator puts into the
  registry row after the merge. Architecture spec `StoppedBoxWriteBoundarySpec` in `:bootstrap`.
  Move the markers of the six scenarios that moved to "Sandboxed round protocol: a snapshot in
  the box, a state commit in the factory clone"; delete the markers of "Daemon-inserted commit is
  caught by the parent-check", "Tampered state file is caught by read-back" and "A tampered round
  trace is caught by read-back". Specs: the four new scenarios of that requirement, the one on a
  left process on a real daemon; the kill-point features of the state commit's row of design D9
  (FR8, G5, D7, D9, D18, D19)
- [x] 4.2b The salvage lands by content (D21, D18 row "Salvage import"). Verify first, with
  `file:line`: (1) the third instance of D21 — a return without a reply over a box whose round
  was discarded — by a spec that fails before the change; (2) that today a kill between the
  helper's commit and the landing loses the commit (the "nothing left" early return of
  `EnvironmentSalvage.salvageHarvested`). Then one class in `adapters/git` owns the import: the
  box's `HEAD` read from the quarantine; owed or not, from that `HEAD` against the branch and the
  trailers on it; the base as the merge base with the branch tip (D21 as amended 2026-12-02);
  `GnomeRangeInspection` over
  `base..HEAD` for path ownership; `git merge-tree --write-tree --merge-base` in the factory
  clone (measure on the git floor whether attributes can be ignored, and use that form if so);
  the result's factory-owned paths equal to the tip's; the commit landed on the tip through
  `RegisteredCommitWrite` with the trailer naming the box's `HEAD` (task 4.2c moves the landing
  under D22); a conflict → superseded: one
  WARN under a new `OperatorEvent` code naming the task, the box and the paths, the box kept, no
  exception, the resume continues. Consumers, both through `EnvironmentSalvage.salvageHarvested`:
  `ContainerRunSupport.salvageLeftovers` (helper) and `ContainerRunSupport.salvage()` (live box,
  revocation). `KeptBox.salvage` disposes the old box only when the import landed or owed
  nothing. Old-way sweep: `grep -rn "AdmissionRule.salvage\|salvage()" --include='*.java'
  adapters/git/src/main` and `grep -rn "HarvestAdmission" adapters/git/src/main/**/EnvironmentSalvage.java`
  → `AdmissionRule.salvage` deleted, no admission call left in `EnvironmentSalvage`; the report
  ends with the hits. Update both `Kept in sync with` javadocs of `WorktreeSalvage` ↔
  `EnvironmentSalvage` (the host needs no mirror: its worktree's `HEAD` is the branch tip).
  Specs: the three new scenarios of "Salvage of interrupted rounds" (`git/git-task-persistence`);
  `SalvageImportBoundarySpec` in `:bootstrap`; `SalvageImportRaceSpec` on real threads; the two
  kill-point rows D9 adds for the salvage join `BoxLifecycleKillPointSpec` in task 4.3;
  `ContainerModeResumeE2ESpec` green as written, by name through `scripts/linux-specs.sh` too.
  Then tick 4.2a (FR17, NFR-R6, FR9, D9, D18, D20, D21). As built on the branch this task meets
  D21 as amended: tick it and 4.2a without a new run, then do 4.2c before 4.3
- [x] 4.2c The pair has one owner, and a register moves only over a judged range (D22 as
  amended 2026-12-02, D23, D26; D18 rows "The pair's writes", "The judgement of a range",
  "Salvage import"). The three premises this task first asked to verify are answered: (1) was
  false — `adopt` and `createHead` also move the branch alone, and D23 names them; (2) was
  incomplete — `TaskBranchLocator`'s in-place fetch writes the register outside any transaction;
  git verifies that write itself, and D24 keeps it on that measurement; (3) holds (`ContainerRunSupport.java:243`, `:342`). Verify first, with `file:line`,
  and report before changing code if one does not hold (`.claude/rules/spec-mismatch.md`):
  (a) `new RefTransaction(` is spelled in `FactoryRegister.java` only; (b) no production code
  builds a `CommitRequest` that reaches `GitObjects.commit` without `.alongside` — the four
  construction sites are `TaskLifecycleCommitWriter.java:233` and
  `GitObjectsTerminalCommits.java:99,130`, all through `TaskLifecycleCommitWriter.build`
  (`:249`), and `RegisteredCommitWrite.java:89-90`; (c) which
  lifecycle writers read `task.json` or `state.json` at the tip and not at the register
  (`TaskLifecycleCommitWriter.java:75-80` and `GitObjectsTerminalCommits.java:94` are the ones
  the audit of 2026-12-02 named; `recordOutcome` reads at the register); (d) every caller of
  `WorktreeClosingCommit.close` (expected: `GitAttemptPersistence`, `WorktreeSnapshot`,
  `WorktreeSalvage`, `GitTaskRepository`) and what range each judges today; (e) that nothing
  catches `RoundBoundaryViolationException` by type, so one raised by a resume's lifecycle commit
  or salvage reaches the crash arm of `ClaimedRunFailureDispatch` (corrected 2026-12-03: that arm
  writes nothing to the branch and returns the task to the pool, so the refusal repeated on every
  pickup; D28 rule 4 and task 4.2f move it to the quarantine arm). Then:
  `FactoryRegisterRead.RegisterReading` carries the tip it read; `JudgedRange` is produced only
  by `GnomeRangeInspection` (a clean verdict over the reading's `register..tip` under the gnome
  range rule — commit rules and paths, the decisions subtree permitted, no factory top — or the
  nothing-above form for `AtRegister`), by `JudgedRange.refused(reading)` — accepted by the
  outcome writer alone, and only for an `Aborted` outcome — and by
  `JudgedRange.hostUndefended(reading)`; every
  `FactoryRegister` method that moves the register takes the reading and a `JudgedRange` made
  for it, refuses any relation but `AtRegister` and `AboveRegister`, and names both expected
  values in its transaction (the register's "must not exist" for a branch's first closing
  commit); `CommitRequest.alongside` carries the register's expected value and becomes
  mandatory, and `CommitBuilder.advanceRef`'s arm without it is deleted;
  `TaskLifecycleCommitWriter.build` and its callers pass the reading and the judgement, and the
  writers of (c) read the envelope at the reading's registered commit; `SalvageImport` takes
  the pair from one `FactoryRegisterRead.at` per pass, drops its own `rev-parse` of the branch,
  on `Diverged` and `NoRegister` throws `GitSalvageFailedException` naming the pair with
  neither ref moved, and lands through the owner — `RegisteredCommitWrite.landTree` is deleted
  and the class javadoc names its remaining writers; the host callers of (d) pass
  `JudgedRange.hostUndefended`; a violation found in a range this clone did not admit says so
  in its message. Old-way sweep, the report ending with the hits and what happened to each:
  `grep -rn "landTree\|rev-parse" adapters/git/src/main/**/SalvageImport.java` → none of the
  branch ref; `grep -rn "new RefTransaction(\|FactoryRegister\.\|register\.\(close\|advance\|adopt\|follow\|createHead\)(" --include='*.java' adapters application bootstrap sandbox`
  → every register move takes a reading; `grep -rn "new CommitRequest(" --include='*.java'
  */src/main */*/src/main` → each with `alongside`. Architecture specs in `:bootstrap`:
  `BranchAloneWriteBoundarySpec` (one file spells `new RefTransaction(`; one production caller
  each of `advance`, `adopt`, `createHead`; scan asserted reached) and
  `HostUndefendedRangeBoundarySpec` (the allowlist is the result of (d), each entry with its
  reason). Specs, with their scenario markers: "Mid-round work the branch took stays under the
  salvage" (the existing feature of `SalvageImportSpec`, its title brought to "onto the tip");
  the two salvage scenarios of "A salvage closes the range above the register"; the four of
  "A range above the register is judged by whoever closes it" on a real bare origin; "A register
  write that lost its reading lands nothing" and "The branch moves alone in two named places" of
  "The register moves forward under its own expected value"; `PairWriteRaceSpec` on real
  threads; the kill-point features of every closing writer green as written;
  `SalvageImportRaceSpec` and `ContainerModeResumeE2ESpec` green as written. The report states
  the item the operator adds to `.claude/rules/crash-consistency.md` after the merge — the two
  kinds of closing commit, the three rules of D22 and the four mechanisms of D23–D26, cited by
  capability — since the implement stage may not touch `.claude/` (FR17, FR18, FR19, NFR-R6,
  D18, D21, D22, D23, D26)
- [x] 4.2d Origin's pair is acted on only as observed (D24, D18 row "Origin's observation").
  Verify first, with `file:line`: (a) every production read of a tracking name —
  `grep -rn "trackingName()\|TaskBranchRefs.tracking(" --include='*.java' adapters/git/src/main`
  — sorted into reads that decide a write and display-only reads (`status`, `usage`); (b) the
  consumers of `DivergenceOutcome` and of `BranchLocation.RemoteTracking`, and what each does
  with a pair it could not refresh (`TakeDispositionResume.java:82-83` quarantines a `Bare` and
  an `Unregistered` branch, and `TakeWorkRouter.java:52-55` routes a `Bare` one to a fresh claim
  — both from `classifyShape` over whatever the locate answered); (c) that `TouchpointFetch` can tell "origin carries no register" from every
  other failure by git's own message under the pinned locale (`TouchpointFetch.java:67-73`).
  Then: `TouchpointFetch.fetch` returns an `OriginObservation` and deletes the clone's fetched
  copy of the register when origin answered that it carries none; `ReplicaPairReconciler` acts
  only on an observed pair and on an unobserved one moves nothing, returns as for an equal pair
  and logs one line naming the task and the fetch's failure; `FactoryRegister.adopt` takes the
  observation and the clone's reading and writes the register by the six arms of D24's table
  (`originRegister` and the `offLineRegister` parameter go); `BranchLocation.RemoteTracking`
  says whether it was observed, `TaskBranchAdoption.create` and the take disposition of (b)
  refuse an unobserved one as `BranchLocationUnavailableException` does today, and a display
  reader says the pair was not refreshed. Architecture spec `OriginObservationBoundarySpec` in
  `:bootstrap` (the allowlist is the result of (a), each entry with its reason, scan asserted
  reached). Specs on a real bare origin, with their markers: the four scenarios of "Origin's
  pair is acted on only as observed"; "A fetched register below the clone's is not written";
  the six arms as one data-driven feature; the existing reconcile scenarios of "Factory
  register ref" green as written (FR20, D18, D24)
- [x] 4.2e Every push carries the pair (D25, D18 row "The task's push"). Measured for D25 on
  2026-12-02 (git 2.56.1, macOS, both ref backends), so no question is open: an unforced push of
  a register that is not a fast-forward is refused and `--atomic` moves neither ref, and a push
  whose register is unchanged succeeds. Verify first: (b) every caller of `GitPush.branchOnly`
  and `RefspecPush` (expected: `HarvestAdmission.java:119`; `BestEffortPush.midRound`, whose
  null closing push selects the branch-alone arm at `BestEffortPush.java:129-130`, from
  `MidRoundPushListener.java:135`); (c) that the host mid-round
  push's own precondition (`HEAD` on the task branch, the old tip an ancestor) is unchanged by
  the second refspec. Then delete `GitPush.branchOnly` and `RefspecPush` and route every caller
  through `ClosingPush`. Old-way sweep: `grep -rn "branchOnly\|RefspecPush" --include='*.java'
  --include='*.groovy' .` → no hit; the report ends with the hits. Update the javadocs that say
  "the branch alone" (`HarvestAdmission.pushAdmitted`, `FactoryRegister`), and state in the
  report the sentence for the `GitAttemptPersistence` ↔ `EnvironmentAttemptPersistence`
  registry row (D7). Specs, with their markers: "A mid-round push leaves the register", "A
  mid-round push delivers a lost closing commit with its register" and "A register ahead of
  origin's is never rolled back" of "Factory register ref"; "Mid-round tip movement in a box is
  pushed" of "Best-effort push"; "Push names exactly the task branch" of "Push safety rules";
  `PushedPairIdentitySpec` on a real bare origin for both media, by name through
  `scripts/linux-specs.sh` too — it is the Linux measurement of D25's three push facts (FR21,
  D7, D18, D25)
- [x] 4.2f The foreign range and the operator's admission (D27, D28, D18 row "The foreign
  range"); the shape, the gate and the command are one delivery. The premises below were read
  in code on 2026-12-03 and are cited in D27 and D28; confirm each as you reach it, and stop
  with the five answers of `spec-mismatch.md` only for one that does not hold. Open points this
  task settles itself, each with `file:line` in the report and no question owed: (a) how a
  subcommand is declared and dispatched (`Subcommand`, `SubcommandDispatch`) and the exit code
  of a refused invocation, which `gnomish admit` follows; (b) the number `RunExitCodeMapper`
  gives the gate's exception — a code not in use, listed where the codes are documented; (c)
  the name of the new `TaskLifecycleEvent` and its subject, with every reader of lifecycle
  subjects and of `TaskLifecycleEvent.values()` shown to take it (the wire round-trip spec
  included); (d) the name of the new `RecoveryOwner` constant; (e) how `gnomish admit`
  reconciles a host task that has a worktree (through the worktree's reconciler, as
  `TakeResumeBootstrap.java:86-87` does) and one that has none (the clone's refs); (f) that
  deleting the clone's task branch makes the next pickup take origin's line — the exit the
  operator guide gives for D28's second risk row; if it does not, the guide gives the exit that
  does and the report says so. Build, in this order:
  0. The observation of a rewritten origin (D24 as amended 2026-12-03; this step comes before
     step 3, which cannot be reached without it): `TouchpointFetch.java:79` spells the branch
     refspec forced (`+<branch>:<tracking>`); the sweep `grep -rn 'new Refspec('
     --include='*.java' adapters/git/src/main` ends the report with every hit forced or unable
     to move. Specs: `TouchpointFetchSpec`'s row "a rejected update" stays as a failed fetch
     with the words git prints for a ref it could not write; `TouchpointFetchAtomicitySpec`
     keeps its marker and its title and stages the rejection that is still possible — a ref
     standing under the tracking name (`refs/remotes/origin/<branch>/x`), measured to fail the
     atomic fetch with the register's copy unmoved on both ref backends; two features on a real
     bare origin carry the marker of "A rewritten origin branch is observed" — the reconcile
     beside a local branch, and the locate with no local branch and a stale tracking ref, which
     then adopts origin's line. With that locate green, point (f) is settled as written: the
     clone's local task branch is deleted, nothing else.
  1. The shape (D28 rule 1): `TipRelation.AboveRegister(register, tip)` with its readers
     (`FactoryRegisterRead.java:86`, `FactoryRegister.java:102`, `BranchTipFactsReader.java:69`,
     `JudgedRange.java:79,151`, `BranchShapeClassifier.java:98`); `BranchShape.ForeignRange` in
     the classifier — above a registered commit that classifies `Parked` or `AwaitingApproval`,
     never `Answered` — and in every switch over the set (`BranchShape.java:102-195` with the
     table entries D28 rule 1 gives, `BranchShapeDiagnosis.phrase`, `TakeDispositionResume`,
     `ClaimlessDeliveredCleanup`, `BranchRepairLog`); the specs that count twelve
     (`BranchShapeSpec`, `BranchShapeOwnerSpec`, `BranchShapeClassifierPropertySpec`) and the
     javadoc of `BranchShape` and `TipRelation`.
  2. The gate (D28 rule 2): `TakeDispositionResume` routes `ForeignRange` into the resume; one
     class owns the read after the reconcile and throws `BranchQuarantineException`; its three
     callers are `TakeResumeBootstrap` (after `:87`), `TakeContainerResumeBootstrap` (after
     `:57`) and `ContainerResumeRunner` (after `:103`), each before its `reconcileRemote`;
     `RunExitCodeMapper` maps the exception; the architecture spec of the D18 row.
  3. The reconciler's arm (D28 rule 3): ahead of origin, the pair a foreign range, origin's tip
     at or above the clone's register, `forClone`, a tenure held — the diverged line's discard
     and its event; nothing moves in a host worktree or on a claimless path. The pair's owner
     gains no second writer: the move goes through `FactoryRegister`, and
     `BranchAloneWriteBoundarySpec` lists it.
  4. The violation at a resume (D28 rule 4): the port-level supertype of
     `RoundBoundaryViolationException`, the dispatch's quarantine arm ahead of the crash arm,
     the rethrow at `TakeDispositionResume.java:59`, and `TakeQuarantinePark`'s entry that takes
     the violation's sentence; a violation the engine turns into `Aborted` is untouched.
  4a. The revocation stop (D28 rule 4, the exception added 2026-12-03): the container stop
     catches the port-level violation around its salvage, lands nothing, keeps the box for the
     next holder's resume, and posts the stop note in a third wording of `RevocationStopNote`
     that carries the violation's sentence, then releases; no park, no abort record. Specs: the
     marker of "A violation at a revocation stop writes no park" on the caller's path
     (`TakeContainerEngineExecutionSpec`: the tracker received one note and one release and
     nothing else) and the note's wording; the report shows with `file:line` that the box
     survives the stop and that the next resume's salvage over it parks once. The host stop
     needs no change (`WorktreeSalvage.java:102`); the report confirms it.
  5. `gnomish admit <task>` (D27): the reconcile and the classification after it, the refusal
     for any shape but `ForeignRange`, `LifecycleRange.judged`, the admission commit through
     `TaskLifecycleCommitWriter.commit` with no tree edit and its trailer, the pair push through
     `ClosingPush`, one line on stdout saying what landed or what was refused and why. The
     import by content is not extracted: `SalvageImport` keeps its one caller.
  Old-way sweep, the report ends with the hits: `grep -rn "BranchShape.Unknown" --include='*.java'
  */src/main */*/src/main` → every hit has a `ForeignRange` neighbour or a stated reason; `grep
  -rn "AboveRegister" --include='*.java' */src/main */*/src/main` → no reader ignores the ids
  where it names the pair; `grep -rn "reconcileRemote(" application/src/main` → the three
  resume-start sites call the gate, the terminal-boundary one (`GitOutcomeRecorder.java:109`)
  does not need it. Specs, with their markers: the eight scenarios of "A range above a parked
  register is a foreign range" and the four of "An operator's edits land as a commit the
  factory writes", on a real bare origin where the scenario names origin; the modified
  scenarios of "Total branch-shape classification" and "Classification reads the factory
  register"; "A foreign commit at origin is refused by the resume's first closing commit" with
  its park and its unchanged abort accounting; a salvage whose box content breaks the rule
  parks once the same way; `RangeAboveRegisterSpec`'s "clean admitted range" feature stands on
  a task whose round is open; a race feature on real threads: an admission beside a `take` of
  the same task, one lands and the other acts on the pair it reads again; a kill feature: the
  pickup killed between the gate and the park, the next pickup parks once. User documentation,
  in the same task — the command is not delivered while a reader of the docs cannot find it:
  the `README.md` command table (the row beside `gnomish status` / `usage`, `README.md:148`);
  `docs/guides/operator-guide.md`, section "Escalation, Decision, and Acknowledgement Flow"
  (`:367`) — when an answer needs a change of the task's files, the three steps (commit, push
  onto the task branch, `gnomish admit <task>`) and that the admission comes before the task is
  returned to work, one worked example with the command's output, what a forgotten admission
  looks like (the task parked again, the diagnosis quoted, the reply not consumed) and each
  refusal with its fix (no foreign range; a merge commit or a factory-owned path → remove the
  commit from origin's branch, with the command; a pull request's "update branch" is that
  case), the exit of (f), and that a task parked by the abort fuse or a quarantine is outside
  the shape (D28); `docs/guides/operator-guide-run.md`, "Resuming a task" (`:84`), a pointer to
  that section and the new exit code; `docs/glossary.md`: foreign range, operator admission,
  and the shape count in the entries that state it; the CLI's own usage text and the
  unknown-subcommand message list `admit` wherever they list `status` and `usage`. Check: `grep
  -rn "gnomish admit" README.md docs/` hits each of the four documents, and every refusal the
  documents name exists in the command — the report quotes the documented example run against
  the built command (FR22, FR23, UX5, UX6, M8, D18, D26, D27, D28)
- [x] 4.3 Round box states (ADR 0021): stopped by its owner after the harvest and written to no
  more, disposed when the verdict lets the task continue, kept when it parks or when the run ends
  with no verdict read; never started again; `--discard-work` disposes without a salvage.
  The carriers are named in D13 as amended 2026-12-02; dispose and keep exist
  (`LiveBox.java:129-132` at the next round's key, `ContainerRunTermination.completeAndDispose`,
  `keepStopped`) and are not rebuilt. New: `TaskExecutionEnvironment.stop()` (the container
  stopped, volume and network kept, a second call a no-op, nothing on the host; the container
  adapter through `ContainerEnvironmentKeeper.stopKeeping` for its own box; `SelfChecked`,
  `Leased` and the conformance kit's decorator pass through, `SalvageHelper` refuses as it
  refuses the other round operations); `RoundBox.stop()`, which stops the recorded box and
  remembers it; `SandboxRound.closeRound` calls it through a role interface after its closing
  snapshot returned — never from `goPending` or `discard`, and not when the snapshot threw.
  `RoundBoxView.requireCurrent` answers only a box that is not stopped, and
  `ContainerRunSupport.revocationSalvageAndPush` salvages in the live box only then; after the
  stop it pushes without a salvage. Verify first, with `file:line`: every production `exec`,
  `putFile` or `harvest` on the round box between `closeRound` and the next round's open
  (expected: none after task 4.2a; the denial position is an in-memory read), and what
  `keepStopped` and the live box's dispose do with a box already stopped (expected: a no-op and
  a normal dispose). `EnvironmentSalvage.hasLeftovers()` (`EnvironmentSalvage.java:151`) and its
  `discard()` are removed if the sweep shows no production caller.
  `BoxLifecycleKillPointSpec`: kill after
  each step of every sequence of design D9's table (its third row recovers as its fourth:
  re-verified and released without a salvage), run the pickup, assert the state, the
  convergence and a no-op second pass; its features name the scenarios of "Box states and
  transitions" they cover, one marker each (FR16, NFR-R5, D9, D13)
- [x] 4.4 Remove the keys: delete `Sandbox.requiresFresh` and `VerifyCheck.VerifyIn` with their
  readers — `StageDefinitionMapper`, `SandboxDto`, `VerifyCheckKnobs`, `VerifyCheckMapper`,
  `VerdictCheckRule`, `ProgramCheckPlacement`, and the readers the audit of 2026-12-02 found
  beyond that list (`VerifyCheckDto`, `PipelineMapper`, `ExecutorDto`, `ExecutorBlockShape`,
  `StructuralValidation`, `StageDefinition`, `HostCheckEnvironmentSource`, `ShellExecutor`;
  `SandboxCheckEnvironmentSource` holds none any more), and whatever else `grep -rn "requiresFresh\|VerifyIn\|verifyIn\|requires-fresh\|verify-in"
  --include='*.java'` over `*/src/main` shows (the loader's key tables among them); the loader
  reports `requiresFresh` and `verifyIn` — the keys a manifest spells — and their kebab-case
  spellings as located errors naming the key and its removal (today the kebab-case form is an
  unknown-field error, `StructuralParse.java:75,133`); `ContainerEnvironments.judgeEnvironment`
  has no production caller and goes, or the report says who needs it;
  delete the test markers of the retired scenarios ("Segment switch reuses resume mechanics",
  "Reuse within a segment avoids repeated clones", "Same-box with a secret is refused", "Stale
  claim means dead owner", "Tightening is accepted" — two of the five still carry a marker) and
  any exemption line naming them (FR10,
  D11)
- [x] 4.5 Old-way sweep for the group: `grep -rn "requiresFresh\|VerifyIn\|SAME_BOX\|FRESH_BOX\|
  verify-in\|requires-fresh\|Segment" --include='*.java' --include='*.groovy' --include='*.yaml'
  --include='*.md'` over the modules, `docs/` and `.gnomish/` — every hit removed or listed with
  its reason; the sweep result goes into the report (FR10, D18)

## 5. Free-space condition

- [x] 5.1 `RuntimeDiskProbe` (role interface in `:domain`, where the engine that asks it lives
  — D17 as amended 2026-12-02; the adapter runs a one-shot
  `--rm` container of the sandbox image, no network, role `probe`, reporting free bytes and
  inodes of an anonymous volume mounted for it that carries the probe's labels and goes with the
  container) and `DaemonConditionKind.RUNTIME_DISK` with its token in `ConditionTokens`: asked
  before every box is created — round, verification, judge, `program` request; under the
  thresholds the daemon first disposes its own unowned leftovers and reads again, then throws the
  typed refusal: one exception type declared in `:domain`, which `OperatorPreconditionRefusals
  .kindOf` classifies as it does the other five. Verify first, with `file:line`: every
  `catch (RuntimeException` between a box's creation and `ClaimedRunFailureDispatch` — the
  audit of 2026-12-02 named `RoundExecution.java:115`, `VerifyOrchestrator.java:165` and
  `AgentCheckBinding.java:109`, each of which turns the refusal into a failed result today.
  Each rethrows that one type before it classifies anything, and the round and check sources
  do not wrap it (`SandboxCheckEnvironmentSource.materialized` wraps every other creation
  failure into `CheckEnvironmentUnavailableException`), so the run ends as
  `TakeResult.OperatorPreconditionUnmet` wherever it is met; who disposes the unowned leftovers
  before the refusal in `take` and `run`, which have no sweep loop, is named in the report: `serve` raises the condition and
  returns the task, `take` exits 8, `run` exits as for the other conditions; met before the
  verification box of a registered round it leaves the round box kept and the round to be
  re-verified, with no attempt burned and no escalation. Thresholds in the host file (defaults
  10 % bytes, 5 % inodes); operator line with the free and required space and the command to run;
  `DaemonComponent`, the catalog code and the operator guide follow the existing conditions;
  the features name the six scenarios of "Too little runtime free space" they cover, one marker
  each (FR14, UX3, D14, D17)
- [x] 5.2 Failed-round gate (D17 as amended 2026-12-04; FR15). One engine class holding the
  `RuntimeDiskProbe` as a field (`StageAttemptLoop` and `RoundExecution` are at the file cap; the
  probe reaches it through `EnginePorts`), asked by `StageAttemptLoop` once per round, between
  `roundExecution.execute` (`StageAttemptLoop.java:105`) and the round's record — before either
  `journal.commit` (`:108`, `:120`) and before the unrecorded arm returns (`:127`). It asks when
  the round's outcome carries a failed result: the executor's result failed in any class, or any
  check result of the round is not a pass (an advisory one included); a pass, a question and a
  pending wait are not asked about. Under the thresholds it throws `RuntimeDiskRefusedException`
  with that reading (`DiskHeadroom.require`); it reads only, no reclaim. A probe whose `read`
  throws leaves the outcome as it is, with one WARN line by `logging.md`. Host mode is handed a
  probe that always reads sufficient, a Local Default in `:domain`. The rethrows of task 5.1
  stay. Verify first, with `file:line`, and report before coding if one fails: (a) no other place
  turns a round's or a check's result into a record — the sweep is `grep -rn "journal.commit\|
  recordQualityFailure(\|recordUnburnedRound(" --include='*.java' domain/src/main
  application/src/main`; (b) nothing between the loop and `ClaimedRunFailureDispatch` catches
  the refusal thrown from there; (c) the state of the round box on that exit, for a closed round
  and for a discarded one, and the resume step that takes each. Specs: data-driven over (outcome,
  headroom) on a faked probe — every failure class of the executor, a failed and a cannot-verify
  check, an advisory failure under an overall pass, against sufficient, under, and unreadable —
  asserting the probe is asked once, nothing is committed under the condition, and nothing is
  asked for a pass; and on a real bare origin the two pickups: after a check failure the same
  attempt commit is verified again, after an executor failure the round runs again under the same
  attempt number, each with a no-op second pass. Markers for the four scenarios of "A failure
  under the free-space condition is not a verdict"

## 6. Law tree wiring

- [x] 6.1 Wire the law (D8 first row as amended 2026-12-02 and 2026-12-04). `EnvironmentLaw`, a
  role interface in `sandbox/core` with the one operation "seal this run's law into this
  environment", which `LawMaterializer` implements. The three rules of the 2026-12-04 amendment:
  (1) one opening per run — `RunAssembly.openLaw(LawBinding)` returns the role interface
  `OpenedLaw` (`:application`: binding, law commit, `EnvironmentLaw`), implemented by `RunLaw`
  alone; `describe` takes it in the binding's place, `DescribedLaw` carries it, `assemble` opens
  nothing (`RunAssembler.java:79` goes), `lawCommitOf` is removed and `ManualRunLawBinding.bind`
  returns the law it opened; every path opens where its binding is first known
  (`TakeContainerFreshClaim` before `:106`, the callback of `ResumeLawBinding.resolve` at
  `TakeContainerResumeRunner.java:82,101`, `ContainerGitModeRunner.java:75`, the container resume
  outcomes, and the host twins `TakeEngineExecution.java:141`, `GitModeRunner`,
  `GitResumeContinuation`, `ManualRunDescribe`, `ManualRunDrive.java:126`); (2) the law is an
  argument — `SandboxRunSupport.firstBox(EnvironmentLaw)` and `pieces(pending, EnvironmentLaw)`,
  `FirstBoxStep.makeLive` and the box medium of `RunDescribe.java:92` pass it,
  `SandboxRoundEnvironmentSource` and `SandboxCheckEnvironmentSource` hold it as a field,
  `RoundBox.first`/`forRound` take it and `LiveBox.environmentFor` takes the materializer with the
  call; no set-once field, no nullable law, `ContainerSupportFactory.create` unchanged; the host
  sources (`ExecutorAdapterSelector.java:93`, `ShellCommandCheckRunner.java:78`) take it from the
  same opened law inside the assembly; (3) the tree is read once per run — collected at the first
  seal, published once with no lock held across the read, written by every later seal. Verify
  first, report before coding if one fails: (a) `grep -rn "RunLaw.open(\|lawCommitOf("
  --include='*.java' */src/main` → after the task one call site of the first, none of the second;
  (b) no path reaches `firstBox`, `pieces`, `describe` or a host source without an opened law in
  hand — list each caller with the line its binding is known at; (c) where `:bootstrap` takes its
  `RunLaw` back from an `OpenedLaw`, a foreign implementation is refused loudly, and
  `LawContentBoundarySpec` pins the one implementation. Specs: `OpenedLawIdentitySpec` on a real
  working tree (a law file edited after the first seal: the later environment holds the first
  reading, and the engine's frozen law is of the same opening), with the marker of the scenario "A
  working-tree law is sealed as the run first read it"; a real-thread spec of two first seals
  racing (both write one reading; `lock-scope.md`). Each production site that
  materializes an environment for a round or a check seals right after its `materialize`:
  `RoundBox.java:59` (inside the live box's materializer, so once per box),
  `HostRoundEnvironmentSource.java:90`, `SandboxCheckEnvironmentSource.java:143`,
  `HostCheckEnvironmentSource.java:35`, `AgentCheckBinding.java:96`; exempt, each named in the
  gate with its reason: `RunDescribe.java:96` (a describe preflight runs no round and no check)
  and the conformance kit (`ProgramCandidate`, `WireObservation`: no task law). The variable is
  the environment's: `HostTaskExecutionEnvironment` and `ContainerTaskExecutionEnvironment` add
  `GNOMISH_LAW_DIR` to every child once they hold a sealed tree (`:129`, `:135`), after the
  allowlist's composition, so no caller's fragment sets or overrides it; no other file spells the
  variable's name for a child. `SealedTreeContractSpec` gains the three features of D8's row
  (carried after a seal, absent before one, a fragment cannot set it) against both adapters;
  spec: a check running `$GNOMISH_LAW_DIR/verify/run-tests.sh` ignores the working-copy edit
  (FR1, M1, D8)
- [x] 6.2 Old-way sweep: `grep -rn "LawSource\|sealTree(" --include='*.java' */src/main
  */*/src/main` (`adapters`, `sandbox/*`, `bootstrap`, `application`) → law content enters an
  environment only through `LawMaterializer`; architecture spec `LawContentBoundarySpec` in
  `:bootstrap` pinning it (allowlist with reasons, asserted reached), and
  `grep -rn "\.materialize(" --include='*.java' */src/main */*/src/main` → every hit seals the
  law or is one of D8's named exemptions; the two text
  paths listed as the named exemptions — the judge criteria, and a stage's instructions read
  for the prompt (`ProgramRequests.java:56`, `ExecutorPromptBuilder.java:70`) (D8)
- [x] 6.3 Glossary: law directory, opened law (the one opening of a run's law: its binding, its
  law commit and the tree every environment of the run is sealed with; D8 as amended 2026-12-04),
  protected path, `diff-scope`, advisory check (a check
  declaring `severity: advisory`; distinct from the below-threshold finding of a blocking check),
  task base (the task record's `baseCommit`, the commit the task branch was created from);
  origin observation, judged range, and the "Factory register" entry's sentence on pushes (every
  push carries the pair);
  operator guide section on moving verification assets under `.gnomish/`; glossary entries for round box,
  verification box, kept box, superseded box (a kept box whose changes the salvage could not join
  with the branch), salvage helper, probe, box stamp (its decision fields and the
  descriptive served value), run ownership and the tenure book (the instance's live tenures,
  the owner's lease of every object stamped with their epochs); the "Instance id" wording says
  one per process

## 7. Protected paths and diff-scope

- [x] 7.1 Loader: `protected:` globs (lexical validation, law-tree glob rejected),
  `allows-protected` (error without `protected:`), `severity` enum with round-trip spec (FR2,
  FR6)
- [x] 7.2 The glob grammar and the matcher, both in `domain/verification` and JDK-free (D8,
  `ProtectedPathMatcher` row as amended 2026-12-04; `DomainPuritySpec` stays untouched):
  - `ProtectedGlob`: `parse` is its one constructor and answers a value or a refusal with its
    reason. The grammar is the three rules of the amendment: `/`-separated non-empty segments
    (it calls `RepoRelativePath.isNormalized` for the path form); a segment `**` is zero or more
    whole segments; elsewhere `*` is zero or more characters and `?` exactly one, within a
    segment; other characters match exactly; `[`, `]`, `{`, `}`, `\` and a `**` joined to other
    text are refused, the refusal naming the character.
  - `ProtectedPathMatcher`, built from `ProtectedGlob` values only, producing `ProtectedChanges`
    from a path list with change kinds; a path is protected when a glob matches it or one of its
    ancestor directories, and the entry names the first declared glob that did.
  - Consumers, each visited in this task: `ProtectedDeclarations.checkGlob` reports a refused
    glob as a located error at `protected[i]` and keeps the law-tree and `allows-protected`
    rules; `PipelineMapper.java:150` and `PipelineDefinition.protectedGlobs` carry
    `List<ProtectedGlob>`, never strings. Verify first and report: how the mapper carries a
    refused declaration to the error list while the model field is typed (name the precedent in
    the mapper it follows). `diff-scope` (7.3) and `CheckRound` (7.4) take the matcher from the
    law model.
  - Old-way sweep: `grep -rn "PathMatcher\|getPathMatcher(\|glob:" --include='*.java'` over
    production sources (no hit on 2026-12-04) and every reader of `protectedGlobs()`.
  - Specs: data-driven grammar and match tables (every rule, every reserved character, zero and
    many segments under `**`, the ancestor rule, exact case); the loader spec for the refusal;
    `ProtectedGlobOwnerBoundarySpec` in `:bootstrap` (no production file spells `PathMatcher` or
    `getPathMatcher(`, the scan asserted to reach every module). The glossary entry "protected
    path" gains the grammar in one sentence and the ancestor rule.
- [x] 7.3a The attempt's changes, one producer per run (D2 as amended 2026-12-04, D8 rows "Task
  base read" and `AttemptChangesSource`; FR3, FR4, NFR-R2):
  - Extract the base read of `TaskHistory.of` (`TaskHistory.java:69-79`: the envelope revision,
    `TaskJsonMapper.readDto`, the object-id check) into one function; `TaskHistory` calls it.
  - `gitobjects`: one operation listing what changed between two commits — paths with change
    kinds, no rename detection, NUL-separated output — and the lines added and removed.
  - `AttemptRange` and `AttemptChangesSource` (role in `:application`, implementation in
    `adapters/git`), built once in `ExecutorAdapterSelector.stageRounds` over the run's round
    cell on either branch medium; no range for the in-place run. No bootstrap passes a base in.
  - Verify first and report: every production reader of `baseCommit()` (grep), and for each
    whether it reads a range or another duty of the record; which read of the round cell yields
    the attempt commit while a check round runs, on the host cell as on the container's.
  - Specs: the source on a real bare origin, fresh and after a resume, on both media; a
    malformed or missing `task.json` refuses; `AttemptChangesBoundarySpec` in `:bootstrap` (the
    change listing has one production caller).
- [x] 7.3 `diff-scope` built-in in `adapters/check` (FR3, NFR-R2, NFR-O1, UX1, M1, D2 as
  amended): judges the `AttemptChangesSource` answer through the law model's
  `ProtectedPathMatcher`; one finding per protected path "protected path changed: <path> (by
  <glob>)", level `note` when the stage allows it; a deletion fails regardless; the setting
  `max-changed-lines` in its describe settings schema (positive integer, absent = no cap,
  envelope paths not counted), a refusal naming the size and the cap; `failed` with class
  `infrastructure` when the source has no range or cannot read it. It does not narrow the
  working copy. The stage reaches it as a binding argument: `CheckBinding.bind`,
  `RegistryEntry.bound`, `CheckDispatch.bind` and `CheckRoundRoute.bound` gain the request's
  `StageDefinition`, and every existing binding is visited. Registered in `ExecutorRegistry`
  and dispatched box-less like `github-actions` (no environment opened, no describe field).
  Verify first and report: where a built-in's settings are checked against its describe schema
  at load, so a non-positive cap is a located error. Specs on a real bare origin for each
  scenario of the requirement, the host-run scenario included.
- [x] 7.4 Attach `ProtectedChanges` to every `verdict` request as the optional role input
  `roleInputs.protectedChanges`, at the one place a `verdict` request's role inputs are built
  (`CheckRound.java:139-147` in `:bootstrap`, not the engine), from the same
  `AttemptChangesSource` and matcher `diff-scope` uses: `RoleInputs`,
  `executor-request.schema.json`, the reference
  executor and the conformance kit's wire check accept it (absent reads as empty); the judge
  prompt renders it inside the data delimiters. A law with no `protected:` globs never calls the
  source; a law with globs whose changes cannot be read sends no request and fails the check as
  `infrastructure`. `ProtectedChangesIdentitySpec`: the judge's list equals `diff-scope`'s, on
  the host and the container medium (FR4, D3, D8)

## 8. Repo-local policy isolation

- [x] 8.1 Runner: per-round factory-owned config directory, set the describe-declared variable,
  append the declared flags; a round of a describe declaring neither is refused as
  `failed/infrastructure` before any process starts and before anything is written; no loader
  refusal and no `allow-repo-policy` key (D4 as amended 2026-12-05, NG13); a feature of
  `RepoPolicyIsolationOwnerSpec` lists every production `implements AgentDialect`, fails on an
  unlisted one, and asserts each listed dialect's describe declares a variable or a flag (shown
  red with a planted dialect that declares neither); specs with the fake agent recording
  argv and `CLAUDE_CONFIG_DIR`: attempt 2 after a widening `.claude/settings.json` has the same
  effective policy, each flag appears once on the argv; the directory starts each round with
  factory-written content only and dies with the round; credentials reach the round only through
  the describe-declared variables, never a login under the operator's home; operator guide names
  the credential variables a host operator sets (FR5, NFR-S2, M2, D4)
- [x] 8.2 The Claude describe stops declaring `--strict-mcp-config` (the policy compilation keeps
  rendering it; `ClaudeEnvironment.POLICY_DISABLING_FLAGS` and `ClaudeDialectDescribeSpec`
  updated) — the describe's `CLAUDE_CONFIG_DIR` and `--setting-sources=user` already landed in
  `extract-agent-round-runner`; grep gate `--strict-mcp-config` in `adapters/agent/src/main` →
  `ClaudePolicyCompiler.java` only; paid-smoke recorder scenario asserting the effect on the real
  CLI (recorded fixture) (FR5, D4, D8)

## 9. Advisory severity

- [x] 9.1 `VerifyOrchestrator`: record advisory results with severity, treat as passed for
  control flow — an advisory non-pass never stops the chain, a blocking one still does — infrastructure failure of an advisory check logged as
  unavailable; the report line and the ledger tag `advisory`; the severity is carried by the
  two record mappers (`StateCheckDto` in `adapters/git/.../state`, read back on a resume, and
  `status/json/CheckDto` in `:application`; say in the report whether `usage/json/CheckDto`
  needs it), each with a round-trip spec, and by both ends of the ledger pair
  (`LedgerJsonMapper` ↔ `LedgerAggregator` + `SweepActionAggregator`); data-driven control-flow
  spec. The publication of the notes to the tracker is task 9.2 (FR6, UX2, D5, D8)
- [x] 9.2 Tracker reports list the recorded rounds (FR24, FR6, UX2, D5 as amended 2026-12-05, D8
  "Recorded rounds of a task" row). Consumers, each shown to take the rounds from
  `TaskStoreGit.usageHistory` and none from a state's round list: `TakeFinishReport.finish`
  (fresh, through `TakeOutcomeDispatch`), `TakeReconcileFinish.deliverCompleted` and
  `finishUncleaned` (recovered), `TakePauseExit.finish` (fresh, and recovered through
  `TakeReconcile` and `TakeLoadedBranchRoutes`). The report builder takes the recorded rounds as
  a type only the store's read produces — found, or unavailable with a reason — and has no
  parameter for `TaskState.attempts()`; the collaborator that reads is a field of the exits'
  owner, never a new parameter relayed down the take chain. The renderer lists stage by stage
  (the stage is the record's own, `AttemptRecord.stage()`), each round with the check lines it
  renders today, advisory notes and run URLs included. An unavailable history is one report
  line with its reason and a WARN, and the tracker write goes on. The listing is budgeted: the
  tracker comment limit becomes one constant that `AbortCauseBudget` and the report budget both
  read; over the budget the oldest rounds keep their summary line, and one line gives the count
  and names `gnomish usage`. Old-way sweep: `grep -rn 'StatusReport.build(' --include='*.java'`
  — the two take exits go through the new builder; `RunnerOutcomeLoop`, `CompletedResume` and
  `BranchStateReader` stay and are the exempt list of `TrackerReportRecordBoundarySpec`
  (`:bootstrap`, each file asserted reached). `Engine.java:185` and `TaskState.advanceTo` are
  not changed. Specs: the scenarios of "A tracker report lists the rounds the task branch
  records" and "A tracker report's round listing is bounded" (`tracker/tracker-take`), "An
  earlier stage's advisory note reaches the finish report" and the tracker half of "Lint
  warnings do not block" (`verification/verification-hardening`; the `@PendingFeature` of
  `TakeFinishReportAdvisorySpec` goes away); `TakeFinishReportRunUrlSpec` is rewritten over a
  history the engine really records, never a hand-built end state with rounds; identity
  `TrackerReportRecordIdentitySpec` on a real bare origin, host and container medium: a fresh
  finish and one recovered after a kill behind the outcome commit post the same text with the
  rounds of every stage. Say in the report where the container medium's clone holds the
  register at the moment of the read, with `file:line`

## 10. Threat registry and docs

- [x] 10.1 Reword #22, add two rows under the next free numbers (51 and 52 today): verification
  assets in gnome-writable space, and repo-local agent policy widening, with closing mechanisms, note the host-mode limitation on #6; verify
  numbering is unique and sections are topical (FR7, M3); rows 5 and 39 lose
  their remainder on state carried between rounds of one box (row 5 words it "of one box" and
  names the pickup "D4 of harden-verification-integrity") and name FR8 as the closure; row 39
  keeps the code a check executes in its own box (NG7) (FR7, D6)
- [x] 10.2 Operator guide (`operator-guide-sandbox.md`, `operator-guide-serve.md`): one box per
  attempt and the verification box, the removed keys with the load error, kept boxes and
  retention, the stamp labels, the runtime-disk condition and its settings; the sections on
  `verify-in: fresh-box` and the round-boundary remainders are rewritten
  (`operator-guide-sandbox.md:286,633,636`; `docs/glossary.md:587,992` — the reference pipelines
  and `docs/reference-pipelines.md` never carried the keys); the guide says a push onto a parked
  task's branch needs an admission — the section task 4.2f wrote on `gnomish admit` is linked
  from here, not repeated (D27, D28) — and how to publish a register that lags a closing commit (D25, D26); `docs/adr/0021-one-box-per-attempt.md` is
  linked from the guide and the glossary (FR16)

## 11. Integration

- [x] 11.1 End-to-end in container mode on a real daemon: a stage whose first attempt leaves a
  background process and a file under the task user's home fails its check, retries in a new box
  that holds neither, and passes; the task then parks at a manual checkpoint and its last round
  box is kept stopped; a sweep pass during every step touches none of the task's objects; the
  report gives the measured box overhead of one attempt — two creations and their disposal,
  dependency install excluded — against the 30 seconds of NFR-P1 (G5, G6, M4, M5, NFR-P1)
- [x] 11.2 End-to-end in container mode: law with `protected: [gradlew, src/test/**]`, a `shell`
  check from `GNOMISH_LAW_DIR`, an attempt that edits `gradlew` to `exit 0` fails `diff-scope`
  before the shell check runs; an advisory check reports without burning an attempt (M1, G4)
- [x] 11.3 The modules holding platform specs through `scripts/linux-specs.sh` first, then the
  root `./gradlew check` once; sweep report for the rows of D8 and D18; the scenarios of
  "A box is registered before it exists" (`sandbox/sandbox-lifecycle`), "Takeover of a task whose
  box still runs stops it first" (`tracker/tracker-take`) and "A kept box is named when it is
  kept" (`observability/factory-logging`, whose line must name the task beside the container)
  carry their markers by now, or the report says which task left them; recommend a commit message
