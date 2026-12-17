# executor/agent-round-runner

## ADDED Requirements

### Requirement: The runner places a dialect's round files
A dialect SHALL declare the files a round needs, each by a one-segment name and its content. The runner SHALL give every round a directory of its own in the environment's scratch space, place the declared files there before the launch, and point the describe's configuration-directory variable at it. The dialect SHALL learn a file's path from the runner without touching the disk. The runner SHALL write no file a dialect did not declare.
**Implements**: FR12, NFR-S4 of decouple-core-from-claude

#### Scenario: Declared files exist before the launch
- **WHEN** a dialect declares the file `answer-schema.json` and renders an argument that names its path
- **THEN** the file exists in the round's directory with the declared content when the process starts, and the launched arguments carry that path

#### Scenario: The configuration directory is the round's directory
- **WHEN** a dialect's describe declares a configuration-directory variable
- **THEN** the child's environment sets that variable to the round's directory, which holds the files the dialect declared and no other file the factory wrote

#### Scenario: A dialect that declares no file gets an empty directory
- **WHEN** a dialect declares no round file
- **THEN** the runner writes nothing into the round's directory

#### Scenario: A file name with a separator is refused
- **WHEN** a dialect declares a file named `a/b` or `..`
- **THEN** the round ends `failed/infrastructure` naming the file name, nothing is written and no process is launched

#### Scenario: Two rounds never share a directory
- **WHEN** two rounds of one agent run in one environment
- **THEN** each has its own directory and neither sees the other's files

### Requirement: The observed CLI version is reported with the result
The runner SHALL ask the dialect for the CLI version the round's events carry and SHALL report it as the result's tool version, for a completed round and for a failed one alike. A round whose events carry no version SHALL report none. The runner SHALL launch no process to learn a version.
**Implements**: FR13, NFR-P1, NFR-R3 of decouple-core-from-claude

#### Scenario: A completed round reports the version it observed
- **WHEN** a round's events carry the CLI version `2.1.347` and the round completes
- **THEN** the result's tool version is `2.1.347`

#### Scenario: A failed round reports the version it observed
- **WHEN** a round's events carry a CLI version and the round ends `failed`
- **THEN** the result carries that tool version

#### Scenario: A round with no version in its stream reports none
- **WHEN** a round's events carry no CLI version
- **THEN** the result carries no tool version and the round's status is unchanged

#### Scenario: A round launches one process
- **WHEN** a round runs to its end
- **THEN** the environment received exactly one launch for it

### Requirement: A CLI below the dialect's lower bound is warned about
A dialect SHALL declare the lowest CLI version it supports and the newest it was tested with. When a round's observed version is below the lower bound, the runner SHALL raise one warning event naming the agent, the observed version and the lower bound, and the round SHALL go on. A version above the tested one, and a version text that is no dotted number, SHALL raise no warning.
**Implements**: FR14, NFR-O4 of decouple-core-from-claude

#### Scenario: A version below the lower bound raises one warning
- **WHEN** a round observes a version below the dialect's lower bound
- **THEN** one warning event names the agent, the observed version and the lower bound, and the round's result is what it was without the warning

#### Scenario: A version above the tested one raises no warning
- **WHEN** a round observes a version above the dialect's tested version
- **THEN** no warning event is raised

#### Scenario: A version that is no dotted number raises no warning
- **WHEN** a round observes the version text `nightly`
- **THEN** no warning event is raised, and the result carries the text as its tool version

### Requirement: An infrastructure failure names the CLI version
The reason of an agent round that ends `failed/infrastructure` SHALL name the CLI version the round observed, or state that none was observed, together with the dialect's lower bound and tested version.
**Implements**: NFR-O2 of decouple-core-from-claude

#### Scenario: The failure names the observed version
- **WHEN** a round that observed the version `2.1.347` ends `failed/infrastructure`
- **THEN** the reason names `2.1.347`, the dialect's lower bound and its tested version

#### Scenario: The failure says that no version was observed
- **WHEN** a round ends `failed/infrastructure` before any event carried a version
- **THEN** the reason says that no CLI version was observed, and names the lower bound and the tested version

### Requirement: A line the dialect cannot read never fails a round
A stdout line the dialect does not recognise SHALL yield no event and SHALL NOT fail the round: an event of an unknown type, a record of a known type with unknown fields, and a line that is no complete record. The round's outcome SHALL be decided by the events the dialect did read.
**Implements**: FR15 of decouple-core-from-claude

#### Scenario: An event of an unknown type is passed over
- **WHEN** a recorded stream holds an event of a type the dialect does not know, among the events of a completed round
- **THEN** the round completes with the answer and the usage of the same stream without that event

#### Scenario: A torn line is passed over
- **WHEN** a stream holds a line in which one record is cut by another, so that the line is no complete record
- **THEN** the line yields no event, and the round's outcome is decided by the other events

#### Scenario: A line that is no record is passed over
- **WHEN** a stream holds a line of plain text
- **THEN** the line yields no event and the round does not fail

### Requirement: Every dialect passes one contract suite
One contract suite SHALL state what the runner relies on from any dialect. Every dialect of the catalog and the fake dialect of the test fixtures SHALL pass it over its own recorded streams. A dialect SHALL declare a difference through the suite's declared options, never by skipping a feature. A catalog agent with no run of the suite SHALL fail the build.
**Implements**: FR16, G5 of decouple-core-from-claude

#### Scenario: Two dialects run every feature of the suite
- **WHEN** the contract suite runs
- **THEN** every feature is executed for the Claude dialect and for the fake dialect, and none is skipped

#### Scenario: A catalog agent without a suite run fails the build
- **WHEN** the catalog lists an agent for which no run of the contract suite exists
- **THEN** the gate fails naming the agent

### Requirement: The operator's extra arguments precede the isolation flags
The runner SHALL hand the operator's program and extra arguments for the round's agent to the dialect, which places the extra arguments where it documents. The flags that disable repo-local policy sources SHALL remain the last arguments of the launch. The runner SHALL refuse no extra argument, and a round whose agent has a configured program or extra arguments SHALL show them in a log line.
**Implements**: FR9, NFR-S2, NFR-O3 of decouple-core-from-claude

#### Scenario: Extra arguments are launched before the isolation flags
- **WHEN** the operator configured two extra arguments for the round's agent
- **THEN** the launched arguments hold both, in order, and the policy-disabling flags follow them as the last arguments

#### Scenario: An extra argument that repeats a dialect flag is passed unchanged
- **WHEN** an extra argument repeats a flag the dialect itself renders
- **THEN** the launch carries both and the round is not refused

#### Scenario: A configured program and extra arguments are shown
- **WHEN** the operator configured a program or extra arguments for the round's agent
- **THEN** a log line of the round names the program and the arguments

#### Scenario: Without extra arguments the launch is the dialect's own
- **WHEN** the operator configured nothing for the round's agent
- **THEN** the launched arguments are the dialect's rendered arguments followed by the policy-disabling flags, and no log line names a program or extra arguments

## MODIFIED Requirements

### Requirement: Dialect contract
A dialect SHALL provide describe fields, argv rendering for a request (compiled policy, model,
bounds, answer schema), the files the round needs, event parsing into progress and usage, the
CLI version the round observed, final-answer extraction, and exit-code mapping to status with
`limit` for turn or budget stops. The runner SHALL depend on
nothing else from the vendor.
**Implements**: FR2, FR8, G1, UX2 of extract-agent-round-runner; FR12, FR13 of decouple-core-from-claude

#### Scenario: Second dialect needs no runner change
- **WHEN** a fake dialect with a different event format is registered in test fixtures
- **THEN** all three roles complete through the unchanged runner

#### Scenario: Exit without result is infrastructure
- **WHEN** the CLI exits non-zero having emitted no result event
- **THEN** the status is `failed/infrastructure` naming the exit code and the stderr tail

#### Scenario: Turn limit is a limit stop
- **WHEN** the dialect reports a turn-limit stop
- **THEN** the status is `failed/limit` naming the bound and no attempt is burned
- **AND** the escalation report reads `budget exhausted: <bound>`
