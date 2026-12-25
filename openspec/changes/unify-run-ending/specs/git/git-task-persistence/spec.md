# Spec Delta: git/git-task-persistence

## ADDED Requirements

### Requirement: An aborted outcome records its place as a stage and an attempt
An `aborted` outcome in `task.json` SHALL record the place of the abort as an object with the fields `stage` and `attempt`. A reader SHALL read back the stage and the attempt that were written. No field of `task.json` SHALL hold the printed form of a value. A text in the place of an abort SHALL be refused as malformed and SHALL never be parsed.
**Implements**: FR13, FR14, NFR-R3 of unify-run-ending
**Notes**: Before this requirement the field held the text a record prints for itself, `AttemptKey[taskId=…, stage=…, attempt=…]`.
**Notes**: The file keeps `"version": 2`. This is a pre-release amendment under version 2, as `awaitingApproval` was under version 1: no released build wrote version 2 (design D7 of unify-run-ending).

#### Scenario: The place of an abort round-trips
- **WHEN** an outcome aborted at stage `implement`, attempt 2, is written to `task.json` and read back
- **THEN** the outcome read names stage `implement` and attempt 2

#### Scenario: The file holds two fields
- **WHEN** an outcome aborted at stage `implement`, attempt 2, is written
- **THEN** `outcome.failedAt` is the object `{"stage": "implement", "attempt": 2}` and the file carries `"version": 2`

#### Scenario: A place that is not an object is refused
- **WHEN** a `task.json` carries a text in `outcome.failedAt`
- **THEN** the read refuses the file as malformed, naming the file and the field

#### Scenario: A branch with the old text parks once
- **WHEN** a pickup meets a task branch whose `task.json` an unreleased build wrote with a text in `outcome.failedAt`
- **THEN** the branch classifies as `Corrupt`, the task parks once with a diagnosis naming the file and the field, and no round runs

#### Scenario: The restart steps move a branch with the old text
- **WHEN** an operator applies to such a branch the steps `docs/releases/v0.2.0.md` gives for a refused branch, and a pickup claims the task
- **THEN** the task starts at its first stage in visit 1 on a branch of version 2

### Requirement: The first write of a task has three results
Creating a task SHALL end in one of three results, on the host and in a container alike: the task was created; the task id is taken; the base commit is not in the clone. Every other failure SHALL be raised as a persistence failure and SHALL NOT be reported as a mistake in the operator's request.
**Implements**: FR16, UX6 of unify-run-ending
**Notes**: This takes up the second half of NG9 of fix-torn-pair-read, handed on as NG6 of answer-git-questions-once.
**Notes**: The two implementations of the task repository are a declared pair, and both return the three results (design D8, D13 of unify-run-ending).

#### Scenario: A taken task id is a refused request
- **WHEN** `gnomish run` starts a task whose branch already exists, in host mode and in container mode
- **THEN** the process names the taken id, advises another id or a resume, and exits 2

#### Scenario: A missing base commit is a refused request
- **WHEN** `gnomish run` starts a task from a base commit the clone does not hold, in host mode and in container mode
- **THEN** the process names the commit, advises fixing the base, and exits 2

#### Scenario: A failed first commit is a persistence failure
- **WHEN** the staging of the first commit of a task fails in a clone whose task id is free and whose base is present
- **THEN** `gnomish run` exits 12, and no line of its output calls the failure a usage error

#### Scenario: A failed first commit under a claim is an abort
- **WHEN** a claimed take run cannot write the first commit of its task for a reason that is not the operator's
- **THEN** the abort protocol runs: an abort is recorded, the fuse is charged, and the process exits 12

#### Scenario: A taken task id under a claim releases the claim
- **WHEN** a claimed take run in container mode meets a task id that is taken
- **THEN** the claim is released, no abort is recorded, and the process exits 2
