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
