# Spec Delta: cli/manual-run

## ADDED Requirements

### Requirement: A manual run of a task whose branch is gone refuses
A manual `gnomish run`, fresh or with `--resume`, and `gnomish admit` SHALL refuse a task whose branch is gone from origin. The command SHALL print the report of a gone branch, written for a task that is run by hand, with no stack trace, and SHALL exit with code 2. It SHALL remove nothing and create nothing.
**Implements**: FR6, UX2 of refuse-task-with-gone-branch
**Notes**: A fresh run asks origin only when the clone holds a tracking ref or a factory register of the task and no local branch (design D3).
**Notes**: For a task that is run by hand, "return the task" reads `gnomish run --resume <task>`, and "a new task" reads another `--task-id` (design D5).

#### Scenario: A fresh run beside a register of a gone branch refuses
- **WHEN** `gnomish run` starts a task whose factory register the clone holds without a local branch, and origin answers that it carries no branch of the task
- **THEN** it exits with code 2, prints the three parts of the report, and the clone holds no `gnomish/<task>`, no worktree of the task, and the register it held

#### Scenario: A fresh run beside a tracking ref of a gone branch refuses
- **WHEN** `gnomish run` starts a task whose tracking ref the clone holds without a local branch, and origin answers that it carries no branch of the task
- **THEN** it exits with code 2 with the same report, and no branch is created

#### Scenario: A fresh run in a clean clone starts
- **WHEN** `gnomish run` starts a task of which the clone holds no ref
- **THEN** it asks origin nothing and creates the branch as before

#### Scenario: A resume of a gone branch refuses
- **WHEN** `gnomish run --resume <task>` runs in a clone that holds a tracking ref of the task and no local branch, and origin answers that it carries no branch of the task
- **THEN** it exits with code 2 with the report of a gone branch, and no branch is created

#### Scenario: A sandboxed fresh run refuses before a box
- **WHEN** a fresh `gnomish run` that resolves to the container mode meets the refs of a gone branch
- **THEN** it refuses with the same report and exit code, and no box is started

#### Scenario: A fresh run beside a branch that lives at origin is a taken task id
- **WHEN** `gnomish run` starts a task whose register the clone holds without a local branch, and origin carries a branch of the task
- **THEN** it exits with code 2 and says that the branch already exists and that the task is continued by `gnomish run --resume` or started under another `--task-id`
