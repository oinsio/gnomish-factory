# Spec Delta: sandbox/execution-environment

## ADDED Requirements

### Requirement: The role and the task of an object are read from its stamp alone
The container adapter SHALL read the role of a docker object from its role label, and the task it belongs to from the task key its stamp carries. It SHALL NOT read either from the ending of an environment key or of a name. The names of the objects of a box SHALL be built and parsed by one owner.
**Implements**: FR6, NFR-S3 of own-sandbox-box
**Notes**: The environment key of a verification box and of a judge box still ends in `-v` and `-j`. The ending is part of an opaque key and decides nothing.

#### Scenario: A task whose id ends like a role keeps its own boxes
- **WHEN** a task whose sanitized id ends in `-v` runs a round in a box
- **THEN** the box is the round box of that task, the sweep judges it under that task, and no object of it is taken for the verification box of a shorter task id

#### Scenario: A helper of a verification box is judged under its task
- **WHEN** the sweep judges the seed helper or the guard of a verification box of a live tenure
- **THEN** the object is judged under the task of that tenure and classifies owned

#### Scenario: An object without the task key label is read as before
- **WHEN** the sweep reads an object that an older build stamped with no task key label
- **THEN** its task is the environment key without a `-j` or `-v` ending, as before, and the object is not relabelled

#### Scenario: A label value outside its grammar selects nothing
- **WHEN** an object's task key label holds a value that is no sanitized task key
- **THEN** the object is treated as one whose task cannot be read, and no box and no task is selected by that value

### Requirement: The harvest transport is the sandbox's value
The transport a harvest fetch reads a box through SHALL be a value the container adapter hands to the git adapter. The git adapter SHALL NOT spell a docker command and SHALL NOT classify docker's words.
**Implements**: FR12 of own-sandbox-box

#### Scenario: A harvest fetches through the transport it was handed
- **WHEN** the factory harvests the branch of a running box
- **THEN** the fetch reads the box through the transport the container adapter built for that box, and the harvested commits are the ones the box holds

#### Scenario: The git adapter spells no docker command
- **WHEN** the production sources of the git adapter are scanned for a docker command or a docker failure type
- **THEN** none is found

## MODIFIED Requirements

### Requirement: Runtime outage is an infrastructure failure
When the container runtime dies mid-task, the affected stage round SHALL classify as an infrastructure failure that burns no stage attempt, and SHALL be issued again as the `executor/infrastructure-retry` capability states. When the runtime is unavailable before any round of the claimed task, or does not answer again before a repeat, the run SHALL end with the typed precondition result: the claim is released, nothing is escalated, and under `serve` the container-runtime condition opens.
**Implements**: NFR-R1 of add-sandbox-core; FR14, FR15, NFR-R2 of add-sandbox-base-image; FR1, FR2 of split-long-spec-requirements; FR12 of add-decision-arbiter; FR14, FR15 of own-sandbox-box
**Notes**: The mid-task class is the existing infrastructure-failure class. Before own-sandbox-box the round escalated at once; the owner decided on 2026-12-24 that it is issued once more and escalates when the repeat fails the same way (design D14, D15 of own-sandbox-box).
**Notes**: A runtime that does not answer is the operator's precondition and a daemon condition, at the first box and before a repeat alike (design D19 of add-sandbox-base-image).

#### Scenario: Docker daemon dies mid-task
- **WHEN** the daemon becomes unreachable during a stage round and answers again within the wait of the retry capability
- **THEN** the round classifies as an infrastructure failure, the attempt counter is unchanged, the round is issued once more in a new box, and the task is not escalated

#### Scenario: Runtime unreachable at materialize returns the task
- **WHEN** the container runtime is unreachable when a claimed task's first box would be created
- **THEN** no box is created, the run ends with the typed precondition result, the claim is released with no abort marker and no escalation report, and under `serve` the container-runtime condition opens

#### Scenario: A check during a runtime outage follows the retry capability
- **WHEN** the runtime is unreachable when a check's fresh box would be created mid-task
- **THEN** the check's request is an infrastructure failure with the reason `environment`, issued again only as the `executor/infrastructure-retry` capability states, and cannot-verify when its retries end the same way

#### Scenario: A daemon that dies again under the repeat escalates the task
- **WHEN** the daemon dies during a stage round, answers again, and dies during the repeat of that round
- **THEN** the task escalates as cannot-execute with docker's words, the attempt counter is unchanged, and the round is not issued a third time

#### Scenario: A daemon that stays down mid-task returns the task
- **WHEN** the daemon dies during a stage round and does not answer again within the wait of the retry capability
- **THEN** the run ends with the typed precondition result, the claim is released with no abort marker and no escalation report, and under `serve` the container-runtime condition opens
