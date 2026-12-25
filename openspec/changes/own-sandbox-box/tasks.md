# Tasks: own-sandbox-box

Traceability: FR, NFR, UX and M IDs from `proposal.md`; decisions D1 to D16 from `design.md`.
This change starts after `fix-torn-pair-read` and `answer-git-questions-once` are archived.
TDD per `.claude/rules/testing.md`: every task's spec is written red first, and every scenario
of the deltas gets its marker `// Scenario: <spec-id> / <title>` with the test that exercises
it. The spec ids are `sandbox/docker-answers`, `sandbox/sandbox-lifecycle`,
`sandbox/execution-environment`, `sandbox/sandbox-egress` and `executor/infrastructure-retry`.
Per-task verification follows `.claude/rules/verification-scope.md`: the named specs, the
compile of the touched modules, Spotless, and `pitestVerifyAllKilled -PpitScope=<the task's
classes>`. The root `check` runs once, in group 10.

Three test layers are used, and each task names its layer:

- Real docker. A spec that needs a daemon is gated with
  `@IgnoreIf({ !GuardImageAvailability.available() })`, as `BoxInventoryRuntimeSpec` in
  `sandbox/docker` and the `*E2ESpec` classes of `bootstrap` are. It runs in the module's
  ordinary `test` task wherever a daemon answers. `scripts/linux-specs.sh` does not reach
  docker, so the Linux run of these specs is the CI run of `check`. A task whose subject is
  docker's own behaviour records the operating system and the docker version of each run in its
  report.
- Real docker with one refused command. A failure of one docker command is produced by a
  `DockerCli` subclass in the spec that hands every other command to the real binary.
- Scripted docker. A daemon that cannot be reached, a command that is cut off and a wording of
  docker's error text are produced by the committed stand-ins (`ScriptedDocker` and
  `FakeDockerHost` in `sandbox/docker`, `ScriptedSandboxDocker` in `test-fixtures`). No spec
  stops a real daemon.
- Real docker with a lost box. A spec cannot restart the daemon, so it produces what a
  restarted daemon leaves: it kills the container and the guard of a running box with
  `docker kill`. For a daemon that does not answer, the `DockerCli` subclass of the second
  layer runs the real binary with `DOCKER_HOST` naming a unix socket nobody listens on, from
  a chosen command on.

Path prefixes: `SD` = `sandbox/docker/src/main/java/com/github/oinsio/gnomish/sandbox/environment`,
`ST` = `sandbox/docker/src/test/groovy/com/github/oinsio/gnomish/sandbox/environment`,
`A` = `application/src/main/java/com/github/oinsio/gnomish/app`,
`AT` = `application/src/test/groovy/com/github/oinsio/gnomish/app`,
`AG` = `adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git`,
`B` = `bootstrap/src/main/java/com/github/oinsio/gnomish/app`,
`BT` = `bootstrap/src/test/groovy/com/github/oinsio/gnomish`,
`AA` = `adapters/agent/src/main/java/com/github/oinsio/gnomish/adapter/agent/program`.

## 1. Measurements and the consequences before the fix (M1, M7, M8, D1 to D3, D5 to D7, D14 to D16)

- [ ] 1.1 (FR1, M7, D1) Write `ST/DockerFactsRuntimeSpec.groovy` on real docker. For a
      container, a volume, a network and an image that are not there it runs `inspect`, the
      removal, `stop` and `logs`, and the listing by name, and records each exit code. It
      creates a network and a volume twice under one name. It connects one container to one
      network twice, records the exit code and the words of the second `network connect`, and
      reads the container's networks with `inspect` (`{{json .NetworkSettings.Networks}}`). It
      runs a one-shot container whose program exits 7 and one whose command the image lacks.
      The table has no measured row for the second `network connect`: add it through
      `/opsx:update`, and stop if `inspect` does not name the network. Verify that every row matches the
      table "Facts measured for this design" of `design.md` on macOS and, in CI, on Linux. A
      row that differs stops the group: correct D1 through `/opsx:update` before group 2.
- [ ] 1.2 (FR3, FR4, M7, D2, D3) In the same spec measure a `docker run --rm` of an image name
      on a registry that refuses the connection (`localhost:1/none:x`), under a `DockerCli`
      with a ten-second deadline, and record the exit code. With the scripted docker and the
      environment entry `DOCKER_HOST` set for one real `docker` call, record the exit code and
      the words of `docker ps` and of `docker version --format '{{.Server.Version}}'` for the
      three unreachable cases of the table: a TCP port nobody listens on, a unix socket whose
      file is missing, and a unix socket whose file exists while nobody listens (the spec binds
      a socket in a temporary directory and closes it). Verify on both platforms that `version`
      exits non-zero in all three and that the run exits 125, and record the words of each
      case. If the run does not exit 125, correct D3 through `/opsx:update`. If `version` exits
      zero in a case, stop: D2 does not hold.
- [ ] 1.3 (FR5, M1, D6) Write a red spec `ST/SettlementListingFailureRuntimeSpec.groovy` on
      real docker with one refused command. Case one: a kept box of an earlier owner exists and
      the first listing of `KeptBoxes.find` is refused; the spec asserts that
      `ContainerEnvironments.salvageKept` fails and the box is still there. Case two: a box
      stamped with the present owner exists and the second listing (the excepted tenure) is
      refused; the spec asserts that the box is neither stopped nor removed. Verify that both
      fail today for the reasons of `proposal.md`. Then grep the callers of
      `salvageLeftovers`, `releaseLeftovers` and `disposeExistingEnvironment` and state in the
      report whether any creates a box before the settlement lists. If none does, the report
      says that case two is a fault of the component that no path reaches, and the task still
      keeps its spec.
- [ ] 1.4 (FR7, M1, D7) Write a red spec `ST/SweepBoxUnitRuntimeSpec.groovy` on real docker,
      in the form of `BoxInventoryRuntimeSpec`. It creates two verification boxes of one task
      key in one project, both with a running container: one stamped with a dead owner, one
      with a held tenure. It runs one sweep pass with a tiny minimum age and asserts that every
      object of the stale box is gone, although its container ran, and that every object of the
      live box is still there. A second feature does the same for an aged kept round box
      beside a running round box of the same task. Verify that both fail today because the live
      box is removed.
- [ ] 1.5 (FR7, M1, D7) In the same spec add the feature "two projects with one task key": two
      project identities, one box each under the same task key, the box of project A unowned.
      Project A's sweep runs. The spec asserts that every object of project B's box is still
      there. Verify that it fails today.
- [ ] 1.6 (FR3, Q2, D2, D3) Write `BT/app/RuntimeOutagePathsSpec.groovy` over the scripted
      docker, whose stand-in prints the words of one unreachable case of task 1.2 and exits 1
      from a chosen command on. Run it with the wording of the missing socket file and with
      the wording of the socket file nobody listens on. For an outage at the self-check of a
      first box, at the start of a guard, at a harvest inside a round and at the settlement of
      a resume, record what the run ends as today under each wording: the exception type that
      reaches `ClaimedRunFailureDispatch` and the arm it takes. Record also what `serve` does
      today when the git version probe's `docker run` exits 125 while `docker version` answers:
      which condition opens. Verify that the report holds the nine results. The last one is the
      "before" of D3 and of Q2 of `proposal.md`.
- [ ] 1.7 (FR4, D3) Write red features in `ST/BoxGitFloorSpec.groovy` over the scripted docker:
      a probe killed on its deadline, and a probe that exits with docker's own failure code.
      Each asserts that no `BoxGitVersionRefusedException` is raised. Verify that both fail
      today.
- [ ] 1.8 (FR6, D5) Write a red feature in `ST/SandboxLifecycleSuffixedKeySpec.groovy`: a round
      box of a task whose key ends in `-v`, stamped with a held tenure. It asserts that the
      sweep's verdict is "owned by tenure" under the task's own key. Verify that it fails
      today because the object is judged under the key without the ending.

- [ ] 1.9 (FR5, FR6, M1, D6) Write a red spec `ST/SettlementSharedKeyRuntimeSpec.groovy` on
      real docker. It creates the verification box of a task `T` (environment key `T-v`) with
      a running container, stamped with another owner, and then settles the kept boxes of a
      task `T-v` in the same project through `ContainerEnvironments.releaseKept`. It asserts
      that every object of the verification box is still there and still running. Verify that
      it fails today because the box is stopped and removed. If it passes, the consequence is
      refuted: record the measurement, and drop rule 2 of D6 for stamped boxes through
      `/opsx:update`.

- [ ] 1.10 (FR14, FR16, M8, D14, D16) Measure on real docker what a round does today when its
      box goes away under it. Write `BT/app/LostRoundContainerE2ESpec.groovy` in the form of
      `ContainerModePipelineE2ESpec`, with the stand-in agent of the project. Its agent makes
      one commit in the box and then waits. The spec kills the container and the guard of the
      round's box with `docker kill` and lets the agent's `docker exec` end. Record in the
      report: the result of the round with its reason, the escalation of the task, the attempt
      counter, the state of the container, the guard and the volume after the run, and whether
      the commit is on the task branch after the run and after a resume. Then add two red
      features. The first asserts that the round completes in a second box, that the task is
      not escalated and that the commit is on the branch once. The second kills the second box
      too and asserts a cannot-execute escalation after two tries. Verify that both fail today
      because the task escalates after one try. If the lost round does not end with the
      reason `environment`, stop: correct D14 through `/opsx:update` before group 9.
- [ ] 1.11 (FR14, FR15, FR16, D14 to D16) Measure on real docker what a round does today when
      the daemon stops answering under it. In the same spec use a `DockerCli` that runs the
      real binary against a dead unix socket from a chosen command on, and kill the box's
      container at that moment so that the agent's exec ends. Take four moments: the creation
      of the box of a second round, the request of a round, the harvest of the closing
      snapshot, and the stop of the box after the snapshot was registered. Record for each
      which exception or which result with which reason reaches `ProgramStageExecutor` and
      the engine, what the run ends as, and what is left on the branch and in docker. Run
      `BT/app/SandboxRoundOutageSpec.groovy` as the same measurement over the scripted docker
      and record where the two differ. Verify that the report holds the four results and
      says whether a failure after the registration of the closing snapshot exists. If one
      does, correct D16 through `/opsx:update`.

## 2. One answer of docker (FR1, FR2, FR3, NFR-P1, NFR-O1, NFR-O2, D1, D2, D12)

- [ ] 2.1 (D13) Re-read every file the single-owner table of D13 names, in the working copy as
      `fix-torn-pair-read` and `answer-git-questions-once` left it. Verify that the consumer
      lists of D13, the caller lists of D2, D4, D5 and D7, the scan count of D11 and the
      locations D14 to D16 name in `bootstrap`, `adapters/agent` and `domain` match the code,
      and correct `design.md` through `/opsx:update` where they do not.
- [ ] 2.2 (D12) Add `ranToOwnExit()` to `subprocess/…/Termination.java` and call it from
      `gitobjects/…/GitQuestion.java` (`answer`) in place of its comparison with `EXITED`.
      Verify with the specs of `GitQuestion` and a feature in the spec of `Termination`.
- [ ] 2.3 (FR1, D1) Add `SD/DockerAnswer.java` and `SD/DockerQuestions.java` with the listing
      kind and the action kind. Write `ST/DockerQuestionsSpec.groovy` over the scripted docker:
      a delivered listing is a value, an empty one included; a refused listing is `Refused`; a
      listing cut off on its deadline or interrupted is `Refused` with that ending; a listing
      whose capture was cut (`CutCaptureException` from the capture runner) is `Refused` with
      the ending `EXITED`, the exit code 0 and the cut notice in its words, and `valueOr`
      throws for it with that exception as the cause. Cover `valueOr` and `presentOr` for
      `Absent` (an empty `Optional`, `false`). Mark the scenarios "A command that was cut off
      is refused", "A command whose capture was cut is refused" and "A command that succeeded
      costs no further docker process", the last by counting the stand-in's calls.
- [ ] 2.4 (FR1, D1) Add the read, creation, removal, attachment and one-shot kinds to
      `DockerQuestions`, each with its follow-up question: the listing by name, and for the
      attachment the read of the container's networks. Verify in `DockerQuestionsSpec` and, for the
      follow-up against real docker, in `DockerFactsRuntimeSpec`. Mark "A delivered listing
      that does not name the object is no such object" and "A failed command about an object
      docker still lists is refused".
- [ ] 2.5 (FR3, NFR-O2, D2) Add `SD/RuntimeOutage.java` and the package-private
      `DockerLaunchFailure`. `DockerQuestions` answers `Unavailable` as D2 states, with
      `docker version` asked only after a failure that no delivered listing followed.
      `DockerAnswer.valueOr` and `presentOr` throw the port's type for `Unavailable`. Verify in
      `DockerQuestionsSpec` with the words of the three unreachable cases of task 1.2, with a
      `version` that is interrupted, and with a binary that cannot be launched. Mark "An
      outage is told whatever docker printed".
- [ ] 2.6 (FR2, D1) Move `SD/SandboxLifecycleObjectReader.java`, `SD/BoxReading.java` and the
      listings of `SD/DockerBoxInventory.java` onto `DockerQuestions`. Consumers and old way:
      `containerTiming` and `createdAt` return the answer; `SandboxLifecycleDecision.skipUnreadable`
      loses its second question `stillExists`. Verify with `SandboxLifecycleObjectReaderSpec`,
      `SandboxLifecycleUnreadableObjectSpec` and the inventory specs, changed with their
      requirement. Mark "A container whose state could not be read is not a remnant" and "A
      refused listing is not an unreachable runtime".
- [ ] 2.7 (FR2, D1) Move `SD/EgressGuard.java`, `SD/ContainerMaterializer.java` and
      `SD/EnvironmentSelfCheck.java` (the two `inspect` reads) onto `DockerQuestions`. The
      `network connect` of `SD/EgressGuard.java:267-268` asks through the attachment kind.
      Verify with their specs, with one feature for a second `network connect` that docker
      refuses while the container's networks name the bridge, and one where they do not. Mark
      "A guard whose state could not be read is not a missing guard"
      and "A network that could not be inspected is not an open network". Sweep:
      `grep -rn "already exists" sandbox/docker/src/main` prints nothing.
- [ ] 2.8 (FR2, UX3, D1) Move `SD/ImageFacts.java`, `SD/DockerImageContractInspection.java`,
      `SD/DockerImageReadiness.java` and `B/doctor/GuardImageDoctorCheck.java` onto the answer.
      Verify with their specs. Mark "An image that could not be inspected is not an absent
      image".
- [ ] 2.9 (FR2, NFR-R1, D1) Move `SD/ContainerEnvironmentKeeper.java`,
      `SD/SandboxLifecycleActions.java`, `SD/SalvageHelper.java`, `SD/SalvageHelpers.java`,
      `SD/GuardRecords.java`, `SD/ProbeRecordReadBack.java`, `SD/OomAnnotatedExecHandle.java`
      and `SD/DockerRuntimeDiskProbe.java` onto the answer. `GuardLogFailure.Unreachable`
      carries docker's words. Verify with their specs. Mark "A best-effort stop that was
      refused removes nothing".
- [ ] 2.10 (FR3, UX1, M3, M4, D2) Delete `SD/DockerUnavailableException.java` and every
      translation named in the table of D2. `AG/EnvironmentSalvage.java` and
      `AG/HarvestFailedException.java` name the port's type. Verify that the red results of
      task 1.6 for the self-check, the guard start and the settlement are now the
      container-runtime precondition. Mark "An outage at the self-check of a first box returns
      the task", "An outage at the start of a guard is the same failure" and "An outage during
      the settlement of kept boxes is the same failure". Sweep: the three greps of M3 that
      concern the type and the marker, and the grep of M4. The harvest part of M3 is done in
      task 8.1.

## 3. The git floor and the runtime probe (FR4, FR11, UX2, D3)

- [ ] 3.1 (FR4, UX2, D3) `SD/BoxGitFloor.java` reads the one-shot answer as D3 states:
      `Refused` is a `DockerCommandFailedException`, and only `Unavailable` is the failure of
      `RuntimeOutage`. Verify that the features of task 1.7 are green, that a probe refused
      while `docker version` answers raises no `ContainerRuntimeUnavailableException`, that
      the last result of task 1.6 is now a failed docker command with no condition opened, and
      that `BoxGitFloorSpec` still refuses an image below the floor, one that prints no
      version and one whose git cannot be executed. Mark the four scenarios of "A probe docker
      could not run does not judge the image".
- [ ] 3.2 (FR11, D3) `SD/DockerRuntimeProbe.java` takes the installation's docker command
      timeout, and `bootstrap/…/adapter/sandbox/SandboxBindingConfiguration.java` passes it.
      Verify in `DockerRuntimeProbeSpec` with a stand-in that never answers and a deadline of
      one second. Mark "A shortened deadline bounds the runtime probe".

## 4. The names and the stamp of a box (FR6, NFR-R2, NFR-S1, NFR-S3, UX4, D4, D5)

- [ ] 4.1 (FR6, D4) Add `SD/BoxObject.java` and give `SD/BoxName.java` `objectName`, `objects`,
      `parse` and `minted`. Delete `SD/BoxObjectName.java` and the name functions and prefix
      constants of `SD/FactoryDockerLabels.java`. Consumers, each visited: the files D4 names.
      Verify with `BoxNameSpec` and `KeptBoxesSpec`, changed with their requirement. Sweep:
      `grep -rn "BoxObjectName\|_PREFIX\|containerName(\|guardName(\|volumeName(\|networkName("
      sandbox/docker/src/main` hits `BoxName` and `BoxObject` only.
- [ ] 4.2 (FR6, NFR-S1, UX4, D5) Add the task key to `SD/BoxStamp.java` with `labels()` and
      `filter(...)`. Every creation command takes its labels from `labels()`:
      `SD/DockerCommands.java`, `SD/GuardCommands.java`, `SD/SalvageHelperCommands.java`,
      `SD/DockerSeedCloneCommand.java`, `SD/BoxGitFloor.java`, `SD/DockerRuntimeDiskProbe.java`.
      Verify with a feature in `BT/app/LabelStampIdentitySpec.groovy` on real docker that every
      object of a new box carries `com.github.oinsio.gnomish.task-key` with the sanitized task
      key. The markers of the modified scenarios "No secret material in labels" and "Every
      object of a box carries the same stamp" stay on the tests that hold them, and those
      tests assert the new label.
- [ ] 4.3 (FR6, NFR-R2, NFR-S3, D5) Add `BoxStamp.read` and `SD/StampReading.java`, with the
      fallback for an object without the task key label, `taskKeyStamped()`, and the one
      label-safe pattern. A stamp with any label missing is read without a failure: cover in
      `ST/StampReadingSpec.groovy` the four labels of the released version (no role, no owner).
      Replace `SD/SandboxLifecycleClassification.java` and delete `SD/ObjectRoleClassifier.java`
      and `SD/ObjectOwnershipClassifier.java`. Consumers, each visited: `SD/KeptBoxes.java`,
      `SD/BoxGrouping.java`, `SD/SandboxLifecycleSweep.java`, `SD/SandboxLifecycleDecision.java`,
      `SD/SweepVerdictEmitter.java`, `SD/SweptGuardRead.java`, `SD/DockerBoxInventory.java`,
      `SD/BoxReading.java`. Verify that the feature of task 1.8 is green, and in
      `ST/StampReadingSpec.groovy`. Mark the four scenarios of "The role and the task of an
      object are read from its stamp alone". Sweep: `grep -rn "baseTaskKey(\|BoxName.of("
      sandbox/docker/src/main` hits the codec's fallback only (M5).
- [ ] 4.4 (FR6, D5) Add the row of the new label to the table "What the sweep may judge" of
      `docs/adr/0021-one-box-per-attempt.md` and to the stamp's description in
      `docs/guides/operator-guide-sandbox.md`. Verify by reading both against `BoxStamp`.

## 5. The owner of a box and one listing (FR5, FR6, FR8, NFR-P3, NFR-R2, NFR-O1, UX5, UX6, D6)

- [ ] 5.1 (FR8, NFR-R2, D6) Add `A/sandboxlifecycle/BoxOwner.java` and
      `RunOwnership.presentOwner`. `A/sandboxlifecycle/StampedObject.java` and
      `A/sandboxlifecycle/SweepStamp.java` hold an `Optional<BoxOwner>`, empty for a stamp with
      no instance label, and `A/sandboxlifecycle/TenureOwnershipPass.java` reads it: no owner
      is "unstamped", as line 60 answers today. Verify with
      `AT/sandboxlifecycle/BoxOwnerSpec.groovy` and the specs of `TenureOwnershipPass`, with a
      feature for a stamp of the released version. Mark "An object without the instance label
      has no owner" on a feature of `ST` that reads such an object through the sweep and
      through the settlement.
- [ ] 5.2 (FR5, FR6, FR8, NFR-P3, D6) `SD/KeptBoxes.java` lists once for each object kind with
      labels and returns a `DockerAnswer` of boxes that carry their `StampReading`.
      `SD/KeptBoxSettlement.java` selects by the three rules of D6: a name that names a box,
      the task key and the role of the stamp (the role label alone for a stamp with no task
      key), then the `BoxOwner`. Delete `RunOwnership.boxesBefore`, `StampSelector.except` and
      the subtraction. `salvage`, `release` and `disposeAll` read the listing through
      `valueOr`. Verify that both cases of task 1.3 and the spec of task 1.9 are green, and
      with `KeptBoxesSpec` and `KeptBoxSettlementSpec`, changed with their requirement. Mark
      the three scenarios of "An undelivered listing of boxes is no list", the first three of
      "The owner of a box is one value" and the four of "A run takes only the round boxes of
      its own task". Sweep: `grep -rn "boxesBefore\|\.except(" sandbox/docker/src/main` prints
      nothing.
- [ ] 5.3 (FR8, D13) Write `BT/app/BoxOwnerIdentitySpec.groovy` on real docker: a box created
      under a held tenure is left by the settlement, and the sweep's verdict for it is "owned
      by tenure". Verify that it passes, and that it fails when `presentOwner` is made to
      return another epoch. The marker "The resume and the sweep agree on the present tenure"
      is on it.

- [ ] 5.4 (FR5, UX6, NFR-O1, D6) `KeptBoxSettlement.stopAll` switches over the answer of the
      listing: for `Refused` and for `Unavailable` it stops no box, writes one coded warning
      with the task key and docker's words, and returns. Add the `OperatorEvent` for it with
      the next free code, and describe the line in
      `docs/guides/operator-guide-sandbox.md`, beside the other coded warnings of a box.
      Verify with a feature in `KeptBoxSettlementSpec` for each of the two answers, and with
      `BT/app/ContainerRunTerminationKeepSpec.groovy` over the scripted docker: a park whose keep cannot list
      ends with the park's result, and `reconcileRemote` still runs. Mark the two scenarios of
      "A keep that cannot list its boxes does not change the run's outcome".

## 6. The unit of a removal and the one disposal (FR7, FR9, NFR-P2, NFR-R3, NFR-R4, D7, D8)

- [ ] 6.1 (FR9, D8) Rename `SD/ContainerEnvironmentDisposal.java` to `SD/BoxDisposal.java` and
      give it `dispose(BoxName, DisposalSteps)` behind the role interface `SD/BoxDisposer.java`.
      Add `SD/DisposalSteps.java` with its `Stop`, `SD/GuardRule.java`, the `SalvageStep` and
      the six factories of D8, `SD/DisposalReport.java`, and the members `Held` and `Kept` of
      `SD/Disposal.java`. What is left is read with a listing by the exact name of each of the
      four objects, and `KeptBoxes.remaining` is deleted. Add `GuardRecordRead.denialsOr`.
      Verify with `ST/BoxDisposalSpec.groovy` over the scripted docker, one feature for each
      row of the state table of `design.md` and one for each factory that asserts which docker
      commands ran and in which order, and with `ContainerEnvironmentDisposalSpec` and
      `DisposalAnswerSpec` moved onto the new owner.
- [ ] 6.2 (FR9, NFR-R4, D8) Move the callers onto `BoxDisposal`, each with its factory of
      `DisposalSteps`: `SD/ContainerTaskExecutionEnvironment.java` (`ownBox`),
      `SD/KeptBoxSettlement.java` (`resumed`, `released`) with `SD/KeptGuardDenials.java`
      (`afterCarrier`), `SD/BoxRemoval.java` (`operatorRemoval`), and
      `SD/SandboxLifecycleActions.java` (`swept`, still for every box of the key through
      `disposeEach` until task 6.3). Delete `KeptBox.dispose`, `KeptBox.guardDenials`,
      `KeptBox.stop`, `SweptGuardRead.beforeRemoval`, `SweptGuardRead.beforeOperatorRemoval`
      and the order of steps written in `KeptBoxSettlement.settle` and in `BoxRemoval.remove`.
      The read of a guard the sweep removes by its own name moves to the guard-read step of
      `BoxDisposal`, and `SD/SweptGuardRead.java` is deleted.
      `SandboxLifecycleGuardReadSpec` runs the real `BoxDisposal` over its recording docker,
      because the guard read of a swept box is a step of the disposal now. No caller gains or
      loses a step:
      verify against the table "What each caller does today" of D8, with a feature that a
      run's own disposal issues no `docker stop`. Mark "A run removes its verification box
      with no stop", "A box whose salvage did not settle stays, and its denials are handed
      over" and "A refused stop ends the operator's removal". Verify with `KeptBoxSettlementSpec`,
      `SandboxLifecycleGuardReadSpec`, the specs of `BoxRemoval`, `BT/app/BoxLifecycleKillPointSpec.groovy`
      and `BT/app/BoxLifecycleSalvageKillPointSpec.groovy`. Mark "The resume keeps a box until
      its denials have a carrier", "The sweep and the operator report and remove" and "A run's
      own box is removed with no second read". Update `BT/architecture/BoxDisposalOwnerSpec.groovy`
      and `BT/architecture/GuardLogReadOwnerSpec.groovy` to the new owner, and mark "One file
      removes the objects of a box" on the first.
- [ ] 6.3 (FR7, NFR-P2, M5, M6, D7) First confirm with
      `grep -rn "TaskEnvironmentDisposal" --include='*.java' .` that no production code calls
      the port method on the container disposal, and stop with a report if one does. Then the
      sweep removes the box of the judged object: delete `SD/KeyDisposal.java`,
      `disposeEach`, the port method `dispose(String)` and the key form of
      `SD/StampSelector.java`.
      `SD/SandboxLifecycleActions.java`, `SD/SandboxLifecycleDecision.java` and
      `SD/SandboxLifecycleSweep.java` take a `BoxDisposer`. The specs that mock `KeyDisposal`
      mock `BoxDisposer`: the bases `SandboxLifecycleSweepSpecBase` and
      `SandboxLifecycleDecisionSpecBase` with the spec files that extend them,
      `GoneDisposalResponse`, `ObjectStillThereSpec`, `TenureSweepOrderSpec` and
      `FakeDockerHost`. Verify
      that the specs of tasks 1.4 and 1.5 are green, and with `SandboxLifecycleSweepMatrixSpec`
      and `SandboxLifecycleFailedActionSpec`. Mark "The sweep removes a running box that holds
      no work as it is" on the spec of task 1.4. Mark the four scenarios of "A removal reaches one
      box", the fourth by counting the listings of the scripted docker (M6). The marker of the
      modified scenario "A sweep that finds no box of a key reports no disposal" moves to a
      feature whose object carries a box's role and a name that names no box. Sweep: the grep
      of M5 prints nothing, and `grep -rn "new StampSelector(" sandbox/docker/src/main` shows
      no call with a null project outside `everyFactoryObject`.

## 7. The fate of kept denials (FR10, D9)

- [ ] 7.1 (FR10, D9) Add `A/KeptDenialsFate.java` and write `AT/KeptDenialsFateSpec.groovy`
      with one feature for each fate: no pending verification, a verifiable one that the
      caller resumes, a verifiable one that the caller does not resume, and one that is not
      verifiable. Verify that it passes with no docker and no git.
- [ ] 7.2 (FR10, D9) `B/KeptGuardDenialsStep.java` asks `KeptDenialsFate` and keeps the write,
      the push, the coded line and the handle. Verify with its spec, unchanged in what it
      asserts, and add to `BT/architecture/KeptBoxSettlementBoundarySpec.groovy` the scan
      that `bootstrap` names no `RoundClose` in the file that settles kept denials. Mark "The
      fate of kept denials is decided outside the composition root".

## 8. The harvest transport and the gates (FR12, FR13, G5, D10, D11)

- [ ] 8.1 (FR12, M3, D10) Add `SD/HarvestTransport.java`, built by `SD/DockerCommands.java`.
      `SD/BoxGitLink.java` and `AG/ContainerHarvestFetch.java` take it, and
      `ContainerHarvestFetch.classify` loses its docker arm.
      `SD/ContainerTaskExecutionEnvironment.java` (`harvest`) and `SD/SalvageHelper.java` ask
      `DockerQuestions` after a failed harvest. Verify with the specs of `ContainerHarvestFetch`,
      with a container E2E spec that harvests (`BT/app/ContainerModePipelineE2ESpec.groovy`),
      and that the harvest result of task 1.6 is now the container-runtime failure. Mark "A
      harvest fetches through the transport it was handed" and "An outage during a harvest is
      reported by the sandbox". Sweep: `grep -rn "docker" adapters/git/src/main` shows no
      command and no type of the package `sandbox.environment` that starts with `Docker`.
- [ ] 8.2 (FR13, M2, D11) Move the inline commands of `SD/BoxGitFloor.java`,
      `SD/DockerRuntimeDiskProbe.java`, `SD/DockerRuntimeProbe.java`, `SD/SalvageHelper.java`
      and `SD/SandboxLifecycleActions.java` into the command builders. Write
      `BT/architecture/DockerAnswerBoundarySpec.groovy` with the two lists of D11, the scan of
      `adapters/git`, the scans of M3 and M4, the scan that only `BoxStamp` reads the label
      name constants, and a seeded intruder for each. Verify that it passes, and that it fails
      for each intruder. Mark the three scenarios of "The readers of a docker exit code are
      listed", "The advice for an unreachable runtime is written once" and "The git adapter
      spells no docker command".

## 9. The repeat of a lost round (FR14, FR15, FR16, NFR-P4, NFR-R5, NFR-R6, NFR-O3, NFR-C1, UX7, UX8, D14 to D16)

This group starts from the reports of tasks 1.10 and 1.11. It runs after groups 2 and 6,
because it asks the runtime through `DockerQuestions` and settles a box through `BoxDisposal`.

- [ ] 9.1 (FR14, D14) Add `AA/RoundStart.java` and `ProgramStageExecutor.start(Request)`: one
      try that answers the contract result before the mapping and the denials of the round's
      environment. The try catches `ContainerRuntimeUnavailableException` at the open of the
      round and in its mechanics up to the registration of the closing snapshot, discards
      the round and answers `failed/infrastructure` with the reason `environment`. Every
      other throw keeps no reason. Verify with the specs of `ProgramStageExecutor` and with
      `ExecutorRoundGuardProbeSpec`. Mark "A stage round that went pending is not started
      again" and "A stage round that failed for another reason is issued once".
- [ ] 9.2 (FR14, NFR-R5, NFR-O3, NFR-C1, UX8, D14) Add `B/IssuedRound.java` and
      `InfrastructureRetry.issueRound`, with one repeat for the reason `environment`.
      `B/ExecutorDispatch.java` (`execute`) hands the try to the owner and maps the result
      once through `ProgramResultMapping.toEngine` with the usage of the earlier try, and
      `B/ExecutorAdapterSelector.java` hands it the run's one owner. Consumers and old way:
      `ExecutorDispatch.execute` no longer calls `ProgramStageExecutor.execute`; grep the
      other callers of that method, and delete it when none is left but specs. Update
      `BT/architecture/ExecutorReissueOwnerSpec.groovy` with the new caller. Verify with the
      specs of `InfrastructureRetry` and with `BT/app/SandboxRoundOutageSpec.groovy`, changed
      with its requirement. Mark "A second environment failure of the round escalates", "A
      later round of the same run has its own repeat", "A repeated round writes one operator
      line", "Usage of the lost try is kept" and "A daemon that dies again under the repeat
      escalates the task". The markers of the modified scenarios "Docker daemon dies
      mid-task" and "Guard crash burns no attempt" stay on the tests that hold them, and
      those tests assert the repeat. Remove the marker of the dropped scenario "A stage
      round is not retried". Sweep: `grep -rn "\.issue()\|\.start()" bootstrap/src/main`
      shows `InfrastructureRetry` as the only caller of a try.
- [ ] 9.3 (FR15, NFR-P4, NFR-R5, UX7, D15) Add `B/RuntimeReturn.java`, bound for a
      container run to the question of D2 through `SD/ContainerEnvironments.java` and for a
      host run to one that always returns. `InfrastructureRetry` asks it before every try it
      issues again, in `issue` and in `issueRound`, every 10 s for at most five minutes. Add
      `A/port/run/RuntimeOutageRefusal.java`, a `RunEndingRefusal`, and its arm in
      `A/OperatorPreconditionRefusals.java`; update the list of
      `BT/architecture/OperatorPreconditionOwnerSpec.groovy`. Verify with the specs of
      `InfrastructureRetry` over a scripted clock and sleeper, with
      `BT/app/RuntimeOutagePathsSpec.groovy` for the exit code 8 of `take` and `run`, and
      with a `serve` spec over the scripted docker for the condition. Mark the five scenarios
      of "The runtime answers before a request is issued again" and "A daemon that stays
      down mid-task returns the task". The markers of the modified requirement "A request is
      retried only for an environment failure" stay where they are.
- [ ] 9.4 (FR16, NFR-R6, D16) Add `A/port/run/LostRoundSettlement.java`,
      `ContainerLeftovers.settleLost`, `KeptBoxSettlement.lost` and the entry of
      `SD/ContainerEnvironments.java` that takes the one box by its name. The steps are
      `DisposalSteps.resumed`, and the denials go through `B/KeptGuardDenialsStep.java`.
      `IssuedRound.settleLost` answers settled, not settled, or the runtime's outage. Add
      the scan to `BT/architecture/BoxDisposalOwnerSpec.groovy` that `settleLost` is called
      from `InfrastructureRetry` alone. Verify with `KeptBoxSettlementSpec` and with a spec
      of `ContainerLeftovers` over the scripted docker, one feature for each of the three
      answers. Mark "A lost box whose work cannot be salvaged stops the repeat", "The
      denials of the lost box are recorded once" and "A round lost after its closing
      snapshot is not run again".
- [ ] 9.5 (FR14, FR15, FR16, M8, D14 to D16) Verify that the two red features of task 1.10
      are green on real docker. Add a feature with the `DockerCli` of task 1.11 that stops
      answering when the box of a second round would be created and answers again later.
      Mark "A round whose box died is completed in a second box", "A round whose box could
      not be created during an outage is issued once more", "Commits harvested before the
      loss are not made again" and "Work the lost box still held is carried into the
      repeat".
- [ ] 9.6 (NFR-R6, D16) Write `BT/app/LostRoundKillPointSpec.groovy` in the form of
      `BoxLifecycleKillPointSpec`: a kill before the settlement of the lost box, a kill
      between the landed salvage commit and the removal of the box, and a kill between the
      removal and the repeat. Each asserts that the next resume finds the work of the lost
      box on the branch once and each denial recorded once. Verify that the three pass.

## 10. Documents and the final gate (D12)

- [ ] 10.1 (FR1, FR6, FR8, FR9, FR14) Add to `docs/glossary.md`, in the contexts Sandbox and Sandbox
      lifecycle: **Docker answer**, **Box name**, **Box owner**, **Box disposal**, **Disposal
      steps**, **Guard rule**, **Task key** (of a stamp) and **Lost round**. Update **Box
      stamp** (the task key, the codec), **Run ownership** (the present owner), **Remnant**
      (the disposal's answer), **Retry** (a stage round is issued again once, and the runtime
      is asked before every repeat) and **Infrastructure reason** (`environment` also names
      a runtime that was unreachable inside a stage round). Give
      **Box disposal** the *Legacy:* name `ContainerEnvironmentDisposal` only if a holder is
      left. Verify that each entry names its type and that no entry uses a banned synonym.
- [ ] 10.2 (D12) In `SD/DockerResult.java` add to the `Kept in sync with` comment the sentence
      that the reading of an answer is outside the pair, as the comment of `GitCommandResult`
      says since `answer-git-questions-once`. Verify with
      `grep -rn "Kept in sync with" sandbox/docker/src/main adapters/git/src/main` that both
      ends still carry the marker.
- [ ] 10.3 (D12) In `docs/sync-pair-registry.md` read the case list of
      `test-fixtures/src/main/resources/stand-in/steps/executor-run.sh` against
      `B/conformance/KitCase.java` and correct the number of conformance case names in the row
      of that pair. Verify with `KitCaseScriptIdentitySpec`, which the row names.
- [ ] 10.4 (UX1, UX2, UX3, UX5, UX7, UX8) Update `docs/guides/operator-guide-sandbox.md` and
      `docs/guides/operator-guide-serve.md` where they describe the container-runtime
      condition, the box-git-floor condition and `gnomish boxes`: one sentence for an
      unreachable runtime, the probe that could not run, a refused listing, and a resume that
      could not list its boxes. Describe the repeat of a lost round: what the operator reads
      when a round is issued again, the five minutes a slot waits for docker, the exit with 8
      and the open condition when docker stays down, and the escalation "after 2 tries".
      Verify by reading each changed passage against a spec named in groups 2, 3, 5 and 9.
- [ ] 10.5 (M1 to M8) Run the root `./gradlew check` and `scripts/check-spec-contract.sh` once.
      Verify that both are green on macOS and in CI on Linux, that the red specs of
      group 1 are green, and that the report lists M2 to M6 and M8 with the grep, the count
      or the spec of each.

## Operator follow-up

No file under `.claude/` or `.gnomish/` needs an edit for this change.

One measurement only an operator can make, because a spec cannot restart the daemon: restart
Docker Desktop on macOS and `dockerd` on Linux once, and note how long `docker version` fails.
Compare it with the five minutes of design D15. A restart that takes longer is a reason to
raise the bound through `/opsx:update`.
