# Spec Delta: sandbox/docker-answers

## Purpose

How the factory reads docker's answer to a question or a command, and which answers it may act
on. A failure of docker is never taken for "nothing found", and an unreachable runtime has one
meaning on every path.

## ADDED Requirements

### Requirement: A docker command has four answers
A question or a command the factory gives docker SHALL be answered with a value, "no such object", "refused" or "docker unavailable". It SHALL be answered "no such object" only when docker delivered a listing that does not name the object. A command that did not run to its own exit SHALL be "refused" and SHALL carry how it ended. A command whose capture was cut SHALL be "refused" too.
**Implements**: FR1, NFR-P1 of own-sandbox-box
**Notes**: Docker gives one exit code for an object that is not there and for most other failures, so absence is read from a listing and never from a failed command (design D1).

#### Scenario: A delivered listing that does not name the object is no such object
- **WHEN** a command about one object fails and the listing by that object's name runs to its own exit with code zero and does not name it
- **THEN** the answer is "no such object"

#### Scenario: A failed command about an object docker still lists is refused
- **WHEN** a command about one object fails and the listing by that object's name names it
- **THEN** the answer is "refused", and it carries the command and docker's words

#### Scenario: A command that was cut off is refused
- **WHEN** a docker command is interrupted or killed on its deadline, whatever exit code it left
- **THEN** the answer is "refused"
- **AND** it says whether the command was interrupted or killed on its deadline

#### Scenario: A command whose capture was cut is refused
- **WHEN** a docker command exits with code zero while a descendant still holds its output at the post-exit bound
- **THEN** the answer is "refused" and names the cut, no reader receives the captured prefix as a value, and a best-effort step that asked skips its work instead of failing its caller

#### Scenario: A command that succeeded costs no further docker process
- **WHEN** a docker command runs to its own exit with code zero
- **THEN** its answer is read from that one process, and no follow-up command runs

### Requirement: A failed answer is never read as nothing
No consumer SHALL obtain "nothing found", "not running", "not there" or "no denials" from an answer that is refused or unavailable. A consumer that has no case of its own for such an answer SHALL receive a failure that carries the command, how it ended and docker's words. A step whose contract is best effort SHALL skip its work, report docker's words once, and take no destructive action.
**Implements**: FR2, NFR-R1, NFR-O1, NFR-S2 of own-sandbox-box

#### Scenario: A container whose state could not be read is not a remnant
- **WHEN** the inventory reads the state of a container and docker refuses the read
- **THEN** the box is not shown as stopped or as a remnant, and the read failure is named

#### Scenario: A guard whose state could not be read is not a missing guard
- **WHEN** the state of a box's guard is asked and docker refuses the read
- **THEN** the guard is not started again as if it were absent, and the failure carries docker's words

#### Scenario: A network that could not be inspected is not an open network
- **WHEN** the self-check asks whether the task network is internal and docker refuses the read
- **THEN** the self-check does not report that the network is not internal, and the box is not kept as rejected for that reason

#### Scenario: An image that could not be inspected is not an absent image
- **WHEN** the facts of an image are asked and docker refuses the read while it lists the image
- **THEN** the failure says docker refused the read, and no line says the image is not present

#### Scenario: A best-effort stop that was refused removes nothing
- **WHEN** a best-effort stop of a container is refused
- **THEN** the container is left as it is, one line carries docker's words, and no removal follows from that step

### Requirement: Docker unavailable has one meaning
"Docker unavailable" SHALL be decided in one place and SHALL leave the sandbox as one failure, the one the core classifies as the container-runtime operator precondition. It SHALL NOT end a run as a crash of the task. A command that docker answered with a refusal SHALL NOT be reported as an unreachable runtime. Whether the runtime is unreachable SHALL be decided by asking the runtime, never by the words of a failed command.
**Implements**: FR3, UX1, UX3, NFR-O2 of own-sandbox-box
**Notes**: What a run does with the failure inside a round is stated by "Runtime outage is an infrastructure failure" of `sandbox/execution-environment` and by the `executor/infrastructure-retry` capability: the round is issued once more.

#### Scenario: An outage at the self-check of a first box returns the task
- **WHEN** the runtime becomes unreachable after the first box of a claimed task was created and before its self-check ends
- **THEN** the run ends with the typed precondition result, the claim is released with no abort marker, and under `serve` the container-runtime condition opens

#### Scenario: An outage at the start of a guard is the same failure
- **WHEN** the runtime is unreachable when the guard of a new box would be started
- **THEN** the failure is the container-runtime precondition, with the same sentence and the same fix as an outage at the creation of the box

#### Scenario: An outage during the settlement of kept boxes is the same failure
- **WHEN** the runtime is unreachable when a resume lists or stops the boxes an earlier tenure left
- **THEN** the resume ends with the container-runtime precondition and no box is removed

#### Scenario: An outage during a harvest is reported by the sandbox
- **WHEN** the runtime becomes unreachable while the factory fetches from a box
- **THEN** the failure is the container-runtime failure, and no line classifies the words of the fetch

#### Scenario: An outage is told whatever docker printed
- **WHEN** a docker command fails because the runtime's address is a TCP port nobody listens on, a unix socket whose file is missing, or a unix socket whose file exists while nobody listens
- **THEN** the answer is "docker unavailable" in each of the three cases, although docker prints two different wordings for them

#### Scenario: A refused listing is not an unreachable runtime
- **WHEN** docker answers a listing of the box inventory with a refusal while the runtime answers
- **THEN** the command says that docker refused the listing and quotes it, and it does not advise to start docker

#### Scenario: The advice for an unreachable runtime is written once
- **WHEN** the production sources of the sandbox are scanned for the sentence that tells the operator to start docker
- **THEN** one file holds it

### Requirement: A probe docker could not run does not judge the image
The check of the box image's git version SHALL refuse the image only when the probe ran in the image: its git printed a version below the floor, printed no version, or could not be executed. A probe that was cut off, or that docker itself could not start, SHALL be the container runtime's failure and SHALL carry docker's words. It SHALL be reported as an unreachable runtime only when the runtime does not answer.
**Implements**: FR4, UX2 of own-sandbox-box
**Notes**: Docker reports a failure of its own with an exit code apart from the codes of a program that ran, measured on macOS and Linux (design D3).

#### Scenario: A probe cut off on its deadline is not a version refusal
- **WHEN** the git version probe is killed on the docker command deadline
- **THEN** no version refusal is raised, and the failure names the probe and says it was cut off

#### Scenario: A probe docker could not start is not a version refusal
- **WHEN** docker exits with its own failure code because it could not start the probe's container, while the runtime answers
- **THEN** no version refusal is raised, the failure quotes docker, and nothing advises to start docker or opens the container-runtime condition

#### Scenario: A probe that failed on an unreachable runtime is the outage
- **WHEN** the git version probe fails and the runtime does not answer the question that follows
- **THEN** the failure is the container-runtime precondition, as for every other docker command

#### Scenario: An image whose git cannot be executed is still refused
- **WHEN** the probe's container starts and reports that `git` cannot be executed
- **THEN** the image is refused with the runtime's complaint, as before

### Requirement: The runtime probe honours the configured deadline
The probe that decides whether container mode is available SHALL run under the configured docker command deadline, as every other docker management command does.
**Implements**: FR11 of own-sandbox-box

#### Scenario: A shortened deadline bounds the runtime probe
- **WHEN** the operator sets the docker command timeout to ten seconds and the daemon does not answer the probe
- **THEN** the probe ends within that deadline and container mode is reported unavailable

### Requirement: The readers of a docker exit code are listed
The production sources of the sandbox that read the exit code of a docker invocation, and those that spell a docker command, SHALL be the owners and a list of named exemptions. A file outside the lists SHALL fail the build.
**Implements**: FR13 of own-sandbox-box

#### Scenario: A new reader of a docker exit code fails the build
- **WHEN** a production file outside the list reads whether a docker result exited with zero
- **THEN** the architecture spec fails and names the file and the list

#### Scenario: A new speller of a docker command fails the build
- **WHEN** a production file outside the list of command builders spells a docker subcommand as a literal
- **THEN** the architecture spec fails and names the file and the list

#### Scenario: A stale entry of a list fails the build
- **WHEN** a listed file no longer reads an exit code or spells a command
- **THEN** the architecture spec fails and names the entry
