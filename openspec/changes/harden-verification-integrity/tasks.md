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
- [ ] 4.2c The salvage is a closing commit over the range above the register (D22, D18 row
  "Salvage import"). Verify first, with `file:line`, and report before changing code if one
  does not hold (`.claude/rules/spec-mismatch.md`): (1) every production path that moves a task
  branch without its register in the factory clone of a sandboxed task — expected: the
  mid-round admission alone (`FactoryRegister.advance` from `HarvestAdmission.move`), besides
  the creation of an absent branch; (2) every ref transaction that moves a register also moves
  the branch under its expected value or verifies it unmoved (`FactoryRegister.close`, `adopt`,
  `follow`, `CommitBuilder.transaction`); (3) who pushes a salvage commit that landed in the
  clone when the pass was killed before its push and the next pass owes nothing — a salvage
  commit no path pushes is a finding. Then: `FactoryRegisterRead.RegisterReading` carries the tip
  it read; `SalvageImport` takes the tip and the register from one `FactoryRegisterRead.at` per
  pass and drops its own `rev-parse` of the branch; it lands on `AtRegister` and
  `AboveRegister`, and on `Diverged` and `NoRegister` throws `GitSalvageFailedException` naming
  the pair, with neither ref moved; on `AboveRegister` it judges `register..tip` through
  `GnomeRangeInspection.inspect` (commit rules and paths, the decisions subtree permitted, no
  factory top) before the merge, a violation being `RoundBoundaryViolationException`; the
  landing is a method that takes the reading — `RegisteredCommitWrite.landTree` is deleted and
  the class javadoc names its remaining writers. Old-way sweep: `grep -rn "landTree\|rev-parse"
  adapters/git/src/main/**/SalvageImport.java` → no `landTree`, no `rev-parse` of the branch
  ref; `grep -rn "\.advance(" --include='*.java' adapters application bootstrap sandbox` →
  the one call; the report ends with the hits. Architecture spec `BranchAloneWriteBoundarySpec`
  in `:bootstrap`, its allowlist the result of (1), each entry with its reason, the scan
  asserted to reach every entry. Specs, with their scenario markers: "Mid-round work the branch
  took stays under the salvage" of "A container salvage lands as a commit the factory writes"
  (the existing feature of `SalvageImportSpec`), and the three scenarios of "A salvage closes
  the range above the register" — the range judged (a commit planted on the branch above the
  register, no admission), a branch that left its register (both relations, data-driven), and
  the architecture spec's scan; `SalvageImportRaceSpec` and `ContainerModeResumeE2ESpec`
  green as written. The report states the item the operator adds to
  `.claude/rules/crash-consistency.md` after the merge — the two kinds of closing commit and the
  three rules of D22, cited by capability — since the implement stage may not touch `.claude/`
  (FR17, FR18, NFR-R6, D18, D21, D22)
- [ ] 4.3 Round box states (ADR 0021): stopped by its owner after the harvest and written to no
  more, disposed when the verdict lets the task continue, kept when it parks or when the run ends
  with no verdict read; never started again; `--discard-work` disposes without a salvage.
  `BoxLifecycleKillPointSpec`: kill after each step of the four sequences of design D9, run the
  pickup, assert the state, the convergence and a no-op second pass (FR16, NFR-R5, D9, D13)
- [ ] 4.4 Remove the keys: delete `Sandbox.requiresFresh` and `VerifyCheck.VerifyIn` with their
  readers — `StageDefinitionMapper`, `SandboxDto`, `VerifyCheckKnobs`, `VerifyCheckMapper`,
  `VerdictCheckRule`, `ProgramCheckPlacement`, `SandboxCheckEnvironmentSource` (its `SAME_BOX`
  arm), and whatever else `grep -rn "requiresFresh\|VerifyIn\|verifyIn\|requires-fresh\|verify-in"
  --include='*.java'` over `*/src/main` shows (the loader's key tables among them); the loader
  reports `requires-fresh` and `verify-in` as located errors naming the key and its removal;
  delete the test markers of the retired scenarios ("Segment switch reuses resume mechanics",
  "Reuse within a segment avoids repeated clones", "Same-box with a secret is refused", "Stale
  claim means dead owner", "Tightening is accepted") and any exemption line naming them (FR10,
  D11)
- [ ] 4.5 Old-way sweep for the group: `grep -rn "requiresFresh\|VerifyIn\|SAME_BOX\|FRESH_BOX\|
  verify-in\|requires-fresh\|Segment" --include='*.java' --include='*.groovy' --include='*.yaml'
  --include='*.md'` over the modules, `docs/` and `.gnomish/` — every hit removed or listed with
  its reason; the sweep result goes into the report (FR10, D18)

## 5. Free-space condition

- [ ] 5.1 `RuntimeDiskProbe` (role interface in `:application`; the adapter runs a one-shot
  `--rm` container of the sandbox image, no network, role `probe`, reporting free bytes and
  inodes of an anonymous volume mounted for it that carries the probe's labels and goes with the
  container) and `DaemonConditionKind.RUNTIME_DISK` with its token in `ConditionTokens`: asked
  before every box is created — round, verification, judge, `program` request; under the
  thresholds the daemon first disposes its own unowned leftovers and reads again, then throws the
  typed operator-precondition refusal the other conditions throw. The round and check sources
  rethrow it (`SandboxCheckEnvironmentSource.materialized` must not wrap it into
  `CheckEnvironmentUnavailableException`), so the run ends as
  `TakeResult.OperatorPreconditionUnmet` wherever it is met: `serve` raises the condition and
  returns the task, `take` exits 8, `run` exits as for the other conditions; met before the
  verification box of a registered round it leaves the round box kept and the round to be
  re-verified, with no attempt burned and no escalation. Thresholds in the host file (defaults
  10 % bytes, 5 % inodes); operator line with the free and required space and the command to run;
  `DaemonComponent`, the catalog code and the operator guide follow the existing conditions
  (FR14, UX3, D14, D17)
- [ ] 5.2 Failure classification: when a round or a check ends in a failure the engine asks the
  probe once; under the condition the result is an infrastructure failure naming the runtime
  disk and no attempt is burned; data-driven spec over (failure, headroom) (FR15, D17)

## 6. Law tree wiring

- [ ] 6.1 Wire it into the two round environment sources (`HostRoundEnvironmentSource`,
  `SandboxRoundEnvironmentSource`: at the open, for every registry entry — in a box that is once
  per box, since group 4 gives each round its own) and the two check
  environment sources (`HostCheckEnvironmentSource`, `SandboxCheckEnvironmentSource`); set
  `GNOMISH_LAW_DIR` in the child-environment composition (`ExecCommand.env` through
  `ChildEnvAllowlist`) so every child — agent, `shell`, `command`, `program` — receives it; spec:
  a check running `$GNOMISH_LAW_DIR/verify/run-tests.sh` ignores the working-copy edit (FR1, M1,
  D8)
- [ ] 6.2 Old-way sweep: `grep -rn "LawSource\|sealTree(" --include='*.java' */src/main
  */*/src/main` (`adapters`, `sandbox/*`, `bootstrap`, `application`) → law content enters an
  environment only through `LawMaterializer`; architecture spec `LawContentBoundarySpec` in
  `:bootstrap` pinning it (allowlist with reasons, asserted reached); the judge criteria path
  (law source text) listed as the named exemption (D8)
- [ ] 6.3 Glossary: law directory, protected path, `diff-scope`, advisory check (a check
  declaring `severity: advisory`; distinct from the below-threshold finding of a blocking check),
  task base (the SHA of the task's base pin, the commit the task branch was created from);
  operator guide section on moving verification assets under `.gnomish/`; glossary entries for round box,
  verification box, kept box, superseded box (a kept box whose changes the salvage could not join
  with the branch), salvage helper, probe, box stamp (its decision fields and the
  descriptive served value), run ownership and the tenure book (the instance's live tenures,
  the owner's lease of every object stamped with their epochs); the "Instance id" wording says
  one per process

## 7. Protected paths and diff-scope

- [ ] 7.1 Loader: `protected:` globs (lexical validation, law-tree glob rejected),
  `allows-protected` (error without `protected:`), `severity` enum with round-trip spec (FR2,
  FR6)
- [ ] 7.2 `ProtectedPathMatcher` in `domain/verification` producing `ProtectedChanges` from a
  path list with change kinds; data-driven glob specs (D8)
- [ ] 7.3 `diff-scope` built-in over `gitobjects`: attempt vs base diff, matcher, deletion rule,
  size cap, SARIF findings "protected path changed: <path> (by <glob>)"; registered in
  `ExecutorRegistry` and dispatched box-less like `github-actions` (no environment opened, no
  describe field); specs on a real bare origin for each scenario (FR3, NFR-R2, UX1, M1, D2)
- [ ] 7.4 Attach `ProtectedChanges` to every `verdict` request as the optional role input
  `roleInputs.protectedChanges`: `RoleInputs`, `executor-request.schema.json`, the reference
  executor and the conformance kit's wire check accept it (absent reads as empty); the judge
  prompt renders it inside the data delimiters; `ProtectedChangesIdentitySpec`: the judge's list
  equals `diff-scope`'s (FR4, D3, D8)

## 8. Repo-local policy isolation

- [ ] 8.1 Runner: per-round factory-owned config directory, set the describe-declared variable,
  append the declared flags; loader refuses an agent executor with neither unless
  `allow-repo-policy: <reason>` (blank reason is an error); specs with the fake agent recording
  argv and `CLAUDE_CONFIG_DIR`: attempt 2 after a widening `.claude/settings.json` has the same
  effective policy, each flag appears once on the argv; the directory starts each round with
  factory-written content only and dies with the round; credentials reach the round only through
  the describe-declared variables, never a login under the operator's home; operator guide names
  the credential variables a host operator sets (FR5, NFR-S2, M2, D4)
- [ ] 8.2 The Claude describe stops declaring `--strict-mcp-config` (the policy compilation keeps
  rendering it; `ClaudeEnvironment.POLICY_DISABLING_FLAGS` and `ClaudeDialectDescribeSpec`
  updated) — the describe's `CLAUDE_CONFIG_DIR` and `--setting-sources=user` already landed in
  `extract-agent-round-runner`; grep gate `--strict-mcp-config` in `adapters/agent/src/main` →
  `ClaudePolicyCompiler.java` only; paid-smoke recorder scenario asserting the effect on the real
  CLI (recorded fixture) (FR5, D4, D8)

## 9. Advisory severity

- [ ] 9.1 `VerifyOrchestrator`: record advisory results with severity, treat as passed for
  control flow — an advisory non-pass never stops the chain, a blocking one still does — infrastructure failure of an advisory check logged as
  unavailable; tracker publication and ledger tag `advisory`; data-driven control-flow spec
  (FR6, UX2, D5)

## 10. Threat registry and docs

- [ ] 10.1 Reword #22, add two rows under the next free numbers (51 and 52 today): verification
  assets in gnome-writable space, and repo-local agent policy widening, with closing mechanisms, note the host-mode limitation on #6; verify
  numbering is unique and sections are topical (FR7, M3); rows 5 and 39 lose
  the remainder "carries into later rounds of the same box" and name FR8 as the closure; row 39
  keeps the code a check executes in its own box (NG7) (FR7, D6)
- [ ] 10.2 Operator guide (`operator-guide-sandbox.md`, `operator-guide-serve.md`): one box per
  attempt and the verification box, the removed keys with the load error, kept boxes and
  retention, the stamp labels, the runtime-disk condition and its settings; the sections on
  `verify-in: fresh-box` and the round-boundary remainders are rewritten; reference pipelines and
  `docs/reference-pipelines.md` drop the two keys; `docs/adr/0021-one-box-per-attempt.md` is
  linked from the guide and the glossary (FR16)

## 11. Integration

- [ ] 11.1 End-to-end in container mode on a real daemon: a stage whose first attempt leaves a
  background process and a file under the task user's home fails its check, retries in a new box
  that holds neither, and passes; the task then parks at a manual checkpoint and its last round
  box is kept stopped; a sweep pass during every step touches none of the task's objects; the
  report gives the measured box overhead of one attempt — two creations and their disposal,
  dependency install excluded — against the 30 seconds of NFR-P1 (G5, G6, M4, M5, NFR-P1)
- [ ] 11.2 End-to-end in container mode: law with `protected: [gradlew, src/test/**]`, a `shell`
  check from `GNOMISH_LAW_DIR`, an attempt that edits `gradlew` to `exit 0` fails `diff-scope`
  before the shell check runs; an advisory check reports without burning an attempt (M1, G4)
- [ ] 11.3 The modules holding platform specs through `scripts/linux-specs.sh` first, then the
  root `./gradlew check` once; sweep report for the rows of D8 and D18; recommend a commit message
