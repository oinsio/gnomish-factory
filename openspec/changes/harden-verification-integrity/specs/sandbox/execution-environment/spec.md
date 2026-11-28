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
- **THEN** the round continues in a box created from the tip its recorded round token names

### Requirement: Command checks run in a verification box
The `shell` and `command` checks of an attempt SHALL run in one verification box created from the attempt commit, in declaration order, and never in the round's box. A `judge` or `program` request SHALL keep a box of its own.
**Implements**: FR8 of harden-verification-integrity
**Notes**: One box for the chain lets a later check use what an earlier one installed; the checks' own boxes are owned by `verification/verdict-executors` and `verification/verification-hardening`.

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
The factory SHALL obtain a box to run in only by creating one. Every object of a box SHALL take a name with a suffix minted at its creation. An existing box SHALL only be read — its work salvaged, its denials read — stopped, or disposed.
**Implements**: FR9, NFR-R4 of harden-verification-integrity

#### Scenario: A surviving box is read, not run in
- **WHEN** a task is resumed while a stopped box of an earlier attempt survives
- **THEN** its un-harvested work is salvaged, the box is disposed, and the next round runs in a box created for it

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
The container adapter SHALL realize the lifecycle roles of the `sandbox-lifecycle` decision matrix through a role label stamped on every object at creation: main (the round box), judge, verification, guard and seed helper. Object names carry the adapter's factory prefixes and a suffix minted at creation, and are never parsed for a role.
**Implements**: FR4 of add-serve-sandbox-lifecycle; FR9, FR11 of harden-verification-integrity

#### Scenario: Role recovered from the object itself
- **WHEN** the sweep classifies a listed factory-labelled object it did not create
- **THEN** the object's role (main box, judge, verification, guard, seed helper) and task key are read from its own labels, with no reference to its name or to any in-memory key set

#### Scenario: An unnamed factory container is the seed helper
- **WHEN** the sweep classifies a factory-labelled container that carries the seed-helper role label and no factory name
- **THEN** it classifies as the seed-helper role

#### Scenario: Judge and verification objects of a live task classify alive
- **WHEN** the sweep classifies an object of the judge or verification role that its owner's live set names
- **THEN** the object classifies owned and is untouched
