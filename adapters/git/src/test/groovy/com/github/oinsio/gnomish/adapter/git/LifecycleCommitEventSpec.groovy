package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.RegisteredCloneFixture
import com.github.oinsio.gnomish.app.port.git.BasePin
import com.github.oinsio.gnomish.app.port.git.BaseRefKind
import com.github.oinsio.gnomish.app.port.git.GitTaskRepositoryException
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleEvent
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleStore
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
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.gitobjects.GitObjects
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * The cleanup, the confirmation and the denials commit are each named by an event of their own on
 * both media (FR1, FR2 of fix-untruthful-operator-reports; design D6): the commit's subject, the
 * anchor line and the failure all carry that event's word, and none borrows {@code resumed} or
 * {@code completed}. The denials commit exists on the container medium only.
 */
class LifecycleCommitEventSpec extends Specification implements BareGitRepoFixture {

    static final String TASK = 'PROJ-1'
    static final String HEAD = 'refs/heads/gnomish/' + TASK
    static final String REGISTER = 'refs/gnomish-factory/' + TASK
    static final BasePin PIN = new BasePin('base', BaseRefKind.BRANCH, BaseRule.EXPLICIT_ARGUMENT)
    static final Denial DENIAL = new Denial(
    new Finding('egress denied: paste.example.com:443', 'paste.example.com:443/upload', null),
    new DenialIdentity('0123456789abcdef0123456789abcdef', '7'))

    @TempDir
    Path tempDir

    Path clone

    def setup() {
        Path seed = initWorkingRepo(tempDir, 'seed')
        Files.writeString(seed.resolve('a.txt'), 'first')
        commitAll(seed, 'init')
        Path origin = initBareRepo(tempDir, 'origin.git')
        addRemote(seed, 'origin', origin.toString())
        gitOutput(seed, 'push', 'origin', 'HEAD:refs/heads/base')
        clone = tempDir.resolve('factory-clone')
        seedClone(tempDir, origin.toString(), clone)
    }

    // Scenario: git/git-task-persistence / The confirmation has its own event
    // Scenario: observability/factory-logging / The write confirmation is not a resume
    def "FR1: the confirming commit on the #medium medium is named by WRITE_CONFIRMED"() {
        given:
        def repository = parked(medium)
        def capture = LogCaptureSupport.attach(LifecycleAnchor)

        when:
        repository.confirmTerminalWrite(TASK)

        then:
        gitOutput(clone, 'log', '-1', '--format=%s', HEAD) == ServiceCommitMessages.subject(TaskLifecycleEvent.WRITE_CONFIRMED)
        anchors(capture) == ['event=write-confirmed']

        cleanup:
        capture.detach()

        where:
        medium << ['host', 'container']
    }

    // Scenario: git/git-task-persistence / The cleanup has its own event
    def "FR1: the cleanup commit on the #medium medium is named by CLEANUP"() {
        given:
        def repository = completed(medium)
        def capture = LogCaptureSupport.attach(LifecycleAnchor)

        when:
        repository.finishCleanup(TASK)

        then:
        gitOutput(clone, 'log', '-1', '--format=%s', HEAD) == ServiceCommitMessages.subject(TaskLifecycleEvent.CLEANUP)
        anchors(capture) == ['event=cleanup']

        cleanup:
        capture.detach()

        where:
        medium << ['host', 'container']
    }

    // Scenario: git/git-task-persistence / The denials commit has its own event
    def "FR1: the denials commit on the container medium is named by INTERRUPTED_DENIALS"() {
        given:
        def repository = parked('container') as GitObjectsTaskRepository
        def capture = LogCaptureSupport.attach(LifecycleAnchor)

        when:
        repository.append(TASK, [DENIAL])

        then:
        gitOutput(clone, 'log', '-1', '--format=%s', HEAD) == ServiceCommitMessages.subject(TaskLifecycleEvent.INTERRUPTED_DENIALS)
        anchors(capture) == ['event=interrupted-denials']

        cleanup:
        capture.detach()
    }

    // Scenario: observability/factory-logging / The cleanup commit is named cleanup
    def "FR2: a delivery on the #medium medium logs one completed anchor and one cleanup anchor"() {
        given:
        def capture = LogCaptureSupport.attach(LifecycleAnchor)
        def repository = completed(medium)

        when:
        repository.finishCleanup(TASK)

        then:
        anchors(capture).count('event=cleanup') == 1
        anchors(capture).count('event=completed') == 1

        cleanup:
        capture.detach()

        where:
        medium << ['host', 'container']
    }

    // The host cleanup judges no range (design D26 of harden-verification-integrity), so its
    //     failure is provoked by a missing branch rather than a missing register
    // Scenario: observability/factory-logging / A failed confirmation is named by its own word
    def "FR2: a #write on the #medium medium that fails names #word"() {
        given:
        def repository = parked(medium)
        gitOutput(clone, 'update-ref', '-d', deleted)

        when:
        call(repository)

        then:
        def failure = thrown(GitTaskRepositoryException)
        failure.message.startsWith("failed to record task ${word} ")

        where:
        write | medium | word | deleted | call
        'confirmation' | 'host' | 'write-confirmed' | REGISTER | CONFIRM
        'confirmation' | 'container' | 'write-confirmed' | REGISTER | CONFIRM
        'cleanup' | 'host' | 'cleanup' | HEAD | CLEAN
        'cleanup' | 'container' | 'cleanup' | REGISTER | CLEAN
        'denials' | 'container' | 'interrupted-denials' | REGISTER | APPEND
    }

    static final Closure CONFIRM = { TaskLifecycleStore r ->
        r.confirmTerminalWrite(TASK)
    }
    static final Closure CLEAN = { TaskLifecycleStore r ->
        r.finishCleanup(TASK)
    }
    static final Closure APPEND = { TaskLifecycleStore r ->
        (r as GitObjectsTaskRepository).append(TASK, [DENIAL])
    }

    private static List<String> anchors(capture) {
        capture.list.findAll {
            it.formattedMessage.startsWith('task lifecycle commit written')
        }
        .collect {
            it.formattedMessage.substring(it.formattedMessage.indexOf('event='))
        }
    }

    private TaskLifecycleStore parked(String medium) {
        def repository = created(medium)
        repository.apply(TASK, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(StartStates.at('implement'), FinalContextFixture.ANY,
                new EscalationReport.AttemptsExhausted(1))), TrackerWrite.OWED))
        repository
    }

    private TaskLifecycleStore completed(String medium) {
        def repository = created(medium)
        repository.apply(TASK, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Completed(StartStates.at('implement'), FinalContextFixture.ANY)), TrackerWrite.OWED))
        repository
    }

    private TaskLifecycleStore created(String medium) {
        TaskLifecycleStore repository = medium == 'host'
                ? new GitTaskRepository(new GitProcessRunner(), RegisteredCloneFixture.registered(tempDir.resolve('home'), clone),
                ClaimEpochSource.NONE, new VirtualClock())
                : new GitObjectsTaskRepository(
                GitObjects.open(clone.resolve('.git'), Files.createDirectories(tempDir.resolve('index'))),
                new GitProcessRunner(), clone, new VirtualClock(), ClaimEpochSource.NONE)
        repository.createTask(new TaskContext(TASK, UntrustedText.tracker('t'), UntrustedText.tracker('b'), []),
        TaskStart.commit(clone, 'refs/remotes/origin/base'), PIN, StartStates.at('implement'))
        repository
    }
}
