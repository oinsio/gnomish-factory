# Spec Delta: git/git-task-persistence

## ADDED Requirements

### Requirement: A task run is loaded whole from one registered commit
A resume SHALL load a task run from the registered commit of its branch as one value: the record and the progress read at that one commit, by the parse the branch classification uses. The load SHALL be the same for a host run and for a box run, and the run state of the loaded run SHALL equal the run state the classification names for that branch.
**Implements**: FR6, NFR-R3, NFR-P1 of single-entry-task-run
**Notes**: The loaded value holds no commit: a lifecycle write reads the registered commit again and decides there (requirement "A lifecycle write asks the task run what its event changes").

#### Scenario: The loaded run and the classification agree
- **WHEN** a branch in each run state is classified and then loaded
- **THEN** the run state of the loaded run is the run state of the classified shape, in a host run and in a box run

#### Scenario: Host and box load the same run
- **WHEN** the same branch is loaded for a host run and for a box run
- **THEN** both loads answer equal runs, equal birth facts and equal interrupted-round denials

#### Scenario: An opening reads each state file once
- **WHEN** a branch that carries a readable run is opened for a resume
- **THEN** the opening reads `task.json` and `state.json` of the registered commit once each, for the classification and the load together

### Requirement: A record with no progress has one answer
A branch whose registered commit carries a `task.json` and no `state.json` SHALL load by one rule on every path. When the record names no outcome, the load SHALL answer a run at the start position of the pipeline. When the record names an outcome, the load SHALL answer that the branch is no readable run, with the diagnosis of its branch shape, and no round SHALL run.
**Implements**: FR7, FR8 of single-entry-task-run
**Notes**: The first rule is the scenario "Pre-contract tip is a legal initial shape" of lifecycle/task-branch-contract, and the second its scenario "An outcome recorded without a state file is Unknown". Two of four paths failed on the first: task 7.4a of fix-torn-pair-read closed the container take, and single-entry-task-run closes the manual resume on the host. A manual resume answered the second with an internal error on the host and by the recorded outcome in a box, a cleanup commit for a recorded completion included.

#### Scenario: A record with no outcome and no progress starts the pipeline
- **WHEN** a branch whose registered commit carries a `task.json` with no outcome and no `state.json` is loaded, for a host run or for a box run
- **THEN** the load answers a run in `Created` at the first stage, with the context and the decisions the record names

#### Scenario: A record with an outcome and no progress is no run
- **WHEN** a branch whose registered commit carries a `task.json` that records an outcome and no `state.json` is loaded
- **THEN** the load answers no readable run with the shape `Unknown`, and nothing is written to the branch

### Requirement: A branch with no record is delivered only by its shape
A branch whose registered commit carries no `task.json` SHALL load as a delivered task only when its branch shape is `Delivered`. For every other shape the load SHALL answer that the branch is no readable run, with the diagnosis of that shape.
**Implements**: FR9 of single-entry-task-run

#### Scenario: A cleaned tip loads as delivered
- **WHEN** a branch whose registered commit is the cleanup commit is loaded
- **THEN** the load answers delivered, and no state file is read

#### Scenario: A missing record on an uncleaned tip is no run
- **WHEN** a branch whose registered commit carries a `state.json`, no `task.json`, and is no cleanup commit is loaded
- **THEN** the load answers no readable run with the diagnosis of its shape, and never delivered

### Requirement: A load never reads a failed read as an absent file
A load SHALL answer the start of the pipeline, or a delivered task, only when git answered that the file is absent from the registered commit. A read that git did not answer SHALL end the load with git's words, and SHALL start nothing.
**Implements**: NFR-R2 of single-entry-task-run
**Notes**: Which answer of git means "absent" is the requirement of answer-git-questions-once for a path inside a commit. This requirement binds the load to it.

#### Scenario: An unanswered read of the progress starts nothing
- **WHEN** the read of `state.json` at the registered commit fails for a reason other than an absent file
- **THEN** the load fails with git's words, no run at the start position is answered, and no round runs

### Requirement: A record that breaks an invariant of the task run is a corrupt branch
A classification or a load that meets a `task.json` from which no task run can be rebuilt SHALL NOT throw. It SHALL answer the shape `Corrupt`, with a diagnosis that names `task.json` and the broken rule.
**Implements**: FR3, FR18 of single-entry-task-run

#### Scenario: An escalated outcome with no last escalation classifies as Corrupt
- **WHEN** a tip whose `task.json` records an escalated outcome and no last escalation is classified
- **THEN** the shape is `Corrupt`, the diagnosis names `task.json` and the missing last escalation, and nothing is thrown

#### Scenario: Status shows a corrupt record instead of failing
- **WHEN** `gnomish status` reads a task whose `task.json` records an escalated outcome and no last escalation
- **THEN** it prints the shape and its diagnosis, and exits as it does for any `Corrupt` branch

### Requirement: A branch is opened for a resume by one operation
A branch SHALL be opened for a resume by one operation of the task-git port, in this order: the ref format of the clone is required; the branch is located and adopted; the worktree is materialized when the run works in a host worktree; the branch is reconciled with what origin delivered; the branch is classified; origin is brought up to the local tip; the task run is loaded. A branch that exists nowhere SHALL be answered as such, before any write.
**Implements**: FR11, FR12, NFR-R1, G5 of single-entry-task-run
**Notes**: The steps and their order are those of a host resume and of a box resume before single-entry-task-run; a box resume has no worktree step.

#### Scenario: A foreign range is answered before any push
- **WHEN** the reconciled branch classifies as a foreign range
- **THEN** the opening answers no readable run with that shape, and origin received no push from this opening

#### Scenario: The opening delivers a commit an earlier pickup never pushed
- **WHEN** the local branch is ahead of origin and classifies as a readable run
- **THEN** origin's branch and register stand at the local tip after the opening

#### Scenario: A box opening materializes no worktree
- **WHEN** a branch is opened for a box run
- **THEN** the clone's worktree registry is unchanged and the opening answers the same run a host opening answers

#### Scenario: A branch found nowhere is answered before any write
- **WHEN** the branch exists neither locally, nor as a remote-tracking ref, nor on origin
- **THEN** the opening answers that no branch exists, and no ref, worktree or commit was written

#### Scenario: An unreachable origin opens the remote-outage condition once
- **WHEN** the daemon opens a branch that exists only on origin and origin cannot be asked
- **THEN** the opening ends with the outage, and the daemon's remote-outage condition is opened once

### Requirement: The task's state files are read by a listed set of readers
The production code that reads `task.json` or `state.json` of a task branch outside the load and outside a lifecycle write SHALL be a listed set, each reader with its reason, and the build SHALL fail when a reader outside the list appears or a listed reader is gone.
**Implements**: FR17 of single-entry-task-run

#### Scenario: A new reader of a state file fails the build
- **WHEN** a production class of `application` or `bootstrap` outside the list reads the recorded progress or the task record through the task store
- **THEN** the architecture spec fails and names the class
