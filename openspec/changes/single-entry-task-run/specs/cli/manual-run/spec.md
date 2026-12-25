# Spec Delta: cli/manual-run

## ADDED Requirements

### Requirement: A manual resume routes by the run state
`gnomish run --resume` SHALL open the branch and load the run by the one operation of git/git-task-persistence, in host mode and in container mode, and SHALL choose its continuation from the run state of the loaded run alone. The same branch SHALL take the same continuation in both modes.
**Implements**: FR6, FR7, FR10, FR12 of single-entry-task-run
**Notes**: The continuations themselves are those of the requirement "Resume invocation". This requirement binds how one is chosen.

#### Scenario: A host resume starts a record with no progress
- **WHEN** `--resume` in host mode opens a task whose registered commit carries a `task.json` with no outcome and no `state.json`
- **THEN** the engine starts the first stage, and the process does not end with an internal error

#### Scenario: A container resume starts a record with no progress
- **WHEN** `--resume` in container mode opens a task whose registered commit carries a `task.json` with no outcome and no `state.json`
- **THEN** the engine starts the first stage

#### Scenario: Every run state takes the same continuation in both modes
- **WHEN** `--resume` opens the same branch in host mode and in container mode, for a branch in each run state
- **THEN** both modes take the same continuation and land the same lifecycle commit before the engine runs

#### Scenario: No branch anywhere is one usage error
- **WHEN** `--resume` names a task that has no branch locally, as a remote-tracking ref or on origin, in host mode or in container mode
- **THEN** the process prints the same sentence in both modes, writes nothing and exits 2

### Requirement: A manual resume continues an aborted run
`gnomish run --resume` of a task whose run recorded an abort SHALL continue the run: the return without a reply SHALL clear the recorded abort in one lifecycle commit, with the recorded state kept, before the engine runs. `--decision` over such a run SHALL be a usage error.
**Implements**: FR10 of single-entry-task-run
**Notes**: Before single-entry-task-run a manual resume refused an aborted run with exit 2, while a take continued the same branch.

#### Scenario: An aborted run resumes from its recorded position
- **WHEN** `--resume` without `--decision` opens a task whose recorded outcome is an abort at stage `build`
- **THEN** the branch gains one commit with `outcome` null and the recorded state kept, the engine continues at `build`, and no prompt is shown

#### Scenario: A kill after the commit that clears the abort does not clear twice
- **WHEN** the process is killed after the commit that cleared the abort and before the first round, and `--resume` runs again
- **THEN** the second resume finds no recorded outcome, writes no second lifecycle commit and continues from the recorded position

#### Scenario: A decision over an aborted run is refused
- **WHEN** `--resume --decision="x"` opens a task whose recorded outcome is an abort
- **THEN** the process exits 2 naming the conflict and writes nothing to the branch

### Requirement: A manual resume of a branch that is no readable run ends by the kind of the branch
`gnomish run --resume` of a branch that loads as no readable run SHALL write nothing and SHALL start no stage. A foreign range SHALL exit 9. Every other such branch SHALL be refused as `gnomish status` refuses it: the shape report is printed and the process exits 7. One kind of branch SHALL have one exit code in host mode and in container mode.
**Implements**: FR8, FR9, FR19, UX2 of single-entry-task-run
**Notes**: Exit 7 follows design D3 of model-task-run-aggregate as amended 2026-12-20, which gave it to a delivered task whose `Completed` commit cannot be read. Before single-entry-task-run these branches ended with an internal error and exit 1 on the host, and in a box with 1, 2 or 0 by the recorded outcome.

#### Scenario: An outcome without a progress file is refused as status refuses it
- **WHEN** `--resume` opens a task whose registered commit carries a `task.json` that records an outcome and no `state.json`, in host mode or in container mode, for each recorded outcome
- **THEN** the process prints the shape report that says `task.json` records an outcome without `state.json`, runs no round, writes no commit and exits 7

#### Scenario: A recorded completion without a progress file lands no cleanup
- **WHEN** `--resume` in container mode opens a task whose registered commit carries a `task.json` that records a completion and no `state.json`
- **THEN** no cleanup commit lands, the process does not print that the task is done, and it exits 7

#### Scenario: A missing record on an uncleaned tip is refused as status refuses it
- **WHEN** `--resume` opens a task whose registered commit carries no `task.json` and is no cleanup commit
- **THEN** the process prints the shape report, writes nothing and exits 7

#### Scenario: A foreign range keeps exit 9
- **WHEN** `--resume` opens a task whose reconciled branch classifies as a foreign range
- **THEN** the process prints the diagnosis that names the register and the tip, writes nothing and exits 9

### Requirement: A task record that cannot be read has one exit code
A task record cannot be read when a state file has an unsupported version, when a state file does not parse, and when `task.json` breaks an invariant of the task run. `gnomish run --resume` SHALL refuse such a branch as `gnomish status` refuses it: the shape report is printed, nothing is written and the process exits 7. The code SHALL be the same on an undelivered branch and behind a delivered tip, in host mode and in container mode.
**Implements**: FR19, FR22, UX2 of single-entry-task-run
**Notes**: Before single-entry-task-run a manual resume exited 1 for such a record on an undelivered branch and 7 behind a delivered tip, while `gnomish status` exited 7. The owner decided on 2026-12-24 that the fault has one code (design D5 of single-entry-task-run). `gnomish usage` is not bound by this requirement.

#### Scenario: An unsupported version is refused as status refuses it
- **WHEN** `--resume` opens a task whose `task.json` or `state.json` carries an unsupported version, in host mode or in container mode
- **THEN** the process prints the shape report that names the file and both versions, with no stack trace, writes nothing and exits 7

#### Scenario: A state file that cannot be read is refused as status refuses it
- **WHEN** `--resume` opens a task whose `task.json` does not parse, or parses and breaks an invariant of the task run, in host mode or in container mode
- **THEN** the process prints the shape report with the diagnosis that names `task.json`, writes nothing and exits 7

#### Scenario: An unreadable record has one exit code wherever it is met
- **WHEN** the same unreadable state file is met by `gnomish status` on an undelivered branch, by `--resume` on that branch, and by `--resume` behind a delivered tip whose `Completed` commit carries it
- **THEN** each of the three prints the shape report and exits 7, and none exits 1

## MODIFIED Requirements

### Requirement: Exit codes by outcome family
Exit codes SHALL split into two families at 10. Below 10 the tool itself could not do its job, with 0 reserved for success. From 10 up the factory reached a legitimate non-completed outcome, so a script can test `$? -ge 10`. All codes stay outside the shell signal zone (128+n); 1 and 2 keep their conventional roles. Code 8 is an operator precondition the run could not meet. Code 4 SHALL be returned by a `gnomish boxes rm` that left an object, and no run SHALL return it.
**Implements**: FR5, FR8 of remove-interactive-console; FR14 of add-sandbox-base-image; FR1, FR2 of split-long-spec-requirements; FR22, FR23 of harden-verification-integrity; FR14, FR18 of add-subscription-limit-gate; FR19, FR21, UX5 of model-task-run-aggregate; FR5, FR16 of unify-run-ending; FR19, FR20 of single-entry-task-run
**Notes**: Code 4 was used in the MVP for stdin ending inside an interactive adapter and stayed a gap until `gnomish boxes rm` filled it with a tool failure of its own: a removal the runtime did not carry out in full (design D21 of model-task-run-aggregate).
**Notes**: Code 8 is shared with `take` ("Shared codes mean the same in run"), in the spirit of `sysexits` `EX_CONFIG` (design D18 of add-sandbox-base-image); the preconditions it covers are the clone's ref format, the container runtime, the box's git floor and the image contract, each named in "Each tool failure has its exit code below 10".
**Notes**: Code 13 is a park with the reason `infra`, shared with `take` since unify-run-ending: before it `run` exited 10 for "cannot execute" and "cannot verify" too (design D3 of unify-run-ending).
**Notes**: Code 17 is a provider hold, shared with `take`: the model provider's account is out of quota or credit, and the run stopped with nothing recorded against the task (design D4 of add-subscription-limit-gate).
**Notes**: Codes 9, 15 and 16 were added by harden-verification-integrity (FR22, FR23) without this list; design D15 of add-subscription-limit-gate brings the list back to the codes the commands return. 15 and 16 are `take`'s codes for a refusal and for a dependency that did not answer.
**Notes**: Layered on `Exit codes by outcome family` as modified by `unify-run-ending` (sequenced before this change): the text is that change's text, with one line of "Each tool failure has its exit code below 10" edited (the line that names code 7), this change's IDs on the traceability line and the last note added; from `unify-run-ending` the note on code 13, "10 or 13 by the park reason" and the scenarios "An infrastructure escalation in run exits 13" and "A first write that failed exits 12" are to survive an inverted sync.
**Notes**: Code 7 is also the code of a `run --resume` that refuses a branch as `status` does, since model-task-run-aggregate for a delivered task and since single-entry-task-run for every branch whose state files read and make no run and for every branch whose record cannot be read (design D5 of single-entry-task-run). Code 9 keeps one meaning. Code 1 is no longer the code of a `run --resume` that met a state file of an unsupported version or one that does not parse.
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
- **AND** the exit code is 5 for a diverged branch on a claimless resume, 6 for a task not found (`status` / `usage` only), and 7 for a branch shape `status` refuses to inspect (a quarantine shape) and for a branch a `run --resume` cannot read as a run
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
