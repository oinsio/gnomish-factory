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

### Requirement: Factory register ref
The factory SHALL keep, per task, the ref `refs/gnomish-factory/<task>` in origin and in its clone, naming its latest closing commit: STARTED, a round's state commit, a snapshot, an outcome, an approval, an appended decision, a salvage, an operator admission, the cleanup. Every push of a task SHALL carry the branch and the register in one atomic push; a mid-round push or harvest SHALL move no register. Every touchpoint fetch of the branch SHALL fetch the register with it, atomically.
**Implements**: FR10, FR11 of fix-terminal-receipt-convergence; FR13, NFR-S2 of tighten-spec-contract; FR21, FR22 of harden-verification-integrity
**Notes**: The register is the factory's trust anchor on the branch: a commit id is content-addressed, and only a factory closing push moves the ref (design D13 of tighten-spec-contract).
**Notes**: A mid-round push sends the register at the closing commit it already names, so origin's register is never behind a closing commit origin's branch contains (design D25 of harden-verification-integrity).
**Notes**: In host mode the gnome shares the clone and can move the ref; the host tier carries no integrity claim (design D19), and the register there is a detection.

#### Scenario: Branch and register land together
- **WHEN** a closing commit is pushed
- **THEN** origin's task branch and register both name the new commit, or neither moved — a refusal of either ref lands nothing

#### Scenario: A mid-round push leaves the register
- **WHEN** a mid-round push or an admitted harvest pushes the branch
- **THEN** the register at origin and in the clone still names the previous closing commit, and the same atomic push carried it

#### Scenario: The register follows every closing commit
- **WHEN** any factory closing commit lands — STARTED, state, snapshot, outcome, approval, decision, salvage or cleanup
- **THEN** after its push the register and the branch tip are the same commit, on a bare origin, for every closing path of both media

#### Scenario: Killed between admission and push
- **WHEN** an instance dies after the admission moved the branch locally and before its push
- **THEN** the next pickup fetches the register and the branch from origin, the register names the last closing commit, and the next harvest re-admits the range as an ordinary open round

#### Scenario: The touchpoint fetch carries the register
- **WHEN** a pickup, a status read or a reconcile fetches the task branch from origin
- **THEN** the same transfer fetches the register, and the branch is never guessed: a non-ancestor register classifies it `Unknown`, a register origin does not carry leaves it `Unregistered`

#### Scenario: A third party's fetch brings the branch without its register
- **WHEN** an operator's `git fetch`, a `git pull` or an IDE's periodic fetch lands a task branch as a remote-tracking ref in the factory clone
- **THEN** the clone holds no register for it, the branch classifies `Unregistered` on a local read, and the next factory touchpoint of that task — a locate, a `status <task>`, or the `serve` janitor's branch pass — fetches the register in place and classifies the branch by its content

#### Scenario: A rejected branch update leaves the register unmoved
- **WHEN** a touchpoint fetch cannot write the branch's remote-tracking ref in the clone (a ref stands under its name, or another writer moved it under the fetch)
- **THEN** neither the tracking ref nor the register moves, and the fetch reports the rejection

#### Scenario: The reconcile brings the register forward
- **WHEN** the clone's task branch equals or is ahead of origin's, and origin's register is on that line while the clone holds no register or an ancestor of origin's
- **THEN** the reconcile moves the clone's register to origin's in one ref transaction that verifies the branch unmoved

#### Scenario: A register ahead of origin's is never rolled back
- **WHEN** the clone's register is ahead of origin's on one line — a closing push that was lost, on a branch pushed before every push carried the pair
- **THEN** the reconcile leaves the clone's register naming its own closing commit

#### Scenario: A mid-round push delivers a lost closing commit with its register
- **WHEN** a closing push was lost and a mid-round push follows
- **THEN** origin's branch holds that closing commit and origin's register names it, on a bare origin, for both media

### Requirement: Best-effort push
After every round commit, and after every task lifecycle commit a mode records, the adapter SHALL push the task branch best-effort: durability is the recorded branch state, and a failed push logs WARN and work continues. The first push of a newly created task branch is the one exception: it is load-bearing.
**Implements**: FR11 of add-git-workflow; FR5, FR21 of add-sandbox-core; FR1, FR2, FR6, NFR-O1 of fix-lifecycle-push; FR7 of harden-task-branch-contract; FR21 of harden-verification-integrity
**Notes**: The first push's retries are an infrastructure budget, not the bounded re-attempt that bound-subprocess-commands forbids spending on an interrupted or timed-out invocation.

#### Scenario: First push of a new branch is load-bearing
- **WHEN** the first push of a newly created task branch fails and its bounded retries are exhausted
- **THEN** the take aborts before any round starts, and no work executes on a branch origin has never seen

#### Scenario: Push failure does not stop work
- **WHEN** origin is unreachable after a round commit
- **THEN** a WARN is logged and the next round starts normally

#### Scenario: Gnome commit triggers a push
- **WHEN** the gnome commits mid-round in host mode and the next tool event is observed
- **THEN** the adapter pushes the task branch best-effort

#### Scenario: Mid-round tip movement in a box is pushed
- **WHEN** the gnome commits mid-round inside the environment and the rate-limited poll observes the moved tip
- **THEN** the adapter harvests the branch through the admission gate and pushes what it admitted best-effort, in the atomic push that carries the register unmoved

#### Scenario: Completion reaches origin without human involvement
- **WHEN** a task ends `Completed` with an origin remote configured, in host or sandboxed mode
- **THEN** after the outcome and cleanup commits are created the branch is pushed, and the origin tip equals the local tip with no manual push

#### Scenario: Park commit is pushed before the tracker signal
- **WHEN** a host-mode task parks (Escalated or Paused) and its outcome commit with the pending marker is recorded
- **THEN** the push attempt for that commit completes before the terminal tracker write is issued

#### Scenario: Lifecycle push failure stays best-effort
- **WHEN** origin is unreachable while a lifecycle commit after the first push is recorded
- **THEN** one WARN names the task, branch, and lifecycle event, the lifecycle operation still succeeds, and the run continues

#### Scenario: Local-only runs stay silent
- **WHEN** a task runs its whole lifecycle in a clone with no origin remote
- **THEN** no push is attempted at any lifecycle commit and no warning is logged

#### Scenario: A failed harvest skips the push
- **WHEN** a sandboxed harvest that precedes a push fails
- **THEN** the push is skipped with a WARN and work continues

#### Scenario: An undeliverable attempt commit fails an external check as infrastructure
- **WHEN** a stage declaring external checks cannot deliver its attempt commit to origin
- **THEN** delivery, a verified precondition of the poll loop (see stage-engine), fails and the check classifies as an infrastructure failure instead of expiring as a poll timeout

#### Scenario: Each lifecycle operation pushes once
- **WHEN** a mode records an appended resume decision, a terminal outcome, the `Completed` cleanup commit, or the tracker-write-confirmed commit, in host or sandboxed mode
- **THEN** exactly one best-effort push follows that lifecycle operation

#### Scenario: Completion pushes around the tracker write
- **WHEN** a task ends `Completed`
- **THEN** the outcome commit is pushed before the terminal tracker write and the cleanup commit is pushed after it — two lifecycle operations, two pushes

#### Scenario: A timed-out first push that landed counts as success
- **WHEN** the first push of a new task branch times out and the ref did land on origin
- **THEN** before any re-push the retry loop re-checks the remote tip within its own bound and treats the confirmed ref as success

#### Scenario: One owner pushes after lifecycle commits
- **WHEN** a caller records a lifecycle commit
- **THEN** the push comes from the lifecycle operation itself, and no caller issues a lifecycle push of its own

### Requirement: Push safety rules
Push SHALL be the adapter's monopoly, coded in factory logic — never expressed as rules for the gnome: credentials are not exposed to the agent and prompts contain nothing about push.
**Implements**: NFR-S1 of add-git-workflow; FR5, NFR-S1 of add-sandbox-core; FR21 of harden-verification-integrity

#### Scenario: Non-fast-forward never escalates to force
- **WHEN** a push is rejected as non-fast-forward
- **THEN** the adapter logs WARN and does not retry with `--force`

#### Scenario: No push machinery inside the box
- **WHEN** a sandboxed round runs
- **THEN** the environment holds no push credentials and no remote address, and the only path to origin is the factory-side push after harvest

#### Scenario: Push names exactly the task branch
- **WHEN** the adapter pushes a task branch
- **THEN** it pushes exactly the task branch `gnomish/<task>` and the task's register to `origin`, in one atomic push, never with `--force`

#### Scenario: A host mid-round push checks the branch first
- **WHEN** a host-mode mid-round push is about to run
- **THEN** it runs only if HEAD is on the task branch and the old tip is an ancestor of it

#### Scenario: A refused mid-round harvest leaves the verdict to the round boundary
- **WHEN** a sandboxed mid-round harvest is refused — not fast-forward, or the admission inspection rejects a commit in the fetched range
- **THEN** the push is skipped with a WARN, the branch tip is unchanged, nothing refused becomes durable, and the authoritative verdict is the boundary violation the round close reports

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
A container salvage SHALL read the branch tip and the register together and SHALL land only when the tip is the registered commit or descends from it. It SHALL judge the whole range above the register as a gnome range before its commit moves the register over it, and SHALL land through the one owner of the pair's writes.
**Implements**: FR18 of harden-verification-integrity
**Notes**: A tip above the register is the open round's range the mid-round admission took ("Factory register ref"); the salvage commit is the closing commit over it (design D22). The judgement every such commit owes is the requirement "A range above the register is judged by whoever closes it".

#### Scenario: The range above the register is judged before the register moves over it
- **WHEN** the branch tip stands above the register and a commit of that range breaks the gnome range rule
- **THEN** the salvage lands nothing and neither the branch nor the register moves; at a resume the task is parked once with the violation as its diagnosis and no abort is recorded, and inside a round the engine aborts it as for any boundary violation

#### Scenario: A violation at a revocation stop writes no park
- **WHEN** a container run lost its claim and the salvage of its revocation stop meets a range or box content that breaks the gnome range rule
- **THEN** nothing lands, the box is kept, the stop posts its one note naming the violation and releases the claim, and the task is neither parked nor counted as aborted by this instance

#### Scenario: A branch that left its register takes no salvage
- **WHEN** the registered commit is not an ancestor of the branch tip, or the clone holds no register for the task
- **THEN** the salvage lands nothing, neither ref moves, and the failure names the pair it read

### Requirement: The register moves forward under its own expected value
Every write of a task's register in a clone SHALL be one ref transaction naming the expected value of the branch and of the register, both from one reading of the pair, and SHALL set the register only to a descendant of the commit it named. The one exception SHALL be the discard of a diverged local line under a tenure, which sets the register to origin's observed one and names both values in its event.
**Implements**: FR19 of harden-verification-integrity
**Notes**: One class owns every ref transaction over a task branch; the branch moves without its register only at a mid-round admission and at the creation of an absent head (design D23).

#### Scenario: A register write that lost its reading lands nothing
- **WHEN** the register moved between a writer's reading of the pair and its ref transaction
- **THEN** neither the branch nor the register moves, and the writer reads the pair again

#### Scenario: A fetched register below the clone's is not written
- **WHEN** a reconcile observes origin's register as a strict ancestor of the clone's
- **THEN** the clone's register stays, and one warning names both values

#### Scenario: The branch moves alone in two named places
- **WHEN** the production sources are scanned for the callers of a move of a task branch that leaves its register out
- **THEN** the mid-round admission and the creation of an absent head are the only ones found, and one file builds every ref transaction over a task branch

### Requirement: Origin's pair is acted on only as observed
A decision that writes a task's branch or register from origin's state SHALL use only what that touchpoint's own fetch landed. When the fetch did not deliver, the factory SHALL move neither ref, adopt no branch and park no task for it, and SHALL say that origin was not observed. The fetch SHALL land origin's branch whether or not it fast-forwards. When origin answered that it carries no register, the clone's fetched copy of one SHALL be removed in the same step.
**Implements**: FR20 of harden-verification-integrity
**Notes**: A remote-tracking ref is a copy with no date: a plain `git fetch` moves the tracking branch and never the fetched register (design D24).

#### Scenario: A tracking ref another fetch moved decides nothing
- **WHEN** a plain `git fetch` moved the tracking branch ahead of the local one and the reconcile's own fetch fails
- **THEN** neither the branch nor the register moves, one line says origin was not observed, and the run continues on the clone's pair

#### Scenario: A rewritten origin branch is observed
- **WHEN** origin's task branch no longer descends from the tip the clone's remote-tracking ref holds, and a touchpoint fetches it
- **THEN** the fetch lands origin's tip and answers it as observed, with a local branch and with none, and no pickup of that clone answers "not observed" for it

#### Scenario: A failed fetch parks no task
- **WHEN** a take finds a task branch only as a remote-tracking ref and its touchpoint fetch does not deliver
- **THEN** no head is created, the task is not quarantined as `Unregistered`, and the claim returns to the pool

#### Scenario: A register origin no longer carries leaves no copy behind
- **WHEN** origin answers that it carries no register for the task and the clone holds a fetched copy of one
- **THEN** the fetched copy is removed and the clone's own register is unchanged

#### Scenario: A clone register survives an origin that lost its own
- **WHEN** the local branch is behind origin's, origin carries no register, and the clone's register is on origin's line
- **THEN** the branch moves to origin's tip, the clone's register stays, and the next push restores origin's register

### Requirement: An operator's edits land as a commit the factory writes
`gnomish admit <task>` SHALL close a foreign range — commits pushed onto a parked task's branch — with one commit the factory writes on the tip, with the register, after judging the range as a gnome range in both modes, and SHALL push the pair. It SHALL refuse a task with no foreign range and a range that fails the judgement, moving neither ref, and SHALL leave `task.json` and `state.json` as registered.
**Implements**: FR22 of harden-verification-integrity
**Notes**: The shape and the park of a pickup that meets it are the task-branch contract's ("A range above a parked register is a foreign range"); the command is the operator's way through it (design D27, D28).

#### Scenario: An admitted range passes the next resume
- **WHEN** an operator pushes commits that edit files of a parked task onto its branch, runs `gnomish admit` for it, and the task is resumed
- **THEN** the branch tip before the resume is a commit the factory wrote whose only parent is the tip it found and whose trailer names the registered commit the range stood on and the tip it ended at, the branch and the register both name it at origin, and the resume proceeds

#### Scenario: A task with no foreign range takes no admission
- **WHEN** `gnomish admit` is run for a task that is not parked, or for a parked task whose tip is its registered commit
- **THEN** neither ref moves and the command says which of the two it found

#### Scenario: A range that fails the judgement is refused
- **WHEN** the range holds a merge commit, a commit with a `gnomish: ` subject, or a change under `.gnomish-task/` outside `decisions/`
- **THEN** nothing lands, neither ref moves, and the command names the commit and says to remove it from origin's branch

#### Scenario: An admission run twice lands once
- **WHEN** `gnomish admit` is run again for a range it already closed, or is killed after its ref transaction and run again
- **THEN** no second commit is written, and the pair is pushed if origin lacks it

### Requirement: A range above the register is judged by whoever closes it
Every commit that moves a task's register over a non-empty range above it SHALL be preceded, in the same step, by one inspection of that whole range as a gnome range: a lifecycle commit and a salvage as much as a closing admission. A range that fails SHALL be a boundary violation with neither ref moved; a range the clone took from origin SHALL be reported as not admitted by this clone. Host mode is exempt by name.
**Implements**: FR18 of harden-verification-integrity
**Notes**: The judgement is a value only the range inspection produces, and every move of the register takes it (design D26); host mode's exemption is NG3 and NG10 of the proposal.
**Notes**: The one commit that closes a range that failed is the task's `Aborted` outcome, built from the registered envelope (design D18 of tighten-spec-contract).

#### Scenario: A foreign commit at origin is refused by the resume's first closing commit
- **WHEN** a merge commit is pushed to origin's task branch above the register of a task whose round a kill left open, and another instance resumes the task in container mode
- **THEN** the resume's lifecycle commit lands nothing, neither the branch nor the register moves, the boundary violation names the commit and says the range was not admitted by this clone, and the task is parked for a human once, with no abort recorded

#### Scenario: The abort of a refused range takes nothing from it
- **WHEN** a range above the register fails the inspection and the task is aborted for it
- **THEN** the `Aborted` outcome commit stands on the tip, its envelope is the registered one, and the branch and the register both name it

#### Scenario: A clean admitted range passes the resume
- **WHEN** the tip stands above the register by a range a mid-round admission took, and a resume writes its lifecycle commit
- **THEN** the commit lands on the tip, and the branch and the register both name it

#### Scenario: A closing commit on the register inspects nothing
- **WHEN** a closing commit is written while the tip is the registered commit
- **THEN** no range inspection runs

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
