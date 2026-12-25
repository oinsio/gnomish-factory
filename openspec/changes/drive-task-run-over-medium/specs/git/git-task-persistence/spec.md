# Spec Delta: git/git-task-persistence

## MODIFIED Requirements

### Requirement: Origin reconciliation at task touchpoints
At resume start and at a run's terminal boundary, the factory SHALL compare the local task-branch tip with the origin branch tip (one remote-refs read) and, when origin is missing the branch or holds a strict ancestor of the local tip, push best-effort, so that a push missed by an earlier crash or outage is delivered by the next instance that touches the task, whichever machine it runs on. No periodic or background reconciliation is introduced.
**Implements**: FR3, NFR-R1, NFR-O1, NFR-C1 of fix-lifecycle-push; FR10, FR13 of drive-task-run-over-medium

#### Scenario: A missed terminal push is healed on resume
- **WHEN** an instance crashed after committing a terminal outcome but before its push landed, and any instance later resumes the task
- **THEN** the resume's touchpoint check finds origin behind and pushes the branch best-effort before the run proceeds

#### Scenario: Reconciliation never blocks the run
- **WHEN** the touchpoint check cannot reach origin
- **THEN** one WARN is logged and the resume or terminal path continues unchanged

#### Scenario: Up-to-date origin costs one read
- **WHEN** a touchpoint check runs and origin already holds the local tip
- **THEN** no push is attempted and the check's only remote interaction was the single refs read

#### Scenario: A parking terminal boundary spends no second read
- **WHEN** a run's terminal outcome is a park (Escalated or Paused), so the delivery fence runs over the same branch tip immediately afterwards
- **THEN** the terminal-boundary reconciliation is skipped and the fence's refs read is the boundary's only one; a `Completed` or `Aborted` boundary, which runs no fence, still reconciles

#### Scenario: Each touchpoint compares its own mode's tip
- **WHEN** the touchpoint check runs in host mode or in sandboxed mode
- **THEN** the local tip it compares is the tip of the task branch in the factory clone, which is the tip each mode's writes land on

#### Scenario: A failed catch-up push degrades to a warning
- **WHEN** the touchpoint check finds origin behind and the catch-up push fails
- **THEN** one WARN is logged and the resume or terminal path continues unchanged

#### Scenario: A catch-up push says origin was behind
- **WHEN** the touchpoint check finds origin behind and pushes
- **THEN** the log says that origin was behind

#### Scenario: No origin remote makes the check a no-op
- **WHEN** the clone has no origin remote
- **THEN** the touchpoint check reads nothing, pushes nothing and logs nothing

#### Scenario: A park without a claim runs no terminal reconciliation
- **WHEN** a manual run parks a task, in host mode or in sandboxed mode
- **THEN** the park's recording push is its only delivery, and no terminal-boundary reconciliation and no fence run

#### Scenario: A run that failed out of the engine is no terminal boundary
- **WHEN** a run ends with a failure that records no ending
- **THEN** no terminal-boundary reconciliation runs, in host mode or in sandboxed mode

### Requirement: Delivery fence before a park's tracker write
Before the terminal tracker write of a park (Escalated or Paused), in host mode and in sandboxed mode, the factory SHALL verify the task branch tip is delivered to origin using the same delivery protocol external checks apply to attempt commits: a remote-tip ancestry check first, then a push with one bounded re-attempt on failure.
**Implements**: FR4, FR5, NFR-R2, NFR-O1, UX2 of fix-lifecycle-push; FR9 of drive-task-run-over-medium
**Notes**: Before drive-task-run-over-medium the fence ran in host mode only, and a sandboxed park was reported as delivered.

#### Scenario: Fence delivers before the park lands
- **WHEN** a park's first push attempt failed transiently and the fence's re-attempt succeeds
- **THEN** origin holds the park commit before the tracker's terminal write is issued and the park report carries no replication note

#### Scenario: Fence exhaustion surfaces instead of blocking
- **WHEN** every fence attempt fails against an unreachable origin
- **THEN** the park's tracker write still proceeds, the park report notes that origin is behind, and a WARN records the exhaustion

#### Scenario: No origin, no fence
- **WHEN** a task parks in a clone with no origin remote
- **THEN** the fence performs no remote interaction and the park proceeds exactly as before

#### Scenario: Fence exhaustion leaves the marker to the confirm protocol
- **WHEN** the fence exhausts its bounded attempts during a park
- **THEN** the fence neither blocks, fails nor delays the park beyond those attempts, and the pending-write marker stays governed by the existing confirm protocol alone

#### Scenario: Completed and Aborted outcomes run no fence
- **WHEN** a task ends `Completed` or `Aborted`, in host mode or in sandboxed mode
- **THEN** no delivery fence runs and the outcome's push stays purely best-effort

#### Scenario: A sandboxed park is fenced
- **WHEN** a task parks under a claim in sandboxed mode and origin does not hold the park commit
- **THEN** the fence pushes before the tracker's terminal write, and a fence that fails adds the note that origin is behind to the park report

## ADDED Requirements

### Requirement: A run is closed by one operation
The ending of a run SHALL be recorded and delivered by one operation that is given the ending and whether a claim is held. It SHALL write the outcome commit, then reconcile origin for an ending that is no park, or fence a park under a claim. A park without a claim SHALL be recorded with no owed tracker write.
**Implements**: FR5, FR7, FR8 of drive-task-run-over-medium
**Notes**: The order of the git steps and the names of the touchpoints belong to the git adapter.

#### Scenario: A completion is recorded and then reconciled
- **WHEN** a run is closed with a completion
- **THEN** the `Completed` commit is written with an owed tracker write, and the terminal-boundary reconciliation runs after it

#### Scenario: A park under a claim is recorded and then fenced
- **WHEN** a run is closed with a park and a claim is held
- **THEN** the park commit is written with an owed tracker write, the delivery fence runs after it, and the closing answers the fence's verdict

#### Scenario: A park without a claim owes nothing
- **WHEN** a run is closed with a park and no claim is held
- **THEN** the park commit carries no owed tracker write, and nothing more is asked of origin

#### Scenario: A touchpoint has a name from a closed set
- **WHEN** a reconciliation logs its touchpoint
- **THEN** the word is `resume-start` or `terminal-boundary`, and no caller outside the git adapter supplies it

### Requirement: A host write stages only from a worktree that holds what the record holds
A host-mode write that stages the files of a task worktree SHALL first establish that the tree of the registered commit it reads and the tree of the commit the worktree stands on are equal outside the factory-owned paths. The commit a worktree stands on SHALL move in the same ref transaction as the task branch and the register, or not at all.
**Implements**: FR22 of drive-task-run-over-medium
**Notes**: A writer on bare objects moves the branch without the worktree. The host's own such writers change only factory-owned paths, which every host write restores from the registered commit. A harvested commit of a box changes work files, and a staging over such a worktree would commit its reverse.

#### Scenario: A file another writer added survives the next host write
- **WHEN** a writer on bare objects added a commit with a new work file to a task branch, and a host write of the same task runs next in the same clone
- **THEN** the new file is still on the branch after the host write

#### Scenario: A pending commit keeps the worktree on the record
- **WHEN** a host round landed a pending commit past its worktree, and the round then closes
- **THEN** the closing write stages and lands as before

#### Scenario: Gnome commits keep the worktree on the record
- **WHEN** the gnome committed in the worktree during a host round
- **THEN** the round's closing write stages and lands as before

#### Scenario: A refused transaction moves no stand
- **WHEN** the ref transaction of a host write is refused because the task branch moved
- **THEN** the task branch, the register and the commit the worktree stands on all name what they named before

#### Scenario: A kill before the transaction repeats the write
- **WHEN** the process is killed after a host write staged its files and before its ref transaction
- **THEN** the next write finds the worktree holding what the record holds and builds the same tree

### Requirement: A worktree that lacks content of the record is brought up or refused
When a task worktree does not hold what the record holds, the factory SHALL bring it to the branch tip only when its files hold nothing that the history of the tip lacks. Otherwise the write or the opening SHALL be refused: nothing is staged, nothing is written, and the refusal names the worktree and the two commits. A worktree with no recorded stand SHALL be accepted only when its files equal the tip.
**Implements**: FR23 of drive-task-run-over-medium

#### Scenario: A clean stale worktree is brought up
- **WHEN** a host resume opens a worktree whose files equal the commit it stands on, that commit is in the history of the tip, and a box added work files to the record since
- **THEN** the worktree is brought to the branch tip and the resume goes on

#### Scenario: A worktree that holds an unlanded commit's files is not brought up
- **WHEN** the ref transaction of a host write was refused, another writer then added work files to the record, and the worktree still holds the files of the write that did not land
- **THEN** the files are left as they are and the next write or opening is refused

#### Scenario: A stale worktree with work of its own is refused under a claim
- **WHEN** a take in host mode opens a worktree that lacks work files of the record and holds changes of its own
- **THEN** no salvage commit is written, and the task is parked as `INFRA` with a report that names the worktree and the two commits

#### Scenario: A stale worktree with work of its own is refused in a manual resume
- **WHEN** `gnomish run --resume` in host mode opens such a worktree
- **THEN** nothing is written, the sentence is printed, and the command exits 7

#### Scenario: Discarding the work brings the worktree up
- **WHEN** `gnomish run --resume --discard-work` opens such a worktree
- **THEN** the worktree is brought to the branch tip and the resume goes on

#### Scenario: A clean worktree of an older build gains its stand
- **WHEN** a host resume opens a worktree that records no commit it stands on and whose files equal the tip outside the factory-owned paths
- **THEN** the stand is recorded and the resume goes on

#### Scenario: A worktree of an older build with uncommitted files is refused
- **WHEN** a host resume opens a worktree that records no commit it stands on and holds uncommitted files outside the factory-owned paths
- **THEN** nothing is staged and nothing is written, and the refusal says that committing the files in the worktree or discarding them lets the resume go on

#### Scenario: A worktree added again is a fresh worktree
- **WHEN** a task worktree was removed and added again at the branch tip
- **THEN** the first write records its stand and stages as before
