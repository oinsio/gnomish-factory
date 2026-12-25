# Spec Delta: git/git-task-persistence

## MODIFIED Requirements

### Requirement: State-file JSON contract v1
`task.json` and `state.json` SHALL carry `"version": 2` and follow status-report v1 conventions (camelCase, ISO-8601 UTC, millisecond durations, sealed types via `"type"`). Readers SHALL ignore unknown fields; an unknown version SHALL refuse resume and the inspection commands (`status`/`usage`) alike, with a clear error naming the file and the unsupported version. Status-report DTOs SHALL NOT be reused.
**Implements**: FR10 of make-checkpoint-gate-durable; FR4 of add-git-workflow; FR14, FR15, FR16, FR17 of define-executor-contract; FR4, NFR-R2 of model-task-run-aggregate; FR11 of refuse-task-with-gone-branch
**Notes**: `awaitingApproval` and the attempt `stop` are pre-release amendments under version 1: no released branch carries either token, and an older build reading a newer tip fails closed as an unreadable envelope.
**Notes**: The equivalence with the live report is anchored by `status-report-v1.reference.json`.
**Notes**: Version 2 is the format of release 0.2.0, in which `state.json` records the stage visit. The heading keeps its first name; `docs/adr/0025-breaking-changes-below-1-0.md` gives the policy and `docs/releases/v0.2.0.md` says what an operator does with a task whose version 1 branch is refused.
**Notes**: The scenario "The steps of the release notes restart a refused task" keeps its first title, because a scenario cannot be renamed. Since refuse-task-with-gone-branch the release notes give no steps that start the same task again.

#### Scenario: Unknown version refuses resume
- **WHEN** `state.json` carries a version other than 2
- **THEN** resume stops with an error naming the file and the unsupported version

#### Scenario: Every position and stop variant round-trips
- **WHEN** each `Position` variant and each attempt stop variant is written to `state.json` and read back
- **THEN** the value read equals the value written, for every variant the sealed hierarchies permit, with no hand-listed subset

#### Scenario: Equivalence with the live report
- **WHEN** the same task history is rendered from events and from the persisted files
- **THEN** the two StatusReports are equivalent per the reference contract

#### Scenario: An attempt without a stop reads as none
- **WHEN** an attempt record in `state.json` has no `stop` field
- **THEN** it reads with stop `none`

#### Scenario: Unknown version refuses the inspection commands
- **WHEN** `status` or `usage` reads a `task.json` or `state.json` carrying an unsupported version
- **THEN** the command refuses with an error naming the file and the unsupported version

#### Scenario: Every participant entry round-trips
- **WHEN** a round with a `transform` entry carrying cost, a `verdict` entry without cost and an `ABSENT` entry is written and read back
- **THEN** the read record equals the written one, the absent cost stays absent and the `ABSENT` entry's model map stays empty

#### Scenario: The snapshot round-trips with its position
- **WHEN** a state whose `totals` carries `rounds`, `through` and an incomplete cost is written and read back
- **THEN** the read snapshot equals the written one

#### Scenario: A branch of release 0.1.0 is refused by its version
- **WHEN** a pickup meets a task branch whose `state.json` and `task.json` carry `"version": 1`
- **THEN** the branch classifies as `UnsupportedVersion`, the task parks once with a diagnosis naming the file and the version, and no round runs

#### Scenario: A delivered branch of release 0.1.0 stays Delivered
- **WHEN** a branch written by release 0.1.0 whose register names its cleanup commit is classified, by a pickup or by `gnomish status`
- **THEN** the shape is `Delivered`, and no commit lands

#### Scenario: A delivered task whose record cannot be read parks once
- **WHEN** a pickup claims a task whose branch is `Delivered`, whose finish never reached the tracker, and whose completed commit carries a state file of an unsupported version or one that cannot be read
- **THEN** the task parks once with a report that says it was delivered and names the file and the fault, no abort is counted, no round runs and no commit lands

#### Scenario: The steps of the release notes restart a refused task
- **WHEN** an operator does what `docs/releases/v0.2.0.md` says for a refused version 1 branch, which is to close the task and create a new task for the work, and a pickup claims the new task
- **THEN** the new task starts at its first stage in visit 1 on a version 2 branch of its own, and the refused task stays parked with its branch and its register unchanged

## ADDED Requirements

### Requirement: Origin's answer about a task is one listing of its branch and its register
When the factory needs origin's word on whether a task has a branch, it SHALL ask once, in one listing that names the branch and the register by their full ref names. It SHALL answer that origin carries the branch, that origin carries no branch (with the register origin listed, when it listed one), or that origin did not answer. A listed line SHALL count only when its ref name equals a name that was asked for, and every id taken from the listing SHALL be one full object id.
**Implements**: FR3, NFR-P1, NFR-S1 of refuse-task-with-gone-branch
**Notes**: One request answers both refs and costs the one process the locate runs today (design D1).

#### Scenario: Origin lists a register without a branch
- **WHEN** origin carries `refs/gnomish-factory/<task>` and no `gnomish/<task>`
- **THEN** the answer is "no branch", and it carries the commit the register names

#### Scenario: Origin lists neither ref
- **WHEN** origin answers the listing and prints no line
- **THEN** the answer is "no branch" with no register

#### Scenario: A listing that failed is no absence
- **WHEN** the listing exits non-zero, or is cut off before it exits
- **THEN** the answer is "origin did not answer", and no branch is called gone on it

#### Scenario: A listed id of the wrong shape is refused
- **WHEN** the first field of a listed line is not one full object id
- **THEN** the read fails with the ref and the command named, and the value reaches no report

#### Scenario: A ref whose name only ends with the name asked for is not the branch
- **WHEN** origin carries `refs/tags/refs/heads/gnomish/<task>` and no `refs/heads/gnomish/<task>`, and the listing prints the tag's line
- **THEN** the answer is "no branch", and the tag's commit is taken for neither the branch nor the register

### Requirement: A gone branch is told from a new task by the refs it left
A locate in a clone that holds no local branch of a task SHALL answer that the branch is gone when origin answered that it carries no such branch and at least one of three refs exists: the clone's tracking ref of the branch, the clone's factory register of the task, origin's factory register of the task. With none of the three it SHALL answer "not found". The answer SHALL carry each ref that was found, with its commit.
**Implements**: FR1, FR2, NFR-R1 of refuse-task-with-gone-branch
**Notes**: Each of the three refs is written only for a branch that existed: the tracking ref by a fetch of it, and a register by the factory's creation or by a fetch of origin's (design D2).
**Notes**: A task of which no ref is left anywhere is a new task for the factory. This is the owner's decision of 2026-12-24.

#### Scenario: A tracking ref makes the branch gone
- **WHEN** the clone holds `refs/remotes/origin/gnomish/<task>` and origin answers that it carries no branch of the task
- **THEN** the location is "gone", and it carries the commit the tracking ref holds

#### Scenario: A register in the clone makes the branch gone
- **WHEN** the clone holds `refs/gnomish-factory/<task>`, no local branch and no tracking ref, and origin answers that it carries no branch of the task
- **THEN** the location is "gone", and it carries the commit the register names

#### Scenario: A register at origin makes the branch gone
- **WHEN** the clone holds no ref of the task, and origin lists the task's register and no branch
- **THEN** the location is "gone", and it carries the commit origin's register names

#### Scenario: No ref anywhere is not found
- **WHEN** the clone holds no ref of the task, and origin lists neither the branch nor the register
- **THEN** the location is "not found"

#### Scenario: An origin that does not answer makes nothing gone
- **WHEN** origin does not answer the listing, or the fetch was cut off
- **THEN** the location is what it is today: the earlier copy, not refreshed, or "could not be established"

#### Scenario: A clone without origin decides on its own refs
- **WHEN** the clone has no origin and holds a tracking ref or a factory register of the task and no local branch
- **THEN** the location is "gone", and it says that the clone has no origin

#### Scenario: A ref of the clone that cannot be read is not absent
- **WHEN** git refuses the read of the clone's tracking ref or of its register
- **THEN** the locate fails with git's words, and the answer is neither "gone" nor "not found"

### Requirement: A creation beside the refs of a gone branch refuses before it writes
Before the factory creates a task's branch, it SHALL read the clone's tracking ref and factory register of that task. When either is present and the clone holds no local branch of the task, the creation SHALL ask origin's listing and SHALL refuse: with the refusal of a gone branch when origin carries no branch, and as a branch that already exists when origin carries one. It SHALL write no ref, no worktree and no commit before that decision. With neither ref present it SHALL ask origin nothing.
**Implements**: FR5, NFR-P1, NFR-R1 of refuse-task-with-gone-branch
**Notes**: The creation through the task worktree and the creation over bare objects call one implementation (design D3, D9).

#### Scenario: The host creation leaves no branch beside a register
- **WHEN** a creation through the task worktree finds a factory register of the task and no local branch, and origin carries no branch of the task
- **THEN** it is refused before `git branch` runs, and the clone holds no `gnomish/<task>` and no worktree of the task afterwards

#### Scenario: The creation over bare objects refuses the same way
- **WHEN** a creation over bare objects finds a factory register of the task and no local branch, and origin carries no branch of the task
- **THEN** it is refused with the same refusal, and no ref transaction runs

#### Scenario: A branch that lives at origin is a taken task id
- **WHEN** a creation finds a tracking ref or a register of the task and no local branch, and origin carries a branch of the task
- **THEN** it is refused as a branch that already exists, and nothing is written

#### Scenario: An origin that does not answer the creation is an outage
- **WHEN** a creation finds a tracking ref or a register of the task and origin does not answer the listing
- **THEN** it ends as a lookup that could not reach origin ends, and nothing is written

#### Scenario: A clone that holds nothing of the task asks nothing
- **WHEN** a creation finds no tracking ref and no register of the task
- **THEN** it runs no listing of origin and creates the branch as before

### Requirement: The factory repairs nothing because a branch is gone
The factory SHALL NOT remove a factory register, in a clone or at origin, SHALL NOT delete a tracking ref, and SHALL NOT build a push with a forcing option, because origin carries no branch of a task. No reader and no creation SHALL change a ref on that answer.
**Implements**: FR9, NFR-S1 of refuse-task-with-gone-branch
**Notes**: The rule "the factory never forces a push" of ADR 0002 and its build gate stay without an exception.

#### Scenario: A take beside a gone branch changes no ref
- **WHEN** a take, a manual run or an inspection met a gone branch
- **THEN** the clone's tracking ref and register and origin's register name the commits they named before

#### Scenario: No push form carries a lease
- **WHEN** the production sources are scanned for a forcing option or a forced refspec of a push
- **THEN** none is found, as before this change
