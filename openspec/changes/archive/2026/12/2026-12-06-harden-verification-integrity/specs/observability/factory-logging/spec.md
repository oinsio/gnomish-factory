# factory-logging — delta for harden-verification-integrity

## MODIFIED Requirements

### Requirement: Lifecycle anchor lines
The operator-plane lifecycle SHALL be anchored at INFO through a single owner
of the anchor vocabulary: claim acquired (both claim paths emit the identical
form), serve started (instance, WIP limit, grace, intervals), serve stopping
(reason), and the per-task summary. Remote-module lifecycle transitions —
container environment created/kept/disposed, git task-lifecycle commits —
SHALL log one INFO line at their own choke points following the same policy.
**Implements**: FR2 of harden-logging-observability; FR9 of harden-verification-integrity

#### Scenario: Claim is the first correlated line
- **WHEN** a task is claimed by any claim path
- **THEN** the log carries a claim-acquired INFO line for that taskId before
  any engine event of that task

#### Scenario: Container lifecycle is reconstructible
- **WHEN** a task's container environment is created and later disposed
- **THEN** the log carries one INFO line for the creation (environment key,
  image) and one for the disposal, and a failed dispose step logs which step
  failed for which environment

#### Scenario: A kept box is named when it is kept
- **WHEN** a round box is stopped and kept at a park
- **THEN** the log carries one INFO line naming the kept container and the task
