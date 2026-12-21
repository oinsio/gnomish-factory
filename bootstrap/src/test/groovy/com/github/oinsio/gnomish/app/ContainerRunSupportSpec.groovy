package com.github.oinsio.gnomish.app

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.FactoryProperties
import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.adapter.git.EnvironmentSalvage
import com.github.oinsio.gnomish.adapter.git.FixtureGitConfig
import com.github.oinsio.gnomish.adapter.git.GitProcessRunner
import com.github.oinsio.gnomish.adapter.git.PushBestEffortAttemptPersistence
import com.github.oinsio.gnomish.adapter.git.RegisteredBranchFixture
import com.github.oinsio.gnomish.adapter.git.ServiceCommitMessages
import com.github.oinsio.gnomish.adapter.git.TaskStart
import com.github.oinsio.gnomish.adapter.git.state.StateJsonMapper
import com.github.oinsio.gnomish.adapter.git.state.TaskJsonMapper
import com.github.oinsio.gnomish.adapter.git.state.TaskStateJson
import com.github.oinsio.gnomish.adapter.scm.actions.GithubActionsExecutor
import com.github.oinsio.gnomish.adapter.scm.status.ScmStatusExecutor
import com.github.oinsio.gnomish.app.port.agent.AnswerFileReading
import com.github.oinsio.gnomish.app.port.agent.RoundClose
import com.github.oinsio.gnomish.app.port.git.PendingVerification
import com.github.oinsio.gnomish.app.port.git.RevocationLeftovers
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.app.serve.SandboxLifecyclePass
import com.github.oinsio.gnomish.app.workspace.RecordedAttemptCommitWorkspace
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.Denial
import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.sandbox.AdapterBinding
import com.github.oinsio.gnomish.sandbox.BindingNames
import com.github.oinsio.gnomish.sandbox.CapabilityPassport
import com.github.oinsio.gnomish.sandbox.ExecCommand
import com.github.oinsio.gnomish.sandbox.SandboxProperties
import com.github.oinsio.gnomish.sandbox.StderrPolicy
import com.github.oinsio.gnomish.sandbox.environment.DockerCommands
import com.github.oinsio.gnomish.sandbox.environment.OwnershipMode
import com.github.oinsio.gnomish.sandbox.environment.ScriptedSandboxDocker
import com.github.oinsio.gnomish.sandbox.environment.StampFixture
import com.github.oinsio.gnomish.testfixtures.TestLaws
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.testfixtures.standin.StandIn
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR5, FR6, FR21, FR25, D19 of add-sandbox-core: the per-run container support bundle's terminal
 * and lifecycle operations, daemon-free over a scripted fake docker CLI — the aborted boundary
 * records on the branch and pushes best-effort, keep semantics stop (not remove) the round box, {@code --discard-work} disposal tears down the round
 * key's objects, and a disappeared branch is reported honestly.
 */
class ContainerRunSupportSpec extends Specification implements BareGitRepoFixture, AppAssemblyFixture, RegisteredBranchFixture {

    static final String KEY = 't-1'

    @TempDir
    Path tempDir

    def docker = new ScriptedSandboxDocker()
    def sandbox = new SandboxProperties('gnomish/img', null, null, null, [], false, null, null, null, null, null, null)
    Path cloneDir
    Path origin

    def setup() {
        cloneDir = initWorkingRepo(tempDir, 'clone')
        Files.writeString(cloneDir.resolve('a.txt'), 'seed\n')
        commitAll(cloneDir)
        origin = initBareRepo(tempDir, 'origin.git')
        addRemote(cloneDir, 'origin', origin.toString())
    }

    private static StageDefinition stage() {
        new StageDefinition(
                'build', 'purpose', [], [],
                new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'model-x', [:]),
                'instructions.md', [],
                new AutonomyLimits(3), AdvancementMode.AUTO)
    }

    /**
     * The bundle over the scripted docker, its round environments built with the production
     * restoration supplier — the read of this task's branch tip that {@code
     * ContainerRunSupportFactory.create} wires (FR17, design D11 of make-checkpoint-gate-durable).
     */
    private ContainerRunSupport support(String taskId = 'T-1', String key = KEY) {
        def runner = new GitProcessRunner()
        def environments = docker.environments(
                key, cloneDir, sandbox, tempDir.resolve('guard'), StampFixture.manual('test-project'),
                ContainerTipReader.recordedDenials(runner, cloneDir, taskId))
        new ContainerRunSupport(
                runner, cloneDir, taskId,
                environments, SandboxLifecyclePass.NONE, ClaimEpochSource.NONE)
    }

    private void createTask(ContainerRunSupport support, String taskId = 'T-1') {
        support.taskRepository().createTask(new TaskContext(taskId, UntrustedText.tracker('title'), UntrustedText.tracker('body'), List.<Decision> of()), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('build'))
    }

    // D19: the aborted boundary commits the outcome on the branch tip and pushes it best-effort.
    def "recordAborted records the outcome on the branch and pushes it to origin"() {
        given:
        def support = support()
        createTask(support)

        when:
        support.recordAborted(new TaskOutcome.Aborted(
                        StartStates.at('build'), FinalContextFixture.ANY, new AttemptKey('T-1', 'build', 0), UntrustedText.subprocess('durability broke')))

        then: 'the branch tip carries the aborted outcome'
        gitOutput(cloneDir, 'show', 'gnomish/T-1:.gnomish-task/task.json').contains('"aborted"')

        and: 'the best-effort push delivered exactly that tip to origin'
        gitOutput(origin, 'rev-parse', 'refs/heads/gnomish/T-1') == gitOutput(cloneDir, 'rev-parse', 'gnomish/T-1')
    }

    /**
     * Installs a pre-receive hook on the bare origin that rejects the FIRST push it sees and
     * accepts every one after it — so a terminal boundary's own recording push fails and only the
     * touchpoint reconciliation behind it can deliver the tip.
     */
    private void rejectFirstPush() {
        StandIn.link(Files.createDirectories(origin.resolve('hooks')).resolve('pre-receive'), 'hook-reject-once')
    }

    // FR3 of fix-lifecycle-push: the terminal boundary closes with the touchpoint reconciliation,
    // the level safety net behind the outcome's own recording push. With that push rejected, the
    // reconciliation is the only thing that can still get the aborted tip onto origin.
    def "the aborted terminal boundary reconciles origin when the recording push failed"() {
        given:
        def support = support()
        createTask(support)
        rejectFirstPush()

        when: 'the whole boundary runs, as both drives run it: record, then keep the box stopped'
        support.recordAborted(new TaskOutcome.Aborted(
                        StartStates.at('build'), FinalContextFixture.ANY, new AttemptKey('T-1', 'build', 0), UntrustedText.subprocess('durability broke')))
        support.keepStopped()

        then: 'origin still ends at the local tip — delivered by the reconciliation, not the push'
        gitOutput(origin, 'rev-parse', 'refs/heads/gnomish/T-1') == gitOutput(cloneDir, 'rev-parse', 'gnomish/T-1')
    }

    // FR3 of fix-lifecycle-push: a container park (Escalated/Paused) records no lifecycle commit of
    // its own, so it has NO recording push behind it — the keep boundary's reconciliation is the
    // only thing that can still deliver the tip the human is about to be pointed at.
    def "the park terminal boundary reconciles origin with no recording push of its own behind it"() {
        given: 'a task branch created while the clone had no origin, so origin has never seen it'
        // The branch's own first push is load-bearing now (FR7 of harden-task-branch-contract) and
        // would retry until it landed, so the way to reach the park boundary with an undelivered
        // branch is a clone that had nowhere to push it in the first place.
        def support = support()
        FixtureGitConfig.removeRemote(cloneDir, 'origin')
        createTask(support)
        addRemote(cloneDir, 'origin', origin.toString())
        assert gitOutput(cloneDir, 'ls-remote', 'origin', 'refs/heads/gnomish/T-1').isEmpty()

        when: 'the run parks: no outcome is recorded in container mode, the box is just kept stopped'
        support.keepStopped()

        then: 'the branch tip reached origin through the terminal-boundary reconciliation'
        gitOutput(origin, 'rev-parse', 'refs/heads/gnomish/T-1') == gitOutput(cloneDir, 'rev-parse', 'gnomish/T-1')
    }

    // FR13 of tighten-spec-contract (design D13): the resume salvage is followed by the closing
    //     push. With nothing to salvage, no commit is registered, and the branch and the register
    //     go to origin exactly as the clone holds them — so a STARTED origin never saw arrives,
    //     register and branch together. Red with the push after salvageLeftovers removed.
    def "FR13: a container resume's salvage pushes the branch and its register as the clone holds them"() {
        given: 'a task created while the clone had no origin, so origin has seen neither ref'
        def support = support()
        FixtureGitConfig.removeRemote(cloneDir, 'origin')
        createTask(support)
        addRemote(cloneDir, 'origin', origin.toString())
        def started = gitOutput(cloneDir, 'rev-parse', 'gnomish/T-1')
        assert gitOutput(cloneDir, 'rev-parse', 'refs/gnomish-factory/T-1') == started

        when: 'the resume settles the boxes an earlier tenure left: none here, so nothing to salvage'
        support.salvageLeftovers('T-1')

        then: 'nothing new was registered, and origin received branch and register together'
        gitOutput(cloneDir, 'rev-parse', 'refs/gnomish-factory/T-1') == started
        gitOutput(origin, 'rev-parse', 'refs/heads/gnomish/T-1') == started
        gitOutput(origin, 'rev-parse', 'refs/gnomish-factory/T-1') == started
    }

    // FR3 of fix-lifecycle-push: the same safety net on the Completed boundary.
    def "completeAndDispose's terminal boundary reconciles origin when the recording push failed"() {
        given:
        def support = support()
        createTask(support)
        rejectFirstPush()

        when:
        support.completeAndDispose(new TaskOutcome.Completed(StartStates.at('build'), FinalContextFixture.ANY))

        then: 'the cleanup tip reached origin through the reconciliation'
        gitOutput(origin, 'rev-parse', 'refs/heads/gnomish/T-1') == gitOutput(cloneDir, 'rev-parse', 'gnomish/T-1')
    }

    // FR10, D12 of harden-task-branch-contract: the container park's durable intent and its
    // receipt, as two separate commits on the branch. The intent carries the pending marker so a
    // pickup that finds it knows the tracker write is still owed; the receipt clears it, so the same
    // pickup afterwards reads a settled park rather than an orphaned one.
    // Scenario: git/git-task-persistence / Park outcome and marker are one commit
    def "FR10: a container park records its intent with the pending marker, then receipts it"() {
        given:
        def support = support()
        createTask(support)

        when: 'the park\'s durable intent lands'
        support.recordPark(new TaskOutcome.Paused(StartStates.at('build'), FinalContextFixture.ANY, 'build'), TrackerWrite.OWED)

        then: 'the branch records the outcome and says the tracker write is still owed'
        def parked = support.readTaskJson()
        parked.outcome() != null
        parked.trackerWritePending()

        when: 'the tracker write lands and its receipt is recorded'
        support.confirmTerminalWrite()

        then: 'the same branch now reads as a settled park'
        !support.readTaskJson().trackerWritePending()
    }

    // FR3 of harden-task-branch-contract, the container half: a tip carrying no state.json at all —
    // a branch created before the STARTED commit carried one — has no recorded state to read back,
    // and resumes from the first stage instead of failing. The host twin is
    // HostResumeMechanics#readFinalState's NoSuchFileException arm.
    def "FR3: a tip carrying no state.json reads back the initial state of the first stage"() {
        given: 'the task branch, and its register, point at a commit predating the .gnomish-task/ envelope'
        def support = support()
        createTask(support)
        gitOutput(cloneDir, 'update-ref', 'refs/heads/gnomish/T-1', gitOutput(cloneDir, 'rev-parse', 'HEAD'))
        registerTip(cloneDir, 'T-1')

        expect:
        (support.readStateOrInitial(StartStates.declaring('build')).position() as Position.AtStage).name() == 'build'
    }

    // The other half of the same distinction: "no state.json recorded yet" is a legal branch shape
    // that degrades to the first stage, but "a state.json is recorded and will not read back" is a
    // fault. Absorbing it would silently rewind a task with recorded rounds to its first stage and
    // replay work the branch already holds. Mirrors the host twin
    // HostResumeMechanics#readFinalState, which rethrows everything but NoSuchFileException.
    def "an unreadable recorded state.json propagates instead of rewinding to the first stage"() {
        given: 'a task branch whose committed state.json is truncated'
        def support = support()
        createTask(support)
        commitStateJson('{ "position": ')

        when:
        support.readStateOrInitial(StartStates.declaring('build'))

        then:
        thrown(RuntimeException)
    }

    // FR13 of tighten-spec-contract: the record is the register, so it is the register's vanishing
    //     — with the branch — that leaves nothing to read.
    def "a branch that vanished mid-run is reported rather than read as an unstarted task"() {
        given:
        def support = support()
        createTask(support)
        gitOutput(cloneDir, 'update-ref', '-d', 'refs/heads/gnomish/T-1')
        gitOutput(cloneDir, 'update-ref', '-d', 'refs/gnomish-factory/T-1')

        when:
        support.readStateOrInitial(StartStates.declaring('build'))

        then:
        def ex = thrown(IllegalStateException)
        ex.message.contains('gnomish/T-1')
    }

    // FR17, NFR-R3 of model-task-run-aggregate (design D20): a kept box is never started again and
    //     no commit of a box enters the branch, so a factory commit may land while it is kept. The
    //     park lands its two commits and keeps the box; the return's lifecycle commit lands above
    //     them with the box still kept, guard included; only the settlement after that commit
    //     removes it. Driven over the real bare-objects writer and the ref, since the order is a
    //     property of the real branch a mocked repository could not show.
    def "FR17, D20: the return's commit lands while the kept box survives, and the settlement after it removes the box"() {
        given: 'a created task whose round box an earlier process kept'
        def support = support()
        createTask(support)
        docker.objects.plant(KEY, 'gnomish-box-t-1-old1', 'gnomish-guard-t-1-old1', 'gnomish-vol-t-1-old1', 'gnomish-net-t-1-old1')
        def beforePark = tipOfTaskBranch()

        when: 'the park lands its durable intent, then its receipt'
        support.recordPark(new TaskOutcome.Paused(StartStates.at('build'), FinalContextFixture.ANY, 'build'), TrackerWrite.OWED)
        support.confirmTerminalWrite()
        def afterPark = tipOfTaskBranch()

        and: 'the return lands its commit while the box is kept'
        support.taskRepository().apply('T-1', new RunCommand.ReturnWithoutReply())
        def afterReturn = tipOfTaskBranch()
        def keptAtTheWrite = docker.objects.of(KEY)

        then: 'the park record, then the return, each one commit'
        subjectsSince(beforePark) == [
            'gnomish: task resumed',
            'gnomish: task write-confirmed',
            'gnomish: task paused'
        ]
        afterReturn != afterPark

        and: 'the box was still kept when the return landed'
        keptAtTheWrite.containsAll([
            'gnomish-box-t-1-old1',
            'gnomish-guard-t-1-old1'
        ])

        when: 'the continuation settles the box after the commit'
        support.salvageLeftovers('T-1')

        then: 'no commit lands for a box that owes nothing, and the box is gone'
        tipOfTaskBranch() == afterReturn
        docker.objects.of(KEY).isEmpty()
    }

    // D20 of model-task-run-aggregate, the first premise: the box of a round that closed owes the
    //     branch nothing, because the round's closing commit took the box's HEAD (SalvageImport owes
    //     nothing when the branch contains it). So its salvage over a tip a return moved above that
    //     round lands no commit, and the box is disposed.
    def "D20 premise: a salvage over the kept box of a round that closed lands no commit and disposes the box"() {
        given: 'a round closed on the branch, its box kept with the HEAD that round closed on'
        def support = support()
        createTask(support)
        def parked = StartStates.at('build').recordQualityFailure(AttemptRecords.of(0,
                AttemptRecord.Result.QUALITY_FAILURE, Instant.parse('2026-08-19T09:00:00Z'), [], ExecutorUsage.none(), [],
                Stop.none()), ExecutorVersions.none())
        commitState(StateJsonMapper.toDto(parked))
        def roundClose = tipOfTaskBranch()
        docker.harvestedHead = { String branch -> roundClose }
        docker.objects.plant(KEY, 'gnomish-box-t-1-old1', 'gnomish-guard-t-1-old1', 'gnomish-vol-t-1-old1', 'gnomish-net-t-1-old1')

        and: 'the park of that round, and the return that consumed it, landed while the box was kept'
        support.recordPark(new TaskOutcome.Escalated(parked, FinalContextFixture.ANY, new EscalationReport.AttemptsExhausted(1)), TrackerWrite.NONE)
        support.taskRepository().apply('T-1', new RunCommand.ReturnWithoutReply())
        def resumed = tipOfTaskBranch()

        when:
        support.salvageLeftovers('T-1')

        then: 'the salvage ran over the box\'s volume'
        docker.starts.any {
            it.first() == 'exec' && it.contains(ServiceCommitMessages.salvage())
        }

        and: 'it landed no commit: the tip is still the resumed commit'
        tipOfTaskBranch() == resumed
        subjectsSince(roundClose).every {
            it != ServiceCommitMessages.salvage()
        }

        and: 'the box is disposed'
        docker.objects.of(KEY).isEmpty()
    }

    /** The task branch tip, as the fleet sees it. */
    private String tipOfTaskBranch() {
        gitOutput(cloneDir, 'rev-parse', 'gnomish/T-1').trim()
    }

    /** The commit subjects added to the task branch since {@code since}, newest first. */
    private List<String> subjectsSince(String since) {
        gitOutput(cloneDir, 'log', '--format=%s', "${since}..${tipOfTaskBranch()}").readLines()*.trim().findAll()
    }

    // FR6: keep semantics — the round box is stopped (never removed), keeping volume and network for
    // salvage and resume; a check's fresh box was released when its request ended (design D2 of
    // extract-agent-round-runner), so nothing else is left to dispose.
    def "keepStopped stops the round box"() {
        given: 'a materialized round box'
        def support = support()
        createTask(support)
        support.roundBox().first(TestLaws.empty())

        when:
        support.keepStopped()

        then: 'the round box is stopped, not removed'
        docker.runs.contains([
            'stop',
            'gnomish-box-' + KEY + '-s1'
        ])
        !docker.runs.contains([
            'rm',
            '-f',
            'gnomish-box-' + KEY + '-s1'
        ])
    }

    // FR6: --discard-work disposal removes container, volume, and network of the round key.
    def "disposeExistingEnvironment tears down the round key's docker objects"() {
        given: 'a box of the round key kept by an earlier run, under the name its creation minted'
        def support = support()
        docker.objects.plant(KEY, 'gnomish-box-' + KEY + '-k0', 'gnomish-vol-' + KEY + '-k0', 'gnomish-net-' + KEY + '-k0')

        when:
        support.disposeExistingEnvironment()

        then:
        docker.runs.contains([
            'rm',
            '-f',
            'gnomish-box-' + KEY + '-k0'
        ])
        docker.runs.contains([
            'volume',
            'rm',
            'gnomish-vol-' + KEY + '-k0'
        ])
        docker.runs.contains([
            'network',
            'rm',
            'gnomish-net-' + KEY + '-k0'
        ])
    }

    // FR17: readFinalState reads back the exact state.json content committed on the branch tip —
    // asserted on the real position, not merely "did not throw" (M4 mutation-gate coverage).
    def "readFinalState reads back the exact state.json content committed on the branch tip"() {
        given: 'a task branch carrying a committed state.json alongside task.json'
        def support = support()
        createTask(support)
        commitState(StateJsonMapper.toDto(StartStates.at('build')))

        when:
        def state = support.readFinalState()

        then:
        (state.position() as Position.AtStage).name() == 'build'
    }

    // FR7, FR11, FR12 of fix-egress-denial-channel; design D20 of harden-verification-integrity:
    //     the resume reads the guard of the box an earlier run left once, from its beginning and
    //     with no position, as it salvages the box, and merges that read by the identities the tip
    //     records (design D10, D13 of fix-egress-denial-channel: the production supplier of
    //     ContainerTipReader reaches KeptBoxSettlement), so the denial it still holds is not
    //     reported again; the next round box is a new denial source, read from its beginning. Red
    //     with a position taken by either read, or with the recorded identities not reaching the
    //     settlement's merge.
    def "FR17, D20: a resume reads the kept guard without a position, and the next box reads its own from the start"() {
        given: 'a box an earlier run left, with a guard of its own still holding a denial'
        docker.objects.plant(KEY, 'gnomish-box-t-1-old1', 'gnomish-guard-t-1-old1', 'gnomish-vol-t-1-old1', 'gnomish-net-t-1-old1')
        docker.guardRecords = ScriptedSandboxDocker.PROBE_RECORD + DENY_RECORD
        def support = support()
        createTask(support)

        and: 'a tip recording that denial under its (start, seq) identity'
        commitState(StateJsonMapper.toDto(StartStates.at('build').recordUnburnedRound(
                        AttemptRecords.of(0, AttemptRecord.Result.PASSED, Instant.parse('2026-08-19T09:00:00Z'), [],
                        ExecutorUsage.none(), [
                            new Denial(
                                    new Finding('egress denied: paste.example.com:443', null, null),
                                    DENY_IDENTITY)
                        ], Stop.none()), ExecutorVersions.none())))

        when: 'the resume settles the kept box, then makes its first box live and reads that box\'s guard, which refused nothing'
        def settled = LogCaptureSupport.attach(SETTLEMENT_LOGGER, Level.DEBUG)
        def step = LogCaptureSupport.attach(KeptGuardDenialsStep, Level.WARN)
        def tip = branchTip()
        support.salvageLeftovers('T-1')
        def settledTip = branchTip()
        docker.guardRecords = ScriptedSandboxDocker.PROBE_RECORD
        support.firstBox(TestLaws.empty())
        def denials = support.roundBox().requireCurrent().readDenials()

        then: 'the kept guard was read once, from its beginning'
        def reads = docker.runs.findAll { it.first() == 'logs' }
        reads.findAll { it.last() == 'gnomish-guard-t-1-old1' } == [
            guardLogsArgv('gnomish-guard-t-1-old1')
        ]

        and: 'the kept guard\'s recorded denial was merged away by its identity, so nothing is left to carry'
        nothingCarried(settled, step, tip, settledTip)

        and: 'the new box reads its own guard from the beginning, and finds no loss and no denial'
        reads.last() == guardLogsArgv('gnomish-guard-t-1-s2')
        denials == []

        and: 'the kept box and its helper are gone'
        docker.objects.of(KEY).every {
            !it.contains('old1') && !it.startsWith('gnomish-salvage-')
        }

        cleanup:
        settled?.detach()
        step?.detach()
    }

    // NFR-R1: a park before any stage leased an environment has no source to ask — it records the
    //     escalation cursorless rather than failing, and the resumed run re-reads the guard tail.
    // Scenario: git/git-task-persistence / No written document carries a read position
    def "NFR-R1: a park with no environment leased records the escalation without a position"() {
        given:
        def support = support()
        createTask(support)

        when:
        support.recordPark(new TaskOutcome.Escalated(
                        StartStates.at('build'), FinalContextFixture.ANY,
                        new EscalationReport.CannotExecute(UntrustedText.subprocess('round timed out'), [
                            Denial.unidentified(new Finding('egress denied: paste.example.com:443', null, null))
                        ])), TrackerWrite.OWED)

        then:
        noExceptionThrown()
        def dto = TaskJsonMapper.readDto(UntrustedText.branchDocument(taskJsonAtTip()))
        dto.lastEscalation().denials().size() == 1
        !taskJsonAtTip().contains('egressCursor')
    }

    /** The task branch tip's {@code task.json}, read out of the bare objects the park committed. */
    private String taskJsonAtTip() {
        gitOutput(cloneDir, 'show', 'gnomish/T-1:.gnomish-task/task.json')
    }

    // FR10, FR12 of fix-egress-denial-channel: a tip written before the position was deleted
    //     still carries one in its state.json; it is ignored, and the leased box reads its guard
    //     from the beginning. The field is spelled as raw JSON so the feature outlives its DTO.
    def "FR10: a tip whose state.json still carries a read position leaves the leased box reading from the start"() {
        given: 'a task branch whose state.json carries an egress cursor of the earlier shape'
        def support = support()
        createTask(support)
        def mapper = TaskStateJson.mapper()
        def state = mapper.readTree(mapper.writeValueAsString(StateJsonMapper.toDto(StartStates.at('build'))))
        state.putObject('egressCursor')
                .put('source', 'sha256:guard-container')
                .put('position', '2026-08-19T10:00:00.000000001Z')
        commitStateJson(mapper.writeValueAsString(state))

        when:
        support.roundBox().first(TestLaws.empty()).readDenials()

        then:
        noExceptionThrown()
        lastGuardLogRead() == guardLogsArgv()
    }

    /** The guard log read argv, spelled out here: {@code GuardCommands} is package-private to its adapter. */
    private static List<String> guardLogsArgv(String guard = 'gnomish-guard-' + KEY + '-s1') {
        [
            'logs',
            '--tail',
            '1000',
            guard
        ]
    }

    def "FR11: a branch with no state.json at all leaves the leased box reading from the start, never a failure"() {
        given: 'a task branch that never persisted a round'
        def support = support()
        createTask(support)

        when:
        support.roundBox().first(TestLaws.empty()).readDenials()

        then:
        noExceptionThrown()
        lastGuardLogRead() == guardLogsArgv()
    }

    // FR17 of make-checkpoint-gate-durable; FR12 of fix-egress-denial-channel: the read is
    //     best-effort — a tip whose recorded state cannot be read answers no identities
    def "FR17: an unreadable tip yields no recorded identities, never a failure"() {
        given: 'a task branch whose committed state.json is truncated'
        def support = support()
        createTask(support)
        commitStateJson('{ "position": ')

        expect: 'the read degrades to nothing recorded'
        ContainerTipReader.recordedIdentities(new GitProcessRunner(), cloneDir, 'T-1').isEmpty()

        when: 'the lease builds a box on that tip'
        support.roundBox().first(TestLaws.empty()).readDenials()

        then: 'the box is built and reads its guard log from the start'
        lastGuardLogRead() == guardLogsArgv()
    }

    // FR17 of make-checkpoint-gate-durable: a tip read that cannot be answered at all — the git
    //     process cannot even start — is the same best-effort nothing, and leaves a DEBUG trace
    //     (logging.md, "Best effort must still leave a trace")
    def "FR17: a tip read that fails outright yields no recorded identities and leaves a trace"() {
        given: 'a recorded state behind a git binary that does not exist'
        def support = support()
        createTask(support)
        commitState(StateJsonMapper.toDto(StartStates.at('build')))
        Set restoration = null

        when:
        def logged = LogCaptureSupport.capture(ContainerTipReader, Level.DEBUG) {
            restoration = ContainerTipReader.recordedIdentities(new GitProcessRunner(tempDir.resolve('no-such-git').toString()), cloneDir, 'T-1')
        }

        then:
        restoration.isEmpty()
        logged.any {
            it.level == Level.DEBUG && it.formattedMessage.contains('no recorded denial identities')
        }
    }

    // FR7, NFR-O2, M2 of fix-denial-attribution-durability; FR7, FR12 of fix-egress-denial-channel:
    //     the read of a kept guard takes no position, so it covers the guard's whole surviving
    //     tail; the identities the tip records are what turn that read into a merge instead of a
    //     second report — the half a mutation of the supplier to an empty set would survive.
    def "FR7: a tip's recorded identities keep a full re-read of a kept guard from reporting it again"() {
        given: 'a kept box whose guard still holds the denial the previous process recorded'
        docker.objects.plant(KEY, 'gnomish-box-t-1-old1', 'gnomish-guard-t-1-old1', 'gnomish-vol-t-1-old1', 'gnomish-net-t-1-old1')
        docker.guardRecords = ScriptedSandboxDocker.PROBE_RECORD + DENY_RECORD
        def support = support()
        createTask(support)

        and: 'a tip recording that denial under an attempt, by its (start, seq) identity'
        commitState(StateJsonMapper.toDto(StartStates.at('build').recordUnburnedRound(
                        AttemptRecords.of(0, AttemptRecord.Result.PASSED, Instant.parse('2026-08-19T09:00:00Z'), [],
                        ExecutorUsage.none(), [
                            new Denial(
                                    new Finding('egress denied: paste.example.com:443', null, null),
                                    DENY_IDENTITY)
                        ], Stop.none()), ExecutorVersions.none())))

        when:
        def settled = LogCaptureSupport.attach(SETTLEMENT_LOGGER, Level.DEBUG)
        def step = LogCaptureSupport.attach(KeptGuardDenialsStep, Level.WARN)
        def tip = branchTip()
        def handed = support.releaseLeftovers()

        then: 'the guard log is read whole, with no position'
        lastGuardLogRead() == guardLogsArgv('gnomish-guard-t-1-old1')

        and: 'and the denial the branch already records is merged away rather than reported twice'
        handed == []
        nothingCarried(settled, step, tip, branchTip())

        cleanup:
        settled?.detach()
        step?.detach()
    }

    // FR7: a live box's read is reported whole, each denial with its (start, seq) identity: a
    //     round box is new, so nothing the tip records is merged against it (design D10 of
    //     fix-egress-denial-channel).
    def "FR7: a live box's denial is reported with its identity"() {
        given:
        docker.guardRecords = ScriptedSandboxDocker.PROBE_RECORD + DENY_RECORD
        def support = support()
        createTask(support)
        commitState(StateJsonMapper.toDto(StartStates.at('build')))

        when:
        def denials = support.roundBox().first(TestLaws.empty()).readDenials()

        then:
        denials*.finding()*.message() == [
            'egress denied: paste.example.com:443'
        ]
        denials*.identity() == [DENY_IDENTITY]
    }

    /** The logger of the kept-box settlement, whose DEBUG line names a kept guard's unreported findings. */
    private static final String SETTLEMENT_LOGGER = 'com.github.oinsio.gnomish.sandbox.environment.KeptBoxSettlement'

    /** The task branch's tip in the clone, which a denials commit of the settlement would move. */
    private String branchTip() {
        gitOutput(cloneDir, 'rev-parse', 'gnomish/T-1').trim()
    }

    /**
     * A settlement left no denial to carry (design D16 of fix-egress-denial-channel): no denials
     * commit moved the tip, no coded line of {@link KeptGuardDenialsStep} reports one, and the
     * settlement's own detail line names none.
     */
    private static boolean nothingCarried(LogCaptureSupport settled, LogCaptureSupport step, String before, String after) {
        assert after == before
        assert !step.list*.formattedMessage.any {
            it.contains(OperatorEvent.KEPT_GUARD_DENIALS_UNRECORDED.code())
        }
        assert !settled.list*.formattedMessage.any {
            it.contains('the tip does not record')
        }
        true
    }

    /** The guard start of the scripted probe record, which {@link #DENY_RECORD} continues. */
    private static final String GUARD_START = 'f' * 32

    /** The addon's {@code deny} record that follows the probe's: same guard start, sequence number 2. */
    private static final String DENY_RECORD = '{"gnomish":"egress","v":1,"start":"' + GUARD_START +
    '","seq":2,"type":"deny","kind":"connect","host":"paste.example.com","port":443}\n'

    /** The identity {@link #DENY_RECORD} is read under: its guard start and its sequence number. */
    private static final DenialIdentity DENY_IDENTITY = new DenialIdentity(GUARD_START, '2')

    /** The last {@code docker logs} argv the run issued, among its other docker calls. */
    private List<String> lastGuardLogRead() {
        docker.runs.findAll { it.first() == 'logs' }.last()
    }

    /** Commits {@code state.json} on the task branch, as a finished round would have. */
    private void commitState(dto) {
        commitStateJson(TaskStateJson.mapper().writeValueAsString(dto))
    }

    private void commitStateJson(String json) {
        def originalBranch = gitOutput(cloneDir, 'rev-parse', '--abbrev-ref', 'HEAD').trim()
        gitOutput(cloneDir, 'checkout', 'gnomish/T-1')
        Files.writeString(cloneDir.resolve('.gnomish-task/state.json'), json)
        gitOutput(cloneDir, 'add', '.gnomish-task/state.json')
        // --allow-empty: the STARTED commit already carries an initial state.json (FR3 of
        // harden-task-branch-contract), so a scenario committing that same starting state has
        // nothing to stage — the commit is still the round boundary the scenario needs.
        gitOutput(cloneDir, '-c', 'user.email=g@b.c', '-c', 'user.name=g', 'commit', '--allow-empty', '-m', 'state')
        gitOutput(cloneDir, 'checkout', originalBranch)
        registerTip(cloneDir, 'T-1')
    }

    // NFR-R1: a branch that disappeared mid-run is an honest IllegalStateException naming it,
    // never a bare NullPointerException from the ref lookup.
    def "reading the branch tip of a disappeared branch names the branch honestly"() {
        given: 'a support whose task branch was never created'
        def support = support('T-GHOST', 't-ghost')

        when:
        support.readTaskJson()

        then:
        def e = thrown(IllegalStateException)
        e.message.contains('gnomish/T-GHOST')
        e.message.contains('no factory register')
    }

    // D19: completeAndDispose is proven — via its real, observable effects, since its collaborators
    // are private fields with no seam for mock injection — to invoke both RoundBox::dispose
    // (the round box is force-removed, not merely stopped — unlike keepStopped) and the lifecycle
    // push (the outcome commit reaches origin).
    def "completeAndDispose disposes the round box and pushes the outcome to origin"() {
        given: 'a round box materialized'
        def support = support()
        createTask(support)
        support.roundBox().first(TestLaws.empty())

        when:
        support.completeAndDispose(new TaskOutcome.Completed(StartStates.at('build'), FinalContextFixture.ANY))

        then: 'the round box was force-removed too — disposed, not merely stopped (RoundBox::dispose)'
        docker.runs.contains([
            'rm',
            '-f',
            'gnomish-box-' + KEY + '-s1'
        ])
        docker.runs.contains([
            'volume',
            'rm',
            'gnomish-vol-' + KEY + '-s1'
        ])
        docker.runs.contains([
            'network',
            'rm',
            'gnomish-net-' + KEY + '-s1'
        ])

        and: 'the completed outcome is recorded at the tip — the cleanup commit is a separate destructive step (FR10 of harden-task-branch-contract)'
        gitOutput(cloneDir, 'show', 'gnomish/T-1:.gnomish-task/task.json').contains('"completed"')

        and: 'finishCleanup then strips the envelope, and that tip reaches origin too'
        support.finishCleanup()
        gitOutput(cloneDir, 'ls-tree', 'gnomish/T-1', '--', '.gnomish-task') == ''

        and: 'the completed outcome reached origin (the lifecycle push)'
        gitOutput(origin, 'rev-parse', 'refs/heads/gnomish/T-1') == gitOutput(cloneDir, 'rev-parse', 'gnomish/T-1')
    }

    // FR3 of add-sandbox-core; FR17, D11 of add-plugin-architecture: create() scrubs exactly the
    // credential names the composition root resolved and handed down, never named here, and no
    // built-in's token name the operator neither connected nor the law named (task 5.2 of
    // migrate-verify-to-executor-contract). Observed via ContainerEnvironments#scrubsCredential, a
    // testing seam over the composed allowlist (FR9), since neither branch is otherwise observable
    // without materializing a real environment.
    def "create scrubs exactly the credential names the composition root resolved"() {
        given:

        when:
        def configuredSupport = ContainerSupportFixture.direct(
                cloneDir, 'T-CFG', sandbox, new FactoryProperties(null, null, null, null),
                OwnershipMode.MANUAL, ClaimEpochSource.NONE, ['GNOMISH_SONAR_TOKEN'])
        def unconfiguredSupport =
                ContainerSupportFixture.direct(cloneDir, 'T-UNCFG', sandbox,
                new FactoryProperties(null, null, null, null), OwnershipMode.MANUAL, ClaimEpochSource.NONE)

        then:
        configuredSupport.environments.scrubsCredential('GNOMISH_SONAR_TOKEN')
        !unconfiguredSupport.environments.scrubsCredential('GNOMISH_SONAR_TOKEN')

        and: "no built-in is connected and the law names none, so no built-in token name is declared"
        [
            configuredSupport,
            unconfiguredSupport
        ].every {
            !it.environments.scrubsCredential(GithubActionsExecutor.TOKEN_ENV_VAR) &&
            !it.environments.scrubsCredential(ScmStatusExecutor.TOKEN_ENV_VAR)
        }
    }

    // FR8, D11 of harden-verification-integrity: roundBox() returns the run's one round box — not
    // null — the very instance the first box and every round's box are asked of, proven by identity
    // across repeated calls and by the first box it records.
    def "roundBox returns the same round box every call, the one the first box is recorded in"() {
        given:
        def support = support()
        createTask(support)

        when:
        def first = support.firstBox(TestLaws.empty())

        then:
        support.roundBox() != null
        support.roundBox().is(support.roundBox())
        support.roundBox().requireCurrent().is(first)
    }

    // FR5, FR21, FR22: persistence() returns the real strict-persistence-plus-best-effort-push
    // wrapper, not null.
    def "persistence returns the sandboxed persistence wrapped with best-effort push"() {
        // Both container drives build this bundle only once the task branch exists, and since FR13
        // of harden-logging-observability the strict persistence resolves its baseline tip at
        // construction rather than carrying a blank one forward — so the branch has to be there.
        given: 'a run whose task branch exists'
        def support = support()
        createTask(support)

        expect:
        support.persistence() instanceof PushBestEffortAttemptPersistence
    }

    // D15: workspace() returns the real attempt-commit workspace, not null — the engine workspace
    // of a sandboxed run is never a host path.
    def "workspace returns a real RecordedAttemptCommitWorkspace"() {
        expect:
        support().workspace() instanceof RecordedAttemptCommitWorkspace
    }

    // FR13 of make-checkpoint-gate-durable (design D10): the run holds one round cell, so the round
    // a resume restores through the pieces is the round the check workspace reads.
    def "FR13: the pieces and the workspace share the run's one round cell"() {
        given:
        def support = support()
        def pieces = support.pieces(null, TestLaws.empty())

        when: 'the resume executor would restore an interrupted round into the pieces cell'
        pieces.rounds().restore(new PendingVerification('abc123', 'work', 0, RoundToken.of('0a1b2c'), RoundClose.VERIFIABLE, new AnswerFileReading.Absent(), 'abc123', ['abc123']))

        then: 'the check workspace reads that round, and a second pieces bundle hands the same cell'
        support.workspace().attemptCommitSha() == 'abc123'
        support.pieces(null, TestLaws.empty()).rounds().is(pieces.rounds())
    }

    // FR15 of add-tracker-port: the revocation stop's salvage is wired to the run's own live box, the
    // one this tenure created, not a disconnected stub — proven by reaching that box through the
    // salvage's environment. FR8 of harden-verification-integrity (design D13 as amended): once the
    // round box was stopped after its closing harvest, it is no live box, and no salvage is offered.
    def "the revocation salvage operates on the run's own live box, and on none once that box was stopped"() {
        given:
        def support = support()
        createTask(support)
        support.roundBox().first(TestLaws.empty())

        when:
        def live = support.liveSalvage()
        live.get().environment().exec(new ExecCommand([
            'git',
            'status',
            '--porcelain'
        ], [:], null, StderrPolicy.MERGED))

        then:
        docker.starts.any {
            it.contains('git') && it.contains('gnomish-box-' + KEY + '-s1')
        }

        when: 'the round box is stopped after its closing harvest'
        support.roundBox().stop()

        then: 'the container is stopped, and no salvage is offered over it'
        docker.runs.contains([
            'stop',
            'gnomish-box-' + KEY + '-s1'
        ])
        support.liveSalvage().isEmpty()
    }

    // FR15 of add-tracker-port, design D13 as amended 2026-12-02 of harden-verification-integrity:
    //     a claim lost with no running round box salvages nothing, and the stop still delivers what
    //     the clone holds above origin — the branch and its register in one push. Red with the
    //     support's hand-off or the leftovers' push removed.
    def "the revocation stop with no running box salvages nothing and pushes the clone's branch to origin"() {
        given: 'a factory commit on the task branch, registered in the clone only'
        def support = support()
        createTask(support)
        def tip = gitOutput(cloneDir, 'rev-parse', 'gnomish/T-1').trim()
        def commit = gitOutput(cloneDir, 'commit-tree', tip + '^{tree}', '-p', tip, '-m', 'gnomish: local only').trim()
        gitOutput(cloneDir, 'update-ref', 'refs/heads/gnomish/T-1', commit)
        registerTip(cloneDir, 'T-1')

        when:
        def leftovers = support.revocationSalvageAndPush('T-1')

        then: 'nothing salvaged: no box runs'
        leftovers instanceof RevocationLeftovers.StoppedAfterHarvest

        and: 'origin holds the clone\'s tip'
        gitOutput(origin, 'rev-parse', 'refs/heads/gnomish/T-1').trim() == commit
    }

    // D20 of harden-verification-integrity: a resume asks for no live box to salvage — the salvage
    //     script runs in a helper over the kept box's volume, never in a box, and the kept box
    //     and the helper are disposed after it.
    // Scenario: git/git-task-persistence / Volume survives a dead container
    def "D20: a resume salvages a kept box's volume in a helper, never in a box, then disposes both"() {
        given: 'only the volume of a box an earlier run left'
        docker.objects.plant(KEY, 'gnomish-vol-t-1-old1')
        def support = support()
        createTask(support)

        when:
        support.salvageLeftovers('T-1')

        then: 'the salvage ran in the helper'
        def execs = docker.starts.findAll { it.first() == 'exec' }
        execs.any { it.contains(ServiceCommitMessages.salvage()) }
        execs.every { it.contains('gnomish-salvage-' + KEY + '-s1') }

        and: 'no box was created, and nothing of the kept box or the helper is left'
        !docker.runs.any {
            it.take(2) == ['run', '-d'] && it.contains('gnomish-box-' + KEY + '-s1')
        }
        docker.objects.of(KEY).isEmpty()
    }

    // D21: a box is disposed only when its content is on the branch
    def "D21: a kept box whose salvage did not reach the branch is kept, only its helper disposed"() {
        given: 'the volume of a box an earlier run left, over which git in the helper answers nothing'
        docker.execExit = { List<String> args ->
            args.contains('git status --porcelain') ? 128 : null
        }
        docker.objects.plant(KEY, 'gnomish-vol-t-1-old1')
        def support = support()
        createTask(support)

        when:
        def warnings = LogCaptureSupport.capture(EnvironmentSalvage, Level.WARN) {
            support.salvageLeftovers('T-1')
        }

        then: 'the environment is reported lost, and the kept volume stays for the next resume'
        warnings*.formattedMessage.every {
            it.startsWith(OperatorEvent.SALVAGE_SKIPPED_ENVIRONMENT_LOST.head())
        }
        warnings.size() == 1
        docker.objects.of(KEY) == ['gnomish-vol-t-1-old1']
        docker.runs.contains(DockerCommands.removeContainer('gnomish-salvage-' + KEY + '-s1'))
    }

    // D20, D22: over an interrupted verification the kept boxes are released unsalvaged
    def "D20: releaseLeftovers disposes the kept box without a helper"() {
        given:
        docker.objects.plant(KEY, 'gnomish-box-t-1-old1', 'gnomish-vol-t-1-old1')
        def support = support()
        createTask(support)

        when:
        support.releaseLeftovers()

        then:
        !docker.runs.any { it.take(2) == ['run', '-d'] }
        docker.runs.contains([
            'stop',
            'gnomish-box-t-1-old1'
        ])
        docker.objects.of(KEY).isEmpty()
    }
}
