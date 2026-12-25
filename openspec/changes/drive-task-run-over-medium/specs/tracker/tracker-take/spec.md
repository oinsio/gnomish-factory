# Spec Delta: tracker/tracker-take

## MODIFIED Requirements

### Requirement: Revocation detected at round boundaries
After every durably persisted round the factory SHALL verify the task is still
ours and alive in one tracker query — not closed, claim intact, state not changed
by a human. On revocation, it SHALL salvage uncommitted work through the bound
task environment, push it best-effort factory-side, post a structural "work
stopped" note, release the claim, leave the tracker state untouched, and keep
the branch and the working copy per the keep semantics of git-task-persistence.
**Implements**: FR15 of add-tracker-port; FR5, FR6 of add-sandbox-core; FR6 of drive-task-run-over-medium
**Notes**: Since drive-task-run-over-medium one handler ends a revoked claim in both execution modes. Only the salvage differs by mode.

#### Scenario: Issue closed under a working gnome
- **WHEN** a human closes the issue while a round is executing
- **THEN** at the next round boundary the run stops, salvages and pushes the work,
  posts the stop note, releases the claim, and reports the revocation result

#### Scenario: Revoked sandboxed task keeps a stopped environment
- **WHEN** revocation is detected while the task runs in container mode
- **THEN** leftovers are salvage-committed inside the environment and harvested,
  the push runs factory-side after the harvest, and the environment is left as
  the claim loss found it — neither stopped nor disposed by the run — so the
  lifecycle sweep classifies it unowned and stops it, volume and network
  retained

#### Scenario: Revoked host task keeps its worktree
- **WHEN** revocation is detected while the task runs in host mode
- **THEN** leftovers are committed as a salvage commit in the worktree, pushed best-effort,
  and the worktree is kept

#### Scenario: Revocation is a runner result, not an engine outcome
- **WHEN** a run stops on revocation
- **THEN** the run reports the revocation as its own runner-level result, and no engine
  `TaskOutcome` is produced for it

#### Scenario: A host run and a box run end a revoked claim by the same tracker writes
- **WHEN** a claim is revoked during a host-mode run and during a container-mode run of the same task
- **THEN** each posts one stop note and then releases, and neither writes a park, an abort record or a finish

#### Scenario: A revocation over an interrupted verification salvages nothing
- **WHEN** a claim is revoked while the registered commit is a pending verification
- **THEN** no salvage commit is written in either mode, and the stop note says that the leftovers were kept
