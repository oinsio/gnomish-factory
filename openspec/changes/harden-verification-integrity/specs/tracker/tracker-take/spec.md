# tracker-take — delta for harden-verification-integrity

## MODIFIED Requirements

### Requirement: Container-bound stages run through take
`gnomish take` (explicit ref, bare auto-take, and batch) SHALL execute container-bound stages through the same container assembly as `gnomish run`: fresh claim, tracker-driven resume with decision collection, salvage on takeover and revocation, keep-on-non-completed-exit, and `--discard-work` all function in container mode.
**Implements**: FR1, FR2, NFR-R4 of add-serve-sandbox-lifecycle; FR1 of add-serve-sandbox-lifecycle; FR9 of harden-verification-integrity

#### Scenario: A delivered container task with a pending finish reconciles by ref
- **WHEN** a container-mode task records `Completed` — its cleanup commit having stripped `.gnomish-task/` from the branch tip — while its tracker finish never landed, and the task is taken again by ref
- **THEN** the deferred finish is posted from the branch's own delivered state and the task ends `Finished`, with zero engine rounds and no environment created — identical to the host-mode reconcile

#### Scenario: Tracker task completes in a container
- **WHEN** take claims a task whose stages are container-bound
- **THEN** the pipeline runs in the box, the branch is harvested and pushed, the outcome is recorded, and the environment is disposed — identical to the run-mode container path

#### Scenario: Takeover salvages from the kept box
- **WHEN** take seizes a task whose previous holder's claim went stale, and that holder's stopped box survives
- **THEN** resume salvages the un-harvested work from the kept box's volume (or from the surviving volume alone when its container is gone), disposes what survived, and continues from the recorded pipeline position in a box created for the next attempt

#### Scenario: Takeover of a task whose box still runs stops it first
- **WHEN** take seizes a task whose previous holder's claim was removed while that holder's round box is still running
- **THEN** resume stops that box before anything is salvaged from it, and never runs a round in it

#### Scenario: Take labels its objects tracked
- **WHEN** take creates a container, volume, or network for a container-bound stage
- **THEN** each object carries the `tracked` label

#### Scenario: Host-mode take is unchanged
- **WHEN** take claims a task whose stages are host-bound
- **THEN** the pipeline runs in the task worktree as before, and no container object is created

## ADDED Requirements

### Requirement: A tracker report lists the rounds the task branch records
The finish report and the checkpoint report SHALL list the task's rounds, stage by stage, as
read from the task branch's history up to its registered commit, never from the state the run
holds in memory. A history that cannot be read SHALL be named by a line of the report, and the
report SHALL still be posted.
**Implements**: FR24, UX2 of harden-verification-integrity; FR18, NFR-O1 of add-tracker-port
**Notes**: The state file keeps the current stage's rounds only, and none at the pipeline's end; the read is the usage report's own walk of the history (design D5 as amended 2026-12-05).

#### Scenario: The finish report lists every stage's rounds
- **WHEN** a task completes after two stages that each passed in one round
- **THEN** the finish report lists both stages, each with its round and that round's check results

#### Scenario: A checkpoint report lists the stages before the gate
- **WHEN** a stage passes and advances, and the next stage passes at a manual gate
- **THEN** the checkpoint report lists both stages with their rounds

#### Scenario: A recovered finish posts the same report
- **WHEN** a run is killed after the completed outcome is recorded and before the tracker finish,
  and a later pickup finishes the task
- **THEN** the report it posts lists the same rounds, in the same words, as the report of a run
  that was not killed

#### Scenario: An unreadable round history is said, not hidden
- **WHEN** the task's round history cannot be read at the finish
- **THEN** the report carries a line saying the rounds are unavailable and why, and the task is
  finished on the tracker

### Requirement: A tracker report's round listing is bounded
The round listing of a tracker report SHALL fit the factory's tracker comment budget. When the
full listing does not fit, the oldest rounds SHALL be listed by their summary line only, and the
report SHALL say how many rounds were shortened and name the `gnomish usage` command.
**Implements**: FR24 of harden-verification-integrity
**Notes**: The budget comes from the tightest comment limit among the supported trackers, the one the abort report's cause is already cut to.

#### Scenario: A long history is shortened from its oldest round
- **WHEN** a task's rounds render to more text than the budget holds
- **THEN** the report fits the budget, its newest rounds are listed in full, its oldest by their
  summary line, and one line gives the count of shortened rounds and names `gnomish usage`
