# Design: harden-verification-integrity

## Context

See proposal.md — Why. Constraints:

- The law is read from bare objects at the peeled base-ref commit (`GitObjectsLawSource`,
  `LawSource.list(ref)`, `PipelineLawReader`); the working copy plays no part for take/serve.
  Criteria files already come from it; scripts a `shell` check runs do not.
- `TaskExecutionEnvironment.putFile(String path, byte[] content)`
  (`sandbox/core/.../TaskExecutionEnvironment.java:74`) and `readFile` are the file channel
  into and out of a box, valid for the working copy and the per-environment scratch area; the
  scratch area dies with the environment and is by contract "a factory-writable location"
  (`:99-108`). `putFile` takes no mode and no owner: the host adapter is a plain `Files.write`
  (`HostChannelFiles.java:28-39`, which resolves symlinks and refuses escapes), the container
  adapter a `mkdir -p … && cat > "$1"` in-box exec (`ContainerFileChannel.java:78,94`), so it
  cannot produce a sealed tree.
- `FactoryOwnedPaths` (adapters/git) and `EnvelopePaths` (domain) own the `.gnomish-task/`
  paths; salvage restores factory-owned paths after a round.
- The attempt commit and the task base are both reachable from the factory clone through
  `gitobjects`; a diff needs no box.
- After `extract-agent-round-runner` (landed): the Claude dialect's describe already declares
  `CLAUDE_CONFIG_DIR` and the flags `--setting-sources=user`, `--strict-mcp-config`
  (`ClaudeEnvironment.java:50,58`, `ClaudeDialect.java:120-121`); `--strict-mcp-config` is
  also rendered on every round by the dialect's policy compilation (`ClaudePolicyCompiler.java:57`,
  the `executor/claude-dialect` requirement "Policy compilation"); nothing enforces the declared
  isolation yet (its NG4). A round's environment is opened by the round sources
  (`HostRoundEnvironmentSource`, `SandboxRoundEnvironmentSource`, D14 of that change), not by
  the runner. After `migrate-verify-to-executor-contract`: checks are verdict executors with a
  threshold; a `verdict` request carries `RoleInputs` with four fixed fields
  (`RoleInputs.java:18-24`), part of the versioned wire contract (ADR 0016).
- The Claude CLI writes its own state into its config directory on every start, and with
  `CLAUDE_CONFIG_DIR` set writes there (`add-sandbox-base-image`, task 4.5, its design D14;
  its NG7 hands the content of `~/.claude` to D4 below).
- A factory child's environment is the factory-set `ExecCommand.env` fragment composed through
  `ChildEnvAllowlist` (`ExecCommand.java:15-25`); a box exec passes it by name
  (`fix-docker-exec-env-argv`).
- The law source caps each file at `GitObjectsLawSource.DEFAULT_READ_CAP_BYTES` (1 MiB,
  `GitObjectsLawSource.java:37-38`); nothing caps the tree's entry count or total size.
- A container box lives for a segment of equally bound stages and is found again by name:
  `EnvironmentLease(Supplier<? extends TaskExecutionEnvironment> factory, String branch,
  List<Segment> segments)` keys one `LiveBox<Segment>`, and
  `ContainerTaskExecutionEnvironment.materialize(String branch, @Nullable String commitPin)`
  inspects `FactoryDockerLabels.containerName(key)` and calls `ContainerMaterializer.reattach`
  when the name exists, `create` otherwise. Keys are the sanitized task id, `<key>-j` and
  `<key>-v` (`ContainerEnvironments.java:123-135`). The seed script clones only into a volume
  with no `.git`, so a surviving volume never receives later commits.
- `shell` and `command` checks run in the round box by default (`VerifyCheck.VerifyIn.SAME_BOX`,
  `SandboxCheckEnvironmentSource`); a stage may declare `Sandbox(List<String> needs, boolean
  requiresFresh)`.
- In the box `/gnomish` and everything under it belong to the task user
  (`sandbox-image/Dockerfile`, `chown -R gnome:gnome /gnomish`); a process orphaned by an exec is
  reparented to the box's init and keeps running. No step ends the task user's processes.
- The sweep's verdict is `LivenessOracle(CachedOpenTaskListing listing, StalenessMemory memory)`:
  the listing the reaper published on its last tick (`Reaper.java:133`) minus
  `StalenessMemory.staleRefs()`. It never reads the daemon's held claims; the reaper does
  (`Reaper.java:144`). Objects carry four labels — factory, task, mode, project
  (`FactoryDockerLabels.ownershipLabelArgs(String environmentKey, ObjectOwnership ownership)`).
- A claim's epoch is minted per claim by the tracker (`GithubClaimLease.java:128`, the id of the
  claim comment) and reaches a listing through `ClaimVersion(String markerId, Instant updatedAt,
  ClaimEpoch epoch)`. An `AwaitingHuman` task lists with no claim version.
- `ClaimLossFlag` keys its record by `TaskRef` alone (`claimLost(TaskRef ref, String reason)`,
  `isLost(TaskRef ref)`) and never removes an entry.
- Nothing in the factory reads free space; a check that fails on a full disk is a quality failure.
- Threat registry: #22 claims the law closes "weakens criteria, tests, limits"; only criteria
  are closed. Rows 49 (forging the factory's record) and 50 (program execution through the
  operator clone's local configuration) exist.

## Goals / Non-Goals

**Goals:** assets from the law commit only (FR1); protected paths enforced deterministically
(FR2–FR4); repo-local policy inert (FR5); advisory severity (FR6); registry truthful (FR7); one
box per attempt and none re-entered (FR8–FR10); ownership stamped and derived (FR11–FR13); a full
disk stops work instead of failing it (FR14, FR15).

**Non-Goals:** sealing the build tool binary (NG1), hidden-test runners (NG2), host-mode ref
isolation (NG3), baselines (NG4), judge reducers (NG5), dependency caches (NG6), a checker user
(NG7), per-box disk quota (NG8), a sweep brake (NG9), host mode (NG10).

## Decisions

**D1 — Materialize the whole law tree, read-only, per environment.** (FR1, NFR-S1, NFR-C1.)
One `LawMaterializer` reads every law entry through the law source and hands the whole tree to
a new environment operation, `TaskExecutionEnvironment.sealTree`, which writes it under a
factory-owned directory and seals it before returning the typed `LawDir`. In a box the
directory is `/gnomish-law`: outside `/gnomish`, its parent `/` owned by root, so no directory on
its path is writable by the task user (the secure-directory rule, CERT FIO15-C); it is owned by
root at mode 0555, written by the one exec that runs as root, which writes nowhere else (NFR-S3),
while every round, read and write runs as the task user. On the host it is a directory outside
the worktree at mode 0555. `putFile` is unchanged. The materializer exposes the directory as
`GNOMISH_LAW_DIR` and does so once per environment — that is, once per box (D11); a re-run is
idempotent.
*Amended 2026-11-29 (task 1.1):* the first wording placed the directory under the scratch root,
which the task user owns in a box; the owner of a directory renames any entry of it, so the task
user moved the sealed tree aside and planted its own (measured in the base image; the rename
fails under `/`). The contract spec's feature "the task user cannot replace the sealed
directory" pins it. It copies only
the law tree's entries, each under the law source's per-file read cap; no tree-wide cap is added.
*Rationale:* one rule, no per-check asset list to keep in sync with the law; a sealed tree is an
operation of its own because the existing channel can produce neither an owner nor a mode, and
adding them to `putFile` would change a channel three other writers use.
*Alternative rejected:* per-check `assets:` lists — a second declaration of what the law already
contains, and the first forgotten asset is the hole. *Alternative rejected:* a `chmod` inside each
adapter's `putFile` — changes the semantics of every other writer's channel and leaves the
sealing rule in two undeclared places. *Alternative rejected:* the root exec takes over the
scratch root at mode 1777 — root then writes in a directory other writers use, and every other
scratch writer changes owner. *Alternative rejected:* re-seal before every check — narrows the
window and leaves the race with a process the round left running. *Alternative rejected:* a
read-only volume mounted at box creation — the kernel then refuses even root, but each box gains
a fifth object with its own disposal, to defend against root in the box, which the threat model
does not hold.

**D2 — `diff-scope` is a factory-side built-in over `gitobjects`.** (FR3, NFR-R2.) It reads
`taskBase..attemptCommit` from the factory clone — the task base is the SHA of the task's base
pin (the commit the task branch was created from), so the diff covers the task's whole work, not
one round's range — matches against `protected:` globs, applies the deletion rule and the size
cap, and emits SARIF. It is registered in `ExecutorRegistry` like other built-ins and is
dispatched like the box-less built-ins `github-actions` and `scm-status`, whose `Executor.start`
takes the request only and opens no environment (`GithubActionsExecutor.java:114`); no describe
field is added for it.
*Rationale:* deterministic, cheap, runs first in the chain by the fail-fast rule. *Alternative
rejected:* a `shell` check running `git diff` in the box — reads the gnome's git, not the
factory's objects.

**D3 — Protected-change list is a role input of every `verdict` request.** (FR4.)
`ProtectedChanges` is computed once per attempt by the same matcher `diff-scope` uses and
attached to every `verdict` request as an optional role input, `roleInputs.protectedChanges`
(path, glob, change kind per entry), added to `RoleInputs` and `executor-request.schema.json`
under the wire contract's additive-evolution rule: absent reads as empty, so an executor built
before it reads the request unchanged; a judge prompt renders it inside the data delimiters.
*Alternative rejected:* leaving it to the judge's own diffing — grading the gnome's narrative is
the anti-pattern the research named. *Alternative rejected:* appending it to the free-text
`criteria` — a judge cannot tell it from the criteria, and no typed value exists to assert the
identity of D8 row 2 on.

**D4 — Repo-local policy isolation lives in the runner, from describe.** (FR5, NFR-S2.) The
agent round runner creates a factory-owned config directory per round, sets the declared
variable, appends the declared flags; the loader refuses an agent executor declaring neither
unless `allow-repo-policy: <reason>` names it. The directory starts each round holding only
factory-written settings; it is writable by the CLI, which writes its own state files there on
every start (the measured fact above), and it is discarded with the round, so nothing a round
writes there reaches the next one. In a box that holds because the box itself is new for the
attempt (D11): no process of an earlier attempt exists to write the directory before the CLI
starts. Login state: a round's credentials reach the CLI only through
the describe-declared credential variables, resolved through the child-environment allowlist
from the secrets port as today; no credential file is copied from the operator's home into the
directory. In host mode this is an operator-visible change — a CLI logged in only through
`HOME` loses that login once the variable points elsewhere — so the operator guide names the
variables to set (task 8.1). The runner is the one place a describe-declared flag is appended;
a flag the dialect's policy compilation already renders on every round
(`--strict-mcp-config`, owned by the `executor/claude-dialect` requirement "Policy compilation")
is not also declared in the describe, so the Claude describe declares `--setting-sources=user`
only. *Rationale:* the describe fields exist precisely for this; refusing by default makes a new
dialect declare its isolation story. *Alternative rejected:* a Claude-only fix — Cursor,
OpenCode, Amp, Gemini and Codex have the same class of file. *Alternative rejected:* a read-only
directory with only factory content — the CLI then fails its state write on every round
("continuing without persisting", measured). *Alternative rejected:* copying the operator's
credential file into the directory — a new plain-file secret channel to a child, outside the
secret channels of ADR 0017. *Alternative rejected:* the policy compiler stops rendering
`--strict-mcp-config` and the runner renders it — reopens a landed stable requirement for no
behavior gained.

**D5 — `severity` is a check attribute read by the engine, not by executors.** (FR6.) The verify
orchestrator records an advisory check's result with its severity and treats it as passed for
control flow; the tracker publication tags it. *Alternative rejected:* an advisory threshold
(`note`) — conflates "what fails" with "whether failing matters".

**D6 — Threat registry edits.** (FR7.) #22: "closed by the law commit for criteria and
manifests; for scripts, tests and limits by `GNOMISH_LAW_DIR` materialization, `protected:` +
`diff-scope`". Two new rows, numbered with the next free numbers at the time of the edit (51 and
52 today; rows are named here by topic, not by number): verification assets in gnome-writable
space; repo-local agent policy widens the gnome's permissions. #6: host mode notes the shared
`.git` as an accepted limitation of that mode. Rows 5 and 39 lose their remainders "carries into
later rounds of the same box" — closed by D11, with their pickups (NG7, NG8 of
`add-sandbox-base-image`) named as taken up. Row 39 keeps one sentence: a check executes
repository code in its own box (NG7 of this change). The verification-assets row names both
closures: the path rule of D1 and the separate verification box.

**D7 — Sync surfaces.** Scout: registry and `Kept in sync with` markers; domain terms
"protected", "factory-owned", "law".
- `FactoryOwnedPaths` ↔ `EnvelopePaths`: not a pair (one owner, gate); `GNOMISH_LAW_DIR` is
  outside the working copy and not an envelope path, so neither changes.
- `HostRoundEnvironmentSource` ↔ `SandboxRoundEnvironmentSource` (declared pair, the round
  environment contract per mode): the container end changes — it opens each round on a box
  created for it (D11). The host end needs no mirror: the pair's invariant is the round contract
  (decision-file handle, listener, close semantics, round token, scratch area), and how long the
  medium under a round lives is not part of it; host mode has no box (NG10).
- `LedgerJsonMapper` ↔ `LedgerAggregator` + `SweepActionAggregator` (ledger wire tokens): the
  sweep's verdict line gains the stamp fields (D14); both ends change in task 3.4, and the
  aggregators' round-trip spec covers the new fields.
- `DaemonConditionKind` gains a constant (D17); its tokens are single-owned by `ConditionTokens`,
  which both the ledger and the snapshot ends call, so no pair is touched.
- Host vs container materialization: shared abstraction (preference 1) — one `LawMaterializer`
  over the new port operation `sealTree`; the two adapters' implementations (host, container)
  are two strategies of one port, held to one port contract spec, `SealedTreeContractSpec`, run
  over identical trees against both adapters (the precedent is the shared contract of
  `LawSource`, `LawSource.java:18`): same entries and bytes, every write by the task user fails,
  re-run idempotent. No `Kept in sync with` pair is declared, since the contract spec is what
  holds the two to one rule. `putFile` is untouched.
- `GitAttemptPersistence` ↔ `EnvironmentAttemptPersistence`: untouched; the law directory is
  outside the working copy and never committed or salvaged.
- Glob matching: `diff-scope` and `ProtectedChanges` share one `ProtectedPathMatcher`; a second
  matcher is forbidden by the table below.
- *No new pair created.*

**D8 — Single-owner mechanisms.**

| Owner | Value (type) | Consumers | Old way removed | Enforced by |
|---|---|---|---|---|
| `LawMaterializer` (adapters/law, over the environment port's `sealTree`) | `LawDir` (path inside the environment) | the two round environment sources, `HostRoundEnvironmentSource` (adapters/agent) and `SandboxRoundEnvironmentSource` (adapters/git), materializing at the open, once per environment, for every registry entry (agent, `command`, `program`); the two check environment sources, `HostCheckEnvironmentSource` and `SandboxCheckEnvironmentSource` (every check environment); the child-environment composition (`ExecCommand.env` composed through `ChildEnvAllowlist`), the one place `GNOMISH_LAW_DIR` is set for every child — agent, `shell`, `command`, `program` | criteria read for the judge keeps going through the law source (text, not files) — exempt, named; no other law-content path into the box exists today | `LawDir` type on the environment the round and check sources hand out; architecture spec in `:bootstrap` (`LawContentBoundarySpec`): law content (`LawSource.list`/`read` results) enters an environment only through `LawMaterializer` — an allowlist of the files reading `LawSource` with the reason of each, a ban on `sealTree(` outside the materializer and the port's implementations, asserted to reach every allowlisted file |
| `ProtectedPathMatcher` (domain) | `ProtectedChanges` (paths with matching glob and change kind), carried to an executor as `roleInputs.protectedChanges` | `diff-scope` built-in, `verdict` request assembly (`VerifyOrchestrator`) | none (new); identity: the `roleInputs.protectedChanges` the judge receives equals the list `diff-scope` fails on, `ProtectedChangesIdentitySpec` on a real bare origin | parameter type; grep gate: `PathMatcher.*glob` in `domain/verification` → one file |
| Repo-policy isolation (`AgentRoundRunner`) | `IsolationArgv` from `Describe` | every agent dialect through the runner | none today (the gap): the config directory and `--setting-sources=user` are declared but never passed; `--strict-mcp-config` stays the policy compilation's (`ClaudePolicyCompiler`) and leaves the describe, so no flag has two owners | load-time refusal without declaration or exemption; spec with the fake agent recording argv and `CLAUDE_CONFIG_DIR` (M2), asserting each flag appears once; grep gate: `--strict-mcp-config` in `adapters/agent/src/main` → one file (`ClaudePolicyCompiler.java`) |
| Severity handling (`VerifyOrchestrator`) | `Severity` enum on the check | attempt record, tracker publication, ledger | none (new) | round-trip spec; data-driven control-flow spec |

**D9 — Crash consistency.** The branch and the tracker gain no durable step: the law directory
is rebuilt with each box; advisory results ride the existing attempt commit; `diff-scope` is pure
read. The container runtime is the medium that gains transitions, and its shapes are the box
states of ADR 0021, each with one recovery owner:

| Sequence | Kill window | Frozen state | Recovery owner |
|---|---|---|---|
| reserve name → create volume, network, guard, container (each stamped) | inside creation | Remnant, or Running in no live set | the sweep: unowned by stamp, matrix by role |
| round ends → attempt commit harvested into the factory clone → box stopped | after the harvest, before the stop | Running, work already on the branch | the sweep stops it; resume salvages nothing new and disposes |
| verdict read → dispose (continue) or keep (park) | before the dispose | AwaitingVerdict in no live set | the sweep: a stopped round box is Kept and ages out |
| resume: salvage kept box → dispose it → create the attempt's box | between any two | Kept, or nothing | the next resume repeats the sequence; each step is idempotent |

Constructive before destructive holds in each: the harvest precedes the stop, the salvage
precedes the dispose. No state authorises anything: a box is evidence and a workspace, never a
record, and the position and the verdict stay on the branch.

**D10 — Lock scope.** Two state-guarding locks, no I/O under either. `LiveBox` keeps its
three-phase shape (decide and claim under the lock, create and dispose with nothing held). The
daemon's live set is a concurrent set written by the slot threads and read by the sweep thread;
reserving a name and reading the set take no lock that spans a Docker or a tracker call. The
free-space probe runs on the loop that asks it, outside any lock.

**D11 — A box serves one attempt; the checks get a box of their own.** (FR8, FR10, G5; ADR 0021.)
The round box is keyed by the round it serves instead of by the stage segment: `LiveBox<K>`
stays the one live-box mechanism ("one box per role while its key is unchanged, rebuilt when the
key changes"), its key for the round role becomes the round's `RoundToken`, and for the
verification role the attempt commit, as the judge role's already is. `EnvironmentLease` and
`SegmentPlanner` are deleted with the segment. `SandboxCheckEnvironmentSource` hands `shell` and
`command` checks one verification box per attempt commit, in declaration order, so a later check
sees what an earlier one installed; a `judge` or `program` request keeps the box per request it
has today. `Sandbox.requiresFresh` and `VerifyCheck.VerifyIn` are deleted; the loader refuses the
two manifest keys by name, so a stale manifest fails at load instead of silently losing a
property. A resumed round (a pending poll, an interrupted verification) restores its token from
the record and gets a new box created from the tip that token names.
*Rationale:* the feedback between attempts is the commit and the findings; every other channel is
one nobody reviews. The resume path — a new box from the branch — had to work already; making it
the only path deletes the second one. *Alternative zero:* delete verification in a box at all —
what is left is the gnome's own claim, the hole #22 names. *Alternatives rejected:* ADR 0021
(reset at the round boundary; a box per stage).

**D12 — A box is never entered again; a name is minted at creation.** (FR9, M6; ADR 0021.)
`materialize` only creates: the inspect-then-reattach branch and
`ContainerMaterializer.reattach(String name, DockerResult inspect, String branch, @Nullable
String commitPin)` are deleted, and so is the seed script's "clone unless `.git` exists" branch.
The four name functions of `FactoryDockerLabels` (`containerName`, `volumeName`, `networkName`,
`guardName`, each over `String environmentKey`) take a `BoxName` minted once per creation — the
task key, the role and a random suffix — so no caller can compute the name of a box that exists.
An existing box is reached only through its stamp (D14) and only as a `KeptBox`, a type with the
read operations (harvest for salvage, guard denials, dispose) and no `exec`.
*Rationale:* reuse becomes unconstructible instead of forbidden. *Alternative rejected:* a name
from the round token — repeats when one commit needs a box twice (ADR 0021).

**D13 — The round box waits for the verdict stopped, and is kept on a park.** (FR8, NFR-R5.) After
the harvest the owner stops the round box; when the verdict is read it disposes the box (pass, or
a further attempt) or keeps it (escalation, pause, abort). Retention is the existing
`factory.sandbox.kept-reap-age`, measured from the stop; a box whose task awaits a human is not
judged at all (D15), which is what the code does today and the spec did not say.
*Rationale:* the agent's transcript and tool output live only in the box, and an escalation after
a failed check is when an operator wants them. *Alternative rejected:* dispose at the harvest —
nothing left to inspect; the cost avoided is one volume held for the length of the checks.

**D14 — Every object carries a stamp.** (FR11.) Beside factory, task, mode and project, each
object gets four labels fixed at creation: role, instance, claim epoch, and the round token or
attempt commit it serves. A `manual` object carries role and instance and no epoch. The role is
read from the label; `ObjectRoleClassifier.classify(ObjectKind kind, String name, String
environmentKey)` stops deriving it from the name. The labels hold identifiers only, never a path,
a host name or a credential. *Rationale:* an owner compared by an immutable unique value is the
garbage-collection rule this was missing; it became possible when D12 removed the reattach that
would have needed a label to change. *Alternative rejected:* the stamp on the container only — a
disposal that fails midway leaves a volume and a network no later pass could judge.

**D15 — Ownership is derived on every pass.** (FR12, NFR-R3, NFR-C2, G6.) `LivenessOracle` is
replaced by an ownership verdict computed per pass from three sources, read in this order after
the object listing: the daemon's live set; the object's stamp; one `listOpen` made by the pass
itself, and only when a listed object is stamped by another instance. The table is ADR 0021's
("What the sweep may judge"). `CachedOpenTaskListing`, `OpenTaskListingSink`, the reaper's
`listingSink` parameter and `StalenessMemory.staleRefs()` are deleted; the memory keeps one
reader and one writer, the reaper's thread. The start-up pass of `take` uses the same verdict.
*Decision review (the scenario "Stale claim means dead owner" narrows):* the requirement said a
claim past its TTL counts as dead for the sweep. A present claim of the stamped epoch now keeps
the object owned whatever its age, and staleness has one judge, the reaper. Premise verified: the
reaper sets the latch and removes the claim in one pass (`Reaper.java:147-150`), so the two
answers differ only when the removal did not go through — a `Mismatch` because the claim was
beaten or re-claimed (`Reaper.java:254`), where "dead" is wrong, or a tracker failure, where
`retryEmission` clears the latch and both answers agree. The promise removed is therefore empty
or false; a dead owner's box is stopped on the pass after the reaper's removal, as before.
*Alternative zero:* no sweep — every box of a dead instance runs until the operator finds it.
*Alternatives rejected:* ADR 0021 (a fresher remembered listing); the sweep compares the claim's
timestamp with the TTL itself — a second judge of staleness on another clock.

**D16 — The claim-loss record is keyed by tenure.** (FR13.) `ClaimLossFlag` keys by task and claim
epoch: `claimLost(TaskRef ref, String reason)`, `isLost(TaskRef ref)` and `reason(TaskRef ref)`
gain the `ClaimEpoch` of the tenure the caller holds, read from the run's tenure book
(`ClaimEpochBook`, the epoch's one owner — the `ClaimTenure` record keeps carrying no epoch), so
a later tenure of the same task reads nothing a former one wrote. *Rationale:* an observation is kept with the generation it was made for.
*Alternative rejected:* clear the flag when a claim is issued — a second writer, and the order of
the clear and a late beat's write decides the outcome.

**D17 — Too little free space is a daemon condition.** (FR14, FR15, G7; ADR 0019.) A new
`DaemonConditionKind.RUNTIME_DISK` joins `CONTAINER_RUNTIME` and `IMAGE_CONTRACT`: its truth
belongs to the host, so by the ADR's level rule it holds the feed and parks no task. The probe is
a one-shot container of the sandbox image reporting the free bytes and inodes of a volume mount
(`df` on the mount; 0.15 s measured), asked before a box is created and by the condition's own
recovery probe. Before raising the condition the daemon disposes its own unowned leftovers
through the sweep's matrix. Thresholds are host-level settings with defaults of 10 % of bytes and
5 % of inodes free. When a round or a check ends in a failure, the engine asks the probe once:
under the condition the result is an infrastructure failure ("cannot verify: runtime disk"), and
no attempt is burned. *Rationale:* the class is decided by the state of the medium, not by
reading the tool's output for `ENOSPC`. *Alternative zero:* no probe — a full disk reads as red
tests and escalates a correct task (the reference project, 2026-10-28). *Alternative rejected:*
parse the check's output — every tool words it differently, and the gnome writes that output.

**D18 — Single-owner mechanisms added by D11–D17.**

| Owner | Value (type) | Requires | Consumers | Old way removed | Enforced by |
|---|---|---|---|---|---|
| Box creation (`ContainerTaskExecutionEnvironment.materialize`) | `BoxName` (task key, role, suffix minted once) | the container runtime | the nine files calling the name functions today: `ContainerTaskExecutionEnvironment`, `ContainerMaterializer`, `DockerCommands`, `DockerSeedCloneCommand`, `GuardCommands`, `EgressGuard`, `SelfCheckedEnvironment`, `ContainerEnvironmentKeeper`, `ContainerEnvironmentDisposal` | `containerName(String)`, `volumeName(String)`, `networkName(String)`, `guardName(String)` over a bare key — signatures changed; `ContainerMaterializer.reattach` and the seed script's reuse branch deleted | the parameter type; architecture spec `BoxReentryBoundarySpec` in `:bootstrap`: no `inspect`-by-computed-name before a create, no `reattach(`, scan asserted to reach `sandbox/docker/src/main` |
| Old-box read (`KeptBox`) | `KeptBox` (found by stamp; harvest, guard denials, stop, dispose) | the container runtime | `ContainerEnvironments.stopKeeping()` and `disposeExisting()` with their caller `ContainerRunTermination`; the container resume path (`ContainerResumePreparation`, `ContainerResumeMechanics`), which today salvages through a reattached environment; `GuardDenialReads`; `SelfCheckedEnvironment`'s keep of a rejected box | every reach of a box by its computed key: `ContainerEnvironmentKeeper.stopKeeping(String environmentKey)`, `ContainerEnvironmentDisposal.dispose(String environmentKey)` keyed by task, and the resume's `materialize` of an existing name — the task's sweep is `grep -rn "stopKeeping(\|disposeExisting(\|\.materialize(" --include='*.java'` over `application`, `bootstrap`, `adapters`, `sandbox`, each hit routed or listed | the type has no `exec`; `BoxReentryBoundarySpec` allowlists its constructors |
| Ownership stamp (`FactoryDockerLabels`) | `BoxStamp` (role, instance, claim epoch, served round or commit) | none | every creation command (container, volume, network, guard, seed helper); the sweep's classification; the ledger's verdict line | role derived from the name in `ObjectRoleClassifier` | `ownershipLabelArgs` takes the stamp, so an object cannot be created without it; `LabelStampIdentitySpec` on a real daemon: the labels of all four objects equal the stamp the owner holds |
| Ownership verdict (`BoxOwnership`, replacing `LivenessOracle`) | `OwnershipVerdict` per listed object | the live set; a tracker listing only for a foreign stamp | `SandboxLifecycleTick`; `TakeCommand`'s start-up pass; the `run` start-up pass | `CachedOpenTaskListing`, `OpenTaskListingSink`, `StalenessMemory.staleRefs()`, `LivenessOracle` — deleted | `SweepOwnershipBoundarySpec`: no file outside the owner reads the live set and a listing for a sweep; grep gate: `staleRefs(` → no hit; race spec `SweepOwnershipRaceSpec` on virtual time: a task claimed at every offset between two passes keeps its box |
| Daemon live set (`LiveBoxes`) | the `BoxName`s this instance is using | none | `LiveBox` (reserve before create, release after dispose or keep); `BoxOwnership` | none (new) | `LiveBox` is the only writer; `LiveBoxOrderSpec` on real threads: a pass that lists between reserve and create never judges the object |
| Claim-loss record (`ClaimLossFlag`) | keyed by task and `ClaimEpoch` | the run's tenure book | `ClaimLostSink` (the beat's write), `TakeHeartbeat`, `ClaimBoundaryCheck`, `RevocationCheckingAttemptPersistence`, `ServeShutdown`, `TakeBatch`, `TakeEngineExecution`, `TakeContainerEngineExecution` | the `TaskRef`-keyed methods — signatures changed | the parameter type; spec: lost, re-claimed by the same instance, the first round boundary passes |
| Free-space probe (`RuntimeDiskProbe`) | `DiskHeadroom` (free bytes, free inodes, thresholds) | the container runtime | box creation; the daemon condition's recovery probe; the failure classification of the verify orchestrator and the round runner | none (new) | role interface in `:application`, faked in specs; grep gate: the `df` argv in one file |

Identity specs named above run on the real medium: `LabelStampIdentitySpec` (Docker), and the
kill-point features of `BoxLifecycleKillPointSpec`, which kill after each step of the four
sequences of D9, run the pickup, and assert the state, the convergence and a no-op second pass.

## Risks / Trade-offs

- [Pipelines call `./gradlew` from the repo and cannot move it] → protect `gradlew` and
  `gradle/**` so edits fail `diff-scope`; the law may ship its own wrapper (NG1).
- [Flags change across CLI versions] → the dialect owns them; the describe version pins the
  tested CLI range; the fake-agent spec asserts presence, the paid smoke asserts effect.
- [Protected globs too broad block legitimate work] → `allows-protected` per stage, deletions
  still refused, `note`-level findings keep the trail.
- [Materializing the law per environment costs time on large law trees] → done once per
  environment, not per check; each entry is under the law source's per-file read cap, and no
  tree-wide cap is added (NFR-C1) — a law tree's size is the pipeline author's to keep small.
- [A cold box per attempt: dependency install twice per attempt, no incremental build state] →
  measured at 4 s per box and 14 s per install on the reference project against rounds of 18–94
  minutes; a heavy build pays more until its dependencies are in the image (NG6). Not measured
  for a Gradle-class project.
- [More boxes are disposed, so a failed disposal is more frequent, and a kept box holds a volume]
  → a leftover is judged by its stamp and reclaimed before the disk condition is raised (D17);
  retention is unchanged at seven days.
- [A check still executes repository code as itself in its box] → `protected:` and `diff-scope`
  bound that code; a checker user is NG7.
- [A wrong ownership verdict stops live work] → the daemon's own boxes are never judged by a
  tracker read; `SweepOwnershipRaceSpec` covers every phase; a brake is NG9.
- [Manifests declaring `verify-in` or `requires-fresh` stop loading] → the load error names the
  key and its removal; the reference pipelines and the operator guide are updated in task 10.2.
- [Host operators logged in to the agent CLI only through `HOME` lose that login once the
  config-directory variable points at the factory's directory (D4)] → the operator guide names
  the credential variables to set; the isolation step of the migration plan announces it.

## Migration Plan

1. After `extract-agent-round-runner` and `migrate-verify-to-executor-contract`.
2. Box life cycle first (D11–D16): the stamp and names minted at creation, then the ownership
   verdict, then one box per attempt with the keys removed, then the free-space condition (D17).
   Objects created before the stamp carry none and are left to the retention age.
3. Ship materialization and `GNOMISH_LAW_DIR` (additive); then `protected:` + `diff-scope`
   (opt-in by declaration); then isolation (refuses undeclared executors — the Claude dialect
   already declares; host operators set the credential variables, D4); then severity.
4. Registry edits land with step 3. Rollback: the law, `protected:`, isolation and severity steps
   are additive or declaration-gated; the box life cycle is not — it removes two manifest keys
   and a reuse path, and is rolled back by reverting the release.

## Open Questions

- Default `protected:` set (proposal Q1) — none in this change; a reference pipeline may
  publish a recommended list.
