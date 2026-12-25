# Design: own-sandbox-box

## Context

See `proposal.md`, "Why", for the fault. This change is sequenced after `fix-torn-pair-read` and
after the sibling `answer-git-questions-once`. It builds on the code those two leave.

Paths below use `SD` for
`sandbox/docker/src/main/java/com/github/oinsio/gnomish/sandbox/environment`, `A` for
`application/src/main/java/com/github/oinsio/gnomish/app`, `AG` for
`adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git`, `B` for
`bootstrap/src/main/java/com/github/oinsio/gnomish/app`, `AA` for
`adapters/agent/src/main/java/com/github/oinsio/gnomish/adapter/agent/program` and `DE` for
`domain/src/main/java/com/github/oinsio/gnomish/domain/engine`.

### What the code does today

The factory runs docker through one process seam, `SD/DockerCli.java`. `run` returns a
`SD/DockerResult.java` (exit code, both streams, how the invocation ended). It throws
`SD/DockerUnavailableException.java` when the binary cannot be launched, or when a command that
ran to its own exit printed the words "cannot connect to the docker daemon"
(`SD/DockerCli.java:118-126`). It throws `CutCaptureException` of `subprocess` when the command
exited with code zero while its output was cut at the post-exit bound (`SD/DockerCli.java:110-112`,
`:185-188`). Fifteen files of `sandbox/docker` call `docker.run`, and each reads `ok()` or
`exitCode()` by itself.

A box is four docker objects: a container, a guard container, a volume and a network. Their
names are `gnomish-<kind>-<environment key>-<suffix>`, with a suffix minted when the box is
created. The environment key is the task key for the round box, and the task key plus `-v` or
`-j` for a verification box and a judge box. Every object carries the box stamp as labels.

What the code already does right, and what this design keeps:

- A box that exists is reached only through `SD/KeptBox.java`, which has no `exec` and no start.
  `BoxReentryBoundarySpec` holds that.
- "Is the box gone" is judged by what docker lists afterwards, never by the exit codes of the
  removals (`SD/ContainerEnvironmentDisposal.java:47-62`, `SD/KeptBoxes.java:76-100`). A listing
  that failed there means "still there". This is the reading this design generalises.
- The operator's removal and the resume's settlement already remove exactly one box by its
  `BoxName` (`SD/BoxRemoval.java:41-60`, `SD/KeptBoxSettlement.java:113-134`).
- `SD/DockerLabelFormat.java` is the one parser of docker's label list.

### What the callers do, re-read on 2026-12-23

The review that found the faults did not re-read four callers in `application`. They were read
for this design.

- `A/ContainerResumePreparation.java:59-80` settles the boxes an earlier tenure left before
  the resumed run creates any box. Its comment says so ("It asks for no box"), and the five
  callers (`ContainerResumeOutcomes`, three places, and `TakeContainerResumeRunner`, two) call
  it before the drive. The settlement lists by the round box's key only
  (`SD/KeptBoxSettlement.java:45`, `baseKey`), so verification and judge boxes are never
  settled by a resume. They are left to the sweep.
- A new process has a new instance id, and a new claim has a new claim epoch. So on every path
  read, no box of the present tenure exists when the settlement lists. The subtraction of
  `SD/KeptBoxes.java:54-55` therefore subtracts nothing on these paths. The consequence "a
  failed second listing removes the present tenure's boxes" needs a box of the present tenure
  at that moment, and no caller was found that makes one. Task 1.3 shows the fault on the
  component and says whether a path reaches it. The consequence of a failed first listing (the
  kept box is passed over, its salvage is skipped, its guard is not read) is reached by every
  resume.
- `A/serve/SandboxLifecycleTick.java:89-92` runs the sweep on its own thread for the daemon's
  whole life, beside the slots. So a sweep pass does run while a live tenure verifies in a
  verification box. The stale box of a dead run is judged `UNOWNED`, or `LEFTOVER` when the
  same process made it (`A/sandboxlifecycle/TenureOwnershipPass.java:79-82`), and a
  verification box is disposed on sight (`SD/SandboxLifecycleDecision.java:154-169`). The
  removal then lists every box of the key `T-v`.
- `A/ContainerGitModeRunner.java:61-87` runs the sweep before its first box, with no
  ownership (`B/ContainerRunTermination.java:73-83`). That pass judges `manual` objects by age
  alone. Its removal has no mode and no project in its selector either, so an aged `manual`
  box takes a `tracked` box of the same key with it.
- `A/ContainerTakeSupport.java` only carries the support factory and decides nothing.
- A docker outage met by the sweep itself is not a task failure. `take` and `run` swallow it
  with one line (`A/TakeCommandSupport.java:73-82`, `B/ContainerRunTermination.java:73-83`), and
  the daemon's tick fails as a tick. That part of the fault is not confirmed and is not
  changed.

### What a round does today when the runtime goes away, read on 2026-12-24

The owner decided on 2026-12-24 that a task is no longer escalated at once when docker dies
inside a round (D14 to D16). This is what the code does today. None of it was reproduced on a
real daemon, so tasks 1.10 and 1.11 measure it first.

- The first box of a claimed task is created before the engine starts
  (`A/FirstBoxStep.java:42-44`). An unreachable runtime there is
  `ContainerRuntimeUnavailableException`, the container-runtime precondition
  (`A/OperatorPreconditionRefusals.java:42`). The claim is released and nothing is escalated.
- Every later box of a stage round is created inside the round's open
  (`AG/SandboxRoundEnvironmentSource.java:120-128`, through `AG/RoundBox.java`). A failure
  there leaves `ProgramStageExecutor.execute` (`AA/ProgramStageExecutor.java:84-87`) as a
  throw. The engine turns every throw of a round but a `RunEndingRefusal` into a
  `failed/infrastructure` result (`DE/RoundExecution.java:114-121`), and the attempt loop
  escalates it as cannot-execute with nothing recorded (`DE/StageAttemptLoop.java:130-135`).
- Inside the round the guard is probed before and after the request
  (`AA/GuardedExecutor.java:106-124`). A guard that is not running, or a runtime that cannot
  say, makes the result `failed/infrastructure` with the reason `environment`, or `no-result`
  when the answer was `pending`. The round is discarded and not closed
  (`AA/ProgramStageExecutor.java:127-132`). This probe is what sees a daemon that died under
  the agent's `docker exec`, since the exec itself only shows a program that exited non-zero
  (NG2 of the proposal).
- Every other failure of the round's own mechanics, the closing snapshot and its harvest
  included, is caught in one place, the round is discarded, and the result is
  `failed/infrastructure` with no reason (`AA/ProgramStageExecutor.java:157-169`).
- The run then ends as an escalation. The keep at its end stops the box and leaves its volume
  (`B/ContainerRunTermination.java:194-197`). The next resume salvages the work of that box
  (`B/ContainerLeftovers.java:55-61`).
- One owner issues a request again: `B/InfrastructureRetry.java:79-110`. It repeats the
  `start` of a `verdict` or a `decision` request whose result has the reason `environment`,
  at most twice, after waits of 2 s and 10 s (`:46`). Its consumers are `B/CheckRound.java`
  and `B/ConsultRound.java`. A check's box that could not be created gets that reason from
  `CheckEnvironmentUnavailableException.reasonOf`. A stage round is never issued again: the
  stable requirement "Only the start of a verdict or decision request is retried" forbids it,
  and NG5 of `add-decision-arbiter` deferred it to "the first change that returns a task
  stopped by an infrastructure failure to work without a human". This change is that change.
- The owner asks nobody whether the runtime is back. A check whose box cannot be created
  during an outage is tried three times within twelve seconds and is then cannot-verify.

### Facts measured for this design

Measured on 2026-12-23 on macOS 15.7.3 with Docker client and server 29.4.0 (Docker Desktop).
Task group 1 measures each again on macOS and on Linux before any decision is implemented
(`design-decisions.md`, "A platform fact is measured on every platform CI runs").

| Command | Case | Exit | What docker printed |
|---|---|---|---|
| `inspect`, `container inspect`, `image inspect` | the object is not there | 1 | "no such object", "No such container", "No such image" |
| `rm`, `volume rm`, `network rm`, `stop`, `logs` | the object is not there | 1 | "No such container", "no such volume", "not found" |
| `ps -a --filter name=…`, `volume ls --filter name=…`, `network ls --filter name=…`, `images -q <ref>` | the object is not there | 0 | nothing |
| `network create <name>` | the name exists | 1 | "already exists" |
| `volume create <name>` | the name exists | 0 | the name |
| `run --rm <image> <a command the image lacks>` | the container cannot execute the command | 127 | the runtime's complaint |
| `run --rm <image> sh -c 'exit 7'` | the program exits 7 | 7 | nothing |
| `version`, `ps -a`, `inspect` | `DOCKER_HOST` names a TCP port nobody listens on | 1 | "Cannot connect to the Docker daemon at tcp://…. Is the docker daemon running?" |
| `version`, `ps -a`, `inspect` | `DOCKER_HOST` names a unix socket whose file does not exist | 1 | "failed to connect to the docker API at unix://…; check if the path is correct and if the daemon is running: dial unix …: connect: no such file or directory" |
| `version`, `ps -a`, `inspect` | `DOCKER_HOST` names a unix socket whose file exists and nobody listens on it | 1 | "Cannot connect to the Docker daemon at unix://…. Is the docker daemon running?" |
| `version --format '{{.Server.Version}}'` | the daemon answers | 0 | the version |
| `version --format '{{.Server.Version}}'` | the daemon is unreachable, each of the three cases above | 1 | an empty line on stdout, and the words of that case on stderr |
| `network connect <network> <container>` | the container is connected already | not measured | not measured: the command changes docker's state. Task 1.1 measures it. |

The three unreachable cases were measured twice on 2026-12-23, with the same result, by two
sessions. The socket file with no listener was made by binding a unix socket and closing it.

Three things follow.

- Docker has no exit code for "no such object". A failed `inspect` or `rm` says nothing about
  absence. A listing does: it exits 0 and prints nothing.
- The words of an unreachable daemon differ by whether docker could open a connection at all,
  not by transport. The marker the code tests today matches two of the three measured cases:
  the TCP port, and the unix socket whose file exists while nobody listens, which is what a
  daemon that was stopped usually leaves. It does not match the unix socket whose file is
  missing. In that one case an outage is returned to the caller as an ordinary exit 1. In all
  three cases `docker version` exits 1, so the question D2 asks tells an outage whatever the
  words are.
- `docker run` with a pull that fails was not measured: the run against a registry name that
  does not resolve did not return within two minutes. Docker's documentation gives 125 for a
  failure of docker itself, 126 for a command that cannot be invoked and 127 for a command
  that is not found. Task 1.2 measures 125.

## Goals / Non-Goals

**Goals:** one reading of docker's answers, one meaning of an unreachable runtime, and a box
whose name, stamp, owner and removal each have one owner, so that a decision about a box
reaches that box. A round that the factory lost to its environment is issued once more before
a human is asked.

**Non-Goals:** NG1 to NG16 of the proposal. This design also adds no state to the box. The
states and their owners stay those of `docs/adr/0021-one-box-per-attempt.md`.

## Domain model

The model lives in `sandbox/docker`, because a box is a concept of the sandbox and not of the
task's run. The owner of a box crosses into the core, so its value lives in `application`.

| Concept | Pattern | Why | Type |
|---|---|---|---|
| Box | Aggregate | Its four objects are created with one stamp and must go together. A box with some objects gone is a remnant. | No new class holds the four objects. The aggregate is addressed by its name, and its two views stay: the environment a run created (`ContainerTaskExecutionEnvironment`) and the existing box (`KeptBox`). |
| Box name | Value object | An environment key and a minted suffix are enough for two names to be equal. | `SD/BoxName.java` |
| Box stamp | Value object | The labels of an object, written once and never changed. | `SD/BoxStamp.java` |
| Box owner | Value object | An instance id and a claim epoch are enough for two owners to be equal. | new `A/sandboxlifecycle/BoxOwner.java` |
| Docker answer | Value object | What docker answered to one command. | new `SD/DockerAnswer.java` |
| Box disposal | Domain service | Stopping, reading the guard, salvaging and removing belong to the box and to no single object of it. | `SD/BoxDisposal.java`, today `ContainerEnvironmentDisposal` |
| Disposal steps | Value object | Which steps of a disposal one caller runs. Two callers with the same steps ask for the same thing. | new `SD/DisposalSteps.java` |
| Fate of kept denials | Domain service | Where the denials of a kept guard go depends on the task's registered commit, not on a box. | new `A/KeptDenialsFate.java` |
| Round try | Value object | What one try of a stage round answered: the contract result and the denials of its environment. A try whose result names `environment` is a lost round. | new `AA/RoundStart.java` |
| Retry of a request | Domain service | Whether a request is issued again depends on the reason of its result and on the runtime, not on one round or one check. | `B/InfrastructureRetry.java`, which exists |

The box has states, and ADR 0021 holds the table. This change adds no state and no event. It
gives the rows that end in "disposed" one owner. These are the rows of that owner:

| From | Event | Condition | Action | To |
|---|---|---|---|---|
| Running | disposal asked | the steps name no stop (the run's own box, the sweep's removal of a box whose role holds no work) | the guard is read as the rule asks, and the objects are removed as they are, the running container with `rm -f` | Disposed, or Remnant when an object is left |
| Running | disposal asked | the steps name a best-effort stop (the resume) | stop, and the sequence goes on whatever docker answered | Stopped, or Running when the stop was refused |
| Running | disposal asked | the steps name a required stop (the operator who includes running boxes) and the stop was refused | none, the answer names the objects docker still lists | Running |
| Stopped or kept | disposal asked | the guard rule is "already read" or "report" | read the guard as the rule asks, remove the objects | Disposed, or Remnant |
| Kept | disposal asked | the steps name a salvage and it did not settle | none, the answer carries the denials the guard read gave | Kept |
| Kept | disposal asked | the guard rule is "merge with the record" and the guard holds a denial no record reports | none, the answer carries the denials | Kept |
| Kept | the denials were given a carrier | none | remove the objects | Disposed, or Remnant |
| Running or Stopped | the run lost its round in this box, and the retry owner is about to issue the round again (D16) | the steps are the resume's: a best-effort stop, the guard merged with the record, the salvage | stop, read the guard, salvage, remove | Disposed, or Kept when the salvage did not settle, or Held |
| Remnant | disposal asked | none | remove what is left | Disposed, or Remnant |
| Disposed | disposal asked | none | none, the answer is "gone" | Disposed |

Forbidden pairs, unchanged: a stopped box is never started. The sweep's matrix never asks the
disposal for a running round box: it stops that box by name. It does ask for a running judge
box or verification box, and that box goes as it is. Each row is a scenario of "One path stops
and removes a box" or of the stable requirements "A disposal answers what it left" and "Box
states and transitions".

## Decisions

**D1. One answer type, built by one reader that asks a listing after a failure.**

*Context:* driven by FR1, FR2 and NFR-P1.

A new sealed type `SD/DockerAnswer.java` has four members:

- `Answered<T>(T value)`: docker did what was asked, and this is the result.
- `Absent<T>()`: docker delivered a listing that does not name the object.
- `Refused<T>(String command, Termination ending, int exitCode, UntrustedText words)`: the
  command did not do what was asked, or its answer cannot be trusted. Docker said no, the
  command was cut off, or its capture was cut. `ending` and `exitCode` say which.
- `Unavailable<T>(String command, UntrustedText words)`: the runtime cannot be reached (D2).

A new class `SD/DockerQuestions.java` is the reader. It is the only code that compares a
docker exit code with a number, and the only caller of `DockerCli.run`. It has one method for
each kind of command, because the kinds differ in what a failure can mean:

| Kind | Commands | `Answered` | After a failure |
|---|---|---|---|
| Listing | `ps -a`, `volume ls`, `network ls`, `images -q`, each with filters | exit 0, the lines printed, an empty list included | `Refused` or `Unavailable`. Never `Absent`. |
| Read of one object | `inspect` of a container, a volume, a network, an image; `logs` | exit 0 and a parsed value | the listing by the object's name is asked. Not named: `Absent`. Named: `Refused`. |
| Creation | `network create`, `volume create`, `create`, `run -d` | exit 0 | the listing by name is asked. Named: `Answered` with the fact "it was there already", for the two callers that accept it. Not named: `Refused`. |
| Removal and stop | `rm`, `volume rm`, `network rm`, `stop` | exit 0 | the listing by name is asked. Not named: `Absent`, which a removal reads as gone. Named: `Refused`. |
| One-shot run | `run --rm` of a probe or a helper | the exit code of the program and its output | docker's own failure code, or a command cut off: `Refused` (D3). |
| Attachment | `network connect` | exit 0 | the networks of the container are read with `inspect` (`{{json .NetworkSettings.Networks}}`). The network is named: `Answered` with the fact "it was there already". It is not named: `Refused`. The read itself fails: `Refused` or `Unavailable`. |
| Action | `start`, `version` | exit 0 | `Refused` or `Unavailable`. |

Two rules come before the rule of every kind.

The first is the rule `DockerResult.ok()` holds today: a command that did not run to its own
exit answers nothing. It is `Refused` with its ending (`TIMED_OUT` or `INTERRUPTED`), whatever
exit code the kill left.

The second is about a cut capture. `DockerCli.run` throws `CutCaptureException` when docker
exited with code zero while a descendant still held its output at the post-exit bound.
`DockerQuestions` is the one place that catches it. The answer is `Refused` with the ending
`EXITED`, the exit code 0, and as its words the captured stderr with the cut notice appended
(`CutCaptureException.withNotice`). No follow-up listing is asked. The prefix of stdout is not
carried, so no reader takes it for a value, which is what the stable requirement "A cut capture
is refused as a value" of `lifecycle/subprocess-supervision` asks. The operator's line for the
holder stays where it is (`SD/DockerCommandReport.java:44`). A removal whose capture was cut
is thus "refused" although the object may be gone. That costs nothing: a disposal judges what
is left from a listing (D8).

This is the shape design D1 and D2 of `answer-git-questions-once` give the git answer: the way
an invocation ended is the `Termination` of `subprocess` inside the member that says "no
answer", a consumer with no case of its own gets a thrown refusal, and a best-effort consumer
has a case. The git table gets no result for a cut capture, because both git seams throw
before a result exists. Docker differs for one reason: its best-effort steps catch every
`RuntimeException` today (`SD/KeptBoxes.java:169-174`,
`SD/ContainerEnvironmentDisposal.java:116-121`) and lose that `catch` when they switch over an
answer. So the cut capture must be a member of the answer, or it would pass through a removal
and a stop and fail the end of a run.

`DockerAnswer` has no accessor that returns a boolean, an `Optional` or a list on its own. A
consumer uses it one of two ways, as a consumer of `GitAnswer` does:

- an exhaustive `switch`, for a consumer that has a case of its own (a best-effort stop, the
  judgement of what a removal left, the sweep's verdict for an object it could not read);
- `valueOr(Function<Refused, RuntimeException>)` and `presentOr(...)`. `valueOr` returns an
  `Optional<T>`: the value for `Answered`, and empty for `Absent`, as `GitAnswer.valueOr` does.
  `presentOr` returns a `boolean`: true for `Answered`, false for `Absent`. Both throw what the
  function builds for `Refused`, and the one failure of D2 for `Unavailable`. The function is
  `DockerCommandFailedException` in nearly every consumer, which exists today. For a cut
  capture it takes the `CutCaptureException` as its cause.

What the consumers that read a failure as an answer do after this change:

| Consumer | Today, on a failure | After |
|---|---|---|
| `SD/KeptBoxes.java` (`find`) | an empty list | D6: the settlement before a run fails and does not run. The keep at the end of a run stops nothing and reports once. |
| `SD/SandboxLifecycleObjectReader.java` (`containerTiming`, `createdAt`) | "could not be read", and the sweep then asks whether the object is still listed | `Absent` gives no verdict, `Refused` gives the skipped verdict that names docker's words. One question in place of two readings. |
| `SD/BoxReading.java:77-88` | "running" or "remnant", by a second listing | `Absent` is a remnant, `Refused` is shown as a box whose state could not be read |
| `SD/EgressGuard.java:96-110`, `:140-150`, `:299` | "the guard is missing", and it is started again | only `Absent` is a missing guard. `Refused` fails with docker's words. |
| `SD/ContainerMaterializer.java:99-100` (`network create`) | fine when stderr holds "already exists" | the creation kind answers "it was there already" from the listing by name |
| `SD/EgressGuard.java:267-268` (`network connect bridge`) | fine when stderr holds "already exists" | the attachment kind answers "it was there already" from the container's networks. A listing by name cannot answer this: it shows that the guard exists, not what it is connected to. |
| `SD/EnvironmentSelfCheck.java:157-166` | stdout is read with no look at the exit | the read fails with docker's words, and the box is not kept as rejected |
| `SD/ImageFacts.java:58-64` | "image inspect" failed, whatever the cause | `Absent` is "the image is not present", `Refused` is docker's refusal |
| `SD/OomAnnotatedExecHandle.java:95-110` | "no OOM" | unchanged in effect: the note is added only for `Answered`. A refusal is logged at DEBUG. It decides nothing. |
| `SD/ContainerEnvironmentKeeper.java:53-72`, `SD/SandboxLifecycleActions.java:85-113`, `SD/SalvageHelper.java:110-121`, `SD/EgressGuard.java:281-290` | `false` or nothing, at DEBUG | unchanged in effect: they switch over the answer and report a refusal once |
| `B/doctor/GuardImageDoctorCheck.java:45-56` | every failure is "not present locally" | `Absent` is "not present locally", every other answer is the check's failure line with docker's words |

*Rationale:* the reading "ask the listing, and trust only a listing that was delivered" is
already how a removal is judged. One reader makes it the only reading, and removes the two
text tests and the second listings that some callers ask by hand.

*Alternatives rejected:* (0) No mechanism: each of the fifteen files is fixed in place. The
same event keeps three meanings inside one class, as it has in `KeptBoxes` today, and the next
caller copies the nearest one. (1) Read the words of docker's stderr ("No such container",
"already exists"): the measurement shows five wordings for absence alone, and the words are no
contract of docker. (2) Three values as in `GitAnswer`, with "unavailable" folded into "did not
answer": it is the strongest alternative, because the two siblings would then read alike. It is
rejected because an unreachable runtime has an outcome of its own in the core (the
container-runtime precondition), and a consumer would have to take the value apart again to
find it. (3) Ask the listing before every command: one more docker process on every command
that succeeds (NFR-P1).

**D2. "Docker unavailable" is decided by asking the daemon, and it leaves the sandbox as the
port's failure.**

*Context:* driven by FR3, UX1, UX3 and NFR-O2.

`DockerQuestions` answers `Unavailable` in two cases. The binary could not be launched. Or a
command failed, the follow-up listing of its kind failed too or the kind has none, and the
question `docker version --format '{{.Server.Version}}'` did not exit 0 by its own exit. A
`version` that was interrupted is no proof of an outage: the answer is then `Refused` with the
ending "interrupted". A listing that was delivered is proof that the daemon answers, so no
`version` is asked after it.

The words are not read. The decision rests on what docker does, not on what it prints. The
measurement shows why: of the three unreachable cases, the marker of today matches two and
misses the unix socket whose file is missing, while `docker version` exits 1 in all three.

A new `SD/RuntimeOutage.java` is the one place that turns `Unavailable` into a failure. It
builds `ContainerRuntimeUnavailableException`, the type of
`A/port/run/ContainerRuntimeUnavailableException.java` that `A/OperatorPreconditionRefusals.java:42`
already knows. It holds the one sentence with the fix. `B/doctor/DockerDoctorCheck.java:23`
keeps its own constant, because the doctor's line has another shape.

`SD/DockerUnavailableException.java` is deleted. Its callers today, from a grep over
production sources, and the carrier of each duty:

| Caller | What it does with the type | Carrier after |
|---|---|---|
| `SD/DockerCli.java:124`, `:184` | throws it for the marker and for a binary that cannot launch | `DockerCli.run` returns the result. It throws a new package-private `DockerLaunchFailure` for the binary, which `DockerQuestions` turns into `Unavailable`, and `CutCaptureException` as today, which `DockerQuestions` turns into `Refused` (D1) |
| `SD/DockerCli.java:120`, `AG/ContainerHarvestFetch.java:111` | test the marker text | deleted, D2 and D10 |
| `SD/ContainerTaskExecutionEnvironment.java:114`, `SD/DockerImageContractInspection.java:50`, `:68`, `SD/DockerImageReadiness.java:66`, `SD/DockerRuntimeDiskProbe.java:72`, `SD/DockerBoxInventory.java:123`, `SD/SalvageHelpers.java:57` | catch it and build the port's type, each with its own sentence | deleted. The port's type arrives from `RuntimeOutage` already. |
| `SD/KeptBoxes.java:116`, `SD/SandboxLifecycleObjectReader.java:44` | throw it for any failed listing | `Refused` is `DockerCommandFailedException`, `Unavailable` is the port's type |
| `SD/GuardRecords.java:66`, `SD/GuardLogFailure.java:23` | carry it as the cause of an unreadable guard | `GuardLogFailure.Unreachable` carries docker's words from `Unavailable` |
| `SD/DockerRuntimeProbe.java:53` | catches it and answers "unavailable" | switches over the answer of `version` |
| `AG/ContainerHarvestFetch.java:112` | builds it from the stderr of `git fetch` | D10 |
| `AG/EnvironmentSalvage.java:38` | lets it pass, by its comment | the comment and the pass-through name the port's type |

The paths that are not translated today (`SD/EgressGuard.java`, `SD/EnvironmentSelfCheck.java`,
the harvest) need no translation after this: they ask through `DockerQuestions`, and the
failure they get is the port's type.

What the core does with the failure before a round of a claimed task does not change: it is
the container-runtime precondition (`A/ClaimedRunFailureDispatch.java`, arm 1). Inside a round
it changes, by the owner's decision of 2026-12-24: the round is issued once more (D14), after
the runtime has answered this decision's one question (D15).

*Rationale:* an outage is a fact about the daemon, and the daemon can be asked. One question on
a failure path costs less than a wrong classification.

*Alternatives rejected:* (0) No mechanism: keep the marker and add the seven translations to
the three paths that lack them. Ten translation sites, and the marker still misses the unix
socket whose file is missing. (1) Keep the marker and add the second wording. It is the strongest
alternative: it costs no process and is one line. It is rejected because the words changed
between docker versions once already, as the measurement shows, and a third wording would
again be read as an ordinary exit 1. Task 1.2 measures the wordings on Linux. If they turn out
stable and complete there and on macOS for the transports the factory supports, this decision
is still kept, since the question is cheap and exact. (2) Ask `docker version` before every
command: one more process on every command.

**D3. The git version probe judges the image only when the probe ran, and the runtime probe
takes the configured deadline.**

*Context:* driven by FR4, FR11 and UX2.

`SD/BoxGitFloor.java` asks through the one-shot kind of D1. `Answered` carries the program's
exit code and output. Exit 0 with a version at or above the floor passes. Exit 0 with a lower
version or no version, and every non-zero exit of the program (127 for a git that is not
there, 126 for one that cannot be invoked), is `BoxGitVersionRefusedException`, as today.
`Refused` (docker's own failure code, a command cut off, or a cut capture) is the runtime's
failure and not the image's. It is a `DockerCommandFailedException` with the words "run the
git version probe", the image, docker's words and the ending. It is not raised through
`RuntimeOutage`: D2 keeps that for `Unavailable`, and the requirement "Docker unavailable has
one meaning" forbids reporting a refusal as an unreachable runtime. The operator is not told to
start a docker that answers. `Unavailable` is the failure of D2, as for every other command:
the one-shot kind has no follow-up listing, so after a failed probe `docker version` is asked,
and a daemon that does not answer it makes the answer `Unavailable`.

Both arms are what the stable requirement "The box's git meets the floor before the seed clone"
asks ("a helper the runtime could not start is reported as the runtime's failure, never as a
version refusal"). Its scenario "A runtime that cannot start the helper is not a version
refusal" is about an unreachable runtime, and stays true.

What the core does with the refusal is what it does with every refused docker command before a
round, such as a refused `network create`: the claimed run ends through the last arm of
`A/ClaimedRunFailureDispatch.java`, with a backoff and a count towards the fuse. No daemon
condition opens. Task 1.6 records it.

`SD/DockerRuntimeProbe.java:36` builds a `DockerCli` with the built-in five minutes.
`B/adapter/sandbox/SandboxBindingConfiguration.java:72-73` wires that method. The probe takes
the installation's `factory.docker-command-timeout`, as every other consumer does.

*Alternatives rejected:* (0) No change: a stalled registry keeps telling the operator to
rebuild the image. (1) A condition kind of its own for "the probe could not run": it gives the
daemon the right probe to wait on, and it is the strongest alternative. It is rejected for this
change because daemon conditions are the subject of `model-task-coordination`. The owner
decided so on 2026-12-24 (Q2 of the proposal), and NG15 of the proposal names the pickup.
(2) Raise the refusal as the unreachable runtime, with a second sentence: under `serve` the
container-runtime condition would open while `docker version` answers, its probe would close
it at once, and the operator would read the advice to start a docker that runs.

**D4. `BoxName` owns the names of a box's objects.**

*Context:* driven by FR6.

`SD/BoxName.java` becomes a value of the environment key and the minted suffix. It has
`objectName(BoxObject)`, `objects()` (the four names, in the order container, guard, volume,
network) and `parse(String objectName, String environmentKey)`, which answers the box and the
kind of object, or nothing. A new enum `SD/BoxObject.java` names the four kinds with their
prefix and their docker kind. A name for a box about to be created is made by
`BoxName.minted(String taskKey, ObjectRole role, String suffix)`, the one place that appends
`-v` or `-j`.

`BoxName` no longer holds a task key or a role. A consumer that needs either takes it from the
stamp (D5). That removes `BoxName.of`, which read the role from the key's ending.

The salvage helper keeps a name of its own (`gnomish-salvage-<stem>`), built by `BoxName` for
the helper's own minted name. It is no object of the box: it is created and removed by its
creator, by its own name. The class comment says so.

Deleted: `SD/BoxObjectName.java` (its parse and its prefix list move into `BoxName` and
`BoxObject`), and the five name functions and five prefix constants of
`SD/FactoryDockerLabels.java:65-106`. Callers of the deleted parts, from a grep:
`SD/KeptBoxes.java:57`, `:133-139`, `SD/BoxGrouping.java:60`, `:107-116`,
`SD/SweptGuardRead.java:91-93`, `:103`, `SD/ContainerEnvironmentDisposal.java:49-53`,
`SD/BoxReading.java:90-103`, `SD/KeptBox.java:30-33`, `SD/DockerCommands.java`,
`SD/GuardCommands.java`, `SD/SalvageHelperCommands.java`, `SD/ContainerEnvironmentKeeper.java:50`,
`SD/BoxRemoval.java:43`, `SD/OomAnnotatedExecHandle.java`, `SD/EnvironmentSelfCheck.java`,
`SD/SelfCheckedEnvironment.java:104`, `SD/KeptBoxSettlement.java:150`. Each takes the name from
`BoxName`. The bit set of `KeptBox` (container, volume) becomes a set of `BoxObject`.

*Alternatives rejected:* (0) No owner: a fifth object of a box costs six edits. (1) A class
`Box` that holds the four objects and their state: nothing reads such a snapshot twice, every
decision asks docker again, and a held copy would be a second source of truth.

**D5. The stamp has one codec, carries the task key, and is the only source of a role and of a
task.**

*Context:* driven by FR6, NFR-R2, NFR-S1 and NFR-S3.

`SD/BoxStamp.java` gains the task key and three functions: `labels()` (the `--label` pairs a
creation writes, and the plain pairs a volume of a probe takes), `read(Map<String, String>)`
(labels back to a `StampReading`) and `filter(...)` (the `--filter` pairs of a listing). The
label names stay in `SD/FactoryDockerLabels.java`, which keeps nothing else.

One label is added: `com.github.oinsio.gnomish.task-key`, the sanitized task key. It is needed
because the task of an object cannot be read from the labels of today. A guard, a seed helper,
a salvage helper and a probe carry their own role, and the environment key `T-v` may be the
verification box of task `T` or the round box of task `T-v`.

`StampReading` holds what an object's labels say: the environment key, the task key, the role,
the mode, the project, the owner (D6) and the served value. It is what
`SD/SandboxLifecycleClassification.java` holds today, and that record is replaced by it. The
reading is checked: a task key and a project that do not match the label-safe grammar
(`[A-Za-z0-9._-]+`, one constant in place of the two of `SD/BoxGrouping.java:32` and
`A/git/ProjectIdentity.java:56`) are read as absent.

An object that an older build stamped has no task key label. `StampReading` then takes the
environment key without a `-j` or `-v` ending, which is today's reading. That fallback is the
one remaining caller of the rule, and it lives in the codec. `StampReading` says which of the
two it did (`taskKeyStamped()`), because the resume must not select a box by a task key that
was computed from an ending (D6). Such objects leave by themselves: a kept box is removed at
its retention age. NG14 of the proposal names the pickup for deleting the fallback.

Every other label may be missing too, and a missing label is a value and never a failure of
the read. The released version v0.1.0 stamps four labels (factory, task, mode, project) and
names its objects with no minted suffix, by the source of its tag. Such an object has no role
(`ObjectRole.UNRECOGNIZED`, as today), no owner (D6) and no box name (D4).

`SD/ObjectRoleClassifier.java` is deleted. Its callers and the carrier of each duty:

| Caller | Duty | Carrier after |
|---|---|---|
| `SD/SandboxLifecycleClassification.java:53`, `SD/BoxGrouping.java:66` | the role from the role label | `StampReading.role()` |
| `SD/SandboxLifecycleClassification.java:54`, `SD/BoxGrouping.java:99` | the task of an object | `StampReading.taskKey()` |
| `SD/BoxName.java:47-48` | the endings `-j`, `-v` of a new key | `BoxName.minted` (D4) |
| `SD/BoxName.java:63-68`, `SD/BoxObjectName.java:38`, `:46` | the role from the key's ending | deleted, no carrier: the role is not read from a key |

The application's port types stay and are built from the reading in one place each:
`A/sandboxlifecycle/StampedObject.java` (its `instance` and `epoch` become one `BoxOwner`) and
`A/sandboxlifecycle/SweepStamp.java`. `SD/GroupedBox.java` takes its project and mode from the
reading.

`SD/DockerRuntimeDiskProbe.java:89-96` takes every second element of the `--label` list to
label its volume. It takes `BoxStamp.labels()` instead.

The label `…serves` stays written and unread by any decision. The glossary says so already.

*Alternatives rejected:* (0) No label: read the box's role from the role label of the box's own
objects, grouped by name. A guard always has its network beside it, so a guard's box can be
found. A seed helper and a probe have no factory name, so their task stays ambiguous, and a
live seed helper of a verification box would be judged under the wrong task. (1) Drop the
ending from the environment key, so that every box of a task shares one key and the role is in
the label only. It is the strongest alternative, because it removes the second encoding
physically. It is rejected because it changes the names of verification boxes an operator sees,
it makes every listing by key return three roles that each caller must filter, and it needs
the same fallback for older objects. (2) A label for the box's role in place of the task key:
the task key would still be computed by stripping an ending.

**D6. The owner of a box is one value, and the boxes of a task are found with one listing and
selected by their stamp.**

*Context:* driven by FR5, FR8, NFR-P3 and UX5.

A new record `A/sandboxlifecycle/BoxOwner.java` holds the instance id and the optional claim
epoch of a stamp. It answers `sameAs(BoxOwner)`. It lives in `application` because both sides
need it: the sandbox reads it from labels, and the ownership verdict compares it with the
tenure book. `SD/RunOwnership.java` gets `presentOwner()`: this process's instance and, for a
`tracked` run, the epoch the tenure book holds now.

A stamp without the instance label has no owner. `StampReading.owner()` is then an empty
`Optional`, and `StampedObject` and `SweepStamp` carry it so. No read throws for it. "No owner"
is never the present owner. Both sides keep what they do today with such an object:

- The sweep's verdict is "unstamped" (`A/sandboxlifecycle/TenureOwnershipPass.java:60`), and the
  object leaves by its age. A `tracked` stamp with an instance and no epoch that is no probe
  is "unstamped" too, by the same line.
- The resume does not subtract it, as the label filter of today cannot match it. When it is a
  box of the run's task (below), it is settled as a box an earlier tenure left.

"Created by the present tenure" is `reading.owner()` present and
`sameAs(ownership.presentOwner())`. It replaces two spellings: the label filter of
`SD/RunOwnership.java:111-117` with `SD/StampSelector.java:62-68`, and the comparison of
`A/sandboxlifecycle/TenureOwnershipPass.java:53`, `:57`, which reads `owner.instance()` and
`owner.epoch()` from the same value.

`SD/KeptBoxes.java` lists the objects of an environment key in a project once per object
kind, with their labels (the format `survey` uses today). The docker filter stays the one of
`RunOwnership.boxesOf`. `KeptBoxes` groups the objects into boxes by `BoxName.parse` and gives
each `KeptBox` the `StampReading` of its own objects (the container, else the volume, else the
network), and of its guard when no other object is listed.

`SD/KeptBoxSettlement.java` then selects in Java, by the stamp and never by the ending of a
key. The filter alone is not enough: the verification box of task `X` and the round box of
task `X-v` carry the same environment key `X-v`. Three rules, in this order:

1. An object whose name carries no minted suffix is no box and is passed over, as
   `SD/BoxObjectName.java:36-50` passes it today. This is every object of v0.1.0. The sweep
   removes it by its own name at its age, as an object of an unrecognized role, as today.
2. A box is a round box of the run's task when its stamp says so. With the task key label:
   the task key is the run's task, and the role of the box's own objects, where one is
   listed, is the round box's. A lone guard with the task key label is taken too: under the
   filter its task key equals its environment key, and only a round box has that. Without
   the label (a build
   between v0.1.0 and this change): the role label of the box's own objects is the round
   box's. The environment key is the run's by the filter, so no ending is read in either
   case. A box of which only the guard is listed, with no task key label on it, cannot be
   told. It is passed over, and the sweep reads that guard and removes it by its own name.
3. Of the round boxes of the task, `salvage` and `release` take those not created by the
   present tenure, a box with no owner included. `stopAll` and `disposeAll` take all of them.
   One more operation, `lost` (D16), takes no box from a listing: it is handed the one box of
   the present tenure whose round the run lost, by that box's name.

So no box of an older run is left without an owner of its end, and none is removed by a run of
another task. A box the resume passes over is reached by the sweep, by the rules it has today.

`StampSelector.except` and the subtraction of `SD/KeptBoxes.java:54-55` are deleted, and no
second listing exists that could fail by itself.

`KeptBoxes.find` returns a `DockerAnswer`. What a consumer does with a listing that was not
delivered depends on when it runs:

- `salvage`, `release` and `disposeAll` run before the run starts
  (`SD/ContainerEnvironments.java:176-199`). They read the answer through `valueOr`. A listing
  that was refused is a `DockerCommandFailedException` that names the task key, and an
  unavailable runtime is the failure of D2. Neither is an empty list. These three operations
  therefore fail where they report "no kept box" today.
- `stopAll` is the keep at the end of a run (`SD/ContainerEnvironments.java:160`). Its one
  caller is `B/ContainerRunTermination.java:194-197`, the last step of a park and of an abort,
  which runs after the outcome was recorded and pushed and before `reconcileRemote()`. A step
  that runs after the outcome of a run is recorded must not turn that outcome into a failed
  run. So `stopAll` has a case of its own: it switches over the answer. For `Refused` and for
  `Unavailable` it stops no box, writes one coded warning that names the task key and carries
  docker's words (a new `OperatorEvent`), and returns. The box keeps running until the next
  keep or the sweep stops it, which is what a refused `docker stop` leaves today
  (`SD/ContainerEnvironmentKeeper.java:53-72`) and what the stable scenario "Abandoned running
  box is stopped, not destroyed" closes.

`StampSelector` keeps two forms: a key in a project, and every factory object. The form with a
key and no project is deleted (D7, D8).

*Rationale:* the subtraction existed because docker cannot negate a label filter. Reading the
labels makes the filter unnecessary, and one listing cannot disagree with itself. The same
read gives the role and the task, so the box of another task that shares the key is told
apart with no further docker call.

*Alternatives rejected:* (0) No mechanism change: make both listings fail closed. Two listings
at two moments can still differ, and the rule "present tenure" stays written as a filter and
again as Java. (1) Keep the filter and verify it in Java afterwards: the rule is then written
twice by design. (2) Add the task key label and the role label to the docker filter: an
object without the task key label would then never be listed, and the kept box of an older
build would be passed over with its work. (3) Let `stopAll` fail like the other three: it is
the simplest rule, one behaviour for every listing. It is rejected because a parked task
whose outcome is on the branch would end as a crashed run under `serve`, with a backoff and a
count towards the fuse, and the reconciliation with origin behind it would not run.

**D7. The sweep removes the box of the object it judged.**

*Context:* driven by FR7 and NFR-P2.

`SD/SandboxLifecycleActions.java` removes in one of two ways. An object that carries a box's
role (round box, judge, verification) and whose name parses to a box of its environment key
(D4) is removed as that box, through the disposal of D8. Every other object is removed by its
own name and kind, as today: a guard judged by itself, the helpers, a probe, an unrecognized
object. An object with a box's role whose name names no box is not removed, and its verdict is
that of a refused removal. That is the fail-closed arm, and it replaces "no box of the key was
found".

The guard read before the removal reads the guard of that one box
(`SD/SweptGuardRead.java:76-87`). The listing by key there is deleted.

`SD/KeyDisposal.java` has a second duty beside the removal by key: by its comment
(`SD/KeyDisposal.java:5-11`) it is the role interface the sweep's specs fake, so that they fake
the disposal and not the runtime. `SandboxLifecycleSweepSpecBase.groovy:25` and
`SandboxLifecycleDecisionSpecBase.groovy:38` mock it, and fifteen specs extend those two
bases. `GoneDisposalResponse`, `ObjectStillThereSpec`, `TenureSweepOrderSpec` and
`FakeDockerHost` name it too. The carrier of that duty is a new role interface of the same
package, `SD/BoxDisposer.java`, with the one method of D8,
`dispose(BoxName box, DisposalSteps steps)`. `SD/BoxDisposal.java` is its one production
implementation, and `SD/SandboxLifecycleActions.java` takes a `BoxDisposer` where it takes a
`KeyDisposal` today. The specs mock `BoxDisposer`. The guard read of a swept box is a step of
that method after D8, so a spec whose subject is that read (`SandboxLifecycleGuardReadSpec`)
runs the real `BoxDisposal` over its recording docker in place of the mock.

Deleted: `SD/KeyDisposal.java`, `ContainerEnvironmentDisposal.disposeEach(String)` and
`ContainerEnvironmentDisposal.dispose(String)`, the port method of
`A/serve/TaskEnvironmentDisposal.java` that the record implements. Callers from a grep:
`SD/SandboxLifecycleActions.java:37-43`, `:70`, `SD/SandboxLifecycleDecision.java:35`,
`SD/SandboxLifecycleSweep.java:39`, `:60`. No production code calls the port method on the
container record: the record is package-private, and `A/DeliveredCleanup.java:99` disposes a
container task through `disposeExistingEnvironment`. Task 6.3 confirms it with a grep before
the deletion.

The sweep keeps judging each listed object by its own stamp. Every object of a box carries
the same owner, so the verdicts of one box agree. The guard of a kept box is still recognised
by the environment key (NG6 of the proposal).

*Alternatives rejected:* (0) No change of unit, add the project, the mode and the owner to the
selector of `disposeEach`: the widening shrinks, and two boxes of one task with one owner are
still one unit. A kept box and the current box of the same tenure are such a pair. (1) Group
the listed objects into boxes and judge each box once: it is the strongest alternative and
the right end state. It is rejected for this change because it rewrites the decision matrix,
whose twelve scenarios are stated per object, and nothing in the faults of the proposal needs
it.

**D8. One owner holds the steps of a box's disposal and their order, and each caller names
the steps it runs.**

*Context:* driven by FR9, NFR-R3 and NFR-R4.

The end of a box is a short sequence of four steps, always in this order: stop the container,
read the guard's denials, salvage the work, remove the objects. The callers do not run the
same steps, and for reasons. A stop can take the ten seconds of `docker stop`. A salvage needs
the task branch. What each caller does today, read on 2026-12-23:

| Caller | Stop | Guard read | Salvage | Removal |
|---|---|---|---|---|
| The run's own box: `SD/ContainerTaskExecutionEnvironment.java:174-182`, reached from `sandbox/core/src/main/java/com/github/oinsio/gnomish/sandbox/LiveBox.java:105`, `:136` and from `B/ContainerRunTermination.java:92-93` | none. A verification box and a judge box are removed while they run. | none: the round read it | none | yes |
| The resume: `SD/KeptBoxSettlement.java:113-134` | yes. The answer of the stop is not read, and the sequence goes on (`:121`). | read, and merged against the identities the task records | the operation's own step for `salvage`, none for `release` and `disposeAll` | only when the salvage settled and the guard holds no denial that no record reports (`:124-131`) |
| The handle the resume returns: `SD/KeptGuardDenials.java:43-45` | none | none: the settlement read it | none | yes |
| The sweep: `SD/SandboxLifecycleActions.java:65-76` | none. The matrix stops a running round box by name and does not dispose it (`SD/SandboxLifecycleAging.java:41-60`). It disposes an unowned judge box or verification box at once, in any state (`SD/SandboxLifecycleDecision.java:154-169`). | read, with one coded warning | none | yes |
| The operator: `SD/BoxRemoval.java:41-60` | a running box is skipped unless the operator includes running boxes. Then it is stopped, and a refused stop ends the removal with what docker still lists (`:47-54`). | read, with one coded warning | none | yes |

Every removal of a container is `rm -f` (`SD/DockerCommands.java:180-182`), so a box that
still runs when the removal step is reached goes as it is.

This change keeps every cell of that table. No requirement of the proposal changes one. In
particular the sweep keeps removing a running box of a role that holds no work, which is the
stale box of U1, and a run keeps removing its verification box with no stop before it. "One
owner" here means one place that holds the steps and their order. It does not mean one
behaviour for every caller.

`SD/ContainerEnvironmentDisposal.java` is renamed `SD/BoxDisposal.java` and becomes that
place: `dispose(BoxName box, DisposalSteps steps)`. It implements the role interface
`SD/BoxDisposer.java` (D7). A new value `SD/DisposalSteps.java` says which steps run. It has
three parts:

- `Stop`: `NONE`, `BEST_EFFORT` (stop, and go on whatever docker answered) or `REQUIRED` (stop,
  and end the sequence when the stop was refused).
- `GuardRule`, a sealed type. `AlreadyRead`: no read. `Report(String remover)`: the guard is
  read and one coded warning names what it held. A guard that cannot be read does not end the
  sequence, as the stable requirement "A guard is read before the sweep removes it" says.
  `MergeRecorded(Set<DenialIdentity> recorded)`: the guard is read and merged against the
  identities the task records. A denial that is left ends the sequence before the removal.
- an optional `SalvageStep`, a function of the package that answers whether the work of the
  box is settled. The settlement supplies it from `SD/KeptBox.java:112-128`, which keeps the
  salvage itself, its helper and its log line. The disposal owns only the place of the step:
  after the guard read and before the removal. A salvage that did not settle ends the
  sequence before the removal.

The removal step removes the four objects in today's order (the guard before the network).

`DisposalSteps` has no public constructor. It has one named factory for each caller, and
these factories are the one table of who runs what:

| Factory | Caller | Stop | Guard rule | Salvage |
|---|---|---|---|---|
| `ownBox()` | `SD/ContainerTaskExecutionEnvironment.java` | `NONE` | `AlreadyRead` | none |
| `resumed(recorded, salvage)` | `SD/KeptBoxSettlement.java`, `salvage` | `BEST_EFFORT` | `MergeRecorded` | the caller's |
| `released(recorded)` | `SD/KeptBoxSettlement.java`, `release` and `disposeAll` | `BEST_EFFORT` | `MergeRecorded` | none |
| `afterCarrier()` | `SD/KeptGuardDenials.java` | `NONE` | `AlreadyRead` | none |
| `swept()` | `SD/SandboxLifecycleActions.java` | `NONE` | `Report("the sweep")` | none |
| `operatorRemoval()` | `SD/BoxRemoval.java` | `REQUIRED` | `Report("the operator's removal")` | none |

The settlement of a lost round's box (D16) is a second caller of `resumed(recorded, salvage)`
in `SD/KeptBoxSettlement.java`. It adds no factory: it asks for the steps a resume asks for.

Whether a running box is asked for at all stays with two callers, because it is their
decision and not a step: the sweep's matrix (a running round box is stopped by name, never
disposed) and the operator's command (a running box is skipped unless running boxes are
included, `SD/BoxRemoval.java:43-46`).

`dispose` answers a `DisposalReport`: the `Disposal`, and the denials the guard read gave,
absent when no guard was read or its log could not be read. The sweep counts them for its
ledger line (`SD/SandboxLifecycleActions.java:55`), and the resume hands them to its caller
whether the box went or stayed, as today (`SD/KeptBoxSettlement.java:122-123`). `Disposal`
gains two members beside `Gone` and `Left`:

- `Held`: the merge left a denial, and nothing was removed. The settlement puts the box into
  the handle, and the handle removes it with `afterCarrier()` once the denials have a carrier.
- `Kept`: the salvage did not settle, and nothing was removed. The box stays for the next
  resume or for its retention age.

A required stop that was refused answers `Left` with the objects docker still lists, as
`SD/BoxRemoval.java:52-53` answers today.

What is left is judged from docker's listing, as today, with one change of the question.
Today `SD/KeptBoxes.java:76-88` asks three listings by the environment key with no project.
D6 and D7 delete that form of the selector. The disposal asks a listing by the exact name of
each of the box's four objects (`DockerLifecycleCommands.listByName`), which is how
`SD/KeptBoxes.java:96-100` reads one object today. Docker's `name` filter matches a part of a
name, so each answer is compared with the exact name, as that method does. An object whose
listing was not delivered counts as left.

`SD/ContainerEnvironmentKeeper.java` keeps the stop for "keep at the end of a run", and the
disposal calls it. "Stop a container" then has one spelling. `SandboxLifecycleActions.stop`
calls the same method for an object the sweep stops by name, and `stopAll` of D6 calls it for
each box it selected.

The two failures of a guard read are switched on in four places today. They get one method on
`SD/GuardRecordRead.java`, `denialsOr(Consumer<GuardLogFailure>)`, and each caller passes what
it does with a failure. `SD/KeptBox.java:95` hands on findings and
`SD/SweptGuardRead.java:117` counts denials. Both keep what they report today.

`SD/KeptBox.java` (`dispose`, `guardDenials`, `stop`) and `SD/SweptGuardRead.java`
(`beforeRemoval`, `beforeOperatorRemoval`) lose these methods to the disposal. `KeptBox` keeps
`salvage`. One read of `SweptGuardRead` is no part of a box's disposal: a guard the sweep
judges by itself and removes by its own name (D7) is read first, from the box its own name
gives (`SD/SweptGuardRead.java:76-79`, `:89-99`). That read stays, as the guard-read step of
`BoxDisposal` with the rule `Report`, called by `SandboxLifecycleActions` before the removal
by name. So the stable requirement "A guard is read before the sweep removes it" holds for a
lone guard, and `SweptGuardRead` is deleted. `GuardLogReadOwnerSpec` and `BoxDisposalOwnerSpec` are updated to the new owner.

The order of the steps does not change, so the kill points do not either. A kill between the
guard read and the removal leaves the box. The next resume reads the guard again, and the
merge by identity records each denial once (NFR-R4).

*Alternatives rejected:* (0) No owner: each of the four paths keeps its steps. The rule about
unrecorded denials exists in one of them today, and the removal by key of D7 is what a path of
its own costs. (1) One call with one behaviour: every caller stops the box, reads the guard
and removes it the same way, and a running box that may not be stopped is answered "still
running". It is the strongest alternative, because nothing is left to choose and nothing can
be chosen wrongly. It is rejected because the callers differ for reasons. A stop before every
removal makes each verification attempt wait for `docker stop`. A sweep that may not remove a
running box never removes the stale verification box of U1, which is the box this change is
for. A salvage needs a task branch, which the sweep and the operator do not read (NG7). (2) A
method for each step, called by each caller in order: the read and the removal are then
separate, which fits the resume. The order is then written in every caller, and a caller can
remove before it reads. (3) The hold decided by the caller after a plain read: that is today's
shape, and it lets a caller remove a box it should hold.

**D9. Where the denials of a kept guard go is decided in `application`.**

*Context:* driven by FR10.

`B/KeptGuardDenialsStep.java:84-108` decides between three fates: append the denials to the
task's record and push, hand them to the resumed verification, or report them as recorded
nowhere. It decides from the registered commit. That is a rule of the run, and it sits in the
composition root.

A new `A/KeptDenialsFate.java` holds the rule. It takes the denials, whether the caller will
resume a verification, and the registered pending verification
(`A/port/git/PendingVerification.java`, read through `SandboxRunSupport.pendingVerification`).
It answers a sealed `Fate`: `Record`, `HandOver` or `Nowhere(String reason)`. It needs no git
and no docker.

`B/KeptGuardDenialsStep.java` keeps the steps: ask the fate, write through
`A/port/git/InterruptedRoundDenialsWrite.java`, push, write the one coded line, run the handle.
It no longer tests `registered.isEmpty()` or `RoundClose.VERIFIABLE`.

*Rationale:* the rule becomes reachable by a spec of `application`, with no docker and no
Spring. Its final owner is the change `drive-task-run-over-medium`, which is written and can take it
from one class.

*Alternatives rejected:* (0) Leave it: the rule stays out of reach of every spec below the
composition root. (1) Put the rule into the sandbox, inside the disposal of D8: the sandbox
would have to know what a pending verification is, which is a fact of the task branch. (2)
Move the whole step into `application`: it would need the push of `adapters/git`, for which
`application` has no port. That is NG1 of the proposal.

**D10. The harvest transport is the sandbox's value, and the sandbox reports an outage of a
harvest.**

*Context:* driven by FR12.

`AG/ContainerHarvestFetch.java:88-90` builds `"ext::docker exec -i " + containerName + …`, and
`:111-112` reads the stderr of `git fetch` for the outage marker.

`SD/ContainerTaskExecutionEnvironment.java:157-163` hands the box link a new value,
`SD/HarvestTransport.java`, which holds the transport URL built by the command builder that
builds every `docker exec` (`SD/DockerCommands.java:117-132`). `SD/BoxGitLink.java` passes it
on, and `ContainerHarvestFetch.fetch` takes it in place of a container name.

The value is a type of the sandbox, so the class that takes it belongs to the factory's git
adapter. The sibling `model-branch-register-pair` later sorts every class of `adapters/git`
into the library modules `gitrun` and `gitpair` or the adapter `adapters:git`, and its library
modules import no sandbox module. `ContainerHarvestFetch` hands the URL to
`TransferSource.Container` of `gittransfer`, as it does today, so the library sees a string and
no sandbox type.

`ContainerHarvestFetch.classify` keeps two arms: a refusal of git's object validation, and a
failed harvest. When the harvest throws, `ContainerTaskExecutionEnvironment.harvest` asks
`DockerQuestions` whether the daemon answers. If it does not, the failure of D2 is thrown with
the harvest failure as its cause. Otherwise the harvest failure passes. `SD/SalvageHelper.java`
does the same for the harvest a helper serves.

*Alternatives rejected:* (0) No change: `adapters/git` keeps a docker command and a docker
text rule, and the rule is the marker D2 removes. (1) A port in `application` for "is the
runtime reachable": the sandbox already calls the git side here, so the sandbox can ask on its
own side with no new port.

**D11. The owners are listed, and the lists are a build gate.**

*Context:* driven by FR13 and G5.

A new architecture spec `DockerAnswerBoundarySpec` in `bootstrap`, in the form of
`TaskBranchRefsGateSpec`, scans the production sources of `sandbox/docker` with comments
stripped. It holds two lists, each compared for equality so that a stale entry fails too:

1. The files whose code reads `ok()` or `exitCode()`. A scan of 2026-12-23 finds nineteen.
   After this change the list holds `DockerQuestions`, `DockerResult` and `DockerCli`, and,
   listed apart with the reason NG2 of the proposal, the readers of a launched program's exit
   code: `InBoxExec`, `HostExecHandle`, `OomAnnotatedExecHandle`, `EgressSelfCheckProbes` and
   `EnvironmentSelfCheck` (the in-box `id -u`). Task 8.2 fixes the list from the scan.
2. The files that spell a docker subcommand as a string literal: `DockerCommands`,
   `DockerLifecycleCommands`, `GuardCommands`, `SalvageHelperCommands`,
   `DockerSeedCloneCommand`. The inline commands of `BoxGitFloor`, `DockerRuntimeDiskProbe`,
   `DockerRuntimeProbe`, `SalvageHelper` and `SandboxLifecycleActions` move into them.

The spec also scans `adapters/git` for the literal `docker` and for a type of the package
`sandbox.environment` whose name starts with `Docker`, and expects none.

`BoxDisposalOwnerSpec` keeps holding the removal commands of a box in one file, now
`BoxDisposal`. The spec carries a seeded intruder for each list, as the other owner gates of
`bootstrap` do.

*Alternatives rejected:* (0) No gate, the type is enough: `DockerResult.ok()` must stay
visible inside the package for the reader, so the type cannot stop a new caller. (1) Make
`DockerCli.run` private to `DockerQuestions` by nesting: it closes list 1 by the compiler and
is the better end. `DockerCli.start` and the capture runner are used by the exec path, so the
class cannot be nested whole. The gate holds until the class is split. The sibling
`unify-run-ending` does not split it (its NG13). The pickup it names is the change that
replaces `ExecHandle.Wait`.

**D12. Sync surfaces.**

The change touches one declared pair and adds none.

- `SD/DockerResult.java` and `AG/GitCommandResult.java` are declared in sync on the factory
  shape of their two streams (markers at both ends). That shape does not change. Design D14 of
  `answer-git-questions-once` adds `answer(GitQuestion)` to the git end and says the pair's
  invariant does not cover it. This change adds nothing to `DockerResult`: the reader is a
  class beside it. The comment of `DockerResult` gains the same sentence, so both ends say that
  the reading of an answer is outside the pair.
- The docker answer and the git answer are two readings of the same kind of thing, in two
  modules. They are not made one type, and they are not declared a pair. `manual-sync-pairs.md`
  asks for a shared abstraction when one rule is implemented a second time. One rule is
  shared: a process that did not run to its own exit answers nothing. It gets one owner that
  both can reach: a method `ranToOwnExit()` on `Termination` in `subprocess`, which
  `gitobjects` and `sandbox/docker` both depend on already. `GitQuestion.answer` and
  `DockerQuestions` call it. Everything else differs by subject. Git documents an exit code
  for "no" for each command, and its table is the content of `GitQuestion`. Docker documents
  none, and its reading is a follow-up listing. Git's "did not answer" is one value, and
  docker's is two, because an unreachable runtime has an outcome of its own. A shared type
  would be the three or four names with nothing behind them.

  Rejected: one generic answer type in `subprocess` with both readers as clients. It is the
  strongest alternative, since a reader of both modules would meet one vocabulary. It is
  rejected because the git library would then take its answer type from a factory module, and
  the owner's constraint keeps the types of the git library inside it. Rejected too: a
  declared pair. The two ends share a classpath through `subprocess`, so the rule admits no
  pair here, and the one shared rule is small enough to share.
- The host and box twins inside the sandbox (`ChannelPathResolver` with
  `ContainerFileChannel`, `GuardAddon` with `GuardRecord` and with `EgressEntries`) are not
  touched (NG10 of the proposal).
- The repeat of a stage round (D14) adds no second copy of a rule. The policy stays in the one
  class that holds it for a check and a consult, and the result of a repeated round is mapped
  by the one mapping both already use (`ProgramResultMapping.toEngine`). The declared pair of
  the two round sources (`SandboxRoundEnvironmentSource` and `HostRoundEnvironmentSource`) is
  not touched: a try opens and closes a round through the port as before.
- The registry row of `KitCase` and the stand-in script says "the thirteen conformance case
  names". The enum has fourteen constants (`B/conformance/KitCase.java:26-58`). The row is
  outside this change's subject. Task 10.3 corrects the number after it reads the script's
  list, because this change edits the registry file anyway.

**D13. Single-owner mechanisms.**

| Owner | Value (type) | Requires | Consumers | Old way removed | Enforced by |
|---|---|---|---|---|---|
| `SD/DockerQuestions.java` | What docker answered, `DockerAnswer<T>` | A docker client. The follow-up listing and `version` run only after a failure. | `SD/KeptBoxes.java`, `SD/SandboxLifecycleObjectReader.java`, `SD/BoxReading.java`, `SD/EgressGuard.java`, `SD/ContainerMaterializer.java`, `SD/EnvironmentSelfCheck.java`, `SD/ImageFacts.java`, `SD/OomAnnotatedExecHandle.java`, `SD/ContainerEnvironmentKeeper.java`, `SD/SandboxLifecycleActions.java`, `SD/SalvageHelper.java`, `SD/SalvageHelpers.java`, `SD/GuardRecords.java`, `SD/ProbeRecordReadBack.java`, `SD/BoxGitFloor.java`, `SD/DockerRuntimeDiskProbe.java`, `SD/DockerRuntimeProbe.java`, `SD/DockerImageContractInspection.java`, `SD/BoxDisposal.java`, and through `SD/ImageFacts.java` `B/doctor/GuardImageDoctorCheck.java`. | Every `docker.run(...)` outside the owner, every `ok()` and `exitCode()` read of a `DockerResult` outside it, and the two tests of "already exists". Exemptions: the readers of a launched program's exit code named in D11 (NG2 of the proposal). | `DockerAnswerBoundarySpec`, list 1. The type has no boolean accessor. |
| `SD/RuntimeOutage.java` | The failure of an unreachable runtime, `ContainerRuntimeUnavailableException` | Nothing. | Reached only through `DockerAnswer.valueOr` and `presentOr`, and by the exhaustive switches of `SD/DockerRuntimeProbe.java`, `SD/GuardRecords.java`, `SD/ContainerTaskExecutionEnvironment.java` (harvest) and `SD/SalvageHelper.java` (harvest). | `SD/DockerUnavailableException.java`, the marker text and its two readers, and the seven translations named in D2. Exemptions: `B/doctor/DockerDoctorCheck.java`, whose line is the doctor's, and `A/SandboxModeSelector.java:191`, which reports a runtime the probe found absent before any command. | The grep of M3 and M4 of the proposal, held as two scans in `DockerAnswerBoundarySpec`. |
| `SD/BoxName.java` with `SD/BoxObject.java` | The names of a box's objects, `BoxName` | Nothing. | The files named in D4. | `SD/BoxObjectName.java`, the name functions and prefix constants of `SD/FactoryDockerLabels.java`, the lists of four in `SD/BoxGrouping.java`, `SD/KeptBoxes.java`, `SD/ContainerEnvironmentDisposal.java` and `SD/BoxReading.java`, and the bit set of `SD/KeptBox.java`. No exemption. | The prefix constants are private to `BoxObject`. |
| `SD/BoxStamp.java` (`labels`, `read`, `filter`) | What an object's labels say, `StampReading` | Nothing. | `SD/FactoryDockerLabels.java` (label names only), `SD/DockerCommands.java`, `SD/GuardCommands.java`, `SD/SalvageHelperCommands.java`, `SD/DockerSeedCloneCommand.java`, `SD/BoxGitFloor.java`, `SD/DockerRuntimeDiskProbe.java` (writers); `SD/KeptBoxes.java`, `SD/BoxGrouping.java`, `SD/SandboxLifecycleSweep.java`, `SD/SandboxLifecycleDecision.java`, `SD/SweepVerdictEmitter.java`, `SD/SweptGuardRead.java`, `SD/DockerBoxInventory.java`, `SD/BoxReading.java` (readers); `SD/StampSelector.java` (filter). | `SD/ObjectRoleClassifier.java`, `SD/ObjectOwnershipClassifier.java`, `SD/SandboxLifecycleClassification.java`, `FactoryDockerLabels.ownershipLabelArgs`, `epochOf` and the label assignment helpers, `BoxName.of`, and the second copy of the label-safe pattern. Exemption: the fallback for an object without the task key label, inside the codec (NG14 of the proposal). | The label name constants are read only by `BoxStamp`, held by a scan in `DockerAnswerBoundarySpec`. |
| `A/sandboxlifecycle/BoxOwner.java` (`sameAs`), with `RunOwnership.presentOwner` | Whether two stamps have one owner, `BoxOwner` | The tenure book, for the present owner of a `tracked` run. | `SD/KeptBoxSettlement.java`, `SD/RunOwnership.java`, `A/sandboxlifecycle/TenureOwnershipPass.java`, `A/sandboxlifecycle/StampedObject.java`, `A/sandboxlifecycle/SweepStamp.java`, `SD/SweepVerdictEmitter.java`. Each holds an `Optional<BoxOwner>`, empty for a stamp with no instance label. | `RunOwnership.boxesBefore`, `StampSelector.except`, the subtraction of `KeptBoxes.find`, and the `String instance` beside `ClaimEpoch epoch` in `StampedObject` and `SandboxLifecycleClassification`. Exemption: the `manual` branch of `SD/SandboxLifecycleDecision.java:57-62`, `:96-101`, which asks no owner by its mode. | The parameter type `BoxOwner`. The identity spec named below. |
| `SD/BoxDisposal.java` (`dispose`) | The steps of a box's end and their order, and what they left, `DisposalReport` | A docker client and the box's name. No task branch. | `SD/ContainerTaskExecutionEnvironment.java`, `SD/KeptBoxSettlement.java`, `SD/KeptGuardDenials.java`, `SD/SandboxLifecycleActions.java` (through the role interface `SD/BoxDisposer.java`), `SD/BoxRemoval.java`. Each names its steps with a factory of `SD/DisposalSteps.java`. | `KeyDisposal`, `disposeEach`, the port method `dispose(String)`, `KeptBox.dispose`, `KeptBox.guardDenials`, `KeptBox.stop`, `SweptGuardRead.beforeRemoval`, `SweptGuardRead.beforeOperatorRemoval`, `KeptBoxes.remaining`, the key form of `StampSelector`, the order of the steps written in `SD/KeptBoxSettlement.java:120-131` and in `SD/BoxRemoval.java:43-57`, and the stop of `SandboxLifecycleActions` beside the one of `ContainerEnvironmentKeeper`. Exemption: an object that belongs to no box is removed by its own name in `SD/SandboxLifecycleActions.java` and `SD/SalvageHelper.java`. | The parameter types `BoxName` and `DisposalSteps`, whose constructor is private. `BoxDisposalOwnerSpec` and `GuardLogReadOwnerSpec`. |
| `A/KeptDenialsFate.java` (`of`) | Where the denials of a kept guard go, `Fate` | The registered pending verification. No git, no docker. | `B/KeptGuardDenialsStep.java`. | The tests of `registered.isEmpty()` and of `RoundClose.VERIFIABLE` in `B/KeptGuardDenialsStep.java:89-107`. No exemption. | A scan in `KeptBoxSettlementBoundarySpec`: `bootstrap` names no `RoundClose` beside a kept denial. |
| `B/InfrastructureRetry.java` (`issue`, `issueRound`) | Whether a request is issued again, and its result as one request, `RetriedResult` | The run's time equipment and the run's question to its runtime (`B/RuntimeReturn.java`). | `B/CheckRound.java`, `B/ConsultRound.java` (as today) and `B/ExecutorDispatch.java` (new, for a stage round). | The escalation at once of a stage round whose reason is `environment`: `B/ExecutorDispatch.java:57-59` no longer hands a `start` straight to `ProgramStageExecutor.execute`. The waits of a check and a consult with no question to the runtime. Exemptions: a `poll` and a `start` that answered `pending` are issued once (NG7 of `add-decision-arbiter`), and the conformance kit starts a round once. | `ExecutorReissueOwnerSpec`, whose list of files that call `issue()` of a request gains `ExecutorDispatch`. `IssuedRound` is package-private, and `ProgramStageExecutor.start` returns a `RoundStart`, which only the mapping after the owner turns into the engine's result. |
| `B/ContainerLeftovers.java` (`settleLost`) over `SD/KeptBoxSettlement.java` (`lost`) | Whether the box of a lost round is settled, `LostRoundSettlement.Settled` | A runtime that answers, the box's name and the task branch. | `B/ExecutorDispatch.java`, through `IssuedRound.settleLost`, called only by `B/InfrastructureRetry.java`. | Nothing is removed: before this change no code settles a box of the present tenure inside a run. Exemption: the revocation stop keeps its own salvage in the live box (`B/ContainerSalvage.java`, `live`), which runs while the box runs. | The steps come from `DisposalSteps.resumed`, whose constructor is private (D8). A scan in `BoxDisposalOwnerSpec`: `settleLost` is called from `InfrastructureRetry` alone. |

One row claims that two values are one by construction: the present owner the resume compares
with and the owner the sweep's verdict calls owned. The identity spec is
`BoxOwnerIdentitySpec` in `bootstrap`: it creates a box under a held tenure on a real docker
daemon, and asserts that the settlement leaves it and that the sweep's verdict for it is
"owned by tenure".

**D14. A stage round lost to its environment is issued once more, by the owner that already
issues requests again.**

*Context:* driven by FR14, NFR-R5, NFR-O3, NFR-C1 and UX8. It carries the owner's decision of
2026-12-24 on Q1 of the proposal: do not escalate at once; see whether docker can be started
once more and repeat on the same task; if the failure repeats on that same task at the second
attempt, escalate, because the problem is then probably serious and an infrastructure one.

The rule is the one the retry owner has for a check, with another count. A stage round whose
`start` ends `failed/infrastructure` with the reason `environment` is issued again, once, in a
new box. The reason is the closed vocabulary of D13 of `add-decision-arbiter`: `environment`
means that the factory saw its own box fail, so a new box changes the input. Only factory code
names it.

Two sites name `environment` for a stage round after this change:

- The guard probe around the request (`AA/GuardedExecutor.java:106-124`), which exists. It
  answers `environment` for a guard that is not running and for a runtime that cannot say. A
  daemon that died under the agent's `docker exec` is seen here.
- New: the outage of D2. `AA/ProgramStageExecutor.java` catches
  `ContainerRuntimeUnavailableException` at the open of the round (`:84-87`) and in its round
  mechanics (`:157-169`), up to the moment the closing snapshot is registered. It discards the
  round as today and answers `failed/infrastructure` with the reason `environment` through
  `ProgramFailures`. Every other throw keeps no reason, as today: a failure in doubt never
  names `environment`.

The rule goes by the reason and not by "docker died", because the factory cannot tell the two
apart from inside a round. A daemon that was restarted answers again a few seconds later, and
what the round then sees is a box whose container and guard are gone. That is what a guard
that died alone looks like. So a guard that died during a stage round is issued again too,
and the stable requirement "Guard outage is an infrastructure failure" is modified with this
one. A refused creation of a round box while the runtime answers gets no reason and escalates
as today (NG16 of the proposal).

The owner and its shape:

- `B/InfrastructureRetry.java` gains `issueRound(IssuedRound)`. `IssuedRound` is a role
  interface of the owner, beside `IssuedRequest`: `executor()`, `start()` (one try of the
  round) and `settleLost(RoundStart)` (D16).
- `AA/ProgramStageExecutor.java` gains `start(Request)`: one try. It opens a round in a new
  box, sends the `start`, and closes or discards the round. It answers a new value,
  `AA/RoundStart.java`: the contract result before any mapping, and the denials read from the
  round's environment.
- `B/ExecutorDispatch.java` is the consumer. Its `execute` (`:57-59`) hands the try to the
  owner and maps the returned result once, through `ProgramResultMapping.toEngine` with the
  usage of the earlier try, as `CheckRound.engineResult` does for a check. Its `poll` is not
  changed: a poll is never issued again.
- `B/ExecutorAdapterSelector.java:148` builds the owner once for a run, as today, and hands
  the same instance to the dispatch, the checks and the consults.

The engine is not changed. It sees one `execute`, one result and one round. Each try opens a
round of its own and mints its own round token, and a recorded round carries the token of the
last try. The first try left no record, as an unrecorded round leaves none today.

What "the second attempt on the same task" counts:

- The count is one repeat of one round. It is a local of `issueRound`, as the count of a
  check's tries is a local of `issue`.
- When the repeat ends with the reason `environment` too, its result is returned. The reason
  reads "`environment`: after 2 tries: …" with docker's words, by the code that writes "after
  3 tries" for a check. The engine escalates the task as cannot-execute, as it does today
  after one try. The box of the second try is kept by the keep at the end of the run, for the
  resume a human starts.
- The count is not carried from one round to the next. A round that was recorded between two
  losses shows that the runtime ran a whole round. The repeats of a run are bounded by its
  recorded rounds, and those are bounded by the attempt limits.
- The count does not survive the process. It needs to survive only what can happen while it
  is held, and the run leaves that state in three ways. The repeat is recorded, and the count
  is over. The repeat fails, and the escalation is a recorded park on the branch and in the
  tracker. The process dies, and the next pickup is a resume that settles the kept box and
  opens the round with a count of its own. A count that survives would need a record for a
  round that by rule leaves none, or a marker in the tracker. NG13 of the proposal defers it
  with its pickup condition.

What the repeat costs: one more run of the round's executor. The usage of the lost try is
kept and summed with the repeat's, by the rule a check's retry follows (`RetriedResult`,
`UsageFold.sameRequest`). No stage attempt is burned and no consult is spent.

*Rationale:* the class of failure, its name and its owner exist. The owner's decision removes
one exemption from them, the one NG5 of `add-decision-arbiter` deferred. A second mechanism
beside the owner would give one event two rules.

*Alternatives rejected:* (0) No mechanism: escalate at once, as today. It is the strongest
alternative. The rule is one sentence, with no wait, no count and no second box. A round that
died with its runtime is evidence that the host is unwell, and a repeat spends a second run of
a model on that host. A human who looks first spends no tokens. D14 of `add-decision-arbiter`
chose it knowingly, because a stage round is durable. It is rejected by the owner's decision:
the first failure is often an accident, such as a daemon that was restarted, and each one
costs a human round trip for every slot that was in a round. The repeat is bounded to one,
and what it does with the lost work is what the human's return would run anyway (D16). (1)
Repeat in the engine: the attempt loop runs the round again when its result names the
environment. The engine does not hold the reason, by D13 of `add-decision-arbiter`, and the
stable requirement "One owner issues a request again" forbids an engine transition that
repeats a `start`. (2) End the run and let the next pickup repeat the round, with the count
kept in the tracker or on the branch. It survives a restart. It needs a new durable record,
and it releases and claims the task once for each loss. Daemon conditions and markers are
the subject of `model-task-coordination`. (3) Repeat for every infrastructure failure of a
stage round: `no-result` and `deadline` would repeat a run the agent CLI has retried already
(NG6 of `add-decision-arbiter`). (4) One repeat for the whole run and not for each round: a
long task that meets two unrelated restarts hours apart would escalate at the second,
although each first failure may be an accident.

**D15. Before any repeat the runtime must answer, and a runtime that stays down is the
operator's precondition.**

*Context:* driven by FR15, NFR-R5, NFR-P4 and UX7.

"Start docker once more" cannot mean that the factory starts the docker daemon. The factory
has no command for that, and the daemon belongs to the host and to its operator. What the
factory can do is three things: ask the runtime again whether it answers, create a new box
for the round, and issue the round again. What it cannot do is start, restart or repair the
runtime.

The question is the one question of D2: `docker version --format '{{.Server.Version}}'`
through `DockerQuestions`, under the configured deadline (D3). The retry owner asks it
through a role interface of its own, new `B/RuntimeReturn.java`, with one method that returns
or throws `ContainerRuntimeUnavailableException`. A container-bound run binds it to
`SD/ContainerEnvironments.java`. A run on the host binds one that always returns.

The owner asks before every try it issues again, of a stage round, a check and a consult
alike:

1. It waits the wait of the try, as today: 2 s, and 10 s before a check's third try.
2. It asks the runtime. When the runtime answers, the try is issued. For a stage round the
   lost box is settled first (D16).
3. When the runtime does not answer, it waits 10 s and asks again, until five minutes have
   passed since the failed try ended. The bound is a constant of the owner, beside `WAITS`.
   It is no operator option. Five minutes is the built-in deadline of one docker command, so
   one number says how long the factory waits for docker.
4. When the bound is spent, it throws a new `A/port/run/RuntimeOutageRefusal.java`, a
   `RunEndingRefusal` that carries the sentence of `RuntimeOutage` (D2).
   `A/OperatorPreconditionRefusals.java` gets one arm for it, with the kind
   `CONTAINER_RUNTIME`. Its readers ask that one function (`A/ClaimedRunFailureDispatch.java:128`,
   `A/RunExitCodeMapper.java:98`, `A/RunExceptionReporting.java:133`, `:169`), so none of
   them changes.

A `RunEndingRefusal` passes every catch-all between the owner and the run
(`DE/RoundExecution.java:114`, `B/BoundTry.java:96`, and the verify orchestrator and the
consult by the same supertype). The run then ends as it ends on an unreachable runtime at
its first box: the claim is released with no abort marker, `take` and `run` exit with 8, and
`serve` opens the container-runtime condition. No round is recorded, so the next pickup
starts the same round under the same attempt number, after its resume settled the kept box.
This is the shape the stable scenario "A full runtime met in mid-run leaves the round
resumable" has for the runtime-disk condition.

`ContainerRuntimeUnavailableException` itself stays a plain exception. If it were a
`RunEndingRefusal`, an outage met inside a try would pass the round's own catch, the round
would stay open and undiscarded, and the run would end before any repeat.

How the repeat and the daemon's condition sit together:

| Moment | What decides | The end | Claim | Fuse |
|---|---|---|---|---|
| The runtime does not answer at the first box of a claimed task | D2, FR3 | the precondition result | released | not charged |
| A round is lost, and the runtime answers within five minutes | D14 | the round is issued once more | held | not charged |
| The repeat ends with the reason `environment` | D14 | the task escalates as cannot-execute | parked, as every escalation | not charged |
| The runtime does not answer for five minutes after a lost round | this decision | the precondition result | released | not charged |

No row releases a task that is then claimed at once. After the fourth row the open condition
holds the feed, by the stable requirement "A precondition refusal in a slot or the janitor is
a daemon condition", and its probe is this same question (`A/ServePreconditions.java:175`).
The probe closes the condition when the runtime answers, and the task is then resumed. A
slot that waits inside its five minutes while the condition is open goes on by itself, as
the stable requirement "An open condition is probed by its own check" lets a working slot
do. No row counts twice: a precondition result writes no abort marker, an escalation is a
park and no abort, and a lost round is never both.

*Rationale:* a runtime that does not answer is a fact about the host, and by ADR 0019 the
level of a precondition follows the owner of its truth. A round that died twice in a row
while the runtime answered in between is a fact about that task or about something a probe
cannot see, and a human reads it.

*Alternatives rejected:* (0) No question: issue the repeat after the wait of 2 s. A daemon
that needs ten seconds to come back fails the repeat at the creation of its box, that is the
second failure, and the task escalates. The decision would then help only for the fastest
restart. (1) No wait in the run: end the run on the precondition at once and let the
condition's probe wait. It is the strongest alternative. The level is right, no slot is held,
and the probe has a growing cadence. It is rejected because the count of D14 would have to
survive the end of the run. Without it a task whose round takes the runtime down is released,
claimed and lost again with no bound. (2) Escalate the task when the runtime stays down past
the bound. It is the literal reading of "if the failure repeats, escalate". It is rejected
because the repeat was never made: the task did not fail a second time, the host did. Every
task that was in a round would be parked for a host fault that one open condition already
reports, and each would need a human to return it after docker is back. (3) An operator
option for the bound: no installation has asked for one, and a constant can become an option
without a change of format.

**D16. The box of a lost round is settled as a resume settles a kept box, before the round is
issued again.**

*Context:* driven by FR16 and NFR-R6.

A stage round is durable, which is why NG5 of `add-decision-arbiter` called its repeat "a
resume of the task". The repeat is exactly that, inside the run. What a lost round leaves,
and what the repeat does with it:

| What the lost round left | Where it is | What the repeat does |
|---|---|---|
| Commits the mid-round harvest admitted | on the task branch | nothing. The repeat opens on the branch tip, which carries them. |
| Commits and files the box still holds | the volume of the lost box | salvaged onto the branch by the resume's own step, before the new box is created |
| The denials its guard recorded | the guard of the lost box | read and recorded by the resume's own step, merged by identity |
| The lost box | docker | removed by the one disposal, after the three lines above |
| The run of the executor | spent | run again. Its usage is kept (D14). |

The path is the one a resume takes for a kept box, for one box that is named and not
listed. `IssuedRound.settleLost` reaches a new role of the run's sandbox pieces,
`A/port/run/LostRoundSettlement.java`, which `B/ContainerLeftovers.java` implements beside
`salvageKept` (`:55-61`). It calls a new `lost` of `SD/KeptBoxSettlement.java` with the name
of the box the try ran in. The settlement disposes that box through `BoxDisposal` with the
steps `DisposalSteps.resumed(recorded, salvage)` of D8: a best-effort stop, the guard merged
with the identities the task records, the salvage, the removal. The denials go through
`B/KeptGuardDenialsStep.java` and the fate of D9, and the salvage commit is pushed best
effort, as for a resume. A run on the host has nothing to settle and answers "settled".
`drive-task-run-over-medium` moves the implementer to `A/run/BoxLeftovers.java` and the name
in `BoxDisposalOwnerSpec` with it. The steps and their order stay.

Three answers come back to the owner:

- Settled: the box is gone and its work and denials are on the branch. The round is issued
  again. The dispatch maps the repeat's result without the environment denials of the lost
  try, because the settlement recorded them. So each denial is recorded once.
- Not settled: the salvage did not reach the branch (`Kept` of D8). The round is not issued
  again. The first failure is returned with the words of the salvage, the task escalates as
  cannot-execute, and the box stays for the next resume. This is what happens today.
- The runtime went away again during the settlement: the owner goes back to step 3 of D15,
  inside the same five minutes.

A round whose closing snapshot was registered before the failure is not issued again: its
work is an attempt commit on the branch, and a repeat would run the executor over finished
work. The stage half names `environment` only until that registration (D14). By the reading
of 2026-12-24 nothing after the registration can fail on the runtime: the close then only
stops the box, and the stop is best effort after D1. Task 1.11 confirms it.

The round box of the run (`AG/RoundBox.java`) still names the lost box as its previous one
and disposes it when the next round's key arrives (`LiveBox.java:136`). That disposal then
finds the box gone and answers "gone" (NFR-R3 of the proposal).

Kill points, in the order of the steps: constructive before destructive. A kill before the
settlement leaves a box that runs or is stopped, which the next resume settles, as today. A
kill between the landed salvage commit and the removal leaves a box whose second salvage owes
nothing. A kill between the removal and the repeat leaves the work on the branch and no box,
and the resume opens the round. No step leaves work in a place nothing reads.

*Alternatives rejected:* (0) No settlement: open the new round at once. The round box
disposes the lost box when the new key arrives, with the steps of a run's own box, which
salvage nothing. The work the lost box held is deleted, and the repeat does it again. (1)
Start the lost box again and go on in it. A stopped box is never started (ADR 0021), and a
box whose guard died is no cage. (2) Keep the lost box beside the new one for a later
resume. It is the strongest alternative, because the run touches no half-dead box. It is
rejected because the repeat would start from a tip without the lost work and do it again,
and the later salvage of the old box would then meet a branch that moved past it.

## Risks / Trade-offs

- [The consequences are derived from the code and were not reproduced.] → Task group 1 writes a
  red spec for each before its fix. A consequence that the spec refutes ends that part of the
  work, and the task records the measurement.
- [More resumes fail.] A resume that could not list its boxes went on as if none were kept. It
  now fails. → This is the intended direction. The failure is a refused docker command or the
  runtime precondition, and the next pickup settles the boxes. The keep at the end of a run is
  the one exception: it stays best effort and reports once (D6).
- [A box may keep running after a park whose keep could not list.] → That is what a refused
  `docker stop` leaves today. The next keep and the sweep stop it.
- [A failed docker command costs one or two more docker processes.] → Failure paths only
  (NFR-P1). The removal of a box that is partly gone is the frequent case, and its follow-up
  is the listing the disposal already runs.
- [Objects of an older build have no task key label.] → The sweep reads them as today, through
  the fallback (D5), so its fault for a task id that ends in `-v` stays for those objects
  until they are removed. The resume does not use the fallback: it selects such a box by the
  role label (D6). An object of v0.1.0 has no role, no owner and no box name. Both sides treat
  it as today: the resume passes it over, and the sweep removes it by its own name at its age.
- [A probe docker refused while the daemon answers ends a claimed run as a failed docker
  command, with a backoff and a count towards the fuse.] → That is what every refused docker
  command before a round does today. It no longer asks for a rebuild of the image, and it
  opens no condition whose probe would close at once. Task 1.6 records it. The owner decided
  on 2026-12-24 to keep it so. A condition kind of its own is NG15 of the proposal.
- [The repeat of a round was designed from the code and not from a daemon that died.] → Tasks
  1.10 and 1.11 measure on real docker what a round does today when its box and its runtime
  go away. If the lost round does not end with the reason `environment` there, D14 is
  corrected through `/opsx:update` before group 9.
- [A slot may wait five minutes for the runtime.] → While the runtime is down the slot could
  run no other container task either. Its claim stays alive through the heartbeat. Under
  `serve` the condition is opened by the first slot that meets the outage before a round.
- [The count of D14 does not survive the run.] → A runtime that goes down for more than five
  minutes after each lost round of one task releases and resumes that task with no bound.
  Each episode is paced by the probe of the condition and writes its opening line. NG13 of
  the proposal defers a durable count with its pickup condition.
- [A repeat spends a second run of the executor.] → One for each recorded round at most. The
  usage of the lost try is recorded with the round, so the cost is visible.
- [A guard that died alone now leads to a repeat too.] → The factory cannot tell it from a
  daemon that was restarted. The repeat runs in a new box with a new guard, and a second loss
  escalates.
- [The facts about docker were measured on one platform and one docker version.] → Task group
  1 measures them on macOS and Linux and holds them with a spec. A fact that differs stops the
  group, and the decision is corrected through `/opsx:update`.
- [`fix-torn-pair-read` and `answer-git-questions-once` edit `adapters/git` and `gitobjects`.]
  → This change starts after both are archived. Task 2.1 re-reads the files named in D13 and
  corrects the lists before any code is written.
- [The sweep removes by a name parsed from docker's output.] → The name is held to a factory
  prefix, the environment key of the object's own label and the minted-suffix grammar before
  it becomes a `BoxName` (D4), as `BoxObjectName.parse` does today.

## Migration Plan

One label is added to new objects. No existing object is relabelled, and an object without the
label is read as today. No file or wire format changes. One behaviour changes for a task in flight:
a stage round that the factory lost to its environment is issued once more where the task
was escalated before. A branch written by an older build needs nothing for that. The change
lands in the order of the task groups, and each group leaves `sandbox/docker` compiling and
its specs green. Rollback is a revert of the change: an older build ignores the new label.

## Open Questions

None. The owner decided Q1 and Q2 of the proposal on 2026-12-24. Q1 is carried by D14 to
D16. Q2 is carried by D3: a refused probe opens no condition, and task 1.6 records what it
ends as.
