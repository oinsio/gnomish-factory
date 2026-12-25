# Spec Delta: lifecycle/run-ending

## Purpose

How a run of a task ends, in one vocabulary for `gnomish run`, `gnomish take` and the slots of
`gnomish serve`: the closed set of endings, the questions each ending answers, the run failure
classes, and the one table of exit codes.

## ADDED Requirements

### Requirement: A run ends in one member of a closed set
Every run of a task SHALL end in exactly one run ending, under `run`, `take` and a slot of `serve` alike: delivered, parked with a park reason, park owed, aborted, revoked, stopped with a run failure class, skipped, or nothing to do. No command SHALL have an ending of its own.
**Implements**: FR1 of unify-run-ending
**Notes**: "Stopped" is a run that ended on a failure that is not the task's: nothing is recorded against the task, and a claim, when one is held, is released.

#### Scenario: Every result of a take names its run ending
- **WHEN** each result a take can return is asked for its run ending
- **THEN** each answers with one member of the set, and no result answers with none

#### Scenario: Every engine outcome names its run ending
- **WHEN** a run ends with the engine outcome completed, paused, escalated or aborted
- **THEN** the run ending is delivered, parked as a checkpoint, parked with the park reason of the escalation, or aborted

#### Scenario: Run and take name the same ending for the same engine outcome
- **WHEN** the same engine outcome ends a `gnomish run` and a `gnomish take` whose park the tracker took
- **THEN** both commands report the same run ending, the same park reason and the same exit code

### Requirement: A run ending answers the questions about itself
A run ending SHALL answer four questions: whether the task waits for a human, whether the factory takes the task again by itself, whether the ending counts towards the abort fuse, and the park reason. A caller SHALL ask the ending and SHALL NOT work an answer out from another fact.
**Implements**: FR2, G7 of unify-run-ending
**Notes**: The run ending and the park reason are types of the core, beside the engine's outcome they are read from. The exit codes are the application's (design D1 of unify-run-ending).

#### Scenario: A parked run needs a human and is not retried
- **WHEN** a run ends parked, for any park reason
- **THEN** the ending says that the task waits for a human, that the factory does not take the task again by itself, that the fuse is not charged, and names its park reason

#### Scenario: An aborted run is retried and charges the fuse
- **WHEN** a claimed run ends aborted below the fuse
- **THEN** the ending says that the task waits for no human, that the factory takes the task again after its backoff, that the fuse is charged, and names no park reason

#### Scenario: A stopped run charges nothing
- **WHEN** a claimed run stops on an unmet operator precondition, a provider hold or an unreachable dependency
- **THEN** the ending says that the fuse is not charged and that the task waits for no human, no attempt is burned and the claim is released

#### Scenario: A park owed needs no human yet
- **WHEN** a run ends with a park owed
- **THEN** the ending says that the factory takes the task again by itself and that the task does not wait for a human, and names the park reason that is owed

### Requirement: Exit codes are one named set
Every exit code a command returns SHALL be a member of one named set, and a number SHALL have one meaning in every command. A command SHALL take the exit code of a run from the run ending, through one table.
**Implements**: FR2, FR4 of unify-run-ending
**Notes**: The set is the list of the requirements "Exit codes by outcome family" of `cli/manual-run` and "Exit codes by take result" of `tracker/tracker-take`: 0 to 17, with 14 used by `take` alone.

#### Scenario: A code outside the set is never returned
- **WHEN** any command of the factory terminates, by any path
- **THEN** its exit code is a member of the named set

#### Scenario: One number, one meaning
- **WHEN** two commands return the same exit code
- **THEN** both ended in the same way, as the named set words it

#### Scenario: Every decided ending has one exit code
- **WHEN** each run ending but a stopped one is asked for its exit code, a parked one with each park reason
- **THEN** each has exactly one member of the named set, and a stopped run has the code its run failure class fixed

### Requirement: A park exits by its reason in every command
A run that ends parked SHALL exit 10 for the park reason `escalation`, 11 for `checkpoint` and 13 for `infra`, whichever command ran it.
**Implements**: FR5 of unify-run-ending
**Notes**: Before this requirement `gnomish run` exited 10 for every escalation. A pipeline mismatch is no park of `run`: it cannot arise in-process and stays an internal error there.

#### Scenario: A question exits 10
- **WHEN** `gnomish run` or `gnomish take` stops on an escalation that asks a question, or on a spent attempt limit or budget
- **THEN** the process exits 10

#### Scenario: A gate exits 11
- **WHEN** `gnomish run` or `gnomish take` stops at a manual checkpoint
- **THEN** the process exits 11

#### Scenario: A broken environment exits 13
- **WHEN** `gnomish run` or `gnomish take` stops on "cannot execute" or "cannot verify", or `gnomish take` stops on "pipeline mismatch"
- **THEN** the process exits 13

#### Scenario: A pipeline mismatch stays an internal error of run
- **WHEN** the engine of a `gnomish run` reports a pipeline mismatch
- **THEN** the process exits 1, as before this requirement

### Requirement: An unmet operator precondition exits 8 in every command
A command that ends because an operator precondition is unmet SHALL exit 8: `gnomish run`, `gnomish take` after its claim, and `gnomish serve` at its startup.
**Implements**: FR6 of unify-run-ending

#### Scenario: Serve refused at startup exits 8
- **WHEN** `gnomish serve` starts on a factory clone whose ref format is refused
- **THEN** the process prints the refusal and its fix and exits 8

#### Scenario: The three commands agree
- **WHEN** the same operator precondition refuses `gnomish run`, a claimed `gnomish take` and the startup of `gnomish serve`
- **THEN** the three processes exit with the same code

### Requirement: An unexpected failure follows the claim
An unexpected failure SHALL exit 1 where no claim is held, and SHALL go through the abort protocol where one is held: the run ends aborted with exit 12, or parked as `infra` with exit 13 at the fuse.
**Implements**: FR7 of unify-run-ending
**Notes**: The reason for the difference is that the abort record and the fuse live in the tracker, and a command without a claim has no task in the tracker to charge.

#### Scenario: An unexpected failure of run exits 1
- **WHEN** `gnomish run` dies with an exception no run failure class names
- **THEN** the process exits 1

#### Scenario: An unexpected failure under a claim is an abort
- **WHEN** a claimed take run dies with an exception no run failure class names
- **THEN** the abort protocol runs and the process exits 12, or 13 at the fuse

### Requirement: A foreign range follows the tracker
A branch that holds a foreign range SHALL end `gnomish run --resume` with exit 9, and SHALL park the task as `infra` under a claim.
**Implements**: FR7 of unify-run-ending
**Notes**: The reason for the difference is that `run` has no tracker to park in, so it refuses and leaves the branch as it is.

#### Scenario: A foreign range refuses a resume
- **WHEN** `gnomish run --resume` meets a branch whose reconcile left a foreign range
- **THEN** the process prints the diagnosis and exits 9

#### Scenario: A foreign range parks a claimed task
- **WHEN** a claimed take run meets a branch that holds a foreign range and the tracker takes the park
- **THEN** the task is parked as `infra` and the process exits 13

### Requirement: A failure of a run is classified once
A failure that ends a run without an engine outcome SHALL be classified once, into one closed set of run failure classes: operator precondition, provider hold, dependency unreachable, refused request, quarantine, persistence failure, crash. The classification SHALL fix, together with the class, the exit code of a command that holds no claim and the form of the operator's line. What a claimed run does with the failure SHALL be read from the class.
**Implements**: FR8, FR9, NFR-O3 of unify-run-ending
**Notes**: A refused request is a usage error or a diverged branch. A crash is every failure that has no arm of its own under a claim, a command's own refusal (a pipeline that does not load, a task that is not found) included.
**Notes**: The classification changes no exit code and no arm of a claimed run but the ones the proposal of unify-run-ending names (design D5 holds the table of every type, before and after).
**Notes**: `unify-reports` (sequenced after this change) rewrites the scenario "A refusal by version keeps its own line": `gnomish usage` then prints the shape report and exits 7.

#### Scenario: Every known failure has one class
- **WHEN** each failure type the factory raises to end a run is classified
- **THEN** each has exactly one run failure class, and a type that is not known is a crash

#### Scenario: The claimed run and the command agree on the class
- **WHEN** the same failure ends a claimed take run and a `gnomish run`
- **THEN** the dispatch of the claimed run and the exit code of the command are read from the same classification

#### Scenario: The operator's line is fixed at the classification
- **WHEN** a command ends on a usage error, on an operator precondition and on an unknown exception
- **THEN** the first two print the failure's own message with no stack trace, and the third prints the generic line and logs the stack trace

#### Scenario: A refused request under a claim releases the claim
- **WHEN** a claimed take run ends on a usage error or on a diverged branch
- **THEN** the claim is released, no abort is recorded, and the process exits with the code of the refusal

#### Scenario: A refusal by version keeps its own line
- **WHEN** `gnomish usage` reads a task branch whose `task.json` carries an unsupported version
- **THEN** the process prints `task.json: unsupported version` with the two numbers, prints no stack trace, and exits 1

#### Scenario: The inspection commands keep their codes
- **WHEN** `gnomish status` or `gnomish usage` ends on a failed read of the task branch, or on an origin that cannot be reached
- **THEN** the process exits 1, as before this requirement

#### Scenario: A pipeline that does not load under a claim is an abort
- **WHEN** a claimed take run cannot load the pipeline of its task
- **THEN** the abort protocol runs and the fuse is charged, as before this requirement
