# Spec Delta: lifecycle/task-branch-contract

## ADDED Requirements

### Requirement: A resumable shape is judged from the recorded visit opening
For a run with no recorded outcome at a stage, the run state SHALL be `InProgress` when a round is
recorded, `Answered` when none is and the current visit was opened by a decision, and `Created`
otherwise. The opening SHALL be read from the state file's visit record
and from nothing else.
**Implements**: FR3 of model-task-run-aggregate

#### Scenario: A visit a decision opened with no round is Answered
- **WHEN** the tip records no outcome, no round, and a visit whose `openedBy` is `decided`
- **THEN** the shape is `Answered`

#### Scenario: A visit a bare return opened is Created though an older decision exists
- **WHEN** the tip records no outcome, no round, a visit whose `openedBy` is `resumed`, and a decision from an earlier visit
- **THEN** the shape is `Created`

#### Scenario: The corrected state takes the same resume route
- **WHEN** a pickup meets the tip of "A visit a bare return opened is Created though an older decision exists"
- **THEN** it resumes the task at the recorded stage, as it does for an `Answered` tip

#### Scenario: A run that just advanced or was just approved is InProgress
- **WHEN** the tip records no outcome, a visit whose `openedBy` is `advanced` or `approved`, and rounds of an earlier visit only
- **THEN** the run state is `InProgress`, as it was before the visit was recorded

## MODIFIED Requirements

### Requirement: Total branch-shape classification
A classifier SHALL map any task branch to exactly one shape: `Bare`, `Unregistered`, `ForeignRange`, `UnsupportedVersion`, `Corrupt(reason)`, `Unknown`, `Delivered`, or a readable run. A readable run SHALL carry one run state, answered by the task run: `Created`, `InProgress`, `Answered`, `AwaitingApproval`, `Parked`, `Aborted` or `CompletedUncleaned`. Both sets SHALL be sealed, so readers switch with no default.

The happy path and the quarantined group:

```mermaid
stateDiagram-v2
    [*] --> Bare: branch ref created
    Bare --> Created: STARTED commit
    Created --> InProgress: round recorded
    InProgress --> AwaitingApproval: manual stage passed
    AwaitingApproval --> InProgress: approval write
    InProgress --> Parked: escalated outcome
    InProgress --> Aborted: aborted outcome
    Aborted --> InProgress: resumed write
    Parked --> Answered: decision appended
    Parked --> InProgress: resumed write
    Answered --> InProgress: resume
    InProgress --> CompletedUncleaned: Completed outcome
    CompletedUncleaned --> Delivered: cleanup + finish
    Delivered --> [*]
    state "Quarantine on first classification" as Q {
        Corrupt
        UnsupportedVersion
        Unknown
    }
    state "Not yet fetched" as U {
        Unregistered
    }
    U --> InProgress: touchpoint fetch lands the register (any shape, by its content)
    state "Awaiting the operator's admission" as F {
        ForeignRange
    }
    Parked --> F: commits pushed above the register
    Aborted --> F: commits pushed above the register
    AwaitingApproval --> F: commits pushed above the register
    F --> Parked: operator admission, or the range removed at origin (the shape it had)
    note right of U: still no register after the read: quarantined on a claimed take
```
**Implements**: FR10 of fix-terminal-receipt-convergence; FR11 of make-checkpoint-gate-durable; FR1, FR3, FR15, NFR-R2 of harden-task-branch-contract; FR1, FR2 of fix-claim-epoch-fence; FR14, NFR-R4 of fix-operator-blockers; FR1, FR2 of split-long-spec-requirements; FR23 of harden-verification-integrity; FR15, FR16, G8 of model-task-run-aggregate
**Notes**: Where the registered commit comes from is the requirement "Classification reads the factory register".
**Notes**: The seven shape names and the seven run state names are the canonical vocabulary every other artifact of this contract refers to rather than restates; a scenario written before model-task-run-aggregate that says "the shape is `Parked`" names a readable run in that state.
**Notes**: The distinct `UnsupportedVersion` shape is what lets a version diagnosis name the version rather than a parse failure.
**Notes**: The classifier reads the registered commit's envelopes, file set and versions and the tip's relation to it, and asks the run those envelopes hold for its state.

#### Scenario: Every generated tip classifies to exactly one shape
- **WHEN** property-generated branch tips (arbitrary file subsets, envelope versions and positions) are classified
- **THEN** each input yields exactly one named shape and no input throws

#### Scenario: A gate classifies by its position, not by the park
- **WHEN** a tip's `state.json` position is `AwaitingApproval(stage)` and its `task.json` outcome is null, `paused`, or a stale earlier outcome
- **THEN** the shape is `AwaitingApproval` in all three cases, and never `InProgress` or `Parked`

#### Scenario: Pre-contract tip is a legal initial shape
- **WHEN** the tip carries a `task.json` that records no outcome, and no `state.json`
- **THEN** the shape is `Created` and resume starts the first stage from scratch

#### Scenario: An outcome recorded without a state file is Unknown
- **WHEN** the tip carries a `task.json` that records an outcome, and no `state.json`
- **THEN** the shape is `Unknown`, its diagnosis says that `task.json` records an outcome without `state.json`, and it is never `Created`, `Parked` or `CompletedUncleaned`

#### Scenario: Unsupported envelope version is its own shape, not a parse failure
- **WHEN** a state file at the tip declares an envelope version the factory does not support
- **THEN** the tip classifies as `UnsupportedVersion` with a diagnosis naming the file, the observed version, and the supported range — on every reading path including take and serve — and never as `Corrupt` or `Unknown`

#### Scenario: A tip stamped by an earlier tenure classifies by its content
- **WHEN** a task is reclaimed and its tip commit carries a claim epoch older than the new claim's
- **THEN** the shape is the one the tip's files and envelopes describe — `Parked`, `Aborted`, `AwaitingApproval`, `Answered`, `InProgress`, `CompletedUncleaned`, `Created`, or `Delivered` — and the reclaim routes on that shape

#### Scenario: A cleanup commit inherited from the base does not deliver a live task
- **WHEN** an earlier task's delivered branch was merged into the base with its history, and a new task forked from that base is parked, in progress or freshly created
- **THEN** the new task classifies by its own content — `Parked`, `InProgress` or `Created` — and never as `Delivered`, on every reading path including `status`, take and serve

#### Scenario: A base merged into a live task after it started does not deliver it
- **WHEN** a base holding an earlier task's cleanup commit is merged into a live task branch after the task started
- **THEN** the live task does not classify as `Delivered`

#### Scenario: A branch ref with no STARTED commit is Bare
- **WHEN** the task branch ref exists but carries no STARTED commit
- **THEN** the shape is `Bare`, and the branch has no delivery whatever its history holds

#### Scenario: A started branch with no completed round is Created
- **WHEN** the STARTED commit is present, no round has completed, and no decision is recorded
- **THEN** the shape is `Created`

#### Scenario: A run underway is InProgress
- **WHEN** rounds are recorded, no outcome is recorded, and the position is at a stage or the pipeline end
- **THEN** the shape is `InProgress`

#### Scenario: An outcome awaiting a human at a non-gate position is Parked
- **WHEN** an escalated outcome, or a paused outcome, is recorded at a non-gate position, with or without the pending-write marker
- **THEN** the run state is `Parked` in both cases — the marker is a fact of the run, not a separate state

#### Scenario: An appended decision with the outcome cleared is Answered
- **WHEN** the human's decision is appended and the outcome cleared, with no round run since
- **THEN** the shape is `Answered`, and the branch is resumable

#### Scenario: A recorded completion awaiting cleanup is CompletedUncleaned
- **WHEN** a `Completed` outcome is recorded and the cleanup is still pending
- **THEN** the shape is `CompletedUncleaned`

#### Scenario: A cleanup commit in the task's own history is Delivered
- **WHEN** the cleanup commit is found in the task's own history and further commits follow it
- **THEN** the shape is `Delivered` — the post-cleanup commits are tolerated

#### Scenario: Unreadable or self-contradictory content is Corrupt
- **WHEN** a tip's content is unreadable or self-contradictory
- **THEN** the shape is `Corrupt(reason)`, the reason naming the offending file and the observed versus expected content

#### Scenario: A legal but unrecognized combination is Unknown
- **WHEN** a tip's files form a legal combination this contract does not recognize
- **THEN** the shape is `Unknown`

#### Scenario: A tip without its register is Unregistered, not Unknown
- **WHEN** the tip carries a factory envelope and the clone holds no `refs/gnomish-factory/<task>` for the task — as an operator's or an IDE's `git fetch`, or a `git clone`, leaves a task branch
- **THEN** the shape is `Unregistered`, its diagnosis names the register and the command that fetches it, its recovery owner is the touchpoint fetch, and it is never `Unknown`

#### Scenario: A fetched register reclassifies an Unregistered branch by its content
- **WHEN** the touchpoint fetch lands origin's register for an `Unregistered` branch
- **THEN** the branch classifies by that register as any other branch does, and a second fetch changes nothing

#### Scenario: An unsupported version never reads as its closest legal shape
- **WHEN** an envelope at the tip declares an unsupported version while the rest of the tip resembles a legal shape
- **THEN** the shape is `UnsupportedVersion`, never the closest legal match

#### Scenario: No shape name collides with a domain type
- **WHEN** the names of the shapes and of the run states are compared with the domain types
- **THEN** each run state is declared once, by the task run, and the classifier declares no name of its own for one; the run state of an escalation that waits is `Parked` (never `Escalated`, a `TaskOutcome` variant) and the run state of a landed decision is `Answered` (never `Decision`, the human's answer record); and no name of a shape that is no run is the name of a `TaskOutcome` variant or of a `Position`

#### Scenario: An unreachable environment is the classifier's only error
- **WHEN** git or the daemon is unreachable while a tip is read for classification
- **THEN** the failure surfaces as an infrastructure error that retries under the existing policy without burning a quality attempt; no content ever makes the classifier throw

#### Scenario: An aborted outcome is Aborted
- **WHEN** an aborted outcome is recorded at a non-gate position
- **THEN** the run state is `Aborted`, never `Parked`, and its recovery owner and disposition are those of `Parked`

#### Scenario: The classifier and a resume read one run
- **WHEN** the classifier and a resume load read the same registered commit of a readable branch
- **THEN** the run state the classifier reports is the state of the run the resume loads, for every run state

### Requirement: One recovery owner per shape
Each shape that is no readable run, and each run state, SHALL have exactly one recovery owner — the component responsible for converging it to a clean expected state. Recovery SHALL be idempotent and convergent.
**Implements**: FR11, NFR-R1, NFR-R2 of make-checkpoint-gate-durable; G1, G2, NFR-R1 of harden-task-branch-contract; FR3, FR5, FR8, NFR-R1 of fix-envelope-medium; FR15 of model-task-run-aggregate
**Notes**: A working copy the factory keeps between pickups is a staging area for the next write, not an input to any recovery decision.

#### Scenario: Recovering a recovered state is a no-op
- **WHEN** a shape's recovery runs and then runs again on the resulting state
- **THEN** the second run changes no branch content, no tracker state, and reports nothing to repair

#### Scenario: A gate with a lost park is re-delivered, never run
- **WHEN** a tip classifies as `AwaitingApproval` with `outcome` null and any instance picks the task up
- **THEN** the pickup records the `paused` outcome, delivers the park, runs no stage, and a second pickup of the resulting tip changes nothing

#### Scenario: A stale approval refuses
- **WHEN** the approval write is asked to open a gate whose stage differs from the tip's recorded `AwaitingApproval(stage)`, or the tip is no longer at a gate
- **THEN** the write refuses with a diagnosis naming the tip's actual position and lands no commit

#### Scenario: Kill mid-recovery converges on the next pickup
- **WHEN** a recovery is killed after any of its durable steps
- **THEN** the next pickup classifies the frozen state to a named shape whose recovery completes the work

#### Scenario: The instance that froze the state converges it
- **WHEN** an instance dies with its working copy ahead of or behind the branch tip and the same
  instance picks the task up again with that working copy still in place
- **THEN** classification and recovery read the tip, the working copy's state does not change the
  route taken, and the branch converges to the same shape another instance would have produced

#### Scenario: A working-copy read on a recovery path fails the build
- **WHEN** a recovery-path component reads a factory-owned envelope file from the working copy
  instead of through the tip reader
- **THEN** the architecture gate fails the build naming the file and the owner to route through

#### Scenario: The gate's owner re-delivers the park where no tracker exists
- **WHEN** a tip classifies as `AwaitingApproval` and the run that picks it up has no tracker
- **THEN** the stage engine's run entry records the `paused` outcome if `task.json` lacks it, prints the stop, and runs no stage

#### Scenario: Only the approval write opens a gate
- **WHEN** a tip classifies as `AwaitingApproval`
- **THEN** no recovery advances it; the gate opens only through the approval write, which a human's return or `--resume` performs

#### Scenario: A stale resumed write refuses
- **WHEN** the resumed write is asked to clear an outcome the tip no longer records
- **THEN** the write refuses and lands no commit

#### Scenario: A pickup routes a readable run by its state with no catch-all
- **WHEN** a pickup meets a readable run in each run state in turn
- **THEN** each state has its own route, and a run state added later fails the build until the pickup names it

### Requirement: A range above a parked register is a foreign range
A tip above a registered commit whose run is `Parked`, `Aborted` or `AwaitingApproval` SHALL classify as `ForeignRange`, in both modes. A claimed pickup SHALL park such a task on the first classification after its reconcile with origin, with no lifecycle commit and no abort counted, naming the range and the admitting command. A range refused at a resume while a round was open SHALL park the same way. A container clone SHALL keep a foreign range only while origin holds it.
**Implements**: FR23 of harden-verification-integrity; FR16 of model-task-run-aggregate
**Notes**: `Answered` is not such a state: the first round after an answer runs on the decision commit.
**Notes**: While an outcome is recorded or a gate is closed no factory writer moves the branch without its register, so the range is someone else's by the factory's own record (design D28); the admission is git-task-persistence, "An operator's edits land as a commit the factory writes".

#### Scenario: Commits pushed onto a parked task's branch are a foreign range
- **WHEN** the registered commit classifies as `Parked`, `Aborted` or `AwaitingApproval` and the branch tip descends from it and is not equal to it
- **THEN** the shape is `ForeignRange` with a diagnosis naming the register and the tip, on every reading path including `status`, take and serve, and never `Parked`, `Aborted`, `AwaitingApproval` or `Unknown`

#### Scenario: A round open on an answered register is not a foreign range
- **WHEN** a run is killed in the first round after an answer, with gnome commits admitted above the decision commit the register names
- **THEN** the shape is `Answered`, never `ForeignRange`, and the next pickup resumes the task

#### Scenario: A push the clone had not fetched is met after the reconcile
- **WHEN** an operator pushes commits onto a parked task's branch at origin, the clone's local branch still stands at its register, and an instance claims the returned task
- **THEN** the pickup's reconcile adopts origin's line, the shape read after it is `ForeignRange`, and the task is parked before any lifecycle commit or push of that pickup

#### Scenario: An unadmitted range parks the pickup once
- **WHEN** an operator pushes commits onto a parked task's branch, returns the task to work without an admission, and an instance claims it
- **THEN** no lifecycle commit lands, neither ref moves, the task is parked for a human with a diagnosis naming the register, the tip and `gnomish admit`, and no abort is recorded

#### Scenario: A second pickup of the same range parks the same way
- **WHEN** the task is returned to work again with the range still above the register
- **THEN** the pickup parks it with the same diagnosis, and the abort accounting is as it was before the first pickup

#### Scenario: A range removed at origin leaves the container clone
- **WHEN** a container clone adopted a foreign range, the operator removes it from origin's branch, and an instance claims the task again
- **THEN** the clone's branch stands at origin's tip, one WARN names the tip it left, the shape is the registered commit's, and no push delivers the removed commits to origin

#### Scenario: A host worktree keeps a range origin does not hold
- **WHEN** a host worktree's branch holds commits above a parked register that origin does not hold
- **THEN** the branch is not moved, and a claimed pickup parks the task as a foreign range

#### Scenario: A resume without a tracker refuses a foreign range
- **WHEN** `gnomish run --resume` is started for a task whose branch classifies as `ForeignRange` after its reconcile
- **THEN** no lifecycle commit lands, neither ref moves, and the command ends with the diagnosis and an exit code of its own
