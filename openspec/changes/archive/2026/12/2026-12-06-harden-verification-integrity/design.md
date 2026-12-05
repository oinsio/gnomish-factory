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
- In container mode three writes go through the round box after the round's snapshot: the state
  commit (`EnvironmentAttemptPersistence.persist`: two `putFile`s, an in-box `git commit`, a
  harvest), every pending commit (`InBoxPendingCommit`, a private index in the box) and the salvage
  of an interrupted round (`EnvironmentSalvage`: an in-box commit, then a harvest). A harvest is a
  `git fetch` over `docker exec` into the running container (`ContainerHarvestFetch.url`). None of
  them works on a stopped container. The state commit is written after the checks
  (`RoundExecution`, `AttemptJournal`).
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
`taskBase..attemptCommit` from the factory clone — the task base is the task record's `baseCommit`,
the commit the task branch was created from (the base pin itself holds a ref, a kind and a rule
and no commit, `BasePin.java:8-11`), so the diff covers the task's whole work, not one round's
range — matches against `protected:` globs, applies the deletion rule and the size
cap, and emits SARIF. It is registered in `ExecutorRegistry` like other built-ins and is
dispatched like the box-less built-ins `github-actions` and `scm-status`, whose `Executor.start`
takes the request only and opens no environment (`GithubActionsExecutor.java:114`); no describe
field is added for it.
*Rationale:* deterministic, cheap, runs first in the chain by the fail-fast rule. *Alternative
rejected:* a `shell` check running `git diff` in the box — reads the gnome's git, not the
factory's objects.

*D2 and D3, amended 2026-12-04 (task 7.3 blocker): a check round's per-attempt facts have one
producer per run.* As first written D2 said what `diff-scope` compares and not how the range, the
stage or the cap reach a box-less built-in. The code shows they do not:

- A check's binding receives the check, its reference and the working copy
  (`CheckBinding.java:29`); its one caller drops the request's stage and context
  (`CheckRoundRoute.java:55`), and `allows-protected` is a stage's field.
- The attempt commit reaches a built-in through the working copy's type
  (`GithubActionsExecutor.java:119`), which only the container builds
  (`ContainerRunSupport.java:173`); a host git run hands a directory, though its round cell holds
  the attempt commit as the container's does (`ExecutorAdapterSelector.java:109-110`).
- No assembly site holds the task base. One reader already derives `<baseCommit>..<registered>`
  from the record: `TaskHistory.of` reads `task.json` at the registered commit's envelope revision
  through `TaskJsonMapper.readDto` and refuses a base that is no object id
  (`TaskHistory.java:69-79`).
- `gitobjects` has no operation that lists what changed between two commits
  (`GitObjects.java`, public methods).
- The "declared size cap" of FR3 is declared nowhere: no loader field, no setting, no unit.

The amended decision:

1. **The attempt range has one producer, the same on a fresh run and on a resume.**
   `AttemptRange(base, attempt)` is built per run at `ExecutorAdapterSelector.stageRounds`, where
   the round cell of either branch medium is already in hand: the attempt is the cell's closed
   round's snapshot commit (the read `RecordedAttemptCommitWorkspace.java:43` uses), the base is
   read from `task.json` at that commit through the read `TaskHistory.of` performs today,
   extracted so the usage walk and the attempt range call one function. No bootstrap passes a
   base in, so a resume has no second route to it (`crash-consistency.md`, items 11 and 14). The
   in-place run has no cell and no range.
2. **What the attempt changed is read by one owner.** `AttemptChangesSource` (role interface in
   `:application`, implemented in `adapters/git` over the range and one new `gitobjects`
   operation) answers the changed paths with their change kinds and the changed line count for
   the current attempt, or that the run has no range. Renames are not detected, so a moved
   protected file reads as a deletion and an addition. `diff-scope` and `CheckRound` both take
   the answer from it and run it through the law model's `ProtectedPathMatcher`. Nothing is
   cached: both commits are immutable, so two reads are equal, and a cache would be a per-run
   holder with a subprocess behind it bought for one `git diff-tree` per check round. A law with
   no `protected:` globs and no `diff-scope` check never calls the source. The factory's own
   envelope paths (`EnvelopePaths`) are left out of the changed paths as well as the line count
   (task 7.3a): they are the factory's writes to the round commit, never the gnome's, and a glob
   such as `**/*.json` would otherwise match every attempt.
3. **The stage is a binding argument.** `CheckBinding.bind`, `RegistryEntry.bound`,
   `CheckDispatch.bind` and `CheckRoundRoute.bound` gain the request's `StageDefinition`;
   `diff-scope` reads `allowsProtected` from it, and a binding that needs no stage ignores it, as
   one that needs no check reference ignores that.
4. **The size cap is a setting of the check.** `diff-scope` declares `max-changed-lines` (a
   positive integer) in its describe settings schema, as `shell` and `github-actions` declare
   theirs (`ShellExecutor.java:138`, `GithubActionsExecutor.java:133`); absent means no cap. The
   count is lines added plus lines removed over the range, the factory's own envelope paths left
   out. A binary change adds no lines; the cap bounds what a reader must read, and a binary file
   worth protecting is named in `protected:`.
   The setting is graded at load by the loader's check seam (`ExternalCheckSeamValidator`, the
   map `BuiltInCheckConfiguration` builds), against the describe's own schema, since the describe
   preflight judges law programs only (task 7.3). `diff-scope` is not a polled check
   (`VerifyCheck.Executor.polled()`): it is never pending and reads the factory clone, so it
   needs no poll timing and no delivered attempt, like `files-exist` and `shell`.
5. **No range, no verdict.** Where the source has no range (the in-place run) or cannot read it,
   `diff-scope` answers `failed` with class `infrastructure` naming why, and a `verdict` request
   of a law that declares `protected:` globs is refused the same way: a judge is never sent a
   request whose protected list is unknown and reads as empty.

`diff-scope` does not narrow the working copy to learn the attempt commit, so it judges on the
host medium too; the built-ins that do (`github-actions`, `scm-status`, the pin-check) are left
as they are.
*Alternative zero:* no `diff-scope`. FR3, UX1 and M1 lose their owner, and FR4 still needs the
same range and the same read. *Alternative rejected:* each bootstrap passes the base it read into
the assembly. Steelman: no new read, the value is already in memory. It breaks on more than ten
call sites across the fresh and resume paths, each a producer of its own, which is the second
route `crash-consistency.md` item 14 forbids. *Alternative rejected:* the working copy carries
the range, as it carries the attempt commit. Every host run would then fail `diff-scope` as
infrastructure, and the stage and the cap would still have no route. *Alternative rejected:* the
base and the stage travel in the wire request. That grows the executor contract with facts only
one factory-side built-in reads. *Alternative rejected:* `diff-scope` judges from the
`roleInputs.protectedChanges` of its own request. Steelman: the identity of D8 would be literal.
It breaks because the line count and the stage still need another route; what is borrowed is that
`CheckRound` and `diff-scope` share one source.

**D3 — Protected-change list is a role input of every `verdict` request.** (FR4.)
`ProtectedChanges` is computed from the one `AttemptChangesSource` (D2 as amended 2026-12-04) by the same matcher `diff-scope` uses and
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
variable, appends the declared flags; a describe declaring neither gets no round (the runner
answers `failed/infrastructure` before any process starts), and the build fails on a shipped
dialect that declares neither (amended 2026-12-05, below). The directory starts each round holding only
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
dialect declare its isolation story, at the build of the factory that ships it. *Alternative rejected:* a Claude-only fix — Cursor,
OpenCode, Amp, Gemini and Codex have the same class of file. *Alternative rejected:* a read-only
directory with only factory content — the CLI then fails its state write on every round
("continuing without persisting", measured). *Alternative rejected:* copying the operator's
credential file into the directory — a new plain-file secret channel to a child, outside the
secret channels of ADR 0017. *Alternative rejected:* the policy compiler stops rendering
`--strict-mcp-config` and the runner renders it — reopens a landed stable requirement for no
behavior gained.

*D4, amended 2026-12-05 (task 8.1 blocker): the refusal belongs to the build and the runner, and
no exemption exists.* D4 as first written put the refusal in the law loader and an exemption
`executors.<name>.allow-repo-policy: <reason>` in the law. Neither can be built, and neither
should be. Measured in code: a law cannot name a built-in (`ExecutorDeclarations.java:97-102`
refuses the name as a `CONFIG` error); the only declarable type is `PROGRAM`
(`ExecutorDeclaration.java:50-55`), and a program never runs through the agent round runner; the
only production `AgentDialect` is `ClaudeDialect` (`ClaudeDialect.java:55`), built in code under
a reserved name (`ClaudeEntry.java:72-78`); and the loader holds no dialect, whose `describe()`
reads the run's allowlist and may throw (`ClaudeDialect.java:104-122`). So the key names an
executor no law can declare, and the loader has no describe to judge. Beyond that, the key is a
repo-side declaration that weakens isolation, which the requirement "Repo declarations cannot
weaken isolation" of `pipeline-config` — in this change's own delta — forbids.

The class: a law-side setting keyed by an executor name the law cannot declare. A search of the
per-executor law keys found this one instance.

What the refusal protects is one duty: no agent CLI runs against the working copy's policy
files. It has two owners in time, both built from the describe and neither from the law:

- **The build**, for every dialect the factory ships. A feature of
  `RepoPolicyIsolationOwnerSpec` (`:bootstrap`) scans production for `implements AgentDialect`,
  requires the set to equal its own list, and asserts each listed dialect's describe declares a
  config-directory variable or a flag. A new dialect fails the build until it is listed and
  declares its isolation. This is earlier than a load error: it stops the release, not the run.
- **The runner**, for any describe that reaches a round (`IsolationArgv.declaresNone`): the round
  is refused as `failed/infrastructure` naming the executor before any process starts and before
  anything is written. It is the backstop for a describe the build did not see.

No exemption is built: nothing can use one today, since the one dialect declares both fields,
and a key with no reader is dead configuration. Deferred as NG13 of the proposal, with the
pickup and the place (factory installation config, never the law).

*Alternative zero:* the runner's refusal alone. It leaves the duty "a new dialect declares its
isolation story" to the first round of the first run, at an operator's cost; the build feature
takes it for one spec. *Alternative rejected:* judging at run assembly with a located
`ConfigError`, and accepting `executors.claude: {allow-repo-policy: …}` as a non-declaration
entry — it reads the dialect's base URL for every run, including runs with no agent round,
against the dialect's own promise to resolve nothing until a round needs it; it opens the
built-in-name refusal for one key; and the entry would exempt a dialect that needs no
exemption. *Alternative rejected:* the exemption in factory installation config now — the right
place, with no consumer; it is NG13's pickup. *Alternative rejected:* keeping the scenario as
written and deferring its test — a promise no component can keep, in the main spec after the
archive.

**D5 — `severity` is a check attribute read by the engine, not by executors.** (FR6.) The verify
orchestrator records an advisory check's result with its severity and treats it as passed for
control flow; the tracker publication tags it. *Alternative rejected:* an advisory threshold
(`note`) — conflates "what fails" with "whether failing matters".

*D5, amended 2026-12-05 (task 9.1 blocker): a tracker report lists the rounds the branch
records.* As written, "the tracker publication tags it" had no publication to tag for a completed
run. Verified in code: the engine completes with `passed.state().advanceTo(new
Position.PipelineEnd())` (`Engine.java:185`), and `advanceTo` empties the round list
(`TaskState.java:122-123`), because the state file keeps the current stage's rounds only (FR14
of `add-stage-engine`); the finish report renders that state (`TakeFinishReport.java:108`), and
so does a recovered finish, whose state is read from a tip at the pipeline's end
(`TakeReconcileFinish.java:57-59`). The checkpoint report renders the gate stage's rounds
(`TakePauseExit.java:122`) and none of an earlier stage; the tracker port has no per-round
publication. The class is a report built from a state its writer already emptied, and it is
older than this change: the main spec promises a final report with "stages with attempts and
results" (`tracker/tracker-take`, "Delivery posts a final report and ends the factory's
involvement"), and the run URL of a passing external check (`verification/github-external-check`,
"A green check is auditable from the tracker") reaches no finish report either —
`TakeFinishReportRunUrlSpec` is green over a hand-built end state that carries rounds, which the
engine never produces.

Decision: the rounds of a tracker report are read from the record, never from the run's memory.
The finish report and the checkpoint report list the task's rounds stage by stage, as the usage
walk reads them from the first-parent history of `state.json` up to the registered commit
(`UsageHistoryWalker` through `TaskStoreGit.usageHistory`, which gains its second consumer and
stays the one reader of that history). The read happens before the exit's own outcome commit: the
last round's commit already carries its record (`recordPassAndAdvance`), so the fresh exit and a
recovering pickup read the same rows through the same parse and post the same text
(`crash-consistency.md`, items 11 and 14). No durable step is added: the report is still the
payload of the one tracker write the exit already makes. Cost: one `git log` and one `git show`
per recorded round, once per finish or checkpoint.

Two rules bound the new read. A history that cannot be read — no register, a failed git read —
puts one line into the report naming that the rounds are unavailable and why, with a WARN, and the
tracker write goes on: a finish that failed on its own report would stall the task for good, and
an empty list would read as "no rounds". And the listing is budgeted: a full history is as long as
the task, and a comment over the tracker's limit is refused on every retry. The budget is the one
`AbortCauseBudget` already derives from the tightest tracker comment limit; the limit becomes one
constant both read. Over the budget the oldest rounds keep their summary line only, and the report
says how many were shortened and names `gnomish usage`.

Not consumers, by decision: the escalation report, which describes why the task stopped (its
earlier stages' notes reach the task with the next checkpoint or the finish report, and `gnomish
usage` shows them meanwhile); and the console summary of `gnomish run` (`RunnerOutcomeLoop.java:111`,
`CompletedResume.java:69`), which is no tracker publication, has no record at all in the in-place
mode, and follows the round lines the same console already printed. Its pickup is the first
requirement that a `run` summary list rounds.

*Alternative zero:* no publication — the notes stay in `state.json` until the next stage's first
round replaces the list, then only in history, `gnomish usage`, the ledger and the log; nobody
carries "on the task", and UX2 is unmet. *Alternative rejected:* keep the last round in the
completed state (`Engine.java:185`) — the last stage only, and a fresh report would differ from a
recovered one unless the outcome commit's shape changes too. *Alternative rejected:* keep every
stage's rounds in the state file — one in-memory source and no git read, but it reverses FR14,
grows a file rewritten by every commit with what history already holds, and gives every reader
of the list (retry feedback, attempt numbering, `status`) a stage filter to forget.
*Alternative rejected:* a tracker note per round — a new external effect with its own
intent, effect and receipt in every round, a comment per round on the task, and a tracker outage
in the middle of a stage.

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
- `GitAttemptPersistence` ↔ `EnvironmentAttemptPersistence` (declared pair): the container end
  changes (D19) — its state commit and a check's pending commit are built from objects in the
  factory clone, not in the box. The synchronized sequence stays: the state file and the trace,
  one commit stamped with the claim epoch, its register in the same ref transaction, one atomic
  push. One clause of the invariant is replaced: "the in-box commit stages exactly the two files
  and the admission refuses any other owned path" becomes "the tree is the registered commit's
  with the two blobs replaced". The host end needs no mirror: it never wrote through a box. A
  check's pending commit gets one implementation for both media (preference 1): `HostPendingCommit`
  builds it from objects over a `.git`, and the factory clone is one. Both javadoc markers change
  in task 4.2a; the registry row is the operator's to edit after the merge, and the task's report
  states the sentence. The law directory is outside the working copy and never committed or
  salvaged.
- `WorktreeSalvage` ↔ `EnvironmentSalvage` (declared pair): the container end changes where its
  script runs — a salvage helper over the kept volume instead of the box (D20) — and how its
  result lands: the factory writes the salvage commit on the branch tip from the box's content
  (D21, D22), where it used to admit the box's own commit. The invariant keeps the commit script, the
  restore of factory-owned paths, the degrade paths, and a salvage commit on the branch carrying
  the claim-epoch trailer and landed with its register in one ref transaction. The host end needs
  no mirror: its script runs in the task worktree of the factory clone, whose `HEAD` is the
  branch tip by construction, so its commit already stands on the tip, and its round close judges
  the range above the register as before. Both javadoc markers say so in task 4.2b.
- The mid-round push of the two media (`MidRoundPushListener` on the host, `MidRoundHarvestListener`
  in the factory clone) is no pair: both send through the one `ClosingPush` after D25, and the
  clause "one atomic push" of the `GitAttemptPersistence` ↔ `EnvironmentAttemptPersistence`
  invariant then covers every push of a task, not only the closing ones. The task's report
  states the sentence for the registry row.
- Glob matching: `diff-scope` and `ProtectedChanges` share one `ProtectedPathMatcher`; a second
  matcher is forbidden by the table below.
- *No new pair created.*

**D8 — Single-owner mechanisms.**

| Owner | Value (type) | Consumers | Old way removed | Enforced by |
|---|---|---|---|---|
| `LawMaterializer` (adapters/law, over the environment port's `sealTree`) | `LawDir` (path inside the environment) | every production site that materializes an environment a round or a check runs in, each sealing the law right after its `materialize` through the role interface `EnvironmentLaw` (`sandbox/core`), which `LawMaterializer` implements: the round box (`RoundBox.java:59`, the live box's materializer, so once per box; the law is an argument of the call that may create the box, as amended 2026-12-04), the host round (`HostRoundEnvironmentSource.java:90`), the two check sources (`SandboxCheckEnvironmentSource.java:143`, `HostCheckEnvironmentSource.java:35`) and the host judge's environment (`AgentCheckBinding.java:96`); the two adapters' own child composition (`HostTaskExecutionEnvironment.java:129`, `ContainerTaskExecutionEnvironment.java:135`), which adds `GNOMISH_LAW_DIR` to every child of an environment that holds a sealed tree — agent, `shell`, `command`, `program` alike, and never from a caller's fragment | two paths keep going through the law source as text, not files, and are the named exemptions: the criteria read for the judge, and a stage's instructions read for the prompt (`ProgramRequests.java:56`, `ExecutorPromptBuilder.java:70`); task 6.2 lists them, and a third is a finding | the port contract spec `SealedTreeContractSpec`, run against both adapters: after a seal every child's environment carries `GNOMISH_LAW_DIR` naming the sealed directory, before one none does, and a caller's fragment cannot set it; architecture spec in `:bootstrap` (`LawContentBoundarySpec`): law content (`LawSource.list`/`read` results) enters an environment only through `LawMaterializer` — an allowlist of the files reading `LawSource` with the reason of each, a ban on `sealTree(` outside the materializer and the port's implementations — and every production file that calls `materialize(` on an environment also seals the law or is allowlisted with its reason (the live box and the self-check decorator, which delegate; the describe preflight `RunDescribe`, which runs no round and no check; the conformance kit, which has no task law), asserted to reach every allowlisted file; and, as amended 2026-12-04, `RunLaw.open(` has one production call site and `OpenedLaw` one production implementation, both asserted by the same spec, with the identity spec `OpenedLawIdentitySpec` (a working-tree law edited after the run's first seal: a later environment of the run holds the first reading, and the engine's frozen law is of the same opening) |
| `ProtectedPathMatcher` over `ProtectedGlob`, the glob grammar (both in `domain/verification`, JDK-free); one instance per run, held by `ProtectedAttemptChanges` beside the attempt-changes source and handed to `diff-scope` and the `verdict` request assembly alike (task 7.4) | `ProtectedGlob` (a glob the grammar read) and `ProtectedChanges` (paths with matching glob and change kind), carried to an executor as `roleInputs.protectedChanges` | the loader (`ProtectedDeclarations.checkGlob`, which reports a refused glob, and `PipelineMapper.java:150`, which fills the law model), `PipelineDefinition.protectedGlobs`, `diff-scope` built-in, `verdict` request assembly (`CheckRound` in `:bootstrap`, the one place a `verdict` request's `RoleInputs` are built, `CheckRound.java:139-147`; `:domain` does not see `executor-contract`) | none (new); identity: the `roleInputs.protectedChanges` the judge receives equals the list `diff-scope` fails on, `ProtectedChangesIdentitySpec` on a real bare origin | parameter type: the matcher is built from `ProtectedGlob` values only, and `ProtectedGlob.parse` is the one way to make one, so the law model, the loader, `diff-scope` and `CheckRound` cannot hold a glob the grammar did not read; `ProtectedGlobOwnerBoundarySpec` in `:bootstrap`: no production file spells `PathMatcher` or `getPathMatcher(`, the scan asserted to reach every module (as amended 2026-12-04, second amendment below) |
| Task base read (extracted from `TaskHistory.of`, `adapters/git`) | the task's base commit, a checked object id read from `task.json` at a registered commit's envelope revision | `TaskHistory` (the usage walk), the attempt range | the read inlined in `TaskHistory.java:69-79` | one function both callers use; grep gate: `baseCommit()` is read for a range in that file only; the bootstraps' reads of the record for their own duties are listed in the task's report |
| `AttemptChangesSource` (`:application` role; `adapters/git` implementation over `AttemptRange` and the `gitobjects` change listing), built once per run in `ExecutorAdapterSelector.stageRounds`; reached through the `AttemptClone` role that `HostGitRounds` and `SandboxRunPieces` carry, the attempt read as a `RegisteredCommit` the register owner `FactoryRegisterRead` mints from the cell's closed round (task 7.3a); held with the run's one matcher by `ProtectedAttemptChanges` (`:application`), whose `protectedIn` is the one step from a listing to its protected changes for both consumers (task 7.4) | `AttemptRange(base, attempt)`; the attempt's changed paths with change kinds and the changed line count; or no range | `diff-scope` built-in; `CheckRound` (the `verdict` request's `protectedChanges`) | none (new) | the built-in and `CheckRound` have no other parameter that names a commit; `AttemptChangesBoundarySpec` in `:bootstrap`: the `gitobjects` change listing has one production caller; identity `ProtectedChangesIdentitySpec` on a real bare origin, on the host and the container medium |
| Repo-policy isolation (`AgentRoundRunner`) | `IsolationArgv` from `Describe` | every agent dialect through the runner | none today (the gap): the config directory and `--setting-sources=user` are declared but never passed; `--strict-mcp-config` stays the policy compilation's (`ClaudePolicyCompiler`) and leaves the describe, so no flag has two owners | the build: `RepoPolicyIsolationOwnerSpec` lists every production `AgentDialect` and asserts its describe declares a variable or a flag; the runner: a round of a describe declaring neither is refused (`IsolationArgv.declaresNone`); spec with the fake agent recording argv and `CLAUDE_CONFIG_DIR` (M2), asserting each flag appears once; grep gate: `--strict-mcp-config` in `adapters/agent/src/main` → one file (`ClaudePolicyCompiler.java`) |
| Severity handling (`VerifyOrchestrator`) | `Severity` enum on the check, carried on the recorded `CheckResult` (`severity`, with `failsStage()` / `advisoryNote()` the one judgement of whether a result gates) | the attempt record (`StateCheckDto` in `adapters/git`, through `StateCheckMapper`, written to `state.json` and read back on a resume), the status view (`CheckDto` in `:application`), the tracker publication (`StatusLineFormatter`, tagged `advisory`), and the ledger line — the last touches the declared pair `LedgerJsonMapper` ↔ `LedgerAggregator` + `SweepActionAggregator`, both ends in task 9.1; added in task 9.1: the round's overall verdict and retry feedback (`RoundRecords.overallVerdict`, `priorFailures`), the usage report (`usage/json/CheckDto`, the field-for-field mirror of `StateCheckDto`), and the round's INFO line (`LoggingEventListener`) | none (new) | the `CheckResult` constructor takes the severity (no shorter form), so no writer can drop it; round-trip spec of each record mapper (`StateCheckSeverityWireSpec`, `StatusCheckSeverityWireSpec`, the usage report's in `UsageReportJsonMapperSpec`); data-driven control-flow spec (`VerifyAdvisorySeveritySpec`) |
| Recorded rounds of a task (`UsageHistoryWalker` in `adapters/git`, through `TaskStoreGit.usageHistory`) | the task's rounds as `AttemptRecord`s, oldest first, from the first-parent history of `state.json` up to the registered commit; or "unavailable" with its reason | the usage report (`UsageCommand`); the finish report (`TakeFinishReport`, fresh and both recovered forms in `TakeReconcileFinish`); the checkpoint report (`TakePauseExit`, fresh and recovered) | `StatusReport.build(context, state, …)` over the exit's in-memory state in `TakeFinishReport.java:108` and `TakePauseExit.java:122`; exempt, with the reason in D5 as amended: the console summaries of `RunnerOutcomeLoop` and `CompletedResume`, and `BranchStateReader` (the `status` view of the current stage) | the tracker report's builder takes the recorded rounds as a type only the store's read produces and has no parameter for a state's round list (`TrackerReport.of` takes `RecordedRounds`, whose constructor and factories are package-private to `RecordedRoundsRead`, a field of each exit's owner: `TakeOutcomeDispatch`, `TakeReconcileFinish`, `TakeReconcile`, built over the slot's or the routes' `TaskGit`); `TrackerReportRecordBoundarySpec` in `:bootstrap`: `StatusReport.build(` is called in the three exempt files only, each asserted reached; identity `TrackerReportRecordIdentitySpec` on a real bare origin, host and container medium: a fresh finish and a finish recovered after a kill behind the outcome commit post the same text, with the rounds of every stage |

*D8, first row, amended 2026-12-02 (premise audit after the task 4.2c blocker):* as first written
the row wired `LawMaterializer` into the four environment sources and set the variable "in the
child-environment composition, the one place". Read in code: `LawMaterializer` lives in
`:adapters`, which `adapters/git` — the home of the sandboxed round source — has no edge to
(`adapters/git/build.gradle:31-108`); it has no production caller; an environment is
materialized at five production sites, not four; and a child's environment is composed by each
of the two adapters, with the callers' fragments built in five more places. The row now gives
each consumer a role interface in the module both adapter modules already reach (ADR 0010: a
consumer takes a role interface), and gives the variable to the environment that owns the
sealed directory. No module edge is added.

*D8, first row, amended 2026-12-04 (task 6.1 blocker): the run's law is opened once and reaches a
box as an argument.* The row as amended on 2026-12-02 built the role interface "from the run's
`RunLaw` where the run's sources are built". Read in code, that place does not exist for a box:

- The run's law is opened in the engine assembly (`RunAssembler.java:79`). A container run has
  created its first round box before that: `ContainerRunSupport` builds its `RoundBox` in its
  constructor (`ContainerRunSupport.java:102`), `firstBox()` (`:232`) is called by the first-box
  step (`FirstBoxStep.java:39`) and by the describe preflight in the box (`RunDescribe.java:92`),
  and the first round takes that same box. The sandbox check source is built in `pieces()`
  (`ContainerRunSupport.java:156`), also before the assembly.
- On a resume the support exists before the binding can be known: it reads the task record the
  binding comes from (`TakeContainerResumeBootstrap.java:74,77`; `ContainerResumeRunner.java:130-131`)
  and salvages the earlier boxes (`TakeContainerResumeRunner.java:80`) before the binding is
  resolved (`:82-85`), a step that may itself park or release the task
  (`ResumeLawBinding.java:116-122`).
- A law bound to a working tree is read from disk at every read
  (`WorkingTreeLawSource.java:92,103`), and in the in-place mode that tree is the working copy
  the gnome writes (`ManualRunDrive.java:126`). A tree read again at each seal would seal the
  gnome's edit into the next check's environment, against FR1.
- A manual run already opens its law twice, each opening peeling a base name anew: once for the
  branch start point (`ManualRunAssembly.java:238`), once for the engine (`RunAssembler.java:79`;
  the name: `ManualRunLawBinding.java:70`).

So no object that creates a box can hold the law as a constructor field, and a second opening
for the boxes would be a third reading of a law that must be one. Three rules replace the
sentence:

1. *One opening per run.* `RunLaw.open` is called once per run, where the run's binding is first
   known, through one operation of the assembly port, `RunAssembly.openLaw(LawBinding)`. It
   returns the **opened law** to the use-case layer as the role interface `OpenedLaw`
   (`:application`): the binding, the law commit, and the run's `EnvironmentLaw`. The describe
   preflight takes the opened law in the place of the binding, `DescribedLaw` carries it to the
   engine assembly, which opens nothing, and `RunAssembly.lawCommitOf` is removed: the manual tier
   reads the commit of the law it opened. `RunLaw` is the one implementation.
2. *The law is an argument of the operation that may create a box.*
   `SandboxRunSupport.firstBox` and `SandboxRunSupport.pieces` take the run's `EnvironmentLaw`;
   the round source and the check source built in `pieces` hold it as a field for the run;
   `RoundBox.first` and `RoundBox.forRound` take it and hand `LiveBox` the materializer with the
   call (`LiveBox` has one production user, `RoundBox.java:59`). The support's constructor and
   `ContainerSupportFactory.create` do not change, so the resume's record read and salvage, and
   the claimless cleanup (`ClaimlessDeliveredCleanup.java:196`), which opens no law, stay as they
   are. A box cannot be created for a round or a check without a law: the compiler refuses the
   call, and no object has a state "law not set yet".
3. *The tree is read once per run.* The opened law collects the law tree at its first seal and
   every later seal of the run writes that reading. The reading is published once, with no lock
   held across the read (D10); a seal that raced the first one writes the published reading,
   never its own. For a law commit this changes nothing but the number of reads; for a working
   tree it is what makes the tree frozen.

*Cost:* one law tree held in memory per run, each file under the law source's read cap (NFR-C1
unchanged), against one read of the tree per box before; the describe, the first-box step and
the run's execution take the opened law where they took the binding. An unresolvable revision of
a manual run is refused at the opening, before the first box, where it was refused at the
assembly; the refusal is the same `UsageException`.

*Alternative zero:* no seal in the round box. FR1 covers every round, and the round box is the
only environment a container round runs in; the duty would have no owner. Rejected.
*Alternative rejected:* a set-once field in the round box, bound at `firstBox()` and `pieces()`,
refusing loudly while unset. For it: the smallest diff, no signature changes. It breaks on
`process-invariants.md`, "Immutable after construction", which admits injection after
construction only where an assembly cycle forces it: none does, since every caller of the two
operations holds the law at the call. It also leaves a state the compiler cannot see and two
places that must both remember to bind. *Alternative rejected:* know the binding before the
support exists and pass the law to `create`. For it: the law becomes a constructor field. It
breaks on the resume: the record read and the salvage run through the support before the binding
is resolved, so the crash-ordered resume sequence (D9) would be reordered, and the claimless
cleanup would need a second, law-less kind of support. *Alternative rejected:* seal at the round
open, in the round source. The describe preflight runs the law's programs in the box before the
first round, in a box with no law, and "once per box" becomes "once per round" in fact.
*Alternative rejected:* the box reads its law from the task record's base commit. That is a
second route to a value the run already holds (`crash-consistency.md`, item 14), and it cannot
serve a working-tree law. *Precedent (from memory, not re-read for this amendment):* Seemann,
"Design Smell: Temporal Coupling" — a member that must be called before the object works is
replaced by a constructor argument or by an argument of the operation.

*D8, `ProtectedPathMatcher` row, amended 2026-12-04 (pre-check of task 7.2): the factory owns the
glob grammar, in the domain.* As first written the row's gate (`PathMatcher.*glob` in
`domain/verification`) named the JDK's glob matcher as the mechanism. The code and a measurement
refute that:

- `DomainPuritySpec.groovy:48` bans every `java.nio.file..` dependency from `:domain`, so the JDK
  matcher cannot live where the row puts the owner; no production file uses it today (grep for
  `PathMatcher`, `getPathMatcher`, `glob:` over the Java sources, 2026-12-04: no hit).
- The JDK glob misses paths a law author expects protected (measured 2026-12-04 on macOS, the
  workstation's `java`): `**/*.java` does not match `Foo.java`, `src/**/x` does not match `src/x`,
  `src/test` does not match `src/test/a`. A miss here is silent: the path is simply not protected.
- The loader checks a glob's path form only (`ProtectedDeclarations.java:87-102`,
  `RepoRelativePath.isNormalized`), so `src/[test/**` loads today, and the JDK refuses it only when
  the first check runs.
- `PipelineDefinition.java:52` carries the globs as `List<String>`, so nothing ties what the loader
  accepted to what a matcher later compiles.

The amended decision:

1. **One grammar, read once.** `ProtectedGlob` in `domain/verification` is a glob the grammar has
   read; `ProtectedGlob.parse` is its one constructor and answers a value or a refusal with its
   reason. The loader calls it and reports a refusal as a located error at `protected[i]`; the law
   model carries `ProtectedGlob` values, never strings; `ProtectedPathMatcher` is built from them.
   The law-tree rule and the `allows-protected` rule stay in `ProtectedDeclarations`, which alone
   sees the law root's name.
2. **The grammar.** A glob is `/`-separated, non-empty segments. A segment that is exactly `**`
   stands for zero or more whole segments. Inside any other segment `*` stands for zero or more
   characters and `?` for exactly one, neither crossing `/`; every other character stands for
   itself, compared exactly (no case folding, no Unicode normalization). `[`, `]`, `{`, `}`, `\`
   and a `**` joined to other text in its segment are refused at load: they are reserved, so a law
   written for another dialect fails loudly and the grammar can grow without changing a loaded
   law's meaning. A file whose name holds a reserved character is named with `?` in its place.
3. **A glob that matches a directory protects what lies beneath it.** A path is protected when a
   glob matches the path or one of its ancestor directories, so `src/test`, `src/test/**` and
   `src/*` all protect `src/test/a/B.groovy`. The broad reading is the visible one: an
   over-protected path fails `diff-scope` with the glob named, and the author narrows the glob or
   declares `allows-protected`; an under-protected path fails nothing.

*Cost:* some sixty lines of matching in the domain and one typed field in the law model.
*Alternative zero:* no globs, declared path prefixes only. What is lost is naming by file type
(`**/*.snap`, `**/build.gradle`), which the protected set of a real project needs; rule 3 is
borrowed from it. *Alternative rejected:* the matcher in an adapter over the JDK glob, the domain
seeing a port. Steelman: no grammar to own, a documented dialect. It breaks on the three measured
misses above, on the load-time check (the loader would need the adapter to learn whether a glob
compiles) and on a dialect bound to the default file system of the machine the factory runs on.
*Alternative rejected:* exempt the matcher from `DomainPuritySpec`; that weakens a gate to keep a
mechanism whose semantics are the wrong ones. *Alternative rejected:* let git match, with
`:(glob)` pathspecs on the diff `diff-scope` already runs (pathspec semantics from memory, not
re-read for this amendment). The finding names the glob that matched, which costs one diff per
glob or a matcher of the factory's own anyway; `CheckRound` would run the same diffs a second
time, so the identity the row claims would rest on two runs; and the loader, which judges a glob
by its text alone, would need a git process to refuse a malformed one.

**D9 — Crash consistency.** The branch and the tracker gain no durable step: the law directory
is rebuilt with each box; advisory results ride the existing attempt commit; `diff-scope` is pure
read. The container runtime is the medium that gains transitions, and its shapes are the box
states of ADR 0021, each with one recovery owner:

| Sequence | Kill window | Frozen state | Recovery owner |
|---|---|---|---|
| claim issues the tenure's epoch → create volume, network, seed helper, guard, container (each stamped with it) | inside creation | Remnant, or Running under a tenure that ended with the process | the sweep: unowned by stamp, matrix by role |
| any step of the run → the run ends with no keep and no dispose (an exception, a revocation, a park or release of the resume's law binding) | at the run's end | Running or Remnant under a tenure that ended at the run's end | the sweep, as after a kill: the end of the tenure is the one release, so this is the first row's state, not a new one |
| round ends → attempt commit harvested into the factory clone → box stopped | after the harvest, before the stop | Running, work already on the branch; a process left in it may still write, so its working copy may hold more than the harvest took | the sweep stops it; the resume re-verifies from the attempt commit and releases the box without a salvage (`NoSalvageOverVerification.overKeptBoxes`): the register names the round's snapshot, and what a left process wrote after it is no part of the round under verification. This is the next row's branch state, and it has the next row's recovery |
| checks run → state commit built in the factory clone, landed with its register in one ref transaction (D19) → dispose (continue) or keep (park) | before the transaction | AwaitingVerdict, its tenure ended; the branch shape is "round not closed", the register naming the round's last registered commit | the resume re-verifies from the attempt commit (the existing recovery of that shape) and disposes the box; the sweep meanwhile treats it as Kept |
| the same sequence | after the transaction, before the dispose | AwaitingVerdict, its tenure ended, the round closed on the branch | the sweep: a stopped round box is Kept and ages out; a resume disposes it |
| resume: stop a box of the task that still runs → salvage through a helper over its volume (D20) → dispose helper and box → create the attempt's box | between any two | Kept or Remnant, a helper of an ended tenure, or nothing | the next resume repeats the sequence, each step idempotent: what is owed is read from the box's `HEAD` against the branch, never from whether its working copy is dirty, so a kill between the helper's commit and the landing is salvaged by the next pass, and a landed salvage owes nothing (D21); the sweep disposes an unowned helper at once |
| the salvage of one box (D21): helper commits the leftovers on the box's `HEAD` → harvest to the quarantine → three-way merge in the factory clone → the salvage commit landed with its register in one ref transaction → dispose | after the helper's commit; after the harvest; after the transaction | Kept, its `HEAD` not contained in the branch (first two); Kept, its `HEAD` named by the trailer of a branch commit (third) | the next resume: the first two import the same `HEAD` again, the third owes nothing and disposes |
| the same sequence, the merge reports a conflict | — | Kept, superseded: the branch changed a path the box also changed | nobody converges it, by decision: nothing is admitted, the resume continues from the branch, and the sweep disposes the box at the retention age |

Constructive before destructive holds in each: the harvest precedes the stop, the state commit
precedes the dispose, the salvage precedes the dispose. No state authorises anything: a box is
evidence and a workspace, never a record, and the position and the verdict stay on the branch.
The state commit takes no lock before its decision (`lock-scope.md`, "Writers from different
processes"): the objects are written with none, and the ref transaction — a compare-and-swap on
the round's last registered commit — is the first and only lock two writers share.

**D10 — Lock scope.** Two state-guarding locks, no I/O under either. `LiveBox` keeps its
three-phase shape (decide and claim under the lock, create and dispose with nothing held). The
tenure book is a concurrent map written at the claim and at the tenure's end and read by the
creators and the sweep thread; no read or write of it spans a Docker or a tracker call. The
free-space probe runs on the loop that asks it, outside any lock.

**D11 — A box serves one attempt; the checks get a box of their own.** (FR8, FR10, G5; ADR 0021.)
The round box is keyed by the round it serves instead of by the stage segment: `LiveBox<K>`
(`sandbox/core`) stays the one live-box mechanism ("one box per role while its key is unchanged,
rebuilt when the key changes"), and the round role's instance is keyed by the round's
`RoundToken`. A round that opens gets a box created at the task branch's tip, the commit its
token names. A round restored from a pending record (the process that opened it died) keeps its
token as the key and gets a box created at the round's last registered commit: the commit its
executor's binding expects as `HEAD` (`executor/wire-contract`), which lies above the token's tip
by the round's pending commits. An interrupted verification creates no round box: its attempt
commit is on the branch, the checks run in a verification box, and the round's record is written
in the factory clone (D19).
`SandboxCheckEnvironmentSource` hands the `shell` and `command` checks of an attempt one
verification box created at the attempt commit, in declaration order, so a later check sees what
an earlier one installed. The source holds that box itself: a command check's `Acquired.close()`
leaves it, and the source disposes it when the engine reports through the check-environment port
that the attempt's chain ended, whatever the outcome; a chain run again (a resumed verification)
gets a new one. A `judge` or `program` request keeps what it has today, a box created for the
request and disposed at its close (`SandboxCheckEnvironmentSource.materialized`).
`Sandbox.requiresFresh` and `VerifyCheck.VerifyIn` are deleted; the loader refuses the two
manifest keys by name, so a stale manifest fails at load instead of silently losing a property.
`EnvironmentLease`, `SegmentPlanner` and `Segment` are deleted with the segment; their duties:

| Deleted | Duty | Callers | Carrier after this change |
|---|---|---|---|
| `EnvironmentLease.environmentFor` | the box a stage's round runs in | `SandboxRoundEnvironmentSource.openRound`, `continueRound` | the round role's `LiveBox<RoundToken>`, asked with the round's token |
| the same | a box before any round: the first box, where operator preconditions are met; the describe preflight | `ContainerRunSupport.reattachFor` (from `FirstBoxStep`, `ContainerResumePreparation`), `liveEnvironment` (from `RunDescribe`) | the same live box, asked with the token of the round about to open (the branch tip then). If the tip moves before the round opens, the live box replaces the box, which ran no round: one box start, never a stale working copy. The two methods of `SandboxRunSupport` become one named for what it does (`firstBox`); the javadoc "start a stopped one, recreate over a surviving volume" goes with the behaviour (D12). The resume no longer asks for a box in order to salvage (D20) |
| the same | the harvest of the previous box at a segment boundary | inside `environmentFor` | none: a round's close harvests its snapshot, and the owner has disposed or kept the round box at the verdict before another key is asked (D13) |
| `EnvironmentLease.current` | the box for collaborators between rounds | the persistence (`ContainerRunSupport.persistence`), the salvage (`salvage()`), a same-box check (`SandboxCheckEnvironmentSource.leased`) | the persistence writes into no box and reads only the round box's denial position, an in-memory value of the environment object the live box still records while the box waits stopped (D19); the salvage reads a `KeptBox` (D20); the same-box check is deleted |
| `EnvironmentLease.currentIfLeased` | the denial position a park records | `ContainerRunSupport.currentDenialPosition` | the round role's `LiveBox.current()` |
| `EnvironmentLease.dispose` | disposal at the run's end | `ContainerRunTermination` | the round box by the verdict (D13); the verification box by the check source; the run's end disposes what the live boxes still record |
| `SegmentPlanner.plan`, `Segment` | each stage's adapter binding, for the mode decision, the mixed-binding refusal and the needs reconciliation | `SandboxModeSelector.plan`, `boundTo`, `reconcile` | `SandboxModeSelector` resolves each stage through `BindingResolver` itself; `Plan` carries the mode |
| the same | the boundary at a binding change or `requires-fresh` | `EnvironmentLease` | none: no box outlives an attempt, and a segment's binding never selected a box factory (`ContainerRunSupport` passes one supplier) |
| the same | the plan handed to the run | the `List<Segment>` parameter from `SandboxModeSelector.Plan` through `ManualRunners`, `TakeWorkRouter`, `ClaimlessDeliveredCleanup`, the container runners, bootstraps and support factories to `ContainerRunSupport` | removed from each signature; task 4.1 sweeps them |

*Amended 2026-11-29 (review of D11–D18):* the first wording keyed the verification role by the
attempt commit "as the judge role's already is" and named no owner of that box's disposal. No
such live box exists: `LiveBox` has one user, `EnvironmentLease`, keyed by the segment index, and
the check source creates and disposes a box per acquire. It also created every resumed round's
box "from the tip the token names", where a pending round's binding expects its last registered
commit, and it deleted two classes without the duty list above.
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
operations stop, salvage (through a helper over its volume, D20), guard denials and dispose, and
no `exec`.
*Rationale:* reuse becomes unconstructible instead of forbidden. *Alternative rejected:* a name
from the round token — repeats when one commit needs a box twice (ADR 0021).

**D13 — The round box waits for the verdict stopped, and is kept on a park.** (FR8, NFR-R5.) After
the harvest the owner stops the round box, and nothing is written into it afterwards (D19); when
the verdict is read it disposes the box (pass, or a further attempt) or keeps it (escalation,
pause, abort). A run that ends before the verdict is read — an operator precondition unmet (D17),
a shutdown, a lost claim — keeps the box too; the resume re-verifies from the attempt commit and
disposes it. Retention is the existing
`factory.sandbox.kept-reap-age`, measured from the stop; a box whose task awaits a human is not
judged at all (D15), which is what the code does today and the spec did not say.
*Amended 2026-12-02 (premise audit after the task 4.2c blocker):* two things the first wording
left unsaid. *The revocation stop.* A lost claim is found after the persistence wrote
(`RevocationCheckingAttemptPersistence`), and `ContainerRunSupport.revocationSalvageAndPush`
then salvages in the run's live box through `roundBox::requireCurrent`
(`ContainerRunSupport.java:196`, `:340-344`). Once the round box is stopped after its harvest
that box is no longer live: the salvage in the live box runs only while the round box runs, and
after the stop the revocation path pushes and salvages nothing — the box holds nothing the
harvest did not take, and it is kept as any box of a run that ended before its verdict.
*The carriers* (read in code 2026-12-02). Dispose and keep already have theirs and need no new
one: the round role's live box disposes the recorded box when the next round's key is asked
(`LiveBox.java:129-132`, through `RoundBox.forRound`) — the next attempt, or the next stage's
first round — and at completion (`ContainerRunTermination.completeAndDispose`); a park, an abort
and a run that ends with no verdict read keep it (`ContainerRunTermination.keepStopped`, whose
stop is a no-op on a box already stopped). What has no carrier is the stop after the closing
harvest: an environment can only be disposed (`TaskExecutionEnvironment.java:120`), and a box is
stopped only at the run's end. So the port gains `stop()` — the container stopped, its volume
and network kept, a second call a no-op, nothing to do on the host — which the container
adapter carries out as the keep does for one box (`ContainerEnvironmentKeeper.stopKeeping`), and
the three decorators pass through. `RoundBox` gains `stop()`, which stops the recorded box and
remembers that it did; `SandboxRound.closeRound` calls it through a role interface after its
closing snapshot returned (`SandboxRound.java:85-88`). `goPending` and `discard` do not: a
pending round's box runs on, and a discarded round's box is replaced at the next key. A snapshot
that throws leaves the box running for the run's own keep. `RoundBoxView` answers the box for a
write (`requireCurrent`) only while it is not stopped, which is what the revocation stop above
reads. No kill window is added: "harvested, not yet stopped" is D9's third row, and every later
window is one the table has.
*Rationale:* the agent's transcript and tool output live only in the box, and an escalation after
a failed check is when an operator wants them. *Alternative rejected:* dispose at the harvest —
nothing left to inspect; the cost avoided is one volume held for the length of the checks.

**D14 — Every object carries a stamp.** (FR11.) Beside factory, task, mode and project, each
object gets four labels fixed at creation: role, instance, claim epoch, and the round token or
attempt commit it serves. A `manual` object carries role and instance and no epoch. The role is
read from the label; `ObjectRoleClassifier.classify(ObjectKind kind, String name, String
environmentKey)` stops deriving it from the name. The labels hold identifiers only, never a path,
a host name or a credential. The roles are main (the round box), judge, verification, guard and
three helpers that hold no work and are disposed at once when unowned: the seed helper, the
salvage helper (D20) and the probe. A probe is a one-shot `docker run --rm` container — today
`BoxGitFloor.versionProbe`, which already takes the ownership labels, and from D17 the free-space
probe. It carries the stamp of the box it is asked for; the free-space condition's recovery probe,
asked for no task, carries role and instance only. A probe is judged by its role (row 4), not by
its epoch: it lives under a second, the minimum age keeps a pass off it, and an older one is a
leftover.
*Amended 2026-11-29 (review of D11–D18):* the first wording listed five roles and left the two
one-shot containers without one, so a hung probe would have classified as an unknown role.
*Amended 2026-11-29 (decision review after the task 2.2 blocker, issue #134):* the first wording
named the four labels and not where their values come from, and the D18 row said "Requires:
none". Three values, three scopes, verified in code:
- **The instance is the process.** `InstanceId` says "generated once per process", and
  `ProjectScope.mintInstanceId()` mints a new one on each of its five calls
  (`ServeCommand.java:113`, `TakeCommand.java:120`, `ServeDashboard.java:60`,
  `DashboardCommand.java:58`, `BoardCommand.java:69`), so a `serve` process holds two. That was
  harmless while the id only signed tracker comments; row 8 of ADR 0021's table now disposes by
  it. The id becomes one singleton bean, built from the registered clone's project and
  `factory.instance-name` the way `ProjectScope` joins them today, and read lazily through
  `ProjectScope.instanceId()` like the `registeredClone` bean it depends on (design D9 of
  `add-project-registry`); `mintInstanceId()` is deleted. Every creator therefore has it,
  whatever built the creator: the readiness probe (`TrackedImageReadiness.ownership()` already
  reads its project at the call), the start-up pass of `take`, which reads it when the pass
  runs, and `gnomish run`. Nothing is threaded through `ContainerSupportFactory.create`.
- **The epoch is the tenure.** It reaches creation with the run: `ContainerRunSupportFactory
  .create` hands `ContainerEnvironmentFactory.forTask` one `RunOwnership` — the project identity
  it resolves there today, the process's instance, the task and the tenure book
  (`ClaimEpochSource`) — in place of the bare `projectId`. `RunOwnership.stampFor(role)` reads
  the book at each creation, so the book stays the epoch's one owner. A `tracked` creation for a
  task whose book holds no epoch is refused before any object exists: the claimless cleanup
  creates no box (`DeliveredCleanup.container` only disposes an existing one), so no legitimate
  caller reaches that state. A `manual` stamp has no epoch by its mode, and a probe asked for no
  task (the readiness probe beside the recovery probe) carries role and instance only.
- **What the object serves is descriptive.** No row of the verdict table and no task reads the
  round token or the attempt commit: the decision fields are role, instance and epoch, and task
  2.2 stamps those three, each mandatory in its form. The served value is for the operator who
  inspects a kept box, and it is stamped where a box is created for the value it names — the
  round box, its guard and its seed helper in task 4.1, the verification, judge and `program`
  boxes in task 4.2 — never earlier: a label is fixed at creation, and until task 4.1 a round
  box outlives a round. A helper or a probe asked for a box carries that box's value; the
  salvage helper and a taskless probe carry none.

*Alternative zero for the served value:* no such label; the operator finds the round from the
task, the epoch and the branch record. Kept because after task 4.1 it is true by construction
and saves that lookup at an escalation. *Alternatives rejected:* thread the instance through
`ContainerSupportFactory.create` — a second route for a process-scope value, leaving the five
mint sites and the two ids of `serve`; mint the round token before the segment box in task 2.2
— the box would carry its first round's token through the later ones, a label that lies;
task 4.1 before 2.2 — 4.1 rests on `KeptBox`, which finds a box by the stamp.
*Rationale:* an owner compared by an immutable unique value is the
garbage-collection rule this was missing; it became possible when D12 removed the reattach that
would have needed a label to change. *Alternative rejected:* the stamp on the container only — a
disposal that fails midway leaves a volume and a network no later pass could judge.

**D15 — Ownership is derived on every pass.** (FR12, NFR-R3, NFR-C2, G6.) `LivenessOracle` is
replaced by an ownership verdict computed per pass from three sources, read in this order after
the object listing: this instance's live tenures, read from its tenure book (`ClaimEpochBook`);
the object's stamp; one `listOpen` made by the pass itself, and only when a listed `tracked`
object that is not a probe carries no epoch of a live tenure of this instance — another
instance's, or a leftover of this one. An object is this instance's own while the book holds, for
the object's task, the epoch the object is stamped with; the task is matched through the task
label the way the claim-based verdict matches it today. The table is ADR 0021's ("What the sweep may
judge"), read top down, the first matching row deciding: the task's state (awaiting a human,
under repair) is asked before the stamp, so this instance's own kept box of a task that awaits a
human is not aged either. The objects of such a task are neither aged nor disposed while it
waits; a container of theirs still running under no live tenure is stopped, since nobody runs a task
that waits. `CachedOpenTaskListing`, `OpenTaskListingSink`, the reaper's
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
*Amended 2026-11-29 (review of D11–D18):* the first wording made the listing only for a foreign
stamp and judged this instance's leftover unowned with no listing. The owner releases a box from
its live set when it keeps it at a park, so the kept box of an escalated task was exactly that
leftover, and it would have aged out after seven days while the task waited (against NFR-R5 and
U5). The cost: one listing per pass while any kept or leftover tracked object exists — what the
reaper's listing costs today — and none when every object is in the live set. The scenario "Kept
environment survives the human turnaround" keeps its WHEN; its THEN now says the environment is
untouched because it is not judged, where it said "reported kept-under-threshold": the promise
(it survives) is kept and widened, the verdict's name changes.
*Amended 2026-11-30 (decision review after the task 3.2 escalation, issue #134):* the first
wording kept a daemon live set (`LiveBoxes`): box names each writer reserved before it created
and released after a keep or a dispose, read by the sweep as row 2. The escalation named two
gaps, and the audit that followed showed them to be one cause — ownership was a second record,
released by hand on each way a run ends and keyed by names:
- *Release on every exit.* Eight exits release nothing, verified in code: an exception out of
  the engine (`TakeContainerEngineExecution.java:141`, no `try`/`finally`) or out of the branch
  creation (`TakeContainerFreshClaim.java:120`); a revocation
  (`TakeContainerEngineExecution.java:143-150`); a park or release of the resume's law binding after `ContainerResumePreparation.prepare`
  created the first box (`TakeContainerResumeRunner.java:83-94`); a failed `recordAborted`
  before the keep; an exception in `CheckDispatch`, `ProgramCheckBinding` or `AgentCheckBinding`
  between a check box's creation and its guarded release. The keep released only the names a
  Docker listing returned (`KeptBox.listed` answers an empty list when the listing fails). Under
  row 2 each such name protects a running box for the daemon's life, even for a parked task.
- *Names cannot express every object.* The seed helper runs `docker run --rm` with no name
  (`DockerSeedCloneCommand.java:154`), so a clone that outlives the minimum age (a full-history
  clone over the file protocol, bounded only by the five-minute Docker command timeout) reaches
  row 8 and is disposed mid-creation. The salvage helper was safe only while the matcher
  remembered its prefix.
The tenure book is the lease both lacked: its epoch is issued at the claim, before the first
object exists; every tracked object already carries it (D14; a creation without it is refused);
and it ends at one place every claim-holding path passes, the `finally` of
`TakeClaimAndWork.dispatchAfterClaim`, or earlier through `EpochRecordingTracker` on a release or
a lost claim. A run that ends with no keep and no dispose therefore leaves what a killed process
leaves, and D9's existing recovery owner, the sweep, converges it on its next pass. The book is
one bean per process, read by every slot and the sweep thread.
The cost is the grain. An object a live tenure leaves behind — a dispose that failed between two
attempts — stays owned until the tenure ends, then is judged like any leftover; it holds disk,
never reuse (a box is never entered again). A run that ends unsettled leaves its box running up
to one sweep interval, where a per-exit keep would stop it at once. Pickup condition for a finer
grain: the dispose failure's WARN is seen within a live tenure in practice; the grain then comes
from a box-suffix label compared beside the epoch, never from a list of names.
*Alternative zero (this amendment's):* no ownership record of this instance at all — each own
object judged by the tracker listing like another instance's (row 9). It costs a listing on every
pass that sees any object and asks the tracker what the process itself knows.
*Rejected:* releasing every name at the tenure's end, beside the set (the escalation's option A)
— a second record with the same lifetime as the book, still keyed by names; keeping or disposing
the box in a `finally` on every exit (option B) — the per-exit model that produced the eight
gaps; naming the seed helper by the box's suffix — needed only by a name-keyed record.
*Alternative zero:* no sweep — every box of a dead instance runs until the operator finds it.
*Alternatives rejected:* ADR 0021 (a fresher remembered listing); the sweep compares the claim's
timestamp with the TTL itself — a second judge of staleness on another clock.

**D16 — The claim-loss record is keyed by tenure.** (FR13.) `ClaimLossFlag` keys by task and claim
epoch: `claimLost(TaskRef ref, String reason)`, `isLost(TaskRef ref)` and `reason(TaskRef ref)`
gain the `ClaimEpoch` of the tenure the caller holds, so a later tenure of the same task reads
nothing a former one wrote. A run reads its epoch from its tenure book (`ClaimEpochBook`, the
epoch's one owner — the `ClaimTenure` record keeps carrying no epoch). The heartbeat is not a
run: one thread beats every held claim and knows a `TaskRef` only
(`InstanceHeartbeat.tick` → `ClaimLostSink.claimLost(TaskRef ref)`), and the book replaces a
task's epoch at the next claim. So the epoch a beat writes under is captured once, when the claim
is registered for beating (`ClaimBeat.register`, called from `TakeClaimAndWork` after the claim
is issued), kept with the held claim, and passed to `claimLost(ref, epoch)`; a late answer of a
former tenure's beat is then written under the former epoch, whatever the book holds by that
time. The `unconfirmed` mark stays keyed by task: it is cleared by the next confirmed beat or the
boundary's own re-check, so it carries nothing from one tenure into the next.
*Amended 2026-11-29 (review of D11–D18):* the first wording had every writer read the book at
the moment of its write, which is the order dependence the rejected alternative below names.
*Rationale:* an observation is kept with the generation it was made for.
*Alternative rejected:* clear the flag when a claim is issued — a second writer, and the order of
the clear and a late beat's write decides the outcome.

**D17 — Too little free space is a daemon condition.** (FR14, FR15, G7; ADR 0019.) A new
`DaemonConditionKind.RUNTIME_DISK` joins `CONTAINER_RUNTIME` and `IMAGE_CONTRACT`: its truth
belongs to the host, so by the ADR's level rule it holds the feed and parks no task. The probe is
a one-shot container of the sandbox image (role `probe`, D14) with no network, reporting the free
bytes and inodes of an anonymous volume mounted for it, which carries the probe's labels and is
removed with the container by `--rm` (`df` on the mount; 0.15 s measured; the labelled anonymous
volume and its removal measured 2026-11-29). It is asked before every box is created — the round
box, the verification box, a judge or `program` request's box — and by the condition's own
recovery probe. Before raising the condition the daemon disposes its own unowned leftovers
through the sweep's matrix. Thresholds are host-level settings with defaults of 10 % of bytes and
5 % of inodes free.
An unmet probe is the typed operator-precondition refusal the other conditions throw at the first
box (`OperatorPreconditionRefusals`), wherever in the run it is met: the round and check sources
rethrow it and never wrap it as a round's or a check's infrastructure failure
(`SandboxCheckEnvironmentSource.materialized` wraps every other creation failure into
`CheckEnvironmentUnavailableException`). The run then ends as the existing
`TakeResult.OperatorPreconditionUnmet`: `serve` raises the condition and returns the task, `take`
exits 8, `run` exits as for the other conditions. Met in mid-run — before the verification box of
a round already registered — it freezes the shape "round not closed" with the round box kept
(D13), and the next pickup re-verifies from the attempt commit; no new shape, no attempt burned,
no escalation.
When a round ends with a failed result — its executor's result failed in any class, or a check of
its chain answered other than a pass — the engine asks the probe once, before the round is
recorded. Under the thresholds the failure is no result at all: the engine throws the same typed
refusal with that reading, nothing is recorded, no attempt is burned, and the run ends as above
(amended 2026-12-04, below).
*Amended 2026-11-29 (review of D11–D18):* the first wording left the mid-run case and the two
other commands unsaid, and named neither the probe's volume nor who removes it.
*Amended 2026-12-02 (premise audit after the task 4.2c blocker):* "the round and check sources
rethrow it" is not enough. The engine turns every `RuntimeException` of a round's open and of a
check into a failed result of the infrastructure class (`RoundExecution.java:115`,
`VerifyOrchestrator.java:165`; `AgentCheckBinding.java:109` does the same one layer out), so a
refusal thrown inside them never reaches `ClaimedRunFailureDispatch`. The refusal is therefore
one exception type declared in `:domain`, beside the engine, which those catch sites rethrow by
type before they classify anything; `OperatorPreconditionRefusals.kindOf` gains its arm, and
stays the one classifier. The other five refusals keep their behaviour: met at the first box
they leave before the engine, and met later they are an infrastructure failure as today. The
probe's role interface, `RuntimeDiskProbe`, is declared in `:domain` for the same reason — the
engine asks it at the failure classification, and `:domain` does not depend on `:application`.
*Amended 2026-12-04 (task 5.2 blocker): a failure under the condition ends the run; it is not
reclassified.* The first wording made it an infrastructure failure and relied on "the retry that
the infrastructure class already gets". No such retry exists: `ExecutorOutcomeClassifier.java:109-110`
maps the class to an escalation, a check's becomes `Verdict.CannotVerify`, which
`StageAttemptLoop.java:167` escalates, and `TakeOutcomeMapper.java:102-103` parks both for a human
— the outcome FR14 forbids ("no task is parked"). The gate therefore sits where a round's outcome
becomes a record, the one place it does (`StageAttemptLoop.java:105-131`: the two `journal.commit`
calls and the unrecorded arm), and throws the refusal instead of recording. What the next pickup
sees is a shape it already recovers, the one a kill between a round's close and its state commit
leaves: a register naming a verifiable snapshot is re-verified (`SnapshotTipCheck.java:108-112`,
the shape of the mid-run case above); a register naming an unverified snapshot, or a round that
never closed, yields no pending verification (`SnapshotTipCheck.java:128`,
`PendingVerification.java:88`) and the round is driven again under the same attempt number after
the ordinary salvage. So no kill window and no shape is added. The gate only reads: the reading
taken right after the failure is the evidence, and reclaiming afterwards would not make the result
trustworthy; the leftovers go at the next box creation (`BoxHeadroom`) or by the sweep, whose loop
no condition holds (`SandboxLifecycleTick.java:67`). Nothing is retried inside the run: `serve`
holds the feed on the condition, `take` exits 8. A probe that cannot be read leaves the result its
class and says so in one WARN line. Host mode has no runtime and takes a probe that always reads
sufficient, a Local Default in `:domain`. *Cost:* one probe (0.15 s) per failed round; a refused
round's executor work is spent again and its usage is not recorded, as after a kill at that point.
*Alternative rejected:* build the task literally — every task that met a full disk in mid-run is
parked for a human. *Alternative rejected:* give the infrastructure class a retry in the engine —
a retry policy for every infrastructure failure of every executor, which this change does not own;
and a retry on a full disk meets the probe before its box and ends the run the same way. Pickup:
the change that gives the infrastructure class its retry. *Precedent:* a Kubernetes Job's pod
failure policy ignores a pod failed by a node disruption — it is not counted against the retry
limit and the pod is created again.
*Rationale:* the class is decided by the state of the medium, not by
reading the tool's output for `ENOSPC`. *Alternative zero:* no probe — a full disk reads as red
tests and escalates a correct task (the reference project, 2026-10-28). *Alternative rejected:*
parse the check's output — every tool words it differently, and the gnome writes that output.

**D18 — Single-owner mechanisms added by D11–D17, D19 and D20.**

| Owner | Value (type) | Requires | Consumers | Old way removed | Enforced by |
|---|---|---|---|---|---|
| Box creation (`ContainerTaskExecutionEnvironment.materialize`) | `BoxName` (task key, role, suffix minted once) | the container runtime | the nine files calling the name functions today: `ContainerTaskExecutionEnvironment`, `ContainerMaterializer`, `DockerCommands`, `DockerSeedCloneCommand`, `GuardCommands`, `EgressGuard`, `SelfCheckedEnvironment`, `ContainerEnvironmentKeeper`, `ContainerEnvironmentDisposal` | `containerName(String)`, `volumeName(String)`, `networkName(String)`, `guardName(String)` over a bare key — signatures changed; `ContainerMaterializer.reattach` and the seed script's reuse branch deleted | the parameter type; architecture spec `BoxReentryBoundarySpec` in `:bootstrap`: no `inspect`-by-computed-name before a create, no `reattach(`, scan asserted to reach `sandbox/docker/src/main` |
| Old-box read (`KeptBox`) | `KeptBox` (found by stamp; stop, salvage through a helper, guard denials, dispose) | the container runtime | `ContainerEnvironments.stopKeeping()` and `disposeExisting()` with their caller `ContainerRunTermination`; the container resume path (`ContainerResumePreparation`, `NoSalvageOverVerification`, `ContainerResumeMechanics`), which today salvages through a reattached environment (`ContainerRunSupport.salvageLeftovers`, `discardLeftovers`); `GuardDenialReads`; `SelfCheckedEnvironment`'s keep of a rejected box | every reach of a box by its computed key: `ContainerEnvironmentKeeper.stopKeeping(String environmentKey)`, `ContainerEnvironmentDisposal.dispose(String environmentKey)` keyed by task, the resume's `materialize` of an existing name and its `EnvironmentSalvage` over the leased environment — the task's sweep is `grep -rn "stopKeeping(\|disposeExisting(\|\.materialize(\|new EnvironmentSalvage(" --include='*.java'` over `application`, `bootstrap`, `adapters`, `sandbox`, each hit routed or listed | the type has no `exec`; `BoxReentryBoundarySpec` allowlists its constructors |
| Round record after the stop (`EnvironmentAttemptPersistence`, D19) | the state commit and a check's pending commit, built from objects in the factory clone | the round's last registered commit | `AttemptJournal` through the `AttemptPersistence` port (`persist`, `persistPending`); the host's pending commit, which shares the check's-entry implementation | `EnvironmentAttemptPersistence.commitInBox` with its `putFile`s and harvest; `HarvestedStateCommitCheck.verify` and the state admission rule, which judged a commit the box made; `InBoxPendingCommit` for a check's entry (it stays for a round's own pending commit, made while the box runs) | architecture spec `StoppedBoxWriteBoundarySpec` in `:bootstrap`: `EnvironmentAttemptPersistence` holds no `TaskExecutionEnvironment` write (`putFile(`, `exec(`, `harvest(`) outside `InBoxPendingCommit`, scan asserted to reach the file; a spec on a real daemon: the state commit lands while the round box is stopped |
| Process instance id (the `InstanceId` bean, read through `ProjectScope.instanceId()`) | `InstanceId`, one per process | the registered clone's project; `factory.instance-name` | the claim and every tracker marker (`ServeCommand`, `TakeCommand` → `BoundTracker`, `TakeOrder`); the read-only trackers of `ServeDashboard`, `DashboardCommand`, `BoardCommand`; `RunOwnership` in `ContainerRunSupportFactory.create`; `TrackedImageReadiness.ownership()`; `BoxOwnership` ("this instance") in the sweep tick and the start-up pass | `ProjectScope.mintInstanceId()` — deleted; its five callers routed | architecture spec `InstanceIdOwnerBoundarySpec` in `:bootstrap`: `InstanceId.generate(` in one production file besides the type, scan asserted to reach `application`, `bootstrap`, `adapters` and `sandbox` `src/main`; identity: `LabelStampIdentitySpec` asserts the instance label equals the id the claim was issued under |
| Ownership stamp (`FactoryDockerLabels`) | `BoxStamp`, extending `ObjectOwnership`: role, instance, claim epoch (decision fields); served round or commit (descriptive, tasks 4.1 and 4.2) — built only by `RunOwnership.stampFor(role)` or, for a probe asked for no task, from role and instance | the process instance id; for a `tracked` object the tenure book's epoch for the task | every creation command: container, volume, network, guard, seed helper, salvage helper, and the two probes (`BoxGitFloor.versionProbe`, the free-space probe); the sweep's classification; the ledger's verdict line | role derived from the name in `ObjectRoleClassifier`; the bare `projectId` parameter of `ContainerEnvironmentFactory.forTask` and the `ObjectOwnership` assembled in `ContainerEnvironments` and `TrackedImageReadiness` | `ownershipLabelArgs` takes the stamp, so an object cannot be created without it; a `tracked` stamp has no constructor without an epoch; `LabelStampIdentitySpec` on a real daemon: the labels of all four objects equal the stamp the owner holds |
| Ownership verdict (`BoxOwnership`, replacing `LivenessOracle`) | `OwnershipVerdict` per listed object | the tenure book's live tenures, read after the object listing; a tracker listing when a tracked object that is no probe carries no epoch of a live tenure of this instance | `SandboxLifecycleTick`; `TakeCommand`'s start-up pass. The `run` pass (`ContainerRunTermination`) judges `manual` objects by age and keeps passing no ownership verdict | `CachedOpenTaskListing`, `OpenTaskListingSink`, `StalenessMemory.staleRefs()`, `LivenessOracle` — deleted | `SweepOwnershipBoundarySpec`: no file outside the owner reads the tenure book and a listing for a sweep; grep gate: `staleRefs(` → no hit; race spec `SweepOwnershipRaceSpec` on virtual time: a task claimed at every offset between two passes keeps its box |
| Live tenures (`ClaimEpochBook`, its read side for the sweep) | the (task, `ClaimEpoch`) pairs of this instance's live tenures | the claim (`EpochRecordingTracker` issues), the tenure's end (`TakeClaimAndWork.dispatchAfterClaim`'s `finally`, and a release or a lost claim through `EpochRecordingTracker`) | `RunOwnership` at each creation; `BoxOwnership` | `LiveBoxes` with its reserve and release calls in its six writers, `LiveBoxesWriterBoundarySpec`, `LiveBoxOrderSpec` — deleted (D15 as amended) | the book's writers stay the two above, pinned by a boundary spec; `TenureOrderSpec` on real threads: a pass that lists between the claim and the first creation never judges the object, and a pass after the tenure's end judges every object of it unowned |
| Claim-loss record (`ClaimLossFlag`) | keyed by task and `ClaimEpoch` | a run: its tenure book; the beat and the shutdown: the epoch captured with the held claim at `ClaimBeat.register` | the writers `InstanceHeartbeat` through `ClaimLostSink` (the beat's write) and `ServeShutdown`; the registration `TakeClaimAndWork` → `ClaimBeat.register` → `HeldClaims`; the readers `TakeHeartbeat`, `ClaimBoundaryCheck`, `RevocationCheckingAttemptPersistence`, `TakeBatch`, `TakeEngineExecution`, `TakeContainerEngineExecution` | the `TaskRef`-keyed methods `claimLost`, `isLost`, `reason` — signatures changed; the `unconfirmed` methods stay keyed by task (D16) | the parameter type; spec: lost, re-claimed by the same instance, the first round boundary passes; spec: a beat's answer for the former tenure arriving after the re-claim is recorded under the former epoch |
| Salvage import (one class in `adapters/git`, named in task 4.2b; D21) | the salvage commit on the branch: the three-way merge of a box's `HEAD` onto the branch tip, authored by the factory, its trailer naming that `HEAD`, the closing commit over whatever range stood above the register (D22) | the box's `HEAD` in the task's quarantine; the tip and the register as one reading of `FactoryRegisterRead.at` (D22); the tenure book's epoch | `EnvironmentSalvage.salvageHarvested`, the one caller, for both of its environments: the salvage helper of a resume (`ContainerRunSupport.salvageLeftovers`) and the run's live box on a revocation (`ContainerRunSupport.salvage()`) | `HarvestAdmission.admit` under `AdmissionRule.salvage()` and the rule itself; the "nothing left, so nothing owed" early return of `EnvironmentSalvage`, replaced by the read of the box's `HEAD` against the branch | `AdmissionRule.salvage` no longer exists; architecture spec in `:bootstrap` (`SalvageImportBoundarySpec`): `merge-tree` is spelled in one production file, and `EnvironmentSalvage` names no `HarvestAdmission`; identity spec on a real bare origin and a real daemon: `ContainerModeResumeE2ESpec` ("kept box salvaged through a helper"), whose salvage commit's only parent is the branch tip it found, which the register names there; the parameter type: the landing takes the pair reading and its `JudgedRange`, never a commit id as text (D22, D23, D26, task 4.2c); race spec on real threads: `SalvageImportRaceSpec`, two imports of one box's `HEAD`, one lands and the other owes nothing |
| Free-space probe (`RuntimeDiskProbe`) | `DiskHeadroom` (free bytes, free inodes, thresholds) | the container runtime | every box creation (round, verification, judge, `program` request); the daemon condition's recovery probe; the failed-round gate of the attempt loop, before a round is recorded (D17 as amended 2026-12-04) | none (new) | role interface in `:domain` (the engine asks it; D17 as amended), faked in specs; grep gate: the `df` argv in one file |
| The pair's writes (`FactoryRegister`, D23) | a move of the task branch, of its register, or of both, in one ref transaction naming both expected values | a `RegisterReading` (tip, registered commit, relation) from one `FactoryRegisterRead.at`; for a move of the register, a `JudgedRange` made for that reading (D26) | `HarvestAdmission.move` (closing and mid-round); `SalvageImport`; `RegisteredCommitWrite.land` (`EnvironmentAttemptPersistence`, `HostPendingCommit`); `TaskLifecycleCommitWriter.build` with its callers in `GitObjectsTaskRepository` and `GitObjectsTerminalCommits`; `WorktreeClosingCommit.close` with its four host callers; `ReplicaPairReconciler` (`adopt`, `follow`); `TaskBranchAdoption` (`createHead`) | a register written with no expected value (`FactoryRegister.close`, `adopt`, `CommitBuilder.transaction`); `CommitBuilder.advanceRef` without `alongside`; `RegisteredCommitWrite.landTree`; a landing that takes a commit id as text | the parameter types: no method moves a register without a reading and a `JudgedRange`, and `CommitRequest` has no form without `alongside`; architecture spec `BranchAloneWriteBoundarySpec` in `:bootstrap`: `new RefTransaction(` in one production file, and one production caller each of `advance`, `adopt` and `createHead`, scan asserted to reach them; race spec on real threads `PairWriteRaceSpec`: two closing writers of one pair, one lands and the other reads the pair again |
| Origin's observation (`TouchpointFetch`, D24) | `OriginObservation`: unobserved, or the tip and the register one advertisement of origin landed, the register absent only as origin answered | the touchpoint fetch's own result | `ReplicaPairReconciler.reconcile` and `FactoryRegister.adopt`; `TaskBranchLocator` with `BranchLocation.RemoteTracking`; `TaskBranchAdoption.create`; the take disposition over an `Unregistered` branch | every read of a tracking name that decides a write: `FactoryRegister.originRegister`, `ReplicaPairReconciler.tipOf` of the two tracking names, `TaskBranchAdoption.create`'s `rev-parse` of the tracking ref, `TaskBranchLocator.fallBack` answering a present ref after a failed fetch — the task's sweep is `grep -rn "trackingName()\|TaskBranchRefs.tracking(" --include='*.java' adapters/git/src/main`, each hit routed through the observation or listed as a display-only read | the parameter type: `adopt` and `create` take the observation, not a ref name; architecture spec `OriginObservationBoundarySpec` in `:bootstrap`: the two tracking names are resolved in the files the sweep allowlists, each with its reason, scan asserted reached; spec on a real bare origin: a tracking branch moved by a plain fetch and a failed touchpoint fetch move neither the branch nor the register |
| The task's push (`ClosingPush`, D25) | one atomic push of the branch and the register, both unforced | origin | the closing pushes (`BestEffortClosingPush`, `OriginReconciliation`, `ParkDeliveryFence`, `FirstPush`, `LifecyclePush`, `RemoteAttemptDelivery`); the mid-round pushes (`HarvestAdmission.pushAdmitted`; `BestEffortPush` from `MidRoundPushListener` and `GitAttemptPersistence`) | `GitPush.branchOnly` and `RefspecPush` — deleted | `GitPush` has one push form, so a branch cannot be pushed without its register; identity spec on a real bare origin, `PushedPairIdentitySpec`: after a lost closing push and a mid-round push, origin's register names the closing commit origin's branch contains, for both media |
| The foreign range (`BranchShapeClassifier`, D28; the admission of D27) | the shape `ForeignRange(register, tip)`; the park of a pickup that meets it; the admission commit that closes it, landed with the register | the tip's relation, carrying both commit ids, and the registered envelope (`Parked`, `AwaitingApproval`), both already classifier inputs, read after the pickup's reconcile; for the admission a `JudgedRange` made by the real inspection in both modes | the gate after the reconcile in the three resume bootstraps (D28 rule 2), whose exception the quarantine arm and `RunExitCodeMapper` take; `gnomish admit`; `ReplicaPairReconciler` (the container clone follows origin back); every reader of the shape — `status`, the janitor's branch pass, `BranchShapeDiagnosis`, `BranchRepairLog` | a lifecycle commit that closes a range above a parked register (`GitObjectsTaskRepository.java:189,225,251` reached with such a pair); a resume-time boundary violation sent to the crash arm | the sealed set: a reader cannot ignore the thirteenth shape, and `BranchShapeOwnerSpec` and `BranchShapeSpec` count it; architecture spec in `:bootstrap`: every production file that spells `reconcileRemote(` with the resume-start touchpoint calls the gate, scan asserted to reach the three; the pickup never reaches a lifecycle writer with it (spec on a real bare origin: an unadmitted push parks the task with neither ref moved and no abort recorded, an admitted one passes the resume); the admission holds no way to write but D23's owner; race spec on real threads: an admission beside a `take` of the same task, one lands and the other acts on the pair it reads again |
| The judgement of a range (`GnomeRangeInspection`, D26) | `JudgedRange`: the reading it was made for, and that `register..tip` passed the gnome range rule, is empty, or was refused (the `Aborted` outcome's form) | a `RegisterReading` | every caller of the pair's register moves (the first row above); the host callers through `JudgedRange.hostUndefended` | a register moved over a range nobody inspected: the lifecycle commits, the salvage's landing, `adopt`'s import | the type has no public constructor outside the inspection; architecture spec `HostUndefendedRangeBoundarySpec` in `:bootstrap`: `hostUndefended(` is spelled only in the host files it allowlists, each with its reason, scan asserted reached; spec on a real bare origin: a foreign commit pushed to origin's task branch is refused by the first closing commit of the resume, with neither ref moved |

Identity specs named above run on the real medium: `LabelStampIdentitySpec` (Docker), and the
kill-point features of `BoxLifecycleKillPointSpec`, which kill after each step of the
sequences of D9 (every row of its table), run the pickup, and assert the state, the convergence and a no-op second pass.

**D19 — After a round's closing harvest nothing is written into its box.** (FR8, G5; added
2026-11-29 by the review of D11–D18.) D13 stops the round box before the checks, and the state
commit is written after them, through that box (Context). So in container mode the round's
record is built where the host already builds its pending commit and every task-lifecycle commit
is built: from objects in the factory clone.
- *The state commit:* `state.json` and the round's trace become blobs; the tree is the round's
  last registered commit's with those two paths replaced; the only parent is that commit; the
  branch and the factory register move to it in one ref transaction under a compare-and-swap on
  the registered commit (`CommitRequest.alongside`, as `HostPendingCommit` and
  `GitObjectsTerminalCommits` do). The round's snapshot is still judged by the admission first.
- *A check's pending commit* (a check that answered `pending` during the verification): the same
  way, by the implementation the host already has, opened over the factory clone's `.git`.
- *A round's own pending commit* stays in the box (`InBoxPendingCommit`): a round that went
  pending is still open, its box runs, and the box's `HEAD` must follow so that the round's
  closing snapshot descends from the register.
- *The denial position* the state file records is the in-memory read position of the round box's
  environment object; the guard's log is read from the host (`docker logs`), so it needs no
  running box.
The next attempt never needed the state commit in the box: its box is created from the branch
tip. *Alternative zero:* no record after the checks — the verdict is then nowhere durable.
*Alternative rejected:* stop the round box after the state commit — the gnome's leftover
processes then live through the checks and through a pending check's polls, outside any round's
time bound, and the factory commits in a working copy a live process is writing.
*Alternative rejected:* start the stopped box for the write — re-entry, the thing D12 makes
unconstructible. *Alternative rejected:* build a round's own pending commit from objects too —
the running box's `HEAD` cannot follow a commit made outside it, and its closing snapshot would
be a sibling of the register.

**D20 — An old box is salvaged through a helper over its volume.** (FR9, NFR-R4; added 2026-11-29
by the review of D11–D18.) The salvage commits an interrupted round's leftovers in the working
copy and harvests the commit, both by `docker exec` into the running box (Context); D12 forbids
starting a kept box. So the resume reaches the old box's work through a **salvage helper**: a
container created from the sandbox image over the kept box's volume, with no network, as the task
user, stamped with the role `salvage helper` and the present owner's instance and epoch, so the
live tenure owns it (D15). The unchanged salvage script and the harvest's fetch run in it; then
the helper and the old box are disposed. Measured 2026-11-29 on the Docker runtime the factory
targets: a container over the volume of a stopped container commits its leftovers and serves
the fetch, holds no process of the stopped one, and leaves it stopped.
The resume's sequence for every object of the task that the present tenure did not create, found
by stamp: a container still running is stopped first (the present owner holds the claim, so
nobody else may run it); a round box's volume, with or without its container, is salvaged
through the helper; then everything is disposed. `--discard-work` skips the helper. A box whose
round was closed (it waited for a verdict) usually has nothing left to commit, and the script's
"nothing left" exit is then its answer — but not always: a process the round left may write
between the snapshot and the stop, and a round that was discarded was never snapshotted. Such a
box stands on a commit the branch has moved past, since the round's record and every lifecycle
commit are built in the factory clone (D19). How its work reaches the branch is D21 (amended
2026-11-30 by the decision review of the task 4.2a blocker, issue #134: as first written, this
decision harvested the helper's commit and admitted it by ancestry, which the admission refuses
for every box behind the register).
*Rationale:* the helper's image layer is clean — only the volume is the gnome's — which is
stricter than today's salvage inside the box the gnome ran in; and one path serves a stopped
box, a still-running orphan and a volume whose container is gone, the three cases the reattach
used to cover. *Alternative zero:* no salvage — an interrupted round's uncommitted tail is lost
on every takeover, against the `git-task-persistence` requirement "Salvage of interrupted
rounds". *Alternative rejected:* start the kept box to salvage — re-entry (D12), in a container
layer the gnome wrote. *Alternative rejected:* read the volume from the host — the runtime's
storage is not a host path on Docker Desktop.

**D21 — A box proposes content; the factory writes the salvage commit.** (FR17, NFR-R6; added
2026-11-30 by the decision review of the task 4.2a blocker, issue #134.) Context: driven by FR9
and FR17 from the proposal. D19 took the round's record out of the box, so a kept box's `HEAD` is
the round's snapshot while the branch and the register stand on the state commit above it. The
salvage (D20) still committed on that `HEAD` and submitted the commit to the harvest admission,
which requires descent from the branch tip (`HarvestAdmission.admit`) and refused it as a history
rewrite: `ContainerModeResumeE2ESpec`, "kept box salvaged through a helper", fails on the branch,
and the resume cannot proceed. The class is a box whose commit is expected to become branch
history although the factory writes that history too. Its instances: the resume's salvage through
a helper; the revocation salvage in the run's own live box (`ContainerRunSupport.salvage()`); and
a return without a reply, where `TakeDecisionResume.resumeReturned` lands the resumed write from
objects before the salvage runs, over a box whose round `SandboxRound.discard` may have left
unsnapshotted (read in code, not reproduced; task 4.2b verifies it first). Safe by construction:
the round's own snapshot and pending commit (`InBoxSnapshot`, `InBoxPendingCommit`), which run
only in a running box whose `HEAD` is the register.

So the salvage is admitted by content, never by ancestry, on one path for every box:

1. The salvage script runs unchanged in the environment it is handed (a helper over a kept
   volume; the live box on a revocation) and the box's `HEAD` is harvested to the quarantine.
2. *What is owed* is read from that `HEAD` against the branch: contained in the branch, or named
   by the trailer of a commit already on it — nothing; otherwise the import below. The working
   copy's dirtiness decides nothing.
3. The box's *base* is the merge base of its `HEAD` and the branch tip. The gnome range
   `base..HEAD` is judged by the one `GnomeRangeInspection` for path ownership only; a range that
   changed a factory-owned path is the existing boundary violation. A tip above the register is
   judged too, whole, before anything lands (D22).
4. The factory clone merges with no working copy and no index
   (`git merge-tree --write-tree --merge-base <base> <tip> <HEAD>`). The result's
   factory-owned paths must equal the tip's.
5. The factory authors the salvage commit: that tree, the tip its only parent, the salvage
   subject stamped with the claim epoch, a trailer naming the box's `HEAD`; the branch and the
   register move to it in one ref transaction under a compare-and-swap on the tip. No commit
   object of the box enters the branch.

Steps 3–5 as first written named the register where they now name the tip (amended 2026-12-02
by the decision review of the task 4.2b blocker, issue #134). The two are one commit whenever
the round is closed, which is every state this decision's context lists. They differ after a
mid-round admission and a kill: the admission moves the branch alone (`FactoryRegister.advance`,
called from `HarvestAdmission.move`), so the tip stands above the register when the resume's
salvage runs. On the register the compare-and-swap could never succeed there, and the commit
would leave the admitted, already pushed commits out of the branch. Why the tip, and what the
register's move over that range then owes, is D22.
6. A merge that reports a conflict admits nothing: the box is **superseded** — the branch changed
   a path the box also changed, which only another box's round can have done. One WARN names the
   task, the box and the paths; the box is kept as evidence until the retention age (the
   operator's decision of 2026-11-30); the resume continues from the branch.

A box whose `HEAD` is the tip is the degenerate case: the merge yields the box's tree and
the result equals today's, so there is no branch "if the box is behind". The clause "the commit
at the top must be the salvage the factory asked for" of the salvage admission rule goes with the
rule: it guarded a box commit entering the branch, and none does.

Step sequence across processes (`lock-scope.md`, "Writers from different processes"): the
quarantine fetch and the merge write objects and take no lock; the ref transaction is the first
and only lock two writers share, and its compare-and-swap decides — the loser re-reads the
tip and the register and runs steps 2–5 again.

*Precedent:* Gerrit's "Cherry Pick" submit strategy (the server ignores the submitted parent
lineage and creates a new commit on the branch head; a conflict blocks the submit) and Jujutsu's
recovery of a stale workspace (the working copy's content is kept as a new commit, the log is not
rewound).
*Alternative zero:* no salvage of a box behind the register — the unsnapshotted work of a
discarded round is lost on a return without a reply, with no word; the duty "Salvage of
interrupted rounds" would have no carrier for it.
*Alternative rejected:* the box's tree with the factory-owned paths taken from the register (a
two-way overlay) — equal to the merge only while nothing but factory-owned paths changed between
the base and the register; after another box's round it reverts that round without a word.
*Alternative rejected:* bring the old box up to the branch before it commits — a write into a
box after its closing harvest, which D12 and D19 forbid.
*Alternative rejected:* let the admission accept a commit that descends from an ancestor of the
tip and merge it — the box stays an author of branch history, and its parents, identity and
message stay the gnome's to choose.
*Alternative deferred:* keep the factory's records out of the task branch, so no box ever falls
behind — it removes the class at its root and changes every reader of the branch (NG11).

**D22 — A factory commit stands on the tip; the register moves over a judged range.** (FR17,
FR18; added 2026-12-02 by the decision review of the task 4.2b blocker, issue #134.) Context:
driven by FR17 and FR18 from the proposal. The task branch is an append-only history with two
pointers: the tip, which is everything taken from the gnome, and the register, which is the
factory's latest closing commit and the only commit a reader trusts. `TipRelation` already names
their four relations, and a tip above the register is a legal one — "the open round's gnome
range, admitted or salvaged by the round-close owner" (`lifecycle/task-branch-contract`). D21 as
first written sent the salvage through `RegisteredCommitWrite`, whose contract is "the branch
stands on the register", and the implementation of task 4.2b met the blocker by passing the tip
in a parameter documented as the register. The class is a closing commit whose writer chooses
between the two pointers by a commit id passed as text.

The closing commits are of two kinds, by what they stand on:

- **On the registered commit**, with the branch required to be there: a round's state commit
  and the pending commits (`RegisteredCommitWrite.land`). They record; they admit nothing. A tip
  above the register refuses the write by design (`HostPendingCommit`: "a run that committed
  moved the branch"), and that refusal stays.
- **On the tip, over the range above the register**: the host round close, the closing
  admission of a snapshot, a lifecycle commit, and the salvage. The commit is appended where the
  history ends, and the register moves forward over the range to it.

Three rules follow, and the salvage import is brought under them:

1. *The parent is the tip, never the register.* Verified in code for the other three writers of
   the second kind (`WorktreeClosingCommit`; `HarvestAdmission.admit`, which requires descent
   from the tip; `GitObjectsTaskRepository`, which builds on the tip and reads the envelope at
   the register).
2. *Whoever admits gnome content judges the whole range above the register in the same step.*
   This is the standing requirement "every admission of gnome commits runs one inspection of the
   range above the register" (`git/git-task-persistence`). The salvage therefore judges
   `register..tip` as a gnome range through the one `GnomeRangeInspection` (its commit rules and
   its paths, the decisions subtree permitted) before it merges, besides `base..HEAD` of the box.
   A violation is the existing boundary violation. A lifecycle commit admits no gnome content of
   its own and owes the same judgement of the range it closes (D26; as first written this rule
   excused it, on the ground that only the admission puts a range above the register).
3. *The pair is read once and typed.* The salvage takes the tip and the register from one
   reading of `FactoryRegisterRead.at`, the existing owner of `TipRelation`, which also returns
   the tip it read. It lands on `AtRegister` and `AboveRegister`; on `Diverged` and `NoRegister`
   nothing lands and the failure names the pair — the branch classification quarantines such a
   branch before a resume, and the salvage does not depend on having been called after it. The
   landing takes that reading as its parameter: `RegisteredCommitWrite.landTree` goes, and
   `RegisteredCommitWrite` is again what its javadoc says.

What keeps a range above the register a judged one is no longer a statement about who writes
the branch. *Amended 2026-12-02 (decision review of the task 4.2c blocker, issue #134):* as
first written this decision said that in the factory clone of a sandboxed task the mid-round
admission is the one writer that moves the task branch without its register, enforced by a
source scan, and that a register needs no expected value of its own because every transaction
that moves it shares the branch's compare-and-swap. Task 4.2c and the audit that followed found
both false in code:

- `FactoryRegister.adopt` (`FactoryRegister.java:93-110`, from `ReplicaPairReconciler.java:233`)
  moves the branch alone when the clone holds no fetched copy of origin's register, and
  `FactoryRegister.createHead` (`:151-156`, from `TaskBranchAdoption.java:73`) creates the head
  at whatever tracking tip the clone holds; the next lifecycle commit
  (`TaskLifecycleCommitWriter.java:249`) then moves the register over that range unjudged.
- `adopt` writes the fetched copy of origin's register with no expected value and no forward
  check (`FactoryRegister.java:104`), and the fetch whose copy it reads is not asked whether it
  succeeded (`ReplicaPairReconciler.java:116-123`), so a stale copy rolls the register back.
- The factory's own mid-round push carries the branch alone (`GitPush.branchOnly`, from
  `HarvestAdmission.java:119` and `BestEffortPush`), so after a lost closing push it delivers a
  closing commit without its register, and the next instance reads a factory commit as part of
  a gnome range (`GnomeRangeInspection.java:118-121`).

The rules 1–3 above stand. What they rest on is replaced by four mechanisms, each with one
owner: the pair is written through one owner under both expected values and a forward rule
(D23); origin's pair is acted on only as this touchpoint observed it (D24); every push carries
the pair (D25); and whoever moves the register over a range holds the proof that the range was
judged (D26). Rule 2's last sentence, which excused a lifecycle commit from the judgement, is
rewritten above: every closing commit over a non-empty range owes it.

Step sequence across processes: unchanged from D21 — objects first, the ref transaction the
first and only shared lock, the loser reads the pair again.

*Precedent:* Raft's Leader Append-Only property with a monotonic commit index, and its rule that
an inherited tail is committed only under an entry the current authority wrote on top of it;
ARIES, whose recovery appends its own records at the log's end and never rewinds to the
checkpoint; Kafka's KIP-101, which stopped truncating to the lagging pointer because it lost
accepted records; Gerrit's Cherry Pick submit (a new commit on the current head of the target);
gittuf, which verifies every commit between the trusted state and a new entry.
*Alternative zero:* no branch move mid-round, the admitted commits held under another ref until
the round closes — the tip would never stand above the register in a box's clone and D21 would
hold as first written. It removes the promise "mid-round tip movement in a box is pushed"
(`git/git-task-persistence`), whose carrier is the branch an operator and a second instance
read; and the host medium keeps the state regardless, since the gnome commits on the branch
there, so the model would keep the relation and the two media would differ in it.
*Alternative rejected:* move the register at a mid-round admission — the register would name a
commit the gnome authored, and every reader takes the snapshot subject and the envelope from the
registered commit.
*Alternative rejected:* the tip as parent with D21's text amended and nothing else — it leaves
the range above the register unjudged at the moment the register moves over it, a salvage that
never reads the register and so lands on a diverged pair, and a parameter that accepts either
pointer.
*Deferred:* `FactoryRegisterRead.at` reads the tip and the register in two git processes, so a
closing commit landing between them reads as `Diverged`. The salvage's retry reads again, so it
is not exposed; the readers of the branch classification are, and they are outside this change
(NG12).

**D23 — The pair has one owner, and the register moves forward under its own expected value.**
(FR18, FR19; added 2026-12-02 by the decision review of the task 4.2c blocker, issue #134.)
Context: driven by FR18 and FR19 from the proposal. `FactoryRegister` is already the one file
that builds a ref transaction over a task branch (`new RefTransaction(` has no other production
site); what it lacks is a rule every one of its writes obeys. Three rules, stated once there:

1. *A write takes the pair as it was read.* Every method that moves the register takes a
   `RegisterReading` — the tip, the registered commit and their `TipRelation`, one reading of
   `FactoryRegisterRead.at` (D22 rule 3) — and its transaction names both expected values: the
   branch at the reading's tip and the register at the reading's registered commit, or "must
   not exist" for the first closing commit of a branch. `FactoryRegister.close` and
   `CommitRequest.alongside` gain the register's expected value; `follow` has both today.
2. *The register moves forward.* The new value descends from the old one. The owner derives
   this from the reading — a closing commit's parent is the tip, and the write is refused
   unless the relation is `AtRegister` or `AboveRegister` — so no extra git call is spent on
   it. One named exception: the discard of a diverged local line under a tenure (FR8 of
   `harden-task-branch-contract`), where the register is set to origin's observed one (D24)
   and the event `REPLICA_LOCAL_BRANCH_DISCARDED` names both values.
3. *No raw form is left.* `CommitRequest` always names the ref moved alongside:
   `CommitBuilder.advanceRef`'s arm without it (`CommitBuilder.java:133-141`) has no production
   caller and is deleted, and `RegisteredCommitWrite.landTree` goes as D22 says.

The branch still moves alone in exactly two places, both named by what they are: the mid-round
admission (`advance`, which judges the range in the same step) and the creation of an absent
head (`createHead`, which creates and moves nothing above a register). The architecture spec
`BranchAloneWriteBoundarySpec` in `:bootstrap` keeps its name and changes its subject: it pins
the callers of those two methods and of `adopt` (one production file each) and asserts that
`FactoryRegister.java` is the only file spelling `new RefTransaction(`; the rule itself is held
by the parameter types, not by the scan.
Step sequence across processes: unchanged — objects first, one ref transaction as the first and
only shared lock. The second expected value narrows who wins, never who waits: a loser reads
the pair again.
*Alternative zero:* no stored register — trust derived from the history (signed closing
commits, or the factory's records on a ref of their own). It removes the pair and with it this
decision; it is NG11, deferred again on 2026-12-02.
*Alternative rejected:* refuse in `adopt` when the clone holds a register and no fetched copy of
origin's (the implementer's option B) — it closes one of the seven instances the audit mapped,
and its refusal has no recovery owner. *Alternative rejected:* a `reference-transaction` hook in
the factory clone that aborts a transaction naming one ref of the pair — it depends on the
clone's configuration, which the invocation policy deliberately overrides per call
(`own-git-invocation-policy`), and an all-zero old value cannot tell a create from a force.

**D24 — Origin's pair is acted on only as this touchpoint observed it.** (FR20; added
2026-12-02, same review.) Context: driven by FR20 from the proposal. A remote-tracking ref is a
copy with no date: an operator's or an IDE's plain `git fetch` moves the tracking branch and
never the tracking register, and a touchpoint fetch that failed leaves both where they were.
The reconciler read the two copies as one fact about origin. `TouchpointFetch.fetch` therefore
returns what it saw, an `OriginObservation`, and is its one producer:

- `Unobserved` — the transfer did not run to a zero exit for any reason other than origin
  carrying no register. Nothing in the clone's tracking names is evidence then.
- `Observed(tip, register)` — one advertisement of origin landed whole (`--atomic`); the
  register is present, or absent *as origin answered* (git's "couldn't find remote ref" for
  exactly the register, followed by the branch fetched alone). On the absent answer the fetch's
  owner deletes the clone's tracking copy of the register in the same step, so a copy left by
  an earlier fetch never outlives origin's own register.

Consumers, and what each does:

| Consumer | On `Unobserved` | On `Observed` |
|---|---|---|
| `ReplicaPairReconciler.reconcile` | moves nothing and returns as for an equal pair, with one line naming the task and why origin was not observed; the run continues on the clone's pair, and its next push is refused by origin if the clone was behind | classifies the pair and applies the arms below |
| `TaskBranchLocator` (no local head) | answers a tracking ref already present as *unobserved*: a reader may show it and says so; a write path does not adopt it | answers `RemoteTracking` as today |
| `TaskBranchAdoption.create` and the take disposition that quarantines an `Unregistered` branch | refuse as `BranchLocationUnavailableException` does today: the claim returns to the pool, nothing is created and no task is parked for a network failure | proceed |

`FactoryRegister.adopt` takes the observation and the clone's reading, and its register arms
are, with `O` origin's register and `L` the clone's:

| Local line | `O` | Register write |
|---|---|---|
| behind origin | present, equal to `L` or its descendant | `L → O`, under `L` as the expected value |
| behind origin | present, a strict ancestor of `L` | none: `L` stays, one WARN names both (a candidate below the floor is discarded, never written) |
| behind origin | absent, `L` present | none: `L` stays; the next closing push restores origin's register |
| behind origin | absent, `L` absent | none: the pair stays `NoRegister`, which the branch classification already names `Unregistered` |
| diverged, under a tenure | present | `L → O`, the named exception of D23 rule 2 |
| diverged, under a tenure | absent | `L` deleted, as today: the pair becomes `Unregistered` |

In every arm that leaves the tip above the register the range is judged by the next writer that
closes it (D26); nothing is trusted because origin held it.
This is `crash-consistency.md` item 15 applied to a second reader: an absent companion is a
state of the reader, and a reader that cannot judge says so instead of acting.
*Alternative zero:* no fetched copy at all — ask origin (`ls-remote`) at each decision. It costs
a second round trip per touchpoint for what the fetch already answered, and still needs the
"did not answer" value.
*Alternative rejected:* treat `Unobserved` as a refusal that stops the resume — an unreachable
origin would then block every resume, against "Reconciliation never blocks the run"
(`git/git-task-persistence`). *Alternative rejected:* prune tracking refs on every fetch — it
removes a stale copy only when the fetch succeeds, which is the case that needs no help.
*Kept as it is, on a measurement:* the locate of a clone with no local head lands origin's
register in the clone's own register with a forced refspec
(`FactoryRegisterRefs.fetchedInPlace`, `TaskBranchLocator.java:118-122`) — the one register
write a fetch makes. With no local head the clone holds nothing but origin's earlier copy, so
there is no local floor to protect. Two processes on one clone (a janitor's locate beside a
`take` that creates the head and closes on it) do not overwrite each other: git's fetch verifies
the value it read before it writes, and the losing fetch fails with "cannot lock ref ... is at
<new> but expected <old>", the ref left as the other writer set it (measured 2026-12-02, git
2.56.1, files and reftable backends). That failed fetch is `Unobserved` like any other.
*Measured for this decision, same run:* a push does not refresh the clone's fetched copy of the
register, and a plain `git fetch` moves the tracking branch and leaves that copy where it was —
the stale copy this decision exists for.
*Amended 2026-12-03 (task 4.2f, step 3): the fetch lands origin's branch whether or not it
fast-forwards.* The branch refspec was unforced (`TouchpointFetch.java:79`,
`<branch>:<tracking>`), a fact the atomic fetch inherited from `tighten-spec-contract` (design
D13, "the branch refspec is unforced and can be rejected"), never a decision. So a clone whose
tracking ref stood at a tip origin no longer has could not observe origin at all: git rejects
the update as a non-fast-forward, `--atomic` lands nothing, and the answer is `Unobserved` for
as long as origin stays rewritten (measured 2026-12-03, git 2.56.1, reftable: exit 1, the
tracking ref unmoved; with `+` exit 0 and origin's tip landed). The class is a reader of
origin's observation that cannot see a rewritten origin, and it has three instances:

- the reconcile beside a local branch (`ReplicaPairReconciler.java:128-138`): nothing moves,
  the run goes on on the clone's line, and its push is refused or restores what the operator
  removed — D28 rule 3 could never fire;
- the locate with no local branch (`TaskBranchLocator.java:114-160`): a stale tracking ref is
  answered *unobserved*, the write paths refuse it, and the claim returns to the pool on every
  pickup of that clone — a stall with no end and no park;
- an origin branch deleted and created again under the same name: the same two, on a clone
  that fetched the earlier one.

The refspec is therefore forced, `+<branch>:<tracking>`, the argument this decision already
makes for the register: a tracking name is a copy of origin with no local floor under it, and
nothing decides from it but through the observation. `Observed(tip, …)` then names origin's
tip as it is, and what follows is the policy that already exists: a clone behind follows, a
diverged line is discarded under a tenure or handed back without one, a clone ahead keeps its
line unless D28 rule 3 says it is a foreign range origin no longer holds, and every range above
a register is judged by content before a register moves (D26). One limit stays and is stated:
a rewind of origin that leaves the clone merely ahead, with no foreign range, reads exactly as
a push origin never received, and the clone's next push puts the line back. A rejection that
remains possible is the clone failing to write the tracking ref — another writer's value under
the fetch's read, or a ref standing under the branch's name; `--atomic` still moves neither ref
then (measured the same day, files and reftable: exit 254, the register's copy unmoved).
*Alternative zero:* no branch refspec at all — read origin's tip from `FETCH_HEAD` or an
`ls-remote`; the objects must land under a ref to survive, and D24's own alternative zero
already priced the second request. *Alternative rejected:* keep the refspec unforced and answer
a rejected non-fast-forward as a third observation — it is read from git's stderr, which is
translated by the operator's locale, and it still does not say where origin's tip is, so each
consumer would fetch again. *Alternative rejected:* prune or delete the tracking ref before the
fetch — two steps where one forced write does the same, with a kill window between them.
Single-owner: `TouchpointFetch` stays the one producer; the old way is the unforced spelling
at `TouchpointFetch.java:79`, and the sweep `grep -rn 'new Refspec(' --include='*.java'
adapters/git/src/main` shows every other refspec forced or unable to move (`BaseRefresh.java:121`
forced, `CommitBaseFetch` by id, `TagBaseFetch` a tag). Enforced by two specs on a real bare
origin: the reconcile and the locate, each over an origin rewound under a clone that holds the
old tip.

**D25 — Every push carries the pair.** (FR21; added 2026-12-02, same review.) Context: driven
by FR21 from the proposal. `GitPush.branchOnly` and `RefspecPush` are deleted, and the mid-round
push of both media — `HarvestAdmission.pushAdmitted` in the factory clone, `BestEffortPush` from
`MidRoundPushListener` in the host worktree — becomes the one push the closing commits use:
`git push --atomic` of the branch and the register (`GitPush.closing` through `ClosingPush`).
A mid-round push moves no register: it sends the register at the closing commit it already
names, which is a no-op for that ref at origin when the last closing push landed, and the
missing half when it did not. Origin's register is then never behind a closing commit that
origin's branch contains, which is the state the standing scenario "A register ahead of
origin's is never rolled back" had accepted from the factory's own pushes.
Both refspecs stay unforced: origin refuses a register that does not fast-forward, so a clone
whose register was rolled back cannot publish it, and the whole push fails visibly. Measured
2026-12-02 on git 2.56.1 (macOS, files and reftable backends): the pair pushed again unchanged
succeeds; the branch ahead with the register unchanged succeeds and moves the branch only; a
register behind origin's is rejected as a non-fast-forward and `--atomic` then moves neither
ref. Linux is covered by the identity spec of task 4.2e, run through `scripts/linux-specs.sh`.
Kill windows: none added. The push is one atomic step at origin, and a failed mid-round push
stays what it is today — one WARN, the work durable in the clone, delivered by the next push.
*Alternative zero:* no mid-round push — the promise "Mid-round tip movement in a box is pushed"
(`git/git-task-persistence`) would have no carrier. *Alternative rejected:* keep the branch-only
push and let the reader recognise a factory commit inside a range by its subject or its trailer
— the gnome can write both (`crash-consistency.md` item 13).

**D26 — Whoever moves the register over a range holds the proof that the range was judged.**
(FR18; added 2026-12-02, same review.) Context: driven by FR18 from the proposal. D22 rule 2
bound the salvage to judge `register..tip` and excused the lifecycle commits on the ground that
a range can only get above the register through the admission. D24's table shows the other
ways: a range origin held, taken by `adopt` or `createHead`. So the judgement is owed at the
one place every such range must pass, the move of the register, and it is a value:

- `JudgedRange` is produced only by `GnomeRangeInspection` — from a clean verdict over the
  reading's `register..tip` under the gnome range rule (its commit rules and its paths, the
  decisions subtree permitted, no factory top) — or, for a reading that is `AtRegister`, by the
  constructor that states there is nothing above it.
- Every write of D23 rule 1 that moves the register takes a `JudgedRange` made for the reading
  it takes: the closing admission (which has it today, from the same inspection), the salvage
  import, and every lifecycle commit (`TaskLifecycleCommitWriter.build` and its callers in
  `GitObjectsTaskRepository` and `GitObjectsTerminalCommits`).
- One commit closes a range that failed: the task's `Aborted` outcome. It already stands on
  the tip and is built from the registered envelope, never the tip's (design D18 of
  `tighten-spec-contract`; `GitObjectsTaskRepository.java:257-260`), so it records that the range
  was refused without taking anything from it. It takes `JudgedRange.refused(reading)`, a form
  only the outcome writer accepts and only for `Aborted`; without it the abort of a violation
  could not be written at all.
- A violation is the existing boundary violation, raised before anything lands; neither ref
  moves. Nothing catches it by type: thrown inside the persistence the engine turns it into
  the `Aborted` outcome, and thrown by a resume's lifecycle commit or its salvage it parks the task for a human on that
  first refusal, through the quarantine arm and with no abort counted (D28 rule 4; as first
  written this sentence sent it to the crash arm and said that ended the task, which
  `TakeCrashAbort` does not do: it writes nothing to the branch and returns the task to the pool). A range taken from origin that fails it — a merge commit from a pull request's "update
  branch", a commit with a service subject — is reported with the reading and the fact that the
  range was not admitted by this clone, so the operator is not told the gnome wrote it.

The cost is one inspection per closing commit that finds the tip above the register, which is
the resume after a mid-round kill or an import from origin; a closing commit on the register
spends nothing. Because a judged range changes no factory-owned path, the envelope at the tip
equals the envelope at the register; the lifecycle writers that read `task.json` or
`state.json` at the tip (`TaskLifecycleCommitWriter.java:75-80`,
`GitObjectsTerminalCommits.java:94`) are moved to the reading's registered commit in the same
task, so the equality is not what keeps them right.
Host mode: `WorktreeClosingCommit` goes through the same owner and must name what it has. The
host round close judges from the round's base, not from the register, and the host salvage and
the host lifecycle commits judge nothing (NG3, NG10). They pass
`JudgedRange.hostUndefended(reading)`, a constructor whose name is the exemption and whose
callers an architecture spec lists; the rules of D23 hold for the host unchanged.
*Alternative zero:* no judgement at the register's move, the range trusted because of how it
got there — the statement D22 was first written on.
*Alternative rejected:* judge at the import (`adopt`, `createHead`) and refuse the move of the
branch — two more places to judge, a clone that can no longer follow origin's branch for a
reader, and nothing for a range that arrived any other way. *Alternative rejected:* accept a
factory commit inside a range when its trailer names a known epoch — the trailer is text the
gnome can write.

**D27 — An operator's edits are admitted by a factory command.** (FR22; added 2026-12-02,
amended 2026-12-03 by the decision review of task 4.2f's blocker.) Context: driven by FR22 from
the proposal. Every answer to an escalation of this change so far was landed by the operator
committing on the task branch and pushing it — commit `7edd9a82`, which carries D23–D26, is one.
As first written this decision said that under D26 such a push ends the next resume, and gave
the operator a command that imported a line pushed under another name. The premise was false:
D26 judges a range by content (`AdmissionRule.java:48`, `GnomeRangeInspection.java:109-124`),
so an ordinary single-parent commit that edits project files passes it and is closed by the
resume's lifecycle commit as if the gnome had written it. What the register cannot say about
such a range is who wrote it, and D28 names that state. This decision is the operator's way
through it.

`gnomish admit <task>`:

1. Reconciles with origin as a resume of the task does in the configured mode — the clone's
   refs in container mode (`ContainerResumeBranch.java:63-64`), the task's worktree in host
   mode when one exists (`TakeResumeBootstrap.java:86-87`) — and classifies the branch after
   it. It refuses any shape but `ForeignRange` (D28) and says which it found: a task that
   awaits no human, or one with nothing above its register, takes no admission. The command
   holds no claim, so the reconcile's discard of a diverged local line is not open to it; a
   diverged pair ends it as `DivergedBranchException` ends a `run`.
2. Reads the pair once and judges `register..tip` through the judgement every lifecycle commit
   of the factory clone already owes (`LifecycleRange.judged`: the gnome range rule, the
   decisions subtree permitted as for any range, D26). A range that fails is refused with the
   commit named and nothing moved; the operator removes it from origin's branch.
3. Writes one lifecycle commit on the tip through the lifecycle writer of the objects-built
   repository (`TaskLifecycleCommitWriter.commit` with no tree edit, under a new
   `TaskLifecycleEvent`, the admission): the tip its only parent, the tree the tip's, a trailer
   naming the registered commit the range stood on and the tip it ended at. The branch and the
   register move to it in one ref transaction through D23's owner. It is built from objects in
   the clone in both modes: no worktree is read or written, and a host worktree checked out on
   the branch stays clean because the tree does not change. Host mode's exemption from the
   judgement (D26) does not reach this commit — the admission is the judgement.
4. Pushes the pair (D25). A lost push ends the command with what it found; nothing is forced.

The record is untouched: `task.json` and `state.json` are the registered ones, so after the
admission the branch classifies as the parked shape it had. The commit is one more kind of
closing commit "on the tip, over the range above the register" (D22).
Crash consistency: objects first, one ref transaction, then the push. A kill before the
transaction leaves the foreign range as it was, and the command run again repeats; after it the
shape is no longer `ForeignRange`, so a second run lands nothing and only delivers the pair if
origin lacks it; a push that never happened is delivered by the next touchpoint's origin
reconciliation, the existing recovery owner. Across processes: the command holds no claim, like
the delivered cleanup; the ref transaction is the first and only shared lock, and a `take` that
picked the task up meanwhile wins or loses on the pair's compare-and-swap — the loser reads the
pair again and acts on what it finds.
The command is documented where an operator looks for it — the README's command table, the
operator guide's section on answering an escalation, the glossary and the CLI's own usage text —
in the task that builds it (UX6): a path nobody can find leaves the unadmitted push as the
practice.
*Alternative zero:* no command — the resume itself closes a clean foreign range, as the code
before this amendment does. It costs nothing per run and loses the one fact the register exists
for: the operator who returns a task to work vouches for commits they may never have seen, since
anyone with write access to the repository can push them, and the record shows them as the
gnome's. No surveyed system that owns a branch adopts a foreign write and keeps working on it
without a human's act (D28).
*Alternative rejected:* a line pushed under another name and imported by content, the first
form of this decision — a second ref to name, a three-way merge and a conflict arm, for an
operator who can push onto the task branch; the import by content keeps its one caller, the
salvage, and nothing is extracted. *Alternative rejected:* a marker in the operator's commit (a
trailer, an author) that the range rule accepts — the gnome can write any text a commit carries,
and in host mode it holds the operator's credentials. *Alternative rejected:* let the operator
push the register with their commit — the register would name a commit the factory did not
write, which is what it exists to exclude. *Alternative rejected:* ride the edits on the answer
(`--decision`) — a decision is text recorded in the envelope, and a tree change needs a commit.

**D28 — A range above a parked register is a foreign range: a shape with one recovery owner.**
(FR23; added 2026-12-03, same review.) Context: driven by FR23 from the proposal. `TipRelation`
has one case, `AboveRegister`, for two states with two recoveries (`TipRelation.java:15-16`
calls the commits above "the open round's gnome range"):

| State of the registered commit | Who can have written the range | Recovery owner before this decision |
|---|---|---|
| a round is open (no outcome awaiting a human) | the gnome, admitted mid-round; or origin | the round close, the salvage, the `Aborted` outcome (D22, D26) |
| awaits a human (`Parked`, `AwaitingApproval`) | nobody the factory runs: the park, the write confirmation and the salvage move both refs, and since D25 every push carries the pair | none |

The second state had no name and no owner, and two defects came from it. A clean range was
closed in silence by the resume (the blocker of task 4.2f). A range that failed the judgement
was thrown as a boundary violation into the crash arm (`ClaimedRunFailureDispatch`, arm 5;
`TakeCrashAbort` writes nothing to the branch), so every later pickup met the same range and
the same refusal until the abort fuse parked the task as an instance crash, and a human's
return started the cycle again — the crash loop `TakeQuarantinePark` exists to prevent, on a
branch whose next read is guaranteed to be identical. The same loop held for a range that
failed at a resume while a round was open.

Rules:

1. **The shape.** A tip above a registered commit whose envelope classifies as `Parked` or
   `AwaitingApproval` is `ForeignRange(register, tip)`, the thirteenth shape of the closed set,
   decided by `BranchShapeClassifier` from the two facts it already takes (the tip's relation,
   the registered envelope). `TipRelation.AboveRegister` carries the two commit ids for it, as
   `Diverged` does (one production constructor, `FactoryRegisterRead.java:86`). Who wrote the
   range is read from the factory's own pointer and record, never from a commit's author or
   message. Both modes: the shape is a fact of the branch; what host mode is exempt from is the
   judgement at the register's move (D26), not the name. Its table entries (`BranchShape.java`):
   disposition `QUARANTINE`; a recovery owner of its own, the operator's admission; the tip
   carries state (the registered envelope is the factory's and readable, so `status` shows the
   task with the diagnosis); not forwarded by the janitor's branch pass; not clean.
   `Parked` covers the three outcomes the reader maps to it — `Paused`, `Escalated`, `Aborted`
   (`BranchTipFactsReader.java:148-150`). No round runs above either state, in `take` or in
   `run`: a `Parked` return writes the resumed or the decision commit before the engine
   (`TakeDecisionResume.java:114,124,144`; `EscalationResume.land`), and a gate writes its
   approval first (`TakeLoadedBranchRoutes.java:150`; `GitResumeContinuation.resumePaused`).
   `Answered` is not such a state (corrected 2026-12-03, the blocker of task 4.2f's second
   attempt; as first written this rule named it): the decision commit is the base of the first
   round after an answer, and the engine runs on it with no lifecycle commit between
   (`TakeDecisionResume.java:140-148`, `TakeLoadedBranchRoutes.java:128,136`), so a range above
   an `Answered` register is an open round's, like one above `Created` or `InProgress`. A task
   rests as `Answered` only in the kill window between the decision commit and the first round
   record: the answer is appended at the pickup, never while the task waits. A push that lands
   in that window is a push onto an open round, which rule 4 and D26 own.
2. **Its recovery owner: one gate, after the reconcile.** A pickup classifies before it
   reconciles with origin (`TakeWorkRouter.java:52`), and a local head is located without a
   fetch, so the push this decision is about is not in the clone at that first read — and a
   range the operator has since removed at origin still is. The first read therefore decides
   nothing for this shape: `TakeDispositionResume` routes `ForeignRange` into the resume, as
   it routes `Parked`. Each resume bootstrap classifies once more right after its reconcile
   and before its resume-start push or any write — three sites, `TakeResumeBootstrap.java:87`,
   `TakeContainerResumeBootstrap.java:57` and `ContainerResumeRunner.java:103` — through one
   owner, a gate that throws `BranchQuarantineException` for `ForeignRange` and nothing else.
   In a claimed run the existing quarantine arm takes it (`ClaimedRunFailureDispatch.java:96`,
   `TakeQuarantinePark`; `TakeDispositionResume.java:59` already rethrows the type): the task
   is parked for a human on that first classification, with no lifecycle commit, no round and
   no abort counted. In `run`, which has no tracker, the same exception ends the command with
   the diagnosis under an exit code of its own in `RunExitCodeMapper`, beside the diverged
   branch's. The diagnosis (`BranchShapeDiagnosis.phrase`) names the register, the tip and
   `gnomish admit <task>` (D27), the way `Unregistered` names `gnomish status <task>`. No
   automatic recovery converges the shape: the range is taken by the operator's admission or
   removed by the operator at origin.
3. **The clone keeps a foreign range only while origin does.** The reconciler adopts origin's
   line as before (D24). One arm is added: the clone is ahead of origin as observed
   (`ReplicaPairReconciler.java:151`, which today treats that as the clone's own work), its
   pair classifies as `ForeignRange` through the facade's own facts reader and classifier,
   origin's tip stands at or above the clone's register, the reconciler is the container
   clone's (`forClone`), and this instance holds a tenure on the task. Then the local line is
   discarded to origin's tip exactly as a diverged one is — the same compare-and-swap through
   the pair's owner, the same event (`REPLICA_LOCAL_BRANCH_DISCARDED`) naming the tip it left.
   The factory clone is the factory's, and nothing but an adoption put that range there. A
   host worktree is left as it is — its range may be the operator's own unpushed commits — and
   so is any claimless path; there the gate of rule 2 answers. Without this arm a range the
   operator removed at origin stays in the clone that adopted it, classifies as foreign on
   every later pickup there, and is delivered back to origin by that clone's resume-start push.
   The arm sees origin's rewound tip only because the touchpoint fetch lands origin's branch
   whether or not it fast-forwards (D24 as amended 2026-12-03).
4. **A boundary violation at a resume takes the same arm.** One raised outside a round — by a
   resume's lifecycle commit over a range that failed, or by the salvage over a box's content
   (`SalvageImport.java:99-100`) — is as deterministic as a shape: the next pickup reads the
   same range or the same kept box. `RoundBoundaryViolationException` gets a supertype
   declared under `app.port.git`; `ClaimedRunFailureDispatch` takes that type in its quarantine
   arm, before the crash arm, and `TakeDispositionResume.java:59` adds it to the types it
   rethrows unwrapped; `TakeQuarantinePark` parks the task once with the violation's own
   sentence as the diagnosis, no abort counted. A violation raised while a round is being
   closed never reaches the dispatch: the engine turns it into the `Aborted` outcome, which
   stays its owner (D26).
   One salvage runs outside a round with the claim already lost, and is excepted (amended
   2026-12-03, task 4.2f step 4): the container revocation stop
   (`TakeContainerEngineExecution.java:149` → `ContainerRunSupport.revocationSalvageAndPush` →
   `NoSalvageOverVerification.inLiveBox` → `EnvironmentSalvage` → `SalvageImport`). A revoked
   claim ends with a note and a release and never a park or an abort record — the rule
   `RevocationHandler` states for both media — so the park of this rule there would be a
   tracker write on a task this instance no longer holds. The stop catches the violation where
   it calls the salvage, lands nothing, keeps the box, and goes on as today; `RevocationStopNote`
   gains a third wording that carries the violation's sentence (its flag today means "discarded
   over an interrupted verification", which is another fact). The duty is not lost: the kept
   box is what the next holder's resume salvages (`NoSalvageOverVerification.overKeptBoxes`),
   it meets the same content under a claim it holds, and parks once by this rule. The host
   stop is safe as read: its salvage registers as `JudgedRange.hostUndefended`
   (`WorktreeSalvage.java:102`) and raises no violation.

What this decision does not cover, by construction: a task that waits for a human in the
tracker alone — parked by the abort fuse or by a quarantine while its registered commit records
an open round. A push onto such a branch is a push onto an open round and is judged by content
(D26). A branch pushed before D25 whose register lags a closing commit (the risk row below)
classifies as `ForeignRange` when the lagging register is a parked one; the admission refuses
its service subject, and the exit is the one that row gives.

Kill windows of the pickup: classification → park (tracker write). A kill between the two
leaves the branch as it was, and the next pickup classifies and parks the same way; the park is
idempotent by the tracker's own status. Rule 3's move is one compare-and-swap inside the
reconcile, before the gate of rule 2, so a kill after it leaves a pair with nothing above the
register.
*Alternative zero:* no shape — keep D26's content judgement as the only answer. It leaves the
clean range closed in silence and the failing range in the crash loop; "nobody" carries the
duty of telling the operator, which is the finding. *Alternative rejected:* refuse inside the
judgement (`JudgedRange.over` reads the envelope when the tip is above the register) — the
refusal would still be an exception on the way to a lifecycle commit, in three writers instead
of one classifier, and readers that never write (`status`, the janitor, the dashboard) would
keep calling the branch `Parked`. *Alternative rejected:* fold the state into `Unknown`, as a
diverged register is — the recovery differs (an admission, and a clone that follows origin
back), and `crash-consistency.md` item 15 forbids one label for two recoveries.
*Alternative rejected:* the factory reverts a failing range with a commit whose tree is the
registered one — reverting a merge leaves the merged history in the branch, and the task's pull
request would then show the removal of everything the merge brought in.
Practice this follows: field ownership in Kubernetes server-side apply (provenance from the
manager's own record, not from the value); Renovate and Dependabot, which stop on a branch
someone else pushed to and say so; Terraform's refresh-only plan (detecting drift and accepting
it are two acts); Zuul and merge queues, which drop the queue entry and never the change.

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
- [The salvage helper runs git in a working copy the gnome wrote] → the exposure of today's
  salvage inside the box, reduced: no network, an image layer the gnome never touched, hooks off
  at argv level, and no commit object of the box enters the branch: the factory judges the
  harvested range's paths and writes the salvage commit itself (D20, D21). The script still runs
  git over a `.git` the gnome wrote; D21 does not change that exposure.
- [The merge reads `.gitattributes` from trees the gnome wrote, so a built-in merge driver
  (`merge=union`, `merge=binary`) could be selected for a path] → no custom driver exists in the
  factory clone's configuration, and a union can only join two versions the ownership rule
  already let through; task 4.2b measures on the git floor whether the merge can be run with
  attributes ignored and uses that form when it can.
- [The box's commits are squashed into one factory commit, so their messages and count are not on
  the branch] → the trailer names the box's `HEAD`, which stays under the task's quarantine ref
  until the next harvest; no reader of the branch counts gnome commits.
- [A superseded box is retried by every resume until it ages out, one WARN each] → bounded by the
  retention age; `--discard-work` ends it at once.
- [Harvested objects of a refused or superseded salvage stay unreachable in the factory clone] →
  as for every refused harvest today; git's own collection removes them.
- [The container's state commit no longer passes the harvest admission] → it has nothing to
  admit: the factory writes the commit itself on the commit its register names, under a
  compare-and-swap; the gnome's range below it was admitted at the snapshot (D19).
- [A check still executes repository code as itself in its box] → `protected:` and `diff-scope`
  bound that code; a checker user is NG7.
- [A wrong ownership verdict stops live work] → the daemon's own boxes are never judged by a
  tracker read; `SweepOwnershipRaceSpec` covers every phase; a brake is NG9.
- [Manifests declaring `verify-in` or `requires-fresh` stop loading] → the load error names the
  key and its removal; the reference pipelines and the operator guide are updated in task 10.2.
- [A task branch pushed before D25 can hold a factory closing commit above origin's register —
  a lost closing push followed by a branch-only one — and the first closing commit of a resume
  on another clone then refuses that range as a boundary violation] → the refusal names the
  commit and says the range was not admitted by this clone (D26); the operator publishes the
  register at that commit (`git push origin <commit>:refs/gnomish-factory/<task>`) and resumes.
  On the clone that made the commit nothing is refused: its own register already names it.
- [A push onto a parked task's branch at origin — the operator's own edits, a reviewer's
  commit, a pull request's "update branch" — is no longer closed in silence by the next resume]
  → the pickup parks the task once, with no abort counted, and names the range and
  `gnomish admit <task>` (D27, D28); a range that fails the judgement is removed by the operator
  at origin, and the container clone follows origin back. The operator guide gives both paths
  (task 4.2f). Until that task lands, the operator keeps answering escalations of this change by
  a push the resume accepts; the shape, the park and the command are one delivery.
- [A failing commit pushed onto a branch whose round a kill left open, adopted by a clone and
  then removed at origin, stays in that clone: its range may hold the gnome's own admitted work,
  so the clone does not follow origin back] → the pickup parks with the violation (D28 rule 4),
  not in a loop; the operator deletes the clone's task branch and the next pickup takes origin's
  line. Task 4.2f verifies that exit and the guide names it.
- [An unobserved origin lets a run continue on a clone that is behind] → as before D24 for an
  unreachable origin: the run's next push is refused as a non-fast-forward, and the next
  touchpoint that reaches origin reconciles; what changes is that a tracking ref some other
  fetch moved no longer decides anything.
- [Every mid-round push now also names the register] → one more ref in the same connection;
  no extra round trip.
- [Host operators logged in to the agent CLI only through `HOME` lose that login once the
  config-directory variable points at the factory's directory (D4)] → the operator guide names
  the credential variables to set; the isolation step of the migration plan announces it.

## Migration Plan

1. After `extract-agent-round-runner` and `migrate-verify-to-executor-contract`.
2. Box life cycle first (D11–D16, D19, D20): the stamp and names minted at creation, the salvage
   through a helper, then the ownership verdict, then one box per attempt — the round's record
   moved to the factory clone before the round box is stopped ahead of the checks — with the keys
   removed, then the free-space condition (D17).
   Objects created before the stamp carry none and are left to the retention age.
3. Ship materialization and `GNOMISH_LAW_DIR` (additive); then `protected:` + `diff-scope`
   (opt-in by declaration); then isolation (refuses undeclared executors — the Claude dialect
   already declares; host operators set the credential variables, D4); then severity.
4. The pair (D23–D26) lands with the box life cycle of step 2, before the round box is stopped
   ahead of the checks: the owner's rules and the judged range first, then the observation, then
   the push. Branches already at origin need no rewrite; one whose register lags a closing
   commit is repaired by the operator as the first risk row above says.
5. Registry edits land with step 3. Rollback: the law, `protected:`, isolation and severity steps
   are additive or declaration-gated; the box life cycle is not — it removes two manifest keys
   and a reuse path, and is rolled back by reverting the release.

## Open Questions

- Default `protected:` set (proposal Q1) — none in this change; a reference pipeline may
  publish a recommended list.
