# Tasks: harden-verification-integrity

Order matters: groups 2–5 change what a box is and run before the law tree is wired into the
round and check sources (group 6). The states and transitions every task below refers to are in
`docs/adr/0021-one-box-per-attempt.md`. Per-task verification follows
`.claude/rules/verification-scope.md`; a spec that needs a real daemon runs by name through
`scripts/linux-specs.sh` too.

## 1. Sealed law tree in the environment

- [ ] 1.1 Add `TaskExecutionEnvironment.sealTree` (write a whole tree under a factory-owned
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

- [ ] 2.1 `BoxName` (task key, role, a suffix minted once per creation) replaces the bare key in
  the four name functions of `FactoryDockerLabels` (`containerName`, `volumeName`, `networkName`,
  `guardName`); route the nine callers — `ContainerTaskExecutionEnvironment`,
  `ContainerMaterializer`, `DockerCommands`, `DockerSeedCloneCommand`, `GuardCommands`,
  `EgressGuard`, `SelfCheckedEnvironment`, `ContainerEnvironmentKeeper`,
  `ContainerEnvironmentDisposal`; spec: two boxes for one task, role and commit share no object
  name (FR9, D12, D18)
- [ ] 2.2 `BoxStamp` (role, instance, claim epoch, served round token or attempt commit) on every
  creation command — container, volume, network, guard, seed helper — through
  `FactoryDockerLabels.ownershipLabelArgs`, which takes the stamp; a `manual` object carries role
  and instance only; `ObjectRoleClassifier` reads the role label and stops parsing names;
  `LabelStampIdentitySpec` on a real daemon: the labels of all four objects equal the stamp the
  owner holds, and hold no path, host name or credential (FR11, D14, D18)
- [ ] 2.3 `materialize` only creates: delete the inspect-then-reattach branch of
  `ContainerTaskExecutionEnvironment.materialize`, `ContainerMaterializer.reattach` and the seed
  script's "clone unless `.git` exists" branch; introduce `KeptBox` (found by stamp; harvest for
  salvage, guard denials, stop, dispose; no `exec`) and route every reach of an existing box
  through it — `ContainerEnvironments.stopKeeping()` and `disposeExisting()` with
  `ContainerRunTermination`, the container resume path (`ContainerResumePreparation`,
  `ContainerResumeMechanics`), `GuardDenialReads`, `SelfCheckedEnvironment`'s keep of a rejected
  box. Old-way sweep: `grep -rn "stopKeeping(\|disposeExisting(\|\.materialize(\|reattach("
  --include='*.java'` over `application`, `bootstrap`, `adapters`, `sandbox` — each hit routed
  through creation or `KeptBox`, or listed in the report with its reason. Architecture spec
  `BoxReentryBoundarySpec` in `:bootstrap` (no `reattach(`, no inspect by a computed name before a
  create, `KeptBox` constructors allowlisted, scan asserted to reach `sandbox/docker/src/main`)
  (FR9, NFR-R4, M6, D12, D18)

## 3. Ownership verdict

- [ ] 3.1 `LiveBoxes`, the daemon's live set: `LiveBox` reserves a `BoxName` before it creates and
  releases it after the box is disposed or kept; no lock spans a Docker call; `LiveBoxOrderSpec`
  on real threads: a pass that lists between reserve and create never judges the object (NFR-R3,
  D10, D15)
- [ ] 3.2 `BoxOwnership` replaces `LivenessOracle`: per pass, after the object listing — live set,
  then stamp, then one `listOpen` made by the pass and only for a foreign stamp; the verdict
  table of ADR 0021 as a data-driven spec (own, own leftover, foreign with a claim of the stamped
  epoch however old, foreign with no claim or another epoch, task awaiting a human, task in a
  reaper-owned shape, listing failed, unstamped). Consumers: `SandboxLifecycleTick`,
  `TakeCommand`'s start-up pass, the `run` start-up pass. Delete `CachedOpenTaskListing`,
  `OpenTaskListingSink`, the reaper's `listingSink` parameter, `StalenessMemory.staleRefs()` and
  `LivenessOracle`; grep gate `staleRefs(` → no hit; `SweepOwnershipBoundarySpec`;
  `SweepOwnershipRaceSpec` on virtual time: a task claimed at every offset between two passes of
  both loops keeps its box (FR12, NFR-C2, G6, M5, D15, D18)
- [ ] 3.3 Sweep matrix over the new verdict: an unowned running round box is stopped, a stopped
  one kept, guard, judge, verification and seed helper disposed at once; a round box its owner
  holds stopped while the attempt is verified is untouched; a kept box of a task awaiting a human
  is not aged; an unstamped object is left to the retention age (FR12, NFR-R5, D13, D15)
- [ ] 3.4 The sweep's verdict line carries the stamp (role, instance, epoch) in the log and in
  the ledger: both ends of the declared pair `LedgerJsonMapper` ↔ `LedgerAggregator` +
  `SweepActionAggregator` change together, the round-trip spec covers the new fields. The registry
  row in `.claude/rules/manual-sync-pairs.md` is NOT edited on this branch — the implement stage
  may not touch `.claude/`; the task's report states the sentence the operator adds to that row
  after the merge (UX4, D7)
- [ ] 3.5 `ClaimLossFlag` keyed by task and `ClaimEpoch`: `claimLost`, `isLost`, `reason` take the
  epoch from the run's tenure book; route `ClaimLostSink`, `TakeHeartbeat`, `ClaimBoundaryCheck`,
  `RevocationCheckingAttemptPersistence`, `ServeShutdown`, `TakeBatch`, `TakeEngineExecution`,
  `TakeContainerEngineExecution`; spec: lost, re-claimed by the same instance, the first round
  boundary passes; a loss of the present tenure still stops the run (FR13, D16, D18)

## 4. One box per attempt

- [ ] 4.1 The round box is keyed by the round: `SandboxRoundEnvironmentSource` opens each round on
  a box created for it, `LiveBox` keyed by `RoundToken`; a resumed round gets a new box from the
  tip its recorded token names; delete `EnvironmentLease` and `SegmentPlanner`; specs: a retry
  starts in a new box, a process left by a round is absent from the next attempt's box (real
  daemon), the six moved live-box scenarios keep their markers (FR8, D11)
- [ ] 4.2 `SandboxCheckEnvironmentSource` hands `shell` and `command` checks one verification box
  per attempt commit, in declaration order; `judge` and `program` requests keep a box per
  request; spec on a real daemon: a process left by the round that rewrites result files cannot
  change the check's result; a second check sees what the first installed (FR8, G5, M4, D11)
- [ ] 4.3 Round box states (ADR 0021): stopped by its owner after the harvest, disposed when the
  verdict lets the task continue, kept when it parks; never started again; `--discard-work`
  disposes without a salvage. `BoxLifecycleKillPointSpec`: kill after each step of the four
  sequences of design D9, run the pickup, assert the state, the convergence and a no-op second
  pass (FR16, NFR-R5, D9, D13)
- [ ] 4.4 Remove the keys: delete `Sandbox.requiresFresh` and `VerifyCheck.VerifyIn` with their
  readers (`StageDefinitionMapper`, `VerifyCheckKnobs`, `VerifyCheckMapper`, `VerdictCheckRule`,
  `ProgramCheckPlacement`, `ContainerRunSupport`); the loader reports `requires-fresh` and
  `verify-in` as located errors naming the key and its removal; delete the test markers of the
  retired scenarios ("Segment switch reuses resume mechanics", "Reuse within a segment avoids
  repeated clones", "Same-box with a secret is refused", "Stale claim means dead owner") and any
  exemption line naming them (FR10, D11)
- [ ] 4.5 Old-way sweep for the group: `grep -rn "requiresFresh\|VerifyIn\|SAME_BOX\|FRESH_BOX\|
  verify-in\|requires-fresh\|Segment" --include='*.java' --include='*.groovy' --include='*.yaml'
  --include='*.md'` over the modules, `docs/` and `.gnomish/` — every hit removed or listed with
  its reason; the sweep result goes into the report (FR10, D18)

## 5. Free-space condition

- [ ] 5.1 `RuntimeDiskProbe` (role interface in `:application`; the adapter runs a one-shot
  container of the sandbox image reporting free bytes and inodes of a volume mount) and
  `DaemonConditionKind.RUNTIME_DISK` with its token in `ConditionTokens`: asked before a box is
  created; under the thresholds the daemon first disposes its own unowned leftovers and reads
  again, then raises the condition — the feed holds, the slot's task is returned with no attempt
  burned; thresholds in the host file (defaults 10 % bytes, 5 % inodes); operator line with the
  free and required space and the command to run; `DaemonComponent`, the catalog code and the
  operator guide follow the existing conditions (FR14, UX3, D17)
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
  verification box, kept box, box stamp and live set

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
  box is kept stopped; a sweep pass during every step touches none of the task's objects (G5, G6,
  M4, M5)
- [ ] 11.2 End-to-end in container mode: law with `protected: [gradlew, src/test/**]`, a `shell`
  check from `GNOMISH_LAW_DIR`, an attempt that edits `gradlew` to `exit 0` fails `diff-scope`
  before the shell check runs; an advisory check reports without burning an attempt (M1, G4)
- [ ] 11.3 The modules holding platform specs through `scripts/linux-specs.sh` first, then the
  root `./gradlew check` once; sweep report for the rows of D8 and D18; recommend a commit message
