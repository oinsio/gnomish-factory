# Spec Delta: cli/manual-run

## MODIFIED Requirements

### Requirement: Outcome loop with in-process resume
The runner SHALL handle every `TaskOutcome` exhaustively and SHALL never read the console: each outcome is rendered and ends the process — `Escalated` with exit code 10 or 13 by its park reason, `Paused` with 11, `Completed` with 0, `Aborted` with 12, and `PipelineMismatch` (unreachable in-process) as an internal error. In git mode an `Escalated` or `Paused` outcome SHALL be recorded on the task branch as a park before the process exits.
**Implements**: FR1, FR2, FR7, FR8, FR10, NFR-R3 of make-run-headless; FR5 of unify-run-ending
**Notes**: Before unify-run-ending `Escalated` ended the process with 10 for every kind. A `PipelineMismatch` stays an internal error of `run` with exit code 1 (design D3 of unify-run-ending).

#### Scenario: Decision-carrying resume
- **WHEN** a run ends with an `AttemptsExhausted` report and the operator runs `--resume <task> --decision="use approach A"`
- **THEN** the next run starts at the same stage with `attemptsUsed` 0 and the decision visible to the executor

#### Scenario: Empty decision retries after an environment fix
- **WHEN** a run ends with a `CannotVerify` report and the operator runs `--resume <task>` with no `--decision`
- **THEN** the run restarts with `attemptsUsed` reset and no decision appended

#### Scenario: Checkpoint continues without reset
- **WHEN** a run ends at a `Paused` checkpoint with exit 11 and the operator runs `--resume <task>`
- **THEN** the next run starts at the already-advanced position with counters untouched and no confirmation is asked

#### Scenario: Escalation ends the process with its return path on stdout
- **WHEN** the engine returns `Escalated` in a git-mode run
- **THEN** stdout carries the rendered report followed by a line naming `--resume=<task>` and the optional `--decision`, the process exits 10 for a park reason `escalation` and 13 for `infra`, stdin was never read, and that command, run as printed without the optional part, resumes the task

#### Scenario: Park is on the branch before the process exits
- **WHEN** a git-mode run — host or container, fresh or resumed — ends with `Escalated` or `Paused`
- **THEN** the task branch tip's `task.json` records that outcome (with `lastEscalation` for an escalation), the worktree or the stopped task environment is kept, no cleanup commit was made, and a following `--resume` switches on that recorded outcome

#### Scenario: Kill between the round commit and the park record of an exhausted stage
- **WHEN** the process is killed after the last round commit of a stage whose attempt limit is spent and before the park outcome commit
- **THEN** the branch is in the interrupted-run shape, `--resume` continues from the recorded position and the engine reproduces the `AttemptsExhausted` stop, recording the park it could not record before (the same window for a checkpoint or a `DecisionNeeded` is owned by `make-checkpoint-gate-durable`)

#### Scenario: A run park carries no pending tracker write
- **WHEN** a git-mode run records an `Escalated` or `Paused` park
- **THEN** the branch tip's `task.json` carries the outcome with no `trackerWritePending` marker, in one commit, since no tracker write follows a manual run

#### Scenario: A checkpoint ends the process with its resume command
- **WHEN** the engine returns `Paused` in a git-mode run
- **THEN** stdout carries the checkpoint line naming the passed stage and the resume command, and the process exits 11

#### Scenario: A completed run ends with its final status
- **WHEN** the engine returns `Completed`
- **THEN** the final status is printed and the process exits 0

#### Scenario: An in-place stop records nothing
- **WHEN** an in-place run ends with `Escalated` or `Paused`
- **THEN** the stop is rendered and the process exits with its code, and no park or other record is written anywhere

### Requirement: Exit codes by outcome family
Exit codes SHALL split into two families at 10. Below 10 the tool itself could not do its job, with 0 reserved for success. From 10 up the factory reached a legitimate non-completed outcome, so a script can test `$? -ge 10`. All codes stay outside the shell signal zone (128+n); 1 and 2 keep their conventional roles. Code 8 is an operator precondition the run could not meet. Code 4 SHALL be returned by a `gnomish boxes rm` that left an object, and no run SHALL return it.
**Implements**: FR5, FR8 of remove-interactive-console; FR14 of add-sandbox-base-image; FR1, FR2 of split-long-spec-requirements; FR22, FR23 of harden-verification-integrity; FR14, FR18 of add-subscription-limit-gate; FR19, FR21, UX5 of model-task-run-aggregate; FR5, FR16 of unify-run-ending
**Notes**: Code 4 was used in the MVP for stdin ending inside an interactive adapter and stayed a gap until `gnomish boxes rm` filled it with a tool failure of its own: a removal the runtime did not carry out in full (design D21 of model-task-run-aggregate).
**Notes**: Code 8 is shared with `take` ("Shared codes mean the same in run"), in the spirit of `sysexits` `EX_CONFIG` (design D18 of add-sandbox-base-image); the preconditions it covers are the clone's ref format, the container runtime, the box's git floor and the image contract, each named in "Each tool failure has its exit code below 10".
**Notes**: Code 13 is a park with the reason `infra`, shared with `take` since unify-run-ending: before it `run` exited 10 for "cannot execute" and "cannot verify" too (design D3 of unify-run-ending).
**Notes**: Code 17 is a provider hold, shared with `take`: the model provider's account is out of quota or credit, and the run stopped with nothing recorded against the task (design D4 of add-subscription-limit-gate).
**Notes**: Codes 9, 15 and 16 were added by harden-verification-integrity (FR22, FR23) without this list; design D15 of add-subscription-limit-gate brings the list back to the codes the commands return. 15 and 16 are `take`'s codes for a refusal and for a dependency that did not answer.
**Notes**: `unify-reports` (sequenced after this change) rewrites the scenario "An infrastructure escalation in run exits 13": the summary line then names `infra`.

#### Scenario: Persistence failure is Aborted
- **WHEN** the persistence port fails (breaking fake)
- **THEN** the process prints the cause and unpersisted-state summary to stderr and exits 12

#### Scenario: Retired code is never returned
- **WHEN** any run terminates, by any path
- **THEN** the exit code is one of 0, 1, 2, 3, 5, 6, 7, 8, 9, 10, 11, 12, 13, 15, 16, 17

#### Scenario: Each terminal outcome has its exit code
- **WHEN** a run ends with `Completed`, `Escalated`, `Paused` or `Aborted`
- **THEN** the exit code is 0 (success), 10 or 13 by the park reason of the escalation, 11 (the operator is left at a manual checkpoint) or 12 (persistence failed) respectively

#### Scenario: Each tool failure has its exit code below 10
- **WHEN** a command ends because the tool itself could not do its job
- **THEN** the exit code is 1 for an internal error (an unexpected exception; `PipelineMismatch`, unreachable in-process), 2 for a usage error (bad flags, unknown `--from-stage`), and 3 for a pipeline load failure (`.gnomish/` invalid, an `api` stage, an unconfigured check provider; loader errors printed as-is)
- **AND** the exit code is 5 for a diverged branch on a claimless resume, 6 for a task not found (`status` / `usage` only), and 7 for a branch shape `status` refuses to inspect (a quarantine shape)
- **AND** the exit code is 9 for a foreign range a `run --resume` refuses after its reconcile
- **AND** the exit code is 8 for an operator precondition the run could not meet: the factory clone's ref format, an unreachable container runtime, the box's git floor or the image contract, each printed with its fix

#### Scenario: A precondition refusal in run exits 8, never 1
- **WHEN** `gnomish run` stops because the factory clone's ref format is refused
- **THEN** the process prints the refusal's own line and exits 8, and no stack trace is printed

#### Scenario: A stopped admission exits with the codes of take
- **WHEN** `gnomish admit` ends without delivering an admission
- **THEN** the exit code is 15 for a refused admission and 16 for an admitted pair that did not reach origin

#### Scenario: A provider hold in run exits 17
- **WHEN** a round of `gnomish run` ends on a provider hold
- **THEN** the process prints the executor, the reason and the reset time, exits 17, burns no stage attempt and records no condition task

#### Scenario: Code 4 is a box removal that left an object
- **WHEN** `gnomish boxes rm` ends and the runtime left an object of a box in its scope
- **THEN** the exit code is 4, which is below 10 because the tool could not do its job

#### Scenario: An infrastructure escalation in run exits 13
- **WHEN** `gnomish run` stops on "cannot execute" or on "cannot verify"
- **THEN** the process exits 13 and the summary line names the park reason `INFRA`

#### Scenario: A first write that failed exits 12
- **WHEN** `gnomish run` cannot write the first commit of a task for a reason other than a taken task id or a missing base commit
- **THEN** the process prints the failure and exits 12, and the message advises no other task id
