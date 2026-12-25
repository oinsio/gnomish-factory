# Spec Delta: cli/task-inspection

## MODIFIED Requirements

### Requirement: Missing task reported plainly
When no `gnomish/<task>` branch exists locally or on origin — including after a merged PR's branch deletion — the commands SHALL answer "task not found" and exit; branch death after merge is normal, not an error condition of the tool.
**Implements**: FR13 of add-git-workflow; FR7 of refuse-task-with-gone-branch
**Notes**: When an earlier branch left a ref, the line "task not found" is followed by the report of a gone branch, which is neither a warning nor an error; the requirement "A gone branch is reported as gone and nothing is changed" states it.

#### Scenario: Deleted branch after merge
- **WHEN** the task branch was deleted after its PR merged
- **THEN** `status` and `usage` report "task not found" without stack traces or warnings

## ADDED Requirements

### Requirement: A gone branch is reported as gone and nothing is changed
For a task whose branch is gone from origin, `gnomish status <task>` and `gnomish usage <task>` SHALL print the report of a gone branch on the human path. With a tracking ref in the clone they SHALL first show that copy, as the lookup order states, and SHALL exit as for that copy. Without one they SHALL first print "task not found" and SHALL exit with the code of a missing task. They SHALL change no ref.
**Implements**: FR7, UX3 of refuse-task-with-gone-branch
**Notes**: The list mode runs no fetch, so it shows the row of the clone's last contact with origin (design D6).
**Notes**: The exit codes are the ones the commands have today for the same clone (design D6).

#### Scenario: A copy of a gone branch is shown with the report
- **WHEN** the clone holds a tracking ref and a register of a branch origin no longer carries, and `gnomish status <task>` runs
- **THEN** it shows the state of that copy, then prints the three parts of the report of a gone branch, and exits as it exits for that copy

#### Scenario: A register alone is not found, with the report
- **WHEN** the clone holds only a factory register of the task, or origin lists a register and no branch, and `gnomish status <task>` runs
- **THEN** it prints "task not found", then the report of a gone branch, and exits with the code of a missing task

#### Scenario: Usage answers the same
- **WHEN** `gnomish usage <task>` runs for such a task
- **THEN** it answers as `status` does: the copy when the clone holds one, "task not found" otherwise, each followed by the report

#### Scenario: The machine output is unchanged
- **WHEN** `gnomish status <task> --json` runs for a task whose branch is gone
- **THEN** the report of a gone branch is printed on the human path only, and the machine output is the document of the copy, or nothing

#### Scenario: The inspection changes no ref
- **WHEN** either command answered for a task whose branch is gone
- **THEN** every ref of the clone names the commit it named before, apart from what the narrow fetch may write

#### Scenario: The copy is said to be gone from origin
- **WHEN** the copy of a gone branch is shown
- **THEN** the warning about a copy that was not refreshed gives as its reason that origin answered that it carries no branch of the task

#### Scenario: An origin that does not answer still shows the copy
- **WHEN** origin does not answer and the clone holds a tracking ref of the task
- **THEN** the reader shows the earlier copy and says that it was not refreshed and why, as before, and prints no report of a gone branch
