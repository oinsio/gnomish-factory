# execution-environment — delta for harden-verification-integrity

## REMOVED Requirements

### Requirement: Environment lifecycle bound to stage segments
**Reason**: A box no longer lives for a segment of stages (design D11, ADR 0021). Fate of each scenario:
- "Segment switch reuses resume mechanics" — dropped by design D11: a box does not outlive its attempt, so a change of binding between stages hands nothing over.
- "Reuse within a segment avoids repeated clones" — dropped by design D11: reuse is the channel this change closes.
- "A reader never waits on a materialize in flight" — moved, title kept, to "One live-box mechanism per role" of this capability.
- "Two requests for one key share one build" — moved, title kept, to "One live-box mechanism per role".
- "A failed build releases its claim" — moved, title kept, to "One live-box mechanism per role".
- "One live-box mechanism keeps a box per role and key" — moved, title kept, to "One live-box mechanism per role"; its keys are now the round and the attempt commit.
- "A reader never waits on a disposal in flight" — moved, title kept, to "One live-box mechanism per role".
- "The live-box lock spans no Docker work and no git read" — moved, title kept, to "One live-box mechanism per role".
**Migration**: none for a manifest; a running task's next attempt starts in a new box.

### Requirement: Freshness knobs
**Reason**: `requires-fresh` and `verify-in` are removed (design D11); every attempt and every verification already get a new box. Fate of each scenario:
- "Fresh box resets out-of-branch poisoning" — moved, title kept, to "A box serves one attempt" of this capability.
- "fresh-box verification proves branch self-sufficiency" — moved, title kept, to "Command checks run in a verification box" of this capability.
**Migration**: delete `requires-fresh` and `verify-in` from stage manifests; the loader names each on load (`pipeline-config`, "Stage sandbox declarations in Mechanism").

## ADDED Requirements

### Requirement: A box serves one attempt
In container mode the round of every attempt SHALL run in a box created for that attempt from the task branch's tip. Nothing but the commit SHALL cross from one attempt's box to the next: no process, no file outside the working copy, no volume.
**Implements**: FR8, NFR-P1 of harden-verification-integrity
**Notes**: Within one attempt the box serves every launch of the round's executor; the life cycle is `docs/adr/0021-one-box-per-attempt.md`.

#### Scenario: Fresh box resets out-of-branch poisoning
- **WHEN** an attempt starts after an earlier attempt modified files outside the working copy (PATH shims, init scripts)
- **THEN** its box contains only image content plus the branch state

#### Scenario: A retry starts in a new box
- **WHEN** a stage's attempt fails verification and the next attempt starts
- **THEN** the next round runs in a box created for it, and the previous attempt's box is not running

#### Scenario: A process left by a round does not reach the next attempt
- **WHEN** a round leaves a process running in its box and the next attempt starts
- **THEN** no process of the earlier box exists in the next attempt's box

#### Scenario: A resumed round gets a new box
- **WHEN** an instance resumes a round from its record after the process that opened it died
- **THEN** the round continues in a box created at the round's last registered commit, the commit its executor's binding expects as `HEAD`

#### Scenario: An interrupted verification creates no round box
- **WHEN** an instance resumes a task whose round was closed and whose verification was interrupted
- **THEN** the checks run in a verification box created from the attempt commit, the round's record is written in the factory clone, and no round box is created for that round

### Requirement: Command checks run in a verification box
The `shell` and `command` checks of an attempt SHALL run in one verification box created from the attempt commit, in declaration order, and never in the round's box. The box SHALL be disposed when the attempt's chain of checks ends, whatever its outcome. A `judge` or `program` request SHALL keep a box of its own.
**Implements**: FR8 of harden-verification-integrity
**Notes**: One box for the chain lets a later check use what an earlier one installed; the checks' own boxes are owned by `verification/verdict-executors` and `verification/verification-hardening`.

#### Scenario: The verification box ends with the chain
- **WHEN** the chain of an attempt's checks ends — every check passed, a blocking check failed, or a check could not be verified
- **THEN** the verification box is disposed before the next attempt's round box is created, and a chain run again gets a new one

#### Scenario: fresh-box verification proves branch self-sufficiency
- **WHEN** a command check of an attempt runs
- **THEN** it executes in a box created from the attempt commit, so uncommitted work cannot influence the verdict

#### Scenario: Checks of one attempt share one verification box
- **WHEN** an attempt's first command check installs dependencies and its second runs the tests
- **THEN** both run in the same verification box, and the second sees what the first installed

#### Scenario: A process left by the round cannot change a check's result
- **WHEN** a round leaves a process running that rewrites result files, and the attempt's check then runs
- **THEN** the verification box holds no process of the round box, and the result the factory reads is the check's own

### Requirement: A box is never entered again
The factory SHALL obtain a box to run in only by creating one. Every object of a box SHALL take a name with a suffix minted at its creation. An existing box SHALL only be stopped, read — its work salvaged through a helper container over its volume, its denials read — or disposed.
**Implements**: FR9, NFR-R4 of harden-verification-integrity
**Notes**: The salvage helper is created from the sandbox image with no network and runs as the task user; only the volume in it is the old box's (design D20).

#### Scenario: A surviving box is read, not run in
- **WHEN** a task is resumed while a box of an earlier attempt survives, stopped or still running
- **THEN** a box still running is stopped, its un-harvested work is salvaged through a helper over its volume, the box and the helper are disposed, and the next round runs in a box created for it

#### Scenario: A stopped box is salvaged without being started
- **WHEN** the un-harvested work of a stopped box is salvaged
- **THEN** the salvage commit and its harvest run in a helper container that holds no process of the old box, and the old container stays stopped until it is disposed

#### Scenario: A volume whose container is gone is still salvaged
- **WHEN** a task is resumed while only the volume of an earlier round box survives
- **THEN** its un-harvested work is salvaged through a helper over that volume, and the volume is disposed afterwards

#### Scenario: Names are minted at creation
- **WHEN** two boxes are created for the same task, role and commit
- **THEN** no object of one shares a name with an object of the other

#### Scenario: A failed disposal cannot be reused
- **WHEN** the disposal of a box fails after its container was removed and its volume survives
- **THEN** no later box mounts that volume, and a second disposal of the same box completes for what is left

### Requirement: One live-box mechanism per role
One live-box mechanism SHALL serve the round box, the verification box and the judge box: it keeps one created box per role while its key is unchanged — the round for the round role, the attempt commit for the others — and creates another when the key changes. A caller SHALL never wait on a creation or a disposal in flight.
**Implements**: FR12, NFR-P1 of add-sandbox-core; FR21 of make-checkpoint-gate-durable; FR8 of harden-verification-integrity

#### Scenario: A reader never waits on a materialize in flight
- **WHEN** a materialize for a new key is blocked inside Docker and another thread asks for the current box
- **THEN** the reader returns promptly with what the record holds — none while the build is in flight, since claiming a build for a new key takes the previous box out of the record

#### Scenario: Two requests for one key share one build
- **WHEN** two callers ask for the same key while no box is recorded for it
- **THEN** exactly one materialize runs and both callers receive the box it produced

#### Scenario: A failed build releases its claim
- **WHEN** the materialize of a claimed build fails
- **THEN** every caller waiting on that build receives the failure, no box is recorded, and the next request for the key starts a fresh build

#### Scenario: A reader never waits on a disposal in flight
- **WHEN** the live-box mechanism is disposing a box inside Docker and another thread asks for the current box
- **THEN** the reader returns promptly with what the record holds, without waiting for the disposal to finish

#### Scenario: The live-box lock spans no Docker work and no git read
- **WHEN** the live-box mechanism builds or replaces a box
- **THEN** it decides and claims under its lock, materializes and disposes with nothing held, and records the outcome under the lock again

#### Scenario: One live-box mechanism keeps a box per role and key
- **WHEN** the round source, the check source or the judge is asked for a box
- **THEN** one live-box mechanism serves all three: it keeps one created box per role while its key (the round; the attempt commit) is unchanged, and creates another when the key changes

### Requirement: Box states and transitions
A round box SHALL be stopped by its owner once the attempt commit is harvested, and on the verdict either disposed (the task continues) or kept (the task parks). A box that was stopped SHALL never run again. A round box SHALL never be disposed from the running state except by the operator's explicit discard.
**Implements**: FR16, NFR-R5 of harden-verification-integrity
**Notes**: The states and every transition are tabulated in `docs/adr/0021-one-box-per-attempt.md`.

#### Scenario: The round box waits for the verdict stopped
- **WHEN** a round ends and its attempt commit is in the factory clone
- **THEN** the round box is stopped before the attempt's checks start, and its container, volume and network remain

#### Scenario: A stopped round box receives nothing
- **WHEN** the attempt's checks run and the round's record is written
- **THEN** no file is written into the stopped round box, no command runs in it and nothing is fetched from it

#### Scenario: A run that ends before the verdict keeps the round box
- **WHEN** a run ends after a round was closed and before its verdict was read — an operator precondition unmet, a shutdown, a lost claim
- **THEN** the round box stays stopped with its volume, and the resumed run re-verifies from the attempt commit and disposes it

#### Scenario: A passed or retried attempt disposes its round box
- **WHEN** the verdict of an attempt is read and the task continues with the next stage or a further attempt
- **THEN** the attempt's round box is disposed

#### Scenario: A parked task keeps its last round box
- **WHEN** the verdict of an attempt is read and the task parks
- **THEN** the round box stays stopped with its volume, and the log names the kept container

#### Scenario: A stopped box is never started
- **WHEN** a stopped box of any role exists and its task needs a box to run in
- **THEN** a box is created, and the stopped one is not started

#### Scenario: Discard is the operator's
- **WHEN** an operator resumes a task with `--discard-work` while a box of an earlier attempt survives
- **THEN** that box is disposed without a salvage

## MODIFIED Requirements

### Requirement: Container realization of lifecycle roles
The container adapter SHALL realize the lifecycle roles of the `sandbox-lifecycle` decision matrix through a role label stamped on every object at creation: main (the round box), judge, verification, guard, seed helper, salvage helper and probe. Object names carry the adapter's factory prefixes and a suffix minted at creation, and are never parsed for a role.
**Implements**: FR4 of add-serve-sandbox-lifecycle; FR9, FR11 of harden-verification-integrity
**Notes**: A probe is a one-shot container the factory runs to ask the runtime a question: the image's git version, the free space.

#### Scenario: Role recovered from the object itself
- **WHEN** the sweep classifies a listed factory-labelled object it did not create
- **THEN** the object's role (main box, judge, verification, guard, seed helper, salvage helper, probe) and task key are read from its own labels, with no reference to its name or to any in-memory key set

#### Scenario: A one-shot probe carries the probe role
- **WHEN** the factory runs a one-shot container to read the image's git version or the runtime's free space
- **THEN** the container, and the volume mounted for a free-space probe, carry the probe role and the creating instance among their labels

#### Scenario: An unnamed factory container is the seed helper
- **WHEN** the sweep classifies a factory-labelled container that carries the seed-helper role label and no factory name
- **THEN** it classifies as the seed-helper role

#### Scenario: Judge and verification objects of a live task classify alive
- **WHEN** the sweep classifies an object of the judge or verification role that carries the epoch of a live tenure of its owner
- **THEN** the object classifies owned and is untouched

### Requirement: Denial read position survives the process
The denial findings a round receives are the delta since the previous read, tracked by a cursor the environment advances. The `TaskExecutionEnvironment` port SHALL expose that cursor — a read position paired with the identity of the source it was read from — so the factory can commit it with the attempt it delimits, and SHALL accept a cursor committed by an earlier lease before the first read of the current one.
**Implements**: FR17 of make-checkpoint-gate-durable; FR5 of fix-denial-report-attachment; FR6 of fix-denial-attribution-durability; FR9 of harden-verification-integrity
**Notes**: The cursor must survive the process because a denial source outlives the factory process that created it. A restored cursor is an offer, not an instruction.

#### Scenario: A resumed lease reports only its own rounds' denials
- **WHEN** an environment is offered the cursor committed by an earlier lease, naming the denial source it is now attached to, and its first round closes
- **THEN** it reports only the denials recorded after that position, not those the source still holds from earlier rounds

#### Scenario: A cursor from another denial source is ignored
- **WHEN** an environment is offered a cursor whose source identity is not its own live denial source — a resume on another machine, or onto a recreated source
- **THEN** the position is ignored and the environment reads its own source from the beginning, so no real denial is filtered out of the report

#### Scenario: Guard-less environment has no cursor
- **WHEN** a host (non-sandboxed) environment is asked for its denial cursor, or offered one
- **THEN** it exposes none and accepts the offer without failing

#### Scenario: A delegating view forwards the denial surface
- **WHEN** the factory reads the denial cursor, reads findings, or restores a cursor through a delegating view of the port over a guard-backed environment
- **THEN** the delegate's real answers come back — never the interface defaults — and the committed state carries the cursor the delegate reported

#### Scenario: A reattached box carries the recorded position
- **WHEN** a container-mode task is resumed while the guard of its kept box survives, and the branch tip records a denial cursor naming that guard and the identities reported with it
- **THEN** the resume's read of that guard starts from the recorded position, so no denial the record already reported is read again, and the next round's box reads its own guard from the beginning

#### Scenario: The offer is read when the box is built, not when the run was assembled
- **WHEN** a lifecycle commit that moves the recorded cursor lands between the run's assembly and the first environment build
- **THEN** the environment is offered the position the tip records at build time

#### Scenario: Every box build carries the offer
- **WHEN** a container round environment is built — for a round's open, for a round restored from its pending record, or as the first box before any round
- **THEN** the one component that builds container round environments makes the offer as part of the build, from the branch tip as it stands at that moment

#### Scenario: No separate offering step exists
- **WHEN** a caller obtains a container round environment through the run-support surface
- **THEN** the surface offers no separate step to offer a cursor, and the environment the round's live box hands out already carries the offer

#### Scenario: The cursor round-trip runs through the production delegating view
- **WHEN** a cursor read through the production delegating view of the port is committed and later restored through it onto the same guard-backed source
- **THEN** the restored environment reports only the denials recorded after that position — the round-trip is pinned on the production view, not on a test double

### Requirement: Container environment factory
Container round environments SHALL be built by a factory constructed once per ownership mode with the installation's box equipment — the sandbox settings, the box timing, the guard config root and the ownership mode — whose one method takes only what varies per task: the environment key, the box git link, the child-env allowlist, the project identity and the denial restoration read.
**Implements**: FR19, FR20 of make-checkpoint-gate-durable; FR10 of harden-verification-integrity
**Notes**: The segment plan left the per-run call with the segment (D11): no box outlives an attempt, so a run has no plan to hand down.

#### Scenario: One factory per ownership mode serves every run
- **WHEN** two container runs of the same ownership mode are created by one factory process
- **THEN** both are built through the same environment factory, each with its own key, link, allowlist and restoration read, and every object they create carries that mode's label

#### Scenario: A per-run caller cannot pass installation settings
- **WHEN** a runner creates a run's container support
- **THEN** it passes the clone, the task, the pipeline and the credential names to scrub, and nothing else — the sandbox and factory settings are not on the call

#### Scenario: No constructor mixes installation equipment and task inputs
- **WHEN** a container round environment or a run's container support is constructed
- **THEN** no constructor or static factory takes the installation's equipment and a task's inputs in one parameter list, and the run-support factory holds the installation's settings as fixed state
