# Proposal: own-sandbox-box

## Why

The sandbox asks docker questions and gives it commands: which objects carry these labels, is
this container running, remove this volume. Docker answers with an exit code and some text.
Every caller reads that answer by itself, and many read a failure as a legitimate "no": nothing
found, not running, not there. The box of a task also has no object of its own. Its name, its
role, its owner and the steps that stop and remove it are spelled in many classes, and the
sweep holds a task key where it should hold a box. A decision made about one docker object is
then carried out on every object that shares the task key.

A review of the code on 2026-12-23 read the sandbox module in full. These consequences follow
from the code. None was reproduced, so the work on each starts with a measurement.

- The sweep judges one object by its own stamp and then removes every box that carries the
  same task label. The removal lists the boxes with no project, no instance and no claim epoch
  (`ContainerEnvironmentDisposal.disposeEach`, called from `SandboxLifecycleActions.dispose`).
  A verification box that a dead run left is "unowned", so its removal also takes the
  verification box the live run is using. A kept round box that reaches its retention age
  takes the current round box of the same task with it. Two projects on one docker host that
  share a task key lose each other's boxes, although the sweep's listing is scoped to one
  project.
- A resume asks for "the boxes an earlier tenure left" with two listings and subtracts the
  second from the first (`KeptBoxes.find`). A listing that docker did not deliver counts as an
  empty list. When the first one fails, the kept box is passed over: its salvage is skipped
  with a DEBUG line and its guard is never read. Every resume can meet that. When the second
  one fails, nothing is subtracted, and a box of the present tenure would be stopped and
  removed as an earlier one. The callers were read for this proposal, and none creates a box
  before the settlement lists, so this second case needs a path that was not found. The
  measurement of task 1.3 decides whether one exists.
- The check of the image's git version runs `docker run … git --version`. A run that was cut
  off on its deadline, or that docker itself could not start, becomes the refusal "the image's
  git is below the floor" (`BoxGitFloor.require`). Under `serve` it opens the box-git-floor
  condition, whose text tells the operator to rebuild the image.
- "Docker cannot be reached" has two exception types. Seven places translate the low-level one
  into the one the core knows, each with its own sentence. The self-check of a new box, the
  start of its guard and the harvest fetch are not translated, so the outage reaches the core
  as a type it does not know and ends the run as a crash of the task. The outage is
  recognised by words of docker's error text. Measured on macOS with Docker 29.4.0, three
  unreachable cases print two wordings. A TCP port nobody listens on and a unix socket whose
  file exists while nobody listens print the words the code tests. A unix socket whose file is
  missing prints other words, so in that case the outage is not recognised and reaches the
  caller as an ordinary failed command.
- The role of a box is written twice: as the ending of its key (`-j`, `-v`) and as a label. The
  key ending is still read (`BoxName.of`, `ObjectRoleClassifier.baseTaskKey`). A task whose id
  ends in `-v` is taken for the verification box of another task, and the sweep judges it under
  the wrong task. The round box of task `X-v` and the verification box of task `X` also carry
  the same key, and a resume lists its boxes by that key. A resume of `X-v` then stops and
  removes the verification box a live run of `X` is using, in the same project.
- A box is stopped and removed along four paths with four sets of rules. The rule "a box whose
  guard holds a denial that no record reports is not removed yet" exists in one of them, and
  what happens to such denials is decided in the composition root
  (`KeptGuardDenialsStep.settle` in `bootstrap`).

- A docker daemon that dies inside a round ends the task for a human. The stable requirement
  "Runtime outage is an infrastructure failure" says that the round is not repeated and the
  task escalates at once. A daemon that was restarted answers again a few seconds later, and
  every task that was in a round then waits for a human to return it. The owner decided on
  2026-12-24 that the first such failure is not escalated: the round is repeated once on the
  same task, and the task escalates when the repeat fails the same way. The code already has
  one owner that repeats a request after such a failure, for a check and for a consult
  (`InfrastructureRetry` in `bootstrap`). A stage round is its one exemption, deferred as
  NG5 of `add-decision-arbiter`.

The sibling change `answer-git-questions-once` closes the same class for git. This change is its
docker twin, and it gives the box the object it lacks.

## What Changes

- One answer type for a question or a command to docker. It has four values: a value, no such
  object, refused, and docker unavailable. It is built in one place.
- "No such object" is answered only when docker delivered a listing that does not name the
  object. A failed command is never "nothing found".
- "Docker unavailable" has one meaning, decided in one place, and leaves the sandbox as one
  failure type on every path. The low-level exception type is removed.
- A git version probe that docker could not run is reported as the runtime's failure and never
  as a refusal of the image.
- The box of a task is one object of the sandbox module. Its name and its stamp are built and
  parsed in one place. The role of an object and the task it belongs to are read from the stamp
  alone. The stamp gains one label, the task key.
- The owner of a box is one value: the factory instance and the claim epoch. "Created by the
  present tenure" is decided from that value in one place. The boxes an earlier tenure left are
  found with one listing, so no subtraction of two listings exists.
- A decision about a box is carried out on that box. The sweep removes the box of the object it
  judged, by the box's own name.
- One owner for the end of a box. It holds the four steps (stop, read the guard, salvage,
  remove) and their order. The run's own disposal, the resume's settlement, the sweep and the
  operator's `boxes rm` go through it, and each names the steps it runs. What each of them
  does today is kept. The rule about unrecorded denials is inside that owner. The choice of
  where such denials go moves from `bootstrap` into `application`.
- A resume takes the round boxes of its own task, selected by the task key and the role of
  the stamp, and never a box of another task that shares the key.
- The runtime probe uses the configured docker command timeout.
- The sandbox hands the harvest transport to the git adapter as a ready value. The git adapter
  spells no docker command and reads no docker text.
- A stage round that the factory lost to its own environment is issued once more, in a new
  box, by the owner that already issues a check's request again. A second loss of the same
  round escalates the task with docker's words.
- Before that owner issues any request again, it asks the runtime whether it answers, and it
  waits up to five minutes for the answer. A runtime that stays down ends the run as the
  operator's precondition, as it does at the first box of a task. The task is not escalated.
- Before a lost round is issued again, its box is settled as a resume settles a kept box. The
  work it held is salvaged onto the task branch, so the repeat does not make it again.
- A build gate lists the files that may read a docker exit code, the files that may spell a
  docker command, and the one file that may remove the objects of a box.

Two changes an operator can see. Every new docker object carries one more label, the
sanitized task key. A task whose round died with its box or with docker is no longer
escalated at once: its round is repeated once, and a run that waited five minutes for docker
in vain exits as an unmet operator precondition. No name, option, exit code or file format
changes. Nothing is breaking.

## Capabilities

### New Capabilities

- `sandbox/docker-answers`: how the factory reads docker's answer to a question or a command,
  and which answers it may act on.

### Modified Capabilities

- `sandbox/sandbox-lifecycle`: the unit of a removal is the box, the owner of a box is one
  value, a listing that was not delivered is no list, one removal path, the stamp names the
  task. Two requirements are modified: "Ownership labels at creation" and "A disposal answers
  what it left".
- `sandbox/execution-environment`: the role of an object and its task are read from the stamp
  alone, and the harvest transport is the sandbox's value. One requirement is modified:
  "Runtime outage is an infrastructure failure". It said that a stage round is not retried
  and that the task escalates at once.
- `sandbox/sandbox-egress`: one requirement is modified, "Guard outage is an infrastructure
  failure". A stage round whose guard died follows the same rule as one whose runtime died.
- `executor/infrastructure-retry`: the stage round joins the requests the one retry owner
  issues again, the owner asks the runtime before every repeat, and the box of a lost round
  is settled first. Three requirements are added and one is modified ("A request is retried
  only for an environment failure"). One is removed, "Only the start of a verdict or decision
  request is retried", and added again as "Only a start is issued again", with the fate of
  each of its scenarios stated.

No other active change modifies a requirement of these four capabilities that this change
modifies or removes. `fix-torn-pair-read` modifies none of them.

## Impact

- `sandbox/docker`: the answer type and its reader, `DockerCli`, `DockerResult`, the command
  builders, `BoxName`, `BoxStamp`, `RunOwnership`, `StampSelector`, `KeptBoxes`, `KeptBox`,
  `KeptBoxSettlement`, `ContainerEnvironmentDisposal`, the sweep classes, `BoxRemoval`,
  `BoxGitFloor`, `EgressGuard`, `EnvironmentSelfCheck`, `ImageFacts`, the probes. About 45 of
  its 117 files, named in the design's single-owner table.
- `application`: one value for the owner of a box and one service for the fate of kept
  denials, in `app/sandboxlifecycle` and `app`. `StampedObject`, `TenureOwnershipPass`.
- `adapters/git`: `ContainerHarvestFetch`, `EnvironmentSalvage`, `HarvestFailedException`.
- `bootstrap`: `KeptGuardDenialsStep` (reduced to wiring), `ContainerLeftovers`,
  `SandboxBindingConfiguration`, `GuardImageDoctorCheck`, and three architecture specs. For
  the repeat of a round: `InfrastructureRetry`, `ExecutorDispatch`, `ExecutorAdapterSelector`
  and `ExecutorReissueOwnerSpec`.
- `adapters/agent`: `ProgramStageExecutor` answers one try of a round before its result is
  mapped.
- `application`, for the repeat: one refusal type for a runtime that stayed down, one arm in
  `OperatorPreconditionRefusals`, and one role of the run's sandbox pieces that settles the
  box of a lost round.
- `subprocess`: one method on `Termination`. `gitobjects`: `GitQuestion` calls it.
- `operatorevent`: one new code, for a keep at the end of a run that could not list its boxes.
- `docs/glossary.md`, `docs/sync-pair-registry.md`, `docs/guides/operator-guide-sandbox.md`,
  `docs/guides/operator-guide-serve.md`, `docs/adr/0021-one-box-per-attempt.md` (the table
  "What the sweep may judge" names the new label).
- No new module, no new dependency between modules, no new library.

## Goals

- G1: no box is stopped or removed because docker failed to answer a question.
- G2: a decision about a box reaches that box and no other.
- G3: a docker outage ends a run as the operator precondition or as the infrastructure failure
  the stable requirement names, on every path, and never as a crash of the task.
- G6: a task whose round was lost once to docker or to its box goes on with no human. A human
  is asked when the same round is lost twice in a row.
- G4: the name, the stamp, the owner and the removal of a box each have one owner in code.
- G5: the class cannot return unnoticed: a new reader of a docker exit code outside the owner
  fails the build.

## Non-Goals

- NG1: the execution medium as a port with three implementations, and the round of a check or
  of a consultation as an application service. This covers the eleven places of `bootstrap`
  that test which medium a run uses, the order of steps at the end of a box run
  (`ContainerRunTermination`), `BoundTry`, `InfrastructureRetry` and the factory that opens an
  environment and seals the law. This change gives `InfrastructureRetry` a third consumer,
  the stage round, and leaves the class where it is. Pickup: `drive-task-run-over-medium`,
  which is written, takes the medium port itself. The pickup of the verification round as a
  service, of `BoundTry`, of `InfrastructureRetry` and of the environment factory is
  `run-rounds-over-medium` (the NG1 of `drive-task-run-over-medium`). The
  condition is the change that adds a fourth medium, or a second composition of a run.
- NG2: how a launched program ended. `InBoxExec`, `CapturedExec`, `HostExecHandle` and
  `OomAnnotatedExecHandle` keep reading the exit code of the program they started. A docker
  daemon that dies under a `docker exec` is seen there as a program that exited non-zero, and
  this change does not classify it. The guard probe after the request is what sees such an
  outage (design D14). The sibling change `unify-run-ending` gives `subprocess` one value
  for an ended child and defers this again as its NG6. Pickup, as that change restates it:
  the change that replaces `ExecHandle.Wait`, or the first report of an outage that ended a
  file channel call as a plain I/O failure.
- NG3: a bound on a command the factory runs inside a box. This is NG11 of
  `model-task-run-aggregate`, whose pickup condition is "the change that next touches
  `InBoxExec` or the deadline parameter of `ProcessSupervisor.await`". This change does not
  touch either (NG2), so the deferral stands with its condition unchanged.
- NG4: git inside the box. The seed clone check added by task 1.26 of `fix-torn-pair-read` and
  the in-box salvage script stay as that change and `answer-git-questions-once` leave them.
- NG5: one "factory container" value that every `docker run` builder fills (the task
  container, the guard, the salvage helper, the seed clone, the two probes). This change moves
  the inline commands into the command builders and gates the list of builders. It does not
  merge them. The salvage helper keeps running without a CPU, memory or process limit.
  Pickup: the change that adds a hardening flag to the task container
  (`add-sandbox-hardening`), which must then decide for every builder.
- NG6: the sweep judging a box as a whole. The sweep keeps judging each listed object by its
  own stamp, and the guard of a kept box is still recognised by the environment key
  (`KeptBoxGuardDecision.isKeptBoxGuard`). That rule only keeps more objects, never removes
  one. Pickup: the change that adds a sweep verdict that depends on two objects of one box, or
  the first report of a guard kept beside a box that is not its own.
- NG7: telling recorded denials from unrecorded ones in the sweep's read, and in the
  operator's removal. This is NG2 of `fix-egress-denial-channel`. The one removal path of this
  change takes the policy from its caller, and the sweep and the operator keep the policy
  "report and remove". Pickup, restated: the change that lets the sweep read a task branch.
- NG8: the word the sweep ledger prints for a role (`main-box`) beside the word of the label
  and of `gnomish boxes` (`main`). It is a wire token with a reader in the dashboard. Pickup:
  the sibling change `unify-reports`, or the change that next adds a role.
- NG9: the project identity resolved in three places of `bootstrap` with a new git runner
  each, and the two types named `ProjectScope`. Pickup: the sibling change
  `model-task-coordination`, or the change that next changes how the identity is derived.
- NG10: the host and box twins inside the sandbox (the channel path rule, the sealed tree, the
  capped file read) and the validation of an egress entry in four places. Pickup: the change
  that next changes the rule either pair keeps, or `add-sandbox-hardening` for the egress
  entry.
- NG11: the tenure book and the ownership verdict as a model of the coordination context. This
  change gives the pair "instance and claim epoch" one value and one comparison. The ten rows
  of the verdict stay in `TenureOwnershipPass`. Pickup: the sibling change
  `model-task-coordination`.
- NG12: a brake on the sweep (a dry run, a cap on removals per pass). This is NG9 of
  `harden-verification-integrity`, with the condition "the first ownership source added to the
  sweep beyond the three". This change adds none, so the deferral stands.
- NG13: a count of lost rounds that survives the end of a run. The repeat of a lost round is
  counted inside one run (design D14). A task whose round takes the runtime down for more
  than five minutes each time is released and resumed again with no bound, paced by the probe
  of the container-runtime condition. Pickup: the sibling change `model-task-coordination`,
  which models daemon conditions and the thread of a task. The condition is the change that
  adds a marker kind to the thread of a task, or the first report of a task that lost a round
  to the runtime in three runs in a row.
- NG14: removing the fallback that reads the task key of an object stamped by an older build.
  Pickup: the change that next adds or renames a label of the stamp.
- NG15: a daemon condition of its own for a git version probe that docker refused to run
  while the daemon answers. The owner decided on 2026-12-24 that such a probe ends the run as
  a failed docker command, with the backoff and the count towards the fuse, and opens no
  condition. Pickup: the sibling change `model-task-coordination`. The condition is the
  change that adds a kind of daemon condition, or the first report of a task whose fuse
  tripped on probes that docker refused.
- NG16: one rule for the reason of a box that could not be created. A check's box that the
  runtime refused to create has the reason `environment` and is tried again. A round's box
  that the runtime refused to create while it answers has no reason and escalates, as today.
  This change names `environment` for a round's box only when the runtime is unreachable.
  Pickup: `run-rounds-over-medium` (the NG1 of `drive-task-run-over-medium`, which defers
  this again), or the change that next adds a reason to the vocabulary of infrastructure
  reasons.

Deferrals of earlier proposals that this change meets: NG11 of `model-task-run-aggregate` is
re-deferred as NG3. NG2 of `fix-egress-denial-channel` is re-deferred as NG7. NG9 of
`harden-verification-integrity` is not met (NG12). NG9 of `model-task-run-aggregate` (a factory
process never reaps the boxes of another project) was a rejection, and FR7 of this change makes
the sweep keep it. NG5 of `add-decision-arbiter` (no retry of a stage round, to be picked up by "the first
change that returns a task stopped by an infrastructure failure to work without a human") is
taken up by FR14 to FR16. NG7 of `add-decision-arbiter` (no retry of a poll) is not met: a
poll is still issued once. `docs/refactoring-register.md` has no entry whose evidence names a
file of `sandbox/docker`.

## Users & Scenarios

- U1: a `serve` instance was killed while a verification box of task T was running. The
  instance starts again, claims T and verifies an attempt in a new verification box. The sweep
  tick finds the old box unowned. Today it removes both boxes and the check in flight fails.
  After this change it removes the old box only.
- U2: an operator runs two projects on one docker host, and a task of each has the same key.
  The sweep of project A finds A's aged box. Today the removal also takes B's box. After this
  change B's box is not touched.
- U3: docker is slow for a moment while a task is resumed, and one listing is cut off on its
  deadline. Today the resume either removes the boxes it has just created or skips the salvage
  of the kept box. After this change the resume fails with docker's words and removes nothing.
- U4: a registry stalls while the git version probe starts. Today the daemon reports that the
  image's git is too old and asks for a rebuild. After this change it reports that the
  container runtime could not run the probe, with docker's words.
- U5: the docker daemon stops between the creation of a task's first box and its self-check.
  Today the run ends as a crash of the task, with a backoff and a count towards the fuse.
  After this change the claim is released and the container-runtime condition opens.
- U6: an operator starts `gnomish run` with the task id `fix-v`. Today its box is read as the
  verification box of a task `fix`. After this change it is the round box of `fix-v`.
- U7: a developer adds a docker command and tests `result.ok()` in a new class. The build fails
  and names the file and the gate's list.
- U8: task `X` verifies an attempt in a verification box while an operator resumes task `X-v`
  of the same project. Today the resume stops and removes that verification box, and the check
  of `X` fails. After this change the resume does not touch it.
- U9: a task is parked, its outcome is on the branch, and docker refuses the listing of the
  keep that follows. After this change the run still ends as parked, one warning carries
  docker's words, and the box is stopped by the next keep or by the sweep.

- U10: Docker Desktop restarts while three slots of `serve` are in a round. Today the three
  tasks escalate and wait for a human. After this change each slot waits until docker answers
  again, salvages what its box held, and runs its round once more in a new box.
- U11: the build of one task takes the docker daemon down each time it runs. Today the task
  escalates at the first loss. After this change its round is repeated once, the daemon dies
  again, and the task escalates with docker's words and "after 2 tries".
- U12: an operator stops docker for an hour while a task is in a round. After this change
  the slot waits five minutes, the run ends as an unmet operator precondition, the claim is
  released, and the container-runtime condition holds the feed. When docker is back the task
  is resumed. No task was escalated.

## Requirements

### Functional

- FR1: a question or a command to docker is answered with a value, "no such object", "refused"
  or "docker unavailable". "No such object" is answered only when docker delivered a listing
  that does not name the object. A command that did not run to its own exit is "refused" and
  carries how it ended.
- FR2: no consumer can obtain "nothing found", "not running", "not there" or "no denials" from
  an answer that is refused or unavailable. A consumer that has no case of its own for those
  answers receives a failure that carries the command and docker's words.
- FR3: "docker unavailable" is decided in one place and leaves the sandbox as one failure type,
  the one the core classifies as the container-runtime operator precondition. This holds for
  the creation of a box, its self-check, the start of its guard, the settlement of kept boxes,
  the salvage helper, the harvest, the image checks, the free-space probe and the box
  inventory.
- FR4: the git version check refuses an image only when the probe ran in the image: its git
  printed a version below the floor, printed no version, or could not be executed. A probe
  that was cut off, or that docker itself could not start, is the runtime's failure. It is
  reported as an unreachable runtime only when the runtime does not answer.
- FR5: a listing of boxes that docker did not deliver is never an empty list. A resume that
  cannot list the boxes of its task stops, salvages nothing and removes nothing. The keep at
  the end of a run, which runs after the outcome is recorded, stops nothing, reports docker's
  words once and does not change the outcome. The boxes an earlier tenure left are told from
  the present tenure's boxes by the stamp each listed box carries. A run takes only the round
  boxes of its own task, selected by the task key and the role of the stamp, never by the
  ending of a key.
- FR6: the names of the objects of a box are built and parsed in one place. The role of an
  object and the task it belongs to are read from its stamp alone, never from the ending of a
  key or of a name. Every new object carries the task key in its stamp.
- FR7: a decision about a box is carried out on that box. The sweep removes the box that the
  judged object belongs to, by the box's own name. It removes no other box of the same task
  key, in its own project or in another.
- FR8: the owner of a box is one value, the factory instance and the claim epoch of its stamp.
  "Created by the present tenure" has one definition, and the resume and the sweep both read
  it. A stamp with no instance has no owner, which is never the present tenure.
- FR9: the end of a box has one owner, which holds its steps and their order: stop the
  container, read the guard, salvage the work, remove the objects, answer what is left. The
  run's own disposal, the resume's settlement, the sweep and the operator's removal use it,
  and each names the steps it runs. Which steps each caller runs does not change: a run and
  the sweep remove a box with no stop before, the resume stops, reads, salvages and then
  removes or holds, and the operator stops a running box it was told to include.
- FR10: a box whose guard holds a denial that no record of the task reports is removed by the
  resume only after that denial has been recorded, handed to the resumed verification, or
  reported as recorded nowhere. Which of the three applies is decided by one service of the
  core from the task's registered commit.
- FR11: the runtime probe that decides whether container mode is available runs under the
  configured docker command timeout.
- FR12: the transport of a harvest fetch is a value the sandbox hands to the git adapter. An
  outage met during a harvest is reported by the sandbox, as every other outage is.
- FR13: the production files of `sandbox/docker` that read the exit code of a docker
  invocation, the files that spell a docker command, and the file that removes the objects of
  a box are listed in architecture specs. A file outside a list fails the build.

- FR14: a stage round whose start ends as an infrastructure failure with the reason
  `environment` is issued once more, in a new box, by the one owner that issues a request
  again. When the repeat ends the same way, the task escalates as cannot-execute with the
  runtime's words and the number of tries. No stage attempt is burned by either try. A round
  that failed for another reason, a round that went pending and a poll are issued once.
- FR15: before a request or a stage round of a container-bound run is issued again, the
  factory asks the runtime whether it answers. It issues nothing while the runtime does not
  answer, and it asks again for at most five minutes. A runtime that has not answered by then
  ends the run as the container-runtime operator precondition: the claim is released, nothing
  is escalated and no round is recorded. The factory starts no runtime.
- FR16: before a lost stage round is issued again, its box is settled as a resume settles a
  kept box: stopped, its guard read, its work salvaged onto the task branch, and removed. The
  repeat opens on the tip that carries that work. A box whose work could not be salvaged
  stays, and its round is not issued again. A round whose closing snapshot was registered is
  not issued again.

### Non-Functional: Performance

- NFR-P1: a docker command that succeeded costs no additional docker process. A follow-up
  question runs only after a failure.
- NFR-P2: the removal of one box by the sweep issues no listing by task key. Today it issues
  at least nine: three to find the guards to read, three to find the boxes to remove, and
  three for each box found to judge what is left. After this change it issues one listing by
  the exact name of each of the box's four objects.
- NFR-P3: the resume finds the boxes an earlier tenure left with one listing for each object
  kind, where it issues two for each today.

- NFR-P4: a slot waits for the runtime for at most five minutes after a lost round, and a
  runtime that answers costs one question before each repeat.

### Non-Functional: Reliability

- NFR-R1: on "refused" and on "docker unavailable" no destructive action follows. A stop or a
  removal that was refused leaves the object and is reported, as today.
- NFR-R2: objects that an older build stamped stay readable. An object without the task key
  label is read as it is read today, and no existing object is relabelled. An object of the
  released version, which carries no role, no instance and no minted suffix in its name, is
  treated as today: no read fails on it, the resume passes it over, and the sweep removes it
  by its own name at its age.
- NFR-R3: a removal stays idempotent. A box that is gone answers "gone", whoever removed it.
- NFR-R4: a kill between the read of a guard and the removal of its box converges at the next
  resume as it does today: each denial is recorded once.

- NFR-R5: the repeat of a round is counted for one round inside one run. Neither the repeat,
  nor the escalation after it, nor the run that ended on a runtime that stayed down writes an
  abort marker or counts towards the abort fuse.
- NFR-R6: a kill at any step between the loss of a round and its repeat leaves the work of
  the lost box on the task branch or in a box the next resume settles. Each denial of the
  lost box is recorded once.

### Non-Functional: Observability

- NFR-O1: a refused or unavailable answer is reported once, by the layer that decides on it,
  with the command, how it ended and docker's words.
- NFR-O2: the sentence that tells the operator what to do about an unreachable runtime is
  written in one place.

- NFR-O3: each repeat of a round writes one line at INFO with the executor, the role, the
  reason, the number of the try and the wait. The escalation after a second loss names
  `environment`, the two tries and the last failure.

### Non-Functional: Security

- NFR-S1: the new label holds the sanitized task key and nothing else. Labels still carry no
  credential, path or host name.
- NFR-S2: docker's words stay untrusted text on their way to a log line or a message.
- NFR-S3: a label value read back from an object is checked against the grammar of the value
  before it selects a box or a task. A box is still addressed only by names the factory built.

### Non-Functional: Cost

- NFR-C1: a repeated round costs one more run of its executor, at most once for each round
  that is recorded. The usage of the lost try is recorded with the round.

## Operator Experience Criteria

- UX1: whichever docker command meets an unreachable runtime, the operator reads the same
  sentence with the same fix, `take` and `run` exit with 8, and `serve` opens the
  container-runtime condition.
- UX2: the message "the image's git is below the floor" appears only when the image's git
  answered or could not be executed. A probe docker could not run names docker's failure.
- UX3: `gnomish boxes` and `gnomish boxes rm` whose listing docker refused say that docker
  refused the listing and quote it. They advise to start docker only when docker is
  unavailable.
- UX4: `docker inspect` of a new object shows the label `com.github.oinsio.gnomish.task-key`.
  Object names do not change.
- UX5: a resume that could not list the boxes of its task says so and names the task. It does
  not continue as if no box were kept.
- UX6: a keep at the end of a run that could not list or stop its boxes writes one coded
  warning with the task key and docker's words. The exit code and the recorded outcome of the
  run are those of the park.

- UX7: `take` and `run` whose round was lost and whose runtime did not answer for five
  minutes print the one sentence for an unreachable runtime and exit with 8. Under `serve`
  the container-runtime condition opens, and the task is not escalated.
- UX8: a task that escalates after a repeated round shows a cannot-execute report whose
  reason reads "environment: after 2 tries:" before the last failure in docker's words.

## Success Metrics

- M1: four specs on a real docker daemon, written first and red before the fix, are green: a
  stale running verification box is swept while the live one stays; two projects with one task
  key keep their boxes apart; a listing that is not delivered at resume removes no box and
  passes over no kept box; a resume of task `X-v` leaves the verification box of task `X`.
- M2: in `sandbox/docker/src/main`, the files that read `ok()` or `exitCode()` of a docker
  result are the owner and the listed exemptions, and the gate holds the list.
- M3: `grep -rn "already exists" sandbox/docker/src/main`, `grep -rn "reportsDaemonUnreachable"
  --include='*.java' .` and `grep -rn "DockerUnavailableException" --include='*.java' .` over
  production sources each print nothing.
- M4: `grep -rn "start Docker" sandbox/docker/src/main` prints one line.
- M5: `grep -rn "disposeEach\|KeyDisposal" --include='*.java' .` over production sources
  prints nothing, and `baseTaskKey(` is called from one file.
- M6: the sweep's removal of one box runs zero listings filtered by a task label alone,
  counted by a spec over the scripted docker.
- M7: the docker exit codes and words the design relies on are held by a spec against real
  docker on macOS and on Linux.
- M8: a spec on a real docker daemon, written first and red before the fix, is green: the
  container and the guard of a round's box are killed during the round, the round completes
  in a second box, the task is not escalated, and a commit the first box held is on the task
  branch once. A second spec kills the second box too and reads a cannot-execute escalation
  after two tries.

## Open Questions

None. The owner answered both questions of the earlier revision on 2026-12-24. They are kept
here as decided.

- Q1, decided: when docker dies inside a round, the task does not escalate at once. The
  factory sees whether the runtime answers again and repeats the round once on the same
  task. When the failure repeats on that task at the second attempt, the task escalates,
  because the problem is then probably serious and an infrastructure one. The first failure
  may be an accident, and the repeat spares the wait for a human. FR14 to FR16 and design
  D14 to D16 carry it. The owner confirmed one more point on 2026-12-24: a runtime that does
  not answer for five minutes ends the run as the operator's precondition and does not
  escalate the task (design D15).
- Q2, decided: a git version probe that docker refused to run while the daemon answers ends
  the run as a failed docker command, with the backoff and the count towards the fuse. It
  opens no condition of the daemon (design D3). Whether it gets a condition of its own is
  left to `model-task-coordination` (NG15). Task 1.6 records what the run ends as.
