# sandbox/execution-environment

## MODIFIED Requirements

### Requirement: Runtime outage is an infrastructure failure
When the container runtime dies mid-task, the affected stage round SHALL classify as an infrastructure failure: it is not retried, no stage attempt is burned, and the task escalates at once with a "cannot execute" report. When the runtime is unavailable at materialize, before any round of the claimed task, the run SHALL end with the typed precondition result instead: the claim is released, nothing is escalated, and under `serve` the container-runtime condition opens.
**Implements**: NFR-R1 of add-sandbox-core; FR14, FR15, NFR-R2 of add-sandbox-base-image; FR1, FR2 of split-long-spec-requirements; FR12 of add-decision-arbiter
**Notes**: The mid-task class is the existing infrastructure-failure class, consistent with the other failure classes. Work in progress is the task's and is escalated; a box that never started is the operator's precondition and is a daemon condition (design D19).

#### Scenario: Docker daemon dies mid-task
- **WHEN** the daemon becomes unreachable between rounds
- **THEN** the round classifies as an infrastructure failure, the attempt counter is unchanged, and the task escalates as cannot-execute at once, the round not retried

#### Scenario: Runtime unreachable at materialize returns the task
- **WHEN** the container runtime is unreachable when a claimed task's first box would be created
- **THEN** no box is created, the run ends with the typed precondition result, the claim is released with no abort marker and no escalation report, and under `serve` the container-runtime condition opens

#### Scenario: A check during a runtime outage follows the retry capability
- **WHEN** the runtime is unreachable when a check's fresh box would be created mid-task
- **THEN** the check's request is an infrastructure failure with the reason `environment`, issued again only as the `executor/infrastructure-retry` capability states, and cannot-verify when its retries end the same way
