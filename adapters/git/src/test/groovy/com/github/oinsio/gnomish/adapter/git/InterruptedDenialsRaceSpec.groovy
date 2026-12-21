package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.adapter.git.state.TaskJsonMapper
import com.github.oinsio.gnomish.app.port.git.BasePin
import com.github.oinsio.gnomish.app.port.git.BaseRefKind
import com.github.oinsio.gnomish.app.port.git.GitTaskRepositoryException
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleEvent
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.Denial
import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.gitobjects.CommitIdentity
import com.github.oinsio.gnomish.gitobjects.GitObjects
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import spock.lang.Specification
import spock.lang.TempDir

/**
 * Two writers in different processes meet on one task's pair (FR16, NFR-R4 of
 * fix-egress-denial-channel; design D16, {@code lock-scope.md} item 7): two settlements writing the
 * denials commit of one kept guard, and a denials commit against the delivered cleanup. The step's
 * sequence takes one lock, the ref transaction over the branch and the register under the reading's
 * expected values; nothing before it locks. So the spec makes the interleaving that decides the
 * outcome, both ways round, on real threads: one writer reads the pair and is held there, the other
 * writer runs to the end, then the held one lands — and loses the compare-and-swap, moving nothing.
 * A later pass of the loser converges: a second denials commit adds nothing, a cleanup lands.
 *
 * <p>Each writer is its own {@link GitObjectsTaskRepository} with its own index directory over the
 * one clone, as two factory processes are. {@code DeliveredCleanupRaceSpec} is the model.
 */
class InterruptedDenialsRaceSpec extends Specification implements BareGitRepoFixture {

    static final String TASK = 'PROJ-1'
    static final String HEAD = 'refs/heads/gnomish/PROJ-1'
    static final String REGISTER = 'refs/gnomish-factory/PROJ-1'
    static final BasePin PIN = new BasePin('base', BaseRefKind.BRANCH, BaseRule.EXPLICIT_ARGUMENT)
    static final Denial DENIAL = new Denial(new Finding('egress denied: paste.example.com:443', null, null),
    new DenialIdentity('0123456789abcdef0123456789abcdef', '7'))
    static final TaskState STAGE = StartStates.at('implement')

    @TempDir
    Path tempDir

    Path clone
    int writers

    def setup() {
        clone = initWorkingRepo(tempDir, 'clone')
        Files.writeString(clone.resolve('a.txt'), 'first')
        commitAll(clone, 'init')
        gitOutput(clone, 'branch', 'base')
        writer(new GitProcessRunner()).createTask(
                new TaskContext(TASK, UntrustedText.tracker('t'), UntrustedText.tracker('b'), []),
                TaskStart.commit(clone, 'refs/heads/base'), PIN, STAGE)
    }

    private GitObjectsTaskRepository writer(GitRunner runner) {
        new GitObjectsTaskRepository(
                GitObjects.open(clone.resolve('.git'), Files.createDirectories(tempDir.resolve("index-${writers++}"))),
                runner, clone, new CommitIdentity('gnomish-factory', 'gnomish-factory@localhost'),
                Clock.fixed(Instant.ofEpochSecond(1_700_000_000L + writers), ZoneOffset.UTC), ClaimEpochSource.NONE)
    }

    // FR16, NFR-R4: two resumes of one task read one kept guard; one denials commit lands, whether
    //     the second reads the pair before the first lands (it loses the compare-and-swap) or after
    //     (its merge by identity adds nothing)
    def "FR16: two writers of one denials commit land one when the second reads #order"() {
        given: 'a parked task whose kept guard two settlements read'
        writer(new GitProcessRunner()).apply(TASK, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(STAGE, FinalContextFixture.ANY,
                new EscalationReport.AttemptsExhausted(1))), TrackerWrite.NONE))
        def gate = new HeldAfterPairRead(new GitProcessRunner(), REGISTER)
        def second = writer(gate)
        def first = writer(new GitProcessRunner())

        when: 'the second writer reads the pair on its own thread and is held; the first lands before or after that read'
        def landed = null
        if (!readsFirst) {
            assert first.append(TASK, [DENIAL])
            landed = rev(HEAD)
        }
        def secondRun = start { second.append(TASK, [DENIAL]) }
        gate.awaitRead()
        if (readsFirst) {
            assert first.append(TASK, [DENIAL])
            landed = rev(HEAD)
        }
        gate.release()
        def answer = outcomeOf(secondRun)

        then: 'the second writer moved nothing: it lost the compare-and-swap, or found the denial held'
        readsFirst ? answer instanceof GitTaskRepositoryException && answer.message.contains('tip moved concurrently')
                : answer == false
        rev(HEAD) == landed
        rev(REGISTER) == landed

        and: 'one denials commit holds the denial once, and a later pass adds nothing'
        subjects().count(ServiceCommitMessages.subject(TaskLifecycleEvent.INTERRUPTED_DENIALS)) == 1
        listAt(landed) == [DENIAL]
        !writer(new GitProcessRunner()).append(TASK, [DENIAL])
        rev(HEAD) == landed

        where:
        order | readsFirst
        'before the first lands' | true
        'after the first has landed' | false
    }

    // FR16, NFR-R4: a delivered cleanup and a denials commit meet on a completed tip; whichever is held loses
    def "FR16: a denials commit against a delivered cleanup, the #held held after its read, converges"() {
        given: 'a completed task, its envelope still on the tip, owing its cleanup'
        writer(new GitProcessRunner()).apply(TASK, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Completed(STAGE, FinalContextFixture.ANY)), TrackerWrite.OWED))
        def gate = new HeldAfterPairRead(new GitProcessRunner(), REGISTER)
        def heldWriter = writer(gate)
        def freeWriter = writer(new GitProcessRunner())
        Closure<Object> denials = { GitObjectsTaskRepository r ->
            r.append(TASK, [DENIAL])
        }
        Closure<Object> cleanup = { GitObjectsTaskRepository r ->
            r.finishCleanup(TASK); true
        }
        def (heldStep, freeStep) = held == 'denials commit' ? [denials, cleanup] : [cleanup, denials]

        when:
        def heldRun = start { heldStep(heldWriter) }
        gate.awaitRead()
        freeStep(freeWriter)
        def landed = rev(HEAD)
        gate.release()
        def loss = outcomeOf(heldRun)

        then: 'the held writer lost the compare-and-swap and moved nothing'
        loss instanceof GitTaskRepositoryException
        loss.message.contains('tip moved concurrently')
        rev(HEAD) == landed
        rev(REGISTER) == landed

        when: "the loser's next pass, over the winner's commit"
        def again = heldStep(writer(new GitProcessRunner()))

        then: 'the branch converges on Delivered, with the denials commit below the cleanup when it landed first'
        gitOutput(clone, 'ls-tree', '-r', '--name-only', HEAD).readLines().every {
            !it.startsWith('.gnomish-task/')
        }
        gitOutput(clone, 'log', '-1', '--format=%s', HEAD) == ServiceCommitMessages.subject(TaskLifecycleEvent.CLEANUP)
        subjects().count(ServiceCommitMessages.subject(TaskLifecycleEvent.CLEANUP)) == 1
        subjects().count(ServiceCommitMessages.subject(TaskLifecycleEvent.INTERRUPTED_DENIALS)) == (held == 'cleanup' ? 1 : 0)
        again == (held == 'cleanup')

        where:
        held << ['denials commit', 'cleanup']
    }

    private static FutureTask<Object> start(Closure<Object> body) {
        def task = new FutureTask<Object>(body as Callable<Object>)
        Thread.ofPlatform().name('interrupted-denials-race').start(task)
        task
    }

    /** What the held writer answered, or the failure it threw. */
    private static Object outcomeOf(FutureTask<Object> run) {
        try {
            return run.get(60, TimeUnit.SECONDS)
        } catch (ExecutionException e) {
            return e.cause
        }
    }

    private String rev(String name) {
        gitOutput(clone, 'rev-parse', name)
    }

    private List<String> subjects() {
        gitOutput(clone, 'log', '--format=%s', HEAD).readLines()
    }

    private List<Denial> listAt(String commit) {
        TaskJsonMapper.fromDto(TaskJsonMapper.readDto(UntrustedText.branchDocument(
                        gitOutput(clone, 'show', commit + ':.gnomish-task/task.json')))).interruptedRoundDenials()
    }
}
