# executor/wire-contract — delta for harden-verification-integrity

## ADDED Requirements

### Requirement: A verdict request names the protected paths the attempt changed
A `verdict` request SHALL carry the protected paths the attempt changed as the optional role
input `protectedChanges`, one entry per path with the glob that protected it and the change
kind. An absent field SHALL read as an empty list, so an executor built before the field reads
the request unchanged.
**Implements**: FR4, NFR-O1 of harden-verification-integrity

#### Scenario: The request carries the protected changes
- **WHEN** an attempt edits a protected file and a verdict request is built
- **THEN** its `roleInputs.protectedChanges` names the path, the glob and the change kind

#### Scenario: An absent protected-change list reads as empty
- **WHEN** a verdict request without `protectedChanges` is read
- **THEN** it reads without error and its protected-change list is empty

## MODIFIED Requirements

### Requirement: A recorded key is adopted only over an unchanged working copy
An executor that adopts a key from the task's pending record on resume SHALL accept its working
copy's view as the adopted run's before-view only when `HEAD` is the commit the factory put that
working copy on and the only other difference is the factory's own `state.json` lag; any other
view, or none, SHALL make the poll `failed/infrastructure` naming the key and the changed paths or
`HEAD`, with no process spawned.
**Implements**: FR3, FR11 of migrate-verify-to-executor-contract; FR9 of harden-verification-integrity
**Notes**: The commit the factory put the working copy on is, in a box, the commit the box was created at — the attempt commit for a check's box, the round's last registered commit for the box of a round restored from its pending record — and on the host the round's last registered commit; equality decides, never membership of the round's chain.
**Notes**: The expected `HEAD` is handed to the executor by its binding, never read from the working copy; a round with no registered commit adopts nothing.
**Notes**: The lag is `.gnomish-task/state.json` with the index's and the working tree's copies equal to each other and to the `state.json` of one of the round's registered commits — the first-parent chain from its last registered commit down to its snapshot, read on the factory's side by the walk the resume already makes (design D14, D21).
**Notes**: A host resume may reuse the task worktree a killed check program wrote into; a box is never reused, so a resume in container mode starts from a box created at the expected commit, whose index and working tree equal `HEAD` — the `state.json` lag arises on the host only (ADR 0021; design D11, D12).
**Notes**: The baseline is a durable identity, the commit the factory put the working copy on, judged by the same owner as the factory's move during a run (design D14 as amended 2026-11-13, D21 "The lag the write leaves behind"; crash-consistency items 13 and 14), never a view re-taken on each poll.

#### Scenario: Adoption over a changed working copy is refused
- **WHEN** a resuming instance is handed a recorded key and its working copy holds a change against `HEAD` other than the factory's own `state.json` lag
- **THEN** the result is `failed/infrastructure` naming the key and the changed paths, no process is spawned, and the check resolves as cannot-verify

#### Scenario: A resume over the pending commit's lag adopts the key
- **WHEN** a resuming instance on the clone where the run was started is handed a recorded key, its working copy's `HEAD` is the round's registered pending commit, its index and working tree keep the `state.json` of an earlier registered commit of the round, and nothing else changed
- **THEN** the key is adopted, the program is spawned with `poll` and that key, and the answer that ends the run is judged against the view taken at the adoption

#### Scenario: Adoption away from the expected commit is refused
- **WHEN** a resuming instance is handed a recorded key and its working copy's `HEAD` is not the commit its binding expects
- **THEN** the result is `failed/infrastructure` naming the key and `HEAD`, and no process is spawned

#### Scenario: HEAD on an earlier commit of the round's chain is refused
- **WHEN** a resuming instance on the clone where the run was started is handed a recorded key, the round's last registered commit is a pending commit, and its working copy's `HEAD` is the round's snapshot or an earlier pending commit of the round
- **THEN** the result is `failed/infrastructure` naming the key and `HEAD`, and no process is spawned
