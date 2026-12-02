# git-task-persistence — delta for harden-verification-integrity

## MODIFIED Requirements

### Requirement: Denial cursor in the state file
`state.json` SHALL carry the environment's denial read position at commit time — the opaque position paired with the identity of the denial source it was read from — so an instance resuming the task continues the denial delta from the newest source-matching committed position at the branch tip (`state.json`'s attempt-side cursor or `task.json`'s escalation-side cursor, whichever is newer), instead of re-reading everything the source still holds.
**Implements**: FR5 of fix-denial-report-attachment; FR3, FR5 of fix-denial-attribution-durability; FR8 of harden-verification-integrity

#### Scenario: The cursor is committed with the attempt it delimits
- **WHEN** a sandboxed round is committed to the task branch
- **THEN** `state.json` records the environment's denial read position and the identity of the source it was read from

#### Scenario: Resume continues the delta instead of replaying it
- **WHEN** a round reads a denial source that the task's recorded cursor names
- **THEN** that round reports only its own denials, and earlier rounds' denials — already recorded in their own attempts — are not attached to it again

#### Scenario: A state file written before the cursor existed stays readable
- **WHEN** a state file with no cursor field is read
- **THEN** it parses under contract v1 and the run reads its denial source from the beginning

#### Scenario: A lifecycle rewrite preserves the cursor
- **WHEN** a RESUMED commit rewrites `state.json` on a tip whose file carries a committed cursor
- **THEN** the rewritten file carries the same cursor, and a restore from the new tip offers it

#### Scenario: The cursor changes no reconstructed field
- **WHEN** two state files differ only in their denial cursor
- **THEN** the position, attempts and usage a reader reconstructs from them are equal

#### Scenario: A writer with no denial source records no cursor
- **WHEN** a round is committed by a writer that has no denial source (host mode)
- **THEN** `state.json` carries no cursor field

#### Scenario: A decision append preserves the cursor
- **WHEN** a decision commit rewrites `state.json` on a tip whose file carries a committed cursor
- **THEN** the rewritten file carries the same cursor

#### Scenario: A new box's source is read from its beginning
- **WHEN** the first round of an attempt reads the denial source of its own box, which no recorded cursor names
- **THEN** the source is read from its beginning, and no denial of an earlier box is attached to the round

### Requirement: Salvage of interrupted rounds
Uncommitted leftovers of an interrupted round SHALL be salvaged by default, through the port: if the environment or its volume still exists, the factory SHALL commit them there as a service commit that is not a round in `state.json` — in container mode in a helper container over the volume, never in the old box — and harvest them; if it is gone, resume SHALL continue from the last harvested branch state, losing at most the uncommitted tail, never corrupting recorded rounds.
**Implements**: FR10 of add-git-workflow; FR6 of add-sandbox-core; FR5 of harden-task-branch-contract; FR9 of harden-verification-integrity
**Notes**: Which files are gnome-owned is the shared factory-owned-paths policy (see execution-environment).
**Notes**: A kept box is never started again, so its volume is reached through a salvage helper (`sandbox/execution-environment`, "A box is never entered again"; design D20).
**Notes**: How a container salvage lands on the branch is the requirement "A container salvage lands as a commit the factory writes".

#### Scenario: Salvage feeds the QC loop
- **WHEN** resume finds uncommitted changes from a dead process
- **THEN** they are committed as a salvage commit and the next round starts with them in the working copy

#### Scenario: Factory files come from the tip, not the worktree
- **WHEN** the dirty worktree of a dead process holds a modified `.gnomish-task/state.json`
- **THEN** salvage commits only the gnome-owned work files, and the run continues from the `state.json` recorded at the branch tip

#### Scenario: Volume survives a dead container
- **WHEN** a factory instance dies mid-round but the task volume remains
- **THEN** a resuming instance salvages the leftovers from the volume as a salvage commit and continues

#### Scenario: Environment lost entirely
- **WHEN** both container and volume are gone
- **THEN** resume materializes a fresh environment from the branch and continues from the last recorded round without error

#### Scenario: Deliberate discard
- **WHEN** resume runs with `--discard-work` in sandboxed mode
- **THEN** the old environment is disposed and a fresh one materialized at the last round commit, with `state.json` unchanged

#### Scenario: Discard replays only the interrupted round
- **WHEN** resume runs with `--discard-work` in host mode
- **THEN** the working copy is reset to the last recorded round and the interrupted round is replayed, never the task from its start

## ADDED Requirements

### Requirement: Sandboxed round protocol: a snapshot in the box, a state commit in the factory clone
In sandboxed mode a round SHALL close in two steps: a snapshot commit of the whole working tree, made inside the environment with hooks disabled at argv level and harvested, which verification judges as the attempt commit; then, after verification, a state commit of `state.json` and the trace, built from objects in the factory clone, whose only parent SHALL be the round's last registered commit and which SHALL land with its register in one ref transaction.
**Implements**: FR21, FR22 of add-sandbox-core; FR20 of migrate-verify-to-executor-contract; FR8 of harden-verification-integrity
**Notes**: The round box is stopped once its snapshot is harvested (`sandbox/execution-environment`, "Box states and transitions"), so nothing after the snapshot is written through it (design D19).

#### Scenario: Verification judges the attempt commit
- **WHEN** a sandboxed round closes and verification runs
- **THEN** builtin, fresh-box, and external checks all observe exactly the harvested snapshot commit, and uncommitted box residue influences none of them

#### Scenario: Interrupted verification resumes without burning an attempt
- **WHEN** a factory dies after the snapshot commit but before the state commit
- **THEN** a resuming instance finds the snapshot unrecorded in `state.json`, re-runs verification against it, and the attempt counter is unchanged

#### Scenario: The snapshot subject is read at the register only
- **WHEN** a resuming instance looks for a pending verification
- **THEN** it reads the stage, round and token from the subject of the registered commit, and a snapshot-shaped subject on a commit above the register is not a snapshot

#### Scenario: Every check reads the attempt commit its own way
- **WHEN** verification of a sandboxed round runs
- **THEN** builtin checks read the snapshot commit as bare git objects in the factory clone, fresh-box checks and judge votes materialize from it, and external checks poll CI runs of exactly that pushed commit

#### Scenario: task.json never crosses the environment channel
- **WHEN** a sandboxed task's `task.json` changes
- **THEN** it is committed factory-side as a bare-object commit (see "Task lifecycle port"), never written into the environment, and no read-back runs for it

#### Scenario: The state commit sits on the round's last pending commit
- **WHEN** a sandboxed round whose check went `pending` closes
- **THEN** the state commit's only parent is the round's last pending commit and its state carries no pending entry

#### Scenario: The round's record is built outside the box
- **WHEN** a sandboxed round's verification ends and its state commit is written
- **THEN** the commit's tree is the round's last registered commit's with `state.json` and the round trace replaced, and nothing is written into the round box or fetched from it for that commit

#### Scenario: A process left in the box cannot alter the round's record
- **WHEN** a process the round left behind changed files or made commits in the round box's working copy after the snapshot was harvested
- **THEN** the state commit carries exactly the bytes the factory wrote on the registered commit, and nothing of that change reaches the branch

#### Scenario: A check's pending commit is built outside the box
- **WHEN** a check of a sandboxed round answers `pending`
- **THEN** its pending commit is built from objects in the factory clone on the round's last registered commit, with no write into any box

#### Scenario: A pending round's own commit is made in its running box
- **WHEN** the stage executor of a sandboxed round answers `pending`
- **THEN** the round's pending commit is made in the round's box, which keeps running, so the round's closing snapshot descends from it

### Requirement: A container salvage lands as a commit the factory writes
In container mode the salvage commit on the task branch SHALL be written by the factory on the branch tip, merged from the content harvested from the box, whether or not the branch moved since the box's last commit. No commit made in a box by a salvage SHALL enter the branch. A box whose changes the merge cannot join with the branch SHALL be kept, and nothing of it admitted.
**Implements**: FR17, NFR-R6 of harden-verification-integrity
**Notes**: The merge is three-way, from the commit the box and the branch share; the commit made in the box is named by a trailer of the salvage commit and never becomes branch history (design D21).
**Notes**: The tip is the registered commit whenever the round is closed; what a tip above it owes is the requirement "A salvage closes the range above the register".

#### Scenario: A box behind the branch is salvaged onto it
- **WHEN** a kept box holds leftovers and the branch carries factory commits made since the box's last commit
- **THEN** the salvage commit's only parent is the branch tip, which the register names, its tree holds the leftovers and the tip's factory-owned files, and the resume continues

#### Scenario: Mid-round work the branch took stays under the salvage
- **WHEN** a mid-round admission moved the branch above the register, the instance died, and the kept box holds leftovers beyond that work
- **THEN** the salvage commit's only parent is that branch tip, the admitted commits stay in the branch's history, and the branch and the register both name the salvage commit

#### Scenario: A superseded box is kept and nothing of it is admitted
- **WHEN** a kept box changed a path the branch also changed since the commit they share
- **THEN** the branch and its register do not move, one warning names the task, the box and the paths, the box is kept until its retention age, and the resume continues from the branch

#### Scenario: A salvage killed before it landed is finished by the next resume
- **WHEN** a resume is killed after the leftovers were committed in the helper and before the salvage commit landed
- **THEN** the next resume lands the same content, and a further resume changes nothing

### Requirement: A salvage closes the range above the register
A container salvage SHALL read the branch tip and the register together and SHALL land only when the tip is the registered commit or descends from it. It SHALL judge the whole range above the register as a gnome range before its commit moves the register over it. In the factory clone of a sandboxed task the mid-round admission SHALL be the only writer that moves the task branch without its register.
**Implements**: FR18 of harden-verification-integrity
**Notes**: A tip above the register is the open round's range the mid-round admission took ("Factory register ref"); the salvage commit is the closing commit over it (design D22).

#### Scenario: The range above the register is judged before the register moves over it
- **WHEN** the branch tip stands above the register and a commit of that range breaks the gnome range rule
- **THEN** the salvage lands nothing, neither the branch nor the register moves, and the task is aborted as for any boundary violation

#### Scenario: A branch that left its register takes no salvage
- **WHEN** the registered commit is not an ancestor of the branch tip, or the clone holds no register for the task
- **THEN** the salvage lands nothing, neither ref moves, and the failure names the pair it read

#### Scenario: Only the mid-round admission moves the branch alone
- **WHEN** the production sources are scanned for a ref update of a task branch that leaves its register out
- **THEN** the mid-round admission and the creation of an absent branch are the only ones found

## REMOVED Requirements

### Requirement: Sandboxed round protocol: snapshot and state commits
**Reason**: The state commit is no longer written through the round box, which is stopped before the checks (design D13, D19), and three scenarios describe a write that no longer exists; a scenario cannot be dropped through MODIFIED, so the protocol is restated as "Sandboxed round protocol: a snapshot in the box, a state commit in the factory clone" of this capability. Fate of each scenario:
- "Verification judges the attempt commit" — moved, title kept, to "Sandboxed round protocol: a snapshot in the box, a state commit in the factory clone".
- "Interrupted verification resumes without burning an attempt" — moved, title kept, to the same requirement.
- "The snapshot subject is read at the register only" — moved, title kept, to the same requirement.
- "Daemon-inserted commit is caught by the parent-check" — dropped by design D19: the state commit's parent is chosen by the factory in its own clone, and a commit made in the box after the snapshot is never harvested; the promise is kept, stronger, by "A process left in the box cannot alter the round's record".
- "Tampered state file is caught by read-back" — dropped by design D19: `state.json` is never written into the box, so there is nothing to read back; the same new scenario states the promise.
- "Every check reads the attempt commit its own way" — moved, title kept, to the same requirement.
- "A tampered round trace is caught by read-back" — dropped by design D19: the trace is never written into the box; the same new scenario states the promise.
- "task.json never crosses the environment channel" — moved, title kept, to the same requirement.
- "The state commit sits on the round's last pending commit" — moved, title kept, to the same requirement; the commit is no longer a harvested one.
**Migration**: none; the branch shape of a round is unchanged.
