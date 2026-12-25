# Spec Delta: lifecycle/task-run-drive

## Purpose

How one run of a task is driven from an opened run to its terminal boundary, for `gnomish run`,
`gnomish take` and the slots of `gnomish serve`: the one order of the boundary's steps, the
execution medium and what it answers, and the result a run gives.

## ADDED Requirements

### Requirement: One drive takes a task run to its terminal boundary
Every run of a task SHALL be driven from an opened run to its recorded ending by one sequence, whichever command started it and whichever execution medium it uses. The commands SHALL differ by their claim terms and by how they report the result.
**Implements**: FR1, FR4, NFR-O1, NFR-O2, NFR-P1 of drive-task-run-over-medium
**Notes**: The commands are `run`, `run --resume`, `take` and the slot of `serve`.

#### Scenario: A manual run and a take end a completed task by the same steps
- **WHEN** a task completes under `run` and the same task completes under `take`, in the same execution medium
- **THEN** the task branch receives the same commits in the same order, and the two differ only by the tracker writes of `take`

#### Scenario: A host run and a box run end a parked task by the same steps
- **WHEN** a task parks under `take` on the host and the same task parks under `take` in a box
- **THEN** the task branch and the tracker receive the same writes in the same order

#### Scenario: An ending this change does not name leaves the same trace
- **WHEN** a task ends on a path and with an ending that no declared row of this change names
- **THEN** the commits, the tracker writes, the calls to origin, the coded log lines and the exit code are those of the build before this change

#### Scenario: A refused description starts no round
- **WHEN** the law of a run cannot be described in its medium
- **THEN** no round runs, what the medium holds is kept, and the command reports the refusal by its own rule

### Requirement: The steps of the terminal boundary have one order
At the terminal boundary the factory SHALL first stop whatever of the task still executes, then record the ending, then reconcile origin or fence the park, then write the tracker when a claim is held and confirm that write. After a completion it SHALL then write the cleanup commit and release the medium last. No other ending SHALL release the medium.
**Implements**: FR2, FR11, NFR-R1, NFR-R3 of drive-task-run-over-medium
**Notes**: Constructive steps come before destructive ones, as ADR 0003 requires.

#### Scenario: No ending is recorded beside a running box
- **WHEN** a run in a box ends as a park or as an abort
- **THEN** the box is stopped and kept before the outcome commit is written

#### Scenario: A completion disposes the box before it is recorded
- **WHEN** a run in a box completes
- **THEN** the round box is disposed before the `Completed` commit is written

#### Scenario: A worktree is released after every receipt
- **WHEN** a run on a host worktree completes under a claim
- **THEN** the worktree is removed only after the tracker finish landed and the cleanup commit was written

#### Scenario: A finish that did not land keeps the worktree
- **WHEN** a run on a host worktree completes under a claim and the tracker finish does not land
- **THEN** no cleanup commit is written and the worktree is kept

#### Scenario: A kill between the stop and the record leaves an interrupted run
- **WHEN** the process is killed after the box of a parking run was stopped and before the outcome commit
- **THEN** the next resume settles the kept box, reproduces the park, and a second resume changes nothing

### Requirement: The execution medium answers what differs between in place, a host worktree and a box
A run SHALL use exactly one execution medium: in place, a host worktree or a box. The medium SHALL answer where the run is recorded, where a round is committed, where the gnome works, where the law is described, what the rounds are equipped with, how execution is stopped, and how the medium is released. Which medium a run uses SHALL be decided in one place.
**Implements**: FR3, FR15, NFR-S1 of drive-task-run-over-medium

#### Scenario: An in-place run records no ending on a branch
- **WHEN** a run in place parks or completes
- **THEN** no commit is written, and the command exits by the ending

#### Scenario: A host worktree run executes nothing after the engine returned
- **WHEN** a run on a host worktree ends
- **THEN** the stop step does nothing, the worktree is kept for every ending but a completion, and after a completion it is removed behind the cleanup commit

#### Scenario: A medium hands out no remote address and no credential
- **WHEN** a caller holds an execution medium
- **THEN** none of its answers is the address of a remote, or the name or the value of a credential

#### Scenario: A box run keeps its box for every recorded ending but a completion
- **WHEN** a run in a box ends as a park or an abort
- **THEN** the box is stopped and kept with its volume

### Requirement: A failure out of the engine closes nothing
When the engine's run ends with a failure that is no ending of the task, the factory SHALL NOT record an ending or reconcile origin. A run without a claim SHALL keep what the medium holds. A run under a claim SHALL leave the medium as the failure found it.
**Implements**: FR13 of drive-task-run-over-medium
**Notes**: A claimed run has a tenure, and the lifecycle sweep settles the box of a tenure that ended. A manual run has neither.

#### Scenario: A failed manual box run keeps its box stopped
- **WHEN** a run without a claim fails out of the engine in a box
- **THEN** the box is stopped and kept, no outcome commit is written, and origin is not asked

#### Scenario: A failed claimed box run leaves its box to the sweep
- **WHEN** a run under a claim fails out of the engine in a box
- **THEN** the run neither stops nor disposes the box, no outcome commit is written, and origin is not asked

#### Scenario: A failed host run leaves its worktree
- **WHEN** a run on a host worktree fails out of the engine
- **THEN** the worktree stays as it is, and no outcome commit is written

#### Scenario: A refused description in a box asks origin nothing
- **WHEN** the law of a run in a box cannot be described
- **THEN** the box is stopped and kept, and origin is not asked before the command reports the refusal

### Requirement: A run answers one result
The drive SHALL answer one result for a run: its run ending, the task run it ended with, and the text a report prints. The results of a take that are results of a run SHALL be built from it by one rule, and `run` SHALL build its exit from the same result.
**Implements**: FR16, FR17, NFR-S2 of drive-task-run-over-medium

#### Scenario: Run and take report one ending alike
- **WHEN** the same task ends the same way under `run` and under `take`
- **THEN** both commands exit with the code the run ending has in the one table of exit codes

#### Scenario: A binding that ends a take answers the take's result
- **WHEN** the base or the law of a claimed task cannot be bound and the task is parked or released
- **THEN** the take answers that park or release, and no run is driven

#### Scenario: Text of the task branch keeps its type in the result
- **WHEN** a run ends with an abort whose cause was read from the task branch
- **THEN** the result carries that cause as untrusted text, and no caller receives it as plain text
