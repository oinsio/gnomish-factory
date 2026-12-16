package com.github.oinsio.gnomish.app

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.adapter.git.GitProcessRunner
import com.github.oinsio.gnomish.adapter.git.RegisteredBranchFixture
import com.github.oinsio.gnomish.adapter.git.RoundSubject
import com.github.oinsio.gnomish.adapter.git.ServiceCommitMessages
import com.github.oinsio.gnomish.adapter.git.TaskStart
import com.github.oinsio.gnomish.app.port.TrackerWrite
import com.github.oinsio.gnomish.app.port.agent.RoundClose
import com.github.oinsio.gnomish.app.port.git.GitTaskRepositoryException
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleEvent
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.app.serve.SandboxLifecyclePass
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.sandbox.SandboxProperties
import com.github.oinsio.gnomish.sandbox.environment.ScriptedSandboxDocker
import com.github.oinsio.gnomish.sandbox.environment.StampFixture
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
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
                TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), TaskState.atStageStart('build'))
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

    // FR16, FR17 (design D16): a resume from a recorded park disposes the kept box before its own
    //     lifecycle commit (ContainerResumeMechanics.resumeFrom); the step lands the denials commit
    //     and pushes it before the handle runs, so the resume's commit stands on it. Red with the
    //     handle run before the write, with the push or the handle removed, or with the old
    //     disposal that read nothing.
    // Scenario: sandbox/sandbox-egress / A resume from a recorded outcome reads the kept guard first
    def "a resume from a recorded park lands the denials commit before the box goes and before the resume commit"() {
        given: 'a parked task whose earlier process kept a box with an unreported denial'
        def support = createdTask()
        support.recordPark(new TaskOutcome.Paused(TaskState.atStageStart('build'), FinalContextFixture.ANY, 'build'), TrackerWrite.NONE)
        def parked = taskTip()
        keptBoxHoldingADenial()

        when: 'the resume disposes the kept box first, then records the resume'
        support.disposeExistingEnvironment()
        def afterSettlement = taskTip()
        def pushed = gitOutput(origin, 'rev-parse', 'refs/heads/gnomish/T-1').trim()
        support.taskRepository().resumeFrom(TASK, TaskState.atStageStart('build'))

        then: 'the denials commit stands on the park and was the tip when the box was removed'
        subjectAt(afterSettlement) == ServiceCommitMessages.subject(TaskLifecycleEvent.INTERRUPTED_DENIALS)
        gitOutput(cloneDir, 'rev-parse', afterSettlement + '^').trim() == parked
        tipAtRemoval == afterSettlement
        keptBoxRemoved()

        and: 'it reached origin before the box went'
        pushed == afterSettlement

        and: 'the resume commit stands on it, and the record carries the denial with its identity'
        subjectAt(taskTip()) == ServiceCommitMessages.subject(TaskLifecycleEvent.RESUMED)
        gitOutput(cloneDir, 'rev-parse', taskTip() + '^').trim() == afterSettlement
        with(support.readTaskJson().interruptedRoundDenials()) {
            it*.finding()*.message() == [DENIED]
            it*.identity() == [
                new DenialIdentity(GUARD_START, '2')
            ]
        }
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
        support.readTaskJson().interruptedRoundDenials()*.finding()*.message() == [DENIED]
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
        support.readTaskJson().interruptedRoundDenials()*.finding()*.message() == [DENIED]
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
        support.readTaskJson().interruptedRoundDenials()*.finding()*.message() == [DENIED]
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
        support.completeAndDispose(new TaskOutcome.Completed(TaskState.atStageStart('build'), FinalContextFixture.ANY))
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
