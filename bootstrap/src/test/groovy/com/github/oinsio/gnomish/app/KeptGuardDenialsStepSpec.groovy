package com.github.oinsio.gnomish.app

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.adapter.git.GitProcessRunner
import com.github.oinsio.gnomish.adapter.git.RegisteredBranchFixture
import com.github.oinsio.gnomish.adapter.git.RoundSubject
import com.github.oinsio.gnomish.adapter.git.ServiceCommitMessages
import com.github.oinsio.gnomish.adapter.git.TaskStart
import com.github.oinsio.gnomish.adapter.git.state.StateJsonMapper
import com.github.oinsio.gnomish.adapter.git.state.TaskStateJson
import com.github.oinsio.gnomish.app.port.agent.RoundClose
import com.github.oinsio.gnomish.app.port.git.GitTaskRepositoryException
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleEvent
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.app.serve.SandboxLifecyclePass
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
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
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.Replies
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.fixture.RuleFreeLaw
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.sandbox.SandboxProperties
import com.github.oinsio.gnomish.sandbox.environment.ScriptedSandboxDocker
import com.github.oinsio.gnomish.sandbox.environment.StampFixture
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR16, FR17 of fix-egress-denial-channel (design D16): the one step every removal of a kept box
 * ends in, driven through the container support over a scripted docker CLI and a real clone. The
 * registered commit chooses the carrier of what a kept guard held: on a commit that is no
 * interrupted verification the denials commit lands and is pushed before the box goes, and a write
 * that cannot land keeps the box; on an interrupted verification no commit is written, one coded
 * line names the denials, and a verifiable one hands them back; on a tip with no envelope the
 * line alone. Each feature observes the box's removal against the branch at that moment.
 */
class KeptGuardDenialsStepSpec extends Specification implements BareGitRepoFixture, RegisteredBranchFixture {

    static final String KEY = 't-1'
    static final String TASK = 'T-1'
    static final String KEPT_BOX = 'gnomish-box-t-1-old1'

    /** The guard start of the scripted probe record, which {@link #DENY_RECORD} continues. */
    static final String GUARD_START = 'f' * 32

    /** The addon's {@code deny} record that follows the probe's: same guard start, sequence number 2. */
    static final String DENY_RECORD = '{"gnomish":"egress","v":1,"start":"' + GUARD_START +
    '","seq":2,"type":"deny","kind":"connect","host":"paste.example.com","port":443}\n'

    static final String DENIED = 'egress denied: paste.example.com:443'

    @TempDir
    Path tempDir

    def docker = new ScriptedSandboxDocker()
    def sandbox = new SandboxProperties('gnomish/img', null, null, null, [], false, null, null, null, null, null, null)
    Path cloneDir
    Path origin

    /** The task branch's tip when the kept box was force-removed, or null while it was not. */
    String tipAtRemoval

    def setup() {
        cloneDir = initWorkingRepo(tempDir, 'clone')
        Files.writeString(cloneDir.resolve('a.txt'), 'seed\n')
        commitAll(cloneDir)
        origin = initBareRepo(tempDir, 'origin.git')
        addRemote(cloneDir, 'origin', origin.toString())
        def answer = docker.onRun
        docker.onRun = { List<String> args ->
            if (args == ['rm', '-f', KEPT_BOX]) {
                tipAtRemoval = taskTip()
            }
            answer.call(args)
        }
    }

    private ContainerRunSupport support() {
        def runner = new GitProcessRunner()
        def environments = docker.environments(
                KEY, cloneDir, sandbox, tempDir.resolve('guard'), StampFixture.manual('test-project'),
                ContainerTipReader.recordedDenials(runner, cloneDir, TASK))
        new ContainerRunSupport(runner, cloneDir, TASK, environments, SandboxLifecyclePass.NONE, ClaimEpochSource.NONE)
    }

    private ContainerRunSupport createdTask() {
        def support = support()
        support.taskRepository().createTask(
                new TaskContext(TASK, UntrustedText.tracker('title'), UntrustedText.tracker('body'), List.<Decision> of()),
                TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('build'))
        support
    }

    /** A box an earlier process left, its guard still holding a denial no record reports. */
    private void keptBoxHoldingADenial() {
        docker.objects.plant(KEY, KEPT_BOX, 'gnomish-guard-t-1-old1', 'gnomish-vol-t-1-old1', 'gnomish-net-t-1-old1')
        docker.guardRecords = ScriptedSandboxDocker.PROBE_RECORD + DENY_RECORD
    }

    private String taskTip() {
        gitOutput(cloneDir, 'rev-parse', 'gnomish/T-1').trim()
    }

    private String subjectAt(String commit) {
        gitOutput(cloneDir, 'log', '-1', '--format=%s', commit).trim()
    }

    private boolean keptBoxRemoved() {
        !docker.objects.of(KEY).contains(KEPT_BOX)
    }

    /** A factory commit on the task branch with {@code subject} over the tip's tree, registered. */
    private String registeredCommit(String subject) {
        def commit = gitOutput(cloneDir, 'commit-tree', taskTip() + '^{tree}', '-p', taskTip(), '-m', subject).trim()
        gitOutput(cloneDir, 'update-ref', 'refs/heads/gnomish/T-1', commit)
        registerTip(cloneDir, TASK)
        commit
    }

    // FR16, FR17 (design D16); D20 of model-task-run-aggregate: the resume from a recorded park
    //     lands its lifecycle commit first, and the preparation of the continuation settles the kept
    //     box after it; the step lands the denials commit above the resumed commit and pushes it
    //     before the handle runs. Red with the handle run before the write, with the push or the
    //     handle removed, or with the disposal moved back before the resumed commit.
    // Scenario: sandbox/sandbox-egress / A resume from a recorded outcome reads the kept guard first
    def "a resume from a recorded park lands the resumed commit, then the denials commit above it before the box goes"() {
        given: 'a parked task whose earlier process kept a box with an unreported denial'
        def support = createdTask()
        support.recordPark(new TaskOutcome.Paused(StartStates.at('build'), FinalContextFixture.ANY, 'build'), TrackerWrite.NONE)
        keptBoxHoldingADenial()

        when: 'the resume records itself first, then the continuation prepares the box'
        support.taskRepository().apply(TASK, new RunCommand.ReturnWithoutReply())
        def resumed = taskTip()
        def boxKeptAtTheWrite = docker.objects.of(KEY).contains(KEPT_BOX)
        ContainerResumePreparation.prepare(support, false, new Position.AtStage('build'), TASK)
        def pushed = gitOutput(origin, 'rev-parse', 'refs/heads/gnomish/T-1').trim()

        then: 'the resumed commit landed while the box was still kept'
        subjectAt(resumed) == ServiceCommitMessages.subject(TaskLifecycleEvent.RESUMED)
        boxKeptAtTheWrite

        and: 'the denials commit stands on it and was the tip when the box was removed'
        subjectAt(taskTip()) == ServiceCommitMessages.subject(TaskLifecycleEvent.INTERRUPTED_DENIALS)
        gitOutput(cloneDir, 'rev-parse', taskTip() + '^').trim() == resumed
        tipAtRemoval == taskTip()
        keptBoxRemoved()

        and: 'it reached origin before the box went, and the record carries the denial with its identity'
        pushed == taskTip()
        with(support.readRecordedTask().record().interruptedRoundDenials()) {
            it*.finding()*.message() == [DENIED]
            it*.identity() == [
                new DenialIdentity(GUARD_START, '2')
            ]
        }
    }

    // D20 of model-task-run-aggregate, the second premise: the denials commit stands on any tip
    //     that holds a task envelope (InterruptedRoundDenialsWrite), so it lands on a tip whose
    //     last commit is the lifecycle commit of a return or an approval, through the settlement
    //     the preparation runs there: a salvage at a stage, a disposal past the pipeline's end.
    def "D20 premise: a denials commit lands on a tip whose last commit is #event commit"() {
        given: 'a parked round whose record holds no denial, its box kept with one no record reports'
        def support = createdTask()
        def lifecycle = lifecycleCommit(support, event, [])
        keptBoxHoldingADenial()

        when:
        settle(support)

        then: 'the denials commit stands on the lifecycle commit and was the tip when the box went'
        subjectAt(lifecycle) == ServiceCommitMessages.subject(written)
        subjectAt(taskTip()) == ServiceCommitMessages.subject(TaskLifecycleEvent.INTERRUPTED_DENIALS)
        gitOutput(cloneDir, 'rev-parse', taskTip() + '^').trim() == lifecycle
        support.readRecordedTask().record().interruptedRoundDenials()*.finding()*.message() == [DENIED]
        tipAtRemoval == taskTip()
        keptBoxRemoved()

        where:
        event | written | settle
        'a resumed' | TaskLifecycleEvent.RESUMED | { ContainerRunSupport s ->
            s.salvageLeftovers(TASK)
        }
        'a decision' | TaskLifecycleEvent.RESUMED | { ContainerRunSupport s ->
            s.salvageLeftovers(TASK)
        }
        'an approval' | TaskLifecycleEvent.APPROVED | { ContainerRunSupport s ->
            s.disposeExistingEnvironment()
        }
    }

    // FR17 of model-task-run-aggregate (design D20, "What a kept guard is merged against"), the
    //     third premise: a return empties the round list, so after its commit the tip no longer
    //     holds the parked round's records; the denial that round recorded is still recorded by a
    //     round record of the task's own history, so the kept guard that still holds it takes no
    //     denials commit, and the box goes. Red while the identities came from the tip alone.
    // Scenario: sandbox/sandbox-egress / A return does not record a closed round's denials again
    def "after #event commit, a kept guard whose denial a closed round recorded takes no denials commit, and the box goes"() {
        given: 'a closed round that recorded the denial, parked, then returned while its box was kept'
        def support = createdTask()
        def lifecycle = lifecycleCommit(support, event, [RECORDED_DENIAL])
        keptBoxHoldingADenial()
        assert support.readFinalState().attempts().isEmpty(): 'the return emptied the round list'

        when: 'the continuation prepares the box'
        def lines = LogCaptureSupport.capture(KeptGuardDenialsStep, Level.WARN) {
            ContainerResumePreparation.prepare(support, false, new Position.AtStage('build'), TASK)
        }

        then: 'no denials commit, no line, nothing recorded again, and the box is removed'
        taskTip() == lifecycle
        lines.isEmpty()
        support.readRecordedTask().record().interruptedRoundDenials().isEmpty()
        keptBoxRemoved()

        where:
        event << ['a resumed', 'a decision']
    }

    /** The denial a closed round's record carries: the one {@link #DENY_RECORD} is read under. */
    static final Denial RECORDED_DENIAL = new Denial(new Finding(DENIED, null, null), new DenialIdentity(GUARD_START, '2'))

    /**
     * A round of {@code build} closed on the branch with {@code denials} in its record and parked,
     * then the lifecycle commit {@code event} names: the resumed commit of a return with no reply
     * or the decision commit of a reply (over an escalation), or the approval of a last gate.
     *
     * @return the lifecycle commit, the tip and the register
     */
    private String lifecycleCommit(ContainerRunSupport support, String event, List<Denial> denials) {
        def round = { AttemptRecord.Result result ->
            AttemptRecords.of(0, result, Instant.parse('2026-08-19T09:00:00Z'), [], ExecutorUsage.none(), denials, Stop.none())
        }
        if (event == 'an approval') {
            def pipeline = ParkPipelines.lastGate()
            def gated = StartStates.at('build').recordPassAndAdvance(
                    round(AttemptRecord.Result.PASSED), pipeline.findStage('build'), pipeline, ExecutorVersions.none())
            commitState(gated)
            support.recordPark(new TaskOutcome.Paused(gated, FinalContextFixture.ANY, 'build'), TrackerWrite.NONE)
            support.taskRepository().apply(TASK, new RunCommand.Approve(gated.position() as Position.AwaitingApproval, pipeline))
            return taskTip()
        }
        def parked = StartStates.at('build').recordQualityFailure(round(AttemptRecord.Result.QUALITY_FAILURE), ExecutorVersions.none())
        commitState(parked)
        if (event == 'a resumed') {
            support.recordPark(new TaskOutcome.Escalated(parked, FinalContextFixture.ANY, new EscalationReport.AttemptsExhausted(1)), TrackerWrite.NONE)
            support.taskRepository().apply(TASK, new RunCommand.ReturnWithoutReply())
        } else {
            support.recordPark(new TaskOutcome.Escalated(parked, FinalContextFixture.ANY, new EscalationReport.DecisionNeeded(
                            UntrustedText.agent('which?'), ConsultOptions.ofGnome([UntrustedText.agent('a')]))), TrackerWrite.NONE)
            support.taskRepository().apply(TASK, Replies.returned(new Decision('take a', null, null, null, DecisionScope.TASK), RuleFreeLaw.DEFINITION))
        }
        taskTip()
    }

    /** Commits {@code state} on the task branch, as a closed round would have, and registers it. */
    private void commitState(TaskState state) {
        def originalBranch = gitOutput(cloneDir, 'rev-parse', '--abbrev-ref', 'HEAD').trim()
        gitOutput(cloneDir, 'checkout', 'gnomish/T-1')
        Files.writeString(cloneDir.resolve('.gnomish-task/state.json'),
                TaskStateJson.mapper().writeValueAsString(StateJsonMapper.toDto(state)))
        gitOutput(cloneDir, 'add', '.gnomish-task/state.json')
        gitOutput(cloneDir, '-c', 'user.email=g@b.c', '-c', 'user.name=g', 'commit', '-m', 'state')
        gitOutput(cloneDir, 'checkout', originalBranch)
        registerTip(cloneDir, TASK)
    }

    // FR16, FR17 (design D16): the resume's salvage of a kept box ends in the same step as a
    //     disposal: the box's guard held a denial no record reports, so the denials commit lands
    //     before the box goes. Red with the salvage's hand-off to the step removed.
    def "a resume's salvage of a kept box records its guard's denial before the box goes"() {
        given:
        def support = createdTask()
        keptBoxHoldingADenial()

        when:
        support.salvageLeftovers(TASK)

        then:
        subjectAt(taskTip()) == ServiceCommitMessages.subject(TaskLifecycleEvent.INTERRUPTED_DENIALS)
        support.readRecordedTask().record().interruptedRoundDenials()*.finding()*.message() == [DENIED]
        tipAtRemoval == taskTip()
        keptBoxRemoved()
    }

    // FR16 (design D16): --discard-work on a tip that is no interrupted verification disposes every
    //     box of the key, and the step records their guards' denials first.
    // Scenario: sandbox/sandbox-egress / Discarded work keeps its denials
    def "--discard-work on a round killed mid-way records the kept guard's denial and removes the box"() {
        given:
        def support = createdTask()
        keptBoxHoldingADenial()

        when:
        def pending = ContainerResumePreparation.prepare(support, true, new Position.AtStage('build'), TASK)

        then:
        pending == null
        subjectAt(taskTip()) == ServiceCommitMessages.subject(TaskLifecycleEvent.INTERRUPTED_DENIALS)
        support.readRecordedTask().record().interruptedRoundDenials()*.finding()*.message() == [DENIED]
        tipAtRemoval == taskTip()
        keptBoxRemoved()
    }

    // FR16, NFR-R4 (design D16): a denials commit whose ref transaction cannot land — another writer
    //     holds the ref store — propagates, the handle does not run, and the box stays kept, guard
    //     included; the next settlement records the denial once and removes the box. Red with the
    //     handle run before, or regardless of, the write.
    // Scenario: sandbox/sandbox-egress / A denials commit that cannot land keeps the box
    def "a denials commit that cannot land keeps the box, and the next settlement records the denial once"() {
        given:
        def support = createdTask()
        keptBoxHoldingADenial()
        def before = taskTip()
        def lock = heldRefStore()

        when: 'another writer holds the ref store through the settlement'
        support.disposeExistingEnvironment()

        then:
        thrown(GitTaskRepositoryException)
        taskTip() == before
        tipAtRemoval == null
        docker.objects.of(KEY).containsAll([
            KEPT_BOX,
            'gnomish-guard-t-1-old1'
        ])

        when: 'the writer is gone and the next settlement runs'
        Files.delete(lock)
        support.disposeExistingEnvironment()

        then:
        subjectAt(taskTip()) == ServiceCommitMessages.subject(TaskLifecycleEvent.INTERRUPTED_DENIALS)
        gitOutput(cloneDir, 'rev-parse', taskTip() + '^').trim() == before
        support.readRecordedTask().record().interruptedRoundDenials()*.finding()*.message() == [DENIED]
        keptBoxRemoved()
    }

    /** The lock file of the clone's ref store, as a writer mid-transaction holds it. */
    private Path heldRefStore() {
        def tables = cloneDir.resolve('.git/reftable/tables.list')
        assert Files.exists(tables): 'the fixture clone uses the reftable ref store'
        Files.createFile(cloneDir.resolve('.git/reftable/tables.list.lock'))
    }

    // FR16, FR17 (design D16): the delivered cleanup disposes the box after its cleanup commit
    //     (DeliveredCleanup.cleanUp): the register holds no envelope, so no commit is written and
    //     one coded line names the task key and the denial before the box goes.
    // Scenario: sandbox/sandbox-egress / A delivered task's kept guard is reported, not recorded
    def "a delivered task's kept guard is reported in one coded line, no commit is written, and the box goes"() {
        given: 'a delivered task, cleaned up, beside a kept box holding a denial'
        def support = createdTask()
        support.completeAndDispose(new TaskOutcome.Completed(StartStates.at('build'), FinalContextFixture.ANY))
        support.finishCleanup()
        def cleaned = taskTip()
        keptBoxHoldingADenial()

        when:
        def lines = LogCaptureSupport.capture(KeptGuardDenialsStep, Level.WARN) {
            support.disposeExistingEnvironment()
        }

        then:
        taskTip() == cleaned
        oneCodedLine(lines)
        keptBoxRemoved()
    }

    // FR16, FR17 (design D16): a registered pending round takes no commit; the line names the task
    //     key and the denial, and the box goes.
    // Scenario: sandbox/sandbox-egress / A pending round's kept guard is reported, not recorded
    def "a pending round's kept guard is reported in one coded line, no commit is written, and the box goes"() {
        given: 'a register naming a pending commit above its pending-round snapshot'
        def support = createdTask()
        def token = RoundToken.of(taskTip())
        registeredCommit(RoundSubject.pendingSnapshot('build', 0, token))
        def pending = registeredCommit(RoundSubject.pending('build', 0, token))
        assert support.pendingVerification().get().close() == RoundClose.PENDING
        keptBoxHoldingADenial()

        when:
        List handed = null
        def lines = LogCaptureSupport.capture(KeptGuardDenialsStep, Level.WARN) {
            handed = support.releaseLeftovers()
        }

        then:
        handed == []
        taskTip() == pending
        registeredId(cloneDir, TASK) == pending
        oneCodedLine(lines)
        keptBoxRemoved()
    }

    // FR16, FR17 (design D16): over a verifiable interrupted verification no commit lands on the
    //     snapshot, which the recogniser still finds; the line names the denials before the box
    //     goes, and releaseLeftovers hands them back for the resumed round.
    // Scenario: git/git-task-persistence / No denials commit lands on a snapshot
    // Scenario: sandbox/sandbox-egress / A resumed verification reports what it hands over
    def "over an interrupted verification no commit lands, the line comes before the removal, and the denial is handed back"() {
        given:
        def support = createdTask()
        def snapshot = registeredCommit(RoundSubject.snapshot('build', 0, RoundToken.of(taskTip())))
        keptBoxHoldingADenial()
        def settled = LogCaptureSupport.attach(KeptGuardDenialsStep, Level.WARN)
        Integer linesAtRemoval = null
        def answer = docker.onRun
        docker.onRun = { List<String> args ->
            if (args == ['rm', '-f', KEPT_BOX] && linesAtRemoval == null) {
                linesAtRemoval = settled.list.size()
            }
            answer.call(args)
        }

        when:
        def handed = support.releaseLeftovers()

        then: 'the snapshot is still the register, and still recognised'
        taskTip() == snapshot
        registeredId(cloneDir, TASK) == snapshot
        support.pendingVerification().get().attemptCommit() == snapshot

        and: 'the line was written before the removal, and the denial is handed back'
        oneCodedLine(settled.list)
        linesAtRemoval == 1
        handed*.finding()*.message() == [DENIED]
        keptBoxRemoved()

        cleanup:
        settled?.detach()
    }

    // FR16 (design D16): only releaseLeftovers hands the denials over; --discard-work over a
    //     snapshot goes through it (ContainerResumePreparation), and the disposal of a resume from a
    //     recorded outcome over the same register reports them and hands nothing.
    def "a disposal over a registered snapshot reports the denial and writes no commit"() {
        given:
        def support = createdTask()
        def snapshot = registeredCommit(RoundSubject.snapshot('build', 0, RoundToken.of(taskTip())))
        keptBoxHoldingADenial()

        when:
        def lines = LogCaptureSupport.capture(KeptGuardDenialsStep, Level.WARN) {
            support.disposeExistingEnvironment()
        }

        then:
        taskTip() == snapshot
        oneCodedLine(lines)
        keptBoxRemoved()
    }

    // FR16 (design D16): a guard with nothing to record reads no register and writes nothing.
    def "a kept guard with nothing to record writes no commit and no line"() {
        given:
        def support = createdTask()
        def before = taskTip()
        docker.objects.plant(KEY, KEPT_BOX, 'gnomish-guard-t-1-old1', 'gnomish-vol-t-1-old1', 'gnomish-net-t-1-old1')

        when:
        def lines = LogCaptureSupport.capture(KeptGuardDenialsStep, Level.WARN) {
            support.disposeExistingEnvironment()
        }

        then:
        taskTip() == before
        lines.isEmpty()
        keptBoxRemoved()
    }

    /** The settlement's one GF222 line, naming the task key and the denied destination. */
    private static boolean oneCodedLine(List lines) {
        assert lines.size() == 1
        def line = lines[0].formattedMessage as String
        assert line.startsWith(OperatorEvent.KEPT_GUARD_DENIALS_UNRECORDED.head())
        assert line.contains(TASK)
        assert line.contains(DENIED)
        true
    }
}
