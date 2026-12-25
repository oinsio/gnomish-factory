# Spec Delta: serve/factory-serve

## MODIFIED Requirements

### Requirement: Serve assesses operator preconditions at startup
Before any tracker claim, `serve` SHALL run the checks a slot runs for the operator preconditions whose answer does not depend on a task: the factory clone's ref format, the sandbox plan, the image contract and the box's git floor, in the order a slot meets them. It SHALL exit with code 8 on the first refusal, printing that check's own message. The assessment SHALL write nothing to the tracker, the clone or the container runtime.
**Implements**: FR13, NFR-R3, UX3, G6 of add-sandbox-base-image; FR6 of unify-run-ending
**Notes**: Code 8 is the code `run` and `take` return for the same refusals. Before unify-run-ending the startup exited 1. The other startup failures (an unreachable tracker, a default branch that cannot be bound) keep code 1.
**Notes**: The factory's own git version check is the precedent; the per-task checks stay for what the operator can change under a running daemon (design D17).

#### Scenario: A clone on the files backend refuses the daemon at startup
- **WHEN** `serve` starts on a factory clone whose ref backend is `files` and the tracker holds a `Ready` task
- **THEN** the process exits as a startup failure with the ref-format refusal and its migration remedy, and the tracker shows no claim and no working label

#### Scenario: An unreachable container runtime refuses the daemon at startup
- **WHEN** `serve` starts with a container-bound pipeline while the container runtime is unreachable
- **THEN** the process exits as a startup failure naming the runtime, before the label-provisioning smoke test runs

#### Scenario: A stale image refuses the daemon at startup
- **WHEN** `serve` starts with a sandbox image whose contract label is missing or names another version
- **THEN** the process exits as a startup failure printing the contract refusal with its `FROM` line, and no box was created

#### Scenario: Preconditions that hold let startup continue unchanged
- **WHEN** every precondition holds
- **THEN** startup proceeds to the label-provisioning smoke test and the assessment left no trace: no claim, no clone write, one container start at most (the floor probe)

#### Scenario: A refused startup exits with the code of an unmet operator precondition
- **WHEN** `serve` starts and one of the assessed preconditions refuses
- **THEN** the process exits 8, and a startup that fails because the tracker is unreachable exits 1
