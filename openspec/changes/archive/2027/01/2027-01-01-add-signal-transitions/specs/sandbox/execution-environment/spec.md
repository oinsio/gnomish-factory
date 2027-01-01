# Delta: sandbox/execution-environment

## MODIFIED Requirements

### Requirement: Host adapter mechanics
A host adapter SHALL implement the port over worktree and `ProcessBuilder` mechanics: materialize = git worktree of the factory clone, exec = local subprocess with the working copy as working directory, harvest = no-op (the branch is already in the factory clone), scratch = a factory-private temp directory outside the worktree. The round's answer file SHALL be the envelope's path on the task branch in a branch mode, and a factory-private per-round temp file in place.
**Implements**: FR2 of add-sandbox-core; FR19 of migrate-verify-to-executor-contract; FR5, NFR-R1 of add-signal-transitions
**Notes**: In a branch mode a host and a box name the same answer path (design D22 of add-signal-transitions). The temp file of the in-place mode is `DecisionFileTransport`'s; it and `BranchDecisionFile` share the variable name as a declared pair, recorded in `docs/sync-pair-registry.md`.
**Notes**: The snapshot of a completed git-mode host round is design D22 of migrate-verify-to-executor-contract; the commit shape of each round is the `git/git-task-persistence` capability's "Host round atomicity".

#### Scenario: Host adapter keeps worktree mechanics
- **WHEN** a pipeline runs through the host adapter
- **THEN** the working copy is a git worktree of the factory clone, processes run as local subprocesses, and harvest performs no fetch; a round with no snapshot closes with the single round commit, and a completed git-mode round closes with its snapshot commit and exactly one round commit above it, the round's pending commits, if any, between them

#### Scenario: Host passport declares no isolation
- **WHEN** the host adapter's capability passport is read
- **THEN** it declares no isolation, stating that the env allowlist bounds environment variables only, not filesystem access

#### Scenario: Mode-independent discipline applies in host mode
- **WHEN** a pipeline runs through the host adapter
- **THEN** the layered env allowlist, stdin prompts, law binding, the findings funnel, the pin-check and factory git hardening apply as in sandboxed modes; only the isolation mechanics differ. In a branch mode the gnome's answer file is the envelope's path on the task branch, as in a box, and in place it is a factory-private per-round temp file

#### Scenario: A host round in a branch mode writes its answer into the envelope
- **WHEN** a host round of a git-mode run ends with a decision request or a signal
- **THEN** the answer file is the envelope's path for that round's token, and the task branch carries it: the round's snapshot for a signal, and the round commit for a decision request, which has no snapshot
